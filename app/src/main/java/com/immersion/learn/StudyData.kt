package com.immersion.learn

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Entity(tableName = "vocabulary")
data class VocabularyEntry(
    @PrimaryKey val word: String,
    val phonetic: String,
    val partOfSpeech: String,
    val definition: String,
    val example: String,
    val translation: String,
    val sourceSentence: String,
    val createdAt: Long,
    val reviewStatus: Int = 0,
    val dueAt: Long = createdAt
)

@Entity(tableName = "translations")
data class TranslationEntry(@PrimaryKey val original: String, val translated: String)

@Dao
interface StudyDao {
    @Query("SELECT * FROM vocabulary ORDER BY dueAt ASC, createdAt DESC")
    fun vocabulary(): Flow<List<VocabularyEntry>>
    @Query("SELECT * FROM vocabulary WHERE word = :word")
    suspend fun findWord(word: String): VocabularyEntry?
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertWord(entry: VocabularyEntry): Long
    @Update suspend fun updateWord(entry: VocabularyEntry)
    @Query("DELETE FROM vocabulary WHERE word = :word")
    suspend fun deleteWord(word: String)
    @Query("SELECT translated FROM translations WHERE original = :original")
    suspend fun translation(original: String): String?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveTranslation(entry: TranslationEntry)
}

@Database(entities = [VocabularyEntry::class, TranslationEntry::class], version = 1, exportSchema = false)
abstract class StudyDatabase : RoomDatabase() {
    abstract fun studyDao(): StudyDao
    companion object {
        @Volatile private var instance: StudyDatabase? = null
        fun get(context: Context): StudyDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, StudyDatabase::class.java, "study.db")
                .build().also { instance = it }
        }
    }
}

data class DictionaryWord(
    val word: String,
    val phonetic: String,
    val partOfSpeech: String,
    val definition: String,
    val english: String,
    val phrases: List<String> = emptyList()
)

/** Read-only ECDICT data is copied once, outside the UI thread. */
class LocalDictionary(private val context: Context) {
    suspend fun lookup(input: String): DictionaryWord? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = File(context.filesDir, "dictionary-ecdict-v1.db")
            if (!file.exists()) {
                val temp = File(context.filesDir, "dictionary-ecdict-v1.tmp")
                context.assets.open("dictionary.db").use { inputStream ->
                    temp.outputStream().use { inputStream.copyTo(it) }
                }
                check(temp.renameTo(file)) { "无法保存词典" }
            }
            val word = input.trim().lowercase(Locale.US).replace('’', '\'')
            if (!word.matches(Regex("[a-z'-]{1,49}"))) return@withLock null
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                fun read(key: String): DictionaryWord? =
                    db.rawQuery("SELECT word,phonetic,pos,definition,english FROM entries WHERE word = ?", arrayOf(key)).use { c ->
                        if (c.moveToFirst()) DictionaryWord(c.getString(0), c.getString(1), c.getString(2),
                            c.getString(3), c.getString(4)) else null
                    }
                val entry = read(word) ?: db.rawQuery("SELECT word FROM forms WHERE form = ?", arrayOf(word)).use { c ->
                    if (c.moveToFirst()) read(c.getString(0)) else null
                } ?: return@use null
                val phrases = db.rawQuery(
                    "SELECT word FROM entries WHERE word LIKE ? ORDER BY rank LIMIT 5", arrayOf("${entry.word} %")
                ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
                entry.copy(phrases = phrases)
            }
        }
    }
    companion object { private val mutex = Mutex() }
}

fun VocabularyEntry.reviewed(remembered: Boolean, now: Long = System.currentTimeMillis()): VocabularyEntry {
    val level = if (remembered) (reviewStatus + 1).coerceAtMost(3) else 0
    val delay = if (!remembered) 10 * 60_000L else when (level) {
        1 -> 86_400_000L
        2 -> 3 * 86_400_000L
        else -> 7 * 86_400_000L
    }
    return copy(reviewStatus = level, dueAt = now + delay)
}
