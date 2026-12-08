package com.lagradost.quicknovel

import android.content.Context
import com.fasterxml.jackson.module.kotlin.readValue
import java.io.File
import java.util.UUID

/** Intent extra used to hand a live QuickStream manifest directly to ReadActivity2. */
internal const val QUICK_STREAM_SESSION_EXTRA = "com.lagradost.quicknovel.extra.QUICK_STREAM_SESSION"

/**
 * In-process + disk-backed hand-off for temporary online-reader sessions.
 *
 * Keeps fast in-memory LRU access while always persisting a JSON recovery manifest under
 * cacheDir/quickstream_sessions so process death, rotation, or cache eviction never loses
 * the active QuickStream session.
 */
internal object QuickStreamSessionStore {
    private const val MAX_SESSIONS = 16
    private const val MAX_DISK_SESSIONS = 24
    private const val SESSION_DIR = "quickstream_sessions"

    private val lock = Any()
    private val sessions = object : LinkedHashMap<String, QuickStreamData>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, QuickStreamData>?): Boolean {
            return size > MAX_SESSIONS
        }
    }

    private fun resolveSessionDir(context: Context?): File? {
        val ctx = context ?: BaseApplication.context ?: return null
        return runCatching {
            File(ctx.cacheDir, SESSION_DIR).apply { mkdirs() }
        }.getOrNull()
    }

    private fun sessionFile(dir: File, id: String): File? {
        val safeId = id.trim()
        if (safeId.isEmpty() || !safeId.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
            return null
        }
        return File(dir, "$safeId.json")
    }

    @JvmOverloads
    fun create(data: QuickStreamData, context: Context? = BaseApplication.context): String =
        createInDirectory(data, resolveSessionDir(context))

    internal fun createInDirectory(data: QuickStreamData, directory: File?): String {
        require(data.data.isNotEmpty()) { "Cannot open a QuickStream with no chapters." }
        val id = UUID.randomUUID().toString()
        synchronized(lock) {
            sessions[id] = data
        }
        if (directory != null) {
            persistToDisk(directory, id, data)
        }
        return id
    }

    @JvmOverloads
    fun get(id: String?, context: Context? = BaseApplication.context): QuickStreamData? =
        getFromDirectory(id, resolveSessionDir(context))

    internal fun getFromDirectory(id: String?, directory: File?): QuickStreamData? {
        val key = id?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        synchronized(lock) {
            sessions[key]?.let { return it }
        }
        if (directory == null) return null
        val file = sessionFile(directory, key) ?: return null
        if (!file.isFile) return null
        val restored = runCatching {
            DataStore.mapper.readValue<QuickStreamData>(file.readText())
        }.getOrNull()?.takeIf { it.data.isNotEmpty() } ?: return null

        synchronized(lock) {
            sessions[key] = restored
        }
        return restored
    }

    @JvmOverloads
    fun release(id: String?, context: Context? = BaseApplication.context) =
        releaseFromDirectory(id, resolveSessionDir(context))

    internal fun releaseFromDirectory(id: String?, directory: File?) {
        val key = id?.trim()?.takeIf { it.isNotEmpty() } ?: return
        synchronized(lock) {
            sessions.remove(key)
        }
        if (directory != null) {
            runCatching {
                sessionFile(directory, key)?.delete()
            }
        }
    }

    private fun persistToDisk(directory: File, id: String, data: QuickStreamData) {
        runCatching {
            directory.mkdirs()
            val target = sessionFile(directory, id) ?: return
            val tmp = File(directory, "$id.tmp")
            tmp.writeText(DataStore.mapper.writeValueAsString(data))
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            pruneOldDiskSessions(directory)
        }
    }

    private fun pruneOldDiskSessions(directory: File) {
        val files = directory.listFiles { file ->
            file.isFile && file.name.endsWith(".json")
        } ?: return
        if (files.size <= MAX_DISK_SESSIONS) return
        files.sortedByDescending { it.lastModified() }
            .drop(MAX_DISK_SESSIONS)
            .forEach { it.delete() }
    }

    internal fun clearForTests() {
        synchronized(lock) {
            sessions.clear()
        }
    }
}

