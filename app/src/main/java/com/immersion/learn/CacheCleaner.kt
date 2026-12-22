package com.immersion.learn

import android.content.Context
import com.immersion.learn.download.ModelDownloadManager
import java.io.File

/**
 * Storage accounting and cache cleanup.
 *
 * Important distinction:
 * - Cache / temporary files can be deleted at any time.
 * - Downloaded translation models are user data: they are only deleted from
 *   their own model card, never by "clear cache".
 * - The vocabulary database and preferences are never touched here.
 */
object CacheCleaner {
    data class Stats(
        val cacheBytes: Long,
        val partialDownloadBytes: Long,
        val dictionaryBytes: Long,
        val modelBytes: Long
    ) {
        val clearableBytes: Long
            get() = cacheBytes + partialDownloadBytes + dictionaryBytes
    }

    fun stats(context: Context): Stats {
        val app = context.applicationContext
        val modelsDir = File(app.filesDir, "models")
        return Stats(
            cacheBytes = sizeOf(app.cacheDir) + sizeOf(app.externalCacheDir) +
                rootTempBytes(app.filesDir),
            partialDownloadBytes = partialDownloadBytes(modelsDir),
            dictionaryBytes = sizeOf(File(app.filesDir, "dictionary-ecdict-v1.db")) +
                sizeOf(File(app.filesDir, "dictionary-ecdict-v1.tmp")),
            modelBytes = sizeOf(modelsDir) - partialDownloadBytes(modelsDir)
        )
    }

    /** Clears Android cache dirs and stray temp files. Returns bytes freed. */
    fun clearTransientCache(context: Context): Long {
        val app = context.applicationContext
        var freed = 0L
        freed += clearChildren(app.cacheDir)
        freed += clearChildren(app.externalCacheDir)
        app.filesDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
            ?.forEach { file ->
                val size = file.length()
                if (file.delete()) freed += size
            }
        HttpClients.clearCookies()
        return freed
    }

    /**
     * Deletes unfinished model downloads (.tmp) only. Completed model files
     * and ready flags are kept, so a downloaded model keeps working.
     */
    fun clearPartialDownloads(context: Context): Long {
        val app = context.applicationContext
        EngineType.entries
            .filter { it != EngineType.ML_KIT }
            .forEach { ModelDownloadManager.cancel(app, it) }
        val modelsDir = File(app.filesDir, "models")
        var freed = 0L
        modelsDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
            .forEach { file ->
                val size = file.length()
                if (file.delete()) freed += size
            }
        return freed
    }

    /** Deletes the extracted offline dictionary; it is re-extracted on next lookup. */
    fun clearDictionaryCache(context: Context): Long {
        val app = context.applicationContext
        var freed = 0L
        listOf("dictionary-ecdict-v1.db", "dictionary-ecdict-v1.tmp").forEach { name ->
            val file = File(app.filesDir, name)
            if (file.isFile) {
                val size = file.length()
                if (file.delete()) freed += size
            }
        }
        return freed
    }

    /** All clearable cache. Never deletes vocabulary, preferences or models. */
    fun clearAllCaches(context: Context): Long =
        clearTransientCache(context) +
            clearPartialDownloads(context) +
            clearDictionaryCache(context)

    private fun rootTempBytes(filesDir: File): Long =
        filesDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
            ?.sumOf { it.length() }
            ?: 0L

    private fun partialDownloadBytes(modelsDir: File): Long {
        if (!modelsDir.exists()) return 0L
        return modelsDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
            .sumOf { it.length() }
    }

    private fun sizeOf(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun clearChildren(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var freed = 0L
        dir.listFiles()?.forEach { child ->
            val size = sizeOf(child)
            if (child.deleteRecursively()) freed += size
        }
        return freed
    }
}
