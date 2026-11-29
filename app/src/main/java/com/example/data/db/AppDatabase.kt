package com.example.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "transcriptions")
data class TranscriptionSession(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val title: String,
    val amharicText: String,
    val englishTranslation: String,
    val durationSeconds: Int,
    val filePath: String?,
    val timestamp: Long = System.currentTimeMillis(),
    val cloudId: String = "",
    val ownerUid: String = "",
    val updatedAt: Long = timestamp,
    val isDeleted: Boolean = false
)

@Entity(tableName = "chat_messages")
data class ChatMessage(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val role: String, // "user" or "model"
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val cloudId: String = "",
    val ownerUid: String = "",
    val isDeleted: Boolean = false
)

@Entity(tableName = "flashcard_mastery")
data class FlashcardMasteryEntity(
    @PrimaryKey val cardId: Int,
    val isMastered: Boolean,
    val lastUpdated: Long = System.currentTimeMillis(),
    val ownerUid: String = ""
)

@Entity(tableName = "quiz_scores")
data class QuizScoreEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val score: Int,
    val totalQuestions: Int,
    val percentage: Int = if (totalQuestions > 0) (score * 100) / totalQuestions else 0,
    val timestamp: Long = System.currentTimeMillis(),
    val cloudId: String = "",
    val ownerUid: String = ""
)

@Entity(tableName = "voice_recordings")
data class VoiceRecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val filePath: String,
    val durationSeconds: Int,
    val sizeBytes: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val cloudId: String = "",
    val ownerUid: String = "",
    val updatedAt: Long = createdAt,
    val isDeleted: Boolean = false
)

@Dao
interface WorkspaceDao {
    @Query("SELECT * FROM transcriptions WHERE isDeleted = 0 ORDER BY timestamp DESC")
    fun getAllTranscriptions(): Flow<List<TranscriptionSession>>

    @Query("SELECT * FROM transcriptions")
    suspend fun getAllTranscriptionsOnce(): List<TranscriptionSession>

    @Query("SELECT * FROM transcriptions WHERE id = :id LIMIT 1")
    suspend fun getTranscriptionById(id: Int): TranscriptionSession?

    @Query("SELECT * FROM transcriptions WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getTranscriptionByCloudId(cloudId: String): TranscriptionSession?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTranscription(session: TranscriptionSession): Long

    @Query("DELETE FROM transcriptions WHERE id = :id")
    suspend fun deleteTranscriptionById(id: Int)

    @Query("UPDATE transcriptions SET isDeleted = 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun softDeleteTranscriptionById(id: Int, updatedAt: Long)

    @Query("SELECT * FROM chat_messages WHERE isDeleted = 0 ORDER BY timestamp ASC")
    fun getAllChatMessages(): Flow<List<ChatMessage>>

    @Query("SELECT * FROM chat_messages")
    suspend fun getAllChatMessagesOnce(): List<ChatMessage>

    @Query("SELECT * FROM chat_messages WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getChatMessageByCloudId(cloudId: String): ChatMessage?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChatMessage(message: ChatMessage)

    @Query("DELETE FROM chat_messages")
    suspend fun clearChatHistory()

    @Query("UPDATE chat_messages SET isDeleted = 1")
    suspend fun softDeleteAllChatMessages()

    // Flashcard mastery persistence
    @Query("SELECT * FROM flashcard_mastery")
    fun getAllFlashcardMastery(): Flow<List<FlashcardMasteryEntity>>

    @Query("SELECT * FROM flashcard_mastery")
    suspend fun getAllFlashcardMasteryOnce(): List<FlashcardMasteryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setFlashcardMastery(mastery: FlashcardMasteryEntity)

    @Query("DELETE FROM flashcard_mastery WHERE ownerUid != '' AND ownerUid != :uid")
    suspend fun deleteForeignFlashcards(uid: String)

    // Quiz scores persistence
    @Query("SELECT * FROM quiz_scores ORDER BY timestamp DESC")
    fun getAllQuizScores(): Flow<List<QuizScoreEntity>>

    @Query("SELECT * FROM quiz_scores")
    suspend fun getAllQuizScoresOnce(): List<QuizScoreEntity>

    @Query("SELECT * FROM quiz_scores WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getQuizScoreByCloudId(cloudId: String): QuizScoreEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQuizScore(score: QuizScoreEntity): Long

    @Query("SELECT * FROM quiz_scores ORDER BY timestamp DESC LIMIT 1")
    fun getLatestQuizScore(): Flow<QuizScoreEntity?>

    @Query("SELECT MAX(score) FROM quiz_scores")
    fun getBestQuizScore(): Flow<Int?>

    // Saved voice recordings library persistence
    @Query("SELECT * FROM voice_recordings WHERE isDeleted = 0 ORDER BY createdAt DESC")
    fun getAllVoiceRecordings(): Flow<List<VoiceRecordingEntity>>

    @Query("SELECT * FROM voice_recordings")
    suspend fun getAllVoiceRecordingsOnce(): List<VoiceRecordingEntity>

    @Query("SELECT * FROM voice_recordings WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getVoiceRecordingByCloudId(cloudId: String): VoiceRecordingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVoiceRecording(recording: VoiceRecordingEntity): Long

    @Query("UPDATE voice_recordings SET name = :newName, updatedAt = :updatedAt WHERE id = :id")
    suspend fun renameVoiceRecording(id: Int, newName: String, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM voice_recordings WHERE id = :id")
    suspend fun deleteVoiceRecordingById(id: Int)

    @Query("UPDATE voice_recordings SET isDeleted = 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun softDeleteVoiceRecordingById(id: Int, updatedAt: Long)

    @Query("DELETE FROM voice_recordings WHERE filePath = :filePath")
    suspend fun deleteVoiceRecordingByPath(filePath: String)

    @Query("UPDATE voice_recordings SET isDeleted = 1, updatedAt = :updatedAt WHERE filePath = :filePath")
    suspend fun softDeleteVoiceRecordingByPath(filePath: String, updatedAt: Long)

    @Query("SELECT * FROM voice_recordings WHERE filePath = :filePath AND isDeleted = 0 LIMIT 1")
    suspend fun getVoiceRecordingByPath(filePath: String): VoiceRecordingEntity?

    // Isolation cleanup when switching authenticated Google accounts on the same device
    @Query("DELETE FROM transcriptions WHERE ownerUid != '' AND ownerUid != :uid")
    suspend fun deleteForeignTranscriptions(uid: String)

    @Query("DELETE FROM chat_messages WHERE ownerUid != '' AND ownerUid != :uid")
    suspend fun deleteForeignChatMessages(uid: String)

    @Query("DELETE FROM quiz_scores WHERE ownerUid != '' AND ownerUid != :uid")
    suspend fun deleteForeignQuizScores(uid: String)

    @Query("DELETE FROM voice_recordings WHERE ownerUid != '' AND ownerUid != :uid")
    suspend fun deleteForeignVoiceRecordings(uid: String)
}

@Database(
    entities = [
        TranscriptionSession::class,
        ChatMessage::class,
        FlashcardMasteryEntity::class,
        QuizScoreEntity::class,
        VoiceRecordingEntity::class
    ],
    version = 4,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun workspaceDao(): WorkspaceDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `flashcard_mastery` (
                        `cardId` INTEGER NOT NULL,
                        `isMastered` INTEGER NOT NULL,
                        `lastUpdated` INTEGER NOT NULL,
                        PRIMARY KEY(`cardId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `quiz_scores` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `score` INTEGER NOT NULL,
                        `totalQuestions` INTEGER NOT NULL,
                        `percentage` INTEGER NOT NULL,
                        `timestamp` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `voice_recordings` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `filePath` TEXT NOT NULL,
                        `durationSeconds` INTEGER NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `transcriptions` ADD COLUMN `cloudId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `transcriptions` ADD COLUMN `ownerUid` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `transcriptions` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `transcriptions` ADD COLUMN `isDeleted` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `transcriptions` SET `updatedAt` = `timestamp` WHERE `updatedAt` = 0")

                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `cloudId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `ownerUid` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `isDeleted` INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE `flashcard_mastery` ADD COLUMN `ownerUid` TEXT NOT NULL DEFAULT ''")

                db.execSQL("ALTER TABLE `quiz_scores` ADD COLUMN `cloudId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `quiz_scores` ADD COLUMN `ownerUid` TEXT NOT NULL DEFAULT ''")

                db.execSQL("ALTER TABLE `voice_recordings` ADD COLUMN `cloudId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `voice_recordings` ADD COLUMN `ownerUid` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `voice_recordings` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `voice_recordings` ADD COLUMN `isDeleted` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `voice_recordings` SET `updatedAt` = `createdAt` WHERE `updatedAt` = 0")
            }
        }
    }
}
