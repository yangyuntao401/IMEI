package com.immersion.learn.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.immersion.learn.DictionaryWord
import com.immersion.learn.HttpClients
import com.immersion.learn.StudyLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * 按语言对下载的 Wiktionary 词典包。
 *
 * 包文件：filesDir/dictionaries/{source}-{target}.db（SQLite），结构与内置 ECDICT 相同：
 * entries(word, phonetic, pos, definition, english, rank) 与 forms(form, word)，
 * 因此查词逻辑与 [LocalDictionary] 一致（含 forms 词形还原）。
 *
 * 下载源：GitHub Releases（dict-v1），由 tools/build_dictionary_pack.py 从
 * kaikki.org 的 wiktextract 数据构建后发布。仓库/包未发布时下载会 404，
 * 调用方应友好提示；点词仍可用翻译引擎兜底。
 *
 * 已下载词典包属于用户数据（与已下载模型同待遇）：清缓存不删除，
 * 只能在学习语言卡片里手动删除。
 */
object DictionaryPack {
    private const val RELEASE_BASE =
        "https://github.com/yangyuntao401/IMEI/releases/download/dict-v1"

    private val mutex = Mutex()

    fun packDir(context: Context): File =
        File(context.applicationContext.filesDir, "dictionaries")

    fun packFile(context: Context, source: StudyLanguage, target: StudyLanguage): File =
        File(packDir(context), "${source.code}-${target.code}.db")

    fun downloadUrl(source: StudyLanguage, target: StudyLanguage): String =
        "$RELEASE_BASE/${source.code}-${target.code}.db"

    fun isReady(context: Context, source: StudyLanguage, target: StudyLanguage): Boolean {
        val file = packFile(context, source, target)
        return file.isFile && file.length() > 0L
    }

    fun sizeBytes(context: Context, source: StudyLanguage, target: StudyLanguage): Long {
        val file = packFile(context, source, target)
        return if (file.isFile) file.length() else 0L
    }

    /** 所有已下载词典包总占用（不含 .tmp 未完成下载）。 */
    fun totalBytes(context: Context): Long {
        val dir = packDir(context)
        if (!dir.exists()) return 0L
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".db", ignoreCase = true) }
            ?.sumOf { it.length() }
            ?: 0L
    }

    /** 未完成下载的 .tmp 占用，计入“未完成下载”统计。 */
    fun partialBytes(context: Context): Long {
        val dir = packDir(context)
        if (!dir.exists()) return 0L
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
            ?.sumOf { it.length() }
            ?: 0L
    }

    fun delete(context: Context, source: StudyLanguage, target: StudyLanguage): Boolean {
        val file = packFile(context, source, target)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        if (tmp.exists()) tmp.delete()
        return !file.exists() || file.delete()
    }

    /**
     * 下载词典包到 .tmp，校验 SQLite 文件头后改名为正式包。
     * [onProgress] 回调 (已下载字节, 总字节)，总字节未知时为 -1。
     * 失败抛 [IOException]（含 HTTP 状态码），由 UI 提示。
     */
    suspend fun download(
        context: Context,
        source: StudyLanguage,
        target: StudyLanguage,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        val dir = packDir(context)
        if (!dir.exists()) dir.mkdirs()
        val targetFile = packFile(context, source, target)
        val tmpFile = File(dir, "${targetFile.name}.tmp")
        val request = Request.Builder()
            .url(downloadUrl(source, target))
            .header("User-Agent", HttpClients.USER_AGENT)
            .build()
        try {
            HttpClients.downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("Empty response body")
                val total = body.contentLength()
                var downloaded = 0L
                body.byteStream().use { input ->
                    tmpFile.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, total)
                        }
                    }
                }
                if (total > 0 && downloaded != total) {
                    throw IOException("Incomplete download: $downloaded/$total")
                }
            }
            if (!isSqliteFile(tmpFile)) {
                throw IOException("Downloaded file is not a dictionary pack")
            }
            if (targetFile.exists()) targetFile.delete()
            check(tmpFile.renameTo(targetFile)) { "Could not save dictionary pack" }
            targetFile
        } catch (e: Throwable) {
            if (tmpFile.exists()) tmpFile.delete()
            throw e
        }
    }

    /** 查已下载词典包；包不存在或无此词返回 null。大小写不敏感，含 forms 词形还原。 */
    suspend fun lookup(
        context: Context,
        source: StudyLanguage,
        target: StudyLanguage,
        input: String
    ): DictionaryWord? = withContext(Dispatchers.IO) {
        val file = packFile(context, source, target)
        if (!file.isFile || file.length() == 0L) return@withContext null
        val word = input.trim().lowercase(Locale.ROOT).replace('’', '\'')
        if (word.isEmpty() || word.length > 64) return@withContext null
        mutex.withLock {
            runCatching {
                SQLiteDatabase.openDatabase(
                    file.path, null, SQLiteDatabase.OPEN_READONLY
                ).use { db ->
                    fun read(key: String): DictionaryWord? =
                        db.rawQuery(
                            "SELECT word,phonetic,pos,definition,english FROM entries " +
                                "WHERE word = ? COLLATE NOCASE",
                            arrayOf(key)
                        ).use { c ->
                            if (c.moveToFirst()) {
                                DictionaryWord(
                                    word = c.getString(0).orEmpty(),
                                    phonetic = c.getString(1).orEmpty(),
                                    partOfSpeech = c.getString(2).orEmpty(),
                                    definition = c.getString(3).orEmpty(),
                                    english = c.getString(4).orEmpty()
                                )
                            } else null
                        }

                    val entry = read(word) ?: db.rawQuery(
                        "SELECT word FROM forms WHERE form = ? COLLATE NOCASE",
                        arrayOf(word)
                    ).use { c ->
                        if (c.moveToFirst()) read(c.getString(0).orEmpty()) else null
                    } ?: return@use null

                    val phrases = runCatching {
                        db.rawQuery(
                            "SELECT word FROM entries WHERE word LIKE ? " +
                                "ORDER BY rank LIMIT 5",
                            arrayOf("${entry.word} %")
                        ).use { c ->
                            buildList { while (c.moveToNext()) add(c.getString(0)) }
                        }
                    }.getOrDefault(emptyList())
                    entry.copy(phrases = phrases)
                }
            }.getOrNull()
        }
    }

    private fun isSqliteFile(file: File): Boolean {
        if (!file.isFile || file.length() < 16L) return false
        val header = ByteArray(16)
        file.inputStream().use { input ->
            var offset = 0
            while (offset < header.size) {
                val read = input.read(header, offset, header.size - offset)
                if (read < 0) return false
                offset += read
            }
        }
        return String(header, Charsets.US_ASCII).startsWith("SQLite format 3")
    }
}
