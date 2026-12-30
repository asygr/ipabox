// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app

import android.Manifest
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.ipabox.app.ui.theme.AppThemeState
import dev.ipabox.app.ui.theme.AppleActivityIndicator
import dev.ipabox.app.ui.theme.AppleAlertAction
import dev.ipabox.app.ui.theme.AppleAlertDialog
import dev.ipabox.app.ui.theme.AppleCheckmarkRow
import dev.ipabox.app.ui.theme.AppleGroupCard
import dev.ipabox.app.ui.theme.AppleHairlineDivider
import dev.ipabox.app.ui.theme.AppleIconBadge
import dev.ipabox.app.ui.theme.AppleLargeTitleHeader
import dev.ipabox.app.ui.theme.AppleNavigationBar
import dev.ipabox.app.ui.theme.AppleRestartBanner
import dev.ipabox.app.ui.theme.AppleScrollTopBarOverlay
import dev.ipabox.app.ui.theme.AppleSectionHeader
import dev.ipabox.app.ui.theme.AppleSegmentedControl
import dev.ipabox.app.ui.theme.AppleSwitch
import dev.ipabox.app.ui.theme.AppleTextField
import dev.ipabox.app.ui.theme.AppleTintedButton
import dev.ipabox.app.ui.theme.AppleTitleValueLayout
import dev.ipabox.app.ui.theme.ExpressiveGroupItem
import dev.ipabox.app.ui.theme.ExpressiveListGroup
import dev.ipabox.app.ui.theme.IpaBoxTheme
import dev.ipabox.app.ui.theme.IpaBoxThemeTokens
import dev.ipabox.app.ui.theme.appleTabBarBannerOffset
import dev.ipabox.app.ui.theme.appleTabBarBottomPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.ExecutionException

/**
 * Container settings organized as a grouped overview drilling into focused subpages,
 * diagnostics ZIP export, and GPL-3.0-or-later attribution built with Compose Material 3.
 */
class SettingsActivity : ComponentActivity() {
    enum class Page {
        MAIN,
        APPEARANCE,
        CONTAINER,
        GRAPHICS,
        STORAGE,
        DEVELOPER,
        DIAGNOSTICS,
        UPDATES,
        ABOUT,
        LICENSES,
        TEXT,
    }

    companion object {
        @JvmStatic
        fun device(c: Context): String {
            val s = StringBuilder()
            s.append("- IpaBox: ").append(versionOf(c)).append('\n')
            s.append("- Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" (").append(Build.DEVICE).append(")\n")
            if (Build.VERSION.SDK_INT >= 31) {
                s.append("- SoC: ").append(Build.SOC_MANUFACTURER).append(' ').append(Build.SOC_MODEL).append('\n')
            } else {
                s.append("- Hardware: ").append(Build.HARDWARE).append('\n')
            }
            s.append("- Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            s.append("- ROM: ").append(Build.DISPLAY).append('\n')
            s.append("- Kernel: ").append(Setup.kernelRelease()).append('\n')
            s.append("- Memory: ").append(Setup.bytes(Setup.totalMemory(c))).append('\n')
            s.append("- GPU: ").append(if (ContainerSettings.isGpuEnabled(c)) "on" else "off")
                .append(", Driver: ").append(ContainerSettings.gpuDriverModeName(c))
            if (GpuHost.carriesTurnip(c)) {
                s.append(", Turnip: ").append(ContainerSettings.turnipModeName(c))
            }
            s.append(", Refresh: ").append(ContainerSettings.refreshModeName(c))
                .append(", Model: ").append(ContainerSettings.getDeviceModel(c))
                .append(", Display: ").append(ContainerSettings.getDisplayPoints(c)).append("pt@")
                .append(if (ContainerSettings.getDisplayScale(c) == PhoneDisplay.AUTO) "auto" else ContainerSettings.getDisplayScale(c))
                .append(if (ContainerSettings.isPixelPerfectEnabled(c)) "/1:1" else "")
                .append(", DisableBackdropCompute: ")
                .append(if (ContainerSettings.isDisableBackdropCompute(c)) "on" else "off")
                .append(", HwDec: ")
                .append(if (ContainerSettings.isHwVideoDecodeEnabled(c)) "on" else "off")
                .append(", LiteMode: ").append(if (ContainerSettings.isLiteModeEnabled(c)) "on" else "off")
                .append(", SingleAppMode: ").append(if (ContainerSettings.isSingleAppModeEnabled(c)) "on" else "off")
                .append(", BackBridge: ").append(if (ContainerSettings.isBackBridgeEnabled(c)) "on" else "off")
                .append(", ClipboardSync: ").append(if (ContainerSettings.isClipboardSyncEnabled(c)) "on" else "off")
                .append(", StreamedFw: ").append(
                    when {
                        !LazyStore.isStreamedRoot(c) -> "off"
                        LazyStore.isLocalIpswSource(c) -> "local-ipsw"
                        else -> "online"
                    },
                )
                .append(", Bootstrap: ").append(DaemonClient.readLocalBootstrap(File(Kernel.home(c), "root"))?.layout ?: "none")
                .append(", Tweaks: ").append(if (ContainerSettings.isTweaksEnabled(c)) "on" else "off")
                .append(", CameraMode: ").append(VirtualCameraConfig.modeName(c))
                .append(", Mic: ").append(if (MicLink.enabled(c)) "on" else "off")
                .append(", CellularAsWifi: ").append(if (ContainerSettings.isSpoofCellularAsWifiEnabled(c)) "on" else "off").append('\n')
            s.append("- Setup: ").append(if (Setup.needed(c)) "not done" else "done")
                .append(", runtime ").append(if (Kernel.hasFirmware(c)) "installed" else "not installed").append('\n')
            if (Build.VERSION.SDK_INT >= 31) {
                s.append("- Child process limit: ").append(Setup.phantomSummary(c)).append('\n')
            }
            ExitReport.read(c)?.let { snap ->
                s.append("- Last unexpected exit: ").append(snap.text.replace('\n', ' ')).append('\n')
            }
            RecordLog.app(c)?.let { recApp ->
                val recName = RecordLog.name(c) ?: recApp
                val recProgs = RecordLog.programs(c) ?: ""
                s.append("- Recording: ").append(recName).append(" (").append(recApp).append(')')
                if (recProgs.isNotEmpty()) s.append(" [").append(recProgs).append(']')
                s.append('\n')
            }
            return s.toString()
        }

        private fun versionOf(c: Context): String {
            return try {
                c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0.2.0"
            } catch (_: PackageManager.NameNotFoundException) {
                "0.2.0"
            }
        }
    }

    private val currentPage = mutableStateOf(Page.MAIN)
    private val currentAsset = mutableStateOf<String?>(null)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdaptiveLayout.applyActivityOrientation(this)
        enableEdgeToEdge()
        if (savedInstanceState != null) {
            currentPage.value = runCatching {
                Page.valueOf(savedInstanceState.getString("page", Page.MAIN.name))
            }.getOrDefault(Page.MAIN)
            currentAsset.value = savedInstanceState.getString("text")
        }

        setContent {
            IpaBoxTheme {
                SettingsScreen(
                    page = currentPage.value,
                    textAsset = currentAsset.value,
                    version = versionOf(this),
                    onNavigate = { target, asset ->
                        currentAsset.value = asset
                        currentPage.value = target
                    },
                    onExit = { finish() },
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("page", currentPage.value.name)
        outState.putString("text", currentAsset.value)
    }
}

private fun pageDepth(page: SettingsActivity.Page): Int {
    return when (page) {
        SettingsActivity.Page.MAIN -> 0
        SettingsActivity.Page.LICENSES -> 2
        SettingsActivity.Page.TEXT -> 3
        else -> 1
    }
}

@Composable
private fun settingsPageTitle(page: SettingsActivity.Page, textAsset: String?): String = when (page) {
    SettingsActivity.Page.MAIN -> stringResource(R.string.settings_title)
    SettingsActivity.Page.APPEARANCE -> stringResource(R.string.settings_cat_appearance)
    SettingsActivity.Page.CONTAINER -> stringResource(R.string.settings_cat_container)
    SettingsActivity.Page.GRAPHICS -> stringResource(R.string.settings_cat_graphics)
    SettingsActivity.Page.STORAGE -> stringResource(R.string.settings_cat_storage)
    SettingsActivity.Page.DEVELOPER -> stringResource(R.string.settings_cat_developer)
    SettingsActivity.Page.DIAGNOSTICS -> stringResource(R.string.settings_cat_diagnostics)
    SettingsActivity.Page.UPDATES -> stringResource(R.string.settings_cat_updates)
    SettingsActivity.Page.ABOUT -> stringResource(R.string.settings_cat_about)
    SettingsActivity.Page.LICENSES -> stringResource(R.string.settings_licenses)
    SettingsActivity.Page.TEXT -> stringResource(
        if (textAsset == "LICENSE") R.string.licenses_gpl else R.string.licenses_notices,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    page: SettingsActivity.Page,
    textAsset: String?,
    version: String,
    onNavigate: (SettingsActivity.Page, String?) -> Unit,
    onExit: () -> Unit,
    embedded: Boolean = false,
    isActiveTab: Boolean = true,
    onSettingsChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var keepAlive by remember { mutableStateOf(ContainerSettings.isKeepAliveEnabled(context)) }
    var autoPrewarm by remember { mutableStateOf(ContainerSettings.isAutoPrewarmEnabled(context)) }
    var liteMode by remember { mutableStateOf(ContainerSettings.isLiteModeEnabled(context)) }
    var backBridge by remember { mutableStateOf(ContainerSettings.isBackBridgeEnabled(context)) }
    var clipboardSync by remember { mutableStateOf(ContainerSettings.isClipboardSyncEnabled(context)) }
    var showSystemTools by remember { mutableStateOf(ContainerSettings.isShowSystemToolsEnabled(context)) }
    var storageStats by remember { mutableStateOf<AppRegistry.StorageStats?>(null) }
    var showDeleteSystemConfirm by remember { mutableStateOf(false) }
    var deletingSystem by remember { mutableStateOf(false) }
    var deleteSystemWasRunning by remember { mutableStateOf(false) }
    var showLazySourceDialog by remember { mutableStateOf(false) }
    var lazyIsStreamed by remember { mutableStateOf(LazyStore.isStreamedRoot(appContext)) }
    var lazyIsLocal by remember { mutableStateOf(LazyStore.isLocalIpswSource(appContext)) }
    var lazyLocalMissing by remember { mutableStateOf(LazyStore.isLocalIpswMissing()) }
    var gpuEnabled by remember { mutableStateOf(ContainerSettings.isGpuEnabled(context)) }
    var gpuDriverMode by remember { mutableStateOf(ContainerSettings.getGpuDriverMode(context)) }
    var turnipMode by remember { mutableStateOf(ContainerSettings.getTurnipMode(context)) }
    var showTurnipDialog by remember { mutableStateOf(false) }
    var refreshMode by remember { mutableStateOf(ContainerSettings.getRefreshMode(context)) }
    var activeDevice by remember { mutableStateOf(ContainerDevice.current(appContext)) }
    var showDeviceSwitchDialog by remember { mutableStateOf(false) }
    var deviceModel by remember { mutableStateOf(ContainerSettings.getDeviceModel(context)) }
    var showDeviceModelDialog by remember { mutableStateOf(false) }
    var customSerial by remember { mutableStateOf(Kernel.serial(appContext)) }
    var defaultSerial by remember { mutableStateOf(Kernel.defaultSerial(appContext)) }
    var showSerialDialog by remember { mutableStateOf(false) }
    var hwVideoDecode by remember { mutableStateOf(ContainerSettings.isHwVideoDecodeEnabled(context)) }
    var cameraEnabled by remember { mutableStateOf(ContainerSettings.isCameraEnabled(context)) }
    var cameraMode by remember { mutableIntStateOf(VirtualCameraConfig.getMode(appContext)) }
    var virtualImageName by remember { mutableStateOf(VirtualCameraConfig.getImageName(appContext)) }
    var virtualVideoName by remember { mutableStateOf(VirtualCameraConfig.getVideoName(appContext)) }
    var cameraRotation by remember { mutableIntStateOf(VirtualCameraConfig.getExtraRotation(appContext)) }
    var cameraMirror by remember { mutableIntStateOf(VirtualCameraConfig.getMirror(appContext)) }
    var cameraScaleMode by remember { mutableIntStateOf(VirtualCameraConfig.getScaleMode(appContext)) }
    var showCameraConfigDialog by remember { mutableStateOf(false) }
    var micEnabled by remember { mutableStateOf(MicLink.enabled(context)) }
    var backgroundAudio by remember { mutableStateOf(ContainerSettings.isBackgroundAudioEnabled(context)) }
    var spoofCellularAsWifi by remember { mutableStateOf(ContainerSettings.isSpoofCellularAsWifiEnabled(context)) }
    var carPlayEnabled by remember { mutableStateOf(ContainerSettings.isCarPlayEnabled(context)) }
    var floatingBar by remember { mutableStateOf(ContainerSettings.isFloatingBarEnabled(context)) }
    var displayPoints by remember { mutableStateOf(ContainerSettings.getDisplayPoints(context)) }
    var showDisplayZoomDialog by remember { mutableStateOf(false) }
    var displayScale by remember { mutableStateOf(ContainerSettings.getDisplayScale(context)) }
    var cutoutStyle by remember { mutableIntStateOf(ContainerSettings.getCutoutStyle(context)) }
    var immersiveDisplay by remember { mutableStateOf(ContainerSettings.isImmersiveDisplayEnabled(context)) }
    var pixelPerfect by remember { mutableStateOf(ContainerSettings.isPixelPerfectEnabled(context)) }
    var performanceOverlay by remember { mutableStateOf(PerformanceOverlay.enabled(context)) }
    var pipEnabled by remember { mutableStateOf(ContainerSettings.isPipEnabled(context)) }
    var pinScreen by remember { mutableStateOf(ContainerSettings.isPinScreenEnabled(context)) }
    var keepNavBar by remember { mutableStateOf(ContainerSettings.isKeepNavBarEnabled(context)) }
    var bottomRoom by remember { mutableStateOf(ContainerSettings.isBottomRoomEnabled(context)) }
    var rightEdgeHome by remember { mutableStateOf(ContainerSettings.isRightEdgeHomeEnabled(context)) }
    var cameraPreferWide by remember { mutableStateOf(ContainerSettings.isCameraPreferWideEnabled(context)) }
    var showShutdownConfirm by remember { mutableStateOf(false) }
    var shuttingDown by remember { mutableStateOf(false) }
    var restartingContainer by remember { mutableStateOf(false) }
    var pendingRestart by remember { mutableStateOf(false) }
    var showSafeModeConfirm by remember { mutableStateOf(false) }
    var startingSafeMode by remember { mutableStateOf(false) }
    var showRepairPermsConfirm by remember { mutableStateOf(false) }
    var repairingPermissions by remember { mutableStateOf(false) }
    var repairPermsResult by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var sharedFolderLabel by remember { mutableStateOf<String?>(null) }
    var hasSharedFolder by remember { mutableStateOf(AndroidFolder.savedUri(context) != null) }
    var showFolderOptionsDialog by remember { mutableStateOf(false) }
    var showBootDiagDialog by remember { mutableStateOf(false) }
    var bootDiagText by remember { mutableStateOf("") }
    var showExitReportDialog by remember { mutableStateOf(false) }
    var exitReportSnapshot by remember { mutableStateOf<ExitReport.Snapshot?>(null) }
    var showCrashesDialog by remember { mutableStateOf(false) }
    var crashesText by remember { mutableStateOf<String?>(null) }
    var rebuildIcons by remember {
        mutableStateOf(ContainerSettings.isRebuildIconsRequested(appContext, activeDevice.model))
    }
    var collectingLogs by remember { mutableStateOf(false) }
    var logError by remember { mutableStateOf<String?>(null) }
    var devBridgeEnabled by remember {
        mutableStateOf(ContainerSettings.isDevBridgeEnabled(context) || DevBridgeService.isRunning())
    }
    var devLanAllowed by remember { mutableStateOf(ContainerSettings.isDevBridgeLanAllowed(context)) }
    var devToken by remember { mutableStateOf(ContainerSettings.getDevBridgeToken(context)) }
    var devEndpoint by remember { mutableStateOf(DevBridgeService.bindSummary(context)) }
    var devRunning by remember { mutableStateOf(DevBridgeService.isRunning()) }
    var devError by remember { mutableStateOf(DevBridgeService.lastError()) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var betaChannel by remember { mutableStateOf(UpdateChecker.isBetaChannelEnabled(appContext)) }
    var updateDetail by remember { mutableStateOf<String?>(null) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var availableUpdate by remember { mutableStateOf<UpdateChecker.ReleaseInfo?>(null) }
    var hiddenApps by remember { mutableStateOf(ContainerSettings.getHiddenApps(context)) }
    var showHiddenAppsDialog by remember { mutableStateOf(false) }
    var hiddenDialogUserApps by remember { mutableStateOf<List<AppRegistry.AppInfo>>(emptyList()) }
    var hiddenDialogSystemApps by remember { mutableStateOf<List<AppRegistry.AppInfo>>(emptyList()) }
    var mockLocEnabled by remember { mutableStateOf(MockLocationStore.isEnabled(appContext)) }
    var mockLocLabel by remember { mutableStateOf(MockLocationStore.getLabel(appContext)) }
    var repoCount by remember { mutableIntStateOf(RepoStore.getRepoUrls(appContext).size) }
    var tweakCounts by remember { mutableStateOf(0 to 0) }

    val markRestartNeeded: () -> Unit = {
        if (Kernel.isRunning(appContext)) pendingRestart = true
    }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { }

    val virtualImagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        Toast.makeText(context, R.string.settings_camera_media_importing, Toast.LENGTH_SHORT).show()
        scope.launch(Dispatchers.IO) {
            val name = VirtualCameraConfig.importMedia(appContext, uri, false)
            if (name != null) {
                VirtualCameraConfig.setMode(appContext, VirtualCameraConfig.MODE_VIRTUAL_IMAGE)
            }
            withContext(Dispatchers.Main) {
                if (name != null) {
                    virtualImageName = name
                    cameraMode = VirtualCameraConfig.MODE_VIRTUAL_IMAGE
                    ContainerActivity.reloadCameraSource()
                    Toast.makeText(
                        context,
                        context.getString(R.string.settings_camera_media_imported, name),
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    Toast.makeText(context, R.string.settings_camera_media_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val virtualVideoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        Toast.makeText(context, R.string.settings_camera_media_importing, Toast.LENGTH_SHORT).show()
        scope.launch(Dispatchers.IO) {
            val name = VirtualCameraConfig.importMedia(appContext, uri, true)
            if (name != null) {
                VirtualCameraConfig.setMode(appContext, VirtualCameraConfig.MODE_VIRTUAL_VIDEO)
            }
            withContext(Dispatchers.Main) {
                if (name != null) {
                    virtualVideoName = name
                    cameraMode = VirtualCameraConfig.MODE_VIRTUAL_VIDEO
                    ContainerActivity.reloadCameraSource()
                    Toast.makeText(
                        context,
                        context.getString(R.string.settings_camera_media_imported, name),
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    Toast.makeText(context, R.string.settings_camera_media_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val lazyIpswPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val err = LazyStore.relinkLocalIpsw(appContext, uri)
            val isLocal = LazyStore.isLocalIpswSource(appContext)
            val missing = LazyStore.isLocalIpswMissing()
            withContext(Dispatchers.Main) {
                lazyIsStreamed = LazyStore.isStreamedRoot(appContext)
                lazyIsLocal = isLocal
                lazyLocalMissing = missing
                Toast.makeText(
                    context,
                    if (err == null) context.getString(R.string.settings_lazy_source_updated)
                    else context.getString(R.string.settings_lazy_source_failed, err),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val saved = AndroidFolder.setTreeUri(appContext, uri)
            val label = if (saved) AndroidFolder.queryLabel(appContext) else null
            withContext(Dispatchers.Main) {
                hasSharedFolder = AndroidFolder.savedUri(appContext) != null
                sharedFolderLabel = label
                Toast.makeText(
                    context,
                    if (saved) R.string.folder_ready else R.string.folder_failed,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                devBridgeEnabled = ContainerSettings.isDevBridgeEnabled(context) || DevBridgeService.isRunning()
                liteMode = ContainerSettings.isLiteModeEnabled(context)
                backBridge = ContainerSettings.isBackBridgeEnabled(context)
                clipboardSync = ContainerSettings.isClipboardSyncEnabled(context)
                lazyIsStreamed = LazyStore.isStreamedRoot(appContext)
                lazyIsLocal = LazyStore.isLocalIpswSource(appContext)
                lazyLocalMissing = LazyStore.isLocalIpswMissing()
                devRunning = DevBridgeService.isRunning()
                devEndpoint = DevBridgeService.bindSummary(context)
                devError = DevBridgeService.lastError()
                val currentMic = MicLink.enabled(context)
                if (micEnabled != currentMic) {
                    MicLink.prepare(context, Kernel.home(context))
                }
                micEnabled = currentMic
                cameraMode = VirtualCameraConfig.getMode(appContext)
                virtualImageName = VirtualCameraConfig.getImageName(appContext)
                virtualVideoName = VirtualCameraConfig.getVideoName(appContext)
                cameraRotation = VirtualCameraConfig.getExtraRotation(appContext)
                cameraMirror = VirtualCameraConfig.getMirror(appContext)
                cameraScaleMode = VirtualCameraConfig.getScaleMode(appContext)
                mockLocEnabled = MockLocationStore.isEnabled(appContext)
                mockLocLabel = MockLocationStore.getLabel(appContext)
                repoCount = RepoStore.getRepoUrls(appContext).size
                cutoutStyle = ContainerSettings.getCutoutStyle(context)
                rebuildIcons = ContainerSettings.isRebuildIconsRequested(appContext, activeDevice.model)
                hasSharedFolder = AndroidFolder.savedUri(appContext) != null
                scope.launch(Dispatchers.IO) {
                    val label = AndroidFolder.queryLabel(appContext)
                    val tweaks = TweakManager.listTweaks(appContext)
                    val enabledTweaks = tweaks.count { it.enabled }
                    withContext(Dispatchers.Main) {
                        sharedFolderLabel = label
                        tweakCounts = enabledTweaks to tweaks.size
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(context) {
        val listener = Runnable {
            devRunning = DevBridgeService.isRunning()
            devBridgeEnabled = ContainerSettings.isDevBridgeEnabled(context) || devRunning
            devEndpoint = DevBridgeService.bindSummary(context)
            devError = DevBridgeService.lastError()
        }
        DevBridgeService.addListener(listener)
        onDispose { DevBridgeService.removeListener(listener) }
    }

    LaunchedEffect(Unit) {
        if (ContainerSettings.isDevBridgeEnabled(context) && !DevBridgeService.isRunning()) {
            DevBridgeService.start(context)
        }
        devRunning = DevBridgeService.isRunning()
        devEndpoint = DevBridgeService.bindSummary(context)
        devError = DevBridgeService.lastError()
    }

    LaunchedEffect(Unit) {
        storageStats = withContext(Dispatchers.IO) {
            AppRegistry.computeStorageStats(appContext)
        }
        hasSharedFolder = AndroidFolder.savedUri(appContext) != null
        sharedFolderLabel = withContext(Dispatchers.IO) {
            AndroidFolder.queryLabel(appContext)
        }
        tweakCounts = withContext(Dispatchers.IO) {
            val tweaks = TweakManager.listTweaks(appContext)
            tweaks.count { it.enabled } to tweaks.size
        }
    }

    LaunchedEffect(activeDevice) {
        rebuildIcons = ContainerSettings.isRebuildIconsRequested(appContext, activeDevice.model)
    }

    LaunchedEffect(showBootDiagDialog) {
        if (!showBootDiagDialog) return@LaunchedEffect
        while (true) {
            bootDiagText = buildBootDiagnosticsText(context)
            delay(1000)
        }
    }

    LaunchedEffect(isActiveTab) {
        if (isActiveTab) {
            val dev = ContainerDevice.current(appContext)
            if (activeDevice != dev) {
                activeDevice = dev
                storageStats = null
            }
            deviceModel = ContainerSettings.getDeviceModel(appContext)
            immersiveDisplay = ContainerSettings.isImmersiveDisplayEnabled(appContext)
            devRunning = DevBridgeService.isRunning()
            devEndpoint = DevBridgeService.bindSummary(context)
            devError = DevBridgeService.lastError()
        }
    }

    val handleBack = {
        when (page) {
            SettingsActivity.Page.MAIN -> onExit()
            SettingsActivity.Page.TEXT -> onNavigate(SettingsActivity.Page.LICENSES, null)
            SettingsActivity.Page.LICENSES -> onNavigate(SettingsActivity.Page.ABOUT, null)
            else -> onNavigate(SettingsActivity.Page.MAIN, null)
        }
    }

    BackHandler(enabled = isActiveTab && page != SettingsActivity.Page.MAIN) {
        handleBack()
    }

    val triggerContainerRestart: () -> Unit = {
        if (!restartingContainer && !shuttingDown && !startingSafeMode && !repairingPermissions) {
            if (DownloadService.running() || DownloadService.installing()) {
                Toast.makeText(context, R.string.settings_shutdown_busy, Toast.LENGTH_LONG).show()
            } else if (!Kernel.hasFirmware(appContext) || Setup.needed(appContext)) {
                Toast.makeText(context, R.string.settings_safe_mode_setup, Toast.LENGTH_SHORT).show()
            } else {
                restartingContainer = true
                scope.launch(Dispatchers.IO) {
                    ContainerActivity.finishAllTasks()
                    Kernel.shutdown(appContext)
                    val state = Kernel.boot(appContext)
                    withContext(Dispatchers.Main) {
                        restartingContainer = false
                        if (state == Kernel.State.RUNNING) {
                            pendingRestart = false
                            Toast.makeText(context, R.string.settings_restart_done, Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.settings_restart_failed, state.name),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }
        }
    }

    val apple = IpaBoxThemeTokens.apple
    val liquidGlassTabBar = AppThemeState.isLiquidGlassTabBar(context)
    val tabBarBottomPad = appleTabBarBottomPadding(liquidGlassTabBar)
    val bannerBottomOffset = appleTabBarBannerOffset(liquidGlassTabBar)
    val mainScroll = rememberScrollState()
    val isEmbeddedMain = embedded && page == SettingsActivity.Page.MAIN
    val initialDepthOffset = remember { pageDepth(page) }
    val iosPushCurve = remember { CubicBezierEasing(0.28f, 0.85f, 0.32f, 1.0f) }
    val bannerBottomPad by animateDpAsState(
        targetValue = if (isEmbeddedMain) bannerBottomOffset else 0.dp,
        animationSpec = tween(240),
        label = "settingsRestartBannerPad",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        AnimatedContent(
            targetState = page to textAsset,
            transitionSpec = {
                val targetDepth = pageDepth(targetState.first)
                val initialDepth = pageDepth(initialState.first)
                val zIndex = (targetDepth - initialDepthOffset).toFloat()
                val contentTransform = when {
                    targetDepth > initialDepth -> ContentTransform(
                        targetContentEnter = slideInHorizontally(
                            animationSpec = tween(300, easing = iosPushCurve),
                        ) { it },
                        initialContentExit = slideOutHorizontally(
                            animationSpec = tween(300, easing = iosPushCurve),
                        ) { -it / 4 } + fadeOut(
                            animationSpec = tween(300, easing = LinearEasing),
                            targetAlpha = 0.90f,
                        ),
                        targetContentZIndex = zIndex,
                    )
                    targetDepth < initialDepth -> ContentTransform(
                        targetContentEnter = slideInHorizontally(
                            animationSpec = tween(280, easing = iosPushCurve),
                        ) { -it / 4 } + fadeIn(
                            animationSpec = tween(280, easing = LinearEasing),
                            initialAlpha = 0.90f,
                        ),
                        initialContentExit = slideOutHorizontally(
                            animationSpec = tween(280, easing = iosPushCurve),
                        ) { it },
                        targetContentZIndex = zIndex,
                    )
                    else -> ContentTransform(
                        targetContentEnter = fadeIn(tween(180)),
                        initialContentExit = fadeOut(tween(150)),
                        targetContentZIndex = zIndex,
                    )
                }
                contentTransform using null
            },
            label = "settings_page_transition",
            modifier = Modifier.fillMaxSize(),
        ) { (activePage, activeAsset) ->
            val activeTitle = settingsPageTitle(activePage, activeAsset)
            val activeIsEmbeddedMain = embedded && activePage == SettingsActivity.Page.MAIN
            val pageScroll = if (activePage == SettingsActivity.Page.MAIN) mainScroll else rememberScrollState()
            val restartExtraBottom = if (pendingRestart || restartingContainer) 68.dp else 0.dp
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(apple.groupedBackground),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (!activeIsEmbeddedMain) {
                        AppleNavigationBar(
                            title = activeTitle,
                            scrolled = if (activePage == SettingsActivity.Page.MAIN) mainScroll.value > 44 else true,
                            showTitleWhenExpanded = activePage != SettingsActivity.Page.MAIN,
                            backLabel = null,
                            onBack = { if (page == activePage) handleBack() },
                        )
                    }
                    Box(
                        contentAlignment = Alignment.TopCenter,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(pageScroll),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .widthIn(max = 760.dp)
                                .fillMaxWidth()
                                .then(
                                    if (activeIsEmbeddedMain) {
                                        Modifier.statusBarsPadding()
                                    } else {
                                        Modifier.navigationBarsPadding()
                                    },
                                )
                                .padding(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = if (activePage == SettingsActivity.Page.MAIN) 10.dp else 12.dp,
                                    bottom = (if (activeIsEmbeddedMain) tabBarBottomPad else 28.dp) + restartExtraBottom,
                                ),
                        ) {
                        if (activePage == SettingsActivity.Page.MAIN) {
                            AppleLargeTitleHeader(
                                title = activeTitle,
                                modifier = Modifier.padding(horizontal = 0.dp),
                            )
                        }
                when (activePage) {
                    SettingsActivity.Page.MAIN -> {
                        val themeMode = AppThemeState.current(context)
                        val themeLabel = when (themeMode) {
                            ContainerSettings.THEME_LIGHT -> stringResource(R.string.theme_light)
                            ContainerSettings.THEME_DARK -> stringResource(R.string.theme_dark)
                            else -> stringResource(R.string.theme_system)
                        }
                        val gpuValue = stringResource(
                            if (gpuEnabled) R.string.settings_summary_gpu_on else R.string.settings_summary_gpu_off,
                        )
                        val storageValue = storageStats?.let { st ->
                            val total = st.runtimeBytes + st.appsBytes + st.dataBytes + st.cacheBytes
                            Setup.bytes(total)
                        } ?: stringResource(R.string.settings_storage_calculating)

                        SettingsSectionLabel(stringResource(R.string.settings_section_core))
                        ExpressiveListGroup {
                            ExpressiveGroupItem(index = 0, count = 4, dividerStartIndent = 58.dp) {
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.Palette,
                                    iconContainerColor = apple.indigo,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.settings_cat_appearance),
                                    trailingValue = themeLabel,
                                    onClick = { onNavigate(SettingsActivity.Page.APPEARANCE, null) },
                                )
                            }
                            ExpressiveGroupItem(index = 1, count = 4, dividerStartIndent = 58.dp) {
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.Memory,
                                    iconContainerColor = apple.accent,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.settings_cat_container),
                                    trailingValue = activeDevice.kind,
                                    onClick = { onNavigate(SettingsActivity.Page.CONTAINER, null) },
                                )
                            }
                            ExpressiveGroupItem(index = 2, count = 4, dividerStartIndent = 58.dp) {
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.Tune,
                                    iconContainerColor = apple.purple,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.settings_cat_graphics),
                                    trailingValue = gpuValue,
                                    onClick = { onNavigate(SettingsActivity.Page.GRAPHICS, null) },
                                )
                            }
                            ExpressiveGroupItem(index = 3, count = 4, dividerStartIndent = 58.dp) {
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.Storage,
                                    iconContainerColor = apple.gray,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.settings_cat_storage),
                                    trailingValue = storageValue,
                                    onClick = { onNavigate(SettingsActivity.Page.STORAGE, null) },
                                )
                            }
                        }

                        if (!embedded) {
                            SettingsSectionLabel(stringResource(R.string.settings_section_toolbox))
                            SettingsGroupCard {
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.ShoppingBag,
                                    iconContainerColor = apple.accent,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.repo_store_title),
                                    trailingValue = repoCount.toString(),
                                    onClick = {
                                        context.startActivity(Intent(context, RepoStoreActivity::class.java))
                                    },
                                )
                                AppleHairlineDivider(startIndent = 58.dp)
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
                                AppleHairlineDivider(startIndent = 58.dp)
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.Extension,
                                    iconContainerColor = apple.orange,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.tweak_mgr_title),
                                    trailingValue = if (tweakCounts.second > 0) "${tweakCounts.first}/${tweakCounts.second}" else "0",
                                    onClick = {
                                        context.startActivity(Intent(context, TweakManagerActivity::class.java))
                                    },
                                )
                            }
                        }

                        if (!embedded) {
                            val devValue = if (devBridgeEnabled || devRunning) {
                                if (devRunning) devEndpoint else stringResource(R.string.gpu_checking)
                            } else {
                                stringResource(R.string.toggle_off)
                            }
                            val devColor = if (devBridgeEnabled || devRunning) {
                                IpaBoxThemeTokens.status.ok
                            } else {
                                apple.secondaryLabel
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

                            SettingsSectionLabel(stringResource(R.string.settings_section_advanced))
                            SettingsGroupCard {
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.Terminal,
                                    iconContainerColor = apple.gray,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.settings_cat_developer),
                                    trailingValue = devValue,
                                    detailColor = devColor,
                                    onClick = { onNavigate(SettingsActivity.Page.DEVELOPER, null) },
                                )
                                AppleHairlineDivider(startIndent = 58.dp)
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
                                AppleHairlineDivider(startIndent = 58.dp)
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.Speed,
                                    iconContainerColor = apple.teal,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.settings_cat_diagnostics),
                                    onClick = { onNavigate(SettingsActivity.Page.DIAGNOSTICS, null) },
                                )
                            }
                        }

                        SettingsSectionLabel(stringResource(R.string.settings_section_more))
                        ExpressiveListGroup {
                            ExpressiveGroupItem(index = 0, count = 3, dividerStartIndent = 58.dp) {
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.SystemUpdate,
                                    iconContainerColor = apple.accent,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.settings_cat_updates),
                                    trailingValue = updateDetail ?: "v$version",
                                    onClick = { onNavigate(SettingsActivity.Page.UPDATES, null) },
                                )
                            }
                            ExpressiveGroupItem(index = 1, count = 3, dividerStartIndent = 58.dp) {
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.Groups,
                                    iconContainerColor = apple.indigo,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.settings_qq_group),
                                    trailingValue = QQ_GROUP_NUMBER,
                                    onClick = { openQqGroup(context) },
                                )
                            }
                            ExpressiveGroupItem(index = 2, count = 3, dividerStartIndent = 58.dp) {
                                SettingsCategoryRow(
                                    icon = Icons.Rounded.Info,
                                    iconContainerColor = apple.gray,
                                    iconTint = Color.White,
                                    title = stringResource(R.string.settings_cat_about),
                                    trailingValue = "v$version",
                                    onClick = { onNavigate(SettingsActivity.Page.ABOUT, null) },
                                )
                            }
                        }
                    }

                    SettingsActivity.Page.APPEARANCE -> {
                        val themeMode = AppThemeState.current(context)
                        val themeOptions = listOf(
                            ContainerSettings.THEME_SYSTEM to R.string.theme_system,
                            ContainerSettings.THEME_LIGHT to R.string.theme_light,
                            ContainerSettings.THEME_DARK to R.string.theme_dark,
                        )
                        SettingsSectionLabel(stringResource(R.string.settings_appearance_group))
                        SettingsGroupCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_theme_title),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = stringResource(R.string.settings_theme_detail),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                AppleSegmentedControl(
                                    options = themeOptions.map { stringResource(it.second) },
                                    selectedIndex = themeOptions.indexOfFirst { it.first == themeMode }.coerceAtLeast(0),
                                    onSelect = { idx -> AppThemeState.setMode(appContext, themeOptions[idx].first) },
                                )
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            var appLanguage by remember {
                                mutableIntStateOf(AppLanguage.current(context))
                            }
                            val languageOptions = listOf(
                                ContainerSettings.LANG_SYSTEM to R.string.lang_system,
                                ContainerSettings.LANG_ZH to R.string.lang_zh,
                                ContainerSettings.LANG_EN to R.string.lang_en,
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_language_title),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = stringResource(R.string.settings_language_detail),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                AppleSegmentedControl(
                                    options = languageOptions.map { stringResource(it.second) },
                                    selectedIndex = languageOptions.indexOfFirst { it.first == appLanguage }.coerceAtLeast(0),
                                    onSelect = { idx ->
                                        val mode = languageOptions[idx].first
                                        if (appLanguage != mode) {
                                            appLanguage = mode
                                            AppLanguage.apply(activity, mode)
                                        }
                                    },
                                )
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            var gridColumns by remember {
                                mutableIntStateOf(ContainerSettings.getLauncherGridColumns(context))
                            }
                            val columnOptions = listOf(3, 4, 5)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_grid_columns_title),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = stringResource(R.string.settings_grid_columns_detail),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                AppleSegmentedControl(
                                    options = columnOptions.map { stringResource(R.string.settings_grid_columns_option, it) },
                                    selectedIndex = columnOptions.indexOf(gridColumns).coerceAtLeast(0),
                                    onSelect = { idx ->
                                        val cols = columnOptions[idx]
                                        gridColumns = cols
                                        ContainerSettings.setLauncherGridColumns(appContext, cols)
                                        onSettingsChanged()
                                    },
                                )
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            var hideAppLabels by remember {
                                mutableStateOf(ContainerSettings.isHideAppLabelsEnabled(context))
                            }
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_liquid_glass_tab_title),
                                detail = stringResource(R.string.settings_liquid_glass_tab_detail),
                                checked = liquidGlassTabBar,
                                onCheckedChange = { on ->
                                    AppThemeState.setLiquidGlassTabBar(appContext, on)
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_hide_app_labels_title),
                                detail = stringResource(R.string.settings_hide_app_labels_detail),
                                checked = hideAppLabels,
                                onCheckedChange = { on ->
                                    hideAppLabels = on
                                    ContainerSettings.setHideAppLabelsEnabled(appContext, on)
                                    onSettingsChanged()
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsClickRow(
                                title = stringResource(R.string.settings_hidden_apps_title),
                                detail = if (hiddenApps.isNotEmpty()) {
                                    stringResource(R.string.settings_hidden_apps_count, hiddenApps.size)
                                } else {
                                    stringResource(R.string.settings_hidden_apps_none)
                                },
                                onClick = {
                                    showHiddenAppsDialog = true
                                    scope.launch(Dispatchers.IO) {
                                        val users = AppRegistry.scanUserApps(appContext)
                                        val systems = AppRegistry.scanSystemApps(appContext)
                                        val currentHidden = ContainerSettings.getHiddenApps(appContext)
                                        withContext(Dispatchers.Main) {
                                            hiddenDialogUserApps = users
                                            hiddenDialogSystemApps = systems
                                            hiddenApps = currentHidden
                                        }
                                    }
                                },
                            )
                        }

                        SettingsSectionLabel(stringResource(R.string.settings_appearance_display_group))
                        SettingsGroupCard {
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_show_system_tools),
                                detail = stringResource(R.string.settings_show_system_tools_detail),
                                checked = showSystemTools,
                                onCheckedChange = { on ->
                                    showSystemTools = on
                                    ContainerSettings.setShowSystemToolsEnabled(context, on)
                                    onSettingsChanged()
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_floating_bar),
                                detail = stringResource(R.string.settings_floating_bar_detail),
                                checked = floatingBar,
                                onCheckedChange = {
                                    floatingBar = it
                                    ContainerSettings.setFloatingBarEnabled(context, it)
                                },
                            )
                            if (activeDevice.isPhone()) {
                                AppleHairlineDivider(startIndent = 16.dp)
                                val previewDisplay = remember(displayPoints, displayScale, immersiveDisplay) {
                                    PhoneDisplay.preview(context, displayPoints, displayScale, immersiveDisplay)
                                }
                                val pointsDetail = if (displayPoints == PhoneDisplay.IPHONE_14) {
                                    stringResource(R.string.phone_points_iphone14)
                                } else {
                                    val pointsLabelBase = stringResource(R.string.phone_points, displayPoints)
                                    if (PhoneDisplay.preview(context, displayPoints, 3).nativeFit()) {
                                        "$pointsLabelBase · ${stringResource(R.string.phone_points_native)}"
                                    } else {
                                        pointsLabelBase
                                    }
                                }
                                SettingsClickRow(
                                    title = stringResource(R.string.phone_zoom),
                                    detail = "$pointsDetail · ${stringResource(R.string.phone_next_boot)}",
                                    onClick = { showDisplayZoomDialog = true },
                                )
                                AppleHairlineDivider(startIndent = 16.dp)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.phone_quality),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.phone_quality_detail,
                                            previewDisplay.width,
                                            previewDisplay.height,
                                            previewDisplay.scale,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    val qualityOptions = listOf(
                                        2 to R.string.phone_quality_2x,
                                        3 to R.string.phone_quality_3x,
                                        PhoneDisplay.AUTO to R.string.phone_quality_auto,
                                    )
                                    AppleSegmentedControl(
                                        options = qualityOptions.map { stringResource(it.second) },
                                        selectedIndex = qualityOptions.indexOfFirst { it.first == displayScale }.coerceAtLeast(0),
                                        onSelect = { idx ->
                                            val scaleOpt = qualityOptions[idx].first
                                            if (displayScale != scaleOpt) {
                                                displayScale = scaleOpt
                                                ContainerSettings.setDisplayScale(context, scaleOpt)
                                                markRestartNeeded()
                                            }
                                        },
                                    )
                                }
                                AppleHairlineDivider(startIndent = 16.dp)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_cutout_style),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_cutout_style_detail),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    val cutoutOptions = listOf(
                                        ContainerSettings.CUTOUT_OFF to R.string.settings_cutout_off,
                                        ContainerSettings.CUTOUT_ISLAND to R.string.settings_cutout_island,
                                        ContainerSettings.CUTOUT_NOTCH to R.string.settings_cutout_notch,
                                    )
                                    AppleSegmentedControl(
                                        options = cutoutOptions.map { stringResource(it.second) },
                                        selectedIndex = cutoutOptions.indexOfFirst { it.first == cutoutStyle }.coerceAtLeast(0),
                                        onSelect = { idx ->
                                            val styleOpt = cutoutOptions[idx].first
                                            if (cutoutStyle != styleOpt) {
                                                cutoutStyle = styleOpt
                                                ContainerSettings.setCutoutStyle(context, styleOpt)
                                            }
                                        },
                                    )
                                }
                                AppleHairlineDivider(startIndent = 16.dp)
                                SettingsSwitchRow(
                                    title = stringResource(R.string.phone_immersive),
                                    detail = stringResource(R.string.phone_immersive_detail),
                                    checked = immersiveDisplay,
                                    onCheckedChange = {
                                        immersiveDisplay = it
                                        ContainerSettings.setImmersiveDisplayEnabled(context, it)
                                        markRestartNeeded()
                                    },
                                )
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.phone_pixel_perfect),
                                detail = stringResource(R.string.phone_pixel_perfect_detail),
                                checked = pixelPerfect,
                                onCheckedChange = {
                                    pixelPerfect = it
                                    ContainerSettings.setPixelPerfectEnabled(context, it)
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_performance),
                                detail = stringResource(R.string.settings_performance_detail),
                                checked = performanceOverlay,
                                onCheckedChange = {
                                    performanceOverlay = it
                                    PerformanceOverlay.setEnabled(context, it)
                                },
                            )
                        }

                        if (activeDevice.isPhone()) {
                            SettingsSectionLabel(stringResource(R.string.settings_nav_group))
                            SettingsGroupCard {
                                var hasPrevNav = false
                                if (ContainerActivity.hasPip(context)) {
                                    SettingsSwitchRow(
                                        title = stringResource(R.string.settings_pip),
                                        detail = stringResource(R.string.settings_pip_detail),
                                        checked = pipEnabled,
                                        onCheckedChange = {
                                            pipEnabled = it
                                            ContainerSettings.setPipEnabled(context, it)
                                        },
                                    )
                                    hasPrevNav = true
                                }
                                if (hasPrevNav) AppleHairlineDivider(startIndent = 16.dp)
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_pin_screen),
                                    detail = stringResource(R.string.settings_pin_screen_detail),
                                    checked = pinScreen,
                                    onCheckedChange = {
                                        pinScreen = it
                                        ContainerSettings.setPinScreenEnabled(context, it)
                                    },
                                )
                                AppleHairlineDivider(startIndent = 16.dp)
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_right_edge_home),
                                    detail = stringResource(R.string.settings_right_edge_home_detail),
                                    checked = rightEdgeHome,
                                    onCheckedChange = {
                                        rightEdgeHome = it
                                        ContainerSettings.setRightEdgeHomeEnabled(context, it)
                                    },
                                )
                                if (Build.VERSION.SDK_INT >= 30) {
                                    AppleHairlineDivider(startIndent = 16.dp)
                                    SettingsSwitchRow(
                                        title = stringResource(R.string.settings_nav_bar),
                                        detail = stringResource(R.string.settings_nav_bar_detail),
                                        checked = keepNavBar,
                                        onCheckedChange = {
                                            keepNavBar = it
                                            ContainerSettings.setKeepNavBarEnabled(context, it)
                                        },
                                    )
                                    if (!keepNavBar) {
                                        AppleHairlineDivider(startIndent = 16.dp)
                                        SettingsSwitchRow(
                                            title = stringResource(R.string.settings_bottom_room),
                                            detail = stringResource(R.string.settings_bottom_room_detail),
                                            checked = bottomRoom,
                                            onCheckedChange = {
                                                bottomRoom = it
                                                ContainerSettings.setBottomRoomEnabled(context, it)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    SettingsActivity.Page.CONTAINER -> {
                        SettingsSectionLabel(stringResource(R.string.settings_runtime_group))
                        SettingsGroupCard {
                            SettingsClickRow(
                                title = stringResource(R.string.settings_container_device),
                                detail = "${activeDevice.name} · ${activeDevice.system} ${activeDevice.version}",
                                onClick = { showDeviceSwitchDialog = true },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_keep_alive),
                                detail = stringResource(R.string.settings_keep_alive_detail),
                                checked = keepAlive,
                                onCheckedChange = { on ->
                                    keepAlive = on
                                    ContainerSettings.setKeepAliveEnabled(context, on)
                                    if (on) {
                                        if (Build.VERSION.SDK_INT >= 33 &&
                                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                        ) {
                                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        scope.launch(Dispatchers.IO) {
                                            if (Kernel.isRunning(appContext)) ContainerKeepAliveService.start(appContext)
                                        }
                                    } else {
                                        ContainerKeepAliveService.stop(context)
                                    }
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_auto_prewarm),
                                detail = stringResource(R.string.settings_auto_prewarm_detail),
                                checked = autoPrewarm,
                                onCheckedChange = { on ->
                                    autoPrewarm = on
                                    ContainerSettings.setAutoPrewarmEnabled(context, on)
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_lite_mode),
                                detail = stringResource(R.string.settings_lite_mode_detail),
                                checked = liteMode,
                                onCheckedChange = { on ->
                                    liteMode = on
                                    ContainerSettings.setLiteModeEnabled(context, on)
                                    markRestartNeeded()
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_back_bridge),
                                detail = stringResource(R.string.settings_back_bridge_detail),
                                checked = backBridge,
                                onCheckedChange = { on ->
                                    backBridge = on
                                    ContainerSettings.setBackBridgeEnabled(context, on)
                                    FastAppMode.syncBackBridgeMarker(
                                        context,
                                        java.io.File(Kernel.home(context), "root"),
                                    )
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_clipboard_sync),
                                detail = stringResource(R.string.settings_clipboard_sync_detail),
                                checked = clipboardSync,
                                onCheckedChange = { on ->
                                    clipboardSync = on
                                    ContainerSettings.setClipboardSyncEnabled(context, on)
                                    ClipboardLink.syncMarker(
                                        context,
                                        java.io.File(Kernel.home(context), "root"),
                                    )
                                },
                            )
                        }

                        SettingsSectionLabel(stringResource(R.string.settings_container_permissions_group))
                        SettingsGroupCard {
                            SettingsClickRow(
                                title = stringResource(R.string.settings_app_permissions),
                                detail = stringResource(R.string.settings_app_permissions_detail),
                                onClick = {
                                    try {
                                        context.startActivity(
                                            Intent(
                                                AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.packageName, null),
                                            ),
                                        )
                                    } catch (_: RuntimeException) {
                                        context.startActivity(Intent(AndroidSettings.ACTION_SETTINGS))
                                    }
                                },
                            )
                        }

                        SettingsSectionLabel(stringResource(R.string.settings_storage_manage_group))
                        SettingsGroupCard {
                            SettingsClickRow(
                                title = stringResource(
                                    if (restartingContainer) R.string.settings_restarting
                                    else R.string.settings_restart_container,
                                ),
                                detail = stringResource(R.string.settings_restart_container_detail),
                                onClick = { triggerContainerRestart() },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsClickRow(
                                title = stringResource(R.string.settings_shutdown_container),
                                detail = stringResource(R.string.settings_shutdown_container_detail),
                                titleColor = MaterialTheme.colorScheme.error,
                                onClick = {
                                    if (shuttingDown) return@SettingsClickRow
                                    if (DownloadService.running() || DownloadService.installing()) {
                                        Toast.makeText(
                                            context,
                                            R.string.settings_shutdown_busy,
                                            Toast.LENGTH_LONG,
                                        ).show()
                                        return@SettingsClickRow
                                    }
                                    showShutdownConfirm = true
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsClickRow(
                                title = stringResource(R.string.settings_safe_mode_start),
                                detail = stringResource(R.string.settings_safe_mode_detail),
                                onClick = {
                                    if (startingSafeMode || shuttingDown) return@SettingsClickRow
                                    if (DownloadService.running() || DownloadService.installing()) {
                                        Toast.makeText(
                                            context,
                                            R.string.settings_shutdown_busy,
                                            Toast.LENGTH_LONG,
                                        ).show()
                                        return@SettingsClickRow
                                    }
                                    if (!Kernel.hasFirmware(appContext) || Setup.needed(appContext)) {
                                        Toast.makeText(
                                            context,
                                            R.string.settings_safe_mode_setup,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        return@SettingsClickRow
                                    }
                                    showSafeModeConfirm = true
                                },
                            )
                        }
                    }

                    SettingsActivity.Page.GRAPHICS -> {
                        SettingsSectionLabel(stringResource(R.string.settings_gpu_group))
                        SettingsGroupCard {
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_gpu_enable),
                                detail = stringResource(R.string.settings_gpu_enable_detail),
                                checked = gpuEnabled,
                                onCheckedChange = {
                                    gpuEnabled = it
                                    ContainerSettings.setGpuEnabled(context, it)
                                    markRestartNeeded()
                                },
                            )
                            if (GpuHost.carriesTurnip(context) || GpuHost.carriesPanvk(context)) {
                                val driverOptions = buildList {
                                    add(ContainerSettings.GPU_DRIVER_AUTO to R.string.settings_gpu_driver_auto)
                                    if (GpuHost.carriesTurnip(context)) {
                                        add(ContainerSettings.GPU_DRIVER_TURNIP to R.string.settings_gpu_driver_turnip)
                                    }
                                    if (GpuHost.carriesPanvk(context)) {
                                        add(ContainerSettings.GPU_DRIVER_PANVK to R.string.settings_gpu_driver_panvk)
                                    }
                                    add(ContainerSettings.GPU_DRIVER_SYSTEM to R.string.settings_gpu_driver_system)
                                }
                                AppleHairlineDivider(startIndent = 16.dp)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_gpu_driver),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_gpu_driver_detail),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    AppleSegmentedControl(
                                        options = driverOptions.map { stringResource(it.second) },
                                        selectedIndex = driverOptions.indexOfFirst { it.first == gpuDriverMode }.coerceAtLeast(0),
                                        onSelect = { idx ->
                                            val mode = driverOptions[idx].first
                                            if (gpuDriverMode != mode) {
                                                gpuDriverMode = mode
                                                ContainerSettings.setGpuDriverMode(context, mode)
                                                markRestartNeeded()
                                            }
                                        },
                                    )
                                }
                            }
                            if (GpuHost.carriesTurnip(context)) {
                                AppleHairlineDivider(startIndent = 16.dp)
                                SettingsClickRow(
                                    title = stringResource(R.string.settings_turnip_mode),
                                    detail = stringResource(R.string.settings_turnip_detail, stringResource(turnipModeLabelRes(turnipMode))),
                                    onClick = { showTurnipDialog = true },
                                )
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            val refreshOptions = listOf(
                                ContainerSettings.REFRESH_AUTO to R.string.settings_refresh_auto,
                                ContainerSettings.REFRESH_60 to R.string.settings_refresh_60,
                                ContainerSettings.REFRESH_30 to R.string.settings_refresh_30,
                            )
                            val refreshDetailRes = when (refreshMode) {
                                ContainerSettings.REFRESH_60 -> R.string.settings_refresh_60_detail
                                ContainerSettings.REFRESH_30 -> R.string.settings_refresh_30_detail
                                else -> R.string.settings_refresh_auto_detail
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_refresh),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = stringResource(refreshDetailRes) + " · " + stringResource(R.string.phone_next_boot),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                AppleSegmentedControl(
                                    options = refreshOptions.map { stringResource(it.second) },
                                    selectedIndex = refreshOptions.indexOfFirst { it.first == refreshMode }.coerceAtLeast(0),
                                    onSelect = { idx ->
                                        val mode = refreshOptions[idx].first
                                        if (refreshMode != mode) {
                                            refreshMode = mode
                                            ContainerSettings.setRefreshMode(context, mode)
                                            markRestartNeeded()
                                        }
                                    },
                                )
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsClickRow(
                                title = stringResource(R.string.settings_device_model),
                                detail = "${ContainerSettings.deviceModelDisplayName(deviceModel)} ($deviceModel) · ${stringResource(R.string.phone_next_boot)}",
                                onClick = { showDeviceModelDialog = true },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsClickRow(
                                title = stringResource(R.string.settings_serial),
                                detail = customSerial ?: stringResource(R.string.settings_serial_default, defaultSerial),
                                onClick = { showSerialDialog = true },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_hw_video_decode),
                                detail = stringResource(R.string.settings_hw_video_decode_detail),
                                checked = hwVideoDecode,
                                onCheckedChange = {
                                    hwVideoDecode = it
                                    ContainerSettings.setHwVideoDecodeEnabled(context, it)
                                    markRestartNeeded()
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_camera),
                                detail = stringResource(R.string.settings_camera_detail),
                                checked = cameraEnabled,
                                onCheckedChange = {
                                    cameraEnabled = it
                                    ContainerSettings.setCameraEnabled(context, it)
                                    markRestartNeeded()
                                },
                            )
                            if (cameraEnabled) {
                                val modeSummary = when (cameraMode) {
                                    VirtualCameraConfig.MODE_LEGACY_YUV -> stringResource(R.string.settings_camera_mode_legacy)
                                    VirtualCameraConfig.MODE_VIRTUAL_IMAGE -> {
                                        val base = stringResource(R.string.settings_camera_mode_image)
                                        if (virtualImageName.isNotEmpty()) "$base ($virtualImageName)" else base
                                    }
                                    VirtualCameraConfig.MODE_VIRTUAL_VIDEO -> {
                                        val base = stringResource(R.string.settings_camera_mode_video)
                                        if (virtualVideoName.isNotEmpty()) "$base ($virtualVideoName)" else base
                                    }
                                    else -> stringResource(R.string.settings_camera_mode_gpu)
                                }
                                AppleHairlineDivider(startIndent = 16.dp)
                                SettingsClickRow(
                                    title = stringResource(R.string.settings_camera_source),
                                    detail = stringResource(R.string.settings_camera_source_detail, modeSummary),
                                    onClick = { showCameraConfigDialog = true },
                                )
                                if (activeDevice.isPhone()
                                    && cameraMode != VirtualCameraConfig.MODE_VIRTUAL_IMAGE
                                    && cameraMode != VirtualCameraConfig.MODE_VIRTUAL_VIDEO
                                ) {
                                    AppleHairlineDivider(startIndent = 16.dp)
                                    SettingsSwitchRow(
                                        title = stringResource(R.string.camera_wide),
                                        detail = stringResource(R.string.camera_wide_detail),
                                        checked = cameraPreferWide,
                                        onCheckedChange = {
                                            cameraPreferWide = it
                                            ContainerSettings.setCameraPreferWideEnabled(context, it)
                                        },
                                    )
                                }
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_bg_audio),
                                detail = stringResource(
                                    if (backgroundAudio) R.string.settings_bg_audio_on
                                    else R.string.settings_bg_audio_off,
                                ),
                                checked = backgroundAudio,
                                onCheckedChange = { enabled ->
                                    backgroundAudio = enabled
                                    ContainerSettings.setBackgroundAudioEnabled(context, enabled)
                                    ContainerKeepAliveService.refreshRingerWatch(appContext)
                                    if (!enabled && !ContainerActivity.hasActiveSession()) {
                                        scope.launch(Dispatchers.IO) {
                                            AudioLink.stopLive()
                                        }
                                    }
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_spoof_cellular_wifi),
                                detail = stringResource(
                                    if (spoofCellularAsWifi) R.string.settings_spoof_cellular_wifi_on
                                    else R.string.settings_spoof_cellular_wifi_off,
                                ),
                                checked = spoofCellularAsWifi,
                                onCheckedChange = { enabled ->
                                    spoofCellularAsWifi = enabled
                                    ContainerSettings.setSpoofCellularAsWifiEnabled(context, enabled)
                                    scope.launch(Dispatchers.IO) {
                                        NetworkLink.refresh()
                                        WifiLink.refresh()
                                    }
                                },
                            )
                            if (activeDevice.isPhone()
                                && android.os.Build.VERSION.SDK_INT >= 36
                                && BluetoothLink.supported(context)
                            ) {
                                AppleHairlineDivider(startIndent = 16.dp)
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_carplay),
                                    detail = stringResource(R.string.settings_carplay_detail),
                                    checked = carPlayEnabled,
                                    onCheckedChange = {
                                        carPlayEnabled = it
                                        ContainerSettings.setCarPlayEnabled(context, it)
                                        markRestartNeeded()
                                    },
                                )
                            }
                        }
                    }

                    SettingsActivity.Page.STORAGE -> {
                        val statsText = storageStats?.let { st ->
                            stringResource(
                                R.string.settings_storage_detail,
                                Setup.bytes(st.runtimeBytes),
                                Setup.bytes(st.appsBytes),
                                Setup.bytes(st.dataBytes),
                                Setup.bytes(st.cacheBytes),
                            )
                        } ?: stringResource(R.string.settings_storage_calculating)

                        SettingsSectionLabel(stringResource(R.string.settings_storage_label))
                        SettingsGroupCard {
                            SettingsClickRow(
                                title = stringResource(R.string.settings_storage_label),
                                detail = statsText,
                                onClick = {
                                    scope.launch {
                                        storageStats = withContext(Dispatchers.IO) {
                                            AppRegistry.computeStorageStats(appContext)
                                        }
                                    }
                                },
                            )
                        }

                        SettingsGroupCard {
                            SettingsClickRow(
                                title = stringResource(R.string.folder_title),
                                detail = if (hasSharedFolder) {
                                    stringResource(R.string.folder_selected, sharedFolderLabel ?: "Android")
                                } else {
                                    stringResource(R.string.folder_detail)
                                },
                                onClick = {
                                    if (hasSharedFolder) {
                                        showFolderOptionsDialog = true
                                    } else {
                                        try {
                                            folderPickerLauncher.launch(null)
                                        } catch (_: ActivityNotFoundException) {
                                            Toast.makeText(context, R.string.folder_no_picker, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                            )
                        }

                        SettingsSectionLabel(stringResource(R.string.settings_storage_manage_group))
                        SettingsGroupCard {
                            SettingsClickRow(
                                title = stringResource(R.string.settings_clear_cache),
                                detail = stringResource(R.string.settings_clear_cache_detail),
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        val freed = AppRegistry.clearContainerCache(appContext)
                                        val updatedStats = AppRegistry.computeStorageStats(appContext)
                                        withContext(Dispatchers.Main) {
                                            storageStats = updatedStats
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.settings_cache_cleared, Setup.bytes(freed)),
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    }
                                },
                            )
                            if (lazyIsStreamed) {
                                AppleHairlineDivider(startIndent = 16.dp)
                                SettingsClickRow(
                                    title = stringResource(R.string.settings_lazy_source),
                                    detail = when {
                                        lazyIsLocal && lazyLocalMissing ->
                                            stringResource(R.string.settings_lazy_source_local_missing)
                                        lazyIsLocal ->
                                            stringResource(R.string.settings_lazy_source_local)
                                        else ->
                                            stringResource(R.string.settings_lazy_source_online)
                                    },
                                    titleColor = if (lazyIsLocal && lazyLocalMissing) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        apple.label
                                    },
                                    onClick = { showLazySourceDialog = true },
                                )
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsClickRow(
                                title = stringResource(R.string.settings_delete_system),
                                detail = if (deletingSystem) {
                                    stringResource(R.string.settings_delete_system_deleting)
                                } else {
                                    stringResource(R.string.settings_delete_system_detail)
                                },
                                titleColor = MaterialTheme.colorScheme.error,
                                onClick = {
                                    if (deletingSystem) return@SettingsClickRow
                                    if (DownloadService.running() || DownloadService.installing() ||
                                        StreamedFirmwareService.isRunning()
                                    ) {
                                        Toast.makeText(
                                            context,
                                            R.string.settings_delete_system_busy,
                                            Toast.LENGTH_LONG,
                                        ).show()
                                        return@SettingsClickRow
                                    }
                                    val home = Kernel.home(appContext)
                                    val hasSystem = Kernel.hasFirmware(appContext) ||
                                        File(home, "root").exists() ||
                                        File(home, "firmware").exists()
                                    if (!hasSystem) {
                                        Toast.makeText(
                                            context,
                                            R.string.settings_delete_system_not_installed,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        return@SettingsClickRow
                                    }
                                    deleteSystemWasRunning = Kernel.isRunning(appContext)
                                    showDeleteSystemConfirm = true
                                },
                            )
                        }
                    }

                    SettingsActivity.Page.DEVELOPER -> {
                        SettingsSectionLabel(stringResource(R.string.settings_dev_group))
                        SettingsGroupCard {
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_dev_bridge),
                                detail = stringResource(R.string.settings_dev_bridge_detail),
                                checked = devBridgeEnabled,
                                onCheckedChange = { on ->
                                    devBridgeEnabled = on
                                    ContainerSettings.setDevBridgeEnabled(context, on)
                                    if (on) {
                                        devError = null
                                        if (Build.VERSION.SDK_INT >= 33 &&
                                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                        ) {
                                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        DevBridgeService.start(context)
                                    } else {
                                        devError = null
                                        DevBridgeService.stop(context)
                                        devRunning = false
                                        devEndpoint = DevBridgeService.bindSummary(context)
                                    }
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_dev_lan),
                                detail = stringResource(R.string.settings_dev_lan_detail),
                                checked = devLanAllowed,
                                onCheckedChange = { allowed ->
                                    devLanAllowed = allowed
                                    ContainerSettings.setDevBridgeLanAllowed(context, allowed)
                                    DevBridgeService.restartIfRunning(context)
                                    devEndpoint = DevBridgeService.bindSummary(context)
                                    devRunning = DevBridgeService.isRunning()
                                },
                            )
                        }

                        if (devError != null) {
                            Text(
                                text = stringResource(R.string.settings_dev_start_failed, devError ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = IpaBoxThemeTokens.status.error,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }

                        if (devBridgeEnabled || devRunning) {
                            val port = ContainerSettings.DEV_BRIDGE_PORT
                            val noLanIp = devLanAllowed && devEndpoint.startsWith("0.0.0.0:")
                            val hostOnly = devEndpoint.substringBefore(':')
                            val consoleUrl = if (devLanAllowed) "http://$devEndpoint" else "http://127.0.0.1:$port"
                            val cmdSnippet = if (devLanAllowed && !noLanIp) {
                                "curl -fsSL $consoleUrl/tools/ipabox-dev -o ~/.local/bin/ipabox-dev && chmod +x ~/.local/bin/ipabox-dev\n" +
                                    "ipabox-dev --host $hostOnly --token $devToken build-run --project App.xcodeproj --scheme App"
                            } else {
                                "adb forward tcp:$port tcp:$port\n" +
                                    "curl -fsSL http://127.0.0.1:$port/tools/ipabox-dev -o ~/.local/bin/ipabox-dev && chmod +x ~/.local/bin/ipabox-dev\n" +
                                    "ipabox-dev build-run --project App.xcodeproj --scheme App"
                            }
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(16.dp),
                                ) {
                                    Text(
                                        text = stringResource(
                                            R.string.settings_dev_endpoint,
                                            if (devRunning) devEndpoint else stringResource(R.string.gpu_checking),
                                        ),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (noLanIp) IpaBoxThemeTokens.status.warning else IpaBoxThemeTokens.status.ok,
                                    )
                                    Text(
                                        text = when {
                                            noLanIp -> stringResource(R.string.settings_dev_no_lan_ip)
                                            devLanAllowed -> stringResource(R.string.settings_dev_console_url, consoleUrl)
                                            else -> stringResource(R.string.settings_dev_usb_hint, port)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (noLanIp) IpaBoxThemeTokens.status.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.settings_dev_token_label, devToken),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                        AppleTintedButton(
                                            onClick = {
                                                context.getSystemService(ClipboardManager::class.java)
                                                    ?.setPrimaryClip(ClipData.newPlainText("ipabox-token", devToken))
                                                Toast.makeText(context, R.string.settings_dev_token_copied, Toast.LENGTH_SHORT).show()
                                            },
                                            pill = true,
                                            modifier = Modifier.heightIn(min = 38.dp),
                                        ) {
                                            Text(stringResource(R.string.settings_dev_copy_token))
                                        }
                                    }
                                    SelectionContainer {
                                        Text(
                                            text = cmdSnippet,
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        AppleTintedButton(
                                            onClick = {
                                                context.getSystemService(ClipboardManager::class.java)
                                                    ?.setPrimaryClip(ClipData.newPlainText("ipabox-dev", cmdSnippet))
                                                Toast.makeText(context, R.string.phantom_copied, Toast.LENGTH_SHORT).show()
                                            },
                                            pill = true,
                                            modifier = Modifier.heightIn(min = 38.dp),
                                        ) {
                                            Text(stringResource(R.string.settings_dev_copy))
                                        }
                                        AppleTintedButton(
                                            onClick = {
                                                devToken = ContainerSettings.regenerateDevBridgeToken(context)
                                                DevBridgeService.restartIfRunning(context)
                                                Toast.makeText(context, R.string.settings_dev_token_regenerated, Toast.LENGTH_SHORT).show()
                                            },
                                            pill = true,
                                            modifier = Modifier.heightIn(min = 38.dp),
                                        ) {
                                            Text(stringResource(R.string.settings_dev_regen_token))
                                        }
                                        AppleTintedButton(
                                            onClick = {
                                                if (devRunning) DevBridgeService.restartIfRunning(context)
                                                else if (devBridgeEnabled) DevBridgeService.start(context)
                                                val ip = DevBridgeService.lanIp(context)
                                                devEndpoint = if (devLanAllowed) {
                                                    "${ip ?: "0.0.0.0"}:$port"
                                                } else {
                                                    "127.0.0.1:$port"
                                                }
                                                devRunning = DevBridgeService.isRunning()
                                                devError = DevBridgeService.lastError()
                                            },
                                            pill = true,
                                            modifier = Modifier.heightIn(min = 38.dp),
                                        ) {
                                            Text(stringResource(R.string.settings_dev_refresh_addr))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsActivity.Page.DIAGNOSTICS -> {
                        SettingsSectionLabel(stringResource(R.string.settings_cat_diagnostics))
                        SettingsGroupCard {
                            SettingsClickRow(
                                title = stringResource(R.string.diag_title),
                                detail = stringResource(R.string.diag_detail),
                                onClick = {
                                    bootDiagText = buildBootDiagnosticsText(context)
                                    showBootDiagDialog = true
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsClickRow(
                                title = stringResource(R.string.exit_title),
                                detail = stringResource(R.string.exit_detail),
                                onClick = {
                                    exitReportSnapshot = ExitReport.read(appContext)
                                    showExitReportDialog = true
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsSwitchRow(
                                title = stringResource(R.string.rebuild_icons),
                                detail = stringResource(R.string.rebuild_icons_detail),
                                checked = rebuildIcons,
                                onCheckedChange = { checked ->
                                    rebuildIcons = checked
                                    ContainerSettings.setRebuildIconsRequested(appContext, activeDevice.model, checked)
                                },
                            )
                            if (Kernel.hasFirmware(appContext)) {
                                AppleHairlineDivider(startIndent = 16.dp)
                                SettingsClickRow(
                                    title = stringResource(R.string.repair_perms),
                                    detail = stringResource(R.string.repair_perms_detail),
                                    onClick = {
                                        if (repairingPermissions || startingSafeMode || shuttingDown || deletingSystem || restartingContainer) {
                                            return@SettingsClickRow
                                        }
                                        if (DownloadService.running() || DownloadService.installing() || InstallProgressStore.hasActiveInstalls()) {
                                            Toast.makeText(context, R.string.settings_shutdown_busy, Toast.LENGTH_LONG).show()
                                            return@SettingsClickRow
                                        }
                                        showRepairPermsConfirm = true
                                    },
                                )
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsClickRow(
                                title = stringResource(R.string.crashes_title),
                                detail = stringResource(R.string.crashes_detail),
                                onClick = {
                                    crashesText = null
                                    showCrashesDialog = true
                                    scope.launch(Dispatchers.IO) {
                                        val loaded = try {
                                            val found = AppCrashes.read(File(Kernel.home(appContext), "ikernel.log"))
                                            buildString {
                                                append(
                                                    context.getString(
                                                        R.string.crashes_scope,
                                                        AppCrashes.GROUPS,
                                                        AppCrashes.LIMIT / 1024,
                                                    ),
                                                )
                                                if (found.isEmpty()) {
                                                    append("\n\n").append(context.getString(R.string.crashes_empty))
                                                } else {
                                                    for (e in found) {
                                                        append("\n\n").append(
                                                            context.getString(
                                                                if (e.extension) R.string.crashes_extension else R.string.crashes_app,
                                                                e.process,
                                                                e.signal,
                                                                e.count,
                                                            ),
                                                        )
                                                    }
                                                }
                                            }
                                        } catch (_: IOException) {
                                            context.getString(R.string.crashes_failed)
                                        }
                                        withContext(Dispatchers.Main) {
                                            crashesText = loaded
                                        }
                                    }
                                },
                            )
                        }
                    }

                    SettingsActivity.Page.UPDATES -> {
                        SettingsGroupCard {
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_beta_channel),
                                detail = stringResource(R.string.settings_beta_channel_detail),
                                checked = betaChannel,
                                onCheckedChange = { enabled ->
                                    betaChannel = enabled
                                    UpdateChecker.setBetaChannelEnabled(appContext, enabled)
                                    updateDetail = null
                                    updateError = null
                                },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            val updDetail = when {
                                checkingUpdate -> stringResource(R.string.update_checking)
                                updateError != null -> stringResource(R.string.update_check_failed, updateError ?: "")
                                updateDetail != null -> updateDetail
                                else -> stringResource(
                                    if (betaChannel) R.string.settings_check_update_detail_beta else R.string.settings_check_update_detail,
                                    version,
                                )
                            }
                            val updColor = if (updateError != null) {
                                IpaBoxThemeTokens.status.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            SettingsClickRow(
                                title = stringResource(R.string.settings_check_update),
                                detail = updDetail,
                                detailColor = updColor,
                                onClick = {
                                    if (checkingUpdate) return@SettingsClickRow
                                    checkingUpdate = true
                                    updateError = null
                                    scope.launch {
                                        try {
                                            val rel = withContext(Dispatchers.IO) { UpdateChecker.check(appContext) }
                                            checkingUpdate = false
                                            if (rel.isNewer) {
                                                updateDetail = context.getString(R.string.update_found_short, rel.tag)
                                                availableUpdate = rel
                                            } else {
                                                val msg = context.getString(R.string.update_up_to_date, version)
                                                updateDetail = msg
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        } catch (e: Exception) {
                                            checkingUpdate = false
                                            updateError = e.message ?: e.javaClass.simpleName
                                        }
                                    }
                                },
                            )
                        }
                    }

                    SettingsActivity.Page.ABOUT -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                        ) {
                            AndroidView(
                                factory = { ctx ->
                                    ImageView(ctx).apply {
                                        setImageDrawable(ctx.applicationInfo.loadIcon(ctx.packageManager))
                                    }
                                },
                                modifier = Modifier.size(88.dp),
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = stringResource(R.string.settings_version, version),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = stringResource(R.string.about_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.about_firmware),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        SettingsGroupCard {
                            SettingsClickRow(
                                title = stringResource(R.string.settings_licenses),
                                detail = "GPL-3.0-or-later",
                                onClick = { onNavigate(SettingsActivity.Page.LICENSES, null) },
                            )
                        }
                    }

                    SettingsActivity.Page.LICENSES -> {
                        Text(
                            text = stringResource(R.string.licenses_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        SettingsGroupCard {
                            SettingsClickRow(
                                title = stringResource(R.string.licenses_gpl),
                                detail = "GPL-3.0-or-later",
                                onClick = { onNavigate(SettingsActivity.Page.TEXT, "LICENSE") },
                            )
                            if (hasAsset(context, "NOTICES.txt")) {
                                AppleHairlineDivider(startIndent = 16.dp)
                                SettingsClickRow(
                                    title = stringResource(R.string.licenses_notices),
                                    detail = null,
                                    onClick = { onNavigate(SettingsActivity.Page.TEXT, "NOTICES.txt") },
                                )
                            }
                        }

                        SettingsSectionLabel(stringResource(R.string.licenses_components))
                        SettingsGroupCard {
                            SettingsClickRow(
                                title = "iDroid (tiann/iDroid)",
                                detail = "GPL-3.0-or-later",
                                onClick = { openUrl(context, "https://github.com/tiann/iDroid") },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsClickRow(
                                title = "reims-vgpu",
                                detail = "GPL-2.0-or-later OR LGPL-3.0-or-later",
                                onClick = { openUrl(context, "https://github.com/steelbrain/reims-vgpu") },
                            )
                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsClickRow(
                                title = "metal2vulkan",
                                detail = "GPL-2.0-or-later OR LGPL-3.0-or-later",
                                onClick = { openUrl(context, "https://github.com/steelbrain/metal2vulkan") },
                            )
                        }
                    }

                    SettingsActivity.Page.TEXT -> {
                        val assetName = activeAsset ?: "LICENSE"
                        val content = remember(assetName) { readAsset(context, assetName) }
                        SelectionContainer {
                            Text(
                                text = content,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                    }
                }
                    }
                if (activeIsEmbeddedMain) {
                    AppleScrollTopBarOverlay(
                        title = activeTitle,
                        scrolled = mainScroll.value > 44,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = pendingRestart || restartingContainer,
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            AppleRestartBanner(
                text = stringResource(
                    if (restartingContainer) R.string.settings_restarting
                    else R.string.settings_restart_banner_text,
                ),
                actionLabel = stringResource(
                    if (restartingContainer) R.string.settings_restarting
                    else R.string.settings_restart_action,
                ),
                busy = restartingContainer,
                onRestart = triggerContainerRestart,
                onDismiss = { pendingRestart = false },
                modifier = if (isEmbeddedMain) {
                    Modifier.padding(bottom = bannerBottomPad)
                } else {
                    Modifier.navigationBarsPadding()
                },
            )
        }
    }

    availableUpdate?.let { info ->
        UpdateDialog(
            info = info,
            currentVersion = version,
            allowSkip = false,
            onDismiss = { availableUpdate = null },
        )
    }

    if (showLazySourceDialog) {
        val actions = mutableListOf(
            AppleAlertAction(
                label = stringResource(R.string.settings_lazy_source_relink),
                bold = true,
                onClick = {
                    showLazySourceDialog = false
                    lazyIpswPickerLauncher.launch(arrayOf("*/*"))
                },
            ),
        )
        if (lazyIsLocal) {
            actions.add(
                AppleAlertAction(
                    label = stringResource(R.string.settings_lazy_source_switch_online),
                    onClick = {
                        showLazySourceDialog = false
                        scope.launch(Dispatchers.IO) {
                            LazyStore.switchToOnlineStream(appContext)
                            withContext(Dispatchers.Main) {
                                lazyIsLocal = LazyStore.isLocalIpswSource(appContext)
                                lazyLocalMissing = LazyStore.isLocalIpswMissing()
                                Toast.makeText(
                                    context,
                                    R.string.settings_lazy_source_updated,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                ),
            )
        }
        actions.add(
            AppleAlertAction(
                label = stringResource(android.R.string.cancel),
                onClick = { showLazySourceDialog = false },
            ),
        )
        AppleAlertDialog(
            onDismissRequest = { showLazySourceDialog = false },
            title = stringResource(R.string.settings_lazy_source),
            message = stringResource(R.string.settings_lazy_source_desc),
            actions = actions,
        )
    }

    if (showDeleteSystemConfirm) {
        val systemBytes = storageStats?.let { it.runtimeBytes + it.appsBytes + it.dataBytes } ?: 0L
        val sizeLabel = if (systemBytes > 0L) Setup.bytes(systemBytes) else "iOS"
        val body = buildString {
            append(stringResource(R.string.settings_delete_system_confirm_body))
            if (deleteSystemWasRunning) {
                append("\n\n")
                append(stringResource(R.string.settings_delete_system_confirm_running))
            }
        }
        AppleAlertDialog(
            onDismissRequest = { showDeleteSystemConfirm = false },
            title = stringResource(R.string.settings_delete_system_confirm_title, sizeLabel),
            message = body,
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { showDeleteSystemConfirm = false },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.settings_delete_system_action),
                    bold = true,
                    destructive = true,
                    onClick = {
                        showDeleteSystemConfirm = false
                        deletingSystem = true
                        scope.launch(Dispatchers.IO) {
                            val beforeFree = Setup.freeStorage(appContext)
                            val fallbackBytes = storageStats?.let {
                                it.runtimeBytes + it.appsBytes + it.dataBytes
                            } ?: 0L
                            val moved = Kernel.deleteSystem(appContext)
                            val cleared = Kernel.finishDeleting(appContext)
                            val deltaFree = (Setup.freeStorage(appContext) - beforeFree).coerceAtLeast(0L)
                            val freed = if (deltaFree > 0L) deltaFree else fallbackBytes
                            val updatedStats = AppRegistry.computeStorageStats(appContext)
                            withContext(Dispatchers.Main) {
                                storageStats = updatedStats
                                deletingSystem = false
                                val msg = if (moved && cleared) {
                                    context.getString(R.string.settings_delete_system_done, Setup.bytes(freed))
                                } else {
                                    context.getString(R.string.settings_delete_system_failed)
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                ),
            ),
        )
    }

    if (showCameraConfigDialog) {
        VirtualCameraConfigDialog(
            mode = cameraMode,
            imageName = virtualImageName,
            videoName = virtualVideoName,
            rotation = cameraRotation,
            mirror = cameraMirror,
            scaleMode = cameraScaleMode,
            onModeChange = { next ->
                if (cameraMode != next) {
                    cameraMode = next
                    VirtualCameraConfig.setMode(appContext, next)
                    ContainerActivity.reloadCameraSource()
                }
            },
            onPickImage = { virtualImagePickerLauncher.launch(arrayOf("image/*")) },
            onClearImage = {
                VirtualCameraConfig.clearMedia(appContext, false)
                virtualImageName = ""
                ContainerActivity.reloadCameraSource()
            },
            onPickVideo = { virtualVideoPickerLauncher.launch(arrayOf("video/*")) },
            onClearVideo = {
                VirtualCameraConfig.clearMedia(appContext, true)
                virtualVideoName = ""
                ContainerActivity.reloadCameraSource()
            },
            onRotationChange = { rot ->
                if (cameraRotation != rot) {
                    cameraRotation = rot
                    VirtualCameraConfig.setExtraRotation(appContext, rot)
                    ContainerActivity.reloadCameraSource()
                }
            },
            onMirrorChange = { m ->
                if (cameraMirror != m) {
                    cameraMirror = m
                    VirtualCameraConfig.setMirror(appContext, m)
                    ContainerActivity.reloadCameraSource()
                }
            },
            onScaleChange = { s ->
                if (cameraScaleMode != s) {
                    cameraScaleMode = s
                    VirtualCameraConfig.setScaleMode(appContext, s)
                    ContainerActivity.reloadCameraSource()
                }
            },
            onDismiss = { showCameraConfigDialog = false },
        )
    }

    if (showTurnipDialog) {
        val turnipModes = listOf(
            ContainerSettings.TURNIP_SAFE,
            ContainerSettings.TURNIP_UBWC_HINT,
            ContainerSettings.TURNIP_UBWC,
            ContainerSettings.TURNIP_SYSMEM,
        )
        AppleAlertDialog(
            onDismissRequest = { showTurnipDialog = false },
            title = stringResource(R.string.settings_turnip_mode),
            wide = true,
            content = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    turnipModes.forEach { mode ->
                        AppleCheckmarkRow(
                            title = stringResource(turnipModeLabelRes(mode)),
                            selected = turnipMode == mode,
                            onClick = {
                                if (turnipMode != mode) {
                                    turnipMode = mode
                                    ContainerSettings.setTurnipMode(context, mode)
                                    markRestartNeeded()
                                }
                                showTurnipDialog = false
                            },
                        )
                    }
                }
            },
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { showTurnipDialog = false },
                ),
            ),
        )
    }

    if (showDisplayZoomDialog) {
        AppleAlertDialog(
            onDismissRequest = { showDisplayZoomDialog = false },
            title = stringResource(R.string.phone_zoom),
            wide = true,
            content = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    (listOf(PhoneDisplay.IPHONE_14) + PhoneDisplay.WIDTHS.toList()).forEach { pts ->
                        val optionLabel = if (pts == PhoneDisplay.IPHONE_14) {
                            stringResource(R.string.phone_points_iphone14)
                        } else {
                            val optionBase = stringResource(R.string.phone_points, pts)
                            if (PhoneDisplay.preview(context, pts, 3).nativeFit()) {
                                "$optionBase · ${stringResource(R.string.phone_points_native)}"
                            } else {
                                optionBase
                            }
                        }
                        AppleCheckmarkRow(
                            title = optionLabel,
                            selected = displayPoints == pts,
                            onClick = {
                                if (displayPoints != pts) {
                                    displayPoints = pts
                                    ContainerSettings.setDisplayPoints(context, pts)
                                    markRestartNeeded()
                                }
                                showDisplayZoomDialog = false
                            },
                        )
                    }
                }
            },
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { showDisplayZoomDialog = false },
                ),
            ),
        )
    }

    if (showDeviceSwitchDialog) {
        ContainerDeviceSwitchDialog(
            currentDevice = activeDevice,
            context = appContext,
            onSelect = { target ->
                showDeviceSwitchDialog = false
                if (target == activeDevice) return@ContainerDeviceSwitchDialog
                if (DownloadService.running() || DownloadService.installing()) {
                    Toast.makeText(
                        context,
                        R.string.settings_container_device_switch_busy,
                        Toast.LENGTH_LONG,
                    ).show()
                    return@ContainerDeviceSwitchDialog
                }
                scope.launch(Dispatchers.IO) {
                    Kernel.switchDevice(appContext, target)
                    val needSetup = Setup.needed(appContext)
                    val nextModel = ContainerSettings.getDeviceModel(appContext)
                    withContext(Dispatchers.Main) {
                        activeDevice = target
                        deviceModel = nextModel
                        customSerial = Kernel.serial(appContext)
                        defaultSerial = Kernel.defaultSerial(appContext)
                        storageStats = null
                        pendingRestart = false
                        onSettingsChanged()
                        Toast.makeText(
                            context,
                            context.getString(
                                R.string.settings_container_device_switched,
                                "${target.kind} (${target.system})",
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                        if (needSetup) {
                            context.startActivity(Intent(context, SetupActivity::class.java))
                        }
                    }
                }
            },
            onDismiss = { showDeviceSwitchDialog = false },
        )
    }

    if (showDeviceModelDialog) {
        DeviceModelPickerDialog(
            currentModel = deviceModel,
            onSelect = { next ->
                if (deviceModel != next) {
                    deviceModel = next
                    ContainerSettings.setDeviceModel(context, next)
                    markRestartNeeded()
                }
                showDeviceModelDialog = false
            },
            onDismiss = { showDeviceModelDialog = false },
        )
    }

    if (showSerialDialog) {
        SerialNumberDialog(
            systemName = activeDevice.system,
            currentCustom = customSerial,
            defaultSerial = defaultSerial,
            onSave = { next ->
                try {
                    Kernel.setSerial(appContext, next)
                    customSerial = Kernel.serial(appContext)
                    defaultSerial = Kernel.defaultSerial(appContext)
                    markRestartNeeded()
                    Toast.makeText(
                        context,
                        context.getString(R.string.settings_serial_saved, activeDevice.system),
                        Toast.LENGTH_SHORT,
                    ).show()
                    showSerialDialog = false
                } catch (e: IOException) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.settings_serial_failed, e.message ?: "error"),
                        Toast.LENGTH_LONG,
                    ).show()
                } catch (e: IllegalArgumentException) {
                    Toast.makeText(context, R.string.settings_serial_invalid, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showSerialDialog = false },
        )
    }

    if (showShutdownConfirm) {
        AppleAlertDialog(
            onDismissRequest = { showShutdownConfirm = false },
            title = stringResource(R.string.settings_shutdown_confirm_title),
            message = stringResource(R.string.settings_shutdown_confirm_body),
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { showShutdownConfirm = false },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.settings_shutdown_action),
                    bold = true,
                    destructive = true,
                    onClick = {
                        showShutdownConfirm = false
                        shuttingDown = true
                        scope.launch(Dispatchers.IO) {
                            Kernel.shutdown(appContext)
                            ContainerActivity.finishAllTasks()
                            withContext(Dispatchers.Main) {
                                shuttingDown = false
                                pendingRestart = false
                                Toast.makeText(context, R.string.settings_shutdown_done, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                ),
            ),
        )
    }

    if (showSafeModeConfirm) {
        AppleAlertDialog(
            onDismissRequest = { showSafeModeConfirm = false },
            title = stringResource(R.string.settings_safe_mode_confirm_title),
            message = stringResource(R.string.settings_safe_mode_confirm_body),
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { showSafeModeConfirm = false },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.settings_safe_mode_action),
                    bold = true,
                    onClick = {
                        showSafeModeConfirm = false
                        startingSafeMode = true
                        scope.launch(Dispatchers.IO) {
                            ContainerActivity.finishAllTasks()
                            var errMsg: String? = null
                            val state = try {
                                Kernel.safeBoot(appContext)
                            } catch (e: IOException) {
                                errMsg = e.message ?: "unknown"
                                Kernel.State.FAILED
                            }
                            withContext(Dispatchers.Main) {
                                startingSafeMode = false
                                if (state == Kernel.State.RUNNING) {
                                    Toast.makeText(context, R.string.settings_safe_mode_started, Toast.LENGTH_SHORT).show()
                                    onExit()
                                } else {
                                    Toast.makeText(
                                        context,
                                        context.getString(
                                            R.string.settings_safe_mode_failed,
                                            errMsg ?: context.getString(R.string.status_failed),
                                        ),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                        }
                    },
                ),
            ),
        )
    }

    if (showRepairPermsConfirm) {
        AppleAlertDialog(
            onDismissRequest = { showRepairPermsConfirm = false },
            title = stringResource(R.string.repair_perms),
            message = stringResource(R.string.repair_perms_confirm_message),
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { showRepairPermsConfirm = false },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.repair_perms_action),
                    bold = true,
                    onClick = {
                        showRepairPermsConfirm = false
                        repairingPermissions = true
                        scope.launch(Dispatchers.IO) {
                            var repaired = -1
                            var skipped = 0
                            var error: String? = null
                            try {
                                val home = Kernel.home(appContext)
                                val root = File(home, "root")
                                val fwprep = File(appContext.applicationInfo.nativeLibraryDir, "libfwprep.so")
                                if (!fwprep.exists()) throw IOException("libfwprep.so missing")
                                if (!root.isDirectory) throw IOException("root directory missing")
                                if (DownloadService.running() || DownloadService.installing()) {
                                    throw IOException(appContext.getString(R.string.settings_shutdown_busy))
                                }
                                val parsed = intArrayOf(-1, 0)
                                val procErr = arrayOfNulls<String>(1)
                                IpaInstaller.between {
                                    Kernel.runOfflineMaintenance(appContext) {
                                        val logFile = File(home, "fwprep-perms.log")
                                        val p = ProcessBuilder(*Pin.wrap(fwprep.path, "repair-perms", "-root", root.path))
                                            .redirectError(logFile)
                                            .start()
                                        var lastError: String? = null
                                        BufferedReader(InputStreamReader(p.inputStream)).use { br ->
                                            while (true) {
                                                val line = br.readLine() ?: break
                                                if (line.startsWith("repaired ")) {
                                                    val parts = line.trim().split(Regex("\\s+"))
                                                    try {
                                                        if (parts.size >= 2) parsed[0] = parts[1].toInt()
                                                        if (parts.size >= 4 && parts[2] == "skipped") {
                                                            parsed[1] = parts[3].toInt()
                                                        }
                                                    } catch (_: NumberFormatException) {
                                                    }
                                                } else if (line.startsWith("error ")) {
                                                    lastError = line.substring("error ".length).trim()
                                                }
                                            }
                                        }
                                        val exit = p.waitFor()
                                        if (exit != 0) {
                                            procErr[0] = lastError ?: "fwprep exited with $exit"
                                        }
                                        null
                                    }
                                }
                                if (procErr[0] != null) {
                                    error = procErr[0]
                                } else {
                                    repaired = maxOf(0, parsed[0])
                                    skipped = maxOf(0, parsed[1])
                                }
                            } catch (e: InterruptedException) {
                                Thread.currentThread().interrupt()
                                error = e.message ?: "interrupted"
                            } catch (e: ExecutionException) {
                                val cause = e.cause ?: e
                                error = cause.message ?: cause.javaClass.simpleName
                            } catch (e: Exception) {
                                error = e.message ?: e.javaClass.simpleName
                            }
                            val finalRepaired = repaired
                            val finalSkipped = skipped
                            val finalError = error
                            withContext(Dispatchers.Main) {
                                repairingPermissions = false
                                pendingRestart = false
                                repairPermsResult = if (finalError != null) {
                                    context.getString(R.string.repair_perms_failed, finalError) to false
                                } else {
                                    val msg = when {
                                        finalRepaired > 0 && finalSkipped > 0 ->
                                            context.getString(R.string.repair_perms_done_updated_skipped, finalRepaired, finalSkipped)
                                        finalRepaired > 0 ->
                                            context.getString(R.string.repair_perms_done_updated, finalRepaired)
                                        finalSkipped > 0 ->
                                            context.getString(R.string.repair_perms_done_skipped, finalSkipped)
                                        else ->
                                            context.getString(R.string.repair_perms_done_clean)
                                    }
                                    msg to true
                                }
                            }
                        }
                    },
                ),
            ),
        )
    }

    if (repairingPermissions) {
        AppleAlertDialog(
            onDismissRequest = {},
            dismissOnClickOutside = false,
            title = stringResource(R.string.repair_perms),
            content = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    AppleActivityIndicator(size = 20.dp, color = apple.accent)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.repair_perms_running),
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.label,
                    )
                }
            },
            actions = emptyList(),
        )
    }

    repairPermsResult?.let { (message, canRestart) ->
        AppleAlertDialog(
            onDismissRequest = { repairPermsResult = null },
            title = stringResource(R.string.repair_perms),
            message = message,
            actions = if (canRestart) {
                listOf(
                    AppleAlertAction(
                        label = stringResource(R.string.repair_perms_later),
                        onClick = { repairPermsResult = null },
                    ),
                    AppleAlertAction(
                        label = stringResource(R.string.repair_perms_restart),
                        bold = true,
                        onClick = {
                            repairPermsResult = null
                            triggerContainerRestart()
                        },
                    ),
                )
            } else {
                listOf(
                    AppleAlertAction(
                        label = stringResource(android.R.string.ok),
                        bold = true,
                        onClick = { repairPermsResult = null },
                    ),
                )
            },
        )
    }

    if (showFolderOptionsDialog) {
        AppleAlertDialog(
            onDismissRequest = { showFolderOptionsDialog = false },
            title = stringResource(R.string.folder_title),
            message = stringResource(R.string.folder_detail),
            wide = true,
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.ok),
                    bold = true,
                    onClick = {
                        showFolderOptionsDialog = false
                        try {
                            folderPickerLauncher.launch(null)
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, R.string.folder_no_picker, Toast.LENGTH_SHORT).show()
                        }
                    },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.folder_stop),
                    destructive = true,
                    onClick = {
                        showFolderOptionsDialog = false
                        scope.launch(Dispatchers.IO) {
                            AndroidFolder.setTreeUri(appContext, null)
                            withContext(Dispatchers.Main) {
                                hasSharedFolder = false
                                sharedFolderLabel = null
                                Toast.makeText(context, R.string.folder_stopped, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                ),
                AppleAlertAction(
                    label = stringResource(android.R.string.cancel),
                    onClick = { showFolderOptionsDialog = false },
                ),
            ),
        )
    }

    if (showBootDiagDialog) {
        AppleAlertDialog(
            onDismissRequest = { showBootDiagDialog = false },
            title = stringResource(R.string.diag_title),
            wide = true,
            content = {
                SelectionContainer {
                    Text(
                        text = bootDiagText,
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.label,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    )
                }
            },
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.ok),
                    bold = true,
                    onClick = { showBootDiagDialog = false },
                ),
            ),
        )
    }

    if (showExitReportDialog) {
        val snap = exitReportSnapshot
        AppleAlertDialog(
            onDismissRequest = { showExitReportDialog = false },
            title = stringResource(R.string.exit_title),
            message = if (snap == null) stringResource(R.string.exit_empty) else null,
            wide = snap != null,
            content = if (snap != null) {
                {
                    SelectionContainer {
                        Text(
                            text = snap.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = apple.label,
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            } else null,
            actions = if (snap != null) {
                listOf(
                    AppleAlertAction(
                        label = stringResource(R.string.exit_share),
                        bold = true,
                        onClick = {
                            showExitReportDialog = false
                            LogShare.shareSummary(activity, snap.text)
                        },
                    ),
                    AppleAlertAction(
                        label = stringResource(R.string.exit_clear),
                        destructive = true,
                        onClick = {
                            ExitReport.clear(appContext, snap.id)
                            showExitReportDialog = false
                        },
                    ),
                    AppleAlertAction(
                        label = stringResource(android.R.string.cancel),
                        onClick = { showExitReportDialog = false },
                    ),
                )
            } else {
                listOf(
                    AppleAlertAction(
                        label = stringResource(android.R.string.ok),
                        bold = true,
                        onClick = { showExitReportDialog = false },
                    ),
                )
            },
        )
    }

    if (showCrashesDialog) {
        AppleAlertDialog(
            onDismissRequest = { showCrashesDialog = false },
            title = stringResource(R.string.crashes_title),
            wide = true,
            content = {
                SelectionContainer {
                    Text(
                        text = crashesText ?: stringResource(R.string.crashes_reading),
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.label,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    )
                }
            },
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(android.R.string.ok),
                    bold = true,
                    onClick = { showCrashesDialog = false },
                ),
            ),
        )
    }

    if (showHiddenAppsDialog) {
        ManageHiddenAppsDialog(
            userApps = hiddenDialogUserApps,
            systemApps = hiddenDialogSystemApps,
            hiddenApps = hiddenApps,
            onToggleHidden = { app, hidden ->
                ContainerSettings.setAppHidden(appContext, app.bundleId, hidden)
                hiddenApps = if (hidden) hiddenApps + app.bundleId else hiddenApps - app.bundleId
                onSettingsChanged()
            },
            onRestoreAll = {
                ContainerSettings.clearHiddenApps(appContext)
                hiddenApps = emptySet()
                onSettingsChanged()
            },
            onDismiss = { showHiddenAppsDialog = false },
        )
    }
}

@Composable
internal fun ContainerDeviceSwitchDialog(
    currentDevice: ContainerDevice,
    context: Context,
    onSelect: (ContainerDevice) -> Unit,
    onDismiss: () -> Unit,
) {
    val activeTag = stringResource(R.string.setup_device_current)
    val installedTag = stringResource(R.string.setup_device_installed)
    val notInstalledTag = stringResource(R.string.setup_device_not_installed)
    val apple = IpaBoxThemeTokens.apple
    AppleAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_container_device_switch_title),
        message = stringResource(R.string.settings_container_device_switch_desc),
        wide = true,
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                listOf(ContainerDevice.PHONE, ContainerDevice.PAD).forEachIndexed { idx, dev ->
                    val isCurrent = currentDevice == dev
                    val isInstalled = remember(dev, currentDevice) { dev.isInstalled(context) }
                    val stateLabel = when {
                        isCurrent -> activeTag
                        isInstalled -> installedTag
                        else -> notInstalledTag
                    }
                    if (idx > 0) AppleHairlineDivider(startIndent = 16.dp)
                    AppleCheckmarkRow(
                        title = "${dev.name} · ${dev.system} ${dev.version}",
                        subtitle = "${dev.model} · $stateLabel",
                        selected = isCurrent,
                        onClick = { onSelect(dev) },
                    )
                }
            }
        },
        actions = listOf(
            AppleAlertAction(
                label = stringResource(android.R.string.cancel),
                onClick = onDismiss,
            ),
        ),
    )
}

@Composable
internal fun DeviceModelPickerDialog(
    currentModel: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val modelPresets = listOf(
        "iPhone14,7" to "A15",
        "iPhone15,2" to "A16 · 120Hz",
        "iPhone15,3" to "A16 · 120Hz",
        "iPhone16,1" to "A17 Pro · 120Hz",
        "iPhone16,2" to "A17 Pro · 120Hz",
        "iPhone17,1" to "A18 Pro · 120Hz",
        "iPhone17,2" to "A18 Pro · 120Hz",
        "iPhone18,1" to "A19 Pro · 120Hz",
        "iPhone18,2" to "A19 Pro · 120Hz",
        "iPhone18,4" to "A19 Pro · 120Hz",
        "iPhone18,5" to "A19",
        "iPhone19,2" to "A20 Pro · 120Hz",
        "iPhone19,3" to "A20 Pro · 120Hz",
        "iPhone19,4" to "A20 Pro · 120Hz",
        "iPad14,1" to "A15",
        "iPad14,6" to "M2 · 120Hz",
        "iPad16,1" to "A17 Pro",
        "iPad16,3" to "M4 · 120Hz",
        "iPad16,6" to "M4 · 120Hz",
        "iPad16,8" to "M4",
        "iPad17,1" to "M5 · 120Hz",
        "iPad17,3" to "M5 · 120Hz",
        "iPad19,1" to "A20 Pro",
    )
    val context = LocalContext.current
    val defaultModel = remember(context) { ContainerSettings.defaultDeviceModel(context) }
    var customInput by remember(currentModel) { mutableStateOf(currentModel) }
    var customError by remember(currentModel) { mutableStateOf(false) }
    val defaultTag = stringResource(R.string.settings_device_model_default_tag)
    AppleAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_device_model),
        message = stringResource(R.string.settings_device_model_detail),
        wide = true,
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                modelPresets.forEachIndexed { idx, (id, chip) ->
                    val label = buildString {
                        append(ContainerSettings.deviceModelDisplayName(id))
                        append(" (").append(id).append(" · ").append(chip)
                        if (id == defaultModel) {
                            append(" · ").append(defaultTag)
                        }
                        append(')')
                    }
                    if (idx > 0) AppleHairlineDivider(startIndent = 16.dp)
                    AppleCheckmarkRow(
                        title = label,
                        selected = currentModel == id,
                        onClick = { onSelect(id) },
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                AppleHairlineDivider(startIndent = 0.dp)
                Spacer(modifier = Modifier.height(10.dp))
                AppleTextField(
                    value = customInput,
                    onValueChange = {
                        customInput = it
                        customError = false
                    },
                    placeholder = stringResource(R.string.settings_device_model_custom_hint),
                    isError = customError,
                    supportingText = if (customError) stringResource(R.string.settings_device_model_invalid) else null,
                )
            }
        },
        actions = listOf(
            AppleAlertAction(
                label = stringResource(R.string.settings_device_model_apply),
                bold = true,
                onClick = {
                    val norm = ContainerSettings.normalizeDeviceModel(customInput)
                    if (norm == null) {
                        customError = true
                    } else {
                        onSelect(norm)
                    }
                },
            ),
            AppleAlertAction(
                label = stringResource(android.R.string.cancel),
                onClick = onDismiss,
            ),
        ),
    )
}

@Composable
private fun SerialNumberDialog(
    systemName: String,
    currentCustom: String?,
    defaultSerial: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember(currentCustom) { mutableStateOf(currentCustom ?: "") }
    var invalid by remember { mutableStateOf(false) }
    AppleAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_serial),
        message = stringResource(R.string.settings_serial_detail, systemName, defaultSerial),
        wide = true,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AppleTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        invalid = false
                    },
                    placeholder = defaultSerial,
                    isError = invalid,
                    supportingText = if (invalid) stringResource(R.string.settings_serial_invalid) else null,
                )
                AppleCheckmarkRow(
                    title = stringResource(R.string.settings_serial_random),
                    selected = false,
                    onClick = {
                        input = Kernel.randomSerial()
                        invalid = false
                    },
                )
            }
        },
        actions = listOf(
            AppleAlertAction(
                label = stringResource(R.string.settings_device_model_apply),
                bold = true,
                onClick = {
                    val trimmed = input.trim()
                    if (trimmed.isNotEmpty() && !Kernel.isValidSerial(trimmed)) {
                        invalid = true
                    } else {
                        onSave(trimmed)
                    }
                },
            ),
            AppleAlertAction(
                label = stringResource(android.R.string.cancel),
                onClick = onDismiss,
            ),
        ),
    )
}

private fun turnipModeLabelRes(mode: Int): Int {
    return when (mode) {
        ContainerSettings.TURNIP_UBWC_HINT -> R.string.settings_turnip_ubwc_hint
        ContainerSettings.TURNIP_UBWC -> R.string.settings_turnip_ubwc
        ContainerSettings.TURNIP_SYSMEM -> R.string.settings_turnip_sysmem
        else -> R.string.settings_turnip_safe
    }
}

private fun diagSeconds(stamp: Long, base: Long): String {
    return if (stamp < 0L) "—" else String.format("%.1f s", maxOf(0L, stamp - base) / 1000.0)
}

private fun buildBootDiagnosticsText(context: Context): String {
    val m = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(m)
    var heat = "—"
    if (Build.VERSION.SDK_INT >= 29) {
        val status = context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: -1
        val levels = context.resources.getStringArray(R.array.diag_heat)
        if (status in levels.indices) heat = levels[status]
    }
    val host = context.getString(R.string.diag_host, m.availMem shr 20, m.totalMem shr 20, heat)
    val b = Kernel.stats
    val boot = if (b == null) {
        context.getString(R.string.diag_none)
    } else {
        synchronized(b) {
            val now = SystemClock.elapsedRealtime()
            context.getString(
                R.string.diag_boot,
                if (b.ended()) context.getString(R.string.diag_ended) else diagSeconds(now, b.start),
                diagSeconds(b.launched, b.start),
                diagSeconds(b.connected, b.start),
                diagSeconds(b.first, b.start),
                diagSeconds(b.ready, b.start),
                if (b.last < 0L) "—" else diagSeconds(now, b.last),
                if (b.fps < 0L) "—" else b.fps.toString(),
                if (b.sampled < 0L) "—" else diagSeconds(now, b.sampled),
                when {
                    b.launched < 0L -> "—"
                    b.serviceGpu -> context.getString(R.string.diag_service_gpu)
                    b.gpu -> "GPU"
                    else -> "CPU"
                },
                if (b.displayHz > 0) b.displayHz.toString() else "—",
            )
        }
    }
    val launch = LaunchMetrics.formatDiagnostics()
    return if (launch != null) "$boot\n\n$launch\n\n$host" else "$boot\n\n$host"
}

@Composable
internal fun SettingsSectionLabel(label: String) {
    AppleSectionHeader(title = label)
}

@Composable
internal fun SettingsGroupCard(content: @Composable () -> Unit) {
    AppleGroupCard(content = content)
}

@Composable
internal fun SettingsCategoryRow(
    icon: ImageVector,
    iconContainerColor: Color,
    iconTint: Color,
    title: String,
    detail: String = "",
    detailColor: Color = IpaBoxThemeTokens.apple.secondaryLabel,
    trailingValue: String? = null,
    onClick: () -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    val singleLine = detail.isEmpty()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = if (singleLine) 48.dp else 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = if (singleLine) 10.dp else 11.dp),
    ) {
        AppleIconBadge(
            icon = icon,
            backgroundColor = iconContainerColor,
            iconTint = iconTint,
            size = 30.dp,
            iconSize = 17.dp,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            if (trailingValue.isNullOrEmpty()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = apple.label,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                AppleTitleValueLayout(
                    title = {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = apple.label,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    value = {
                        Text(
                            text = trailingValue,
                            style = MaterialTheme.typography.bodyMedium,
                            color = detailColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
            if (!singleLine) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = detailColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = apple.tertiaryLabel,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun SettingsClickRow(
    title: String,
    detail: String?,
    titleColor: Color = IpaBoxThemeTokens.apple.label,
    detailColor: Color = IpaBoxThemeTokens.apple.secondaryLabel,
    onClick: () -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            if (detail != null) {
                Spacer(modifier = Modifier.height(1.dp))
                Text(text = detail, style = MaterialTheme.typography.bodySmall, color = detailColor)
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = apple.tertiaryLabel,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun SettingsSwitchRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = apple.label)
            if (detail.isNotEmpty()) {
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = apple.secondaryLabel,
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        AppleSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun hasAsset(context: Context, name: String): Boolean {
    return try {
        context.assets.open(name).close()
        true
    } catch (_: IOException) {
        false
    }
}

private fun readAsset(context: Context, name: String): String {
    return try {
        context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (_: IOException) {
        context.getString(R.string.licenses_missing, name)
    }
}

private const val QQ_GROUP_NUMBER = "1078522768"

private fun openQqGroup(context: Context) {
    val uri =
        "mqqapi://card/show_pslcard?src_type=internal&version=1&card_type=group&uin=$QQ_GROUP_NUMBER".toUri()
    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("QQ Group", QQ_GROUP_NUMBER))
        Toast.makeText(
            context,
            context.getString(R.string.settings_qq_group_copied, QQ_GROUP_NUMBER),
            Toast.LENGTH_SHORT,
        ).show()
    }
}

private fun openUrl(context: Context, url: String) {
    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
}

@Composable
private fun VirtualCameraConfigDialog(
    mode: Int,
    imageName: String,
    videoName: String,
    rotation: Int,
    mirror: Int,
    scaleMode: Int,
    onModeChange: (Int) -> Unit,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
    onPickVideo: () -> Unit,
    onClearVideo: () -> Unit,
    onRotationChange: (Int) -> Unit,
    onMirrorChange: (Int) -> Unit,
    onScaleChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val modeItems = listOf(
        Triple(VirtualCameraConfig.MODE_GPU_COMPAT, R.string.settings_camera_mode_gpu, R.string.settings_camera_mode_gpu_desc),
        Triple(VirtualCameraConfig.MODE_LEGACY_YUV, R.string.settings_camera_mode_legacy, R.string.settings_camera_mode_legacy_desc),
        Triple(VirtualCameraConfig.MODE_VIRTUAL_IMAGE, R.string.settings_camera_mode_image, R.string.settings_camera_mode_image_desc),
        Triple(VirtualCameraConfig.MODE_VIRTUAL_VIDEO, R.string.settings_camera_mode_video, R.string.settings_camera_mode_video_desc),
    )
    AppleAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_camera_source),
        wide = true,
        content = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                modeItems.forEachIndexed { idx, (itemMode, titleRes, descRes) ->
                    if (idx > 0) AppleHairlineDivider(startIndent = 16.dp)
                    AppleCheckmarkRow(
                        title = stringResource(titleRes),
                        subtitle = stringResource(descRes),
                        selected = mode == itemMode,
                        onClick = { onModeChange(itemMode) },
                    )
                }
                if (mode == VirtualCameraConfig.MODE_VIRTUAL_IMAGE || mode == VirtualCameraConfig.MODE_VIRTUAL_VIDEO) {
                    val isVideo = mode == VirtualCameraConfig.MODE_VIRTUAL_VIDEO
                    val activeName = if (isVideo) videoName else imageName
                    Spacer(modifier = Modifier.height(8.dp))
                    AppleHairlineDivider(startIndent = 0.dp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (activeName.isNotEmpty()) activeName else stringResource(R.string.settings_camera_media_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = IpaBoxThemeTokens.apple.secondaryLabel,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppleTintedButton(
                            onClick = if (isVideo) onPickVideo else onPickImage,
                            pill = true,
                            modifier = Modifier.heightIn(min = 40.dp),
                        ) {
                            Text(
                                stringResource(
                                    if (activeName.isNotEmpty()) R.string.settings_camera_media_replace
                                    else R.string.settings_camera_media_pick,
                                ),
                            )
                        }
                        if (activeName.isNotEmpty()) {
                            AppleTintedButton(
                                onClick = if (isVideo) onClearVideo else onClearImage,
                                pill = true,
                                modifier = Modifier.heightIn(min = 40.dp),
                            ) {
                                Text(stringResource(R.string.settings_camera_media_clear))
                            }
                        }
                    }
                }
                if (mode != VirtualCameraConfig.MODE_LEGACY_YUV) {
                    Spacer(modifier = Modifier.height(10.dp))
                    AppleHairlineDivider(startIndent = 0.dp)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.settings_camera_rotation),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = IpaBoxThemeTokens.apple.secondaryLabel,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val rotOptions = listOf(0, 90, 180, 270)
                    AppleSegmentedControl(
                        options = rotOptions.map { "${it}°" },
                        selectedIndex = rotOptions.indexOf(rotation).coerceAtLeast(0),
                        onSelect = { idx -> onRotationChange(rotOptions[idx]) },
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.settings_camera_mirror),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = IpaBoxThemeTokens.apple.secondaryLabel,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val mirrorOptions = listOf(
                        VirtualCameraConfig.MIRROR_AUTO to R.string.settings_camera_mirror_auto,
                        VirtualCameraConfig.MIRROR_ON to R.string.settings_camera_mirror_on,
                        VirtualCameraConfig.MIRROR_OFF to R.string.settings_camera_mirror_off,
                    )
                    AppleSegmentedControl(
                        options = mirrorOptions.map { stringResource(it.second) },
                        selectedIndex = mirrorOptions.indexOfFirst { it.first == mirror }.coerceAtLeast(0),
                        onSelect = { idx -> onMirrorChange(mirrorOptions[idx].first) },
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.settings_camera_scale),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = IpaBoxThemeTokens.apple.secondaryLabel,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val scaleOptions = listOf(
                        VirtualCameraConfig.SCALE_CENTER_CROP to R.string.settings_camera_scale_crop,
                        VirtualCameraConfig.SCALE_FIT_CENTER to R.string.settings_camera_scale_fit,
                    )
                    AppleSegmentedControl(
                        options = scaleOptions.map { stringResource(it.second) },
                        selectedIndex = scaleOptions.indexOfFirst { it.first == scaleMode }.coerceAtLeast(0),
                        onSelect = { idx -> onScaleChange(scaleOptions[idx].first) },
                    )
                }
            }
        },
        actions = listOf(
            AppleAlertAction(
                label = stringResource(android.R.string.ok),
                bold = true,
                onClick = onDismiss,
            ),
        ),
    )
}
