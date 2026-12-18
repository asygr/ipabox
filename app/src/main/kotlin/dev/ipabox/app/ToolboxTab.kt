// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.ipabox.app.ui.theme.IpaBoxThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolboxTab(
    setupNeeded: Boolean,
    containerRunning: Boolean,
    statusText: String,
    statusDotColor: Color,
    onOpenContainerSheet: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenSettingsPage: (SettingsActivity.Page) -> Unit,
    onRestartContainer: () -> Unit,
    isActiveTab: Boolean = true,
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var mockLocEnabled by remember { mutableStateOf(MockLocationStore.isEnabled(appContext)) }
    var mockLocLabel by remember { mutableStateOf(MockLocationStore.getLabel(appContext)) }
    var tweakCounts by remember { mutableStateOf(0 to 0) }
    var deviceModel by remember { mutableStateOf(ContainerSettings.getDeviceModel(appContext)) }
    var showDeviceModelDialog by remember { mutableStateOf(false) }
    var pendingModelRestart by remember { mutableStateOf(false) }
    var devRunning by remember { mutableStateOf(DevBridgeService.isRunning()) }
    var devEnabled by remember {
        mutableStateOf(ContainerSettings.isDevBridgeEnabled(appContext) || DevBridgeService.isRunning())
    }
    var devEndpoint by remember { mutableStateOf(DevBridgeService.bindSummary(appContext)) }
    var collectingLogs by remember { mutableStateOf(false) }
    var logError by remember { mutableStateOf<String?>(null) }

    suspend fun refreshToolboxState() {
        mockLocEnabled = MockLocationStore.isEnabled(appContext)
        mockLocLabel = MockLocationStore.getLabel(appContext)
        deviceModel = ContainerSettings.getDeviceModel(appContext)
        devRunning = DevBridgeService.isRunning()
        devEnabled = ContainerSettings.isDevBridgeEnabled(appContext) || devRunning
        devEndpoint = DevBridgeService.bindSummary(appContext)
        tweakCounts = withContext(Dispatchers.IO) {
            val tweaks = TweakManager.listTweaks(appContext)
            tweaks.count { it.enabled } to tweaks.size
        }
    }

    LaunchedEffect(Unit) {
        refreshToolboxState()
    }

    LaunchedEffect(isActiveTab) {
        if (isActiveTab) {
            refreshToolboxState()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch { refreshToolboxState() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.tab_toolbox),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    if (setupNeeded) onOpenSetup() else onOpenContainerSheet()
                                },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(statusDotColor),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        bottomBar = {
            AnimatedVisibility(visible = pendingModelRestart) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.RestartAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(R.string.settings_restart_banner_text),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                pendingModelRestart = false
                                onRestartContainer()
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.settings_restart_action),
                                maxLines = 1,
                            )
                        }
                        IconButton(onClick = { pendingModelRestart = false }) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(android.R.string.cancel),
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsSectionLabel(stringResource(R.string.toolbox_section_tools))
            SettingsGroupCard {
                SettingsCategoryRow(
                    icon = Icons.Outlined.FolderOpen,
                    iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = stringResource(R.string.files_title),
                    detail = stringResource(R.string.toolbox_files_detail),
                    onClick = {
                        context.startActivity(Intent(context, FilesActivity::class.java))
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))
                SettingsCategoryRow(
                    icon = Icons.Outlined.LocationOn,
                    iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = stringResource(R.string.mock_loc_title),
                    detail = if (mockLocEnabled) {
                        stringResource(R.string.settings_summary_mock_loc_on, mockLocLabel)
                    } else {
                        stringResource(R.string.settings_summary_mock_loc_off)
                    },
                    detailColor = if (mockLocEnabled) {
                        IpaBoxThemeTokens.status.ok
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    onClick = {
                        context.startActivity(Intent(context, MockLocationActivity::class.java))
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))
                SettingsCategoryRow(
                    icon = Icons.Outlined.Extension,
                    iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = stringResource(R.string.tweak_mgr_title),
                    detail = if (tweakCounts.second > 0) {
                        stringResource(R.string.settings_summary_tweaks_mgr, tweakCounts.first, tweakCounts.second)
                    } else {
                        stringResource(R.string.settings_summary_tweaks_mgr_empty)
                    },
                    onClick = {
                        context.startActivity(Intent(context, TweakManagerActivity::class.java))
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))
                SettingsCategoryRow(
                    icon = Icons.Outlined.PhoneIphone,
                    iconContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    title = stringResource(R.string.settings_device_model),
                    detail = "${ContainerSettings.deviceModelDisplayName(deviceModel)} ($deviceModel) · ${stringResource(R.string.phone_next_boot)}",
                    onClick = { showDeviceModelDialog = true },
                )
            }

            SettingsSectionLabel(stringResource(R.string.toolbox_section_system))
            SettingsGroupCard {
                SettingsCategoryRow(
                    icon = Icons.Outlined.Memory,
                    iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = stringResource(R.string.toolbox_runtime_title),
                    detail = statusText,
                    detailColor = if (containerRunning) {
                        IpaBoxThemeTokens.status.ok
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    onClick = {
                        if (setupNeeded) onOpenSetup() else onOpenContainerSheet()
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))
                val devDetail = if (devEnabled || devRunning) {
                    stringResource(
                        R.string.settings_summary_dev_on,
                        if (devRunning) devEndpoint else stringResource(R.string.gpu_checking),
                    )
                } else {
                    stringResource(R.string.settings_summary_dev_off)
                }
                SettingsCategoryRow(
                    icon = Icons.Outlined.Terminal,
                    iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = stringResource(R.string.settings_cat_developer),
                    detail = devDetail,
                    detailColor = if (devEnabled || devRunning) {
                        IpaBoxThemeTokens.status.ok
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    onClick = { onOpenSettingsPage(SettingsActivity.Page.DEVELOPER) },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))
                val logsDetail = when {
                    collectingLogs -> stringResource(R.string.logs_collecting)
                    logError != null -> stringResource(R.string.logs_failed, logError ?: "")
                    else -> stringResource(R.string.settings_logs_detail)
                }
                val logsColor = if (logError != null) {
                    IpaBoxThemeTokens.status.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                SettingsCategoryRow(
                    icon = Icons.Outlined.BugReport,
                    iconContainerColor = MaterialTheme.colorScheme.errorContainer,
                    iconTint = MaterialTheme.colorScheme.onErrorContainer,
                    title = stringResource(R.string.settings_logs),
                    detail = logsDetail,
                    detailColor = logsColor,
                    onClick = {
                        if (collectingLogs) return@SettingsCategoryRow
                        collectingLogs = true
                        logError = null
                        scope.launch(Dispatchers.IO) {
                            try {
                                val zip = LogShare.collect(appContext)
                                withContext(Dispatchers.Main) {
                                    collectingLogs = false
                                    LogShare.share(activity, zip)
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) {
                                    collectingLogs = false
                                    logError = e.message ?: e.javaClass.simpleName
                                }
                            }
                        }
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 68.dp))
                SettingsCategoryRow(
                    icon = Icons.Outlined.Speed,
                    iconContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                    title = stringResource(R.string.settings_cat_diagnostics),
                    detail = stringResource(R.string.settings_summary_diagnostics),
                    onClick = { onOpenSettingsPage(SettingsActivity.Page.DIAGNOSTICS) },
                )
            }
        }
    }

    if (showDeviceModelDialog) {
        DeviceModelPickerDialog(
            currentModel = deviceModel,
            onSelect = { next ->
                if (deviceModel != next) {
                    deviceModel = next
                    ContainerSettings.setDeviceModel(appContext, next)
                    if (containerRunning) {
                        pendingModelRestart = true
                    }
                }
                showDeviceModelDialog = false
            },
            onDismiss = { showDeviceModelDialog = false },
        )
    }
}
