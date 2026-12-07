package com.example.data

import com.example.ai.BuiltInGeminiAiClient
import com.example.ai.FirebaseAiService
import com.example.data.api.ByokNetworkClient
import com.example.data.api.ByokProviderAdapter
import com.example.data.api.KeyValidationResult
import com.example.data.api.TransientByokException
import com.example.data.db.ChatMessage
import com.example.data.db.FlashcardMasteryEntity
import com.example.data.db.QuizScoreEntity
import com.example.data.db.TranscriptionSession
import com.example.data.db.VoiceRecordingEntity
import com.example.data.db.WorkspaceDao
import com.example.utils.AudioChunk
import com.example.utils.AudioChunker
import com.example.utils.ByokConfigSource
import com.example.utils.ByokProvider
import com.example.utils.KeystoreCryptoManager
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import retrofit2.HttpException
import java.io.File
import java.net.SocketTimeoutException

@JsonClass(generateAdapter = true)
data class StructuredScriptPayload(
    val originalLanguage: String = "",
    val transcription: String = ""
)

data class OcrResult(
    val originalLanguage: String = "",
    val transcription: String = "",
    val translation: String = "",
    val error: String? = null
)

class WorkspaceRepository(
    private val dao: WorkspaceDao,
    private val byokKeyManager: ByokConfigSource? = null,
    private val providerAdapter: ByokNetworkClient = ByokProviderAdapter(),
    private val builtInAiClient: BuiltInGeminiAiClient = FirebaseAiService()
) {
    companion object {
        private const val MAX_INLINE_MEDIA_BYTES = 19 * 1024 * 1024L
        private const val TRANSLATION_TEMPERATURE = 0.15f
        private const val TRANSLATION_ENGLISH_SYSTEM_PROMPT =
            "You are an expert Amharic, Tigrinya, Oromo, Somali, and Ethiopic-to-English translator. " +
                "Translate faithfully and fluently into clean, natural modern English, preserving idiomatic meaning and tone. " +
                "Output ONLY the clean English translation text itself—never include commentary, notes, literal breakdowns, transliterations, prefixes, or markdown formatting."
        private const val CHAT_SYSTEM_INSTRUCTION =
            "You are an Ethiopian Languages Tutor & Study Workspace Assistant. Your job is to assist users in studying and learning Amharic, Tigrinya, Oromo, Somali, and other local languages. Answer study notes, explain vocabulary, or help with quizzes. Be encouraging, precise, and use proper Ge'ez/Latin script. CRITICAL: Do NOT use any asterisks (*) for formatting, bold, headers, list bullets, or emphasis. Return only clean and neatly formatted plain text with spaces or standard unicode bullets (like •)."
    }

    private fun buildTranslationSystemInstruction(targetLang: String): String {
        val cleanTarget = targetLang.trim()
        return if (cleanTarget.isBlank() || cleanTarget.equals("English", ignoreCase = true) || cleanTarget.equals("None", ignoreCase = true)) {
            TRANSLATION_ENGLISH_SYSTEM_PROMPT
        } else {
            "You are an expert multilingual translator specializing in Ethiopian languages (Amharic, Tigrinya, Oromo, Somali). " +
                "Translate faithfully into clear, natural $cleanTarget, preserving idioms and using proper native script (Ge'ez/Ethiopic script for Amharic and Tigrinya, never romanize). " +
                "Output ONLY the clean translated text itself—never add commentary, prefixes, or markdown formatting."
        }
    }

    // Local DB Observables & Mutations
    val allTranscriptions: Flow<List<TranscriptionSession>> = dao.getAllTranscriptions()
    val allChatMessages: Flow<List<ChatMessage>> = dao.getAllChatMessages()

    suspend fun saveTranscription(session: TranscriptionSession): Long {
        return dao.insertTranscription(session)
    }

    suspend fun deleteTranscription(id: Int) {
        dao.deleteTranscriptionById(id)
    }

    suspend fun addChatMessage(role: String, text: String) {
        dao.insertChatMessage(ChatMessage(role = role, text = text))
    }

    suspend fun clearChat() {
        dao.clearChatHistory()
    }

    // Flashcard mastery persistence
    val allFlashcardMastery: Flow<List<FlashcardMasteryEntity>> = dao.getAllFlashcardMastery()

    suspend fun setFlashcardMastery(cardId: Int, isMastered: Boolean) {
        dao.setFlashcardMastery(
            FlashcardMasteryEntity(
                cardId = cardId,
                isMastered = isMastered,
                lastUpdated = System.currentTimeMillis()
            )
        )
    }

    // Quiz scores persistence
    val allQuizScores: Flow<List<QuizScoreEntity>> = dao.getAllQuizScores()
    val latestQuizScore: Flow<QuizScoreEntity?> = dao.getLatestQuizScore()
    val bestQuizScore: Flow<Int?> = dao.getBestQuizScore()

    suspend fun recordQuizScore(score: Int, total: Int): Long {
        return dao.insertQuizScore(
            QuizScoreEntity(
                score = score,
                totalQuestions = total,
                percentage = if (total > 0) (score * 100) / total else 0
            )
        )
    }

    // Voice recordings library persistence
    val allVoiceRecordings: Flow<List<VoiceRecordingEntity>> = dao.getAllVoiceRecordings()

    suspend fun saveVoiceRecording(recording: VoiceRecordingEntity): Long {
        return dao.insertVoiceRecording(recording)
    }

    suspend fun renameVoiceRecording(id: Int, newName: String) {
        dao.renameVoiceRecording(id, newName)
    }

    suspend fun deleteVoiceRecording(id: Int) {
        dao.deleteVoiceRecordingById(id)
    }

    suspend fun deleteVoiceRecordingByPath(filePath: String) {
        dao.deleteVoiceRecordingByPath(filePath)
    }

    suspend fun getVoiceRecordingByPath(filePath: String): VoiceRecordingEntity? {
        return dao.getVoiceRecordingByPath(filePath)
    }

    // Sync-aware Room helpers
    suspend fun getAllTranscriptionsOnce(): List<TranscriptionSession> = dao.getAllTranscriptionsOnce()
    suspend fun getTranscriptionById(id: Int): TranscriptionSession? = dao.getTranscriptionById(id)
    suspend fun getTranscriptionByCloudId(cloudId: String): TranscriptionSession? = dao.getTranscriptionByCloudId(cloudId)
    suspend fun softDeleteTranscription(id: Int, updatedAt: Long) = dao.softDeleteTranscriptionById(id, updatedAt)

    suspend fun getAllChatMessagesOnce(): List<ChatMessage> = dao.getAllChatMessagesOnce()
    suspend fun getChatMessageByCloudId(cloudId: String): ChatMessage? = dao.getChatMessageByCloudId(cloudId)
    suspend fun insertRawChatMessage(message: ChatMessage) = dao.insertChatMessage(message)
    suspend fun softDeleteAllChatMessages() = dao.softDeleteAllChatMessages()

    suspend fun getAllFlashcardMasteryOnce(): List<FlashcardMasteryEntity> = dao.getAllFlashcardMasteryOnce()
    suspend fun setFlashcardMasteryEntity(entity: FlashcardMasteryEntity) = dao.setFlashcardMastery(entity)

    suspend fun getAllQuizScoresOnce(): List<QuizScoreEntity> = dao.getAllQuizScoresOnce()
    suspend fun getQuizScoreByCloudId(cloudId: String): QuizScoreEntity? = dao.getQuizScoreByCloudId(cloudId)
    suspend fun insertRawQuizScore(score: QuizScoreEntity): Long = dao.insertQuizScore(score)

    suspend fun getAllVoiceRecordingsOnce(): List<VoiceRecordingEntity> = dao.getAllVoiceRecordingsOnce()
    suspend fun getVoiceRecordingByCloudId(cloudId: String): VoiceRecordingEntity? = dao.getVoiceRecordingByCloudId(cloudId)
    suspend fun softDeleteVoiceRecording(id: Int, updatedAt: Long) = dao.softDeleteVoiceRecordingById(id, updatedAt)
    suspend fun softDeleteVoiceRecordingByPath(filePath: String, updatedAt: Long) = dao.softDeleteVoiceRecordingByPath(filePath, updatedAt)

    suspend fun clearForeignAccountCache(activeUid: String) {
        dao.deleteForeignTranscriptions(activeUid)
        dao.deleteForeignChatMessages(activeUid)
        dao.deleteForeignFlashcards(activeUid)
        dao.deleteForeignQuizScores(activeUid)
        dao.deleteForeignVoiceRecordings(activeUid)
    }

    // BYOK Validation
    suspend fun validateByokKey(provider: ByokProvider, apiKey: String, modelId: String): KeyValidationResult {
        return providerAdapter.validateKey(provider, apiKey, modelId)
    }

    // Fast Multimodal Audio Transcription ONLY (no automatic translation; automatically splits long/large recordings)
    suspend fun transcribeAndDetectAudio(
        audioFile: File,
        sourceLangHint: String = "Auto-Detect",
        onProgress: ((String) -> Unit)? = null
    ): OcrResult {
        val config = byokKeyManager?.getActiveDecryptedConfig()
        if (config != null && !config.provider.supportsMultimodal) {
            return OcrResult(error = "${config.provider.displayName} active key supports text chat, OCR & translation. Clear BYOK override to use built-in Gemini AI or select a Google Gemini BYOK key for audio transcription.")
        }
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return OcrResult(error = "Audio file is empty or missing.")
        }

        val chunks: List<AudioChunk> = try {
            AudioChunker.splitIfNeeded(audioFile, audioFile.parentFile)
        } catch (e: Exception) {
            return OcrResult(error = e.message ?: "Unable to prepare audio for transcription.")
        }
        if (chunks.isEmpty()) {
            return OcrResult(error = "Audio file is empty or unreadable.")
        }

        val hintClause = if (sourceLangHint.isNotBlank() && sourceLangHint != "Auto-Detect") {
            "Language hint: $sourceLangHint (verify from audio)."
        } else {
            "Detect the spoken language automatically (e.g. Amharic, Tigrinya, Oromo, Somali, English)."
        }

        val basePrompt = """
            Transcribe this audio fast and accurately. Do NOT translate.
            $hintClause
            Use proper native script (e.g. Ge'ez/Ethiopic script for Amharic or Tigrinya, never romanize).
            Output ONLY raw JSON:
            {"originalLanguage":"<language>","transcription":"<native-script transcription>"}
        """.trimIndent()

        var detectedLanguage = ""
        val combinedTranscript = mutableListOf<String>()

        try {
            for (chunk in chunks) {
                if (chunk.totalParts > 1) {
                    onProgress?.invoke("Transcribing part ${chunk.partIndex} of ${chunk.totalParts}...")
                }
                val chunkPrompt = if (chunk.totalParts > 1) {
                    "$basePrompt\nThis is segment ${chunk.partIndex} of ${chunk.totalParts} from a longer recording; transcribe all spoken words in this segment continuously."
                } else {
                    basePrompt
                }

                val chunkResult = transcribeSingleAudioFile(
                    audioFile = chunk.file,
                    prompt = chunkPrompt,
                    config = config
                )
                if (chunkResult.error != null) {
                    val partPrefix = if (chunk.totalParts > 1) {
                        "Part ${chunk.partIndex}/${chunk.totalParts} failed: "
                    } else {
                        ""
                    }
                    return OcrResult(error = "$partPrefix${chunkResult.error}")
                }
                if (detectedLanguage.isBlank() && chunkResult.originalLanguage.isNotBlank()) {
                    detectedLanguage = chunkResult.originalLanguage
                }
                if (chunkResult.transcription.isNotBlank()) {
                    combinedTranscript.add(chunkResult.transcription)
                }
            }
            return OcrResult(
                originalLanguage = detectedLanguage.ifBlank { "Detected Spoken Language" },
                transcription = combinedTranscript.joinToString("\n\n"),
                translation = ""
            )
        } finally {
            chunks.filter { it.isTemporary }.forEach { chunk ->
                try {
                    if (chunk.file.exists()) chunk.file.delete()
                } catch (_: Exception) {}
            }
        }
    }

    private fun isTransientByokFailure(error: Throwable): Boolean {
        if (error is TransientByokException || error is UnsupportedOperationException) {
            return true
        }
        if (error is SocketTimeoutException) return true
        if (error is HttpException) {
            val code = error.code()
            return code == 404 || code == 429 || code in 500..504
        }
        val msg = error.message.orEmpty().lowercase()
        if (msg.contains("400") ||
            msg.contains("401") ||
            msg.contains("403") ||
            msg.contains("authentication failed") ||
            msg.contains("does not support")
        ) {
            return false
        }
        return msg.contains("503") ||
            msg.contains("502") ||
            msg.contains("504") ||
            msg.contains("500") ||
            msg.contains("429") ||
            msg.contains("timed out") ||
            msg.contains("timeout") ||
            msg.contains("temporarily busy") ||
            msg.contains("temporarily unavailable") ||
            msg.contains("high demand") ||
            msg.contains("overloaded")
    }

    private suspend fun <T> executeWithByokFallback(
        config: com.example.utils.DecryptedByokConfig?,
        byokBlock: suspend (com.example.utils.DecryptedByokConfig) -> T,
        builtInBlock: suspend () -> T
    ): T {
        if (config == null) {
            return builtInBlock()
        }
        return try {
            byokBlock(config)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (isTransientByokFailure(e)) {
                builtInBlock()
            } else {
                throw e
            }
        }
    }

    private suspend fun transcribeSingleAudioFile(
        audioFile: File,
        prompt: String,
        config: com.example.utils.DecryptedByokConfig?
    ): OcrResult {
        val audioBytes = try {
            audioFile.readBytes()
        } catch (e: Exception) {
            return OcrResult(error = "Error reading audio file: ${e.message}")
        }

        val ext = audioFile.extension.lowercase()
        val mimeType = when (ext) {
            "mp3" -> "audio/mp3"
            "wav" -> "audio/wav"
            "m4a" -> "audio/m4a"
            "aac" -> "audio/aac"
            "ogg" -> "audio/ogg"
            else -> "audio/mp4"
        }

        if (config == null) {
            return try {
                val jsonText = builtInAiClient.transcribeAudio(audioBytes, mimeType, prompt)
                parseStructuredScriptJson(jsonText, defaultLanguage = "Detected Spoken Language")
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                OcrResult(error = e.message ?: "Audio transcription failed.")
            }
        }

        return try {
            val jsonText = providerAdapter.transcribeAudio(
                config = config,
                audioBytes = audioBytes,
                mimeType = mimeType,
                prompt = prompt
            )
            parseScriptOnlyJson(jsonText, defaultLanguage = "Detected Spoken Language")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (isTransientByokFailure(e)) {
                return try {
                    val fallbackJson = builtInAiClient.transcribeAudio(audioBytes, mimeType, prompt)
                    parseStructuredScriptJson(fallbackJson, defaultLanguage = "Detected Spoken Language")
                } catch (ce: CancellationException) {
                    throw ce
                } catch (fallbackErr: Exception) {
                    val primaryMsg = e.message ?: "BYOK audio transcription temporarily unavailable."
                    val fallbackMsg = fallbackErr.message ?: "Built-in Gemini fallback failed."
                    val sanitized = "$primaryMsg ($fallbackMsg)".replace(config.apiKey, "[REDACTED]")
                    OcrResult(error = sanitized)
                }
            }
            val sanitized = (e.message ?: "Network error").replace(config.apiKey, "[REDACTED]")
            OcrResult(error = "Audio Transcription Error: $sanitized")
        }
    }

    suspend fun transcribeAudio(audioFile: File): String {
        val result = transcribeAndDetectAudio(audioFile)
        return result.error?.let { "Error: $it" } ?: result.transcription
    }

    suspend fun translateText(text: String): String {
        val systemPrompt = buildTranslationSystemInstruction("English")
        val prompt = "Translate the following text into clean, natural English:\n\n$text"
        val config = byokKeyManager?.getActiveDecryptedConfig()
        return executeWithByokFallback(
            config = config,
            byokBlock = { activeConfig ->
                providerAdapter.generateText(
                    config = activeConfig,
                    systemInstruction = systemPrompt,
                    messages = listOf("user" to prompt)
                ).trim()
            },
            builtInBlock = {
                builtInAiClient.generateText(
                    systemInstruction = systemPrompt,
                    messages = listOf("user" to prompt),
                    temperature = TRANSLATION_TEMPERATURE
                ).trim()
            }
        )
    }

    suspend fun translateEthiopianText(text: String, sourceLang: String, targetLang: String): String {
        val effectiveTarget = if (targetLang.isBlank() || targetLang.equals("None", ignoreCase = true)) "English" else targetLang
        val systemPrompt = buildTranslationSystemInstruction(effectiveTarget)
        val prompt = "Source language hint: $sourceLang\nTarget language: $effectiveTarget\n\n$text"

        val config = byokKeyManager?.getActiveDecryptedConfig()
        return executeWithByokFallback(
            config = config,
            byokBlock = { activeConfig ->
                providerAdapter.generateText(
                    config = activeConfig,
                    systemInstruction = systemPrompt,
                    messages = listOf("user" to prompt)
                ).trim()
            },
            builtInBlock = {
                builtInAiClient.generateText(
                    systemInstruction = systemPrompt,
                    messages = listOf("user" to prompt),
                    temperature = TRANSLATION_TEMPERATURE
                ).trim()
            }
        )
    }

    // Fast Multimodal Visual OCR ONLY (no automatic translation; translation is strictly on user click)
    suspend fun performOcrOnImage(imageFile: File, sourceLangHint: String = "Auto-Detect"): OcrResult {
        if (!imageFile.exists() || imageFile.length() == 0L) {
            return OcrResult(error = "Selected image file is empty or missing.")
        }
        if (imageFile.length() > MAX_INLINE_MEDIA_BYTES) {
            return OcrResult(error = "Image exceeds 18 MB limit. Please pick a smaller image.")
        }

        val imageBytes = try {
            imageFile.readBytes()
        } catch (e: Exception) {
            return OcrResult(error = "Error reading image file: ${e.message}")
        }

        val ext = imageFile.extension.lowercase()
        val mimeType = if (ext == "png") "image/png" else "image/jpeg"

        val hintClause = if (sourceLangHint.isNotBlank() && sourceLangHint != "Auto-Detect") {
            "Expected script/language hint: $sourceLangHint (verify from image)."
        } else {
            "Detect the language/script automatically (e.g. Amharic, Tigrinya, Oromo, Somali, English)."
        }

        val prompt = """
            Extract all visible printed or handwritten text from this image accurately. Do NOT translate.
            $hintClause
            Preserve native script (use Ge'ez/Amharic script for Amharic/Tigrinya; never romanize).
            Output ONLY raw JSON:
            {"originalLanguage":"<language>","transcription":"<extracted text>"}
        """.trimIndent()

        val config = byokKeyManager?.getActiveDecryptedConfig()
        if (config == null) {
            return try {
                val rawJson = builtInAiClient.performImageOcr(imageBytes, mimeType, prompt)
                parseStructuredScriptJson(rawJson, defaultLanguage = "Detected Script")
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                OcrResult(error = e.message ?: "OCR failed.")
            }
        }

        val base64Bytes = KeystoreCryptoManager.SafeBase64.encodeToString(imageBytes)

        return try {
            val rawResponse = providerAdapter.performImageOcr(
                config = config,
                base64Image = base64Bytes,
                mimeType = mimeType,
                prompt = prompt
            )
            parseScriptOnlyJson(rawResponse, defaultLanguage = "Detected Script")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (isTransientByokFailure(e)) {
                return try {
                    val rawJson = builtInAiClient.performImageOcr(imageBytes, mimeType, prompt)
                    parseStructuredScriptJson(rawJson, defaultLanguage = "Detected Script")
                } catch (ce: CancellationException) {
                    throw ce
                } catch (fallbackErr: Exception) {
                    val primaryMsg = e.message ?: "BYOK OCR temporarily unavailable."
                    val fallbackMsg = fallbackErr.message ?: "Built-in Gemini OCR fallback failed."
                    val sanitized = "$primaryMsg ($fallbackMsg)".replace(config.apiKey, "[REDACTED]")
                    OcrResult(error = sanitized)
                }
            }
            val sanitized = (e.message ?: "Network error").replace(config.apiKey, "[REDACTED]")
            OcrResult(error = "OCR Error: $sanitized")
        }
    }

    suspend fun analyzeStudyText(text: String, sourceLang: String): String {
        val prompt = """
            Provide a concise study breakdown for this $sourceLang text:
            1. Key vocabulary words (native script + gloss)
            2. Notable verb/noun structure or grammar pattern
            Do not use asterisks (*); use clean unicode bullets (•). Keep it brief and accurate.

            Text:
            $text
        """.trimIndent()
        val systemPrompt = "You are a concise Ethiopian language study assistant. Avoid asterisks (*)."

        val config = byokKeyManager?.getActiveDecryptedConfig()
        return executeWithByokFallback(
            config = config,
            byokBlock = { activeConfig ->
                providerAdapter.generateText(
                    config = activeConfig,
                    systemInstruction = systemPrompt,
                    messages = listOf("user" to prompt)
                ).replace("*", "")
            },
            builtInBlock = {
                builtInAiClient.generateText(
                    systemInstruction = systemPrompt,
                    messages = listOf("user" to prompt)
                ).replace("*", "")
            }
        )
    }

    private val scriptPayloadAdapter by lazy {
        Moshi.Builder().build().adapter(StructuredScriptPayload::class.java)
    }

    // Direct JSON parsing for Firebase AI responseSchema structured responses (no regex/fence stripping)
    private fun parseStructuredScriptJson(rawJson: String, defaultLanguage: String): OcrResult {
        return try {
            val payload = scriptPayloadAdapter.fromJson(rawJson)
            val lang = payload?.originalLanguage?.trim()?.ifBlank { defaultLanguage } ?: defaultLanguage
            val trans = payload?.transcription?.trim().orEmpty()
            if (trans.isBlank()) {
                OcrResult(error = "Model returned empty extracted text.")
            } else {
                OcrResult(originalLanguage = lang, transcription = trans, translation = "")
            }
        } catch (e: Exception) {
            OcrResult(error = "Failed to parse structured AI response: ${e.message}")
        }
    }

    private fun parseScriptOnlyJson(rawText: String, defaultLanguage: String): OcrResult {
        var cleanJson = rawText.trim()
        if (cleanJson.startsWith("```")) {
            cleanJson = cleanJson
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
        }
        return try {
            val jsonObj = org.json.JSONObject(cleanJson)
            val lang = jsonObj.optString("originalLanguage", defaultLanguage).ifBlank { defaultLanguage }
            val trans = jsonObj.optString("transcription", "").trim()
            OcrResult(
                originalLanguage = lang,
                transcription = if (trans.isNotBlank()) trans else cleanJson,
                translation = ""
            )
        } catch (_: Exception) {
            val langRegex = "\"originalLanguage\"\\s*:\\s*\"([^\"]+)\"".toRegex()
            val transRegex = "\"transcription\"\\s*:\\s*\"([\\s\\S]*?)\"\\s*(?:,|\\})".toRegex()
            val lang = langRegex.find(cleanJson)?.groupValues?.get(1) ?: defaultLanguage
            val trans = transRegex.find(cleanJson)?.groupValues?.get(1)
                ?.replace("\\n", "\n")
                ?.replace("\\\"", "\"")
                ?.trim()
                ?: cleanJson
            OcrResult(originalLanguage = lang, transcription = trans, translation = "")
        }
    }

    private fun buildChatMessagesPayload(
        currentMessage: String,
        history: List<ChatMessage>
    ): List<Pair<String, String>> {
        val mappedMessages = mutableListOf<Pair<String, String>>()
        var lastRole: String? = null

        for (msg in history) {
            val text = msg.text.trim()
            if (text.isBlank() ||
                text.startsWith("Error:") ||
                text.startsWith("Connection Error:") ||
                text.startsWith("Sorry, I had trouble generating a reply.")
            ) {
                continue
            }
            val role = if (msg.role == "user") "user" else "model"
            if (role == lastRole && mappedMessages.isNotEmpty()) {
                val lastIdx = mappedMessages.lastIndex
                val prevText = mappedMessages[lastIdx].second
                mappedMessages[lastIdx] = role to "$prevText\n$text"
            } else {
                mappedMessages.add(role to text)
                lastRole = role
            }
        }

        if (lastRole == "user" && mappedMessages.isNotEmpty()) {
            val lastIdx = mappedMessages.lastIndex
            val prevText = mappedMessages[lastIdx].second
            if (!prevText.contains(currentMessage.trim())) {
                mappedMessages[lastIdx] = "user" to "$prevText\n${currentMessage.trim()}"
            }
        } else {
            mappedMessages.add("user" to currentMessage.trim())
        }

        while (mappedMessages.isNotEmpty() && mappedMessages.first().first != "user") {
            mappedMessages.removeAt(0)
        }
        return mappedMessages
    }

    suspend fun generateChatResponse(currentMessage: String, history: List<ChatMessage>): String {
        val mappedMessages = buildChatMessagesPayload(currentMessage, history)

        val config = byokKeyManager?.getActiveDecryptedConfig()
        return executeWithByokFallback(
            config = config,
            byokBlock = { activeConfig ->
                providerAdapter.generateText(
                    config = activeConfig,
                    systemInstruction = CHAT_SYSTEM_INSTRUCTION,
                    messages = mappedMessages
                ).replace("*", "")
            },
            builtInBlock = {
                builtInAiClient.generateText(
                    systemInstruction = CHAT_SYSTEM_INSTRUCTION,
                    messages = mappedMessages
                ).replace("*", "")
            }
        )
    }

    fun generateChatResponseStream(currentMessage: String, history: List<ChatMessage>): Flow<String> {
        val mappedMessages = buildChatMessagesPayload(currentMessage, history)
        val config = byokKeyManager?.getActiveDecryptedConfig()
        if (config == null) {
            return builtInAiClient.generateTextStream(
                systemInstruction = CHAT_SYSTEM_INSTRUCTION,
                messages = mappedMessages
            ).map { chunk -> chunk.replace("*", "") }
        }

        return flow {
            try {
                val reply = providerAdapter.generateText(
                    config = config,
                    systemInstruction = CHAT_SYSTEM_INSTRUCTION,
                    messages = mappedMessages
                )
                emit(reply.replace("*", ""))
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (!isTransientByokFailure(e)) {
                    throw e
                }
                emitAll(
                    builtInAiClient.generateTextStream(
                        systemInstruction = CHAT_SYSTEM_INSTRUCTION,
                        messages = mappedMessages
                    ).map { chunk -> chunk.replace("*", "") }
                )
            }
        }
    }
}
