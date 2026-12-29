// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import androidx.compose.foundation.layout.Arrangement;
import androidx.compose.foundation.layout.Column;
import androidx.compose.foundation.layout.ExperimentalLayoutApi;
import androidx.compose.foundation.layout.FlowRow;
import androidx.compose.foundation.layout.Spacer;
import androidx.compose.foundation.layout.fillMaxWidth;
import androidx.compose.foundation.layout.height;
import androidx.compose.foundation.layout.heightIn;
import androidx.compose.foundation.rememberScrollState;
import androidx.compose.foundation.shape.RoundedCornerShape;
import androidx.compose.foundation.verticalScroll;
import androidx.compose.material3.AlertDialog;
import androidx.compose.material3.Button;
import androidx.compose.material3.LinearProgressIndicator;
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton;
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ipabox.app.ui.theme.AppleAlertAction
import dev.ipabox.app.ui.theme.AppleAlertDialog
import dev.ipabox.app.ui.theme.IpaBoxThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared Material 3 dialog presenting GitHub Release details, release notes, APK download progress,
 * and one-tap Android package installation.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UpdateDialog(
    info: UpdateChecker.ReleaseInfo,
    currentVersion: String,
    allowSkip: Boolean,
    onDismiss: () -> Unit,
    onSkipVersion: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()

    var downloading by remember(info) { mutableStateOf(false) }
    var downloadedBytes by remember(info) { mutableLongStateOf(0L) }
    var totalBytes by remember(info) { mutableLongStateOf(info.apkSize) }
    var errorText by remember(info) { mutableStateOf<String?>(null) }
    var cachedFile by remember(info) { mutableStateOf(UpdateChecker.cachedApk(appContext, info)) }
    val cancelFlag = remember(info) { AtomicBoolean(false) }

    DisposableEffect(info) {
        onDispose { cancelFlag.set(true) }
    }

    fun triggerInstall(file: File) {
        val started = UpdateChecker.installApk(context, file)
        if (!started) {
            Toast.makeText(context, R.string.update_allow_install_hint, Toast.LENGTH_LONG).show()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${context.packageName}"),
                        ),
                    )
                } catch (_: RuntimeException) { }
            }
        } else {
            onDismiss()
        }
    }

    fun openReleasePage() {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.htmlUrl)))
        } catch (_: RuntimeException) { }
    }

    val versionSubtitle = buildString {
        append(stringResource(R.string.update_version_change, currentVersion, info.tag))
        if (info.apkSize > 0L) {
            append(" · ")
            append(Setup.bytes(info.apkSize))
        }
    }

    val apple = IpaBoxThemeTokens.apple
    val updateActions = buildList {
        if (info.apkUrl != null) {
            val ready = cachedFile
            if (ready != null) {
                add(
                    AppleAlertAction(
                        label = stringResource(R.string.update_install_now),
                        bold = true,
                        onClick = { triggerInstall(ready) },
                    ),
                )
            } else {
                add(
                    AppleAlertAction(
                        label = stringResource(R.string.update_download_install),
                        bold = true,
                        enabled = !downloading,
                        onClick = {
                            cancelFlag.set(false)
                            downloading = true
                            errorText = null
                            downloadedBytes = 0L
                            totalBytes = info.apkSize
                            scope.launch {
                                try {
                                    val file = withContext(Dispatchers.IO) {
                                        UpdateChecker.downloadApk(
                                            appContext,
                                            info,
                                            { done, total ->
                                                scope.launch(Dispatchers.Main) {
                                                    downloadedBytes = done
                                                    if (total > 0L) totalBytes = total
                                                }
                                            },
                                            cancelFlag,
                                        )
                                    }
                                    downloading = false
                                    cachedFile = file
                                    triggerInstall(file)
                                } catch (e: Exception) {
                                    downloading = false
                                    if (!cancelFlag.get()) {
                                        errorText = context.getString(
                                            R.string.update_download_failed,
                                            e.message ?: e.javaClass.simpleName,
                                        )
                                    }
                                }
                            }
                        },
                    ),
                )
            }
        } else {
            add(
                AppleAlertAction(
                    label = stringResource(R.string.update_open_release),
                    bold = true,
                    onClick = {
                        openReleasePage()
                        onDismiss()
                    },
                ),
            )
        }
        if (info.apkUrl != null && !downloading) {
            add(
                AppleAlertAction(
                    label = stringResource(R.string.update_open_release),
                    onClick = ::openReleasePage,
                ),
            )
        }
        if (allowSkip && !downloading) {
            add(
                AppleAlertAction(
                    label = stringResource(R.string.update_skip),
                    onClick = {
                        onSkipVersion?.invoke(info.tag)
                        onDismiss()
                    },
                ),
            )
        }
        add(
            AppleAlertAction(
                label = stringResource(
                    when {
                        downloading -> R.string.cancel
                        allowSkip -> R.string.update_later
                        else -> R.string.update_close
                    },
                ),
                onClick = {
                    cancelFlag.set(true)
                    onDismiss()
                },
            ),
        )
    }

    AppleAlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        dismissOnClickOutside = !downloading,
        title = stringResource(R.string.update_available_title, info.tag),
        message = versionSubtitle,
        wide = true,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = info.notes.ifBlank { stringResource(R.string.update_no_notes) },
                        style = MaterialTheme.typography.bodySmall,
                        color = apple.secondaryLabel,
                    )
                }

                if (downloading) {
                    Spacer(modifier = Modifier.height(2.dp))
                    if (totalBytes > 0L) {
                        val fraction = (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { fraction },
                            color = apple.accent,
                            trackColor = apple.secondaryFill,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50)),
                        )
                        Text(
                            text = stringResource(
                                R.string.update_downloading,
                                Setup.bytes(downloadedBytes),
                                Setup.bytes(totalBytes),
                                (fraction * 100f).toInt(),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = apple.secondaryLabel,
                        )
                    } else {
                        LinearProgressIndicator(
                            color = apple.accent,
                            trackColor = apple.secondaryFill,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50)),
                        )
                    }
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
        actions = updateActions,
    )
}
