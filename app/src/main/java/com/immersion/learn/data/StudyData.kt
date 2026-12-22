package com.immersion.learn.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "vocabulary")
data class VocabularyEntry(
    @PrimaryKey val word: String,
    val phonetic: String = "",
    val partOfSpeech: String = "",
    val definition: String = "",
    val englishDefinition: String = "",
    val example: String = "",
    val sourceSentence: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface VocabularyDao {
    @Query("SELECT * FROM vocabulary ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<VocabularyEntry>>

    @Query("SELECT * FROM vocabulary WHERE word = :word LIMIT 1")
    suspend fun find(word: String): VocabularyEntry?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: VocabularyEntry)

    @Query("DELETE FROM vocabulary WHERE word = :word")
    suspend fun delete(word: String)

    @Query("SELECT COUNT(*) FROM vocabulary")
    suspend fun count(): Int
}

@Database(entities = [VocabularyEntry::class], version = 1, exportSchema = false)
abstract class StudyDatabase : RoomDatabase() {
    abstract fun vocabularyDao(): VocabularyDao

    companion object {
        @Volatile
        private var instance: StudyDatabase? = null

        fun get(context: Context): StudyDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                StudyDatabase::class.java,
                "study_v2.db"
            ).build().also { instance = it }
        }
    }
}