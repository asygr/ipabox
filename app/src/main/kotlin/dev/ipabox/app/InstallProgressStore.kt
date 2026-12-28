// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import java.util.Locale
import java.util.UUID
import kotlin.math.max

enum class InstallPhase {
    WAITING,
    DOWNLOADING,
    EXTRACTING,
    INSTALLING,
    FINISHING,
}

data class ActiveInstall(
    val id: String,
    val displayName: String,
    val bundleId: String? = null,
    val icon: Bitmap? = null,
    val phase: InstallPhase = InstallPhase.WAITING,
    val progress: Float = 0f,
    val inboxEntryName: String? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Tracks active IPA installations (store downloads, local imports, OTA links, and DevBridge pushes)
 * so the launcher grid can render iOS Home Screen–style radial pie-sweep progress overlays.
 */
object InstallProgressStore {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val tasks = LinkedHashMap<String, ActiveInstall>()
    private val lastUpdateMs = HashMap<String, Long>()
    private val _installs = mutableStateOf<List<ActiveInstall>>(emptyList())

    val installs: List<ActiveInstall>
        get() = _installs.value

    @JvmStatic
    fun hasActiveInstalls(): Boolean = synchronized(lock) { tasks.isNotEmpty() }

    private fun publishLocked() {
        val snapshot = tasks.values.toList()
        mainHandler.post {
            _installs.value = snapshot
        }
    }

    @JvmStatic
    fun cleanDisplayName(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        return if (trimmed.lowercase(Locale.ROOT).endsWith(".ipa")) {
            trimmed.substring(0, trimmed.length - 4)
        } else {
            trimmed
        }
    }

    @JvmStatic
    fun begin(
        displayName: String,
        bundleId: String?,
        icon: Bitmap?,
        phase: InstallPhase,
    ): String {
        val id = UUID.randomUUID().toString()
        val cleanName = cleanDisplayName(displayName).ifEmpty { "IPA" }
        val cleanBundle = bundleId?.trim()?.takeIf { it.isNotEmpty() }
        synchronized(lock) {
            tasks[id] = ActiveInstall(
                id = id,
                displayName = cleanName,
                bundleId = cleanBundle,
                icon = icon,
                phase = phase,
                progress = 0f,
            )
            lastUpdateMs[id] = System.currentTimeMillis()
            publishLocked()
        }
        return id
    }

    @JvmStatic
    fun updateMeta(
        id: String?,
        displayName: String?,
        bundleId: String?,
        icon: Bitmap?,
    ) {
        if (id.isNullOrEmpty()) return
        synchronized(lock) {
            val cur = tasks[id] ?: return
            val nextName = displayName?.let { cleanDisplayName(it) }?.takeIf { it.isNotEmpty() } ?: cur.displayName
            val nextBundle = bundleId?.trim()?.takeIf { it.isNotEmpty() } ?: cur.bundleId
            val nextIcon = icon ?: cur.icon
            if (nextName == cur.displayName && nextBundle == cur.bundleId && nextIcon === cur.icon) return
            tasks[id] = cur.copy(
                displayName = nextName,
                bundleId = nextBundle,
                icon = nextIcon,
            )
            publishLocked()
        }
    }

    @JvmStatic
    fun updateProgress(
        id: String?,
        phase: InstallPhase,
        progress: Float,
    ) {
        if (id.isNullOrEmpty()) return
        val p = progress.coerceIn(0f, 1f)
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val cur = tasks[id] ?: return
            val nextP = max(cur.progress, p)
            val prevMs = lastUpdateMs[id] ?: 0L
            val phaseChanged = cur.phase != phase
            val bigDelta = nextP - cur.progress >= 0.04f
            if (!phaseChanged && !bigDelta && nextP < 0.99f && now - prevMs < 50L) {
                return
            }
            tasks[id] = cur.copy(phase = phase, progress = nextP)
            lastUpdateMs[id] = now
            publishLocked()
        }
    }

    @JvmStatic
    fun markAwaitingRegistration(
        id: String?,
        inboxEntryName: String?,
        bundleId: String?,
        displayName: String?,
        icon: Bitmap?,
    ) {
        if (id.isNullOrEmpty()) return
        synchronized(lock) {
            val cur = tasks[id] ?: return
            val nextName = displayName?.let { cleanDisplayName(it) }?.takeIf { it.isNotEmpty() } ?: cur.displayName
            val nextBundle = bundleId?.trim()?.takeIf { it.isNotEmpty() } ?: cur.bundleId
            val nextIcon = icon ?: cur.icon
            tasks[id] = cur.copy(
                displayName = nextName,
                bundleId = nextBundle,
                icon = nextIcon,
                phase = InstallPhase.INSTALLING,
                progress = max(cur.progress, 0.92f),
                inboxEntryName = inboxEntryName,
            )
            lastUpdateMs[id] = System.currentTimeMillis()
            publishLocked()
        }
    }

    @JvmStatic
    fun finish(id: String?) {
        if (id.isNullOrEmpty()) return
        synchronized(lock) {
            val cur = tasks[id] ?: return
            if (cur.phase == InstallPhase.FINISHING) return
            tasks[id] = cur.copy(phase = InstallPhase.FINISHING, progress = 1f)
            lastUpdateMs[id] = System.currentTimeMillis()
            publishLocked()
        }
        mainHandler.postDelayed({
            synchronized(lock) {
                val cur = tasks[id] ?: return@postDelayed
                if (cur.phase == InstallPhase.FINISHING) {
                    tasks.remove(id)
                    lastUpdateMs.remove(id)
                    publishLocked()
                }
            }
        }, 500L)
    }

    @JvmStatic
    fun fail(id: String?) {
        if (id.isNullOrEmpty()) return
        synchronized(lock) {
            if (tasks.remove(id) != null) {
                lastUpdateMs.remove(id)
                publishLocked()
            }
        }
    }
}
