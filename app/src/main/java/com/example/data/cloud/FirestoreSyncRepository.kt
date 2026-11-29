package com.example.data.cloud

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

sealed interface CloudSyncUiState {
    data object LocalOnly : CloudSyncUiState
    data object Syncing : CloudSyncUiState
    data class Synced(val summary: String, val lastSyncedMs: Long = System.currentTimeMillis()) : CloudSyncUiState
    data class Error(val message: String) : CloudSyncUiState
}

class FirestoreSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{1,128}$")

        fun sanitizeDocId(rawId: String): String {
            val cleaned = rawId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120)
            return if (VALID_ID_REGEX.matches(cleaned)) cleaned else "doc_${UUID.randomUUID().toString().replace("-", "")}"
        }

        fun generateCloudId(prefix: String = "item"): String {
            return "${prefix}_${UUID.randomUUID().toString().replace("-", "")}"
        }
    }

    private fun requireUserId(expectedUid: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        check(uid == expectedUid) { "Signed-in user changed; refusing cross-user Firestore operation." }
        return uid
    }

    private fun validateId(id: String): String {
        require(VALID_ID_REGEX.matches(id)) { "Invalid Firestore document ID: $id" }
        return id
    }

    fun observeUserProfile(userId: String): Flow<CloudUserProfile?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(CloudUserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.GET, path, auth)
                    }
                    throw error
                }
        )
    }

    fun observeStudyNotes(userId: String): Flow<List<CloudStudyNote>> =
        observeUserSubcollection(userId, "transcriptions", CloudStudyNote::class.java)

    fun observeChatMessages(userId: String): Flow<List<CloudChatMessage>> =
        observeUserSubcollection(userId, "chatMessages", CloudChatMessage::class.java)

    fun observeFlashcardMastery(userId: String): Flow<List<CloudFlashcardProgress>> =
        observeUserSubcollection(userId, "flashcardMastery", CloudFlashcardProgress::class.java)

    fun observeQuizScores(userId: String): Flow<List<CloudQuizScore>> =
        observeUserSubcollection(userId, "quizScores", CloudQuizScore::class.java)

    fun observeVoiceMetadata(userId: String): Flow<List<CloudVoiceMetadata>> =
        observeUserSubcollection(userId, "voiceMetadata", CloudVoiceMetadata::class.java)

    private fun <T : Any> observeUserSubcollection(
        userId: String,
        collectionName: String,
        clazz: Class<T>
    ): Flow<List<T>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/$collectionName"
        emitAll(
            db.collection("users").document(uid).collection(collectionName)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(clazz, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path, auth)
                    }
                    throw error
                }
        )
    }

    suspend fun upsertUserProfile(userId: String, profile: CloudUserProfile): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            validateId(uid)
            val docRef = db.collection("users").document(uid)
            val existing = docRef.get().await()
            val payloadModel = profile.copy(userId = uid)
            if (existing.exists()) {
                docRef.update(payloadModel.toUpdateMap()).await()
            } else {
                docRef.set(payloadModel.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path, auth)
            Result.failure(e)
        }
    }

    suspend fun upsertStudyNote(userId: String, noteId: String, note: CloudStudyNote): Result<Unit> {
        val docId = sanitizeDocId(noteId)
        val path = "users/$userId/transcriptions/$docId"
        return try {
            val uid = requireUserId(userId)
            validateId(docId)
            val docRef = db.collection("users").document(uid).collection("transcriptions").document(docId)
            val existing = docRef.get().await()
            val model = note.copy(userId = uid)
            if (existing.exists()) {
                docRef.update(model.toUpdateMap()).await()
            } else {
                docRef.set(model.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path, auth)
            Result.failure(e)
        }
    }

    suspend fun upsertChatMessage(userId: String, messageId: String, msg: CloudChatMessage): Result<Unit> {
        val docId = sanitizeDocId(messageId)
        val path = "users/$userId/chatMessages/$docId"
        return try {
            val uid = requireUserId(userId)
            validateId(docId)
            val docRef = db.collection("users").document(uid).collection("chatMessages").document(docId)
            val existing = docRef.get().await()
            val model = msg.copy(userId = uid)
            if (existing.exists()) {
                docRef.update(model.toUpdateMap()).await()
            } else {
                docRef.set(model.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path, auth)
            Result.failure(e)
        }
    }

    suspend fun upsertFlashcardMastery(userId: String, cardId: Int, mastered: Boolean, clientUpdatedAt: Long): Result<Unit> {
        val docId = "card_$cardId"
        val path = "users/$userId/flashcardMastery/$docId"
        return try {
            val uid = requireUserId(userId)
            validateId(docId)
            val docRef = db.collection("users").document(uid).collection("flashcardMastery").document(docId)
            val existing = docRef.get().await()
            val model = CloudFlashcardProgress(
                userId = uid,
                cardId = cardId.toLong(),
                mastered = mastered,
                clientUpdatedAt = clientUpdatedAt
            )
            if (existing.exists()) {
                docRef.update(model.toUpdateMap()).await()
            } else {
                docRef.set(model.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path, auth)
            Result.failure(e)
        }
    }

    suspend fun upsertQuizScore(userId: String, scoreId: String, score: CloudQuizScore): Result<Unit> {
        val docId = sanitizeDocId(scoreId)
        val path = "users/$userId/quizScores/$docId"
        return try {
            val uid = requireUserId(userId)
            validateId(docId)
            val docRef = db.collection("users").document(uid).collection("quizScores").document(docId)
            val existing = docRef.get().await()
            if (!existing.exists()) {
                docRef.set(score.copy(userId = uid).toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path, auth)
            Result.failure(e)
        }
    }

    suspend fun upsertVoiceMetadata(userId: String, voiceId: String, metadata: CloudVoiceMetadata): Result<Unit> {
        val docId = sanitizeDocId(voiceId)
        val path = "users/$userId/voiceMetadata/$docId"
        return try {
            val uid = requireUserId(userId)
            validateId(docId)
            val docRef = db.collection("users").document(uid).collection("voiceMetadata").document(docId)
            val existing = docRef.get().await()
            val model = metadata.copy(userId = uid)
            if (existing.exists()) {
                docRef.update(model.toUpdateMap()).await()
            } else {
                docRef.set(model.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path, auth)
            Result.failure(e)
        }
    }
}
