package com.immersion.learn.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.immersion.learn.DictionaryWord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** 本地 ECDICT 词典（assets/dictionary.db），只读查询并支持词形还原。 */
class LocalDictionary(private val context: Context) {
    suspend fun lookup(input: String): DictionaryWord? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = ensureDatabase()
            val word = input.trim().lowercase(Locale.US).replace('’', '\'')
            if (!word.matches(Regex("[a-z'-]{1,49}"))) return@withLock null
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                fun read(key: String): DictionaryWord? =
                    db.rawQuery(
                        "SELECT word,phonetic,pos,definition,english FROM entries WHERE word = ?",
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
                    "SELECT word FROM forms WHERE form = ?", arrayOf(word)
                ).use { c ->
                    if (c.moveToFirst()) read(c.getString(0)) else null
                } ?: return@use null

                val phrases = db.rawQuery(
                    "SELECT word FROM entries WHERE word LIKE ? ORDER BY rank LIMIT 5",
                    arrayOf("${entry.word} %")
                ).use { c ->
                    buildList { while (c.moveToNext()) add(c.getString(0)) }
                }
                entry.copy(phrases = phrases)
            }
        }
    }

    private fun ensureDatabase(): File {
        val app = context.applicationContext
        val file = File(app.filesDir, "dictionary-ecdict-v1.db")
        if (file.isFile && file.length() > 0L) return file
        val temp = File(app.filesDir, "dictionary-ecdict-v1.tmp")
        app.assets.open("dictionary.db").use { input ->
            temp.outputStream().use { output -> input.copyTo(output) }
        }
        if (file.exists()) file.delete()
        check(temp.renameTo(file)) { "Could not save dictionary database" }
        return file
    }

    companion object {
        private val mutex = Mutex()
    }
}