package com.example.data.cloud

import com.example.auth.AuthenticatedUser
import com.example.data.WorkspaceRepository
import com.example.data.db.ChatMessage
import com.example.data.db.FlashcardMasteryEntity
import com.example.data.db.QuizScoreEntity
import com.example.data.db.TranscriptionSession
import com.example.data.db.VoiceRecordingEntity
import com.example.utils.KeystoreCryptoManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class SyncedPreferencesSnapshot(
    val darkMode: Boolean,
    val offlineMode: Boolean,
    val localEncryption: Boolean,
    val sourceLang: String,
    val targetLang: String,
    val appVersion: String
)

internal object SyncMergeRules {
    fun noteContentEquals(
        local: TranscriptionSession,
        remote: CloudStudyNote,
        decrypt: (String) -> String
    ): Boolean {
        val localTitle = local.title.trim()
        val remoteTitle = remote.title.trim()
        val localAmharic = decrypt(local.amharicText).trim()
        val localEnglish = decrypt(local.englishTranslation).trim()
        return localTitle.equals(remoteTitle, ignoreCase = true) &&
            localAmharic == remote.amharicText.trim() &&
            localEnglish == remote.englishTranslation.trim()
    }

    fun shouldApplyRemoteNote(local: TranscriptionSession?, remote: CloudStudyNote): Boolean {
        if (local == null) return !remote.deleted
        if (local.cloudId.isEmpty() && local.ownerUid.isEmpty()) return true
        return remote.clientUpdatedAt > local.updatedAt
    }

    fun shouldApplyRemoteFlashcard(local: FlashcardMasteryEntity?, remote: CloudFlashcardProgress): Boolean {
        if (local == null) return true
        return remote.clientUpdatedAt > local.lastUpdated
    }

    fun shouldApplyRemoteVoice(local: VoiceRecordingEntity?, remote: CloudVoiceMetadata): Boolean {
        if (local == null) return !remote.deleted
        if (local.cloudId.isEmpty() && local.ownerUid.isEmpty()) return true
        return remote.clientUpdatedAt > local.updatedAt
    }
}

class CloudSyncCoordinator(
    private val user: AuthenticatedUser,
    private val repository: WorkspaceRepository,
    private val syncRepo: FirestoreSyncRepository,
    private val scope: CoroutineScope,
    private val isLocalEncryptionEnabled: () -> Boolean,
    private val getPreferencesSnapshot: () -> SyncedPreferencesSnapshot,
    private val onApplyRemotePreferences: (CloudUserProfile) -> Unit
) {
    private val _syncState = MutableStateFlow<CloudSyncUiState>(CloudSyncUiState.Syncing)
    val syncState: StateFlow<CloudSyncUiState> = _syncState.asStateFlow()

    private val mergeMutex = Mutex()
    private var syncJob: Job? = null
    @Volatile
    private var stopped = false

    fun start() {
        if (stopped || syncJob?.isActive == true) return
        val uid = user.uid
        _syncState.value = CloudSyncUiState.Syncing

        syncJob = scope.launch(Dispatchers.IO) {
            mergeMutex.withLock {
                repository.clearForeignAccountCache(uid)
            }

            // Launch real-time Firestore snapshot listeners
            launch {
                syncRepo.observeUserProfile(uid)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        _syncState.value = CloudSyncUiState.Error(e.localizedMessage ?: "Profile sync error")
                    }
                    .collect { profile ->
                        if (stopped) return@collect
                        if (profile == null) {
                            pushPreferencesInternal()
                        } else {
                            onApplyRemotePreferences(profile)
                            if (profile.email != user.email || profile.displayName != user.displayName) {
                                pushPreferencesInternal()
                            }
                        }
                        markSynced("Synced as ${user.email.ifBlank { user.displayName }}")
                    }
            }

            launch {
                syncRepo.observeStudyNotes(uid)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        _syncState.value = CloudSyncUiState.Error(e.localizedMessage ?: "Notes sync error")
                    }
                    .collect { remoteNotes ->
                        if (!stopped) {
                            mergeRemoteNotes(remoteNotes)
                            markSynced("Notes synced (${remoteNotes.count { !it.deleted }})")
                        }
                    }
            }

            launch {
                syncRepo.observeChatMessages(uid)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        _syncState.value = CloudSyncUiState.Error(e.localizedMessage ?: "Chat sync error")
                    }
                    .collect { remoteMessages ->
                        if (!stopped) {
                            mergeRemoteChatMessages(remoteMessages)
                        }
                    }
            }

            launch {
                syncRepo.observeFlashcardMastery(uid)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        _syncState.value = CloudSyncUiState.Error(e.localizedMessage ?: "Flashcards sync error")
                    }
                    .collect { remoteCards ->
                        if (!stopped) {
                            mergeRemoteFlashcards(remoteCards)
                        }
                    }
            }

            launch {
                syncRepo.observeQuizScores(uid)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        _syncState.value = CloudSyncUiState.Error(e.localizedMessage ?: "Quiz sync error")
                    }
                    .collect { remoteScores ->
                        if (!stopped) {
                            mergeRemoteQuizScores(remoteScores)
                        }
                    }
            }

            launch {
                syncRepo.observeVoiceMetadata(uid)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        _syncState.value = CloudSyncUiState.Error(e.localizedMessage ?: "Voices sync error")
                    }
                    .collect { remoteVoices ->
                        if (!stopped) {
                            mergeRemoteVoices(remoteVoices)
                        }
                    }
            }

            // Push any existing unsynced local records from before sign-in
            pushPendingLocalData()
        }
    }

    suspend fun stopAndJoin() {
        stopped = true
        val job = syncJob
        syncJob = null
        if (job != null) {
            job.cancelAndJoin()
        }
        _syncState.value = CloudSyncUiState.LocalOnly
    }

    fun syncNow() {
        if (stopped) return
        scope.launch(Dispatchers.IO) {
            _syncState.value = CloudSyncUiState.Syncing
            val prefsRes = pushPreferencesInternal()
            pushPendingLocalData()
            if (prefsRes.isSuccess) {
                markSynced("Synced to ${user.email.ifBlank { user.displayName }}")
            } else {
                _syncState.value = CloudSyncUiState.Error(
                    prefsRes.exceptionOrNull()?.localizedMessage ?: "Manual sync failed"
                )
            }
        }
    }

    private fun markSynced(summary: String) {
        if (!stopped) {
            _syncState.value = CloudSyncUiState.Synced(summary = summary)
        }
    }

    suspend fun pushPendingLocalData() {
        if (stopped) return
        val uid = user.uid

        // Notes
        val localNotes = repository.getAllTranscriptionsOnce()
        localNotes.filter { it.ownerUid != uid || it.cloudId.isBlank() }.forEach { note ->
            val cloudId = note.cloudId.ifBlank { FirestoreSyncRepository.generateCloudId("note") }
            val updated = note.copy(cloudId = cloudId, ownerUid = uid)
            repository.saveTranscription(updated)
            pushNote(updated)
        }

        // Chat
        val localChat = repository.getAllChatMessagesOnce()
        localChat.filter { it.ownerUid != uid || it.cloudId.isBlank() }.forEach { msg ->
            val cloudId = msg.cloudId.ifBlank { FirestoreSyncRepository.generateCloudId("chat") }
            val updated = msg.copy(cloudId = cloudId, ownerUid = uid)
            repository.insertRawChatMessage(updated)
            pushChatMessage(updated)
        }

        // Flashcards
        val localCards = repository.getAllFlashcardMasteryOnce()
        localCards.filter { it.ownerUid != uid }.forEach { card ->
            val updated = card.copy(ownerUid = uid)
            repository.setFlashcardMasteryEntity(updated)
            pushFlashcard(updated)
        }

        // Quiz Scores
        val localScores = repository.getAllQuizScoresOnce()
        localScores.filter { it.ownerUid != uid || it.cloudId.isBlank() }.forEach { score ->
            val cloudId = score.cloudId.ifBlank { FirestoreSyncRepository.generateCloudId("quiz") }
            val updated = score.copy(cloudId = cloudId, ownerUid = uid)
            repository.insertRawQuizScore(updated)
            pushQuizScore(updated)
        }

        // Voices
        val localVoices = repository.getAllVoiceRecordingsOnce()
        localVoices.filter { !it.filePath.startsWith("cloud://") && (it.ownerUid != uid || it.cloudId.isBlank()) }
            .forEach { voice ->
                val cloudId = voice.cloudId.ifBlank { FirestoreSyncRepository.generateCloudId("voice") }
                val updated = voice.copy(cloudId = cloudId, ownerUid = uid)
                repository.saveVoiceRecording(updated)
                pushVoiceMetadata(updated)
            }
    }

    private suspend fun mergeRemoteNotes(remoteNotes: List<CloudStudyNote>) = mergeMutex.withLock {
        val uid = user.uid
        val localNotes = repository.getAllTranscriptionsOnce()
        remoteNotes.forEach { remote ->
            if (remote.id.isBlank()) return@forEach
            val byCloudId = localNotes.firstOrNull { it.cloudId == remote.id }
            val byContent = if (byCloudId == null) {
                localNotes.firstOrNull { local ->
                    local.cloudId.isBlank() &&
                        local.ownerUid.isBlank() &&
                        SyncMergeRules.noteContentEquals(local, remote, KeystoreCryptoManager::decrypt)
                }
            } else null
            val existing = byCloudId ?: byContent

            if (remote.deleted) {
                if (existing != null && !existing.isDeleted && existing.updatedAt <= remote.clientUpdatedAt) {
                    repository.saveTranscription(
                        existing.copy(
                            cloudId = remote.id,
                            ownerUid = uid,
                            updatedAt = remote.clientUpdatedAt,
                            isDeleted = true
                        )
                    )
                }
            } else if (existing == null) {
                val encAmharic = if (isLocalEncryptionEnabled()) KeystoreCryptoManager.encrypt(remote.amharicText) else remote.amharicText
                val encEnglish = if (isLocalEncryptionEnabled()) KeystoreCryptoManager.encrypt(remote.englishTranslation) else remote.englishTranslation
                repository.saveTranscription(
                    TranscriptionSession(
                        title = remote.title.ifBlank { "Synced Note" },
                        amharicText = encAmharic,
                        englishTranslation = encEnglish,
                        durationSeconds = remote.durationSeconds.toInt(),
                        filePath = remote.voiceClipName,
                        timestamp = remote.clientTimestamp.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        cloudId = remote.id,
                        ownerUid = uid,
                        updatedAt = remote.clientUpdatedAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        isDeleted = false
                    )
                )
            } else if (SyncMergeRules.shouldApplyRemoteNote(existing, remote)) {
                val encAmharic = if (isLocalEncryptionEnabled()) KeystoreCryptoManager.encrypt(remote.amharicText) else remote.amharicText
                val encEnglish = if (isLocalEncryptionEnabled()) KeystoreCryptoManager.encrypt(remote.englishTranslation) else remote.englishTranslation
                repository.saveTranscription(
                    existing.copy(
                        title = remote.title.ifBlank { existing.title },
                        amharicText = encAmharic,
                        englishTranslation = encEnglish,
                        durationSeconds = remote.durationSeconds.toInt(),
                        cloudId = remote.id,
                        ownerUid = uid,
                        updatedAt = remote.clientUpdatedAt.coerceAtLeast(existing.updatedAt),
                        isDeleted = false
                    )
                )
            }
        }
    }

    private suspend fun mergeRemoteChatMessages(remoteMessages: List<CloudChatMessage>) = mergeMutex.withLock {
        val uid = user.uid
        val localMessages = repository.getAllChatMessagesOnce()
        remoteMessages.forEach { remote ->
            if (remote.id.isBlank()) return@forEach
            val existing = localMessages.firstOrNull { it.cloudId == remote.id }
                ?: localMessages.firstOrNull {
                    it.cloudId.isBlank() &&
                        it.ownerUid.isBlank() &&
                        it.role == remote.role &&
                        it.text.trim() == remote.text.trim() &&
                        kotlin.math.abs(it.timestamp - remote.clientTimestamp) < 5000L
                }
            if (remote.deleted) {
                if (existing != null && !existing.isDeleted) {
                    repository.insertRawChatMessage(
                        existing.copy(cloudId = remote.id, ownerUid = uid, isDeleted = true)
                    )
                }
            } else if (existing == null) {
                repository.insertRawChatMessage(
                    ChatMessage(
                        role = remote.role,
                        text = remote.text,
                        timestamp = remote.clientTimestamp.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        cloudId = remote.id,
                        ownerUid = uid,
                        isDeleted = false
                    )
                )
            } else if (existing.cloudId.isBlank() || existing.isDeleted != remote.deleted) {
                repository.insertRawChatMessage(
                    existing.copy(cloudId = remote.id, ownerUid = uid, isDeleted = false)
                )
            }
        }
    }

    private suspend fun mergeRemoteFlashcards(remoteCards: List<CloudFlashcardProgress>) = mergeMutex.withLock {
        val uid = user.uid
        val localCards = repository.getAllFlashcardMasteryOnce()
        remoteCards.forEach { remote ->
            val cardId = remote.cardId.toInt()
            val local = localCards.firstOrNull { it.cardId == cardId }
            if (SyncMergeRules.shouldApplyRemoteFlashcard(local, remote)) {
                repository.setFlashcardMasteryEntity(
                    FlashcardMasteryEntity(
                        cardId = cardId,
                        isMastered = remote.mastered,
                        lastUpdated = remote.clientUpdatedAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        ownerUid = uid
                    )
                )
            }
        }
    }

    private suspend fun mergeRemoteQuizScores(remoteScores: List<CloudQuizScore>) = mergeMutex.withLock {
        val uid = user.uid
        val localScores = repository.getAllQuizScoresOnce()
        remoteScores.forEach { remote ->
            if (remote.id.isBlank()) return@forEach
            val existing = localScores.firstOrNull { it.cloudId == remote.id }
                ?: localScores.firstOrNull {
                    it.cloudId.isBlank() &&
                        it.ownerUid.isBlank() &&
                        it.score == remote.score.toInt() &&
                        it.totalQuestions == remote.totalQuestions.toInt() &&
                        kotlin.math.abs(it.timestamp - remote.clientTimestamp) < 5000L
                }
            if (existing == null) {
                repository.insertRawQuizScore(
                    QuizScoreEntity(
                        score = remote.score.toInt(),
                        totalQuestions = remote.totalQuestions.toInt(),
                        percentage = remote.percentage.toInt(),
                        timestamp = remote.clientTimestamp.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        cloudId = remote.id,
                        ownerUid = uid
                    )
                )
            } else if (existing.cloudId.isBlank()) {
                repository.insertRawQuizScore(existing.copy(cloudId = remote.id, ownerUid = uid))
            }
        }
    }

    private suspend fun mergeRemoteVoices(remoteVoices: List<CloudVoiceMetadata>) = mergeMutex.withLock {
        val uid = user.uid
        val localVoices = repository.getAllVoiceRecordingsOnce()
        remoteVoices.forEach { remote ->
            if (remote.id.isBlank()) return@forEach
            val existing = localVoices.firstOrNull { it.cloudId == remote.id }
                ?: localVoices.firstOrNull { local ->
                    local.cloudId.isBlank() &&
                        local.ownerUid.isBlank() &&
                        File(local.filePath).name == remote.fileName
                }

            if (remote.deleted) {
                if (existing != null && !existing.isDeleted && existing.updatedAt <= remote.clientUpdatedAt) {
                    repository.saveVoiceRecording(
                        existing.copy(
                            cloudId = remote.id,
                            ownerUid = uid,
                            updatedAt = remote.clientUpdatedAt,
                            isDeleted = true
                        )
                    )
                    if (!existing.filePath.startsWith("cloud://")) {
                        runCatching { File(existing.filePath).takeIf { it.exists() }?.delete() }
                    }
                }
            } else if (existing == null) {
                val safeFileName = remote.fileName.ifBlank { "${remote.id}.mp4" }
                repository.saveVoiceRecording(
                    VoiceRecordingEntity(
                        name = remote.name.ifBlank { "Synced Voice Clip" },
                        filePath = "cloud://$safeFileName",
                        durationSeconds = remote.durationSeconds.toInt(),
                        sizeBytes = remote.sizeBytes,
                        createdAt = remote.clientCreatedAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        cloudId = remote.id,
                        ownerUid = uid,
                        updatedAt = remote.clientUpdatedAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        isDeleted = false
                    )
                )
            } else if (SyncMergeRules.shouldApplyRemoteVoice(existing, remote)) {
                repository.saveVoiceRecording(
                    existing.copy(
                        name = remote.name.ifBlank { existing.name },
                        durationSeconds = remote.durationSeconds.toInt(),
                        sizeBytes = remote.sizeBytes.takeIf { it > 0L } ?: existing.sizeBytes,
                        cloudId = remote.id,
                        ownerUid = uid,
                        updatedAt = remote.clientUpdatedAt.coerceAtLeast(existing.updatedAt),
                        isDeleted = false
                    )
                )
            }
        }
    }

    fun pushPreferences() {
        if (stopped) return
        scope.launch(Dispatchers.IO) {
            pushPreferencesInternal()
        }
    }

    private suspend fun pushPreferencesInternal(): Result<Unit> {
        if (stopped) return Result.success(Unit)
        val snap = getPreferencesSnapshot()
        val profile = CloudUserProfile(
            id = user.uid,
            userId = user.uid,
            email = user.email,
            displayName = user.displayName,
            darkMode = snap.darkMode,
            offlineMode = snap.offlineMode,
            localEncryption = snap.localEncryption,
            sourceLang = snap.sourceLang,
            targetLang = snap.targetLang,
            appVersion = snap.appVersion
        )
        return syncRepo.upsertUserProfile(user.uid, profile)
    }

    fun pushNoteAsync(session: TranscriptionSession) {
        if (stopped) return
        scope.launch(Dispatchers.IO) { pushNote(session) }
    }

    suspend fun pushNote(session: TranscriptionSession) {
        if (stopped) return
        val noteId = session.cloudId.ifBlank { return }
        val plainAmharic = KeystoreCryptoManager.decrypt(session.amharicText)
        val plainEnglish = KeystoreCryptoManager.decrypt(session.englishTranslation)
        val cloudModel = CloudStudyNote(
            id = noteId,
            userId = user.uid,
            title = session.title,
            amharicText = plainAmharic,
            englishTranslation = plainEnglish,
            durationSeconds = session.durationSeconds.toLong(),
            voiceClipName = session.filePath?.let { File(it).name },
            clientTimestamp = session.timestamp,
            clientUpdatedAt = session.updatedAt,
            deleted = session.isDeleted
        )
        syncRepo.upsertStudyNote(user.uid, noteId, cloudModel)
    }

    fun pushChatMessageAsync(msg: ChatMessage) {
        if (stopped) return
        scope.launch(Dispatchers.IO) { pushChatMessage(msg) }
    }

    suspend fun pushChatMessage(msg: ChatMessage) {
        if (stopped) return
        val msgId = msg.cloudId.ifBlank { return }
        val cloudModel = CloudChatMessage(
            id = msgId,
            userId = user.uid,
            role = msg.role,
            text = msg.text,
            clientTimestamp = msg.timestamp,
            deleted = msg.isDeleted
        )
        syncRepo.upsertChatMessage(user.uid, msgId, cloudModel)
    }

    suspend fun pushClearAllChatMessages(messages: List<ChatMessage>) {
        if (stopped) return
        messages.forEach { msg ->
            if (msg.cloudId.isNotBlank()) {
                pushChatMessage(msg.copy(isDeleted = true))
            }
        }
    }

    fun pushFlashcardAsync(entity: FlashcardMasteryEntity) {
        if (stopped) return
        scope.launch(Dispatchers.IO) { pushFlashcard(entity) }
    }

    suspend fun pushFlashcard(entity: FlashcardMasteryEntity) {
        if (stopped) return
        syncRepo.upsertFlashcardMastery(
            userId = user.uid,
            cardId = entity.cardId,
            mastered = entity.isMastered,
            clientUpdatedAt = entity.lastUpdated
        )
    }

    fun pushQuizScoreAsync(score: QuizScoreEntity) {
        if (stopped) return
        scope.launch(Dispatchers.IO) { pushQuizScore(score) }
    }

    suspend fun pushQuizScore(score: QuizScoreEntity) {
        if (stopped) return
        val scoreId = score.cloudId.ifBlank { return }
        val cloudModel = CloudQuizScore(
            id = scoreId,
            userId = user.uid,
            score = score.score.toLong(),
            totalQuestions = score.totalQuestions.toLong(),
            percentage = score.percentage.toLong(),
            clientTimestamp = score.timestamp
        )
        syncRepo.upsertQuizScore(user.uid, scoreId, cloudModel)
    }

    fun pushVoiceMetadataAsync(voice: VoiceRecordingEntity) {
        if (stopped) return
        scope.launch(Dispatchers.IO) { pushVoiceMetadata(voice) }
    }

    suspend fun pushVoiceMetadata(voice: VoiceRecordingEntity) {
        if (stopped) return
        val voiceId = voice.cloudId.ifBlank { return }
        val fileName = if (voice.filePath.startsWith("cloud://")) {
            voice.filePath.removePrefix("cloud://")
        } else {
            File(voice.filePath).name
        }
        val cloudModel = CloudVoiceMetadata(
            id = voiceId,
            userId = user.uid,
            name = voice.name,
            fileName = fileName,
            durationSeconds = voice.durationSeconds.toLong(),
            sizeBytes = voice.sizeBytes,
            clientCreatedAt = voice.createdAt,
            clientUpdatedAt = voice.updatedAt,
            deleted = voice.isDeleted
        )
        syncRepo.upsertVoiceMetadata(user.uid, voiceId, cloudModel)
    }
}
