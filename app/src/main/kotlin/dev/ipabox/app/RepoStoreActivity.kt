// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.format.Formatter;
import android.widget.Toast;
import androidx.activity.ComponentActivity;
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ipabox.app.ui.theme.IpaBoxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class RepoStoreActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            IpaBoxTheme {
                RepoStoreScreen(onBack = { finish() }, embedded = false)
            }
        }
    }
}

private enum class FilterTab { ALL, UPDATES, REPO }

private data class ActiveDownload(
    val bundleId: String,
    val repoUrl: String,
    val downloadUrl: String,
    val version: String,
    val doneBytes: Long,
    val totalBytes: Long,
    val cancelFlag: AtomicBoolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RepoStoreScreen(
    onBack: (() -> Unit)? = null,
    embedded: Boolean = false,
    isActiveTab: Boolean = true,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()

    var sources by remember { mutableStateOf<List<RepoStore.RepoSource>>(emptyList()) }
    var subscribedUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var installedVersions by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var loadingDone by remember { mutableIntStateOf(0) }
    var loadingTotal by remember { mutableIntStateOf(0) }
    var forceNextRefresh by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }

    var searchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var filterTab by remember { mutableStateOf(FilterTab.ALL) }
    var selectedRepoUrl by remember { mutableStateOf<String?>(null) }

    var detailTarget by remember { mutableStateOf<RepoStore.RepoApp?>(null) }
    var showManageRepos by remember { mutableStateOf(false) }
    var activeDownload by remember { mutableStateOf<ActiveDownload?>(null) }

    BackHandler(enabled = isActiveTab && searchActive) {
        searchActive = false
        searchQuery = ""
    }

    LaunchedEffect(isActiveTab) {
        if (isActiveTab && !loading && sources.isNotEmpty()) {
            val versions = withContext(Dispatchers.IO) {
                val userApps = AppRegistry.scanUserApps(appContext)
                buildMap {
                    for (a in userApps) {
                        if (a.bundleId.isNotEmpty() && a.version.isNotEmpty()) {
                            put(a.bundleId, a.version)
                        }
                    }
                }
            }
            installedVersions = versions
        }
    }

    LaunchedEffect(refreshTick) {
        loading = true
        val force = forceNextRefresh
        forceNextRefresh = false
        val (urls, versions) = withContext(Dispatchers.IO) {
            val repoUrls = RepoStore.getRepoUrls(appContext)
            val userApps = AppRegistry.scanUserApps(appContext)
            val verMap = buildMap {
                for (a in userApps) {
                    if (a.bundleId.isNotEmpty() && a.version.isNotEmpty()) {
                        put(a.bundleId, a.version)
                    }
                }
            }
            repoUrls to verMap
        }
        subscribedUrls = urls
        installedVersions = versions
        loadingTotal = urls.size
        loadingDone = 0
        val urlSet = urls.toHashSet()
        sources = sources.filter { it.url in urlSet }
        if (urls.isEmpty()) {
            loading = false
            return@LaunchedEffect
        }

        val cacheResults = withContext(Dispatchers.IO) {
            coroutineScope {
                urls.map { url ->
                    async {
                        val cached = RepoStore.loadCachedRepo(appContext, url)
                        val fresh = cached != null && RepoStore.isCacheFresh(appContext, url)
                        Triple(url, cached, fresh)
                    }
                }.awaitAll()
            }
        }

        var curSources = sources
        val urlsToFetch = ArrayList<String>()
        for ((url, cached, fresh) in cacheResults) {
            if (cached != null) {
                curSources = upsertSource(curSources, cached)
            }
            if (force || cached == null || !fresh) {
                urlsToFetch.add(url)
            }
        }
        sources = curSources
        loadingDone = urls.size - urlsToFetch.size

        if (urlsToFetch.isNotEmpty()) {
            coroutineScope {
                urlsToFetch.forEach { url ->
                    launch {
                        val fetched = withContext(Dispatchers.IO) {
                            RepoStore.fetchRepo(appContext, url, force)
                        }
                        sources = upsertSource(sources, fetched)
                        loadingDone++
                    }
                }
            }
        }
        loading = false
    }

    val allApps = remember(sources) {
        sources.flatMap { it.apps }
    }

    val updatableApps = remember(allApps, installedVersions) {
        allApps.filter { app ->
            if (app.bundleId.isEmpty()) return@filter false
            val instVer = installedVersions[app.bundleId] ?: return@filter false
            RepoStore.isNewerVersion(app.latest().version, instVer)
        }
    }

    val filteredApps = remember(allApps, updatableApps, filterTab, selectedRepoUrl, searchQuery) {
        val base = when (filterTab) {
            FilterTab.ALL -> allApps
            FilterTab.UPDATES -> updatableApps
            FilterTab.REPO -> allApps.filter { it.repoUrl == selectedRepoUrl }
        }
        val q = searchQuery.trim()
        if (q.isEmpty()) base
        else base.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.bundleId.contains(q, ignoreCase = true) ||
                it.developerName.contains(q, ignoreCase = true) ||
                it.subtitle.contains(q, ignoreCase = true)
        }
    }

    val startInstall: (RepoStore.RepoApp, RepoStore.RepoAppVersion) -> Unit = { app, ver ->
        if (activeDownload != null) {
            Toast.makeText(context, R.string.repo_download_busy, Toast.LENGTH_SHORT).show()
        } else {
            val cancelFlag = AtomicBoolean(false)
            activeDownload = ActiveDownload(
                bundleId = app.bundleId,
                repoUrl = app.repoUrl,
                downloadUrl = ver.downloadUrl,
                version = ver.version,
                doneBytes = 0L,
                totalBytes = ver.size,
                cancelFlag = cancelFlag,
            )
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    val out = RepoStore.downloadAndInstall(
                        appContext,
                        app,
                        ver,
                        { done, total ->
                            runOnUiThreadCompat(context) {
                                val cur = activeDownload
                                if (cur != null && cur.cancelFlag === cancelFlag) {
                                    activeDownload = cur.copy(doneBytes = done, totalBytes = total)
                                }
                            }
                        },
                        cancelFlag,
                    )
                    if (out.ok && !Kernel.isRunning()) {
                        Kernel.boot(appContext)
                    }
                    out
                }
                activeDownload = null
                if (res.ok) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.repo_install_queued, app.name),
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    Toast.makeText(
                        context,
                        res.error ?: context.getString(R.string.repo_install_failed),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = if (searchActive) {
            Modifier
        } else {
            Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
        },
        contentWindowInsets = if (embedded) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (searchActive) {
                val focusRequester = remember { FocusRequester() }
                LaunchedEffect(Unit) { focusRequester.requestFocus() }
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = {
                            searchActive = false
                            searchQuery = ""
                        }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                    },
                    title = {
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.repo_search_hint),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    inner()
                                }
                            },
                        )
                    },
                    actions = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.cancel),
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
            } else {
                LargeTopAppBar(
                    scrollBehavior = scrollBehavior,
                    title = {
                        Text(
                            text = stringResource(R.string.repo_store_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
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
                    actions = {
                        IconButton(onClick = { searchActive = true }) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = stringResource(R.string.repo_search_hint),
                            )
                        }
                        IconButton(
                            onClick = {
                                forceNextRefresh = true
                                refreshTick++
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.refresh),
                            )
                        }
                        IconButton(onClick = { showManageRepos = true }) {
                            Icon(
                                imageVector = Icons.Outlined.Dns,
                                contentDescription = stringResource(R.string.repo_manage_title),
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (loading && allApps.isEmpty()) {
                val shimmerBrush = rememberSkeletonShimmerBrush()
                LazyRow(
                    userScrollEnabled = false,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val chipWidths = listOf(76.dp, 108.dp, 92.dp)
                    items(chipWidths.size, key = { "repo_chip_skeleton_$it" }) { idx ->
                        Box(
                            modifier = Modifier
                                .width(chipWidths[idx])
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(shimmerBrush),
                        )
                    }
                }
                LazyColumn(
                    userScrollEnabled = false,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(6, key = { "repo_skeleton_$it" }) { idx ->
                        SkeletonRepoAppCard(brush = shimmerBrush, index = idx)
                    }
                }
            } else {
                val visibleSources = remember(sources, selectedRepoUrl) {
                    sources.filter { it.apps.isNotEmpty() || it.url == selectedRepoUrl }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "chip_all") {
                        FilterChip(
                            selected = filterTab == FilterTab.ALL,
                            onClick = {
                                filterTab = FilterTab.ALL
                                selectedRepoUrl = null
                            },
                            label = { Text(stringResource(R.string.repo_filter_all, allApps.size)) },
                        )
                    }
                    if (updatableApps.isNotEmpty()) {
                        item(key = "chip_updates") {
                            FilterChip(
                                selected = filterTab == FilterTab.UPDATES,
                                onClick = {
                                    filterTab = FilterTab.UPDATES
                                    selectedRepoUrl = null
                                },
                                label = { Text(stringResource(R.string.repo_filter_updates, updatableApps.size)) },
                            )
                        }
                    }
                    items(visibleSources, key = { "chip_${it.url}" }) { src ->
                        FilterChip(
                            selected = filterTab == FilterTab.REPO && selectedRepoUrl == src.url,
                            onClick = {
                                filterTab = FilterTab.REPO
                                selectedRepoUrl = src.url
                            },
                            label = {
                                Text(
                                    text = "${src.name} (${src.apps.size})",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
                if (loading) {
                    val targetProgress = if (loadingTotal > 0) {
                        (loadingDone.toFloat() / loadingTotal.toFloat()).coerceIn(0.08f, 1f)
                    } else {
                        0.1f
                    }
                    val animatedProgress by animateFloatAsState(
                        targetValue = targetProgress,
                        label = "repoLoadProgress",
                    )
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (filteredApps.isEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ShoppingBag,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(42.dp),
                            )
                            Text(
                                text = stringResource(
                                    if (subscribedUrls.isEmpty()) R.string.repo_empty_repos
                                    else R.string.repo_empty_apps,
                                ),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            OutlinedButton(onClick = { showManageRepos = true }) {
                                Text(stringResource(R.string.repo_manage_title))
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(
                            filteredApps,
                            key = { idx, it -> "${it.repoUrl}|${it.bundleId}|${it.name}|${it.latest().downloadUrl}|$idx" },
                        ) { _, app ->
                            val installedVer = if (app.bundleId.isNotEmpty()) installedVersions[app.bundleId] else null
                            val latest = app.latest()
                            val isDownloading = activeDownload?.let {
                                it.repoUrl == app.repoUrl &&
                                    ((app.bundleId.isNotEmpty() && it.bundleId == app.bundleId) ||
                                        it.downloadUrl == latest.downloadUrl)
                            } == true
                            RepoAppCard(
                                app = app,
                                installedVersion = installedVer,
                                activeDownload = if (isDownloading) activeDownload else null,
                                onCardClick = { detailTarget = app },
                                onActionClick = { startInstall(app, latest) },
                                onCancelClick = { activeDownload?.cancelFlag?.set(true) },
                            )
                        }
                    }
                }
            }
        }
    }

    val sheetApp = detailTarget
    if (sheetApp != null) {
        RepoAppDetailSheet(
            app = sheetApp,
            installedVersion = if (sheetApp.bundleId.isNotEmpty()) installedVersions[sheetApp.bundleId] else null,
            downloading = activeDownload != null,
            onDismiss = { detailTarget = null },
            onInstallVersion = { ver ->
                detailTarget = null
                startInstall(sheetApp, ver)
            },
        )
    }

    if (showManageRepos) {
        val sourceByUrl = remember(sources) { sources.associateBy { it.url } }
        val manageSources = remember(subscribedUrls, sourceByUrl) {
            subscribedUrls.map { url ->
                sourceByUrl[url] ?: RepoStore.RepoSource(url, url, "", "", emptyList(), null, 0L)
            }
        }
        ManageReposDialog(
            sources = manageSources,
            onDismiss = { showManageRepos = false },
            onAddRepo = { url, onResult ->
                scope.launch {
                    val fetched = withContext(Dispatchers.IO) {
                        RepoStore.fetchRepo(appContext, url, true)
                    }
                    if (fetched.error != null || fetched.apps.isEmpty()) {
                        onResult(fetched.error ?: context.getString(R.string.repo_add_no_apps))
                    } else {
                        RepoStore.addRepoUrl(appContext, url)
                        if (url !in subscribedUrls) {
                            subscribedUrls = subscribedUrls + url
                        }
                        sources = upsertSource(sources, fetched)
                        onResult(null)
                    }
                }
            },
            onRemoveRepo = { url ->
                RepoStore.removeRepoUrl(appContext, url)
                subscribedUrls = subscribedUrls.filterNot { it == url }
                sources = sources.filterNot { it.url == url }
                if (selectedRepoUrl == url) {
                    filterTab = FilterTab.ALL
                    selectedRepoUrl = null
                }
            },
        )
    }
}

private fun upsertSource(
    list: List<RepoStore.RepoSource>,
    item: RepoStore.RepoSource,
): List<RepoStore.RepoSource> {
    val idx = list.indexOfFirst { it.url == item.url }
    if (idx < 0) return list + item
    val old = list[idx]
    val merged = if (item.error != null && item.apps.isEmpty() && old.apps.isNotEmpty()) old else item
    return list.toMutableList().apply { set(idx, merged) }
}

private fun runOnUiThreadCompat(context: Context, block: () -> Unit) {
    if (context is ComponentActivity) {
        context.runOnUiThread(block)
    } else {
        android.os.Handler(android.os.Looper.getMainLooper()).post(block)
    }
}

@Composable
private fun SkeletonRepoAppCard(brush: Brush, index: Int) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(brush),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(if (index % 2 == 0) 0.56f else 0.44f)
                            .height(16.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(brush),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.32f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(brush),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(if (index % 2 == 0) 0.72f else 0.62f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(brush),
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .width(68.dp)
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(brush),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(brush),
            )
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth(if (index % 2 == 0) 0.64f else 0.52f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(brush),
            )
        }
    }
}

@Composable
private fun RepoAppCard(
    app: RepoStore.RepoApp,
    installedVersion: String?,
    activeDownload: ActiveDownload?,
    onCardClick: () -> Unit,
    onActionClick: () -> Unit,
    onCancelClick: () -> Unit,
) {
    val context = LocalContext.current
    val latest = app.latest()
    val hasUpdate = installedVersion != null && RepoStore.isNewerVersion(latest.version, installedVersion)
    val sizeText = if (latest.size > 0) Formatter.formatShortFileSize(context, latest.size) else ""
    val metaLine = buildList {
        if (latest.version.isNotEmpty()) add("v${latest.version}")
        if (sizeText.isNotEmpty()) add(sizeText)
        if (app.repoName.isNotEmpty()) add(app.repoName)
    }.joinToString(" · ")

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onCardClick),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                RepoAppIcon(iconUrl = app.iconUrl, appName = app.name, size = 52.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (app.developerName.isNotEmpty()) {
                        Text(
                            text = app.developerName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                when {
                    activeDownload != null -> {
                        OutlinedButton(onClick = onCancelClick) {
                            Text(stringResource(android.R.string.cancel))
                        }
                    }
                    hasUpdate -> {
                        Button(onClick = onActionClick) {
                            Text(stringResource(R.string.repo_action_update))
                        }
                    }
                    installedVersion != null -> {
                        OutlinedButton(onClick = onActionClick) {
                            Text(stringResource(R.string.repo_action_reinstall))
                        }
                    }
                    else -> {
                        FilledTonalButton(onClick = onActionClick) {
                            Text(stringResource(R.string.repo_action_get))
                        }
                    }
                }
            }

            val summary = app.subtitle.ifEmpty { app.description }
            if (summary.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (activeDownload != null) {
                Spacer(modifier = Modifier.height(8.dp))
                val fraction = if (activeDownload.totalBytes > 0) {
                    (activeDownload.doneBytes.toFloat() / activeDownload.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    -1f
                }
                if (fraction >= 0f) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun RepoAppIcon(iconUrl: String, appName: String, size: Dp) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val bitmap by produceState<Bitmap?>(initialValue = null, iconUrl) {
        value = if (iconUrl.isNotEmpty()) {
            withContext(Dispatchers.IO) { RepoStore.loadIcon(appContext, iconUrl) }
        } else {
            null
        }
    }

    val shape = RoundedCornerShape(12.dp)
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = appName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(shape),
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .clip(shape)
                .background(MaterialTheme.colorScheme.primaryContainer),
        ) {
            Text(
                text = appName.take(1).uppercase(Locale.ROOT),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RepoAppDetailSheet(
    app: RepoStore.RepoApp,
    installedVersion: String?,
    downloading: Boolean,
    onDismiss: () -> Unit,
    onInstallVersion: (RepoStore.RepoAppVersion) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedIdx by remember(app) { mutableIntStateOf(0) }
    val ver = app.versions.getOrElse(selectedIdx) { app.latest() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                RepoAppIcon(iconUrl = app.iconUrl, appName = app.name, size = 64.dp)
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    if (app.developerName.isNotEmpty()) {
                        Text(
                            text = app.developerName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = if (app.bundleId.isNotEmpty()) "${app.bundleId} · ${app.repoName}" else app.repoName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (installedVersion != null) {
                        Text(
                            text = stringResource(R.string.repo_installed_ver, installedVersion),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }

            if (app.versions.size > 1) {
                Text(
                    text = stringResource(R.string.repo_versions_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    app.versions.take(8).forEachIndexed { idx, v ->
                        FilterChip(
                            selected = idx == selectedIdx,
                            onClick = { selectedIdx = idx },
                            label = { Text("v${v.version}") },
                        )
                    }
                }
            }

            if (ver.changelog.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(12.dp),
                    ) {
                        val sizeStr = if (ver.size > 0) " · ${Formatter.formatShortFileSize(context, ver.size)}" else ""
                        Text(
                            text = "${stringResource(R.string.repo_changelog_title)} (v${ver.version}$sizeStr)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = ver.changelog,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (app.description.isNotEmpty()) {
                Text(
                    text = app.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Button(
                onClick = { onInstallVersion(ver) },
                enabled = !downloading,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.repo_download_install, ver.version))
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun ManageReposDialog(
    sources: List<RepoStore.RepoSource>,
    onDismiss: () -> Unit,
    onAddRepo: (String, (String?) -> Unit) -> Unit,
    onRemoveRepo: (String) -> Unit,
) {
    val context = LocalContext.current
    var urlInput by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.repo_manage_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
            ) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        addError = null
                    },
                    label = { Text(stringResource(R.string.repo_add_url_hint)) },
                    placeholder = { Text("https://.../repo.json") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    enabled = !adding && urlInput.isNotBlank(),
                    onClick = {
                        val u = urlInput.trim()
                        if (!u.startsWith("https://") && !u.startsWith("http://")) {
                            addError = context.getString(R.string.repo_bad_url)
                            return@Button
                        }
                        adding = true
                        addError = null
                        onAddRepo(u) { err ->
                            adding = false
                            if (err != null) {
                                addError = err
                            } else {
                                urlInput = ""
                                Toast.makeText(context, R.string.repo_added, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (adding) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(imageVector = Icons.Outlined.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.repo_add_btn))
                    }
                }
                if (addError != null) {
                    Text(
                        text = addError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                HorizontalDivider()

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                ) {
                    items(sources, key = { it.url }) { src ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = src.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = src.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onRemoveRepo(src.url) }) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = stringResource(R.string.delete),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.ok))
            }
        },
    )
}
