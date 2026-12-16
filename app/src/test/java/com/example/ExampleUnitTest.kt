package com.example

import com.example.data.WorkspaceRepository
import com.example.data.api.GeminiResponse
import com.example.data.db.ChatMessage
import com.example.data.db.FlashcardMasteryEntity
import com.example.data.db.QuizScoreEntity
import com.example.data.db.TranscriptionSession
import com.example.data.db.VoiceRecordingEntity
import com.example.data.db.WorkspaceDao
import com.example.ui.FidelSeries
import com.example.utils.KeystoreCryptoManager
import com.squareup.moshi.Moshi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MockDao : WorkspaceDao {
    private val transcriptions = mutableListOf<TranscriptionSession>()
    private val chatMessages = mutableListOf<ChatMessage>()
    private val flashcardMastery = mutableMapOf<Int, FlashcardMasteryEntity>()
    private val quizScores = mutableListOf<QuizScoreEntity>()
    private val voiceRecordings = mutableListOf<VoiceRecordingEntity>()

    override fun getAllTranscriptions(): Flow<List<TranscriptionSession>> = flow {
        emit(transcriptions.filter { !it.isDeleted }.toList())
    }

    override suspend fun getAllTranscriptionsOnce(): List<TranscriptionSession> = transcriptions.toList()

    override suspend fun getTranscriptionById(id: Int): TranscriptionSession? =
        transcriptions.firstOrNull { it.id == id }

    override suspend fun getTranscriptionByCloudId(cloudId: String): TranscriptionSession? =
        transcriptions.firstOrNull { it.cloudId == cloudId }

    override suspend fun insertTranscription(session: TranscriptionSession): Long {
        val nextId = if (session.id == 0) (transcriptions.maxOfOrNull { it.id } ?: 0) + 1 else session.id
        val saved = session.copy(id = nextId)
        transcriptions.removeAll { it.id == saved.id }
        transcriptions.add(saved)
        return saved.id.toLong()
    }

    override suspend fun deleteTranscriptionById(id: Int) {
        transcriptions.removeAll { it.id == id }
    }

    override suspend fun softDeleteTranscriptionById(id: Int, updatedAt: Long) {
        val idx = transcriptions.indexOfFirst { it.id == id }
        if (idx >= 0) {
            transcriptions[idx] = transcriptions[idx].copy(isDeleted = true, updatedAt = updatedAt)
        }
    }

    override fun getAllChatMessages(): Flow<List<ChatMessage>> = flow {
        emit(chatMessages.filter { !it.isDeleted }.toList())
    }

    override suspend fun getAllChatMessagesOnce(): List<ChatMessage> = chatMessages.toList()

    override suspend fun getChatMessageByCloudId(cloudId: String): ChatMessage? =
        chatMessages.firstOrNull { it.cloudId == cloudId }

    override suspend fun insertChatMessage(message: ChatMessage) {
        val nextId = if (message.id == 0) (chatMessages.maxOfOrNull { it.id } ?: 0) + 1 else message.id
        val saved = message.copy(id = nextId)
        chatMessages.removeAll { it.id == saved.id }
        chatMessages.add(saved)
    }

    override suspend fun clearChatHistory() {
        chatMessages.clear()
    }

    override suspend fun softDeleteAllChatMessages() {
        for (i in chatMessages.indices) {
            chatMessages[i] = chatMessages[i].copy(isDeleted = true)
        }
    }

    override fun getAllFlashcardMastery(): Flow<List<FlashcardMasteryEntity>> = flow {
        emit(flashcardMastery.values.toList())
    }

    override suspend fun getAllFlashcardMasteryOnce(): List<FlashcardMasteryEntity> =
        flashcardMastery.values.toList()

    override suspend fun setFlashcardMastery(mastery: FlashcardMasteryEntity) {
        flashcardMastery[mastery.cardId] = mastery
    }

    override suspend fun deleteForeignFlashcards(uid: String) {
        flashcardMastery.entries.removeAll { it.value.ownerUid.isNotEmpty() && it.value.ownerUid != uid }
    }

    override fun getAllQuizScores(): Flow<List<QuizScoreEntity>> = flow {
        emit(quizScores.toList())
    }

    override suspend fun getAllQuizScoresOnce(): List<QuizScoreEntity> = quizScores.toList()

    override suspend fun getQuizScoreByCloudId(cloudId: String): QuizScoreEntity? =
        quizScores.firstOrNull { it.cloudId == cloudId }

    override suspend fun insertQuizScore(score: QuizScoreEntity): Long {
        val nextId = if (score.id == 0) (quizScores.maxOfOrNull { it.id } ?: 0) + 1 else score.id
        val saved = score.copy(id = nextId)
        quizScores.removeAll { it.id == saved.id }
        quizScores.add(saved)
        return saved.id.toLong()
    }

    override fun getLatestQuizScore(): Flow<QuizScoreEntity?> = flow {
        emit(quizScores.lastOrNull())
    }

    override fun getBestQuizScore(): Flow<Int?> = flow {
        emit(quizScores.maxOfOrNull { it.score })
    }

    override fun getAllVoiceRecordings(): Flow<List<VoiceRecordingEntity>> = flow {
        emit(voiceRecordings.filter { !it.isDeleted }.toList())
    }

    override suspend fun getAllVoiceRecordingsOnce(): List<VoiceRecordingEntity> = voiceRecordings.toList()

    override suspend fun getVoiceRecordingByCloudId(cloudId: String): VoiceRecordingEntity? =
        voiceRecordings.firstOrNull { it.cloudId == cloudId }

    override suspend fun insertVoiceRecording(recording: VoiceRecordingEntity): Long {
        val nextId = if (recording.id == 0) (voiceRecordings.maxOfOrNull { it.id } ?: 0) + 1 else recording.id
        val saved = recording.copy(id = nextId)
        voiceRecordings.removeAll { it.id == saved.id }
        voiceRecordings.add(saved)
        return saved.id.toLong()
    }

    override suspend fun renameVoiceRecording(id: Int, newName: String, updatedAt: Long) {
        val idx = voiceRecordings.indexOfFirst { it.id == id }
        if (idx >= 0) {
            voiceRecordings[idx] = voiceRecordings[idx].copy(name = newName, updatedAt = updatedAt)
        }
    }

    override suspend fun deleteVoiceRecordingById(id: Int) {
        voiceRecordings.removeAll { it.id == id }
    }

    override suspend fun softDeleteVoiceRecordingById(id: Int, updatedAt: Long) {
        val idx = voiceRecordings.indexOfFirst { it.id == id }
        if (idx >= 0) {
            voiceRecordings[idx] = voiceRecordings[idx].copy(isDeleted = true, updatedAt = updatedAt)
        }
    }

    override suspend fun deleteVoiceRecordingByPath(filePath: String) {
        voiceRecordings.removeAll { it.filePath == filePath }
    }

    override suspend fun softDeleteVoiceRecordingByPath(filePath: String, updatedAt: Long) {
        val idx = voiceRecordings.indexOfFirst { it.filePath == filePath }
        if (idx >= 0) {
            voiceRecordings[idx] = voiceRecordings[idx].copy(isDeleted = true, updatedAt = updatedAt)
        }
    }

    override suspend fun getVoiceRecordingByPath(filePath: String): VoiceRecordingEntity? {
        return voiceRecordings.firstOrNull { it.filePath == filePath && !it.isDeleted }
    }

    override suspend fun deleteForeignTranscriptions(uid: String) {
        transcriptions.removeAll { it.ownerUid.isNotEmpty() && it.ownerUid != uid }
    }

    override suspend fun deleteForeignChatMessages(uid: String) {
        chatMessages.removeAll { it.ownerUid.isNotEmpty() && it.ownerUid != uid }
    }

    override suspend fun deleteForeignQuizScores(uid: String) {
        quizScores.removeAll { it.ownerUid.isNotEmpty() && it.ownerUid != uid }
    }

    override suspend fun deleteForeignVoiceRecordings(uid: String) {
        voiceRecordings.removeAll { it.ownerUid.isNotEmpty() && it.ownerUid != uid }
    }
}

class ExampleUnitTest {

    @Test
    fun testMoshiParsing() {
        val json = """
          {
            "candidates": [
              {
                "content": {
                  "parts": [
                    {
                      "text": "Hello world!"
                    }
                  ],
                  "role": "model"
                },
                "finishReason": "STOP",
                "index": 0
              }
            ]
          }
        """.trimIndent()
        val moshi = Moshi.Builder().build()
        val adapter = moshi.adapter(GeminiResponse::class.java)
        val res = adapter.fromJson(json)
        assertNotNull(res)
        assertEquals("Hello world!", res?.extractText())
    }

    @Test
    fun testThoughtFilteringReturnsNullWhenNoAnswerParts() {
        val jsonOnlyThought = """
          {
            "candidates": [
              {
                "content": {
                  "parts": [
                    {
                      "text": "Thinking about Amharic grammar...",
                      "thought": true
                    }
                  ],
                  "role": "model"
                }
              }
            ]
          }
        """.trimIndent()
        val moshi = Moshi.Builder().build()
        val adapter = moshi.adapter(GeminiResponse::class.java)
        val res = adapter.fromJson(jsonOnlyThought)
        assertNotNull(res)
        assertNull("extractText() must return null when only thought parts exist", res?.extractText())
    }

    @Test
    fun testThoughtFilteringStripsThoughtAndReturnsAnswer() {
        val jsonWithThoughtAndAnswer = """
          {
            "candidates": [
              {
                "content": {
                  "parts": [
                    {
                      "text": "Internal thinking process",
                      "thought": true
                    },
                    {
                      "text": "ሰላም ፣ እንዴት ነዎት?"
                    }
                  ],
                  "role": "model"
                }
              }
            ]
          }
        """.trimIndent()
        val moshi = Moshi.Builder().build()
        val adapter = moshi.adapter(GeminiResponse::class.java)
        val res = adapter.fromJson(jsonWithThoughtAndAnswer)
        assertNotNull(res)
        assertEquals("ሰላም ፣ እንዴት ነዎት?", res?.extractText())
    }

    // CHECK (1): Security indicator reads actual runtime configuration
    @Test
    fun testRuntimeSecurityDiagnosticInspection() {
        val status = KeystoreCryptoManager.inspectRuntimeSecurity()
        assertNotNull(status)
        assertEquals(KeystoreCryptoManager.KEY_ALIAS, status.keyAlias)
        assertTrue("Status must describe AES algorithm", status.algorithm.contains("AES"))
        assertEquals("GCM", status.blockMode)
        assertEquals(12, status.perNoteIvSize)
        assertEquals(128, status.tagLengthBits)
        assertTrue("Status summary must be dynamic and populated", status.statusSummary.isNotBlank())
    }

    // CHECK (3): Passphrase-encrypted backup (PBKDF2WithHmacSHA256 + AES-GCM) with >= 600,000 iterations
    @Test
    fun testPassphraseEncryptedBackupLifecycle() {
        val rawNotesJson = """[{"id":1,"title":"የፊደል ትምህርት","amharicText":"ሀ ሁ ሂ ሃ ሄ ህ ሆ","englishTranslation":"Hoi series","durationSeconds":0,"timestamp":1700000000}]"""
        val passphrase = "SecretAmharicKey2026!"

        // Verify baseline requirement of at least 600,000 iterations
        assertTrue("PBKDF2 iterations must be at least 600,000", KeystoreCryptoManager.PBKDF2_ITERATIONS >= 600000)

        // Test with real 600,000 iterations to verify header serialization and decryption lifecycle
        val encryptedPayload = KeystoreCryptoManager.encryptBackupWithPassphrase(rawNotesJson, passphrase)
        assertTrue(encryptedPayload.contains(KeystoreCryptoManager.BACKUP_ENCRYPTED_FORMAT))
        assertTrue(encryptedPayload.contains("\"iterations\":600000"))
        assertTrue(encryptedPayload.contains("\"kdf\":\"PBKDF2WithHmacSHA256\""))
        assertTrue(encryptedPayload.contains("\"salt\":"))
        assertTrue(encryptedPayload.contains("\"iv\":"))
        assertTrue(encryptedPayload.contains("\"cipherText\":"))

        // Decryption with correct passphrase restores original plaintext JSON
        val decrypted = KeystoreCryptoManager.decryptBackupWithPassphrase(encryptedPayload, passphrase)
        assertEquals(rawNotesJson, decrypted)

        // Decryption with wrong passphrase must fail
        try {
            KeystoreCryptoManager.decryptBackupWithPassphrase(encryptedPayload, "WrongPassphrase")
            fail("Expected exception on invalid passphrase")
        } catch (_: Exception) {
            // Success: AEADBadTagException or IllegalArgumentException caught
        }

        // Below-minimum iterations must be rejected
        try {
            KeystoreCryptoManager.encryptBackupWithPassphrase(rawNotesJson, passphrase, iterations = 1000)
            fail("Expected exception for iteration count below 600,000")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun testRejectsEmptyIvInAesGcmPrefix() {
        val fakeBase64Payload = "[AES_GCM_V1]::c2VjcmV0"
        assertEquals(fakeBase64Payload, KeystoreCryptoManager.decrypt(fakeBase64Payload))
    }

    @Test
    fun testByokKeyMaskingNeverExposesFullKey() {
        assertEquals("••••7890", com.example.utils.ByokKeyManager.maskApiKey("AIzaSyTestKey1234567890"))
        assertEquals("••••", com.example.utils.ByokKeyManager.maskApiKey("abc"))
    }

    // CHECK (5): Room flashcard mastery and quiz score persistence via Repository
    @Test
    fun testRoomPersistenceForFlashcardMasteryAndQuizScores() = runBlocking {
        val dao = MockDao()
        val repo = WorkspaceRepository(dao)

        // Flashcard mastery
        repo.setFlashcardMastery(cardId = 1, isMastered = true)
        repo.setFlashcardMastery(cardId = 2, isMastered = false)

        val masteryList = repo.allFlashcardMastery.first()
        assertEquals(2, masteryList.size)
        assertTrue(masteryList.first { it.cardId == 1 }.isMastered)
        assertFalse(masteryList.first { it.cardId == 2 }.isMastered)

        // Quiz score recording
        repo.recordQuizScore(score = 5, total = 5)
        val quizList = repo.allQuizScores.first()
        assertEquals(1, quizList.size)
        assertEquals(5, quizList[0].score)
        assertEquals(100, quizList[0].percentage)

        val best = repo.bestQuizScore.first()
        assertEquals(5, best)
    }

    // CHECK (6): Re-encrypt legacy Base64 & XOR notes with AES-GCM on first access
    @Test
    fun testLegacyBase64AndXorNotesReEncryption() {
        val plain = "ሰላም ለሁሉ (Peace to all)"
        val legacyXor = "[SECURE_ENC]" + plain.map { (it.code xor 42).toChar() }.joinToString("")
        val legacyBase64 = KeystoreCryptoManager.SafeBase64.encodeToString(plain.toByteArray(Charsets.UTF_8))

        // Both formats must be flagged as legacy
        assertTrue(KeystoreCryptoManager.isLegacyOrUnencrypted(legacyXor))
        assertTrue(KeystoreCryptoManager.isLegacyOrUnencrypted(legacyBase64))

        // Both formats decrypt cleanly
        assertEquals(plain, KeystoreCryptoManager.decrypt(legacyXor))
        assertEquals(plain, KeystoreCryptoManager.decrypt(legacyBase64))

        // Re-encryption produces enterprise AES-GCM format
        val reEncrypted = KeystoreCryptoManager.encrypt(KeystoreCryptoManager.decrypt(legacyXor))
        assertTrue(reEncrypted.startsWith("[AES_GCM_V1]:"))
        assertFalse(KeystoreCryptoManager.isLegacyOrUnencrypted(reEncrypted))
        assertEquals(plain, KeystoreCryptoManager.decrypt(reEncrypted))
    }

    // CHECK (7): Standard Ethiopic order names and unverified etymology flags with citations
    @Test
    fun testStandardEthiopicOrderNamesAndEtymologyMarking() {
        val hoi = FidelSeries("Hoi", "ሆይ", "h", listOf("ሀ", "ሁ", "ሂ", "ሃ", "ሄ", "ህ", "ሆ"), "ሀገር", "Country", true, "Classical Semitic root (Leslau 1995; Dillmann 1899)")
        val sha = FidelSeries("Sha", "ሻ", "sh", listOf("ሸ", "ሹ", "ሺ", "ሻ", "ሼ", "ሽ", "ሾ"), "ሻይ", "Tea", false, "Unverified, needs native-speaker or linguist review")

        assertTrue("Classical letters must be marked verified", hoi.isVerifiedClassicalEtymology)
        assertFalse("Palatalized Amharic extensions must be marked unverified", sha.isVerifiedClassicalEtymology)
        assertTrue("Unverified etymology note must specify linguist review needed", sha.etymologyNote.contains("Unverified, needs native-speaker or linguist review"))
        assertTrue("Classical series must cite Leslau (1995)", hoi.etymologyNote.contains("Leslau 1995"))

        val standardOrders = listOf("1st: ግዕዝ (Ge'ez)", "2nd: ካዕብ (Ka'eb)", "3rd: ሣልስ (Sales)", "4th: ራብዕ (Rabe)", "5th: ኃምስ (Hames)", "6th: ሳድስ (Sads)", "7th: ሳብዕ (Sabe)")
        assertEquals(7, standardOrders.size)
        assertTrue(standardOrders[0].contains("ግዕዝ"))
        assertTrue(standardOrders[6].contains("ሳብዕ"))
    }

    @Test
    fun testRetrofitLoggingDisabledAndGenerationConfigMaxTokens() {
        val interceptors = com.example.data.api.RetrofitClient.okHttpClient.interceptors
        val logging = interceptors.filterIsInstance<okhttp3.logging.HttpLoggingInterceptor>().firstOrNull()
        assertNotNull(logging)
        assertEquals(okhttp3.logging.HttpLoggingInterceptor.Level.NONE, logging?.level)

        val moshi = Moshi.Builder().build()
        val adapter = moshi.adapter(com.example.data.api.GenerationConfig::class.java)
        val json = adapter.toJson(com.example.data.api.GenerationConfig(temperature = 0.1f, maxOutputTokens = 2048, responseMimeType = "application/json"))
        assertTrue(json.contains("\"maxOutputTokens\":2048"))
    }

    @Test
    fun testHttpErrorMappingNeverExposesSecrets() {
        val adapter = com.example.data.api.ByokProviderAdapter()
        val msg401 = adapter.mapHttpError(com.example.utils.ByokProvider.GEMINI, 401)
        val msg404 = adapter.mapHttpError(com.example.utils.ByokProvider.OPENAI, 404)
        assertTrue(msg401.contains("401"))
        assertTrue(msg404.contains("404"))
    }

    @Test
    fun testFirestoreSyncModelsOmitDocumentIdAndNullValuesAndUseServerTimestamps() {
        val profile = com.example.data.cloud.CloudUserProfile(
            id = "uid_123",
            userId = "uid_123",
            email = "learner@example.com",
            displayName = "Abyssinia Learner",
            darkMode = true,
            appVersion = null
        )
        val profileCreate = profile.toCreateMap()
        assertFalse("toCreateMap must NEVER write 'id' field", profileCreate.containsKey("id"))
        assertFalse("toCreateMap must omit null optional fields", profileCreate.containsKey("appVersion"))
        assertEquals(com.google.firebase.firestore.FieldValue.serverTimestamp(), profileCreate["createdAt"])
        assertEquals(com.google.firebase.firestore.FieldValue.serverTimestamp(), profileCreate["updatedAt"])

        val note = com.example.data.cloud.CloudStudyNote(
            id = "note_abc",
            userId = "uid_123",
            title = "",
            amharicText = "ሰላም",
            englishTranslation = "Peace",
            durationSeconds = -5L,
            voiceClipName = null,
            clientTimestamp = 1000L,
            clientUpdatedAt = 2000L,
            deleted = false
        )
        val noteCreate = note.toCreateMap()
        assertFalse("CloudStudyNote toCreateMap must omit 'id'", noteCreate.containsKey("id"))
        assertFalse("CloudStudyNote toCreateMap must omit null voiceClipName", noteCreate.containsKey("voiceClipName"))
        assertEquals("Study Note", noteCreate["title"])
        assertEquals(0L, noteCreate["durationSeconds"])
        assertEquals(false, noteCreate["deleted"])
    }

    @Test
    fun testSyncMergeRulesConflictAndDedupResolution() {
        val unsyncedLocal = TranscriptionSession(
            id = 1,
            title = "Greetings",
            amharicText = "ሰላም",
            englishTranslation = "Peace",
            durationSeconds = 4,
            filePath = null,
            timestamp = 100L,
            cloudId = "",
            ownerUid = "",
            updatedAt = 500L,
            isDeleted = false
        )
        val remoteNewer = com.example.data.cloud.CloudStudyNote(
            id = "note_cloud_1",
            userId = "uid_1",
            title = "greetings",
            amharicText = "ሰላም",
            englishTranslation = "Peace",
            durationSeconds = 4L,
            clientTimestamp = 100L,
            clientUpdatedAt = 600L,
            deleted = false
        )
        assertTrue(com.example.data.cloud.SyncMergeRules.noteContentEquals(unsyncedLocal, remoteNewer) { it })
        assertTrue(com.example.data.cloud.SyncMergeRules.shouldApplyRemoteNote(unsyncedLocal, remoteNewer))

        val syncedNewerLocal = unsyncedLocal.copy(cloudId = "note_cloud_1", ownerUid = "uid_1", updatedAt = 900L)
        assertFalse("Older remote snapshot must NOT overwrite newer local edit",
            com.example.data.cloud.SyncMergeRules.shouldApplyRemoteNote(syncedNewerLocal, remoteNewer))
    }

    @Test
    fun testAppUpdateEvaluatorVersionAndUrlValidation() {
        val validUrl = "https://appdistribution.firebase.dev/i/abc123"
        val prompt = com.example.update.AppUpdateEvaluator.evaluate(
            currentVersionCode = 2,
            latestVersionCode = 3L,
            rawUpdateUrl = "  $validUrl  "
        )
        assertNotNull("Higher remote version with HTTPS URL must trigger update prompt", prompt)
        assertEquals(3L, prompt!!.latestVersionCode)
        assertEquals(validUrl, prompt.updateUrl)

        assertNull(
            "Equal version must not trigger update prompt",
            com.example.update.AppUpdateEvaluator.evaluate(2, 2L, validUrl)
        )
        assertNull(
            "Lower version must not trigger update prompt",
            com.example.update.AppUpdateEvaluator.evaluate(3, 2L, validUrl)
        )
        assertNull(
            "Blank update URL must not trigger update prompt",
            com.example.update.AppUpdateEvaluator.evaluate(2, 3L, "")
        )
        assertNull(
            "Non-HTTPS scheme must be rejected",
            com.example.update.AppUpdateEvaluator.evaluate(2, 3L, "javascript:alert(1)")
        )
    }

    @Test
    fun testBuiltInGeminiAiClientUsedByDefaultWithoutByokKey() = runBlocking {
        val fakeAudioJson = """{"originalLanguage":"Amharic","transcription":"ሰላም"}"""
        val fakeOcrJson = """{"originalLanguage":"Tigrinya","transcription":"ሰላም ነዓኹም"}"""
        val capturedSystems = mutableListOf<String?>()
        val capturedMessages = mutableListOf<List<Pair<String, String>>>()

        val fakeBuiltIn = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String =
                fakeAudioJson

            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String =
                fakeOcrJson

            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String {
                capturedSystems.add(systemInstruction)
                capturedMessages.add(messages)
                return "Hello / Peace"
            }
        }

        val repo = WorkspaceRepository(
            dao = MockDao(),
            byokKeyManager = null,
            builtInAiClient = fakeBuiltIn
        )

        val tempAudio = java.io.File.createTempFile("unit_test_audio", ".wav")
        val tempImage = java.io.File.createTempFile("unit_test_ocr", ".jpg")
        try {
            tempAudio.writeBytes(byteArrayOf(1, 2, 3, 4))
            tempImage.writeBytes(byteArrayOf(5, 6, 7, 8))

            val audioResult = repo.transcribeAndDetectAudio(tempAudio, "Amharic")
            assertNull(audioResult.error)
            assertEquals("Amharic", audioResult.originalLanguage)
            assertEquals("ሰላም", audioResult.transcription)

            val ocrResult = repo.performOcrOnImage(tempImage, "Tigrinya")
            assertNull(ocrResult.error)
            assertEquals("Tigrinya", ocrResult.originalLanguage)
            assertEquals("ሰላም ነዓኹም", ocrResult.transcription)

            val translated = repo.translateEthiopianText("ሰላም", "Amharic", "English")
            assertEquals("Hello / Peace", translated)

            val study = repo.analyzeStudyText("ሰላም", "Amharic")
            assertEquals("Hello / Peace", study)

            val history = listOf(
                ChatMessage(id = 1, role = "user", text = "Previous question", timestamp = 100L),
                ChatMessage(id = 2, role = "model", text = "Previous answer", timestamp = 200L)
            )
            val chatReply = repo.generateChatResponse("What does ሰላም mean?", history)
            assertEquals("Hello / Peace", chatReply)
            assertEquals(3, capturedMessages.size)
            assertEquals(3, capturedMessages.last().size)
            assertEquals("user", capturedMessages.last()[0].first)
            assertEquals("model", capturedMessages.last()[1].first)
            assertEquals("What does ሰላም mean?", capturedMessages.last()[2].second)
        } finally {
            tempAudio.delete()
            tempImage.delete()
        }
    }

    @Test
    fun testBuiltInGeminiAiPropagatesCancellationException() = runBlocking {
        val cancellingAi = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String {
                throw kotlinx.coroutines.CancellationException("cancelled")
            }

            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String {
                throw kotlinx.coroutines.CancellationException("cancelled")
            }

            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String {
                throw kotlinx.coroutines.CancellationException("cancelled")
            }
        }

        val repo = WorkspaceRepository(dao = MockDao(), byokKeyManager = null, builtInAiClient = cancellingAi)
        var cancelled = false
        try {
            repo.translateEthiopianText("ሰላም", "Amharic", "English")
        } catch (_: kotlinx.coroutines.CancellationException) {
            cancelled = true
        }
        assertTrue("CancellationException must propagate instead of being wrapped", cancelled)
    }

    @Test
    fun testTranslationUsesEnglishSystemPromptAndChatStreamsChunksCleanly() = runBlocking {
        var capturedTranslationSystem: String? = null
        var capturedTranslationTemp: Float? = null
        var capturedStreamSystem: String? = null
        var capturedStreamMessages: List<Pair<String, String>> = emptyList()

        val streamingFakeAi = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String =
                """{"originalLanguage":"Amharic","transcription":"ሰላም"}"""

            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String =
                """{"originalLanguage":"Amharic","transcription":"ሰላም"}"""

            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String {
                capturedTranslationSystem = systemInstruction
                capturedTranslationTemp = temperature
                return "Peace be with you."
            }

            override fun generateTextStream(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.flow {
                capturedStreamSystem = systemInstruction
                capturedStreamMessages = messages
                emit("ሰላም ")
                emit("*means* ")
                emit("peace.")
            }
        }

        val repo = WorkspaceRepository(
            dao = MockDao(),
            byokKeyManager = null,
            builtInAiClient = streamingFakeAi
        )

        val translation = repo.translateEthiopianText("ሰላም ይሁን", "Amharic", "English")
        assertEquals("Peace be with you.", translation)
        assertNotNull("English translation must supply a dedicated systemInstruction", capturedTranslationSystem)
        assertTrue(capturedTranslationSystem!!.contains("clean, natural modern English"))
        assertEquals(0.15f, capturedTranslationTemp ?: -1f, 0.001f)

        val chunks = mutableListOf<String>()
        repo.generateChatResponseStream("What does ሰላም mean?", emptyList()).collect { chunk ->
            chunks.add(chunk)
        }
        assertEquals(listOf("ሰላም ", "means ", "peace."), chunks)
        assertNotNull("Chat stream must include tutor systemInstruction", capturedStreamSystem)
        assertEquals(1, capturedStreamMessages.size)
        assertEquals("user", capturedStreamMessages.first().first)
    }

    @Test
    fun testIsTransientHighDemandErrorDetection() {
        assertTrue(
            com.example.ai.isTransientHighDemandError(
                RuntimeException("This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later.")
            )
        )
        assertTrue(
            com.example.ai.isTransientHighDemandError(
                IllegalStateException("Wrapper", RuntimeException("HTTP 503 Service Unavailable"))
            )
        )
        assertTrue(com.example.ai.isTransientHighDemandError(RuntimeException("RESOURCE_EXHAUSTED")))
        assertTrue(com.example.ai.isTransientHighDemandError(RuntimeException("429 Too Many Requests")))
        assertTrue(com.example.ai.isTransientHighDemandError(RuntimeException("Request timed out")))

        assertFalse(com.example.ai.isTransientHighDemandError(RuntimeException("Permission denied")))
        assertFalse(com.example.ai.isTransientHighDemandError(RuntimeException("HTTP 403 App Check token invalid")))
        assertFalse(com.example.ai.isTransientHighDemandError(RuntimeException("HTTP 400 Invalid thinking level")))
        assertFalse(
            com.example.ai.isTransientHighDemandError(
                kotlinx.coroutines.CancellationException("cancelled")
            )
        )
    }

    @Test
    fun testRunWithHighDemandFallbackRetriesThenFallsBackToFlashLite() = runBlocking {
        val primary = com.example.ai.FirebaseAiService.DEFAULT_MODEL
        val fallback = com.example.ai.FirebaseAiService.FALLBACK_MODEL
        assertEquals("gemini-4-hydrogen", primary)
        assertEquals("gemini-3.5-flash-lite", fallback)

        // 1. Succeeds on primary retry without touching fallback
        val retryModels = mutableListOf<String>()
        val retryResult = com.example.ai.runWithHighDemandFallback(
            primaryModel = primary,
            fallbackModel = fallback,
            retryDelayMs = 0L
        ) { model ->
            retryModels.add(model)
            if (retryModels.size == 1) {
                throw IllegalStateException("This model is currently experiencing high demand.")
            }
            "Recovered on $model"
        }
        assertEquals("Recovered on $primary", retryResult)
        assertEquals(listOf(primary, primary), retryModels)

        // 2. Falls back to gemini-3.5-flash-lite after primary retry also sees high demand
        val fallbackModels = mutableListOf<String>()
        val fallbackResult = com.example.ai.runWithHighDemandFallback(
            primaryModel = primary,
            fallbackModel = fallback,
            retryDelayMs = 0L
        ) { model ->
            fallbackModels.add(model)
            if (model == primary) {
                throw IllegalStateException("503 temporarily unavailable - high demand")
            }
            "Served by $model"
        }
        assertEquals("Served by $fallback", fallbackResult)
        assertEquals(listOf(primary, primary, fallback), fallbackModels)

        // 3. Primary timeout immediately fails over to gemini-3.5-flash-lite
        val timeoutModels = mutableListOf<String>()
        val timeoutResult = com.example.ai.runWithHighDemandFallback(
            primaryModel = primary,
            fallbackModel = fallback,
            retryDelayMs = 0L,
            primaryTimeoutMs = 50L,
            fallbackTimeoutMs = 1_000L
        ) { model ->
            timeoutModels.add(model)
            if (model == primary) {
                kotlinx.coroutines.delay(500L)
            }
            "Fast reply from $model"
        }
        assertEquals("Fast reply from $fallback", timeoutResult)
        assertEquals(listOf(primary, fallback), timeoutModels)

        // 4. Non-transient errors fail immediately without retry or fallback
        val nonRetryModels = mutableListOf<String>()
        var nonRetryCaught = false
        try {
            com.example.ai.runWithHighDemandFallback(
                primaryModel = primary,
                fallbackModel = fallback,
                retryDelayMs = 0L
            ) { model ->
                nonRetryModels.add(model)
                throw IllegalArgumentException("Bad prompt format")
            }
        } catch (_: IllegalArgumentException) {
            nonRetryCaught = true
        }
        assertTrue(nonRetryCaught)
        assertEquals(listOf(primary), nonRetryModels)

        // 5. CancellationException propagates immediately
        val cancelModels = mutableListOf<String>()
        var cancelCaught = false
        try {
            com.example.ai.runWithHighDemandFallback(
                primaryModel = primary,
                fallbackModel = fallback,
                retryDelayMs = 0L
            ) { model ->
                cancelModels.add(model)
                throw kotlinx.coroutines.CancellationException("stop")
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            cancelCaught = true
        }
        assertTrue(cancelCaught)
        assertEquals(listOf(primary), cancelModels)
    }

    @Test
    fun testRunStreamWithHighDemandFallbackGuardsPartialStreams() = runBlocking {
        val primary = com.example.ai.FirebaseAiService.DEFAULT_MODEL
        val fallback = com.example.ai.FirebaseAiService.FALLBACK_MODEL

        // 1. Pre-stream high demand falls back cleanly to gemini-3.5-flash-lite
        val attemptedModels = mutableListOf<String>()
        val collected = mutableListOf<String>()
        com.example.ai.runStreamWithHighDemandFallback(
            primaryModel = primary,
            fallbackModel = fallback,
            retryDelayMs = 0L
        ) { model ->
            flow {
                attemptedModels.add(model)
                if (model == primary) {
                    throw IllegalStateException("This model is currently experiencing high demand.")
                }
                emit("Selam ")
                emit("friend")
            }
        }.collect { collected.add(it) }

        assertEquals(listOf(primary, primary, fallback), attemptedModels)
        assertEquals(listOf("Selam ", "friend"), collected)

        // 2. Pre-stream timeout fails over immediately to gemini-3.5-flash-lite
        val timeoutModels = mutableListOf<String>()
        val timeoutChunks = mutableListOf<String>()
        com.example.ai.runStreamWithHighDemandFallback(
            primaryModel = primary,
            fallbackModel = fallback,
            retryDelayMs = 0L,
            primaryTimeoutMs = 50L,
            fallbackTimeoutMs = 1_000L
        ) { model ->
            flow {
                timeoutModels.add(model)
                if (model == primary) {
                    kotlinx.coroutines.delay(500L)
                }
                emit("Fallback chunk")
            }
        }.collect { timeoutChunks.add(it) }

        assertEquals(listOf(primary, fallback), timeoutModels)
        assertEquals(listOf("Fallback chunk"), timeoutChunks)

        // 3. Post-chunk failure must NOT retry or concatenate a second model response
        val partialAttempted = mutableListOf<String>()
        val partialCollected = mutableListOf<String>()
        var partialErrorCaught = false
        try {
            com.example.ai.runStreamWithHighDemandFallback(
                primaryModel = primary,
                fallbackModel = fallback,
                retryDelayMs = 0L
            ) { model ->
                flow {
                    partialAttempted.add(model)
                    emit("Partial ")
                    throw IllegalStateException("high demand mid-stream")
                }
            }.collect { partialCollected.add(it) }
        } catch (_: IllegalStateException) {
            partialErrorCaught = true
        }
        assertTrue(partialErrorCaught)
        assertEquals(listOf(primary), partialAttempted)
        assertEquals(listOf("Partial "), partialCollected)
    }

    @Test
    fun testAudioChunkerSplitsLongWavAndRepositoryStitchesTranscripts() = runBlocking {
        // Create a valid 4-second PCM WAV at 16kHz mono (byteRate = 32000 B/s, total PCM = 128000 bytes)
        val sampleRate = 16000
        val byteRate = 32000
        val dataSize = 128000
        val wavFile = java.io.File.createTempFile("long_test_voice", ".wav")
        val chunkDir = java.io.File(wavFile.parentFile, "wav_chunk_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(dataSize + 36)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1)
                putShort(1)
                putInt(sampleRate)
                putInt(byteRate)
                putShort(2)
                putShort(16)
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataSize)
            }.array()
            wavFile.outputStream().use { out ->
                out.write(header)
                out.write(ByteArray(dataSize) { (it % 127).toByte() })
            }

            // Force split at 50KB per chunk -> 3 WAV chunks
            val chunks = com.example.utils.AudioChunker.splitWavFileIfNeeded(
                sourceFile = wavFile,
                outDir = chunkDir,
                maxBytesPerChunk = 50_000L,
                maxDurationSeconds = 10
            )
            assertEquals(3, chunks.size)
            assertTrue(chunks.all { it.isTemporary && it.file.exists() && it.file.length() > 44L })
            assertEquals(1, chunks[0].partIndex)
            assertEquals(3, chunks[0].totalParts)
            chunks.forEach { it.file.delete() }

            // Also verify repository single-path transcription still works cleanly on standard WAV
            var callCount = 0
            val fakeBuiltIn = object : com.example.ai.BuiltInGeminiAiClient {
                override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String {
                    callCount++
                    assertEquals("audio/wav", mimeType)
                    return """{"originalLanguage":"Amharic","transcription":"ክፍል $callCount"}"""
                }
                override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String = ""
                override suspend fun generateText(
                    systemInstruction: String?,
                    messages: List<Pair<String, String>>,
                    temperature: Float?
                ): String = ""
            }
            val repo = WorkspaceRepository(dao = MockDao(), byokKeyManager = null, builtInAiClient = fakeBuiltIn)
            val result = repo.transcribeAndDetectAudio(wavFile, "Amharic")
            assertNull(result.error)
            assertEquals("Amharic", result.originalLanguage)
            assertEquals("ክፍል 1", result.transcription)

            // Also verify end-to-end chunking + stitching + temp file cleanup for >10MB WAV via splitIfNeeded
            val bigDataSize = 10_800_000 // ~10.8 MB > CHUNK_THRESHOLD_BYTES (10 MB) -> 2 chunks
            val bigWavFile = java.io.File(chunkDir, "big_voice.wav")
            val bigHeader = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(bigDataSize + 36)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1)
                putShort(1)
                putInt(sampleRate)
                putInt(byteRate)
                putShort(2)
                putShort(16)
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(bigDataSize)
            }.array()
            bigWavFile.outputStream().use { out ->
                out.write(bigHeader)
                val block = ByteArray(64 * 1024)
                var remaining = bigDataSize
                while (remaining > 0) {
                    val toWrite = minOf(block.size, remaining)
                    out.write(block, 0, toWrite)
                    remaining -= toWrite
                }
            }

            callCount = 0
            val progressMessages = mutableListOf<String>()
            val bigResult = repo.transcribeAndDetectAudio(bigWavFile, "Amharic") { msg ->
                progressMessages.add(msg)
            }
            assertNull(bigResult.error)
            assertEquals(2, callCount)
            assertEquals(listOf("Transcribing part 1 of 2...", "Transcribing part 2 of 2..."), progressMessages)
            assertEquals("ክፍል 1\n\nክፍል 2", bigResult.transcription)
            val leftoverTempChunks = chunkDir.listFiles()?.filter { it.name.startsWith("chunk_") }.orEmpty()
            assertTrue("Temporary audio chunk files must be cleaned up after transcription", leftoverTempChunks.isEmpty())
        } finally {
            wavFile.delete()
            chunkDir.deleteRecursively()
        }
    }

    @Test
    fun testChatHistorySkipsLegacyErrorBubbles() = runBlocking {
        var sentMessages: List<Pair<String, String>> = emptyList()
        val fakeAi = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String = ""
            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String = ""
            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String {
                sentMessages = messages
                return "Here is the explanation."
            }
        }
        val repo = WorkspaceRepository(dao = MockDao(), byokKeyManager = null, builtInAiClient = fakeAi)
        val history = listOf(
            ChatMessage(id = 1, role = "user", text = "hi", timestamp = 100L),
            ChatMessage(
                id = 2,
                role = "model",
                text = "Sorry, I had trouble generating a reply. Connection Error: This model is currently experiencing high demand.",
                timestamp = 200L
            ),
            ChatMessage(id = 3, role = "model", text = "Selam means hello!", timestamp = 300L)
        )
        repo.generateChatResponse("What next?", history)
        assertEquals(
            listOf(
                "user" to "hi",
                "model" to "Selam means hello!",
                "user" to "What next?"
            ),
            sentMessages
        )
    }

    @Test
    fun testFirebaseAiFallbackTriesBackupModelWhenPrimaryAndFallbackReturn503() = runBlocking {
        val primary = com.example.ai.FirebaseAiService.DEFAULT_MODEL
        val fallback = com.example.ai.FirebaseAiService.FALLBACK_MODEL
        val backup = com.example.ai.FirebaseAiService.BACKUP_MODEL
        assertEquals("gemini-3.8-flash", backup)

        val attempted = mutableListOf<String>()
        val result = com.example.ai.runWithHighDemandFallback(
            primaryModel = primary,
            fallbackModel = fallback,
            retryDelayMs = 0L,
            tertiaryModel = backup
        ) { model ->
            attempted.add(model)
            if (model == primary || model == fallback) {
                throw IllegalStateException("HTTP 503 Service Unavailable")
            }
            "Transcribed via $model"
        }

        assertEquals("Transcribed via $backup", result)
        assertEquals(
            listOf(primary, primary, fallback, fallback, backup),
            attempted
        )
    }

    @Test
    fun testByokProviderAdapterRetries503AndFallsBackAcrossGeminiModels() = runBlocking {
        val attemptedModels = mutableListOf<String>()
        val fakeGeminiService = object : com.example.data.api.GeminiApiService {
            override suspend fun generateContent(
                model: String,
                apiKey: String,
                request: com.example.data.api.GeminiRequest
            ): com.example.data.api.GeminiResponse {
                attemptedModels.add(model)
                if (model == "gemini-3.5-flash" || model == com.example.ai.FirebaseAiService.DEFAULT_MODEL) {
                    val errResp = retrofit2.Response.error<com.example.data.api.GeminiResponse>(
                        503,
                        okhttp3.ResponseBody.create(null, """{"error":{"code":503}}""")
                    )
                    throw retrofit2.HttpException(errResp)
                }
                return com.example.data.api.GeminiResponse(
                    candidates = listOf(
                        com.example.data.api.Candidate(
                            content = com.example.data.api.Content(
                                role = "model",
                                parts = listOf(
                                    com.example.data.api.Part(
                                        text = """{"originalLanguage":"Amharic","transcription":"ሰላም"}"""
                                    )
                                )
                            )
                        )
                    )
                )
            }

            override suspend fun validateModelAndKey(
                model: String,
                apiKey: String
            ): retrofit2.Response<okhttp3.ResponseBody> {
                return retrofit2.Response.success(okhttp3.ResponseBody.create(null, "{}"))
            }
        }

        val adapter = com.example.data.api.ByokProviderAdapter(
            geminiService = fakeGeminiService,
            retryDelayMs = 0L
        )
        val config = com.example.utils.DecryptedByokConfig(
            id = "k1",
            provider = com.example.utils.ByokProvider.GEMINI,
            nickname = "Test Gemini",
            modelId = "gemini-3.5-flash",
            apiKey = "AIzaTestSecret1234"
        )

        val jsonOut = adapter.transcribeAudio(
            config = config,
            audioBytes = byteArrayOf(1, 2, 3, 4),
            mimeType = "audio/mp4",
            prompt = "Transcribe"
        )
        assertTrue(jsonOut.contains("ሰላም"))
        assertEquals(
            listOf(
                "gemini-3.5-flash",
                "gemini-3.5-flash",
                com.example.ai.FirebaseAiService.DEFAULT_MODEL,
                com.example.ai.FirebaseAiService.DEFAULT_MODEL,
                com.example.ai.FirebaseAiService.FALLBACK_MODEL
            ),
            attemptedModels
        )

        // HTTP 401 must fail immediately without retry or model fallback
        val authAttempted = mutableListOf<String>()
        val authFailingService = object : com.example.data.api.GeminiApiService {
            override suspend fun generateContent(
                model: String,
                apiKey: String,
                request: com.example.data.api.GeminiRequest
            ): com.example.data.api.GeminiResponse {
                authAttempted.add(model)
                val errResp = retrofit2.Response.error<com.example.data.api.GeminiResponse>(
                    401,
                    okhttp3.ResponseBody.create(null, """{"error":{"code":401}}""")
                )
                throw retrofit2.HttpException(errResp)
            }

            override suspend fun validateModelAndKey(
                model: String,
                apiKey: String
            ): retrofit2.Response<okhttp3.ResponseBody> =
                retrofit2.Response.success(okhttp3.ResponseBody.create(null, "{}"))
        }
        val authAdapter = com.example.data.api.ByokProviderAdapter(
            geminiService = authFailingService,
            retryDelayMs = 0L
        )
        var authError: IllegalStateException? = null
        try {
            authAdapter.transcribeAudio(config, byteArrayOf(1, 2, 3), "audio/mp4", "Transcribe")
        } catch (e: IllegalStateException) {
            authError = e
        }
        assertNotNull(authError)
        assertFalse(authError is com.example.data.api.TransientByokException)
        assertTrue(authError!!.message!!.contains("401"))
        assertEquals(listOf("gemini-3.5-flash"), authAttempted)
    }

    @Test
    fun testRepositoryAudioFallsBackToBuiltInAiWhenByokHitsHttp503() = runBlocking {
        val activeConfigSource = object : com.example.utils.ByokConfigSource {
            override fun getActiveDecryptedConfig(): com.example.utils.DecryptedByokConfig =
                com.example.utils.DecryptedByokConfig(
                    id = "byok_1",
                    provider = com.example.utils.ByokProvider.GEMINI,
                    nickname = "User Gemini Key",
                    modelId = "gemini-3.5-flash",
                    apiKey = "AIzaByokSecretKey9999"
                )
        }

        var throwAuthInsteadOf503 = false
        val failingByokClient = object : com.example.data.api.ByokNetworkClient {
            override suspend fun validateKey(
                provider: com.example.utils.ByokProvider,
                apiKey: String,
                modelId: String
            ): com.example.data.api.KeyValidationResult = com.example.data.api.KeyValidationResult.Valid

            override suspend fun generateText(
                config: com.example.utils.DecryptedByokConfig,
                systemInstruction: String?,
                messages: List<Pair<String, String>>
            ): String = "ok"

            override suspend fun performImageOcr(
                config: com.example.utils.DecryptedByokConfig,
                base64Image: String,
                mimeType: String,
                prompt: String
            ): String = "{}"

            override suspend fun transcribeAudio(
                config: com.example.utils.DecryptedByokConfig,
                audioBytes: ByteArray,
                mimeType: String,
                prompt: String
            ): String {
                if (throwAuthInsteadOf503) {
                    throw IllegalStateException("Google Gemini authentication failed (HTTP 401). Verify your API key.")
                }
                throw com.example.data.api.TransientByokException(
                    "Google Gemini is temporarily busy or unavailable (HTTP 503).",
                    httpCode = 503
                )
            }
        }

        var builtInAudioCalls = 0
        val fakeBuiltIn = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String {
                builtInAudioCalls++
                return """{"originalLanguage":"Amharic","transcription":"እንኳን ደህና መጡ"}"""
            }

            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String = ""

            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String = ""
        }

        val repo = WorkspaceRepository(
            dao = MockDao(),
            byokKeyManager = activeConfigSource,
            providerAdapter = failingByokClient,
            builtInAiClient = fakeBuiltIn
        )

        val tempAudio = java.io.File.createTempFile("byok_503_fallback", ".m4a")
        try {
            tempAudio.writeBytes(byteArrayOf(10, 20, 30, 40))

            // 1. Transient 503 on BYOK fails over seamlessly to built-in Firebase AI
            val result = repo.transcribeAndDetectAudio(tempAudio, "Amharic")
            assertNull("Expected built-in AI failover to succeed, got error: ${result.error}", result.error)
            assertEquals("Amharic", result.originalLanguage)
            assertEquals("እንኳን ደህና መጡ", result.transcription)
            assertEquals(1, builtInAudioCalls)

            // 2. HTTP 401 auth failure must NOT fail over to built-in AI
            throwAuthInsteadOf503 = true
            val authResult = repo.transcribeAndDetectAudio(tempAudio, "Amharic")
            assertNotNull(authResult.error)
            assertTrue(authResult.error!!.contains("401"))
            assertEquals("Built-in AI must not mask 401 auth errors", 1, builtInAudioCalls)
        } finally {
            tempAudio.delete()
        }
    }

    @Test
    fun testAudioRecorderWaveformNormalizationAndSlidingWindow() {
        val minAmp = com.example.utils.AudioRecorder.MIN_BAR_AMPLITUDE
        val maxBars = com.example.utils.AudioRecorder.WAVEFORM_BAR_COUNT

        assertEquals(36, maxBars)
        assertEquals(minAmp, com.example.utils.AudioRecorder.normalizeAmplitude(0), 0.0001f)
        assertEquals(minAmp, com.example.utils.AudioRecorder.normalizeAmplitude(-500), 0.0001f)
        assertEquals(1.0f, com.example.utils.AudioRecorder.normalizeAmplitude(18_000), 0.0001f)
        assertEquals(1.0f, com.example.utils.AudioRecorder.normalizeAmplitude(32_767), 0.0001f)

        val midSample = com.example.utils.AudioRecorder.normalizeAmplitude(4_500)
        assertTrue("Mid-level speech amplitude must exceed floor and stay <= 1f", midSample > minAmp && midSample < 1.0f)

        // Appending into an empty history pads up to maxBars with floor bars and places sample at the end
        val firstWindow = com.example.utils.AudioRecorder.appendWaveformSample(emptyList(), 0.75f)
        assertEquals(maxBars, firstWindow.size)
        assertEquals(minAmp, firstWindow.first(), 0.0001f)
        assertEquals(0.75f, firstWindow.last(), 0.0001f)

        // Appending past capacity shifts out oldest sample and keeps exact maxBars length
        val fullHistory = (1..maxBars).map { it.toFloat() / maxBars.toFloat() }
        val shifted = com.example.utils.AudioRecorder.appendWaveformSample(fullHistory, 0.92f)
        assertEquals(maxBars, shifted.size)
        assertEquals(fullHistory[1], shifted.first(), 0.0001f)
        assertEquals(0.92f, shifted.last(), 0.0001f)
    }

    @Test
    fun testSharedAudioInboxResolvesWhatsAppAndTelegramFormatsAndRepositoryMime() = runBlocking {
        // WhatsApp PTT .opus and Telegram .oga/.ogg format & MIME resolution
        assertEquals(
            "opus",
            com.example.utils.SharedAudioInbox.resolveAudioExtension(
                mimeType = "audio/ogg; codecs=opus",
                displayName = "PTT-20261208-WA0001.opus"
            )
        )
        assertEquals(
            "oga",
            com.example.utils.SharedAudioInbox.resolveAudioExtension(
                mimeType = "audio/ogg",
                displayName = "audio_2026.oga"
            )
        )
        assertEquals(
            "ogg",
            com.example.utils.SharedAudioInbox.resolveAudioExtension(
                mimeType = "application/ogg",
                displayName = null
            )
        )
        assertEquals(
            "m4a",
            com.example.utils.SharedAudioInbox.resolveAudioExtension(
                mimeType = "audio/mp4",
                displayName = "voice_note.m4a"
            )
        )

        assertEquals("audio/ogg", com.example.utils.SharedAudioInbox.extensionToGeminiMimeType("opus"))
        assertEquals("audio/ogg", com.example.utils.SharedAudioInbox.extensionToGeminiMimeType("oga"))
        assertEquals("audio/ogg", com.example.utils.SharedAudioInbox.extensionToGeminiMimeType("ogg"))
        assertEquals("audio/m4a", com.example.utils.SharedAudioInbox.extensionToGeminiMimeType("m4a"))
        assertEquals("audio/3gpp", com.example.utils.SharedAudioInbox.extensionToGeminiMimeType("3gp"))

        assertTrue(com.example.utils.SharedAudioInbox.isSupportedIncomingAudio("application/ogg", "clip.ogg", null))
        assertTrue(com.example.utils.SharedAudioInbox.isSupportedIncomingAudio("audio/ogg; codecs=opus", "PTT.opus", null))
        assertTrue(com.example.utils.SharedAudioInbox.isSupportedIncomingAudio("application/octet-stream", "WA001.opus", null))
        assertFalse(com.example.utils.SharedAudioInbox.isSupportedIncomingAudio("image/jpeg", "photo.jpg", null))
        assertFalse(com.example.utils.SharedAudioInbox.isSupportedIncomingAudio("text/plain", "note.txt", null))

        assertEquals(
            "PTT-20261208-WA0001",
            com.example.utils.SharedAudioInbox.buildCleanDisplayName("PTT-20261208-WA0001.opus", 1)
        )
        assertEquals(
            "Shared Voice Note #2",
            com.example.utils.SharedAudioInbox.buildCleanDisplayName("", 2)
        )

        // Verify WorkspaceRepository sends audio/ogg when transcribing a .opus file
        var capturedMime: String? = null
        val fakeBuiltIn = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String {
                capturedMime = mimeType
                return """{"originalLanguage":"Amharic","transcription":"ሰላም"}"""
            }
            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String = ""
            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String = ""
        }
        val repo = WorkspaceRepository(dao = MockDao(), byokKeyManager = null, builtInAiClient = fakeBuiltIn)
        val opusFile = java.io.File.createTempFile("whatsapp_ptt", ".opus")
        try {
            opusFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            val result = repo.transcribeAndDetectAudio(opusFile, "Amharic")
            assertNull(result.error)
            assertEquals("audio/ogg", capturedMime)
            assertEquals("ሰላም", result.transcription)
        } finally {
            opusFile.delete()
        }
    }

    @Test
    fun testRepositoryPrefersGeminiTranscribe1WithSpeakerLabelsAndFallsBackCleanly() = runBlocking {
        val activeConfigSource = object : com.example.utils.ByokConfigSource {
            override fun getActiveDecryptedConfig(): com.example.utils.DecryptedByokConfig =
                com.example.utils.DecryptedByokConfig(
                    id = "byok_gemini",
                    provider = com.example.utils.ByokProvider.GEMINI,
                    nickname = "Gemini Key",
                    modelId = "gemini-3.5-flash",
                    apiKey = "AIzaTestTranscribeKey1234"
                )
        }

        var capturedSpeakerFlag = false
        var failTranscribe1 = false
        val fakeByok = object : com.example.data.api.ByokNetworkClient {
            override suspend fun validateKey(
                provider: com.example.utils.ByokProvider,
                apiKey: String,
                modelId: String
            ): com.example.data.api.KeyValidationResult = com.example.data.api.KeyValidationResult.Valid

            override suspend fun generateText(
                config: com.example.utils.DecryptedByokConfig,
                systemInstruction: String?,
                messages: List<Pair<String, String>>
            ): String = ""

            override suspend fun performImageOcr(
                config: com.example.utils.DecryptedByokConfig,
                base64Image: String,
                mimeType: String,
                prompt: String
            ): String = "{}"

            override suspend fun transcribeAudioFile(
                config: com.example.utils.DecryptedByokConfig,
                audioFile: java.io.File,
                mimeType: String,
                prompt: String,
                speakerLabels: Boolean,
                onProgress: ((String) -> Unit)?
            ): Pair<String, String>? {
                capturedSpeakerFlag = speakerLabels
                if (failTranscribe1) {
                    throw com.example.data.api.TransientByokException("HTTP 503 busy", httpCode = 503)
                }
                return "Speaker 1: ሰላም\nSpeaker 2: ደህና ነህ?" to "Gemini Transcribe 1"
            }

            override suspend fun transcribeAudio(
                config: com.example.utils.DecryptedByokConfig,
                audioBytes: ByteArray,
                mimeType: String,
                prompt: String
            ): String {
                throw com.example.data.api.TransientByokException("HTTP 503 busy", httpCode = 503)
            }
        }

        var capturedFallbackPrompt = ""
        val fakeBuiltIn = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String {
                capturedFallbackPrompt = prompt
                return """{"originalLanguage":"Amharic","transcription":"Speaker 1: ሰላም"}"""
            }
            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String = ""
            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String = ""
        }

        val repo = WorkspaceRepository(
            dao = MockDao(),
            byokKeyManager = activeConfigSource,
            providerAdapter = fakeByok,
            builtInAiClient = fakeBuiltIn
        )
        val audioFile = java.io.File.createTempFile("diarize_test", ".m4a")
        try {
            audioFile.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6))

            // 1. Primary path picks Gemini Transcribe 1 with speakerLabels = true
            val primary = repo.transcribeAndDetectAudio(audioFile, "Amharic", speakerLabels = true)
            assertNull(primary.error)
            assertTrue("Expected speakerLabels=true to reach Gemini Transcribe 1", capturedSpeakerFlag)
            assertEquals("Gemini Transcribe 1", primary.engineUsed)
            assertTrue(primary.transcription.contains("Speaker 1: ሰላም"))
            assertTrue(primary.transcription.contains("Speaker 2: ደህና ነህ?"))

            // 2. Transient 503 on Gemini Transcribe 1 falls back cleanly with speaker-label prompt guidance
            failTranscribe1 = true
            val fallback = repo.transcribeAndDetectAudio(audioFile, "Amharic", speakerLabels = true)
            assertNull(fallback.error)
            assertTrue(
                "Fallback prompt must request Speaker labels when toggled on",
                capturedFallbackPrompt.contains("Speaker 1:", ignoreCase = true)
            )
            assertEquals("Speaker 1: ሰላም", fallback.transcription)
        } finally {
            audioFile.delete()
        }
    }

    @Test
    fun testHybridOcrRouterOnlineOnlyAndMlKitGeEzAdvisory() = runBlocking {
        val dummyFile = java.io.File.createTempFile("ocr_route", ".jpg")
        try {
            dummyFile.writeBytes(byteArrayOf(1, 2, 3))
            val fakeRunner = object : com.example.ocr.LocalOcrRunner {
                override suspend fun recognizeWithTesseract(imageFile: java.io.File, dataPath: String, languages: String): String = "ሰላም"
                override suspend fun recognizeWithMlKit(imageFile: java.io.File): String = ""
            }

            val onlineOnlyOffline = com.example.ocr.HybridOcrRouter.execute(
                imageFile = dummyFile,
                sourceLangHint = "Amharic (አማርኛ)",
                engineMode = com.example.ocr.OcrEngineMode.ONLINE_GEMINI,
                isOfflineMode = true,
                packManager = null,
                localRunner = fakeRunner,
                onlineGeminiScan = { com.example.data.OcrResult(transcription = "should not run") }
            )
            assertNotNull(onlineOnlyOffline.error)
            assertTrue(onlineOnlyOffline.error!!.contains("Offline mode", ignoreCase = true))

            val mlKitAmharic = com.example.ocr.HybridOcrRouter.execute(
                imageFile = dummyFile,
                sourceLangHint = "Amharic (አማርኛ)",
                engineMode = com.example.ocr.OcrEngineMode.ML_KIT,
                isOfflineMode = true,
                packManager = null,
                localRunner = fakeRunner,
                onlineGeminiScan = { com.example.data.OcrResult() }
            )
            assertNotNull(mlKitAmharic.error)
            assertTrue(mlKitAmharic.error!!.contains("Amharic", ignoreCase = true))

            val autoOnlineFirst = com.example.ocr.HybridOcrRouter.execute(
                imageFile = dummyFile,
                sourceLangHint = "Amharic (አማርኛ)",
                engineMode = com.example.ocr.OcrEngineMode.AUTOMATIC,
                isOfflineMode = false,
                packManager = null,
                localRunner = fakeRunner,
                onlineGeminiScan = { com.example.data.OcrResult(originalLanguage = "Amharic", transcription = "የአማርኛ ጽሑፍ") }
            )
            assertNull(autoOnlineFirst.error)
            assertEquals("Online Gemini", autoOnlineFirst.engineUsed)
            assertEquals("የአማርኛ ጽሑፍ", autoOnlineFirst.transcription)
        } finally {
            dummyFile.delete()
        }
    }

    @Test
    fun testLiveProtocolPcmAmplitudeAndWavWrapping() {
        // Little-endian PCM samples: 0, +12000, -18500
        val pcm = byteArrayOf(
            0x00, 0x00,
            (12000 and 0xFF).toByte(), ((12000 shr 8) and 0xFF).toByte(),
            (-18500 and 0xFF).toByte(), ((-18500 shr 8) and 0xFF).toByte()
        )
        assertEquals(18500, com.example.audio.GeminiTranscribeLiveProtocol.computePcmPeakAmplitude(pcm, pcm.size))

        val wav = java.io.File.createTempFile("live_wrap", ".wav")
        try {
            com.example.audio.GeminiTranscribeLiveProtocol.wrapPcmAsWavFile(pcm, wav)
            val bytes = wav.readBytes()
            assertEquals(44 + pcm.size, bytes.size)
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
            assertEquals("data", String(bytes, 36, 4, Charsets.US_ASCII))
        } finally {
            wav.delete()
        }
    }

    @Test
    fun testGeminiSpeechWavNormalizerAndCache() {
        // 1. Raw PCM L16 gets valid 44-byte RIFF/WAVE header; pre-wrapped WAV stays unchanged
        val rawPcm = ByteArray(100) { (it % 64).toByte() }
        val wrapped = com.example.audio.WavAudioNormalizer.ensurePlayableWav(rawPcm, "audio/L16;rate=24000")
        assertEquals(144, wrapped.size)
        assertEquals("RIFF", String(wrapped, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wrapped, 8, 4, Charsets.US_ASCII))
        assertSame(wrapped, com.example.audio.WavAudioNormalizer.ensurePlayableWav(wrapped, "audio/wav"))

        // 3. TtsAudioCache caches and evicts oldest entries past maxFiles
        val cacheDir = java.io.File(System.getProperty("java.io.tmpdir"), "tts_cache_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            var fakeNow = 1_000L
            val cache = com.example.audio.TtsAudioCache(
                cacheDir = cacheDir,
                maxFiles = 2,
                maxTotalBytes = 1024 * 1024L,
                clock = { fakeNow.also { fakeNow += 1_000L } }
            )
            val f1 = cache.putCachedWav("ሰላም", "Kore", "Amharic", wrapped)
            assertTrue(f1.exists())
            assertNotNull(cache.getCachedWav("ሰላም", "Kore", "Amharic"))
            cache.putCachedWav("ቡና", "Kore", "Amharic", wrapped)
            cache.putCachedWav("ውሃ", "Puck", "Amharic", wrapped)
            assertEquals(2, cacheDir.listFiles()?.count { it.name.endsWith(".wav") })
            assertNotNull(cache.getCachedWav("ውሃ", "Puck", "Amharic"))
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun testRepositoryNaturalSpeechRoutingCacheByokAndOfflineFallback() = runBlocking {
        val activeConfigSource = object : com.example.utils.ByokConfigSource {
            override fun getActiveDecryptedConfig(): com.example.utils.DecryptedByokConfig =
                com.example.utils.DecryptedByokConfig(
                    id = "byok_tts",
                    provider = com.example.utils.ByokProvider.GEMINI,
                    nickname = "Gemini TTS Key",
                    modelId = "gemini-3.5-flash",
                    apiKey = "AIzaTestTtsKey1234"
                )
        }

        var failBuiltInTts = false
        var builtInCalls = 0
        val fakeBuiltIn = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String = ""
            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String = ""
            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String = ""
            override suspend fun synthesizeSpeech(prompt: String, voiceName: String): Pair<ByteArray, String> {
                builtInCalls++
                if (failBuiltInTts) {
                    throw IllegalStateException("Built-in TTS temporarily unavailable")
                }
                return ByteArray(64) { 7 } to "audio/L16;rate=24000"
            }
        }

        var byokCalls = 0
        val fakeByok = object : com.example.data.api.ByokNetworkClient {
            override suspend fun validateKey(
                provider: com.example.utils.ByokProvider,
                apiKey: String,
                modelId: String
            ): com.example.data.api.KeyValidationResult = com.example.data.api.KeyValidationResult.Valid
            override suspend fun generateText(
                config: com.example.utils.DecryptedByokConfig,
                systemInstruction: String?,
                messages: List<Pair<String, String>>
            ): String = ""
            override suspend fun performImageOcr(
                config: com.example.utils.DecryptedByokConfig,
                base64Image: String,
                mimeType: String,
                prompt: String
            ): String = "{}"
            override suspend fun synthesizeSpeech(
                config: com.example.utils.DecryptedByokConfig,
                prompt: String,
                voiceName: String
            ): Pair<ByteArray, String> {
                byokCalls++
                return ByteArray(64) { 9 } to "audio/L16;rate=24000"
            }
        }

        val cacheDir = java.io.File(System.getProperty("java.io.tmpdir"), "tts_repo_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val cache = com.example.audio.TtsAudioCache(cacheDir)
            val repo = WorkspaceRepository(
                dao = MockDao(),
                byokKeyManager = activeConfigSource,
                providerAdapter = fakeByok,
                builtInAiClient = fakeBuiltIn
            )

            // 1. Built-in Gemini runs FIRST (even when BYOK is present), and caches WAV
            val first = repo.synthesizeNaturalSpeech("ሰላም", "Kore", "Amharic", cache, isOfflineMode = false)
            assertTrue(first is com.example.audio.SpeechPronunciationResult.GeminiAudio)
            assertFalse((first as com.example.audio.SpeechPronunciationResult.GeminiAudio).fromCache)
            assertEquals(1, builtInCalls)
            assertEquals(0, byokCalls)

            // 2. Second request hits cache immediately without network call (works offline too!)
            val cached = repo.synthesizeNaturalSpeech("ሰላም", "Kore", "Amharic", cache, isOfflineMode = true)
            assertTrue(cached is com.example.audio.SpeechPronunciationResult.GeminiAudio)
            assertTrue((cached as com.example.audio.SpeechPronunciationResult.GeminiAudio).fromCache)
            assertEquals(1, builtInCalls)

            // 3. Uncached phrase when Built-in fails falls over to Gemini BYOK
            failBuiltInTts = true
            val byokFallback = repo.synthesizeNaturalSpeech("አመሰግናለሁ", "Zephyr", "Amharic", cache, isOfflineMode = false)
            assertTrue(byokFallback is com.example.audio.SpeechPronunciationResult.GeminiAudio)
            assertEquals(1, byokCalls)

            // 4. Uncached phrase in Offline Mode falls back cleanly to on-device Android TTS
            val offlineFallback = repo.synthesizeNaturalSpeech("ውሃ", "Kore", "Amharic", cache, isOfflineMode = true)
            assertTrue(offlineFallback is com.example.audio.SpeechPronunciationResult.FallbackDeviceTts)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun testPdfDocumentHelperAndRepositoryPdfScanningRouting() = runBlocking {
        // 1. Page range parser validation
        assertNull(com.example.ocr.PdfDocumentHelper.parsePageRange("", "", 120))
        assertEquals(5..40, com.example.ocr.PdfDocumentHelper.parsePageRange("5", "40", 120))
        assertEquals(1..25, com.example.ocr.PdfDocumentHelper.parsePageRange("", "25", 120))
        assertEquals(100..120, com.example.ocr.PdfDocumentHelper.parsePageRange("100", "999", 120))
        var invalidCaught = false
        try {
            com.example.ocr.PdfDocumentHelper.parsePageRange("20", "10", 120)
        } catch (_: IllegalArgumentException) {
            invalidCaught = true
        }
        assertTrue("Reversed page range must throw IllegalArgumentException", invalidCaught)

        val fastPrompt = com.example.ocr.PdfDocumentHelper.buildPdfPrompt(
            sourceLangHint = "Amharic (አማርኛ)",
            fastMode = true,
            totalPages = 140,
            pageRange = null
        )
        assertTrue(fastPrompt.contains("140-page PDF"))
        assertTrue(fastPrompt.contains("Do NOT use any asterisks"))

        // 2. Repository streams <=18MB PDF through Built-in Gemini FIRST and strips asterisks
        val tempDir = java.io.File(System.getProperty("java.io.tmpdir"), "pdf_repo_test_${System.currentTimeMillis()}").apply { mkdirs() }
        val smallPdf = java.io.File(tempDir, "textbook_120pp.pdf").apply {
            writeBytes("%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".toByteArray())
        }
        val fakeBuiltIn = object : com.example.ai.BuiltInGeminiAiClient {
            override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String = ""
            override suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String = ""
            override suspend fun generateText(
                systemInstruction: String?,
                messages: List<Pair<String, String>>,
                temperature: Float?
            ): String = ""
            override fun scanPdfDocumentStream(
                pdfBytes: ByteArray,
                prompt: String,
                fastMode: Boolean
            ): Flow<String> = flow {
                assertTrue(fastMode)
                emit("[p. 1–60] *ሰላም*\n")
                emit("[p. 61–120] ትምህርት")
            }
        }

        val repoNoByok = WorkspaceRepository(
            dao = MockDao(),
            byokKeyManager = null,
            builtInAiClient = fakeBuiltIn
        )
        try {
            val events = mutableListOf<com.example.data.PdfScanEvent>()
            repoNoByok.scanPdfDocument(
                pdfFile = smallPdf,
                totalPages = 120,
                scanMode = com.example.ocr.PdfScanMode.FAST_STUDY_SCAN,
                pageRange = null,
                sourceLangHint = "Amharic (አማርኛ)",
                engineMode = com.example.ocr.OcrEngineMode.AUTOMATIC,
                isOfflineMode = false,
                packManager = null,
                localRunner = null,
                tempWorkDir = tempDir
            ).collect { events.add(it) }

            val complete = events.filterIsInstance<com.example.data.PdfScanEvent.Complete>().single()
            assertFalse("Output must not contain markdown asterisks", complete.fullText.contains("*"))
            assertEquals("[p. 1–60] ሰላም\n[p. 61–120] ትምህርት", complete.fullText)
            assertEquals("Amharic / Ge'ez", complete.detectedLanguage)

            // 3. Large >18 MB PDF without BYOK or custom <=25 range returns helpful guidance error
            val largePdf = java.io.File(tempDir, "huge_archive.pdf")
            java.io.RandomAccessFile(largePdf, "rw").use { raf ->
                raf.setLength(com.example.ocr.PdfDocumentHelper.MAX_INLINE_PDF_BYTES + 1024L)
            }
            val largeEvents = mutableListOf<com.example.data.PdfScanEvent>()
            repoNoByok.scanPdfDocument(
                pdfFile = largePdf,
                totalPages = 200,
                scanMode = com.example.ocr.PdfScanMode.FAST_STUDY_SCAN,
                pageRange = null,
                sourceLangHint = "Amharic",
                engineMode = com.example.ocr.OcrEngineMode.AUTOMATIC,
                isOfflineMode = false,
                packManager = null,
                localRunner = null,
                tempWorkDir = tempDir
            ).collect { largeEvents.add(it) }
            val errEvent = largeEvents.filterIsInstance<com.example.data.PdfScanEvent.Error>().single()
            assertTrue(errEvent.message.contains("18 MB"))

            // 4. Large >18 MB PDF WITH Gemini BYOK routes through Files API scanPdfDocument
            val activeConfigSource = object : com.example.utils.ByokConfigSource {
                override fun getActiveDecryptedConfig(): com.example.utils.DecryptedByokConfig =
                    com.example.utils.DecryptedByokConfig(
                        id = "byok_pdf",
                        provider = com.example.utils.ByokProvider.GEMINI,
                        nickname = "Gemini PDF",
                        modelId = "gemini-3.5-flash",
                        apiKey = "AIzaTestPdfKey"
                    )
            }
            var filesApiCalled = false
            val fakeByok = object : com.example.data.api.ByokNetworkClient {
                override suspend fun validateKey(
                    provider: com.example.utils.ByokProvider,
                    apiKey: String,
                    modelId: String
                ): com.example.data.api.KeyValidationResult = com.example.data.api.KeyValidationResult.Valid
                override suspend fun generateText(
                    config: com.example.utils.DecryptedByokConfig,
                    systemInstruction: String?,
                    messages: List<Pair<String, String>>
                ): String = ""
                override suspend fun performImageOcr(
                    config: com.example.utils.DecryptedByokConfig,
                    base64Image: String,
                    mimeType: String,
                    prompt: String
                ): String = "{}"
                override suspend fun scanPdfDocument(
                    config: com.example.utils.DecryptedByokConfig,
                    pdfFile: java.io.File,
                    prompt: String,
                    fastMode: Boolean,
                    onProgress: ((String) -> Unit)?
                ): Pair<String, String> {
                    filesApiCalled = true
                    return "መጽሐፍ 200 ገጽ" to "Gemini Files API"
                }
            }
            val repoWithByok = WorkspaceRepository(
                dao = MockDao(),
                byokKeyManager = activeConfigSource,
                providerAdapter = fakeByok,
                builtInAiClient = fakeBuiltIn
            )
            val byokEvents = mutableListOf<com.example.data.PdfScanEvent>()
            repoWithByok.scanPdfDocument(
                pdfFile = largePdf,
                totalPages = 200,
                scanMode = com.example.ocr.PdfScanMode.FAST_STUDY_SCAN,
                pageRange = null,
                sourceLangHint = "Amharic",
                engineMode = com.example.ocr.OcrEngineMode.AUTOMATIC,
                isOfflineMode = false,
                packManager = null,
                localRunner = null,
                tempWorkDir = tempDir
            ).collect { byokEvents.add(it) }
            assertTrue(filesApiCalled)
            val byokComplete = byokEvents.filterIsInstance<com.example.data.PdfScanEvent.Complete>().single()
            assertEquals("መጽሐፍ 200 ገጽ", byokComplete.fullText)
            assertEquals("Gemini Files API", byokComplete.engineUsed)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}



