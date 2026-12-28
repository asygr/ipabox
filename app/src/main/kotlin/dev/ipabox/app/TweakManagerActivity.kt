// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.Formatter;
import android.widget.Toast;
import androidx.activity.ComponentActivity;
import androidx.activity.compose.rememberLauncherForActivityResult;
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import java.util.Locale

class TweakManagerActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            IpaBoxTheme {
                TweakManagerScreen(onBack = { finish() })
            }
        }
    }
}

private const val BUNDLE_SPRINGBOARD = "com.apple.springboard"
private const val BUNDLE_UIKIT = "com.apple.UIKit"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TweakManagerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var tweaks by remember { mutableStateOf<List<TweakManager.TweakItem>>(emptyList()) }
    var installedApps by remember { mutableStateOf<List<AppRegistry.AppInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var tweaksGloballyEnabled by remember { mutableStateOf(ContainerSettings.isTweaksEnabled(appContext)) }
    var pendingRestart by remember { mutableStateOf(false) }
    var restartingContainer by remember { mutableStateOf(false) }

    var scopeEditTarget by remember { mutableStateOf<TweakManager.TweakItem?>(null) }
    var pendingDylibImport by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var deleteConfirmTarget by remember { mutableStateOf<TweakManager.TweakItem?>(null) }
    var importing by remember { mutableStateOf(false) }

    val markChanged: () -> Unit = {
        if (Kernel.isRunning(appContext)) pendingRestart = true
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                tweaksGloballyEnabled = ContainerSettings.isTweaksEnabled(appContext)
                reloadTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(reloadTick) {
        loading = true
        val data = withContext(Dispatchers.IO) {
            val items = TweakManager.listTweaks(appContext)
            val apps = (AppRegistry.scanUserApps(appContext) + AppRegistry.scanSystemApps(appContext))
                .distinctBy { it.bundleId }
                .sortedBy { it.displayName.lowercase(Locale.ROOT) }
            items to apps
        }
        tweaks = data.first
        installedApps = data.second
        loading = false
    }

    val appNameMap = remember(installedApps) {
        installedApps.associate { it.bundleId to it.displayName }
    }

    val performImport: (Uri, String, List<String>) -> Unit = { uri, name, bundles ->
        if (!importing) {
            importing = true
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    TweakManager.importFromUri(appContext, uri, name, bundles)
                }
                importing = false
                if (res.error != null) {
                    Toast.makeText(context, res.error, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(
                        context,
                        context.getString(R.string.tweak_mgr_imported, res.importedIds.joinToString(", ")),
                        Toast.LENGTH_LONG,
                    ).show()
                    markChanged()
                    reloadTick++
                }
            }
        }
    }

    val pickFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = IpaInstaller.displayName(context, uri) ?: (uri.lastPathSegment ?: "tweak")
        val lower = name.lowercase(Locale.ROOT)
        if (lower.endsWith(".deb")) {
            performImport(uri, name, emptyList())
        } else if (lower.endsWith(".dylib")) {
            pendingDylibImport = uri to name
        } else {
            Toast.makeText(
                context,
                context.getString(R.string.tweak_mgr_bad_file, name),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    val triggerRestart: () -> Unit = {
        if (!restartingContainer) {
            restartingContainer = true
            scope.launch {
                val bootState = withContext(Dispatchers.IO) {
                    ContainerActivity.finishAllTasks()
                    Kernel.shutdown(appContext)
                    Kernel.boot(appContext)
                }
                restartingContainer = false
                pendingRestart = false
                if (bootState == Kernel.State.RUNNING) {
                    Toast.makeText(context, R.string.settings_restart_done, Toast.LENGTH_SHORT).show()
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

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                scrollBehavior = scrollBehavior,
                title = {
                    Text(
                        text = stringResource(R.string.tweak_mgr_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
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
                },
                actions = {
                    IconButton(onClick = { reloadTick++ }) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.refresh),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { pickFileLauncher.launch(arrayOf("*/*")) },
                shape = RoundedCornerShape(20.dp),
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                if (importing) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = stringResource(R.string.tweak_mgr_import),
                    )
                }
            }
        },
        bottomBar = {
            AnimatedVisibility(visible = pendingRestart || restartingContainer) {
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
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.RestartAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(
                                if (restartingContainer) R.string.settings_restarting
                                else R.string.settings_restart_banner_text,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = triggerRestart, enabled = !restartingContainer) {
                            Text(
                                text = stringResource(
                                    if (restartingContainer) R.string.settings_restarting
                                    else R.string.settings_restart_action,
                                ),
                            )
                        }
                        if (!restartingContainer) {
                            IconButton(onClick = { pendingRestart = false }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(android.R.string.cancel),
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 12.dp,
                bottom = 88.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (!tweaksGloballyEnabled) {
                item(key = "tweaks_off_warning") {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
                        ),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.tweak_mgr_disabled_banner),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                            TextButton(
                                onClick = {
                                    context.startActivity(
                                        Intent(context, LauncherActivity::class.java)
                                            .putExtra(LauncherActivity.EXTRA_OPEN_TAB, LauncherActivity.TAB_TOOLBOX)
                                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                                    )
                                    onBack()
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Settings,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.tweak_mgr_open_settings))
                            }
                        }
                    }
                }
            }

            if (loading) {
                item(key = "loading") {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (tweaks.isEmpty()) {
                item(key = "empty") {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Extension,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(40.dp),
                            )
                            Text(
                                text = stringResource(R.string.tweak_mgr_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.tweak_mgr_empty_detail),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Button(onClick = { pickFileLauncher.launch(arrayOf("*/*")) }) {
                                Icon(imageVector = Icons.Outlined.Add, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.tweak_mgr_import))
                            }
                        }
                    }
                }
            } else {
                items(tweaks, key = { it.id }) { item ->
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    val displayTitle = if (!item.packageName.isNullOrBlank() &&
                                        !item.packageName.equals(item.id, ignoreCase = true) &&
                                        !item.packageName.equals(item.packageId, ignoreCase = true)
                                    ) {
                                        "${item.packageName} (${item.id})"
                                    } else {
                                        item.id
                                    }
                                    Text(
                                        text = displayTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val sizeLabel = Formatter.formatShortFileSize(context, item.sizeBytes)
                                    val stateLabel = stringResource(
                                        if (item.enabled) R.string.tweak_mgr_state_on else R.string.tweak_mgr_state_off,
                                    )
                                    val metaSummary = buildString {
                                        append(stateLabel)
                                        if (!item.packageVersion.isNullOrBlank()) {
                                            append(" · v").append(item.packageVersion)
                                        }
                                        append(" · ").append(sizeLabel)
                                        if (!item.packageId.isNullOrBlank()) {
                                            append(" · ").append(item.packageId)
                                        }
                                    }
                                    Text(
                                        text = metaSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Switch(
                                    checked = item.enabled,
                                    onCheckedChange = { on ->
                                        scope.launch {
                                            val ok = withContext(Dispatchers.IO) {
                                                TweakManager.setTweakEnabled(appContext, item.id, on)
                                            }
                                            if (ok) {
                                                markChanged()
                                                reloadTick++
                                            }
                                        }
                                    },
                                )
                            }

                            val scopeTags = buildList {
                                for (b in item.bundles) {
                                    val friendly = when (b) {
                                        BUNDLE_SPRINGBOARD -> "SpringBoard"
                                        BUNDLE_UIKIT -> stringResource(R.string.tweak_mgr_scope_uikit)
                                        else -> appNameMap[b]?.let { "$it ($b)" } ?: b
                                    }
                                    add(friendly)
                                }
                                for (exe in item.executables) {
                                    add("exe:$exe")
                                }
                            }
                            if (scopeTags.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    scopeTags.take(6).forEach { tag ->
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text(
                                                text = tag,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                    if (scopeTags.size > 6) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text(
                                                text = "+${scopeTags.size - 6}",
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.tweak_mgr_scope_none),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                OutlinedButton(
                                    onClick = { scopeEditTarget = item },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Tune,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.tweak_mgr_scope_btn))
                                }
                                IconButton(onClick = { deleteConfirmTarget = item }) {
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
            }
        }
    }

    val editTarget = scopeEditTarget
    if (editTarget != null) {
        TweakScopePickerDialog(
            title = stringResource(R.string.tweak_mgr_scope_dialog_title, editTarget.id),
            initialBundles = editTarget.bundles,
            installedApps = installedApps,
            onDismiss = { scopeEditTarget = null },
            onConfirm = { chosen ->
                scopeEditTarget = null
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            TweakManager.updateTweakBundles(appContext, editTarget.id, chosen)
                        }
                        markChanged()
                        reloadTick++
                    } catch (e: Exception) {
                        Toast.makeText(context, e.message ?: "Error", Toast.LENGTH_LONG).show()
                    }
                }
            },
        )
    }

    val importTarget = pendingDylibImport
    if (importTarget != null) {
        TweakScopePickerDialog(
            title = stringResource(R.string.tweak_mgr_import_scope_title, importTarget.second),
            initialBundles = listOf(BUNDLE_UIKIT),
            installedApps = installedApps,
            onDismiss = { pendingDylibImport = null },
            onConfirm = { chosen ->
                val (uri, name) = importTarget
                pendingDylibImport = null
                performImport(uri, name, chosen)
            },
        )
    }

    val delTarget = deleteConfirmTarget
    if (delTarget != null) {
        AlertDialog(
            onDismissRequest = { deleteConfirmTarget = null },
            title = { Text(stringResource(R.string.tweak_mgr_delete_title)) },
            text = { Text(stringResource(R.string.tweak_mgr_delete_body, delTarget.id)) },
            confirmButton = {
                Button(
                    onClick = {
                        deleteConfirmTarget = null
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                TweakManager.deleteTweak(appContext, delTarget.id)
                            }
                            if (ok) {
                                markChanged()
                                reloadTick++
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmTarget = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun TweakScopePickerDialog(
    title: String,
    initialBundles: List<String>,
    installedApps: List<AppRegistry.AppInfo>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    var selected by remember { mutableStateOf(initialBundles.toSet()) }
    var search by remember { mutableStateOf("") }
    var customBundle by remember { mutableStateOf("") }

    val specialTargets = listOf(
        BUNDLE_UIKIT to stringResource(R.string.tweak_mgr_scope_uikit),
        BUNDLE_SPRINGBOARD to "SpringBoard",
    )

    val filteredApps = remember(installedApps, search) {
        val q = search.trim()
        if (q.isEmpty()) installedApps
        else installedApps.filter {
            it.displayName.contains(q, ignoreCase = true) ||
                it.bundleId.contains(q, ignoreCase = true)
        }
    }

    val knownIds = remember(installedApps) {
        setOf(BUNDLE_UIKIT, BUNDLE_SPRINGBOARD) + installedApps.map { it.bundleId }
    }
    val extraSelected = remember(selected, knownIds) {
        selected.filter { it !in knownIds }.sorted()
    }

    fun toggle(bundleId: String) {
        selected = if (bundleId in selected) selected - bundleId else selected + bundleId
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text(stringResource(R.string.tweak_mgr_scope_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = customBundle,
                        onValueChange = { customBundle = it },
                        label = { Text(stringResource(R.string.tweak_mgr_scope_custom_hint)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = customBundle.isNotBlank(),
                        onClick = {
                            val b = customBundle.trim()
                            if (b.isNotEmpty()) {
                                selected = selected + b
                                customBundle = ""
                            }
                        },
                    ) {
                        Text(stringResource(R.string.tweak_mgr_add_btn))
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                ) {
                    if (search.isBlank()) {
                        items(specialTargets, key = { "spec_${it.first}" }) { (id, label) ->
                            ScopeCheckRow(
                                label = label,
                                sublabel = id,
                                checked = id in selected,
                                onToggle = { toggle(id) },
                            )
                        }
                        if (extraSelected.isNotEmpty()) {
                            items(extraSelected, key = { "extra_$it" }) { id ->
                                ScopeCheckRow(
                                    label = id,
                                    sublabel = stringResource(R.string.tweak_mgr_scope_custom_tag),
                                    checked = true,
                                    onToggle = { toggle(id) },
                                )
                            }
                        }
                        item(key = "div_special") { HorizontalDivider() }
                    }
                    items(filteredApps, key = { "app_${it.bundleId}" }) { app ->
                        ScopeCheckRow(
                            label = app.displayName,
                            sublabel = app.bundleId,
                            checked = app.bundleId in selected,
                            onToggle = { toggle(app.bundleId) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selected.toList()) }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@Composable
private fun ScopeCheckRow(
    label: String,
    sublabel: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = sublabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
