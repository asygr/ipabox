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
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import dev.ipabox.app.ui.theme.ExpressiveGroupItem
import dev.ipabox.app.ui.theme.ExpressiveListGroup
import dev.ipabox.app.ui.theme.IpaBoxThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolboxTab(
    version: String,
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
    var sileoThere by remember {
        mutableStateOf(
            SileoBootstrap.isInstalled(File(Kernel.home(appContext), "root"))
                || SileoDownload.ready(SileoDownload.dir(Kernel.home(appContext))),
        )
    }
    var sileoEnabled by remember { mutableStateOf(sileoThere && ContainerSettings.isSileoEnabled(appContext)) }
    var tweaksEnabled by remember { mutableStateOf(sileoEnabled && ContainerSettings.isTweaksEnabled(appContext)) }
    var showSileoConfirm by remember { mutableStateOf(false) }
    var showTweaksConfirm by remember { mutableStateOf(false) }
    var sileoDownloading by remember { mutableStateOf(false) }
    var sileoDownloadPercent by remember { mutableIntStateOf(0) }
    var sileoDownloadError by remember { mutableStateOf<String?>(null) }
    var sileoDownloadCancel by remember { mutableStateOf<AtomicBoolean?>(null) }
    var deviceModel by remember { mutableStateOf(ContainerSettings.getDeviceModel(appContext)) }
    var showDeviceModelDialog by remember { mutableStateOf(false) }
    var pendingRestart by remember { mutableStateOf(false) }
    var devRunning by remember { mutableStateOf(DevBridgeService.isRunning()) }
    var devEnabled by remember {
        mutableStateOf(ContainerSettings.isDevBridgeEnabled(appContext) || DevBridgeService.isRunning())
    }
    var devEndpoint by remember { mutableStateOf(DevBridgeService.bindSummary(appContext)) }
    var collectingLogs by remember { mutableStateOf(false) }
    var logError by remember { mutableStateOf<String?>(null) }

    val markRestartNeeded = {
        if (containerRunning || Kernel.isRunning(appContext)) {
            pendingRestart = true
        }
    }

    suspend fun refreshToolboxState() {
        mockLocEnabled = MockLocationStore.isEnabled(appContext)
        mockLocLabel = MockLocationStore.getLabel(appContext)
        deviceModel = ContainerSettings.getDeviceModel(appContext)
        devRunning = DevBridgeService.isRunning()
        devEnabled = ContainerSettings.isDevBridgeEnabled(appContext) || devRunning
        devEndpoint = DevBridgeService.bindSummary(appContext)
        val (there, counts) = withContext(Dispatchers.IO) {
            val home = Kernel.home(appContext)
            val hasSileo = SileoBootstrap.isInstalled(File(home, "root"))
                || SileoDownload.ready(SileoDownload.dir(home))
            val tweaks = TweakManager.listTweaks(appContext)
            hasSileo to (tweaks.count { it.enabled } to tweaks.size)
        }
        sileoThere = there
        sileoEnabled = there && ContainerSettings.isSileoEnabled(appContext)
        tweaksEnabled = sileoEnabled && ContainerSettings.isTweaksEnabled(appContext)
        tweakCounts = counts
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
        val devListener = Runnable {
            devRunning = DevBridgeService.isRunning()
            devEnabled = ContainerSettings.isDevBridgeEnabled(appContext) || devRunning
            devEndpoint = DevBridgeService.bindSummary(appContext)
        }
        DevBridgeService.addListener(devListener)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch { refreshToolboxState() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            DevBridgeService.removeListener(devListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            LargeTopAppBar(
                scrollBehavior = scrollBehavior,
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.tab_toolbox),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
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
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        bottomBar = {
            AnimatedVisibility(visible = pendingRestart) {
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
                                pendingRestart = false
                                onRestartContainer()
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.settings_restart_action),
                                maxLines = 1,
                            )
                        }
                        IconButton(onClick = { pendingRestart = false }) {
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
            ExpressiveListGroup {
                ExpressiveGroupItem(index = 0, count = 3) {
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
                }
                ExpressiveGroupItem(index = 1, count = 3) {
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
                }
                ExpressiveGroupItem(index = 2, count = 3) {
                    SettingsCategoryRow(
                        icon = Icons.Outlined.PhoneIphone,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.settings_device_model),
                        detail = "${ContainerSettings.deviceModelDisplayName(deviceModel)} ($deviceModel) · ${stringResource(R.string.phone_next_boot)}",
                        onClick = { showDeviceModelDialog = true },
                    )
                }
            }

            SettingsSectionLabel(stringResource(R.string.settings_sileo_group))
            val sileoGroupCount = if (sileoEnabled) 3 else 1
            ExpressiveListGroup {
                ExpressiveGroupItem(index = 0, count = sileoGroupCount) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_sileo),
                        detail = "${stringResource(R.string.settings_sileo_detail)} · ${stringResource(R.string.phone_next_boot)}",
                        checked = sileoEnabled,
                        onCheckedChange = { on ->
                            if (!on) {
                                sileoEnabled = false
                                tweaksEnabled = false
                                ContainerSettings.setSileoEnabled(appContext, false)
                                markRestartNeeded()
                            } else {
                                showSileoConfirm = true
                            }
                        },
                    )
                }
                if (sileoEnabled) {
                    ExpressiveGroupItem(index = 1, count = sileoGroupCount) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_tweaks),
                            detail = stringResource(R.string.settings_tweaks_detail),
                            checked = tweaksEnabled,
                            onCheckedChange = { on ->
                                if (!on) {
                                    tweaksEnabled = false
                                    ContainerSettings.setTweaksEnabled(appContext, false)
                                    markRestartNeeded()
                                } else {
                                    showTweaksConfirm = true
                                }
                            },
                        )
                    }
                    ExpressiveGroupItem(index = 2, count = sileoGroupCount) {
                        SettingsClickRow(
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
                    }
                }
            }

            SettingsSectionLabel(stringResource(R.string.toolbox_section_system))
            ExpressiveListGroup {
                ExpressiveGroupItem(index = 0, count = 4) {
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
                }
                val devDetail = if (devEnabled || devRunning) {
                    stringResource(
                        R.string.settings_summary_dev_on,
                        if (devRunning) devEndpoint else stringResource(R.string.gpu_checking),
                    )
                } else {
                    stringResource(R.string.settings_summary_dev_off)
                }
                ExpressiveGroupItem(index = 1, count = 4) {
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
                }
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
                ExpressiveGroupItem(index = 2, count = 4) {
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
                }
                ExpressiveGroupItem(index = 3, count = 4) {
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
    }

    if (showDeviceModelDialog) {
        DeviceModelPickerDialog(
            currentModel = deviceModel,
            onSelect = { next ->
                if (deviceModel != next) {
                    deviceModel = next
                    ContainerSettings.setDeviceModel(appContext, next)
                    markRestartNeeded()
                }
                showDeviceModelDialog = false
            },
            onDismiss = { showDeviceModelDialog = false },
        )
    }

    if (showSileoConfirm) {
        AlertDialog(
            onDismissRequest = { showSileoConfirm = false },
            title = { Text(stringResource(R.string.settings_sileo_confirm)) },
            text = { Text(stringResource(R.string.settings_sileo_warning)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSileoConfirm = false
                        if (sileoThere) {
                            sileoEnabled = true
                            ContainerSettings.setSileoEnabled(appContext, true)
                            markRestartNeeded()
                        } else if (!sileoDownloading) {
                            val cancelFlag = AtomicBoolean(false)
                            sileoDownloadCancel = cancelFlag
                            sileoDownloadPercent = 0
                            sileoDownloading = true
                            scope.launch(Dispatchers.IO) {
                                var err: String? = null
                                try {
                                    val home = Kernel.home(appContext)
                                    val fwprep = File(appContext.applicationInfo.nativeLibraryDir, "libfwprep.so")
                                    var shown = 0
                                    SileoDownload.fetch(
                                        SileoDownload.items(fwprep),
                                        SileoDownload.dir(home),
                                        SileoDownload.https("IpaBox/$version"),
                                        { done, total ->
                                            val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                                            if (pct != shown) {
                                                shown = pct
                                                activity.runOnUiThread {
                                                    sileoDownloadPercent = pct
                                                }
                                            }
                                        },
                                        cancelFlag,
                                    )
                                } catch (e: IOException) {
                                    err = e.message ?: e.toString()
                                }
                                withContext(Dispatchers.Main) {
                                    sileoDownloading = false
                                    sileoDownloadCancel = null
                                    if (err == null) {
                                        sileoThere = true
                                        sileoEnabled = true
                                        ContainerSettings.setSileoEnabled(appContext, true)
                                        markRestartNeeded()
                                    } else if (!cancelFlag.get()) {
                                        sileoDownloadError = err
                                    }
                                }
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.settings_sileo_enable))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSileoConfirm = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    if (showTweaksConfirm) {
        AlertDialog(
            onDismissRequest = { showTweaksConfirm = false },
            title = { Text(stringResource(R.string.settings_tweaks_confirm)) },
            text = { Text(stringResource(R.string.settings_tweaks_warning)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showTweaksConfirm = false
                        tweaksEnabled = true
                        ContainerSettings.setTweaksEnabled(appContext, true)
                        markRestartNeeded()
                    },
                ) {
                    Text(stringResource(R.string.settings_tweaks_enable))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTweaksConfirm = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    if (sileoDownloading) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.settings_sileo)) },
            text = { Text(stringResource(R.string.settings_sileo_downloading, sileoDownloadPercent)) },
            confirmButton = {
                TextButton(
                    onClick = { sileoDownloadCancel?.set(true) },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    sileoDownloadError?.let { err ->
        AlertDialog(
            onDismissRequest = { sileoDownloadError = null },
            title = { Text(stringResource(R.string.settings_sileo)) },
            text = { Text(stringResource(R.string.settings_sileo_download_failed, err)) },
            confirmButton = {
                TextButton(onClick = { sileoDownloadError = null }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        )
    }
}
