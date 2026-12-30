// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app

import android.content.Intent
import android.text.format.Formatter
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhoneIphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.mutableFloatStateOf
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
import dev.ipabox.app.ui.theme.AppThemeState
import dev.ipabox.app.ui.theme.AppleActivityIndicator
import dev.ipabox.app.ui.theme.AppleAlertAction
import dev.ipabox.app.ui.theme.AppleAlertDialog
import dev.ipabox.app.ui.theme.AppleCheckmarkRow
import dev.ipabox.app.ui.theme.AppleHairlineDivider
import dev.ipabox.app.ui.theme.AppleLargeTitleHeader
import dev.ipabox.app.ui.theme.AppleNavigationBar
import dev.ipabox.app.ui.theme.AppleRestartBanner
import dev.ipabox.app.ui.theme.AppleScrollTopBarOverlay
import dev.ipabox.app.ui.theme.AppleStatusPill
import dev.ipabox.app.ui.theme.ExpressiveGroupItem
import dev.ipabox.app.ui.theme.ExpressiveListGroup
import dev.ipabox.app.ui.theme.IpaBoxThemeTokens
import dev.ipabox.app.ui.theme.appleTabBarBannerOffset
import dev.ipabox.app.ui.theme.appleTabBarBottomPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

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
    onAppsChanged: () -> Unit = {},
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
    var bootstrapInfo by remember {
        mutableStateOf<DaemonClient.BootstrapInfo?>(
            DaemonClient.readLocalBootstrap(File(Kernel.home(appContext), "root")),
        )
    }
    var hasLegacyBootstrap by remember {
        mutableStateOf(DaemonClient.hasLegacyBootstrap(File(Kernel.home(appContext), "root")))
    }
    var tweaksEnabled by remember { mutableStateOf(ContainerSettings.isTweaksEnabled(appContext)) }
    var bootstrapBusy by remember { mutableStateOf(false) }
    var showInstallDialog by remember { mutableStateOf(false) }
    var showTweaksConfirm by remember { mutableStateOf(false) }
    var showNotRunningDialog by remember { mutableStateOf(false) }
    var showLegacyDeleteDialog by remember { mutableStateOf(false) }
    var legacyDeleting by remember { mutableStateOf(false) }
    var legacyDeleteFailed by remember { mutableStateOf(false) }
    var uninstallRoots by remember { mutableStateOf<List<String>?>(null) }
    var uninstalling by remember { mutableStateOf(false) }
    var uninstallResultMsg by remember { mutableStateOf<String?>(null) }
    var uninstallError by remember { mutableStateOf<String?>(null) }
    var installProgressVisible by remember { mutableStateOf(false) }
    var installPhaseText by remember { mutableStateOf("") }
    var installDetailText by remember { mutableStateOf("") }
    var installProgressFraction by remember { mutableFloatStateOf(-1f) }
    var installSummaryMsg by remember { mutableStateOf<String?>(null) }
    var installErrorMsg by remember { mutableStateOf<String?>(null) }
    var showAlreadyInstalledDialog by remember { mutableStateOf(false) }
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

    fun formatBootstrapStatus(status: DaemonClient.BootstrapStatus): Triple<String, String, Float> {
        val label = when (status.phase) {
            "preparing" -> appContext.getString(R.string.settings_bootstrap_phase_preparing)
            "downloading" -> if (status.totalBytes > 0L) {
                val cur = Formatter.formatShortFileSize(appContext, status.downloadedBytes)
                val total = Formatter.formatShortFileSize(appContext, status.totalBytes)
                val pct = ((status.downloadedBytes * 100L) / status.totalBytes).toInt().coerceIn(0, 100)
                appContext.getString(R.string.settings_bootstrap_phase_downloading_progress, cur, total) + " ($pct%)"
            } else {
                appContext.getString(R.string.settings_bootstrap_phase_downloading)
            }
            "extracting" -> appContext.getString(R.string.settings_bootstrap_phase_extracting)
            "installing" -> appContext.getString(R.string.settings_bootstrap_phase_installing)
            "firmware" -> appContext.getString(R.string.settings_bootstrap_phase_firmware)
            "packages" -> if (status.progressPermille >= 0) {
                val pct = (status.progressPermille.coerceIn(0, 1000)) / 10
                appContext.getString(R.string.settings_bootstrap_phase_packages) + " ($pct%)"
            } else {
                appContext.getString(R.string.settings_bootstrap_phase_packages)
            }
            else -> appContext.getString(R.string.settings_bootstrap_phase_preparing)
        }
        val frac = when (status.phase) {
            "downloading" -> if (status.totalBytes > 0L) {
                (status.downloadedBytes.toFloat() / status.totalBytes.toFloat()).coerceIn(0f, 1f)
            } else -1f
            "extracting" -> 0.7f
            "installing" -> 0.85f
            "firmware" -> 0.95f
            "packages" -> if (status.progressPermille >= 0) {
                (status.progressPermille / 1000f).coerceIn(0f, 1f)
            } else -1f
            else -> -1f
        }
        return Triple(label, status.detail ?: "", frac)
    }

    suspend fun refreshToolboxState() {
        mockLocEnabled = MockLocationStore.isEnabled(appContext)
        mockLocLabel = MockLocationStore.getLabel(appContext)
        deviceModel = ContainerSettings.getDeviceModel(appContext)
        devRunning = DevBridgeService.isRunning()
        devEnabled = ContainerSettings.isDevBridgeEnabled(appContext) || devRunning
        devEndpoint = DevBridgeService.bindSummary(appContext)
        val (info, legacy, counts) = withContext(Dispatchers.IO) {
            val home = Kernel.home(appContext)
            val root = File(home, "root")
            val local = DaemonClient.readLocalBootstrap(root)
            val live = if (DaemonClient.socketFile(root).exists()) {
                try {
                    DaemonClient.forRoot(root).installedBootstrap(DaemonClient.PROBE_TIMEOUT_MS)
                } catch (_: IOException) {
                    null
                }
            } else {
                null
            }
            val effective = live ?: local
            val done = effective != null && effective.installed && effective.isCompleted
            val anyRoot = effective != null && effective.installed && effective.roots.isNotEmpty()
            val hasLegacy = !done && !anyRoot && DaemonClient.hasLegacyBootstrap(root)
            val tweaks = TweakManager.listTweaks(appContext)
            Triple(effective, hasLegacy, tweaks.count { it.enabled } to tweaks.size)
        }
        bootstrapInfo = info
        hasLegacyBootstrap = legacy
        tweaksEnabled = ContainerSettings.isTweaksEnabled(appContext)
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

    val toolboxScroll = rememberScrollState()
    val apple = IpaBoxThemeTokens.apple
    val liquidGlassTabBar = AppThemeState.isLiquidGlassTabBar(context)
    val tabBarBottomPad = appleTabBarBottomPadding(liquidGlassTabBar)
    val bannerBottomOffset = appleTabBarBannerOffset(liquidGlassTabBar)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(apple.groupedBackground),
    ) {
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(toolboxScroll),
        ) {
            Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = 10.dp,
                    bottom = tabBarBottomPad,
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppleLargeTitleHeader(
                title = stringResource(R.string.tab_toolbox),
                modifier = Modifier.padding(horizontal = 0.dp),
                trailing = {
                    AppleStatusPill(
                        text = statusText,
                        dotColor = statusDotColor,
                        modifier = Modifier.weight(1f, fill = false),
                        onClick = {
                            if (setupNeeded) onOpenSetup() else onOpenContainerSheet()
                        },
                    )
                },
            )
            SettingsSectionLabel(stringResource(R.string.toolbox_section_tools))
            ExpressiveListGroup {
                ExpressiveGroupItem(index = 0, count = 3, dividerStartIndent = 58.dp) {
                    SettingsCategoryRow(
                        icon = Icons.Rounded.FolderOpen,
                        iconContainerColor = apple.accent,
                        iconTint = Color.White,
                        title = stringResource(R.string.files_title),
                        onClick = {
                            context.startActivity(Intent(context, FilesActivity::class.java))
                        },
                    )
                }
                ExpressiveGroupItem(index = 1, count = 3, dividerStartIndent = 58.dp) {
                    SettingsCategoryRow(
                        icon = Icons.Rounded.LocationOn,
                        iconContainerColor = apple.green,
                        iconTint = Color.White,
                        title = stringResource(R.string.mock_loc_title),
                        trailingValue = if (mockLocEnabled) mockLocLabel else stringResource(R.string.toggle_off),
                        detailColor = if (mockLocEnabled) {
                            IpaBoxThemeTokens.status.ok
                        } else {
                            apple.secondaryLabel
                        },
                        onClick = {
                            context.startActivity(Intent(context, MockLocationActivity::class.java))
                        },
                    )
                }
                ExpressiveGroupItem(index = 2, count = 3, dividerStartIndent = 58.dp) {
                    SettingsCategoryRow(
                        icon = Icons.Rounded.PhoneIphone,
                        iconContainerColor = apple.indigo,
                        iconTint = Color.White,
                        title = stringResource(R.string.settings_device_model),
                        trailingValue = ContainerSettings.deviceModelDisplayName(deviceModel),
                        onClick = { showDeviceModelDialog = true },
                    )
                }
            }

            SettingsSectionLabel(stringResource(R.string.settings_bootstrap_section))
            val effectiveBootstrap = bootstrapInfo
            val bootstrapCompleted = effectiveBootstrap != null && effectiveBootstrap.installed && effectiveBootstrap.isCompleted
            val bootstrapHasAnyRoot = effectiveBootstrap != null && effectiveBootstrap.installed && effectiveBootstrap.roots.isNotEmpty()

            val triggerUninstallProbe = {
                if (!bootstrapBusy) {
                    bootstrapBusy = true
                    scope.launch {
                        val root = File(Kernel.home(appContext), "root")
                        val probe = withContext(Dispatchers.IO) {
                            try {
                                DaemonClient.forRoot(root).installedBootstrap(DaemonClient.DEFAULT_TIMEOUT_MS) to null
                            } catch (e: IOException) {
                                null to e
                            }
                        }
                        bootstrapBusy = false
                        val live = probe.first
                        val err = probe.second
                        if (err != null) {
                            showNotRunningDialog = true
                        } else if (live == null || !live.installed || live.roots.isEmpty()) {
                            refreshToolboxState()
                            uninstallError = appContext.getString(R.string.settings_bootstrap_uninstall_none)
                        } else {
                            uninstallRoots = live.roots
                        }
                    }
                }
            }

            ExpressiveListGroup {
                if (bootstrapCompleted && effectiveBootstrap != null) {
                    val layoutName = stringResource(
                        if (DaemonClient.LAYOUT_ROOTLESS == effectiveBootstrap.layout) {
                            R.string.settings_bootstrap_layout_rootless
                        } else {
                            R.string.settings_bootstrap_layout_roothide
                        },
                    )
                    ExpressiveGroupItem(index = 0, count = 4) {
                        SettingsClickRow(
                            title = stringResource(R.string.settings_bootstrap_status),
                            detail = "$layoutName · ${effectiveBootstrap.jbroot ?: ""}",
                            onClick = {},
                        )
                    }
                    ExpressiveGroupItem(index = 1, count = 4) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_tweaks),
                            detail = "${stringResource(R.string.settings_tweaks_detail)} · ${stringResource(R.string.phone_next_boot)}",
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
                    ExpressiveGroupItem(index = 2, count = 4) {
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
                    ExpressiveGroupItem(index = 3, count = 4) {
                        SettingsClickRow(
                            title = stringResource(R.string.settings_bootstrap_uninstall),
                            detail = stringResource(R.string.settings_bootstrap_uninstall_detail),
                            onClick = triggerUninstallProbe,
                        )
                    }
                } else {
                    val count = (if (hasLegacyBootstrap) 1 else 0) + 1 + (if (bootstrapHasAnyRoot) 1 else 0)
                    var idx = 0
                    if (hasLegacyBootstrap) {
                        ExpressiveGroupItem(index = idx++, count = count) {
                            SettingsClickRow(
                                title = stringResource(R.string.settings_bootstrap_legacy_title),
                                detail = stringResource(R.string.settings_bootstrap_legacy_detail),
                                onClick = { if (!bootstrapBusy) showLegacyDeleteDialog = true },
                            )
                        }
                    }
                    ExpressiveGroupItem(index = idx++, count = count) {
                        SettingsClickRow(
                            title = stringResource(R.string.settings_bootstrap_install),
                            detail = stringResource(R.string.settings_bootstrap_install_detail),
                            onClick = {
                                if (!bootstrapBusy) {
                                    if (hasLegacyBootstrap) {
                                        showLegacyDeleteDialog = true
                                    } else {
                                        showInstallDialog = true
                                    }
                                }
                            },
                        )
                    }
                    if (bootstrapHasAnyRoot) {
                        ExpressiveGroupItem(index = idx, count = count) {
                            SettingsClickRow(
                                title = stringResource(R.string.settings_bootstrap_uninstall),
                                detail = stringResource(R.string.settings_bootstrap_uninstall_detail),
                                onClick = triggerUninstallProbe,
                            )
                        }
                    }
                }
            }

            SettingsSectionLabel(stringResource(R.string.toolbox_section_system))
            ExpressiveListGroup {
                ExpressiveGroupItem(index = 0, count = 4, dividerStartIndent = 58.dp) {
                    SettingsCategoryRow(
                        icon = Icons.Rounded.Memory,
                        iconContainerColor = apple.accent,
                        iconTint = Color.White,
                        title = stringResource(R.string.toolbox_runtime_title),
                        trailingValue = statusText,
                        detailColor = if (containerRunning) {
                            IpaBoxThemeTokens.status.ok
                        } else {
                            apple.secondaryLabel
                        },
                        onClick = {
                            if (setupNeeded) onOpenSetup() else onOpenContainerSheet()
                        },
                    )
                }
                val devValue = if (devEnabled || devRunning) {
                    if (devRunning) devEndpoint else stringResource(R.string.gpu_checking)
                } else {
                    stringResource(R.string.toggle_off)
                }
                ExpressiveGroupItem(index = 1, count = 4, dividerStartIndent = 58.dp) {
                    SettingsCategoryRow(
                        icon = Icons.Rounded.Terminal,
                        iconContainerColor = apple.gray,
                        iconTint = Color.White,
                        title = stringResource(R.string.settings_cat_developer),
                        trailingValue = devValue,
                        detailColor = if (devEnabled || devRunning) {
                            IpaBoxThemeTokens.status.ok
                        } else {
                            apple.secondaryLabel
                        },
                        onClick = { onOpenSettingsPage(SettingsActivity.Page.DEVELOPER) },
                    )
                }
                val logsValue = when {
                    collectingLogs -> stringResource(R.string.logs_collecting)
                    logError != null -> stringResource(R.string.status_failed)
                    else -> null
                }
                val logsColor = if (logError != null) {
                    IpaBoxThemeTokens.status.error
                } else {
                    apple.secondaryLabel
                }
                ExpressiveGroupItem(index = 2, count = 4, dividerStartIndent = 58.dp) {
                    SettingsCategoryRow(
                        icon = Icons.Rounded.BugReport,
                        iconContainerColor = apple.red,
                        iconTint = Color.White,
                        title = stringResource(R.string.settings_logs),
                        trailingValue = logsValue,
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
                ExpressiveGroupItem(index = 3, count = 4, dividerStartIndent = 58.dp) {
                    SettingsCategoryRow(
                        icon = Icons.Rounded.Speed,
                        iconContainerColor = apple.teal,
                        iconTint = Color.White,
                        title = stringResource(R.string.settings_cat_diagnostics),
                        onClick = { onOpenSettingsPage(SettingsActivity.Page.DIAGNOSTICS) },
                    )
                }
            }
        }
        }

        AppleScrollTopBarOverlay(
            title = stringResource(R.string.tab_toolbox),
            scrolled = toolboxScroll.value > 44,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        AnimatedVisibility(
            visible = pendingRestart,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bannerBottomOffset),
        ) {
            AppleRestartBanner(
                text = stringResource(R.string.settings_restart_banner_text),
                actionLabel = stringResource(R.string.settings_restart_action),
                busy = false,
                onRestart = {
                    pendingRestart = false
                    onRestartContainer()
                },
                onDismiss = { pendingRestart = false },
            )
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

    if (showInstallDialog) {
        var selectedLayout by remember { mutableStateOf(DaemonClient.LAYOUT_ROOTHIDE) }
        var alsoOwnGoal by remember { mutableStateOf(true) }
        AppleAlertDialog(
            onDismissRequest = { showInstallDialog = false },
            title = stringResource(R.string.settings_bootstrap_install_title),
            message = stringResource(R.string.settings_bootstrap_install_message),
            wide = true,
            content = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    AppleCheckmarkRow(
                        title = stringResource(R.string.settings_bootstrap_layout_roothide_recommended),
                        selected = selectedLayout == DaemonClient.LAYOUT_ROOTHIDE,
                        onClick = { selectedLayout = DaemonClient.LAYOUT_ROOTHIDE },
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    AppleCheckmarkRow(
                        title = stringResource(R.string.settings_bootstrap_layout_rootless_deprecated),
                        selected = selectedLayout == DaemonClient.LAYOUT_ROOTLESS,
                        onClick = { selectedLayout = DaemonClient.LAYOUT_ROOTLESS },
                    )
                    if (selectedLayout == DaemonClient.LAYOUT_ROOTLESS) {
                        Text(
                            text = stringResource(R.string.settings_bootstrap_rootless_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = IpaBoxThemeTokens.status.warning,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    AppleCheckmarkRow(
                        title = stringResource(R.string.settings_bootstrap_also_owngoal),
                        selected = alsoOwnGoal,
                        onClick = { alsoOwnGoal = !alsoOwnGoal },
                    )
                }
            },
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { showInstallDialog = false },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.settings_bootstrap_install_action),
                    bold = true,
                    onClick = {
                        val layout = selectedLayout
                        val ownGoal = alsoOwnGoal
                        showInstallDialog = false
                        if (bootstrapBusy) return@AppleAlertAction
                        bootstrapBusy = true
                        installPhaseText = appContext.getString(R.string.settings_bootstrap_phase_preparing)
                        installDetailText = ""
                        installProgressFraction = -1f
                        installProgressVisible = true
                        scope.launch(Dispatchers.IO) {
                            val root = File(Kernel.home(appContext), "root")
                            val client = DaemonClient.forRoot(root)
                            val reachable = try {
                                client.bootstrapStatus(DaemonClient.PROBE_TIMEOUT_MS)
                                true
                            } catch (_: IOException) {
                                false
                            }
                            if (!reachable) {
                                withContext(Dispatchers.Main) {
                                    bootstrapBusy = false
                                    installProgressVisible = false
                                    showNotRunningDialog = true
                                }
                                return@launch
                            }
                            val existing = try {
                                client.installedBootstrap(DaemonClient.PROBE_TIMEOUT_MS)
                            } catch (_: IOException) {
                                null
                            }
                            if (existing != null && existing.installed && existing.isCompleted) {
                                withContext(Dispatchers.Main) {
                                    bootstrapBusy = false
                                    installProgressVisible = false
                                    showAlreadyInstalledDialog = true
                                }
                                return@launch
                            }
                            var staged: IrisinDownload.StagedPackage? = null
                            var poller: kotlinx.coroutines.Job? = null
                            var result: DaemonClient.InstallResult? = null
                            var failure: IOException? = null
                            try {
                                withContext(Dispatchers.Main) {
                                    installPhaseText = appContext.getString(R.string.settings_bootstrap_phase_downloading)
                                    installDetailText = ""
                                    installProgressFraction = -1f
                                }
                                staged = IrisinDownload.downloadAndStage(root, layout) { done, total ->
                                    val label = if (total > 0L) {
                                        val cur = Formatter.formatShortFileSize(appContext, done)
                                        val max = Formatter.formatShortFileSize(appContext, total)
                                        val pct = ((done * 100L) / total).toInt().coerceIn(0, 100)
                                        appContext.getString(R.string.settings_bootstrap_phase_downloading_progress, cur, max) + " ($pct%)"
                                    } else {
                                        appContext.getString(R.string.settings_bootstrap_phase_downloading)
                                    }
                                    val frac = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else -1f
                                    activity.runOnUiThread {
                                        installPhaseText = label
                                        installProgressFraction = frac
                                    }
                                }
                                poller = launch {
                                    while (true) {
                                        try {
                                            val st = client.bootstrapStatus(DaemonClient.PROBE_TIMEOUT_MS)
                                            val (p, d, f) = formatBootstrapStatus(st)
                                            withContext(Dispatchers.Main) {
                                                installPhaseText = p
                                                installDetailText = d
                                                installProgressFraction = f
                                            }
                                        } catch (_: IOException) {
                                        }
                                        kotlinx.coroutines.delay(300L)
                                    }
                                }
                                result = client.installBootstrap(layout, ownGoal, staged.guestPath) { st ->
                                    val (p, d, f) = formatBootstrapStatus(st)
                                    activity.runOnUiThread {
                                        installPhaseText = p
                                        installDetailText = d
                                        installProgressFraction = f
                                    }
                                }
                            } catch (e: IOException) {
                                failure = e
                            } finally {
                                poller?.cancel()
                                staged?.hostFile?.delete()
                            }
                            withContext(Dispatchers.Main) {
                                bootstrapBusy = false
                                installProgressVisible = false
                                refreshToolboxState()
                                if (result != null) {
                                    onAppsChanged()
                                    val rootPath = result.jbroot ?: ""
                                    val sb = StringBuilder()
                                    if (!result.version.isNullOrEmpty()) {
                                        sb.append(appContext.getString(R.string.settings_bootstrap_installed_summary, result.version, rootPath))
                                    } else {
                                        sb.append(appContext.getString(R.string.settings_bootstrap_installed_summary_no_version, rootPath))
                                    }
                                    if (result.serviceStartWarning != null) {
                                        sb.append("\n\n").append(appContext.getString(R.string.settings_bootstrap_service_warning))
                                    }
                                    if (result.packagesAttempted) {
                                        when {
                                            result.packagesError != null -> sb.append("\n\n").append(
                                                appContext.getString(R.string.settings_bootstrap_packages_failed, result.packagesError),
                                            )
                                            result.packagesSkipped != null -> sb.append("\n\n").append(
                                                appContext.getString(R.string.settings_bootstrap_packages_skipped, result.packagesSkipped),
                                            )
                                            result.installedPackages.isNotEmpty() -> sb.append("\n\n").append(
                                                appContext.getString(
                                                    R.string.settings_bootstrap_packages_installed,
                                                    result.installedPackages.joinToString(", "),
                                                ),
                                            )
                                        }
                                    }
                                    installSummaryMsg = sb.toString()
                                } else if (failure is DaemonClient.RpcException && failure.isAlreadyInstalled) {
                                    showAlreadyInstalledDialog = true
                                } else {
                                    val reason = failure?.message ?: failure.toString()
                                    installErrorMsg = appContext.getString(R.string.settings_bootstrap_install_failed, reason)
                                }
                            }
                        }
                    },
                ),
            ),
        )
    }

    if (showTweaksConfirm) {
        AppleAlertDialog(
            onDismissRequest = { showTweaksConfirm = false },
            title = stringResource(R.string.settings_tweaks_confirm),
            message = stringResource(R.string.settings_tweaks_warning),
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { showTweaksConfirm = false },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.settings_tweaks_enable),
                    bold = true,
                    onClick = {
                        showTweaksConfirm = false
                        tweaksEnabled = true
                        ContainerSettings.setTweaksEnabled(appContext, true)
                        markRestartNeeded()
                    },
                ),
            ),
        )
    }

    if (installProgressVisible) {
        AppleAlertDialog(
            onDismissRequest = {},
            dismissOnClickOutside = false,
            title = stringResource(R.string.settings_bootstrap_install_title),
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = installPhaseText,
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.label,
                    )
                    if (installProgressFraction >= 0f) {
                        LinearProgressIndicator(
                            progress = { installProgressFraction },
                            color = apple.accent,
                            trackColor = apple.secondaryFill,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        )
                    } else {
                        LinearProgressIndicator(
                            color = apple.accent,
                            trackColor = apple.secondaryFill,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        )
                    }
                    if (installDetailText.isNotEmpty()) {
                        Text(
                            text = installDetailText,
                            style = MaterialTheme.typography.bodySmall,
                            color = apple.secondaryLabel,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            actions = emptyList(),
        )
    }

    installSummaryMsg?.let { msg ->
        AppleAlertDialog(
            onDismissRequest = { installSummaryMsg = null },
            title = stringResource(R.string.settings_bootstrap_installed_title),
            message = msg,
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.ok),
                    bold = true,
                    onClick = { installSummaryMsg = null },
                ),
            ),
        )
    }

    installErrorMsg?.let { msg ->
        AppleAlertDialog(
            onDismissRequest = { installErrorMsg = null },
            title = stringResource(R.string.settings_bootstrap_install_failed_title),
            message = msg,
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.ok),
                    bold = true,
                    onClick = { installErrorMsg = null },
                ),
            ),
        )
    }

    if (showAlreadyInstalledDialog) {
        AppleAlertDialog(
            onDismissRequest = { showAlreadyInstalledDialog = false },
            title = stringResource(R.string.settings_bootstrap_install_title),
            message = stringResource(R.string.settings_bootstrap_already_installed),
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.ok),
                    bold = true,
                    onClick = { showAlreadyInstalledDialog = false },
                ),
            ),
        )
    }

    if (showNotRunningDialog) {
        AppleAlertDialog(
            onDismissRequest = { showNotRunningDialog = false },
            title = stringResource(R.string.settings_bootstrap_not_running_title),
            message = stringResource(R.string.settings_bootstrap_not_running_message),
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.ok),
                    bold = true,
                    onClick = { showNotRunningDialog = false },
                ),
            ),
        )
    }

    uninstallRoots?.let { roots ->
        val runUninstall: (Boolean) -> Unit = { reboot ->
            uninstallRoots = null
            if (!bootstrapBusy) {
                bootstrapBusy = true
                uninstalling = true
                scope.launch(Dispatchers.IO) {
                    val root = File(Kernel.home(appContext), "root")
                    var err: IOException? = null
                    try {
                        DaemonClient.forRoot(root).uninstallBootstrap(roots, reboot)
                    } catch (e: IOException) {
                        err = e
                    }
                    withContext(Dispatchers.Main) {
                        bootstrapBusy = false
                        uninstalling = false
                        if (err == null) {
                            tweaksEnabled = false
                            ContainerSettings.setTweaksEnabled(appContext, false)
                            refreshToolboxState()
                            onAppsChanged()
                            uninstallResultMsg = appContext.getString(
                                if (reboot) R.string.settings_bootstrap_uninstalled_restarting
                                else R.string.settings_bootstrap_uninstalled,
                            )
                        } else {
                            refreshToolboxState()
                            val reason = err.message ?: err.toString()
                            uninstallError = appContext.getString(R.string.settings_bootstrap_uninstall_failed, reason)
                        }
                    }
                }
            }
        }
        AppleAlertDialog(
            onDismissRequest = { uninstallRoots = null },
            title = stringResource(R.string.settings_bootstrap_uninstall_title),
            message = stringResource(R.string.settings_bootstrap_uninstall_confirm, roots.joinToString("\n")),
            wide = true,
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(R.string.settings_bootstrap_uninstall_restart),
                    bold = true,
                    destructive = true,
                    onClick = { runUninstall(true) },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.settings_bootstrap_uninstall_only),
                    destructive = true,
                    onClick = { runUninstall(false) },
                ),
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { uninstallRoots = null },
                ),
            ),
        )
    }

    if (uninstalling) {
        AppleAlertDialog(
            onDismissRequest = {},
            dismissOnClickOutside = false,
            title = stringResource(R.string.settings_bootstrap_uninstall_title),
            content = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    AppleActivityIndicator(size = 20.dp, color = apple.accent)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.settings_bootstrap_uninstalling),
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.label,
                    )
                }
            },
            actions = emptyList(),
        )
    }

    uninstallResultMsg?.let { msg ->
        AppleAlertDialog(
            onDismissRequest = { uninstallResultMsg = null },
            title = stringResource(R.string.settings_bootstrap_uninstall_title),
            message = msg,
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.ok),
                    bold = true,
                    onClick = { uninstallResultMsg = null },
                ),
            ),
        )
    }

    uninstallError?.let { msg ->
        AppleAlertDialog(
            onDismissRequest = { uninstallError = null },
            title = stringResource(R.string.settings_bootstrap_uninstall_title),
            message = msg,
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.ok),
                    bold = true,
                    onClick = { uninstallError = null },
                ),
            ),
        )
    }

    if (showLegacyDeleteDialog) {
        AppleAlertDialog(
            onDismissRequest = { showLegacyDeleteDialog = false },
            title = stringResource(R.string.settings_bootstrap_legacy_title),
            message = stringResource(R.string.settings_bootstrap_legacy_confirm),
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { showLegacyDeleteDialog = false },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.settings_bootstrap_legacy_delete),
                    bold = true,
                    destructive = true,
                    onClick = {
                        showLegacyDeleteDialog = false
                        if (bootstrapBusy) return@AppleAlertAction
                        bootstrapBusy = true
                        legacyDeleting = true
                        scope.launch(Dispatchers.IO) {
                            val deleted = DaemonClient.deleteLegacyBootstrap(File(Kernel.home(appContext), "root"))
                            withContext(Dispatchers.Main) {
                                bootstrapBusy = false
                                legacyDeleting = false
                                if (deleted) {
                                    tweaksEnabled = false
                                    ContainerSettings.setTweaksEnabled(appContext, false)
                                    refreshToolboxState()
                                    onAppsChanged()
                                } else {
                                    legacyDeleteFailed = true
                                }
                            }
                        }
                    },
                ),
            ),
        )
    }

    if (legacyDeleting) {
        AppleAlertDialog(
            onDismissRequest = {},
            dismissOnClickOutside = false,
            title = stringResource(R.string.settings_bootstrap_legacy_title),
            content = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    AppleActivityIndicator(size = 20.dp, color = apple.accent)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.settings_bootstrap_legacy_deleting),
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.label,
                    )
                }
            },
            actions = emptyList(),
        )
    }

    if (legacyDeleteFailed) {
        AppleAlertDialog(
            onDismissRequest = { legacyDeleteFailed = false },
            title = stringResource(R.string.settings_bootstrap_legacy_title),
            message = stringResource(R.string.settings_bootstrap_legacy_failed),
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.ok),
                    bold = true,
                    onClick = { legacyDeleteFailed = false },
                ),
            ),
        )
    }
}
