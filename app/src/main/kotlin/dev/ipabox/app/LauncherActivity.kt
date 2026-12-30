// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.icu.text.AlphabeticIndex
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AddToHomeScreen
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.HomeRepairService
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.ipabox.app.ui.theme.AppThemeState
import dev.ipabox.app.ui.theme.AppleActivityIndicator
import dev.ipabox.app.ui.theme.AppleAlertAction
import dev.ipabox.app.ui.theme.AppleAlertDialog
import dev.ipabox.app.ui.theme.AppleDestructiveButton
import dev.ipabox.app.ui.theme.AppleGroupCard
import dev.ipabox.app.ui.theme.AppleHairlineDivider
import dev.ipabox.app.ui.theme.AppleIconBadge
import dev.ipabox.app.ui.theme.AppleInlineSearchField
import dev.ipabox.app.ui.theme.AppleLargeTitleHeader
import dev.ipabox.app.ui.theme.AppleNavIconAction
import dev.ipabox.app.ui.theme.AppleNavigationBar
import dev.ipabox.app.ui.theme.AppleProminentButton
import dev.ipabox.app.ui.theme.AppleSegmentedControl
import dev.ipabox.app.ui.theme.AppleSheetDragHandle
import dev.ipabox.app.ui.theme.AppleSheetHeader
import dev.ipabox.app.ui.theme.AppleSidebarNav
import dev.ipabox.app.ui.theme.AppleStatusPill
import dev.ipabox.app.ui.theme.AppleTabBar
import dev.ipabox.app.ui.theme.AppleTabItem
import dev.ipabox.app.ui.theme.AppleTextField
import dev.ipabox.app.ui.theme.AppleTintedButton
import dev.ipabox.app.ui.theme.AppleToolbarAddButton
import dev.ipabox.app.ui.theme.IpaBoxTheme
import dev.ipabox.app.ui.theme.IpaBoxThemeTokens
import dev.ipabox.app.ui.theme.LocalSideNavActive
import dev.ipabox.app.ui.theme.appleTabBarBottomPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * iOS app container manager built with Jetpack Compose Material 3:
 * IPA import/install, container start/stop, per-app launch/pin/clear-data/uninstall.
 */
class LauncherActivity : ComponentActivity() {
    companion object {
        const val EXTRA_OPEN_TAB = "dev.ipabox.app.OPEN_TAB"
        const val TAB_TOOLBOX = "toolbox"
    }

    private val refreshSignal = mutableIntStateOf(0)
    private val pendingOtaUrl = mutableStateOf<String?>(null)
    private val pendingTab = mutableStateOf<String?>(null)
    private var appliedLangGen = AppLanguage.generation

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdaptiveLayout.applyActivityOrientation(this)
        if (!isTaskRoot &&
            intent?.action == Intent.ACTION_MAIN &&
            intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        ) {
            finish()
            return
        }
        if (savedInstanceState == null && intent?.action == HomeShortcuts.ACTION_LAUNCH_APP) {
            handleShortcutLaunch(intent)
            finish()
            return
        }
        enableEdgeToEdge()
        if (Kernel.trash(this).exists()) {
            Thread({ Kernel.finishDeleting(applicationContext) }, "finish-deleting").start()
        }
        if (ContainerSettings.isDevBridgeEnabled(applicationContext) && !DevBridgeService.isRunning()) {
            DevBridgeService.start(applicationContext)
        }
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }
        setContent {
            IpaBoxTheme {
                LauncherScreen(
                    activity = this,
                    refreshTick = refreshSignal.intValue,
                    version = versionName(),
                    incomingOtaUrl = pendingOtaUrl.value,
                    onConsumeIncomingOta = { pendingOtaUrl.value = null },
                    incomingTab = pendingTab.value,
                    onConsumeIncomingTab = { pendingTab.value = null },
                    onTriggerRefresh = { refreshSignal.intValue++ },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT < 33 && appliedLangGen != AppLanguage.generation) {
            recreate()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null) return
        val action = incoming.action
        if (IpaInstaller.ACTION == action) {
            setIntent(Intent())
            handleIpaInstall(incoming)
        } else if (OtaInstaller.ACTION_OTA == action) {
            val raw = incoming.dataString ?: incoming.getStringExtra(Intent.EXTRA_TEXT)
            setIntent(Intent())
            if (Setup.needed(this)) {
                Toast.makeText(this, R.string.ipa_no_ios, Toast.LENGTH_LONG).show()
                startActivity(Intent(this, SetupActivity::class.java))
                return
            }
            pendingOtaUrl.value = raw ?: ""
        } else if (HomeShortcuts.ACTION_LAUNCH_APP == action) {
            handleShortcutLaunch(incoming)
        } else {
            val openTab = incoming.getStringExtra(EXTRA_OPEN_TAB)
            if (!openTab.isNullOrEmpty()) {
                incoming.removeExtra(EXTRA_OPEN_TAB)
                pendingTab.value = openTab
            }
        }
    }

    private fun handleShortcutLaunch(incoming: Intent) {
        val bundleId = incoming.getStringExtra(ContainerActivity.EXTRA_BUNDLE_ID)
        val appName = incoming.getStringExtra(ContainerActivity.EXTRA_APP_NAME)
        setIntent(Intent())
        if (Setup.needed(this)) {
            startActivity(Intent(this, SetupActivity::class.java))
            return
        }
        if (!bundleId.isNullOrEmpty()) {
            if (!AppRegistry.isInstalled(this, bundleId)) {
                HomeShortcuts.removeForApp(this, bundleId)
                Toast.makeText(this, R.string.shortcut_app_uninstalled, Toast.LENGTH_LONG).show()
                return
            }
            launchIosApp(this, bundleId, appName ?: bundleId)
        }
    }

    internal fun handleIpaInstall(installIntent: Intent) {
        val appCtx = applicationContext
        IpaInstaller.handle(this, installIntent) {
            val bootState = Kernel.boot(appCtx)
            runOnUiThread {
                val msg = if (bootState == Kernel.State.FAILED) R.string.status_failed else R.string.ipa_installed_bg
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                refreshSignal.intValue++
            }
            for (delayMs in longArrayOf(2000L, 3000L, 5000L, 5000L, 8000L)) {
                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                    break
                }
                runOnUiThread { refreshSignal.intValue++ }
            }
        }
    }

    internal fun scheduleDelayedRefresh() {
        val appCtx = applicationContext
        Thread({
            for (delayMs in longArrayOf(2000L, 3000L, 5000L)) {
                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                    break
                }
                if (isDestroyed) break
                runOnUiThread { refreshSignal.intValue++ }
            }
            if (!Kernel.isRunning(appCtx)) Kernel.boot(appCtx)
        }, "ota-refresh").start()
    }

    private fun versionName(): String {
        return try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "0.2.1"
        } catch (_: PackageManager.NameNotFoundException) {
            "0.2.1"
        }
    }
}

private enum class AppConfirmAction { CLEAR_DATA, UNINSTALL }

private data class SetupDownloadProgress(
    val active: Boolean,
    val indeterminate: Boolean,
    val fraction: Float,
    val headline: String,
    val detail: String,
)

private fun readSetupDownloadProgress(c: Context): SetupDownloadProgress? {
    val running = DownloadService.running()
    val local = DownloadService.localRunning()
    if (!running && !local) return null

    if (DownloadService.installing() || local) {
        val inst = FirmwareInstall.status
        val total = FirmwareInstall.total(c).toFloat().coerceAtLeast(1f)
        val fraction = (inst.done.toFloat() / total).coerceIn(0f, 1f)
        val pct = (fraction * 100f).toInt()
        val detail = if (inst.rate > 0.0) {
            c.getString(R.string.time_left, Setup.duration(c, ((FirmwareInstall.total(c) - inst.done) / inst.rate).toLong()))
        } else {
            c.getString(R.string.install_keep_open)
        }
        return SetupDownloadProgress(
            active = true,
            indeterminate = false,
            fraction = fraction,
            headline = "${SetupActivity.installStep(c)} · $pct%",
            detail = detail,
        )
    }

    val dl = FirmwareDownload.status
    val dlTotal = FirmwareDownload.total(c)
    val totalStr = Setup.bytes(dlTotal)
    val fraction = (dl.done.toFloat() / dlTotal.toFloat()).coerceIn(0f, 1f)
    val pct = String.format(Locale.ROOT, "%.1f%%", fraction * 100f)
    val headline = "${c.getString(R.string.firmware_progress, Setup.bytes(dl.done), totalStr)} · $pct"
    val detail = when (dl.phase) {
        FirmwareDownload.Phase.CONNECTING -> c.getString(R.string.firmware_connecting)
        FirmwareDownload.Phase.VERIFYING -> c.getString(R.string.firmware_verifying)
        FirmwareDownload.Phase.WAITING -> c.getString(R.string.firmware_waiting, dl.retryIn)
        FirmwareDownload.Phase.DOWNLOADING -> if (dl.speed > 0.0) {
            c.getString(
                R.string.firmware_speed,
                Setup.bytes(dl.speed.toLong()),
                Setup.duration(c, ((dlTotal - dl.done) / dl.speed).toLong()),
            )
        } else ""
        else -> ""
    }
    val indet = dl.phase == FirmwareDownload.Phase.CONNECTING || dl.phase == FirmwareDownload.Phase.VERIFYING
    return SetupDownloadProgress(
        active = true,
        indeterminate = indet,
        fraction = fraction,
        headline = headline,
        detail = detail,
    )
}

private data class LauncherSnapshot(
    val loaded: Boolean = false,
    val setupNeeded: Boolean = false,
    val running: Boolean = false,
    val gpuEnabled: Boolean = true,
    val showSystemTools: Boolean = true,
    val gridColumns: Int = ContainerSettings.GRID_COLUMNS_DEFAULT,
    val hideAppLabels: Boolean = false,
    val userApps: List<AppRegistry.AppInfo> = emptyList(),
    val systemApps: List<AppRegistry.AppInfo> = emptyList(),
    val hiddenApps: Set<String> = emptySet(),
)

private val ALPHABET_INDEX_CHARS: List<Char> = ('A'..'Z').toList() + '#'

private enum class TileSpotlight { NONE, MATCHED, DIMMED }

private val zhAlphaIndex: AlphabeticIndex.ImmutableIndex<Any>? by lazy {
    try {
        AlphabeticIndex<Any>(Locale.SIMPLIFIED_CHINESE)
            .addLabels(Locale.ENGLISH)
            .buildImmutableIndex()
    } catch (_: Throwable) {
        null
    }
}

private fun appIndexLetter(displayName: String): Char {
    val trimmed = displayName.trim()
    if (trimmed.isEmpty()) return '#'
    val first = trimmed[0]
    if (first in 'a'..'z' || first in 'A'..'Z') {
        return first.uppercaseChar()
    }
    val index = zhAlphaIndex
    if (index != null) {
        val bucketIdx = index.getBucketIndex(trimmed)
        if (bucketIdx >= 0) {
            val label = index.getBucket(bucketIdx)?.label
            if (!label.isNullOrEmpty() && label.length == 1 && label[0] in 'A'..'Z') {
                return label[0]
            }
        }
    }
    return '#'
}

private data class IpaExportProgress(
    val appName: String,
    val doneBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val currentEntry: String = "",
    val cancelFlag: AtomicBoolean = AtomicBoolean(false),
)

private fun launchIosApp(context: Context, bundleId: String, displayName: String) {
    if (!ContainerBridge.hasDirectLaunchDaemon(context)) {
        Toast.makeText(
            context,
            context.getString(R.string.direct_launch_fallback, displayName),
            Toast.LENGTH_LONG,
        ).show()
    }
    context.startActivity(ContainerActivity.launchIntent(context, bundleId, displayName))
}

private enum class MainTab { APPS, STORE, TOOLBOX, SETTINGS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LauncherScreen(
    activity: LauncherActivity,
    refreshTick: Int,
    version: String,
    incomingOtaUrl: String?,
    onConsumeIncomingOta: () -> Unit,
    incomingTab: String?,
    onConsumeIncomingTab: () -> Unit,
    onTriggerRefresh: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var state by remember {
        mutableStateOf(
            LauncherSnapshot(
                gridColumns = ContainerSettings.getLauncherGridColumns(appContext),
                hideAppLabels = ContainerSettings.isHideAppLabelsEnabled(appContext),
            ),
        )
    }
    var resumeCount by remember { mutableIntStateOf(0) }
    var statusTick by remember { mutableIntStateOf(0) }
    var containerRunning by remember { mutableStateOf(false) }
    var containerRunningOnCpu by remember { mutableStateOf(false) }
    var containerInitializing by remember { mutableStateOf(false) }
    var setupProgress by remember { mutableStateOf<SetupDownloadProgress?>(null) }
    var selectedAppMenu by remember { mutableStateOf<AppRegistry.AppInfo?>(null) }
    var appPrefsTarget by remember { mutableStateOf<AppRegistry.AppInfo?>(null) }
    var recordingAppId by remember { mutableStateOf(RecordLog.app(context)) }
    var recordingAppName by remember { mutableStateOf(RecordLog.name(context)) }
    var recordConfirmTarget by remember { mutableStateOf<AppRegistry.AppInfo?>(null) }
    var recordActionBusy by remember { mutableStateOf(false) }
    var recordedLogZip by remember { mutableStateOf<File?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var searchActive by remember { mutableStateOf(false) }
    var showInstallSheet by remember { mutableStateOf(false) }
    var showIosStoreDialog by remember { mutableStateOf(false) }
    var showContainerSheet by remember { mutableStateOf(false) }
    var containerActionBusy by remember { mutableStateOf(false) }
    var pendingConfirm by remember { mutableStateOf<Pair<AppRegistry.AppInfo, AppConfirmAction>?>(null) }
    var confirmActionBusy by remember { mutableStateOf(false) }
    var exportChoiceTarget by remember { mutableStateOf<AppRegistry.AppInfo?>(null) }
    var pendingSaveTarget by remember { mutableStateOf<AppRegistry.AppInfo?>(null) }
    var exportProgress by remember { mutableStateOf<IpaExportProgress?>(null) }
    var showManageHiddenDialog by remember { mutableStateOf(false) }
    var showOtaDialog by remember { mutableStateOf(false) }
    var otaInitialUrl by remember { mutableStateOf("") }
    var availableUpdate by remember { mutableStateOf<UpdateChecker.ReleaseInfo?>(null) }
    var userStoppedThisSession by remember { mutableStateOf(false) }
    var prewarmAttempted by remember { mutableStateOf(false) }
    var lastShortcutSig by remember { mutableStateOf<String?>(null) }
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.APPS) }
    var settingsPage by rememberSaveable { mutableStateOf(SettingsActivity.Page.MAIN) }
    var settingsTextAsset by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsReturnTab by rememberSaveable { mutableStateOf<MainTab?>(null) }
    val activeInstalls = InstallProgressStore.installs

    val hasAwaitingRegistration = activeInstalls.any { it.phase == InstallPhase.INSTALLING }
    LaunchedEffect(hasAwaitingRegistration) {
        if (!hasAwaitingRegistration) return@LaunchedEffect
        while (isActive) {
            val inboxDir = File(Kernel.home(appContext), "root/private/var/mobile/Media/iDroidInbox")
            val awaiting = InstallProgressStore.installs.filter { it.phase == InstallPhase.INSTALLING }
            if (awaiting.isEmpty()) break
            var anyCompleted = false
            withContext(Dispatchers.IO) {
                for (item in awaiting) {
                    val entry = item.inboxEntryName
                    val consumed = entry != null && !File(inboxDir, entry).exists()
                    if (consumed) {
                        InstallProgressStore.finish(item.id)
                        anyCompleted = true
                    } else if (item.progress < 0.97f) {
                        InstallProgressStore.updateProgress(
                            item.id,
                            InstallPhase.INSTALLING,
                            (item.progress + 0.008f).coerceAtMost(0.97f),
                        )
                    }
                }
            }
            if (anyCompleted) {
                onTriggerRefresh()
                delay(900)
                onTriggerRefresh()
            }
            delay(500)
        }
    }

    LaunchedEffect(Unit) {
        if (!prewarmAttempted && ContainerSettings.isAutoPrewarmEnabled(appContext)) {
            prewarmAttempted = true
            val booted = withContext(Dispatchers.IO) {
                if (Setup.needed(appContext) || Kernel.isRunning(appContext)) false
                else Kernel.boot(appContext) == Kernel.State.RUNNING
            }
            if (booted) statusTick++
        }
    }

    LaunchedEffect(Unit) {
        delay(800)
        val info = withContext(Dispatchers.IO) {
            if (!UpdateChecker.shouldAutoCheck(appContext)) return@withContext null
            try {
                val rel = UpdateChecker.check(appContext)
                UpdateChecker.markAutoChecked(appContext)
                if (rel.isNewer && !UpdateChecker.isIgnored(appContext, rel.tag)) rel else null
            } catch (_: Exception) {
                null
            }
        }
        if (info != null) availableUpdate = info
    }

    LaunchedEffect(incomingOtaUrl) {
        if (incomingOtaUrl != null) {
            otaInitialUrl = incomingOtaUrl
            showOtaDialog = true
            onConsumeIncomingOta()
        }
    }

    LaunchedEffect(state.loaded, state.setupNeeded, resumeCount) {
        if (!state.loaded || !state.setupNeeded) {
            setupProgress = null
            return@LaunchedEffect
        }
        while (isActive) {
            val nextProg = readSetupDownloadProgress(appContext)
            setupProgress = nextProg
            if (nextProg == null && Kernel.hasFirmware(appContext)) {
                onTriggerRefresh()
                break
            }
            delay(500)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeCount++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(resumeCount, refreshTick, statusTick) {
        val (running, onCpu, initializing) = withContext(Dispatchers.IO) {
            if (Setup.needed(appContext)) {
                Triple(false, false, false)
            } else {
                val isRun = Kernel.isRunning(appContext)
                val cpu = isRun && Kernel.isRunningOnCpu(appContext)
                val init = isRun && (Setup.firstBoot(appContext) || !HomeReady.isReady(appContext))
                Triple(isRun, cpu, init)
            }
        }
        containerRunning = running
        containerRunningOnCpu = onCpu
        containerInitializing = initializing
    }

    LaunchedEffect(containerRunning, containerInitializing) {
        if (!containerRunning || !containerInitializing) return@LaunchedEffect
        while (isActive) {
            delay(2000)
            val (running, onCpu, initializing) = withContext(Dispatchers.IO) {
                val isRun = Kernel.isRunning(appContext)
                val cpu = isRun && Kernel.isRunningOnCpu(appContext)
                val init = isRun && (Setup.firstBoot(appContext) || !HomeReady.isReady(appContext))
                Triple(isRun, cpu, init)
            }
            containerRunning = running
            containerRunningOnCpu = onCpu
            containerInitializing = initializing
            if (!running || !initializing) break
        }
    }

    LaunchedEffect(resumeCount, refreshTick) {
        val prevSig = lastShortcutSig
        val result = withContext(Dispatchers.IO) {
            val setupNeeded = Setup.needed(appContext)
            val gpu = ContainerSettings.isGpuEnabled(appContext)
            val showSystemTools = ContainerSettings.isShowSystemToolsEnabled(appContext)
            val gridColumns = ContainerSettings.getLauncherGridColumns(appContext)
            val hideAppLabels = ContainerSettings.isHideAppLabelsEnabled(appContext)
            val userApps = if (setupNeeded) emptyList() else AppRegistry.scanUserApps(appContext)
            val systemApps = if (setupNeeded) emptyList() else AppRegistry.scanSystemApps(appContext)
            val hiddenApps = if (setupNeeded) emptySet() else ContainerSettings.getHiddenApps(appContext)
            val sig = if (setupNeeded) {
                null
            } else {
                (userApps + systemApps).joinToString("|") { "${it.bundleId}=${it.displayName}" }
            }
            if (!setupNeeded && sig != prevSig) {
                HomeShortcuts.syncShortcuts(appContext, userApps, systemApps)
            }
            LauncherSnapshot(
                loaded = true,
                setupNeeded = setupNeeded,
                gpuEnabled = gpu,
                showSystemTools = showSystemTools,
                gridColumns = gridColumns,
                hideAppLabels = hideAppLabels,
                userApps = userApps,
                systemApps = systemApps,
                hiddenApps = hiddenApps,
            ) to sig
        }
        lastShortcutSig = result.second
        state = result.first
    }

    fun setAppHidden(app: AppRegistry.AppInfo, hidden: Boolean) {
        ContainerSettings.setAppHidden(appContext, app.bundleId, hidden)
        val nextHidden = if (hidden) state.hiddenApps + app.bundleId else state.hiddenApps - app.bundleId
        state = state.copy(hiddenApps = nextHidden)
    }

    fun restoreAllHiddenApps() {
        ContainerSettings.clearHiddenApps(appContext)
        state = state.copy(hiddenApps = emptySet())
    }

    fun runIpaExport(
        app: AppRegistry.AppInfo,
        work: (IpaExporter.ProgressListener, AtomicBoolean) -> Pair<File?, Long>,
    ) {
        if (exportProgress != null) return
        val cancelFlag = AtomicBoolean(false)
        exportProgress = IpaExportProgress(appName = app.displayName, cancelFlag = cancelFlag)
        val listener = IpaExporter.ProgressListener { done, total, entry ->
            if (cancelFlag.get()) return@ProgressListener
            activity.runOnUiThread {
                val cur = exportProgress
                if (cur != null && cur.cancelFlag === cancelFlag && !cancelFlag.get()) {
                    exportProgress = cur.copy(doneBytes = done, totalBytes = total, currentEntry = entry)
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            try {
                val (shareFile, sizeBytes) = work(listener, cancelFlag)
                withContext(Dispatchers.Main) {
                    exportProgress = null
                    if (shareFile != null) {
                        IpaExporter.shareExportedFile(activity, shareFile)
                    } else {
                        val sizeText = Formatter.formatShortFileSize(context, sizeBytes.coerceAtLeast(0L))
                        Toast.makeText(
                            context,
                            context.getString(R.string.app_export_saved_done, IpaExporter.suggestedFileName(app), sizeText),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            } catch (_: UnixZipWriter.CancelledException) {
                withContext(Dispatchers.Main) {
                    exportProgress = null
                    Toast.makeText(context, R.string.app_export_cancelled, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    exportProgress = null
                    Toast.makeText(
                        context,
                        context.getString(R.string.app_export_failed, e.message ?: e.javaClass.simpleName),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    val saveIpaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val target = pendingSaveTarget
        pendingSaveTarget = null
        if (uri == null || target == null) return@rememberLauncherForActivityResult
        runIpaExport(target) { listener, cancelFlag ->
            IpaExporter.exportToUri(appContext, target, uri, listener, cancelFlag)
            val docSize = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
            null to docSize
        }
    }

    val pickIpaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = IpaInstaller.displayName(context, uri)
        if (name != null && !name.lowercase(Locale.ROOT).endsWith(".ipa")) {
            Toast.makeText(context, context.getString(R.string.ipa_not_ipa, name), Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        Toast.makeText(
            context,
            context.getString(R.string.ipa_installing, name ?: "IPA"),
            Toast.LENGTH_SHORT,
        ).show()
        val inst = Intent(IpaInstaller.ACTION).apply {
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.handleIpaInstall(inst)
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { }

    fun ensureKeepAliveNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContainerSettings.isKeepAliveEnabled(appContext) &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    BackHandler(enabled = selectedTab == MainTab.APPS && searchActive) {
        searchActive = false
        searchQuery = ""
    }

    val statusColors = IpaBoxThemeTokens.status
    val effectiveGpu = if (containerRunning) !containerRunningOnCpu else state.gpuEnabled
    val modeLabel = stringResource(
        if (effectiveGpu) R.string.container_mode_gpu else R.string.container_mode_cpu,
    )
    val statusDotColor = when {
        !state.loaded -> MaterialTheme.colorScheme.outline
        state.setupNeeded -> statusColors.warning
        containerRunning && containerInitializing -> statusColors.warning
        containerRunning -> statusColors.ok
        else -> MaterialTheme.colorScheme.outline
    }
    val statusText = when {
        !state.loaded -> stringResource(R.string.gpu_checking)
        state.setupNeeded -> stringResource(R.string.container_need_setup)
        containerRunning && containerInitializing -> stringResource(R.string.container_initializing, modeLabel)
        containerRunning -> stringResource(R.string.container_running, modeLabel)
        else -> stringResource(R.string.container_stopped, modeLabel)
    }
    val compactModeLabel = if (effectiveGpu) "GPU" else "CPU"
    val compactStatusText = when {
        !state.loaded -> stringResource(R.string.gpu_checking)
        state.setupNeeded -> stringResource(R.string.container_need_setup)
        containerRunning && containerInitializing -> stringResource(R.string.container_initializing, compactModeLabel)
        containerRunning -> stringResource(R.string.container_running, compactModeLabel)
        else -> stringResource(R.string.container_stopped, compactModeLabel)
    }

    val refreshRecordingState: () -> Unit = {
        recordingAppId = RecordLog.app(appContext)
        recordingAppName = RecordLog.name(appContext)
    }
    LaunchedEffect(refreshTick, resumeCount) {
        refreshRecordingState()
    }
    val stopAndShareRecording: () -> Unit = {
        if (!recordActionBusy) {
            recordActionBusy = true
            scope.launch(Dispatchers.IO) {
                try {
                    ContainerActivity.finishAllTasks()
                    Kernel.shutdown(appContext)
                    val zip = LogShare.collect(appContext)
                    RecordLog.clear(appContext)
                    withContext(Dispatchers.Main) {
                        refreshRecordingState()
                        recordActionBusy = false
                        statusTick++
                        recordedLogZip = zip
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        recordActionBusy = false
                        val msg = e.message ?: e.javaClass.simpleName
                        Toast.makeText(
                            context,
                            context.getString(R.string.record_logs_collect_failed, msg),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
    }
    val discardRecording: () -> Unit = {
        if (!recordActionBusy) {
            recordActionBusy = true
            scope.launch(Dispatchers.IO) {
                RecordLog.clear(appContext)
                ContainerActivity.finishAllTasks()
                Kernel.shutdown(appContext)
                RecordLog.deleteRecordedLogs(appContext)
                withContext(Dispatchers.Main) {
                    refreshRecordingState()
                    recordActionBusy = false
                    statusTick++
                    Toast.makeText(context, R.string.record_logs_discarded, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val restartContainerAction: () -> Unit = {
        if (!containerActionBusy) {
            containerActionBusy = true
            ensureKeepAliveNotificationPermission()
            Toast.makeText(context, R.string.settings_restarting, Toast.LENGTH_SHORT).show()
            scope.launch(Dispatchers.IO) {
                ContainerActivity.finishAllTasks()
                Kernel.shutdown(appContext)
                val bootState = Kernel.boot(appContext)
                withContext(Dispatchers.Main) {
                    containerActionBusy = false
                    statusTick++
                    if (bootState == Kernel.State.RUNNING) {
                        Toast.makeText(context, R.string.settings_restart_done, Toast.LENGTH_SHORT).show()
                        showContainerSheet = false
                    } else {
                        Toast.makeText(
                            context,
                            context.getString(R.string.settings_restart_failed, bootState.name),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
    }

    val showBottomBar = !(selectedTab == MainTab.SETTINGS && settingsPage != SettingsActivity.Page.MAIN)
    val pagerState = rememberPagerState(
        initialPage = selectedTab.ordinal,
        pageCount = { MainTab.entries.size },
    )
    var visitedTabs by remember { mutableStateOf(setOf(selectedTab)) }

    LaunchedEffect(incomingTab) {
        if (incomingTab == LauncherActivity.TAB_TOOLBOX) {
            settingsReturnTab = null
            settingsPage = SettingsActivity.Page.MAIN
            settingsTextAsset = null
            selectedTab = MainTab.TOOLBOX
            onConsumeIncomingTab()
        }
    }

    LaunchedEffect(selectedTab) {
        visitedTabs = visitedTabs + selectedTab
        if (selectedTab != MainTab.APPS && searchActive) {
            searchActive = false
            searchQuery = ""
        }
        if (selectedTab == MainTab.APPS) {
            onTriggerRefresh()
        }
        if (pagerState.currentPage != selectedTab.ordinal) {
            pagerState.scrollToPage(selectedTab.ordinal)
        }
    }

    BackHandler(enabled = selectedTab != MainTab.APPS && showBottomBar) {
        selectedTab = MainTab.APPS
    }

    val apple = IpaBoxThemeTokens.apple
    val configuration = LocalConfiguration.current
    val useSideNav = AdaptiveLayout.shouldUseSideNav(configuration.screenWidthDp, configuration.screenHeightDp)
    val liquidGlassTabBar = AppThemeState.isLiquidGlassTabBar(context)
    val tabBarBottomPad = appleTabBarBottomPadding(liquidGlassTabBar)
    val onSelectTab: (Int) -> Unit = { idx ->
        val tab = MainTab.entries[idx]
        val wasFromReturnTab = settingsReturnTab != null
        settingsReturnTab = null
        if (tab == MainTab.SETTINGS && (selectedTab == MainTab.SETTINGS || wasFromReturnTab)) {
            settingsPage = SettingsActivity.Page.MAIN
            settingsTextAsset = null
        }
        selectedTab = tab
    }
    val tabItems = listOf(
        AppleTabItem(
            label = stringResource(R.string.tab_apps),
            icon = Icons.Rounded.Apps,
            selectedIcon = Icons.Rounded.Apps,
        ),
        AppleTabItem(
            label = stringResource(R.string.tab_store),
            icon = Icons.Rounded.ShoppingBag,
            selectedIcon = Icons.Rounded.ShoppingBag,
        ),
        AppleTabItem(
            label = stringResource(R.string.tab_toolbox),
            icon = Icons.Rounded.HomeRepairService,
            selectedIcon = Icons.Rounded.HomeRepairService,
        ),
        AppleTabItem(
            label = stringResource(R.string.tab_settings),
            icon = Icons.Rounded.Settings,
            selectedIcon = Icons.Rounded.Settings,
        ),
    )

    val pagerContent: @Composable () -> Unit = {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = false,
            beyondViewportPageCount = MainTab.entries.size - 1,
            modifier = Modifier.fillMaxSize(),
        ) { pageIndex ->
            val pageTab = MainTab.entries[pageIndex]
            if (pageTab !in visitedTabs) return@HorizontalPager
            when (pageTab) {
                MainTab.APPS -> {
                    val gridState = rememberLazyGridState()
                    val haptics = LocalHapticFeedback.current
                    val density = LocalDensity.current
                    var activeIndexLetter by remember { mutableStateOf<Char?>(null) }
                    var indexBubbleFractionY by remember { mutableStateOf(0.5f) }
                    var barTopPx by remember { mutableStateOf(0f) }
                    var barHeightPx by remember { mutableIntStateOf(0) }
                    var boxHeightPx by remember { mutableIntStateOf(0) }

                    LaunchedEffect(searchActive) {
                        if (searchActive) activeIndexLetter = null
                    }

                    val appSortComparator = remember {
                        compareBy<AppRegistry.AppInfo>(
                            { appIndexLetter(it.displayName) == '#' },
                            { appIndexLetter(it.displayName) },
                            { it.displayName.lowercase(Locale.ROOT) },
                        )
                    }
                    val trimmedQuery = searchQuery.trim()
                    val visibleApps = remember(
                        state.userApps,
                        state.systemApps,
                        state.hiddenApps,
                        state.showSystemTools,
                    ) {
                        val allVisible = if (state.showSystemTools) {
                            state.userApps + state.systemApps
                        } else {
                            state.userApps
                        }
                        allVisible
                            .filter { it.bundleId !in state.hiddenApps }
                            .sortedWith(appSortComparator)
                    }
                    val filteredApps = remember(visibleApps, trimmedQuery) {
                        if (trimmedQuery.isEmpty()) visibleApps
                        else visibleApps.filter {
                            it.displayName.contains(trimmedQuery, ignoreCase = true) ||
                                it.bundleId.contains(trimmedQuery, ignoreCase = true)
                        }
                    }
                    val activeInstallsByBundle = remember(activeInstalls) {
                        buildMap {
                            for (inst in activeInstalls) {
                                val bid = inst.bundleId
                                if (!bid.isNullOrEmpty()) put(bid, inst)
                            }
                        }
                    }
                    val visibleBundleIds = remember(filteredApps) {
                        filteredApps.map { it.bundleId }.toSet()
                    }
                    val standalonePendingInstalls = remember(activeInstalls, visibleBundleIds, trimmedQuery) {
                        activeInstalls.filter { inst ->
                            val notAlreadyInGrid = inst.bundleId.isNullOrEmpty() || inst.bundleId !in visibleBundleIds
                            val matchesSearch = trimmedQuery.isEmpty() ||
                                inst.displayName.contains(trimmedQuery, ignoreCase = true) ||
                                (inst.bundleId?.contains(trimmedQuery, ignoreCase = true) == true)
                            notAlreadyInGrid && matchesSearch
                        }
                    }
                    val appLetters = remember(filteredApps) {
                        buildMap {
                            for (app in filteredApps) {
                                put(app.bundleId, appIndexLetter(app.displayName))
                            }
                        }
                    }
                    val availableLetters = remember(appLetters) { appLetters.values.toSet() }
                    val letterFirstGridIndex = remember(filteredApps, appLetters, standalonePendingInstalls.size) {
                        val offset = standalonePendingInstalls.size
                        buildMap {
                            filteredApps.forEachIndexed { idx, app ->
                                val ch = appLetters[app.bundleId] ?: '#'
                                putIfAbsent(ch, idx + offset)
                            }
                        }
                    }

                    LaunchedEffect(activeIndexLetter) {
                        val ch = activeIndexLetter ?: return@LaunchedEffect
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val targetIdx = letterFirstGridIndex[ch]
                        if (targetIdx != null) {
                            gridState.animateScrollToItem(targetIdx)
                        }
                    }

                    val showIndexBar = state.loaded && !state.setupNeeded && trimmedQuery.isEmpty() && filteredApps.isNotEmpty()
                    val shimmerBrush = if (!state.loaded) rememberSkeletonShimmerBrush() else null
                    val baseCols = state.gridColumns.coerceIn(ContainerSettings.GRID_COLUMNS_MIN, ContainerSettings.GRID_COLUMNS_MAX)
                    val availableWidthDp = if (useSideNav) {
                        (configuration.screenWidthDp - AdaptiveLayout.SIDEBAR_WIDTH_DP).coerceAtLeast(320)
                    } else {
                        configuration.screenWidthDp
                    }
                    val gridCols = AdaptiveLayout.adaptiveGridColumns(baseCols, availableWidthDp)
                    val gridHSpacing = when {
                        gridCols <= 3 -> 12.dp
                        gridCols >= 6 -> 10.dp
                        gridCols == 5 -> 4.dp
                        else -> 8.dp
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(apple.groupedBackground)
                            .statusBarsPadding(),
                    ) {
                        AppleLargeTitleHeader(
                            title = stringResource(R.string.app_name),
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                            trailing = {
                                AppleStatusPill(
                                    text = compactStatusText,
                                    dotColor = statusDotColor,
                                    enabled = state.loaded,
                                    modifier = Modifier.weight(1f, fill = false),
                                    onClick = {
                                        if (state.setupNeeded) {
                                            context.startActivity(Intent(context, SetupActivity::class.java))
                                        } else {
                                            showContainerSheet = true
                                        }
                                    },
                                )
                                if (state.loaded && !state.setupNeeded) {
                                    if (state.hiddenApps.isNotEmpty()) {
                                        AppleNavIconAction(
                                            icon = Icons.Rounded.VisibilityOff,
                                            contentDescription = stringResource(R.string.manage_hidden_title),
                                            onClick = { showManageHiddenDialog = true },
                                        )
                                    }
                                    AppleToolbarAddButton(
                                        onClick = { showInstallSheet = true },
                                        contentDescription = stringResource(R.string.install_sheet_title),
                                    )
                                }
                            },
                        )
                        if (state.loaded && !state.setupNeeded) {
                            AppleInlineSearchField(
                                query = searchQuery,
                                onQueryChange = { searchQuery = it },
                                placeholder = stringResource(R.string.search_apps_hint),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .onGloballyPositioned { boxHeightPx = it.size.height },
                        ) {
                            LazyVerticalGrid(
                                state = gridState,
                                columns = GridCells.Fixed(gridCols),
                                userScrollEnabled = state.loaded,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = if (showIndexBar || !state.loaded) 28.dp else 16.dp,
                                    top = 8.dp,
                                    bottom = tabBarBottomPad,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(gridHSpacing),
                                verticalArrangement = Arrangement.spacedBy(if (state.hideAppLabels) 12.dp else 16.dp),
                            ) {
                if (!state.loaded && shimmerBrush != null) {
                    items(gridCols * 5, key = { "skel_$it" }) {
                        SkeletonAppTile(
                            gridColumns = gridCols,
                            hideLabel = state.hideAppLabels,
                            brush = shimmerBrush,
                        )
                    }
                } else if (state.loaded && state.setupNeeded) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SetupRequiredCard(
                            progress = setupProgress,
                            onStartSetup = {
                                context.startActivity(Intent(context, SetupActivity::class.java))
                            },
                        )
                    }
                } else if (state.loaded) {
                    val activeRecId = recordingAppId
                    if (activeRecId != null) {
                        item(key = "recording_banner", span = { GridItemSpan(maxLineSpan) }) {
                            val recLabel = recordingAppName ?: activeRecId
                            AppleGroupCard {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(9.dp)
                                                .clip(CircleShape)
                                                .background(apple.red),
                                        )
                                        Text(
                                            text = stringResource(R.string.record_logs_banner_title, recLabel),
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = apple.label,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    Text(
                                        text = stringResource(
                                            if (recordActionBusy) R.string.record_logs_collecting
                                            else R.string.record_logs_banner_desc,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = apple.secondaryLabel,
                                    )
                                    if (recordActionBusy) {
                                        LinearProgressIndicator(
                                            color = apple.red,
                                            trackColor = apple.secondaryFill,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(50)),
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        AppleProminentButton(
                                            onClick = stopAndShareRecording,
                                            enabled = !recordActionBusy,
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                            modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                                        ) {
                                            Text(
                                                text = stringResource(R.string.record_logs_stop_btn),
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        AppleTintedButton(
                                            onClick = discardRecording,
                                            enabled = !recordActionBusy,
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                            modifier = Modifier.heightIn(min = 40.dp),
                                        ) {
                                            Text(
                                                text = stringResource(R.string.record_logs_discard),
                                                style = MaterialTheme.typography.labelLarge,
                                                color = apple.redText,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (trimmedQuery.isNotEmpty() && filteredApps.isEmpty() && standalonePendingInstalls.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                text = stringResource(R.string.search_apps_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 36.dp),
                            )
                        }
                    } else if (filteredApps.isEmpty() && standalonePendingInstalls.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            EmptyAppsCard(
                                hasHiddenApps = state.hiddenApps.isNotEmpty(),
                                onImportIpa = {
                                    ensureKeepAliveNotificationPermission()
                                    pickIpaLauncher.launch(arrayOf("*/*"))
                                },
                                onManageHidden = { showManageHiddenDialog = true },
                            )
                        }
                    } else {
                        items(standalonePendingInstalls, key = { "install_${it.id}" }) { install ->
                            PendingInstallTile(
                                install = install,
                                gridColumns = gridCols,
                                hideLabel = state.hideAppLabels,
                                onClick = {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.install_busy_toast, install.displayName),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                            )
                        }
                        items(filteredApps, key = { it.bundleId }) { app ->
                            val spotlight = when {
                                activeIndexLetter == null -> TileSpotlight.NONE
                                appLetters[app.bundleId] == activeIndexLetter -> TileSpotlight.MATCHED
                                else -> TileSpotlight.DIMMED
                            }
                            val activeInstall = activeInstallsByBundle[app.bundleId]
                            IosAppTile(
                                app = app,
                                gridColumns = gridCols,
                                hideLabel = state.hideAppLabels,
                                spotlight = spotlight,
                                activeInstall = activeInstall,
                                onLaunch = {
                                    if (activeInstall != null && activeInstall.phase != InstallPhase.FINISHING) {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.install_busy_toast, app.displayName),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    } else {
                                        launchIosApp(context, app.bundleId, app.displayName)
                                    }
                                },
                                onManage = { selectedAppMenu = app },
                            )
                        }
                    }
                }
            }

            if (showIndexBar) {
                AlphabetIndexBar(
                    activeLetter = activeIndexLetter,
                    availableLetters = availableLetters,
                    onSelect = { ch, fractionY ->
                        activeIndexLetter = ch
                        indexBubbleFractionY = fractionY
                    },
                    onRelease = { activeIndexLetter = null },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 4.dp)
                        .onGloballyPositioned { coords ->
                            barTopPx = coords.positionInParent().y
                            barHeightPx = coords.size.height
                        },
                )

                val bubbleLetter = activeIndexLetter
                val bubbleSizePx = with(density) { 56.dp.toPx() }
                val bubbleRightOffsetPx = with(density) { 38.dp.roundToPx() }
                val minBubbleY = with(density) { 8.dp.toPx() }
                val maxBubbleY = (boxHeightPx - bubbleSizePx - with(density) { 16.dp.toPx() })
                    .coerceAtLeast(minBubbleY)
                val targetBubbleY = (barTopPx + indexBubbleFractionY * barHeightPx - bubbleSizePx / 2f)
                    .coerceIn(minBubbleY, maxBubbleY)

                androidx.compose.animation.AnimatedVisibility(
                    visible = bubbleLetter != null,
                    enter = fadeIn(tween(100)) + scaleIn(tween(120), initialScale = 0.75f),
                    exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.75f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset {
                            IntOffset(
                                x = -bubbleRightOffsetPx,
                                y = targetBubbleY.roundToInt(),
                            )
                        },
                ) {
                    val displayChar = bubbleLetter ?: 'A'
                    val hasMatches = displayChar in availableLetters
                    Surface(
                        shape = RoundedCornerShape(
                            topStart = 28.dp,
                            topEnd = 28.dp,
                            bottomStart = 28.dp,
                            bottomEnd = 6.dp,
                        ),
                        color = if (hasMatches) {
                            apple.accentFill
                        } else {
                            apple.secondaryGroupedFill
                        },
                        contentColor = if (hasMatches) {
                            Color.White
                        } else {
                            apple.secondaryLabel
                        },
                        shadowElevation = 6.dp,
                        modifier = Modifier.size(56.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = displayChar.toString(),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
                    }
                }
                MainTab.STORE -> {
                    RepoStoreScreen(
                        onBack = null,
                        embedded = true,
                        isActiveTab = selectedTab == MainTab.STORE,
                    )
                }
                MainTab.TOOLBOX -> {
                    ToolboxTab(
                        version = version,
                        setupNeeded = state.setupNeeded,
                        containerRunning = containerRunning,
                        statusText = compactStatusText,
                        statusDotColor = statusDotColor,
                        onOpenContainerSheet = { showContainerSheet = true },
                        onOpenSetup = {
                            context.startActivity(Intent(context, SetupActivity::class.java))
                        },
                        onOpenSettingsPage = { page ->
                            settingsReturnTab = MainTab.TOOLBOX
                            settingsPage = page
                            settingsTextAsset = null
                            selectedTab = MainTab.SETTINGS
                        },
                        onRestartContainer = restartContainerAction,
                        onAppsChanged = onTriggerRefresh,
                        isActiveTab = selectedTab == MainTab.TOOLBOX,
                    )
                }
                MainTab.SETTINGS -> {
                    SettingsScreen(
                        page = settingsPage,
                        textAsset = settingsTextAsset,
                        version = version,
                        embedded = true,
                        isActiveTab = selectedTab == MainTab.SETTINGS,
                        onNavigate = { page, asset ->
                            if (page == SettingsActivity.Page.MAIN && settingsReturnTab != null) {
                                val returnTab = settingsReturnTab!!
                                settingsReturnTab = null
                                settingsPage = SettingsActivity.Page.MAIN
                                settingsTextAsset = null
                                selectedTab = returnTab
                            } else {
                                settingsPage = page
                                settingsTextAsset = asset
                            }
                        },
                        onExit = {
                            settingsReturnTab = null
                            settingsPage = SettingsActivity.Page.MAIN
                            settingsTextAsset = null
                            selectedTab = MainTab.APPS
                        },
                        onSettingsChanged = onTriggerRefresh,
                    )
                }
            }
        }
    }

    if (useSideNav) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(apple.groupedBackground),
        ) {
            AppleSidebarNav(
                title = stringResource(R.string.app_name),
                items = tabItems,
                selectedIndex = selectedTab.ordinal,
                onSelect = onSelectTab,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                CompositionLocalProvider(LocalSideNavActive provides true) {
                    pagerContent()
                }
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(apple.groupedBackground),
        ) {
            pagerContent()
            AnimatedVisibility(
                visible = showBottomBar,
                enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(140)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                AppleTabBar(
                    items = tabItems,
                    selectedIndex = selectedTab.ordinal,
                    liquidGlass = liquidGlassTabBar,
                    onSelect = onSelectTab,
                )
            }
        }
    }

    if (showInstallSheet) {
        val iosStoreInstalled = remember(showInstallSheet) { IosStoreCompanion.isInstalled(context) }
        InstallAppBottomSheet(
            iosStoreInstalled = iosStoreInstalled,
            onDismiss = { showInstallSheet = false },
            onOpenRepoStore = {
                showInstallSheet = false
                ensureKeepAliveNotificationPermission()
                selectedTab = MainTab.STORE
            },
            onImportIpa = {
                showInstallSheet = false
                ensureKeepAliveNotificationPermission()
                pickIpaLauncher.launch(arrayOf("*/*"))
            },
            onInstallUrl = {
                showInstallSheet = false
                otaInitialUrl = ""
                showOtaDialog = true
            },
            onOpenIosStore = {
                showInstallSheet = false
                if (IosStoreCompanion.isInstalled(context)) {
                    if (!IosStoreCompanion.open(context)) {
                        Toast.makeText(context, R.string.ios_store_open_failed, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    showIosStoreDialog = true
                }
            },
        )
    }

    if (showIosStoreDialog) {
        AppleAlertDialog(
            onDismissRequest = { showIosStoreDialog = false },
            title = stringResource(R.string.ios_store_dialog_title),
            message = stringResource(R.string.ios_store_dialog_body),
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(R.string.cancel),
                    onClick = { showIosStoreDialog = false },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.ios_store_dialog_download),
                    bold = true,
                    onClick = {
                        showIosStoreDialog = false
                        if (!IosStoreCompanion.openReleases(context)) {
                            Toast.makeText(context, R.string.ios_store_open_failed, Toast.LENGTH_SHORT).show()
                        }
                    },
                ),
            ),
        )
    }

    if (showContainerSheet) {
        ContainerControlBottomSheet(
            version = version,
            running = containerRunning,
            statusDotColor = statusDotColor,
            statusText = statusText,
            busy = containerActionBusy,
            onDismiss = { showContainerSheet = false },
            onStart = {
                if (containerActionBusy) return@ContainerControlBottomSheet
                containerActionBusy = true
                ensureKeepAliveNotificationPermission()
                Toast.makeText(context, R.string.container_starting, Toast.LENGTH_SHORT).show()
                scope.launch(Dispatchers.IO) {
                    val bootState = Kernel.boot(appContext)
                    withContext(Dispatchers.Main) {
                        containerActionBusy = false
                        statusTick++
                        if (bootState == Kernel.State.RUNNING) {
                            Toast.makeText(context, R.string.container_started, Toast.LENGTH_SHORT).show()
                            showContainerSheet = false
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.settings_restart_failed, bootState.name),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            },
            onRestart = restartContainerAction,
            onStop = {
                if (containerActionBusy) return@ContainerControlBottomSheet
                containerActionBusy = true
                userStoppedThisSession = true
                Toast.makeText(context, R.string.container_stopping, Toast.LENGTH_SHORT).show()
                scope.launch(Dispatchers.IO) {
                    ContainerActivity.finishAllTasks()
                    Kernel.shutdown(appContext)
                    withContext(Dispatchers.Main) {
                        containerActionBusy = false
                        statusTick++
                        showContainerSheet = false
                    }
                }
            },
        )
    }

    selectedAppMenu?.let { app ->
        var dataBytes by remember(app.bundleId) { mutableStateOf<Long?>(null) }
        LaunchedEffect(app.bundleId) {
            dataBytes = withContext(Dispatchers.IO) { AppRegistry.dataSize(appContext, app.bundleId) }
        }
        val supportsPrefsAndFiles = !app.system || app.bundleId == "com.apple.DocumentsApp"
        val customized = supportsPrefsAndFiles && AppPrefs.hasAnyOverride(context, app.bundleId)
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            onDismissRequest = { selectedAppMenu = null },
            sheetState = sheetState,
            containerColor = apple.groupedBackground,
            dragHandle = { AppleSheetDragHandle() },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                ) {
                    AppIconGraphic(
                        app = app,
                        size = 54.dp,
                        cornerRadius = 12.2.dp,
                        vectorSize = 25.dp,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = app.displayName,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = apple.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val metaLine = buildList {
                            if (app.version.isNotEmpty()) {
                                add(stringResource(R.string.app_info_version, app.version))
                            }
                            dataBytes?.let { bytes ->
                                add(Setup.bytes(bytes))
                            }
                        }.joinToString(" · ")
                        if (metaLine.isNotEmpty()) {
                            Text(
                                text = metaLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = apple.secondaryLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = app.bundleId,
                            style = MaterialTheme.typography.labelMedium,
                            color = apple.secondaryLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    AppleProminentButton(
                        onClick = {
                            selectedAppMenu = null
                            launchIosApp(context, app.bundleId, app.displayName)
                        },
                        pill = true,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.app_launch),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppSheetQuickAction(
                        icon = Icons.Rounded.VisibilityOff,
                        label = stringResource(R.string.app_action_hide_short),
                        highlighted = false,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            selectedAppMenu = null
                            setAppHidden(app, true)
                            Toast.makeText(
                                context,
                                context.getString(R.string.app_hidden_done, app.displayName),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    )
                    AppSheetQuickAction(
                        icon = Icons.AutoMirrored.Rounded.AddToHomeScreen,
                        label = stringResource(R.string.app_action_home_short),
                        highlighted = false,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            selectedAppMenu = null
                            HomeShortcuts.pinToHomeScreen(activity, app)
                        },
                    )
                    if (supportsPrefsAndFiles) {
                        AppSheetQuickAction(
                            icon = Icons.Rounded.Tune,
                            label = stringResource(R.string.app_action_prefs_short),
                            highlighted = customized,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selectedAppMenu = null
                                appPrefsTarget = app
                            },
                        )
                        AppSheetQuickAction(
                            icon = Icons.Rounded.FolderOpen,
                            label = stringResource(R.string.app_action_files_short),
                            highlighted = false,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selectedAppMenu = null
                                val intent = Intent(context, FilesActivity::class.java)
                                if (!app.system || app.removable) {
                                    intent.putExtra(FilesActivity.EXTRA_BUNDLE_ID, app.bundleId)
                                    intent.putExtra(FilesActivity.EXTRA_APP_NAME, app.displayName)
                                }
                                context.startActivity(intent)
                            },
                        )
                    }
                }

                AppleGroupCard {
                    if (!app.system) {
                        AppSheetListAction(
                            icon = Icons.Rounded.Share,
                            label = stringResource(R.string.app_export_ipa),
                            onClick = {
                                selectedAppMenu = null
                                exportChoiceTarget = app
                            },
                        )
                        AppleHairlineDivider(startIndent = 48.dp)
                    }
                    if (recordingAppId == app.bundleId) {
                        AppSheetListAction(
                            icon = Icons.Rounded.FiberManualRecord,
                            label = stringResource(R.string.record_logs_stop_share),
                            tint = apple.redText,
                            onClick = {
                                selectedAppMenu = null
                                stopAndShareRecording()
                            },
                        )
                    } else {
                        AppSheetListAction(
                            icon = Icons.Rounded.BugReport,
                            label = stringResource(R.string.record_logs_action),
                            onClick = {
                                selectedAppMenu = null
                                recordConfirmTarget = app
                            },
                        )
                    }
                    AppleHairlineDivider(startIndent = 48.dp)
                    AppSheetListAction(
                        icon = Icons.Rounded.CleaningServices,
                        label = stringResource(R.string.app_clear_data),
                        onClick = {
                            selectedAppMenu = null
                            pendingConfirm = app to AppConfirmAction.CLEAR_DATA
                        },
                    )
                }
                if (app.removable) {
                    AppleGroupCard {
                        AppSheetListAction(
                            icon = Icons.Rounded.DeleteOutline,
                            label = stringResource(R.string.app_uninstall),
                            tint = apple.redText,
                            onClick = {
                                selectedAppMenu = null
                                pendingConfirm = app to AppConfirmAction.UNINSTALL
                            },
                        )
                    }
                }
            }
        }
    }

    appPrefsTarget?.let { app ->
        var orient by remember(app.bundleId) { mutableIntStateOf(AppPrefs.getOrientation(context, app.bundleId)) }
        var floating by remember(app.bundleId) { mutableIntStateOf(AppPrefs.getFloatingBar(context, app.bundleId)) }

        val orientOptions = listOf(
            AppPrefs.FOLLOW to R.string.app_prefs_follow,
            AppPrefs.ORIENT_PORTRAIT to R.string.app_prefs_orient_portrait,
            AppPrefs.ORIENT_LANDSCAPE to R.string.app_prefs_orient_landscape,
        )
        val floatOptions = listOf(
            AppPrefs.FOLLOW to R.string.app_prefs_follow,
            AppPrefs.TOGGLE_ON to R.string.app_prefs_show,
            AppPrefs.TOGGLE_OFF to R.string.app_prefs_hide,
        )

        AppleAlertDialog(
            onDismissRequest = { appPrefsTarget = null },
            title = "${app.displayName} · ${stringResource(R.string.app_prefs_title)}",
            wide = true,
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.app_prefs_orient),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = apple.secondaryLabel,
                        )
                        val orientIdx = orientOptions.indexOfFirst { it.first == orient }.coerceAtLeast(0)
                        AppleSegmentedControl(
                            options = orientOptions.map { stringResource(it.second) },
                            selectedIndex = orientIdx,
                            onSelect = { idx ->
                                val mode = orientOptions[idx].first
                                orient = mode
                                AppPrefs.setOrientation(appContext, app.bundleId, mode)
                            },
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.app_prefs_floating_bar),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = apple.secondaryLabel,
                        )
                        val floatIdx = floatOptions.indexOfFirst { it.first == floating }.coerceAtLeast(0)
                        AppleSegmentedControl(
                            options = floatOptions.map { stringResource(it.second) },
                            selectedIndex = floatIdx,
                            onSelect = { idx ->
                                val mode = floatOptions[idx].first
                                floating = mode
                                AppPrefs.setFloatingBar(appContext, app.bundleId, mode)
                            },
                        )
                    }
                }
            },
            actions = buildList {
                if (orient != AppPrefs.FOLLOW || floating != AppPrefs.FOLLOW) {
                    add(
                        AppleAlertAction(
                            label = stringResource(R.string.app_prefs_reset),
                            destructive = true,
                            onClick = {
                                AppPrefs.clear(appContext, app.bundleId)
                                orient = AppPrefs.FOLLOW
                                floating = AppPrefs.FOLLOW
                            },
                        ),
                    )
                }
                add(
                    AppleAlertAction(
                        label = stringResource(R.string.update_close),
                        bold = true,
                        onClick = { appPrefsTarget = null },
                    ),
                )
            },
        )
    }

    pendingConfirm?.let { (target, action) ->
        val isUninstall = action == AppConfirmAction.UNINSTALL
        AppleAlertDialog(
            onDismissRequest = { if (!confirmActionBusy) pendingConfirm = null },
            dismissOnClickOutside = !confirmActionBusy,
            title = stringResource(if (isUninstall) R.string.app_uninstall else R.string.app_clear_data),
            message = stringResource(
                when {
                    isUninstall && target.system -> R.string.app_uninstall_system_confirm
                    isUninstall -> R.string.app_uninstall_confirm
                    else -> R.string.app_clear_data_confirm
                },
                target.displayName,
            ),
            content = if (confirmActionBusy) {
                {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        AppleActivityIndicator(size = 18.dp, color = apple.accent)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(if (isUninstall) R.string.app_uninstalling else R.string.app_clearing_data),
                            style = MaterialTheme.typography.bodySmall,
                            color = apple.secondaryLabel,
                        )
                    }
                }
            } else null,
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(R.string.cancel),
                    enabled = !confirmActionBusy,
                    onClick = { pendingConfirm = null },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.confirm),
                    bold = true,
                    destructive = true,
                    enabled = !confirmActionBusy,
                    onClick = {
                        confirmActionBusy = true
                        scope.launch(Dispatchers.IO) {
                            val ok = if (isUninstall) {
                                AppRegistry.uninstallApp(appContext, target)
                            } else {
                                AppRegistry.clearAppData(appContext, target.bundleId)
                            }
                            withContext(Dispatchers.Main) {
                                confirmActionBusy = false
                                pendingConfirm = null
                                onTriggerRefresh()
                                val toastText = context.getString(
                                    if (isUninstall) {
                                        if (ok) R.string.app_uninstalled_done else R.string.app_uninstall_failed
                                    } else {
                                        R.string.app_data_cleared
                                    },
                                    target.displayName,
                                )
                                Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                ),
            ),
        )
    }

    exportChoiceTarget?.let { app ->
        AppleAlertDialog(
            onDismissRequest = { exportChoiceTarget = null },
            title = stringResource(R.string.app_export_dialog_title, app.displayName),
            message = stringResource(R.string.app_export_dialog_desc),
            wide = true,
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(R.string.app_export_share),
                    bold = true,
                    enabled = exportProgress == null,
                    onClick = {
                        exportChoiceTarget = null
                        runIpaExport(app) { listener, cancelFlag ->
                            val file = IpaExporter.exportForShare(appContext, app, listener, cancelFlag)
                            file to file.length()
                        }
                    },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.app_export_save),
                    enabled = exportProgress == null,
                    onClick = {
                        exportChoiceTarget = null
                        pendingSaveTarget = app
                        saveIpaLauncher.launch(IpaExporter.suggestedFileName(app))
                    },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.cancel),
                    onClick = { exportChoiceTarget = null },
                ),
            ),
        )
    }

    exportProgress?.let { prog ->
        val total = prog.totalBytes
        val done = prog.doneBytes.coerceIn(0L, total.coerceAtLeast(0L))
        val fraction = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
        AppleAlertDialog(
            onDismissRequest = { prog.cancelFlag.set(true) },
            title = stringResource(R.string.app_exporting_title, prog.appName),
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (total > 0L) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            color = apple.accent,
                            trackColor = apple.secondaryFill,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        )
                        val doneText = Formatter.formatShortFileSize(context, done)
                        val totalText = Formatter.formatShortFileSize(context, total)
                        Text(
                            text = "$doneText / $totalText (${(fraction * 100).toInt()}%)",
                            style = MaterialTheme.typography.bodySmall,
                            color = apple.secondaryLabel,
                        )
                    } else {
                        LinearProgressIndicator(
                            color = apple.accent,
                            trackColor = apple.secondaryFill,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        )
                        Text(
                            text = stringResource(R.string.app_exporting_scanning),
                            style = MaterialTheme.typography.bodySmall,
                            color = apple.secondaryLabel,
                        )
                    }
                    if (prog.currentEntry.isNotEmpty()) {
                        Text(
                            text = prog.currentEntry,
                            style = MaterialTheme.typography.labelSmall,
                            color = apple.secondaryLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(R.string.cancel),
                    onClick = { prog.cancelFlag.set(true) },
                ),
            ),
        )
    }

    if (showManageHiddenDialog) {
        ManageHiddenAppsDialog(
            userApps = state.userApps,
            systemApps = state.systemApps,
            hiddenApps = state.hiddenApps,
            onToggleHidden = { app, hidden -> setAppHidden(app, hidden) },
            onRestoreAll = { restoreAllHiddenApps() },
            onDismiss = { showManageHiddenDialog = false },
        )
    }

    if (showOtaDialog) {
        OtaInstallDialog(
            initialUrl = otaInitialUrl,
            onDismiss = { showOtaDialog = false },
            onInstalled = {
                showOtaDialog = false
                Toast.makeText(context, R.string.ipa_installed_bg, Toast.LENGTH_LONG).show()
                onTriggerRefresh()
                activity.scheduleDelayedRefresh()
            },
        )
    }

    recordConfirmTarget?.let { target ->
        val existingId = recordingAppId
        val switchNote = if (existingId != null && existingId != target.bundleId) {
            stringResource(
                R.string.record_logs_start_switch_note,
                recordingAppName ?: existingId,
                target.displayName,
            )
        } else {
            ""
        }
        AppleAlertDialog(
            onDismissRequest = { recordConfirmTarget = null },
            title = stringResource(R.string.record_logs_start_title, target.displayName),
            message = stringResource(R.string.record_logs_start_desc, target.displayName) + switchNote,
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(R.string.cancel),
                    onClick = { recordConfirmTarget = null },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.record_logs_start_btn),
                    bold = true,
                    onClick = {
                        recordConfirmTarget = null
                        scope.launch(Dispatchers.IO) {
                            val ok = RecordLog.set(appContext, target)
                            if (!ok) {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.record_logs_unavailable, target.displayName),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                                return@launch
                            }
                            ContainerActivity.finishAllTasks()
                            Kernel.shutdown(appContext)
                            withContext(Dispatchers.Main) {
                                refreshRecordingState()
                                statusTick++
                                launchIosApp(context, target.bundleId, target.displayName)
                            }
                        }
                    },
                ),
            ),
        )
    }

    recordedLogZip?.let { zip ->
        AppleAlertDialog(
            onDismissRequest = { recordedLogZip = null },
            title = stringResource(R.string.record_logs_share_title),
            message = stringResource(R.string.record_logs_share_privacy),
            actions = listOf(
                AppleAlertAction(
                    label = stringResource(R.string.cancel),
                    onClick = { recordedLogZip = null },
                ),
                AppleAlertAction(
                    label = stringResource(R.string.record_logs_share_btn),
                    bold = true,
                    onClick = {
                        recordedLogZip = null
                        LogShare.share(activity, zip)
                    },
                ),
            ),
        )
    }

    availableUpdate?.let { info ->
        UpdateDialog(
            info = info,
            currentVersion = version,
            allowSkip = true,
            onDismiss = { availableUpdate = null },
            onSkipVersion = { UpdateChecker.ignoreTag(appContext, it) },
        )
    }
}

@Composable
private fun OtaInstallDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onInstalled: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()

    var urlText by remember(initialUrl) { mutableStateOf(initialUrl) }
    var manualTlsToggle by remember { mutableStateOf(false) }
    var allowSelfSigned by remember(initialUrl) {
        val extracted = OtaInstaller.extractDownloadUrl(initialUrl)
        mutableStateOf(OtaInstaller.isPrivateLanUrl(extracted))
    }
    var running by remember { mutableStateOf(false) }
    var indeterminate by remember { mutableStateOf(true) }
    var fraction by remember { mutableStateOf(0f) }
    var phaseText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var tlsUntrusted by remember { mutableStateOf(false) }

    fun startOta(trustSelfSigned: Boolean) {
        if (running) return
        running = true
        indeterminate = true
        fraction = 0f
        phaseText = context.getString(R.string.ota_fetching_manifest)
        errorText = null
        tlsUntrusted = false

        scope.launch(Dispatchers.IO) {
            val res = OtaInstaller.downloadAndInstall(appContext, urlText, trustSelfSigned) { phase, done, total ->
                val text = when (phase) {
                    "manifest" -> context.getString(R.string.ota_fetching_manifest)
                    "installing" -> context.getString(R.string.ota_installing)
                    else -> if (total > 0) {
                        val pct = (done * 100f / total).toInt().coerceIn(0, 100)
                        context.getString(R.string.ota_downloading, Setup.bytes(done), Setup.bytes(total), pct)
                    } else {
                        Setup.bytes(done)
                    }
                }
                val isIndet = phase != "downloading" || total <= 0L
                val frac = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                scope.launch(Dispatchers.Main) {
                    indeterminate = isIndet
                    fraction = frac
                    phaseText = text
                }
            }
            withContext(Dispatchers.Main) {
                running = false
                if (res.ok) {
                    onInstalled()
                } else {
                    tlsUntrusted = res.tlsUntrusted
                    errorText = if (res.tlsUntrusted) {
                        context.getString(R.string.ota_tls_untrusted_hint)
                    } else {
                        context.getString(R.string.ota_failed, res.error ?: "unknown")
                    }
                }
            }
        }
    }

    val apple = IpaBoxThemeTokens.apple
    AppleAlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        dismissOnClickOutside = !running,
        title = stringResource(R.string.ota_dialog_title),
        wide = true,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AppleTextField(
                    value = urlText,
                    onValueChange = { next ->
                        urlText = next
                        errorText = null
                        tlsUntrusted = false
                        if (!manualTlsToggle) {
                            allowSelfSigned = OtaInstaller.isPrivateLanUrl(OtaInstaller.extractDownloadUrl(next))
                        }
                    },
                    placeholder = stringResource(R.string.ota_url_placeholder),
                    singleLine = false,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !running) {
                                val clip = context.getSystemService(ClipboardManager::class.java)
                                    ?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                if (!clip.isNullOrBlank()) {
                                    urlText = clip.trim()
                                    errorText = null
                                    tlsUntrusted = false
                                    if (!manualTlsToggle) {
                                        allowSelfSigned = OtaInstaller.isPrivateLanUrl(OtaInstaller.extractDownloadUrl(urlText))
                                    }
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ota_paste),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = apple.accentText,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !running) {
                            manualTlsToggle = true
                            allowSelfSigned = !allowSelfSigned
                        }
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ota_trust_self_signed),
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.label,
                        modifier = Modifier.weight(1f),
                    )
                    if (allowSelfSigned) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = apple.accent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                if (running) {
                    if (indeterminate) {
                        LinearProgressIndicator(
                            color = apple.accent,
                            trackColor = apple.secondaryFill,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { fraction },
                            color = apple.accent,
                            trackColor = apple.secondaryFill,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        )
                    }
                    Text(
                        text = phaseText,
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.secondaryLabel,
                    )
                }

                errorText?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = IpaBoxThemeTokens.status.error,
                    )
                }
            }
        },
        actions = buildList {
            add(
                AppleAlertAction(
                    label = stringResource(if (tlsUntrusted) R.string.ota_trust_and_retry else R.string.ota_start_install),
                    bold = true,
                    enabled = !running && OtaInstaller.extractDownloadUrl(urlText) != null,
                    onClick = {
                        val trustNow = if (tlsUntrusted) true else allowSelfSigned
                        if (tlsUntrusted) {
                            allowSelfSigned = true
                            manualTlsToggle = true
                        }
                        startOta(trustNow)
                    },
                ),
            )
            if (!running) {
                add(
                    AppleAlertAction(
                        label = stringResource(R.string.cancel),
                        onClick = onDismiss,
                    ),
                )
            }
        },
    )
}

private object IosStoreCompanion {
    const val PACKAGE = "com.wind.iosstore"
    const val RELEASES_URL = "https://github.com/WindySha/iOSStore/releases/latest"

    fun isInstalled(context: Context): Boolean =
        context.packageManager.getLaunchIntentForPackage(PACKAGE) != null

    fun open(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE) ?: return false
        return runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }

    fun openReleases(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.isSuccess
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InstallAppBottomSheet(
    iosStoreInstalled: Boolean,
    onDismiss: () -> Unit,
    onOpenRepoStore: () -> Unit,
    onImportIpa: () -> Unit,
    onInstallUrl: () -> Unit,
    onOpenIosStore: () -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = apple.groupedBackground,
        dragHandle = { AppleSheetDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppleSheetHeader(
                title = stringResource(R.string.install_sheet_title),
                onClose = onDismiss,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            AppleGroupCard {
                InstallMethodRow(
                    icon = Icons.Rounded.ShoppingBag,
                    iconContainerColor = apple.accent,
                    iconTint = Color.White,
                    title = stringResource(R.string.btn_open_repo_store),
                    subtitle = stringResource(R.string.install_repo_desc),
                    onClick = onOpenRepoStore,
                )
                AppleHairlineDivider(startIndent = 60.dp)
                InstallMethodRow(
                    icon = Icons.Rounded.FileOpen,
                    iconContainerColor = apple.indigo,
                    iconTint = Color.White,
                    title = stringResource(R.string.btn_import_ipa),
                    subtitle = stringResource(R.string.install_ipa_desc),
                    onClick = onImportIpa,
                )
                AppleHairlineDivider(startIndent = 60.dp)
                InstallMethodRow(
                    icon = Icons.Rounded.Link,
                    iconContainerColor = apple.teal,
                    iconTint = Color.White,
                    title = stringResource(R.string.btn_install_url_short),
                    subtitle = stringResource(R.string.install_url_desc),
                    onClick = onInstallUrl,
                )
                AppleHairlineDivider(startIndent = 60.dp)
                InstallMethodRow(
                    icon = Icons.Rounded.Storefront,
                    iconContainerColor = apple.orange,
                    iconTint = Color.White,
                    title = stringResource(R.string.install_ios_store_title),
                    subtitle = stringResource(
                        if (iosStoreInstalled) {
                            R.string.install_ios_store_desc_installed
                        } else {
                            R.string.install_ios_store_desc_install
                        },
                    ),
                    onClick = onOpenIosStore,
                )
            }
        }
    }
}

@Composable
private fun InstallMethodRow(
    icon: ImageVector,
    iconContainerColor: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        AppleIconBadge(
            icon = icon,
            backgroundColor = iconContainerColor,
            iconTint = iconTint,
            size = 30.dp,
            iconSize = 18.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = apple.label,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = apple.secondaryLabel,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = apple.tertiaryLabel,
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContainerControlBottomSheet(
    version: String,
    running: Boolean,
    statusDotColor: Color,
    statusText: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onStart: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = apple.groupedBackground,
        dragHandle = { AppleSheetDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AppleSheetHeader(
                title = stringResource(R.string.container_sheet_title),
                trailingBadge = "v$version",
                onClose = onDismiss,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            AppleGroupCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(statusDotColor),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.titleMedium,
                        color = apple.label,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (busy) {
                LinearProgressIndicator(
                    color = apple.accent,
                    trackColor = apple.secondaryFill,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                )
            }

            if (running) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AppleTintedButton(
                        onClick = onRestart,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.settings_restart_action),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    AppleDestructiveButton(
                        onClick = onStop,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PowerSettingsNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.btn_stop_container),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                AppleProminentButton(
                    onClick = onStart,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_start_container))
                }
            }
        }
    }
}

@Composable
private fun AppSheetQuickAction(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val apple = IpaBoxThemeTokens.apple
    val containerColor = if (highlighted) {
        apple.accent.copy(alpha = if (apple.isDark) 0.22f else 0.14f)
    } else {
        apple.cellBackground
    }
    val contentColor = if (highlighted) {
        apple.accentText
    } else {
        apple.label
    }
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .defaultMinSize(minHeight = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AppSheetListAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = IpaBoxThemeTokens.apple.label,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SetupRequiredCard(
    progress: SetupDownloadProgress?,
    onStartSetup: () -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    AppleGroupCard {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = stringResource(R.string.setup_card_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = apple.label,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.setup_card_body),
                style = MaterialTheme.typography.bodyMedium,
                color = apple.secondaryLabel,
            )
            if (progress != null && progress.active) {
                Spacer(modifier = Modifier.height(12.dp))
                if (progress.indeterminate) {
                    LinearProgressIndicator(
                        color = apple.accent,
                        trackColor = apple.secondaryFill,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { progress.fraction },
                        color = apple.accent,
                        trackColor = apple.secondaryFill,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = progress.headline,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = apple.label,
                )
                if (progress.detail.isNotEmpty()) {
                    Text(
                        text = progress.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.secondaryLabel,
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            AppleProminentButton(
                onClick = onStartSetup,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    stringResource(
                        if (progress != null && progress.active) R.string.btn_view_progress else R.string.btn_start_setup,
                    ),
                )
            }
        }
    }
}

@Composable
internal fun ManageHiddenAppsDialog(
    userApps: List<AppRegistry.AppInfo>,
    systemApps: List<AppRegistry.AppInfo>,
    hiddenApps: Set<String>,
    onToggleHidden: (AppRegistry.AppInfo, Boolean) -> Unit,
    onRestoreAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    var filter by remember { mutableStateOf("") }
    val trimmed = filter.trim()
    val sortComparator = remember {
        compareBy<AppRegistry.AppInfo>(
            { appIndexLetter(it.displayName) == '#' },
            { appIndexLetter(it.displayName) },
            { it.displayName.lowercase(Locale.ROOT) },
        )
    }
    fun matchesFilter(app: AppRegistry.AppInfo): Boolean =
        trimmed.isEmpty() ||
            app.displayName.contains(trimmed, ignoreCase = true) ||
            app.bundleId.contains(trimmed, ignoreCase = true)

    val hiddenGroup = remember(userApps, systemApps, hiddenApps, trimmed) {
        (userApps + systemApps)
            .filter { it.bundleId in hiddenApps && matchesFilter(it) }
            .sortedWith(sortComparator)
    }
    val visibleUsers = remember(userApps, hiddenApps, trimmed) {
        userApps
            .filter { it.bundleId !in hiddenApps && matchesFilter(it) }
            .sortedWith(sortComparator)
    }
    val visibleSystems = remember(systemApps, hiddenApps, trimmed) {
        systemApps
            .filter { it.bundleId !in hiddenApps && matchesFilter(it) }
            .sortedWith(sortComparator)
    }

    val apple = IpaBoxThemeTokens.apple
    AppleAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.manage_hidden_title),
        message = stringResource(R.string.manage_hidden_desc),
        wide = true,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppleTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    placeholder = stringResource(R.string.search_apps_hint),
                )
                if (hiddenGroup.isEmpty() && visibleUsers.isEmpty() && visibleSystems.isEmpty()) {
                    Text(
                        text = stringResource(R.string.search_apps_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.secondaryLabel,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (hiddenGroup.isNotEmpty()) {
                            item(key = "hdr_hidden") {
                                Text(
                                    text = stringResource(R.string.manage_hidden_group),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = apple.secondaryLabel,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                                )
                            }
                            listItems(hiddenGroup, key = { "dlg_h_${it.bundleId}" }) { app ->
                                HiddenPickerRow(
                                    app = app,
                                    checked = true,
                                    onCheckedChange = { onToggleHidden(app, it) },
                                )
                            }
                        }
                        if (visibleUsers.isNotEmpty()) {
                            item(key = "hdr_users") {
                                Text(
                                    text = stringResource(R.string.manage_pinned_user_group),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = apple.secondaryLabel,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                                )
                            }
                            listItems(visibleUsers, key = { "dlg_u_${it.bundleId}" }) { app ->
                                HiddenPickerRow(
                                    app = app,
                                    checked = false,
                                    onCheckedChange = { onToggleHidden(app, it) },
                                )
                            }
                        }
                        if (visibleSystems.isNotEmpty()) {
                            item(key = "hdr_systems") {
                                Text(
                                    text = stringResource(R.string.manage_pinned_system_group),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = apple.secondaryLabel,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                                )
                            }
                            listItems(visibleSystems, key = { "dlg_s_${it.bundleId}" }) { app ->
                                HiddenPickerRow(
                                    app = app,
                                    checked = false,
                                    onCheckedChange = { onToggleHidden(app, it) },
                                )
                            }
                        }
                    }
                }
            }
        },
        actions = buildList {
            if (hiddenApps.isNotEmpty()) {
                add(
                    AppleAlertAction(
                        label = stringResource(R.string.manage_hidden_restore_all),
                        onClick = onRestoreAll,
                    ),
                )
            }
            add(
                AppleAlertAction(
                    label = stringResource(R.string.done),
                    bold = true,
                    onClick = onDismiss,
                ),
            )
        },
    )
}

@Composable
private fun HiddenPickerRow(
    app: AppRegistry.AppInfo,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp, vertical = 6.dp),
    ) {
        AppIconGraphic(
            app = app,
            size = 34.dp,
            cornerRadius = 8.dp,
            vectorSize = 17.dp,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.displayName,
                style = MaterialTheme.typography.bodyMedium,
                color = apple.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = app.bundleId,
                style = MaterialTheme.typography.labelSmall,
                color = apple.secondaryLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (checked) {
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = apple.accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun AppIconGraphic(
    app: AppRegistry.AppInfo,
    size: Dp,
    cornerRadius: Dp,
    vectorSize: Dp,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val borderWidth = if (highlighted) 2.dp else 0.5.dp
    val borderColor = if (highlighted) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    val bmp = app.icon
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = app.displayName,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape)
                .border(borderWidth, borderColor, shape),
        )
    } else {
        val sysIcon = if (app.system) systemToolVectorIcon(app.bundleId) else null
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(Color(HomeShortcuts.tileColor(app.bundleId)))
                .border(borderWidth, borderColor, shape),
        ) {
            if (sysIcon != null) {
                Icon(
                    imageVector = sysIcon,
                    contentDescription = app.displayName,
                    tint = Color.White,
                    modifier = Modifier.size(vectorSize),
                )
            } else {
                val initial = if (app.displayName.isEmpty()) "?" else app.displayName.take(1).uppercase()
                Text(
                    text = initial,
                    style = if (size >= 50.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun EmptyAppsCard(
    hasHiddenApps: Boolean = false,
    onImportIpa: () -> Unit,
    onManageHidden: () -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    AppleGroupCard {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
        ) {
            AppleIconBadge(
                icon = if (hasHiddenApps) Icons.Rounded.VisibilityOff else Icons.Rounded.Apps,
                backgroundColor = apple.accent,
                size = 48.dp,
                iconSize = 24.dp,
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(if (hasHiddenApps) R.string.all_apps_hidden_title else R.string.no_ipa_apps_title),
                style = MaterialTheme.typography.titleMedium,
                color = apple.label,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(if (hasHiddenApps) R.string.all_apps_hidden_body else R.string.no_ipa_apps_body),
                style = MaterialTheme.typography.bodySmall,
                color = apple.secondaryLabel,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(18.dp))
            if (hasHiddenApps) {
                AppleProminentButton(onClick = onManageHidden) {
                    Icon(
                        imageVector = Icons.Rounded.VisibilityOff,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.manage_hidden_title))
                }
            } else {
                AppleProminentButton(onClick = onImportIpa) {
                    Icon(
                        imageVector = Icons.Rounded.FileOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.btn_import_ipa))
                }
            }
        }
    }
}

private data class AppTileMetrics(
    val iconSize: Dp,
    val cornerRadius: Dp,
    val vectorSize: Dp,
)

private fun appTileMetrics(gridColumns: Int): AppTileMetrics = when (gridColumns) {
    3 -> AppTileMetrics(64.dp, 64.dp * 0.225f, 30.dp)
    5 -> AppTileMetrics(50.dp, 50.dp * 0.225f, 23.dp)
    else -> AppTileMetrics(58.dp, 58.dp * 0.225f, 27.dp)
}

@Composable
internal fun rememberSkeletonShimmerBrush(): Brush {
    val base = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlight = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f).compositeOver(base)
    val transition = rememberInfiniteTransition(label = "skeletonShimmer")
    val translate by transition.animateFloat(
        initialValue = -300f,
        targetValue = 1100f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "skeletonShimmerTranslate",
    )
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(translate, translate * 0.45f),
        end = Offset(translate + 320f, translate * 0.45f + 220f),
    )
}

@Composable
private fun SkeletonAppTile(
    gridColumns: Int,
    hideLabel: Boolean,
    brush: Brush,
) {
    val metrics = appTileMetrics(gridColumns)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp, horizontal = 2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(metrics.iconSize)
                .clip(RoundedCornerShape(metrics.cornerRadius))
                .background(brush),
        )
        if (!hideLabel) {
            Spacer(modifier = Modifier.height(if (gridColumns >= 5) 5.dp else 7.dp))
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(11.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(brush),
            )
        }
    }
}

@Composable
private fun installPhaseLabel(install: ActiveInstall): String {
    val pct = (install.progress * 100f).roundToInt().coerceIn(0, 99)
    return when (install.phase) {
        InstallPhase.WAITING -> stringResource(R.string.install_phase_waiting)
        InstallPhase.DOWNLOADING -> stringResource(R.string.install_phase_downloading, pct)
        InstallPhase.EXTRACTING -> stringResource(R.string.install_phase_extracting, pct)
        InstallPhase.INSTALLING -> stringResource(R.string.install_phase_installing)
        InstallPhase.FINISHING -> install.displayName
    }
}

/**
 * Native iOS Home Screen–style radial install overlay:
 * dark translucent veil over the icon, centered white ring, and clockwise pie-sector reveal
 * that expands and fades out once installation finishes.
 */
@Composable
private fun IosInstallOverlay(
    install: ActiveInstall,
    size: Dp,
    cornerRadius: Dp,
) {
    val animProgress by animateFloatAsState(
        targetValue = install.progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "iosInstallProgress",
    )
    val finishFrac by animateFloatAsState(
        targetValue = if (install.phase == InstallPhase.FINISHING) 1f else 0f,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "iosInstallFinish",
    )
    val ringStrokeWidth = 1.75.dp
    Canvas(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        val overlayAlpha = 0.56f * (1f - finishFrac)
        if (overlayAlpha > 0.005f) {
            drawRect(color = Color.Black.copy(alpha = overlayAlpha))
        }
        val minDim = this.size.minDimension
        val pieRadius = minDim * (0.31f + 0.44f * finishFrac)
        if (animProgress > 0.005f) {
            drawArc(
                color = Color.Black,
                startAngle = -90f,
                sweepAngle = 360f * animProgress,
                useCenter = true,
                topLeft = Offset(center.x - pieRadius, center.y - pieRadius),
                size = Size(pieRadius * 2f, pieRadius * 2f),
                blendMode = BlendMode.Clear,
            )
        }
        val ringAlpha = 0.82f * (1f - finishFrac)
        if (ringAlpha > 0.005f) {
            val ringRadius = minDim * (0.34f + 0.42f * finishFrac)
            drawCircle(
                color = Color.White.copy(alpha = ringAlpha),
                radius = ringRadius,
                center = center,
                style = Stroke(width = ringStrokeWidth.toPx()),
            )
        }
    }
}

@Composable
private fun PendingInstallTile(
    install: ActiveInstall,
    gridColumns: Int,
    hideLabel: Boolean,
    onClick: () -> Unit,
) {
    val (iconSize, cornerRadius, vectorSize) = appTileMetrics(gridColumns)
    val shape = RoundedCornerShape(cornerRadius)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            val bmp = install.icon
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = install.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(iconSize)
                        .clip(shape)
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape),
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(iconSize)
                        .clip(shape)
                        .background(Color(HomeShortcuts.tileColor(install.bundleId ?: install.displayName)))
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape),
                ) {
                    val initial = install.displayName.take(1).uppercase()
                    if (initial.isNotEmpty() && initial != "I") {
                        Text(
                            text = initial,
                            style = if (iconSize >= 50.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White.copy(alpha = 0.65f),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = install.displayName,
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(vectorSize),
                        )
                    }
                }
            }
            IosInstallOverlay(
                install = install,
                size = iconSize,
                cornerRadius = cornerRadius,
            )
        }
        if (!hideLabel) {
            Spacer(modifier = Modifier.height(if (gridColumns >= 5) 5.dp else 7.dp))
            Text(
                text = installPhaseLabel(install),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 14.sp,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IosAppTile(
    app: AppRegistry.AppInfo,
    gridColumns: Int = ContainerSettings.GRID_COLUMNS_DEFAULT,
    hideLabel: Boolean = false,
    spotlight: TileSpotlight = TileSpotlight.NONE,
    activeInstall: ActiveInstall? = null,
    onLaunch: () -> Unit,
    onManage: () -> Unit,
) {
    val (iconSize, cornerRadius, vectorSize) = appTileMetrics(gridColumns)
    val animAlpha by animateFloatAsState(
        targetValue = when (spotlight) {
            TileSpotlight.NONE -> 1f
            TileSpotlight.MATCHED -> 1f
            TileSpotlight.DIMMED -> 0.22f
        },
        animationSpec = tween(140),
        label = "tileSpotlightAlpha",
    )
    val animScale by animateFloatAsState(
        targetValue = when (spotlight) {
            TileSpotlight.NONE -> 1f
            TileSpotlight.MATCHED -> 1.08f
            TileSpotlight.DIMMED -> 0.92f
        },
        animationSpec = tween(140),
        label = "tileSpotlightScale",
    )
    val matched = spotlight == TileSpotlight.MATCHED

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = animAlpha
                scaleX = animScale
                scaleY = animScale
            }
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onLaunch,
                onLongClick = onManage,
            )
            .padding(vertical = 6.dp, horizontal = 2.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            AppIconGraphic(
                app = app,
                size = iconSize,
                cornerRadius = cornerRadius,
                vectorSize = vectorSize,
                highlighted = matched,
            )
            if (activeInstall != null) {
                IosInstallOverlay(
                    install = activeInstall,
                    size = iconSize,
                    cornerRadius = cornerRadius,
                )
            }
        }

        if (!hideLabel) {
            Spacer(modifier = Modifier.height(if (gridColumns >= 5) 5.dp else 7.dp))

            Text(
                text = if (activeInstall != null) installPhaseLabel(activeInstall) else app.displayName,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (matched) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    matched -> MaterialTheme.colorScheme.primary
                    activeInstall != null && activeInstall.phase != InstallPhase.FINISHING -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.onSurface
                },
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 14.sp,
            )
        }
    }
}

@Composable
private fun AlphabetIndexBar(
    activeLetter: Char?,
    availableLetters: Set<Char>,
    onSelect: (Char, Float) -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var heightPx by remember { mutableIntStateOf(0) }

    fun pickAt(y: Float) {
        val h = heightPx.toFloat()
        if (h <= 0f) return
        val fraction = (y / h).coerceIn(0f, 0.9999f)
        val idx = (fraction * ALPHABET_INDEX_CHARS.size).toInt()
            .coerceIn(0, ALPHABET_INDEX_CHARS.lastIndex)
        onSelect(ALPHABET_INDEX_CHARS[idx], fraction)
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
            alpha = if (activeLetter != null) 0.92f else 0.65f,
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .width(24.dp)
            .onGloballyPositioned { heightPx = it.size.height }
            .pointerInput(Unit) {
                awaitEachGesture {
                    try {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        pickAt(down.position.y)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            change.consume()
                            pickAt(change.position.y)
                        }
                    } finally {
                        onRelease()
                    }
                }
            },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
        ) {
            for (ch in ALPHABET_INDEX_CHARS) {
                val isActive = ch == activeLetter
                val isAvailable = ch in availableLetters
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.height(15.dp),
                ) {
                    Text(
                        text = ch.toString(),
                        fontSize = if (isActive) 12.sp else 10.5.sp,
                        lineHeight = 12.sp,
                        fontWeight = when {
                            isActive -> FontWeight.Bold
                            isAvailable -> FontWeight.SemiBold
                            else -> FontWeight.Normal
                        },
                        color = when {
                            isActive -> MaterialTheme.colorScheme.primary
                            isAvailable -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
                        },
                    )
                }
            }
        }
    }
}

private fun systemToolVectorIcon(bundleId: String): ImageVector? = when (bundleId) {
    "com.apple.Preferences" -> Icons.Outlined.Settings
    "com.apple.mobilesafari" -> Icons.Outlined.Language
    "com.apple.DocumentsApp" -> Icons.Outlined.Folder
    "com.apple.mobileslideshow" -> Icons.Outlined.PhotoLibrary
    "com.apple.camera" -> Icons.Outlined.PhotoCamera
    "com.apple.mobilenotes" -> Icons.Outlined.EditNote
    "com.apple.mobiletimer" -> Icons.Outlined.Schedule
    "com.apple.calculator" -> Icons.Outlined.Calculate
    "com.apple.mobilecal" -> Icons.Outlined.CalendarMonth
    "com.apple.Maps" -> Icons.Outlined.Map
    "com.apple.weather" -> Icons.Outlined.Cloud
    "com.apple.Passbook" -> Icons.Outlined.AccountBalanceWallet
    "com.apple.reminders" -> Icons.Outlined.Checklist
    "com.apple.Music" -> Icons.Outlined.MusicNote
    "com.apple.iBooks" -> Icons.Outlined.MenuBook
    "com.apple.VoiceMemos" -> Icons.Outlined.Mic
    "com.apple.shortcuts" -> Icons.Outlined.Bolt
    "com.apple.tips" -> Icons.Outlined.Lightbulb
    "com.apple.stocks" -> Icons.Outlined.ShowChart
    "com.apple.compass" -> Icons.Outlined.Explore
    "com.apple.measure" -> Icons.Outlined.Straighten
    "com.apple.Translate" -> Icons.Outlined.Translate
    "com.apple.freeform" -> Icons.Outlined.Brush
    "com.apple.journal" -> Icons.Outlined.Book
    "com.apple.MobileAddressBook" -> Icons.Outlined.Contacts
    "com.apple.mobilemail" -> Icons.Outlined.Mail
    "com.apple.Health" -> Icons.Outlined.FavoriteBorder
    "com.apple.Fitness" -> Icons.Outlined.DirectionsRun
    "com.apple.podcasts" -> Icons.Outlined.Podcasts
    "com.apple.news" -> Icons.Outlined.Newspaper
    "com.apple.AppStore" -> Icons.Outlined.ShoppingBag
    "com.apple.MobileSMS" -> Icons.Outlined.ChatBubbleOutline
    "com.apple.facetime" -> Icons.Outlined.Videocam
    "com.apple.mobilephone" -> Icons.Outlined.Phone
    "com.apple.Magnifier" -> Icons.Outlined.Search
    "com.apple.findmy" -> Icons.Outlined.LocationOn
    "com.apple.Home" -> Icons.Outlined.Home
    "com.apple.Bridge" -> Icons.Outlined.Watch
    "com.apple.tv" -> Icons.Outlined.Tv
    else -> null
}
