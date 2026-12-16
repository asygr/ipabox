// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Brush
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
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.ipabox.app.ui.theme.IpaBoxTheme
import dev.ipabox.app.ui.theme.IpaBoxThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * iOS app container manager built with Jetpack Compose Material 3:
 * IPA import/install, container start/stop, per-app launch/pin/clear-data/uninstall.
 */
class LauncherActivity : ComponentActivity() {
    private val refreshSignal = mutableIntStateOf(0)
    private val pendingOtaUrl = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                    onTriggerRefresh = { refreshSignal.intValue++ },
                )
            }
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
        val total = FirmwareInstall.total().toFloat().coerceAtLeast(1f)
        val fraction = (inst.done.toFloat() / total).coerceIn(0f, 1f)
        val pct = (fraction * 100f).toInt()
        val detail = if (inst.rate > 0.0) {
            c.getString(R.string.time_left, Setup.duration(c, ((FirmwareInstall.total() - inst.done) / inst.rate).toLong()))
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
    val totalStr = Setup.bytes(FirmwareDownload.TOTAL)
    val fraction = (dl.done.toFloat() / FirmwareDownload.TOTAL.toFloat()).coerceIn(0f, 1f)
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
                Setup.duration(c, ((FirmwareDownload.TOTAL - dl.done) / dl.speed).toLong()),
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
    val userApps: List<AppRegistry.AppInfo> = emptyList(),
    val systemApps: List<AppRegistry.AppInfo> = emptyList(),
    val pinnedApps: Set<String> = emptySet(),
    val unpinnedUserApps: Set<String> = emptySet(),
)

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LauncherScreen(
    activity: LauncherActivity,
    refreshTick: Int,
    version: String,
    incomingOtaUrl: String?,
    onConsumeIncomingOta: () -> Unit,
    onTriggerRefresh: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var state by remember { mutableStateOf(LauncherSnapshot()) }
    var resumeCount by remember { mutableIntStateOf(0) }
    var statusTick by remember { mutableIntStateOf(0) }
    var containerRunning by remember { mutableStateOf(false) }
    var setupProgress by remember { mutableStateOf<SetupDownloadProgress?>(null) }
    var selectedAppMenu by remember { mutableStateOf<AppRegistry.AppInfo?>(null) }
    var appPrefsTarget by remember { mutableStateOf<AppRegistry.AppInfo?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var pendingConfirm by remember { mutableStateOf<Pair<AppRegistry.AppInfo, AppConfirmAction>?>(null) }
    var exportChoiceTarget by remember { mutableStateOf<AppRegistry.AppInfo?>(null) }
    var pendingSaveTarget by remember { mutableStateOf<AppRegistry.AppInfo?>(null) }
    var exportProgress by remember { mutableStateOf<IpaExportProgress?>(null) }
    var showManagePinnedDialog by remember { mutableStateOf(false) }
    var showOtaDialog by remember { mutableStateOf(false) }
    var otaInitialUrl by remember { mutableStateOf("") }
    var availableUpdate by remember { mutableStateOf<UpdateChecker.ReleaseInfo?>(null) }
    var userStoppedThisSession by remember { mutableStateOf(false) }
    var prewarmAttempted by remember { mutableStateOf(false) }
    var lastShortcutSig by remember { mutableStateOf<String?>(null) }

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
        if (!ContainerSettings.isAutoCheckUpdateEnabled(appContext)) return@LaunchedEffect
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
        containerRunning = withContext(Dispatchers.IO) {
            !Setup.needed(appContext) && Kernel.isRunning(appContext)
        }
    }

    LaunchedEffect(resumeCount, refreshTick) {
        val prevSig = lastShortcutSig
        val result = withContext(Dispatchers.IO) {
            val setupNeeded = Setup.needed(appContext)
            val gpu = ContainerSettings.isGpuEnabled(appContext)
            val showSystemTools = ContainerSettings.isShowSystemToolsEnabled(appContext)
            val userApps = if (setupNeeded) emptyList() else AppRegistry.scanUserApps(appContext)
            val systemApps = if (setupNeeded) emptyList() else AppRegistry.scanSystemApps(appContext)
            val pinnedApps = if (setupNeeded) emptySet() else ContainerSettings.getPinnedApps(appContext)
            val unpinnedUserApps = if (setupNeeded) emptySet() else ContainerSettings.getUnpinnedUserApps(appContext)
            val topApps = userApps.filter { it.bundleId !in unpinnedUserApps } +
                systemApps.filter { it.bundleId in pinnedApps }
            val allUnpinnedApps = userApps.filter { it.bundleId in unpinnedUserApps } +
                systemApps.filter { it.bundleId !in pinnedApps }
            val sig = if (setupNeeded) {
                null
            } else {
                (topApps + allUnpinnedApps).joinToString("|") { "${it.bundleId}=${it.displayName}" }
            }
            if (!setupNeeded && sig != prevSig) {
                HomeShortcuts.syncShortcuts(appContext, topApps, allUnpinnedApps)
            }
            LauncherSnapshot(
                loaded = true,
                setupNeeded = setupNeeded,
                gpuEnabled = gpu,
                showSystemTools = showSystemTools,
                userApps = userApps,
                systemApps = systemApps,
                pinnedApps = pinnedApps,
                unpinnedUserApps = unpinnedUserApps,
            ) to sig
        }
        lastShortcutSig = result.second
        state = result.first
    }

    fun togglePinToTop(app: AppRegistry.AppInfo, pinned: Boolean) {
        ContainerSettings.setPinnedToTop(appContext, app.bundleId, app.system, pinned)
        val nextPinned = if (app.system) {
            if (pinned) state.pinnedApps + app.bundleId else state.pinnedApps - app.bundleId
        } else {
            state.pinnedApps
        }
        val nextUnpinnedUser = if (!app.system) {
            if (pinned) state.unpinnedUserApps - app.bundleId else state.unpinnedUserApps + app.bundleId
        } else {
            state.unpinnedUserApps
        }
        val nextState = state.copy(pinnedApps = nextPinned, unpinnedUserApps = nextUnpinnedUser)
        state = nextState
        val nextTop = nextState.userApps.filter { it.bundleId !in nextUnpinnedUser } +
            nextState.systemApps.filter { it.bundleId in nextPinned }
        val nextRest = nextState.userApps.filter { it.bundleId in nextUnpinnedUser } +
            nextState.systemApps.filter { it.bundleId !in nextPinned }
        lastShortcutSig = (nextTop + nextRest).joinToString("|") { "${it.bundleId}=${it.displayName}" }
        scope.launch(Dispatchers.IO) {
            HomeShortcuts.syncShortcuts(appContext, nextTop, nextRest)
        }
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${stringResource(R.string.launcher_subtitle)} · v$version",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (state.loaded && !state.setupNeeded) {
                        IconButton(onClick = {
                            context.startActivity(Intent(context, FilesActivity::class.java))
                        }) {
                            Icon(
                                imageVector = Icons.Outlined.FolderOpen,
                                contentDescription = stringResource(R.string.files_title),
                            )
                        }
                    }
                    IconButton(onClick = {
                        context.startActivity(Intent(context, SettingsActivity::class.java))
                    }) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.settings_title),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
    ) { innerPadding ->
        val trimmedQuery = searchQuery.trim()
        val topApps = remember(state.userApps, state.systemApps, state.pinnedApps, state.unpinnedUserApps) {
            state.userApps.filter { it.bundleId !in state.unpinnedUserApps } +
                state.systemApps.filter { it.bundleId in state.pinnedApps }
        }
        val bottomApps = remember(
            state.userApps,
            state.systemApps,
            state.pinnedApps,
            state.unpinnedUserApps,
            state.showSystemTools,
        ) {
            val unpinnedUsers = state.userApps.filter { it.bundleId in state.unpinnedUserApps }
            val unpinnedSystems = if (state.showSystemTools) {
                state.systemApps.filter { it.bundleId !in state.pinnedApps }
            } else {
                emptyList()
            }
            unpinnedUsers + unpinnedSystems
        }
        val filteredTopApps = remember(topApps, trimmedQuery) {
            if (trimmedQuery.isEmpty()) topApps
            else topApps.filter {
                it.displayName.contains(trimmedQuery, ignoreCase = true) ||
                    it.bundleId.contains(trimmedQuery, ignoreCase = true)
            }
        }
        val filteredBottomApps = remember(bottomApps, trimmedQuery) {
            if (trimmedQuery.isEmpty()) bottomApps
            else bottomApps.filter {
                it.displayName.contains(trimmedQuery, ignoreCase = true) ||
                    it.bundleId.contains(trimmedQuery, ignoreCase = true)
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 74.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                ContainerStatusCard(
                    state = state.copy(running = containerRunning),
                    onImportIpa = {
                        ensureKeepAliveNotificationPermission()
                        pickIpaLauncher.launch(arrayOf("*/*"))
                    },
                    onInstallUrl = {
                        otaInitialUrl = ""
                        showOtaDialog = true
                    },
                    onStopContainer = {
                        userStoppedThisSession = true
                        Toast.makeText(context, R.string.container_stopping, Toast.LENGTH_SHORT).show()
                        scope.launch(Dispatchers.IO) {
                            Kernel.shutdown(appContext)
                            withContext(Dispatchers.Main) { statusTick++ }
                        }
                    },
                )
            }

            if (state.loaded && state.setupNeeded) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SetupRequiredCard(
                        progress = setupProgress,
                        onStartSetup = {
                            context.startActivity(Intent(context, SetupActivity::class.java))
                        },
                    )
                }
            } else if (state.loaded) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        shape = RoundedCornerShape(28.dp),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.cancel),
                                    )
                                }
                            }
                        },
                        placeholder = { Text(stringResource(R.string.search_apps_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (trimmedQuery.isNotEmpty() && filteredTopApps.isEmpty() && filteredBottomApps.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = stringResource(R.string.search_apps_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                        )
                    }
                } else {
                    if (trimmedQuery.isEmpty() || filteredTopApps.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            val canCustomize = state.userApps.isNotEmpty() || state.systemApps.isNotEmpty()
                            SectionHeader(
                                title = stringResource(R.string.section_pinned_apps),
                                actionLabel = if (canCustomize) stringResource(R.string.section_manage_pinned) else null,
                                onAction = if (canCustomize) { { showManagePinnedDialog = true } } else null,
                            )
                        }
                        if (filteredTopApps.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyAppsCard()
                            }
                        } else {
                            items(filteredTopApps, key = { "top_${it.bundleId}" }) { app ->
                                IosAppTile(
                                    app = app,
                                    onLaunch = { launchIosApp(context, app.bundleId, app.displayName) },
                                    onManage = { selectedAppMenu = app },
                                )
                            }
                        }
                    }
                    if (filteredBottomApps.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SectionHeader(
                                title = stringResource(R.string.section_all_ios_apps),
                                trailingHint = stringResource(R.string.section_hint_long_press_pin),
                            )
                        }
                        items(filteredBottomApps, key = { "all_${it.bundleId}" }) { app ->
                            IosAppTile(
                                app = app,
                                onLaunch = { launchIosApp(context, app.bundleId, app.displayName) },
                                onManage = { selectedAppMenu = app },
                            )
                        }
                    }
                }
            }
        }
    }

    selectedAppMenu?.let { app ->
        var dataBytes by remember(app.bundleId) { mutableStateOf<Long?>(null) }
        LaunchedEffect(app.bundleId) {
            dataBytes = withContext(Dispatchers.IO) { AppRegistry.dataSize(appContext, app.bundleId) }
        }

        AlertDialog(
            onDismissRequest = { selectedAppMenu = null },
            title = {
                Text(
                    text = app.displayName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = buildString {
                            append(app.bundleId)
                            if (app.version.isNotEmpty()) {
                                append('\n')
                                append(stringResource(R.string.app_info_version, app.version))
                            }
                            dataBytes?.let { bytes ->
                                append('\n')
                                append(stringResource(R.string.app_data_size, Setup.bytes(bytes)))
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = {
                            selectedAppMenu = null
                            launchIosApp(context, app.bundleId, app.displayName)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.app_launch))
                    }
                    val isPinnedTop = if (app.system) {
                        app.bundleId in state.pinnedApps
                    } else {
                        app.bundleId !in state.unpinnedUserApps
                    }
                    FilledTonalButton(
                        onClick = {
                            val nextPinned = !isPinnedTop
                            selectedAppMenu = null
                            togglePinToTop(app, nextPinned)
                            Toast.makeText(
                                context,
                                context.getString(
                                    if (nextPinned) R.string.app_pinned_top_done else R.string.app_unpinned_top_done,
                                    app.displayName,
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PushPin,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(if (isPinnedTop) R.string.app_unpin_top else R.string.app_pin_top))
                    }
                    FilledTonalButton(
                        onClick = {
                            selectedAppMenu = null
                            HomeShortcuts.pinToHomeScreen(activity, app)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.AddToHomeScreen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.app_pin_home_detail))
                    }
                    if (!app.system || app.bundleId == "com.apple.DocumentsApp") {
                        FilledTonalButton(
                            onClick = {
                                selectedAppMenu = null
                                appPrefsTarget = app
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            val customized = AppPrefs.hasAnyOverride(context, app.bundleId)
                            Text(
                                text = if (customized) {
                                    "${stringResource(R.string.app_prefs_title)} · ${stringResource(R.string.app_prefs_customized)}"
                                } else {
                                    stringResource(R.string.app_prefs_title)
                                },
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                selectedAppMenu = null
                                val intent = Intent(context, FilesActivity::class.java)
                                if (!app.system) {
                                    intent.putExtra(FilesActivity.EXTRA_BUNDLE_ID, app.bundleId)
                                    intent.putExtra(FilesActivity.EXTRA_APP_NAME, app.displayName)
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.app_manage_files))
                        }
                    }
                    if (!app.system) {
                        FilledTonalButton(
                            onClick = {
                                selectedAppMenu = null
                                exportChoiceTarget = app
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.app_export_ipa))
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            selectedAppMenu = null
                            pendingConfirm = app to AppConfirmAction.CLEAR_DATA
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CleaningServices,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.app_clear_data))
                    }
                    if (!app.system) {
                        OutlinedButton(
                            onClick = {
                                selectedAppMenu = null
                                pendingConfirm = app to AppConfirmAction.UNINSTALL
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.app_uninstall),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { selectedAppMenu = null }) {
                    Text(stringResource(R.string.update_close))
                }
            },
        )
    }

    appPrefsTarget?.let { app ->
        var orient by remember(app.bundleId) { mutableIntStateOf(AppPrefs.getOrientation(context, app.bundleId)) }
        var fill by remember(app.bundleId) { mutableIntStateOf(AppPrefs.getFillScreen(context, app.bundleId)) }
        var floating by remember(app.bundleId) { mutableIntStateOf(AppPrefs.getFloatingBar(context, app.bundleId)) }

        val orientOptions = listOf(
            AppPrefs.FOLLOW to R.string.app_prefs_follow,
            AppPrefs.ORIENT_PORTRAIT to R.string.app_prefs_orient_portrait,
            AppPrefs.ORIENT_LANDSCAPE to R.string.app_prefs_orient_landscape,
        )
        val fillOptions = listOf(
            AppPrefs.FOLLOW to R.string.app_prefs_follow,
            AppPrefs.TOGGLE_ON to R.string.app_prefs_on,
            AppPrefs.TOGGLE_OFF to R.string.app_prefs_off,
        )
        val floatOptions = listOf(
            AppPrefs.FOLLOW to R.string.app_prefs_follow,
            AppPrefs.TOGGLE_ON to R.string.app_prefs_show,
            AppPrefs.TOGGLE_OFF to R.string.app_prefs_hide,
        )

        AlertDialog(
            onDismissRequest = { appPrefsTarget = null },
            title = {
                Text(
                    text = "${app.displayName} · ${stringResource(R.string.app_prefs_title)}",
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.app_prefs_orient),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            orientOptions.forEachIndexed { idx, (mode, labelRes) ->
                                SegmentedButton(
                                    selected = orient == mode,
                                    onClick = {
                                        orient = mode
                                        AppPrefs.setOrientation(appContext, app.bundleId, mode)
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, orientOptions.size),
                                ) {
                                    Text(stringResource(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.app_prefs_fill_screen),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            fillOptions.forEachIndexed { idx, (mode, labelRes) ->
                                SegmentedButton(
                                    selected = fill == mode,
                                    onClick = {
                                        fill = mode
                                        AppPrefs.setFillScreen(appContext, app.bundleId, mode)
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, fillOptions.size),
                                ) {
                                    Text(stringResource(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.app_prefs_floating_bar),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            floatOptions.forEachIndexed { idx, (mode, labelRes) ->
                                SegmentedButton(
                                    selected = floating == mode,
                                    onClick = {
                                        floating = mode
                                        AppPrefs.setFloatingBar(appContext, app.bundleId, mode)
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, floatOptions.size),
                                ) {
                                    Text(stringResource(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { appPrefsTarget = null }) {
                    Text(stringResource(R.string.update_close))
                }
            },
            dismissButton = {
                if (orient != AppPrefs.FOLLOW || fill != AppPrefs.FOLLOW || floating != AppPrefs.FOLLOW) {
                    TextButton(
                        onClick = {
                            AppPrefs.clear(appContext, app.bundleId)
                            orient = AppPrefs.FOLLOW
                            fill = AppPrefs.FOLLOW
                            floating = AppPrefs.FOLLOW
                        },
                    ) {
                        Text(stringResource(R.string.app_prefs_reset))
                    }
                }
            },
        )
    }

    pendingConfirm?.let { (target, action) ->
        val isUninstall = action == AppConfirmAction.UNINSTALL
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = {
                Text(stringResource(if (isUninstall) R.string.app_uninstall else R.string.app_clear_data))
            },
            text = {
                Text(
                    stringResource(
                        if (isUninstall) R.string.app_uninstall_confirm else R.string.app_clear_data_confirm,
                        target.displayName,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingConfirm = null
                        scope.launch(Dispatchers.IO) {
                            if (isUninstall) {
                                AppRegistry.uninstallApp(appContext, target)
                            } else {
                                AppRegistry.clearAppData(appContext, target.bundleId)
                            }
                            withContext(Dispatchers.Main) {
                                val toastText = context.getString(
                                    if (isUninstall) R.string.app_uninstalled_done else R.string.app_data_cleared,
                                    target.displayName,
                                )
                                Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                                onTriggerRefresh()
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirm = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    exportChoiceTarget?.let { app ->
        AlertDialog(
            onDismissRequest = { exportChoiceTarget = null },
            title = { Text(stringResource(R.string.app_export_dialog_title, app.displayName)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.app_export_dialog_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            exportChoiceTarget = null
                            runIpaExport(app) { listener, cancelFlag ->
                                val file = IpaExporter.exportForShare(appContext, app, listener, cancelFlag)
                                file to file.length()
                            }
                        },
                        enabled = exportProgress == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.app_export_share))
                            Text(
                                text = stringResource(R.string.app_export_share_detail),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = {
                            exportChoiceTarget = null
                            pendingSaveTarget = app
                            saveIpaLauncher.launch(IpaExporter.suggestedFileName(app))
                        },
                        enabled = exportProgress == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SaveAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.app_export_save))
                            Text(
                                text = stringResource(R.string.app_export_save_detail),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { exportChoiceTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    exportProgress?.let { prog ->
        val total = prog.totalBytes
        val done = prog.doneBytes.coerceIn(0L, total.coerceAtLeast(0L))
        val fraction = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
        AlertDialog(
            onDismissRequest = { prog.cancelFlag.set(true) },
            title = { Text(stringResource(R.string.app_exporting_title, prog.appName)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (total > 0L) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val doneText = Formatter.formatShortFileSize(context, done)
                        val totalText = Formatter.formatShortFileSize(context, total)
                        Text(
                            text = "$doneText / $totalText (${(fraction * 100).toInt()}%)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = stringResource(R.string.app_exporting_scanning),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (prog.currentEntry.isNotEmpty()) {
                        Text(
                            text = prog.currentEntry,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { prog.cancelFlag.set(true) }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showManagePinnedDialog) {
        ManagePinnedAppsDialog(
            userApps = state.userApps,
            systemApps = state.systemApps,
            pinnedApps = state.pinnedApps,
            unpinnedUserApps = state.unpinnedUserApps,
            onTogglePin = { app, pinned -> togglePinToTop(app, pinned) },
            onDismiss = { showManagePinnedDialog = false },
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

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text(stringResource(R.string.ota_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { next ->
                        urlText = next
                        errorText = null
                        tlsUntrusted = false
                        if (!manualTlsToggle) {
                            allowSelfSigned = OtaInstaller.isPrivateLanUrl(OtaInstaller.extractDownloadUrl(next))
                        }
                    },
                    enabled = !running,
                    placeholder = { Text(stringResource(R.string.ota_url_placeholder)) },
                    singleLine = false,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextButton(
                        enabled = !running,
                        onClick = {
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
                        },
                    ) {
                        Text(stringResource(R.string.ota_paste))
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = allowSelfSigned,
                        enabled = !running,
                        onCheckedChange = { checked ->
                            manualTlsToggle = true
                            allowSelfSigned = checked
                        },
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.ota_trust_self_signed),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (running) {
                    if (indeterminate) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        text = phaseText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
        confirmButton = {
            Button(
                enabled = !running && OtaInstaller.extractDownloadUrl(urlText) != null,
                onClick = {
                    val trustNow = if (tlsUntrusted) true else allowSelfSigned
                    if (tlsUntrusted) {
                        allowSelfSigned = true
                        manualTlsToggle = true
                    }
                    startOta(trustNow)
                },
            ) {
                Text(
                    stringResource(
                        if (tlsUntrusted) R.string.ota_trust_and_retry else R.string.ota_start_install,
                    ),
                )
            }
        },
        dismissButton = {
            if (!running) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            }
        },
    )
}

@Composable
private fun ContainerStatusCard(
    state: LauncherSnapshot,
    onImportIpa: () -> Unit,
    onInstallUrl: () -> Unit,
    onStopContainer: () -> Unit,
) {
    val statusColors = IpaBoxThemeTokens.status
    val modeLabel = stringResource(
        if (state.gpuEnabled) R.string.container_mode_gpu else R.string.container_mode_cpu,
    )
    val dotColor = when {
        !state.loaded -> MaterialTheme.colorScheme.outline
        state.setupNeeded -> statusColors.warning
        state.running -> statusColors.ok
        else -> MaterialTheme.colorScheme.outline
    }
    val statusLine = when {
        !state.loaded -> stringResource(R.string.gpu_checking)
        state.setupNeeded -> stringResource(R.string.container_need_setup)
        state.running -> stringResource(R.string.container_running, modeLabel)
        else -> stringResource(R.string.container_stopped, modeLabel)
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.loaded && !state.setupNeeded && state.running) {
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = onStopContainer,
                        modifier = Modifier.height(32.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PowerSettingsNew,
                            contentDescription = null,
                            tint = statusColors.error,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.btn_stop_short),
                            color = statusColors.error,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            if (state.loaded && !state.setupNeeded) {
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onImportIpa,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FileOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.btn_import_ipa),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    OutlinedButton(
                        onClick = onInstallUrl,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Link,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.btn_install_url_short),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupRequiredCard(
    progress: SetupDownloadProgress?,
    onStartSetup: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.setup_card_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.setup_card_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (progress != null && progress.active) {
                Spacer(modifier = Modifier.height(12.dp))
                if (progress.indeterminate) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { progress.fraction },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = progress.headline,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                )
                if (progress.detail.isNotEmpty()) {
                    Text(
                        text = progress.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Button(onClick = onStartSetup) {
                Icon(
                    imageVector = Icons.Outlined.Download,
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
private fun SectionHeader(
    title: String,
    trailingHint: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
        )
        if (!actionLabel.isNullOrEmpty() && onAction != null) {
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        } else if (!trailingHint.isNullOrEmpty()) {
            Text(
                text = trailingHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ManagePinnedAppsDialog(
    userApps: List<AppRegistry.AppInfo>,
    systemApps: List<AppRegistry.AppInfo>,
    pinnedApps: Set<String>,
    unpinnedUserApps: Set<String>,
    onTogglePin: (AppRegistry.AppInfo, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var filter by remember { mutableStateOf("") }
    val trimmed = filter.trim()
    val filteredUsers = remember(userApps, trimmed) {
        if (trimmed.isEmpty()) userApps
        else userApps.filter {
            it.displayName.contains(trimmed, ignoreCase = true) ||
                it.bundleId.contains(trimmed, ignoreCase = true)
        }
    }
    val filteredSystems = remember(systemApps, trimmed) {
        if (trimmed.isEmpty()) systemApps
        else systemApps.filter {
            it.displayName.contains(trimmed, ignoreCase = true) ||
                it.bundleId.contains(trimmed, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manage_pinned_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.manage_pinned_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    singleLine = true,
                    shape = RoundedCornerShape(20.dp),
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                        )
                    },
                    trailingIcon = {
                        if (filter.isNotEmpty()) {
                            IconButton(onClick = { filter = "" }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.cancel),
                                )
                            }
                        }
                    },
                    placeholder = { Text(stringResource(R.string.search_apps_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (filteredUsers.isEmpty() && filteredSystems.isEmpty()) {
                    Text(
                        text = stringResource(R.string.search_apps_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (filteredUsers.isNotEmpty()) {
                            item(key = "hdr_users") {
                                Text(
                                    text = stringResource(R.string.manage_pinned_user_group),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                                )
                            }
                            listItems(filteredUsers, key = { "dlg_u_${it.bundleId}" }) { app ->
                                val isPinned = app.bundleId !in unpinnedUserApps
                                PinnedPickerRow(
                                    app = app,
                                    checked = isPinned,
                                    onCheckedChange = { onTogglePin(app, it) },
                                )
                            }
                        }
                        if (filteredSystems.isNotEmpty()) {
                            item(key = "hdr_systems") {
                                Text(
                                    text = stringResource(R.string.manage_pinned_system_group),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                                )
                            }
                            listItems(filteredSystems, key = { "dlg_s_${it.bundleId}" }) { app ->
                                val isPinned = app.bundleId in pinnedApps
                                PinnedPickerRow(
                                    app = app,
                                    checked = isPinned,
                                    onCheckedChange = { onTogglePin(app, it) },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.done))
            }
        },
    )
}

@Composable
private fun PinnedPickerRow(
    app: AppRegistry.AppInfo,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp, vertical = 6.dp),
    ) {
        AppIconGraphic(
            app = app,
            size = 36.dp,
            cornerRadius = 9.dp,
            vectorSize = 18.dp,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.displayName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = app.bundleId,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun AppIconGraphic(
    app: AppRegistry.AppInfo,
    size: Dp,
    cornerRadius: Dp,
    vectorSize: Dp,
    modifier: Modifier = Modifier,
) {
    val bmp = app.icon
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = app.displayName,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius)),
        )
    } else {
        val sysIcon = if (app.system) systemToolVectorIcon(app.bundleId) else null
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius))
                .background(Color(HomeShortcuts.tileColor(app.bundleId))),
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
private fun EmptyAppsCard() {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.no_ipa_apps_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.no_ipa_apps_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IosAppTile(
    app: AppRegistry.AppInfo,
    onLaunch: () -> Unit,
    onManage: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onLaunch,
                onLongClick = onManage,
            )
            .padding(vertical = 4.dp, horizontal = 2.dp),
    ) {
        Box(modifier = Modifier.size(64.dp)) {
            AppIconGraphic(
                app = app,
                size = 58.dp,
                cornerRadius = 14.dp,
                vectorSize = 28.dp,
                modifier = Modifier.align(Alignment.BottomCenter),
            )

            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                Text(
                    text = "iOS",
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = app.displayName,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 15.sp,
        )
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
