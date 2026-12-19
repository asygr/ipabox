// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.ipabox.app.ui.theme.IpaBoxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date

/**
 * In-app Material 3 file manager for iOS container directories (app Documents, Files.app
 * On My iPhone, Media/Downloads, and Media/DCIM) with multi-file import, export, and sharing.
 */
class FilesActivity : ComponentActivity() {
    companion object {
        const val EXTRA_BUNDLE_ID = "dev.ipabox.app.FILES_BUNDLE_ID"
        const val EXTRA_APP_NAME = "dev.ipabox.app.FILES_APP_NAME"
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val targetBundleId = intent?.getStringExtra(EXTRA_BUNDLE_ID)
        val targetAppName = intent?.getStringExtra(EXTRA_APP_NAME)
        setContent {
            IpaBoxTheme {
                FilesScreen(
                    targetBundleId = targetBundleId,
                    targetAppName = targetAppName,
                    onFinish = { finish() },
                )
            }
        }
    }
}

private data class SpaceItemMeta(
    val space: ContainerFiles.Space,
    val itemCount: Int,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilesScreen(
    targetBundleId: String?,
    targetAppName: String?,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasSharedFolder by remember { mutableStateOf(AndroidFolder.savedUri(context) != null) }
    var sharedFolderLabel by remember { mutableStateOf<String?>(null) }
    var showFolderOptionsDialog by remember { mutableStateOf(false) }

    var currentSpace by remember { mutableStateOf<ContainerFiles.Space?>(null) }
    var currentDir by remember { mutableStateOf<File?>(null) }
    var missingAppContainer by remember { mutableStateOf(false) }

    var spacesLoading by remember { mutableStateOf(true) }
    var spaces by remember { mutableStateOf<List<SpaceItemMeta>>(emptyList()) }
    var entriesLoading by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<ContainerFiles.Entry>>(emptyList()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }

    var selectedEntry by remember { mutableStateOf<ContainerFiles.Entry?>(null) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ContainerFiles.Entry?>(null) }
    var deleteTarget by remember { mutableStateOf<ContainerFiles.Entry?>(null) }
    var savedDirectory by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingImportDir by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingExportFile by rememberSaveable { mutableStateOf<String?>(null) }

    val selectionMode = currentSpace != null && currentDir != null && selectedPaths.isNotEmpty()
    val selectedEntries = remember(entries, selectedPaths) {
        entries.filter { it.file.absolutePath in selectedPaths }
    }
    val allSelected = entries.isNotEmpty() && selectedEntries.size == entries.size

    fun toggleSelection(entry: ContainerFiles.Entry) {
        val path = entry.file.absolutePath
        selectedPaths = if (path in selectedPaths) {
            selectedPaths - path
        } else {
            selectedPaths + path
        }
    }

    fun currentDocId(space: ContainerFiles.Space, file: File): String {
        val base = "space/" + Uri.encode(space.id)
        val rel = file.relativeTo(space.dir).invariantSeparatorsPath
        return if (rel.isEmpty()) base else "$base/$rel"
    }

    fun showDirectory(space: ContainerFiles.Space, dir: File) {
        selectedPaths = emptySet()
        savedDirectory = currentDocId(space, dir)
        currentSpace = space
        currentDir = dir
    }

    LaunchedEffect(targetBundleId, refreshTick) {
        val saved = savedDirectory
        if (currentSpace == null && saved != null) {
            val doc = withContext(Dispatchers.IO) {
                runCatching { ContainerDocumentsProvider.resolveDoc(appContext, saved) }.getOrNull()
            }
            if (doc != null && doc.file.isDirectory) {
                showDirectory(doc.space, doc.file)
                spacesLoading = false
                return@LaunchedEffect
            }
            savedDirectory = null
        }
        if (!targetBundleId.isNullOrEmpty()) {
            if (currentSpace == null) {
                spacesLoading = true
                val resolved = withContext(Dispatchers.IO) {
                    ContainerFiles.resolveSpace(appContext, "app:$targetBundleId")
                }
                spacesLoading = false
                if (resolved != null) {
                    missingAppContainer = false
                    showDirectory(resolved, resolved.dir)
                } else {
                    missingAppContainer = true
                }
            }
        } else if (currentSpace == null) {
            spacesLoading = true
            val list = withContext(Dispatchers.IO) {
                ContainerFiles.listSpaces(appContext).map { s ->
                    SpaceItemMeta(s, ContainerFiles.listEntries(s.dir).size)
                }
            }
            spaces = list
            spacesLoading = false
        }
    }

    LaunchedEffect(currentSpace, currentDir, refreshTick) {
        val dir = currentDir
        if (currentSpace != null && dir != null) {
            entriesLoading = true
            val loaded = withContext(Dispatchers.IO) { ContainerFiles.listEntries(dir) }
            entries = loaded
            if (selectedPaths.isNotEmpty()) {
                val live = loaded.mapTo(HashSet()) { it.file.absolutePath }
                selectedPaths = selectedPaths.intersect(live)
            }
            entriesLoading = false
        }
    }

    fun navigateUp() {
        if (selectionMode) {
            selectedPaths = emptySet()
            return
        }
        val space = currentSpace
        val dir = currentDir
        if (space == null || dir == null) {
            onFinish()
            return
        }
        val atSpaceRoot = runCatching {
            dir.canonicalFile == space.dir.canonicalFile
        }.getOrDefault(true)
        if (!atSpaceRoot) {
            val parent = dir.parentFile
            if (parent != null && ContainerFiles.isInside(parent, space.dir)) {
                showDirectory(space, parent)
                return
            }
        }
        if (!targetBundleId.isNullOrEmpty()) {
            onFinish()
        } else {
            savedDirectory = null
            currentSpace = null
            currentDir = null
            entries = emptyList()
            refreshTick++
        }
    }

    BackHandler { navigateUp() }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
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
                hasSharedFolder = AndroidFolder.savedUri(appContext) != null
                scope.launch(Dispatchers.IO) {
                    val label = AndroidFolder.queryLabel(appContext)
                    withContext(Dispatchers.Main) {
                        sharedFolderLabel = label
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        hasSharedFolder = AndroidFolder.savedUri(appContext) != null
        sharedFolderLabel = withContext(Dispatchers.IO) {
            AndroidFolder.queryLabel(appContext)
        }
    }

    fun showPhotoImportFeedback(stagedCount: Int, daemonResult: String?) {
        if (stagedCount <= 0) return
        if (daemonResult == null) {
            Toast.makeText(
                context,
                context.getString(R.string.files_photos_queued_count, stagedCount),
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        val parts = daemonResult.trim().split(' ', limit = 4)
        val status = parts.getOrNull(0)
        val okN = parts.getOrNull(1)?.toIntOrNull() ?: stagedCount
        val detail = parts.getOrNull(3) ?: daemonResult
        if (status == "OK") {
            Toast.makeText(
                context,
                context.getString(R.string.files_photos_imported_count, if (okN > 0) okN else stagedCount),
                Toast.LENGTH_SHORT,
            ).show()
        } else {
            Toast.makeText(
                context,
                context.getString(R.string.files_photos_import_failed, detail),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun triggerPhotoImportFromInbox(stagedCount: Int): String? {
        if (stagedCount <= 0) return null
        ContainerBridge.requestPhotoImport(appContext)
        if (Kernel.isRunning(appContext) && ContainerBridge.hasDirectLaunchDaemon(appContext)) {
            return ContainerBridge.waitForPhotoImportResult(appContext, 12000L)
        }
        return null
    }

    val photoImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val (okCount, failCount, daemonResult) = withContext(Dispatchers.IO) {
                var ok = 0
                var fail = 0
                for (uri in uris) {
                    try {
                        ContainerFiles.stagePhotoFromUri(appContext, uri)
                        ok++
                    } catch (_: Exception) {
                        fail++
                    }
                }
                val res = triggerPhotoImportFromInbox(ok)
                Triple(ok, fail, res)
            }
            busy = false
            refreshTick++
            showPhotoImportFeedback(okCount, daemonResult)
            if (failCount > 0) {
                Toast.makeText(
                    context,
                    context.getString(R.string.files_import_failed),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val target = pendingImportDir
        pendingImportDir = null
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                val doc = runCatching {
                    ContainerDocumentsProvider.resolveDoc(appContext, target)
                }.getOrNull()
                if (doc == null || doc.file?.isDirectory != true) {
                    return@withContext Triple(0 to 0, 0 to uris.size, null as String?)
                }
                val dir = doc.file
                val isDcim = doc.space?.id == "dcim"
                var fileOk = 0
                var photoOk = 0
                var fail = 0
                for (uri in uris) {
                    try {
                        if (isDcim && ContainerFiles.isImportablePhotoMedia(appContext, uri)) {
                            ContainerFiles.stagePhotoFromUri(appContext, uri)
                            photoOk++
                        } else {
                            ContainerFiles.importFromUri(appContext, uri, dir)
                            fileOk++
                        }
                    } catch (_: Exception) {
                        fail++
                    }
                }
                if (fileOk > 0) {
                    ContainerDocumentsProvider.notifyParentChanged(appContext, target)
                }
                val photoRes = triggerPhotoImportFromInbox(photoOk)
                Triple(fileOk to photoOk, fail to 0, photoRes)
            }
            val (fileOk, photoOk) = outcome.first
            val failCount = outcome.second.first
            val daemonResult = outcome.third
            busy = false
            refreshTick++
            if (fileOk > 0) {
                Toast.makeText(
                    context,
                    context.getString(R.string.files_imported_count, fileOk),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            showPhotoImportFeedback(photoOk, daemonResult)
            if (failCount > 0) {
                Toast.makeText(
                    context,
                    context.getString(R.string.files_import_failed),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun pickImportFiles() {
        pendingImportDir = savedDirectory ?: return
        importLauncher.launch(arrayOf("*/*"))
    }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { destUri ->
        val source = pendingExportFile
        pendingExportFile = null
        if (destUri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    val src = ContainerDocumentsProvider.resolveDoc(appContext, source).file
                    ContainerFiles.exportToUri(appContext, src, destUri)
                    null
                } catch (e: Exception) {
                    e.message ?: "error"
                }
            }
            busy = false
            Toast.makeText(
                context,
                if (error == null) {
                    context.getString(R.string.files_exported_to, source?.substringAfterLast('/'))
                } else {
                    context.getString(R.string.files_export_failed, error)
                },
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun relativePathLabel(space: ContainerFiles.Space, dir: File): String {
        val base = if (space.isApp) "Documents" else space.subtitle
        val rootCanon = runCatching { space.dir.canonicalPath }.getOrNull() ?: return base
        val dirCanon = runCatching { dir.canonicalPath }.getOrNull() ?: return base
        if (dirCanon == rootCanon || !dirCanon.startsWith(rootCanon + File.separator)) return base
        val rel = dirCanon.substring(rootCanon.length + 1).replace(File.separatorChar, '/')
        return "$base/$rel"
    }

    val topTitle = when {
        currentSpace != null && currentDir != null -> {
            val sp = currentSpace!!
            val dir = currentDir!!
            val atRoot = runCatching { dir.canonicalFile == sp.dir.canonicalFile }.getOrDefault(true)
            if (atRoot) sp.title else dir.name
        }
        !targetAppName.isNullOrEmpty() -> targetAppName
        else -> stringResource(R.string.files_title)
    }

    val topSubtitle = currentSpace?.let { sp ->
        currentDir?.let { dir -> relativePathLabel(sp, dir) }
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    if (selectionMode) {
                        IconButton(onClick = { selectedPaths = emptySet() }) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.cancel),
                            )
                        }
                    } else {
                        IconButton(onClick = { navigateUp() }) {
                            Surface(
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(38.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                        contentDescription = stringResource(R.string.back),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                },
                title = {
                    if (selectionMode) {
                        Text(
                            text = stringResource(R.string.files_selected_count, selectedEntries.size),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Column {
                            Text(
                                text = topTitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (topSubtitle != null) {
                                Text(
                                    text = topSubtitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (selectionMode) {
                        IconButton(
                            onClick = {
                                selectedPaths = if (allSelected) {
                                    emptySet()
                                } else {
                                    entries.mapTo(LinkedHashSet()) { it.file.absolutePath }
                                }
                            },
                            enabled = !busy,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SelectAll,
                                contentDescription = stringResource(
                                    if (allSelected) R.string.files_deselect_all else R.string.files_select_all,
                                ),
                            )
                        }
                        val selectedMedia = selectedEntries.filter {
                            !it.directory && ContainerFiles.isImportablePhotoMedia(it.name, it.mimeType)
                        }
                        if (selectedMedia.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        val (ok, fail, daemonResult) = withContext(Dispatchers.IO) {
                                            var staged = 0
                                            var failed = 0
                                            for (item in selectedMedia) {
                                                try {
                                                    ContainerFiles.stagePhotoFromFile(appContext, item.file)
                                                    staged++
                                                } catch (_: Exception) {
                                                    failed++
                                                }
                                            }
                                            val res = triggerPhotoImportFromInbox(staged)
                                            Triple(staged, failed, res)
                                        }
                                        busy = false
                                        selectedPaths = emptySet()
                                        refreshTick++
                                        showPhotoImportFeedback(ok, daemonResult)
                                        if (fail > 0) {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.files_import_failed),
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    }
                                },
                                enabled = !busy,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PhotoLibrary,
                                    contentDescription = stringResource(R.string.files_import_to_photos_action),
                                )
                            }
                        }
                        val selectedRegularFiles = selectedEntries.filter { !it.directory }
                        if (Build.VERSION.SDK_INT >= 29 && selectedRegularFiles.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        val (exported, lastErr) = withContext(Dispatchers.IO) {
                                            var count = 0
                                            var err: String? = null
                                            for (item in selectedRegularFiles) {
                                                try {
                                                    ContainerFiles.exportToDownloads(appContext, item.file)
                                                    count++
                                                } catch (e: Exception) {
                                                    err = e.message ?: "error"
                                                }
                                            }
                                            count to err
                                        }
                                        busy = false
                                        selectedPaths = emptySet()
                                        if (exported > 0) {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.files_batch_exported_count, exported),
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                        if (lastErr != null) {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.files_export_failed, lastErr),
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    }
                                },
                                enabled = !busy,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Download,
                                    contentDescription = stringResource(R.string.files_export_downloads),
                                )
                            }
                        }
                        IconButton(
                            onClick = { showBatchDeleteConfirm = true },
                            enabled = !busy,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.files_delete),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    } else if (currentSpace != null && currentDir != null) {
                        IconButton(
                            onClick = { showNewFolderDialog = true },
                            enabled = !busy,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CreateNewFolder,
                                contentDescription = stringResource(R.string.files_new_folder),
                            )
                        }
                        IconButton(
                            onClick = { pickImportFiles() },
                            enabled = !busy,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FileUpload,
                                contentDescription = stringResource(R.string.files_import),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (missingAppContainer && !targetBundleId.isNullOrEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(40.dp),
                            )
                            Text(
                                text = stringResource(R.string.files_need_first_launch),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = {
                                val launch = ContainerActivity.launchIntent(
                                    context,
                                    targetBundleId,
                                    targetAppName ?: targetBundleId,
                                )
                                context.startActivity(launch)
                                onFinish()
                            }) {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.files_launch_to_init))
                            }
                        }
                    }
                }
            } else if (currentSpace == null) {
                if (spacesLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    val sharedSpaces = spaces.filter { !it.space.isApp }
                    val appSpaces = spaces.filter { it.space.isApp }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (sharedSpaces.isNotEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.files_section_shared),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                )
                            }
                            items(sharedSpaces, key = { it.space.id }) { item ->
                                SpaceRowCard(
                                    item = item,
                                    onClick = {
                                        showDirectory(item.space, item.space.dir)
                                    },
                                )
                            }
                        }

                        item(key = "import_ios_photos") {
                            Card(
                                onClick = {
                                    photoImportLauncher.launch(arrayOf("image/*", "video/*"))
                                },
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PhotoLibrary,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(28.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.files_import_photos_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = stringResource(R.string.files_import_photos_detail),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        item(key = "android_shared_folder") {
                            Card(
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
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(28.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.folder_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (hasSharedFolder) {
                                                stringResource(R.string.folder_selected, sharedFolderLabel ?: "Android")
                                            } else {
                                                stringResource(R.string.folder_detail)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        if (appSpaces.isNotEmpty()) {
                            item {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.files_section_apps),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                )
                            }
                            items(appSpaces, key = { it.space.id }) { item ->
                                SpaceRowCard(
                                    item = item,
                                    onClick = {
                                        showDirectory(item.space, item.space.dir)
                                    },
                                )
                            }
                        }

                        if (spaces.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.files_empty_spaces),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 24.dp),
                                )
                            }
                        }

                        item {
                            Spacer(modifier = Modifier.height(4.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Info,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.files_saf_tip),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val space = currentSpace!!
                val dir = currentDir!!
                if (entriesLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (entries.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(44.dp),
                            )
                            Text(
                                text = stringResource(R.string.files_empty_dir),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FilledTonalButton(
                                onClick = { pickImportFiles() },
                                enabled = !busy,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FileUpload,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.files_import))
                            }
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(entries, key = { it.file.absolutePath }) { entry ->
                            val isSelected = entry.file.absolutePath in selectedPaths
                            EntryRow(
                                entry = entry,
                                selectionMode = selectionMode,
                                selected = isSelected,
                                onClick = {
                                    if (selectionMode) {
                                        toggleSelection(entry)
                                    } else if (entry.directory) {
                                        showDirectory(space, entry.file)
                                    } else {
                                        selectedEntry = entry
                                    }
                                },
                                onLongClick = {
                                    toggleSelection(entry)
                                },
                                onMore = { selectedEntry = entry },
                            )
                            HorizontalDivider(modifier = Modifier.padding(start = 56.dp))
                        }
                    }
                }
                // Keep unused variable warning clear; space/dir used inside closures above.
                @Suppress("UNUSED_EXPRESSION")
                space to dir
            }
        }
    }

    selectedEntry?.let { entry ->
        val space = currentSpace ?: return@let
        AlertDialog(
            onDismissRequest = { selectedEntry = null },
            title = {
                Text(
                    text = entry.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!entry.directory) {
                        Text(
                            text = "${Setup.bytes(entry.size)} · ${formatTimestamp(entry.lastModified)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                selectedEntry = null
                                busy = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        try {
                                            Result.success(ContainerFiles.exportToDownloads(appContext, entry.file))
                                        } catch (u: UnsupportedOperationException) {
                                            Result.failure<String>(u)
                                        } catch (e: Exception) {
                                            Result.failure<String>(e)
                                        }
                                    }
                                    busy = false
                                    result.onSuccess { dest ->
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.files_exported_to, dest),
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }.onFailure { err ->
                                        if (err is UnsupportedOperationException) {
                                            pendingExportFile = currentDocId(space, entry.file)
                                            saveAsLauncher.launch(entry.name)
                                        } else {
                                            Toast.makeText(
                                                context,
                                                context.getString(
                                                    R.string.files_export_failed,
                                                    err.message ?: "error",
                                                ),
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.files_export_downloads))
                        }
                        FilledTonalButton(
                            onClick = {
                                selectedEntry = null
                                pendingExportFile = currentDocId(space, entry.file)
                                saveAsLauncher.launch(entry.name)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SaveAlt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.files_save_as))
                        }
                        FilledTonalButton(
                            onClick = {
                                selectedEntry = null
                                try {
                                    ContainerFiles.shareFile(context, entry.file)
                                } catch (e: Exception) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.files_action_failed, e.message ?: "error"),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.files_share))
                        }
                        if (ContainerFiles.isImportablePhotoMedia(entry.name, entry.mimeType)) {
                            FilledTonalButton(
                                onClick = {
                                    selectedEntry = null
                                    busy = true
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            try {
                                                ContainerFiles.stagePhotoFromFile(appContext, entry.file)
                                                Result.success(triggerPhotoImportFromInbox(1))
                                            } catch (e: Exception) {
                                                Result.failure<String?>(e)
                                            }
                                        }
                                        busy = false
                                        refreshTick++
                                        result.onSuccess { daemonResult ->
                                            showPhotoImportFeedback(1, daemonResult)
                                        }.onFailure { err ->
                                            Toast.makeText(
                                                context,
                                                context.getString(
                                                    R.string.files_photos_import_failed,
                                                    err.message ?: "error",
                                                ),
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PhotoLibrary,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.files_import_to_photos_action))
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            selectedEntry = null
                            renameTarget = entry
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.files_rename))
                    }
                    OutlinedButton(
                        onClick = {
                            selectedEntry = null
                            deleteTarget = entry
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
                            text = stringResource(R.string.files_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { selectedEntry = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showBatchDeleteConfirm && selectedEntries.isNotEmpty()) {
        val targets = selectedEntries
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text(stringResource(R.string.files_delete)) },
            text = { Text(stringResource(R.string.files_batch_delete_confirm, targets.size)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val space = currentSpace
                        val dir = currentDir
                        showBatchDeleteConfirm = false
                        if (space != null && dir != null) {
                            busy = true
                            scope.launch {
                                val (deleted, lastErr) = withContext(Dispatchers.IO) {
                                    var count = 0
                                    var err: String? = null
                                    try {
                                        ContainerFiles.requireRuntime(appContext)
                                        for (item in targets) {
                                            try {
                                                ContainerFiles.deleteEntry(item.file, space.dir)
                                                count++
                                            } catch (e: Exception) {
                                                err = e.message ?: "error"
                                            }
                                        }
                                    } catch (e: Exception) {
                                        err = e.message ?: "error"
                                    } finally {
                                        ContainerDocumentsProvider.notifyParentChanged(
                                            appContext,
                                            currentDocId(space, dir),
                                        )
                                    }
                                    count to err
                                }
                                busy = false
                                selectedPaths = emptySet()
                                refreshTick++
                                if (deleted > 0) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.files_batch_deleted_count, deleted),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                                if (lastErr != null) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.files_action_failed, lastErr),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text(stringResource(R.string.files_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(stringResource(R.string.files_new_folder)) },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.files_folder_name_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val space = currentSpace
                        val dir = currentDir
                        val name = folderName
                        showNewFolderDialog = false
                        if (space != null && dir != null) {
                            scope.launch {
                                val error = withContext(Dispatchers.IO) {
                                    try {
                                        ContainerFiles.requireRuntime(appContext)
                                        ContainerFiles.createFolder(dir, space.dir, name)
                                        ContainerDocumentsProvider.notifyParentChanged(
                                            appContext,
                                            currentDocId(space, dir),
                                        )
                                        null
                                    } catch (e: Exception) {
                                        e.message ?: "error"
                                    }
                                }
                                if (error != null) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.files_action_failed, error),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                } else {
                                    refreshTick++
                                }
                            }
                        }
                    },
                    enabled = folderName.isNotBlank(),
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    renameTarget?.let { entry ->
        var nextName by remember(entry.file.absolutePath) { mutableStateOf(entry.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.files_rename)) },
            text = {
                OutlinedTextField(
                    value = nextName,
                    onValueChange = { nextName = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.files_rename_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val space = currentSpace
                        val dir = currentDir
                        renameTarget = null
                        if (space != null && dir != null) {
                            scope.launch {
                                val error = withContext(Dispatchers.IO) {
                                    try {
                                        ContainerFiles.requireRuntime(appContext)
                                        ContainerFiles.renameEntry(entry.file, space.dir, nextName)
                                        ContainerDocumentsProvider.notifyParentChanged(
                                            appContext,
                                            currentDocId(space, dir),
                                        )
                                        null
                                    } catch (e: Exception) {
                                        e.message ?: "error"
                                    }
                                }
                                if (error != null) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.files_action_failed, error),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                } else {
                                    refreshTick++
                                }
                            }
                        }
                    },
                    enabled = nextName.isNotBlank() && nextName != entry.name,
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    deleteTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.files_delete)) },
            text = { Text(stringResource(R.string.files_delete_confirm, entry.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val space = currentSpace
                        val dir = currentDir
                        deleteTarget = null
                        if (space != null && dir != null) {
                            scope.launch {
                                val error = withContext(Dispatchers.IO) {
                                    try {
                                        ContainerFiles.requireRuntime(appContext)
                                        ContainerFiles.deleteEntry(entry.file, space.dir)
                                        null
                                    } catch (e: Exception) {
                                        e.message ?: "error"
                                    } finally {
                                        ContainerDocumentsProvider.notifyParentChanged(
                                            appContext,
                                            currentDocId(space, dir),
                                        )
                                    }
                                }
                                refreshTick++
                                if (error != null) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.files_action_failed, error),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                        }
                    },
                ) {
                    Text(
                        text = stringResource(R.string.confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showFolderOptionsDialog) {
        AlertDialog(
            onDismissRequest = { showFolderOptionsDialog = false },
            title = { Text(stringResource(R.string.folder_title)) },
            text = { Text(stringResource(R.string.folder_detail)) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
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
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Text(stringResource(R.string.folder_stop))
                    }
                    TextButton(onClick = {
                        showFolderOptionsDialog = false
                        try {
                            folderPickerLauncher.launch(null)
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, R.string.folder_no_picker, Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showFolderOptionsDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun SpaceRowCard(
    item: SpaceItemMeta,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.FolderOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.space.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = item.space.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = item.itemCount.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: ContainerFiles.Entry,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.surface
                },
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = if (entry.directory) Icons.Outlined.Folder else Icons.Outlined.Description,
            contentDescription = null,
            tint = if (entry.directory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(26.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = if (entry.directory) {
                formatTimestamp(entry.lastModified)
            } else {
                "${Setup.bytes(entry.size)} · ${formatTimestamp(entry.lastModified)}"
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selectionMode) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onClick() },
            )
        } else {
            IconButton(onClick = onMore) {
                Icon(
                    imageVector = Icons.Outlined.MoreVert,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun formatTimestamp(millis: Long): String {
    if (millis <= 0L) return ""
    return DateFormat.format("yyyy-MM-dd HH:mm", Date(millis)).toString()
}
