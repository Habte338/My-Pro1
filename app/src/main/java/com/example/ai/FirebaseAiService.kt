package com.example.ai

import android.util.Log
import com.example.audio.GeminiSpeechConfig
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

interface BuiltInGeminiAiClient {
    suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String, prompt: String): String
    suspend fun performImageOcr(imageBytes: ByteArray, mimeType: String, prompt: String): String
    suspend fun generateText(
        systemInstruction: String?,
        messages: List<Pair<String, String>>,
        temperature: Float? = null
    ): String

    fun generateTextStream(
        systemInstruction: String?,
        messages: List<Pair<String, String>>,
        temperature: Float? = null
    ): Flow<String> = flow {
        emit(generateText(systemInstruction, messages, temperature))
    }

    suspend fun synthesizeSpeech(
        prompt: String,
        voiceName: String
    ): Pair<ByteArray, String> {
        throw UnsupportedOperationException("Built-in Gemini TTS is not supported in this test client.")
    }

    fun scanPdfDocumentStream(
        pdfBytes: ByteArray,
        prompt: String,
        fastMode: Boolean = true
    ): Flow<String> = flow {
        throw UnsupportedOperationException("Built-in Gemini PDF scanning is not supported in this test client.")
    }
}

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|500|502|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")

internal fun isTransientHighDemandError(error: Throwable): Boolean {
    if (error is TimeoutCancellationException) {
        return true
    }
    if (error is CancellationException) {
        return false
    }
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 6) {
        if (current is TimeoutCancellationException ||
            current is RequestTimeoutException ||
            current is QuotaExceededException
        ) {
            return true
        }
        val msg = (current.message ?: current.localizedMessage).orEmpty().lowercase()
        if (msg.contains("app check") || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)) {
            return false
        }
        if (current is ServerException) {
            return true
        }
        if (msg.contains("high demand") ||
            msg.contains("temporarily unavailable") ||
            msg.contains("service unavailable") ||
            msg.contains("temporarily busy") ||
            msg.contains("overloaded") ||
            msg.contains("resource_exhausted") ||
            msg.contains("resource exhausted") ||
            msg.contains("try again later") ||
            msg.contains("too many requests") ||
            msg.contains("rate limit") ||
            msg.contains("quota") ||
            msg.contains("deadline exceeded") ||
            msg.contains("timed out") ||
            msg.contains("timeout") ||
            msg.contains("internal error") ||
            msg.contains("bad gateway") ||
            TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)
        ) {
            return true
        }
        current = current.cause
        depth++
    }
    return false
}

internal suspend fun <T> runWithHighDemandFallback(
    primaryModel: String,
    fallbackModel: String,
    retryDelayMs: Long,
    primaryTimeoutMs: Long = 25_000L,
    fallbackTimeoutMs: Long = 35_000L,
    tertiaryModel: String = "",
    onWarn: (String, Throwable) -> Unit = { _, _ -> },
    execute: suspend (activeModelName: String) -> T
): T {
    val models = listOf(primaryModel, fallbackModel, tertiaryModel)
        .filter { it.isNotBlank() }
        .distinct()

    var lastError: Exception? = null
    for ((index, model) in models.withIndex()) {
        val timeoutMs = if (index == 0) primaryTimeoutMs else fallbackTimeoutMs
        val hasNextModel = index < models.lastIndex
        try {
            return withTimeout(timeoutMs) {
                execute(model)
            }
        } catch (timeoutErr: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            lastError = timeoutErr
            if (!hasNextModel) throw timeoutErr
            onWarn("Model $model timed out after ${timeoutMs}ms; failing over to ${models[index + 1]}", timeoutErr)
        } catch (ce: CancellationException) {
            throw ce
        } catch (firstErr: Exception) {
            if (!isTransientHighDemandError(firstErr)) {
                throw firstErr
            }
            lastError = firstErr
            onWarn("Model $model experienced transient load; retrying in ${retryDelayMs}ms", firstErr)
            if (retryDelayMs > 0L) {
                delay(retryDelayMs)
            }
            try {
                return withTimeout(timeoutMs) {
                    execute(model)
                }
            } catch (retryTimeoutErr: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastError = retryTimeoutErr
                if (!hasNextModel) throw retryTimeoutErr
                onWarn("Model $model timed out on retry; failing over to ${models[index + 1]}", retryTimeoutErr)
            } catch (ce: CancellationException) {
                throw ce
            } catch (retryErr: Exception) {
                if (!isTransientHighDemandError(retryErr) || !hasNextModel) {
                    throw retryErr
                }
                lastError = retryErr
                onWarn("Model $model still overloaded; failing over to ${models[index + 1]}", retryErr)
            }
        }
    }
    throw lastError ?: IllegalStateException("No Gemini models configured.")
}

internal fun runStreamWithHighDemandFallback(
    primaryModel: String,
    fallbackModel: String,
    retryDelayMs: Long,
    primaryTimeoutMs: Long = 25_000L,
    fallbackTimeoutMs: Long = 35_000L,
    tertiaryModel: String = "",
    onWarn: (String, Throwable) -> Unit = { _, _ -> },
    openStream: (activeModelName: String) -> Flow<String>
): Flow<String> = flow {
    suspend fun collectAndEmit(
        targetModel: String,
        timeoutMs: Long,
        onChunkEmitted: () -> Unit
    ): Boolean {
        var emittedAny = false
        withTimeout(timeoutMs) {
            openStream(targetModel).collect { chunk ->
                if (chunk.isNotEmpty()) {
                    emittedAny = true
                    onChunkEmitted()
                    emit(chunk)
                }
            }
        }
        return emittedAny
    }

    val models = listOf(primaryModel, fallbackModel, tertiaryModel)
        .filter { it.isNotBlank() }
        .distinct()

    var streamedAny = false
    var lastError: Exception? = null
    for ((index, model) in models.withIndex()) {
        val timeoutMs = if (index == 0) primaryTimeoutMs else fallbackTimeoutMs
        val hasNextModel = index < models.lastIndex
        try {
            val completedWithData = collectAndEmit(model, timeoutMs) { streamedAny = true }
            if (!completedWithData) {
                throw IllegalStateException("Gemini returned an empty streaming response.")
            }
            return@flow
        } catch (timeoutErr: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            if (streamedAny || !hasNextModel) {
                throw timeoutErr
            }
            lastError = timeoutErr
            onWarn("Streaming model $model timed out after ${timeoutMs}ms; failing over to ${models[index + 1]}", timeoutErr)
        } catch (ce: CancellationException) {
            throw ce
        } catch (firstErr: Exception) {
            if (streamedAny || !isTransientHighDemandError(firstErr)) {
                throw firstErr
            }
            lastError = firstErr
            onWarn("Streaming model $model experienced transient load; retrying in ${retryDelayMs}ms", firstErr)
            if (retryDelayMs > 0L) {
                delay(retryDelayMs)
            }
            try {
                val completedRetryWithData = collectAndEmit(model, timeoutMs) { streamedAny = true }
                if (!completedRetryWithData) {
                    throw IllegalStateException("Gemini returned an empty streaming response.")
                }
                return@flow
            } catch (retryTimeoutErr: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                if (streamedAny || !hasNextModel) {
                    throw retryTimeoutErr
                }
                lastError = retryTimeoutErr
                onWarn("Streaming model $model timed out on retry; failing over to ${models[index + 1]}", retryTimeoutErr)
            } catch (ce: CancellationException) {
                throw ce
            } catch (retryErr: Exception) {
                if (streamedAny || !isTransientHighDemandError(retryErr) || !hasNextModel) {
                    throw retryErr
                }
                lastError = retryErr
                onWarn("Streaming model $model still overloaded; failing over to ${models[index + 1]}", retryErr)
            }
        }
    }
    throw lastError ?: IllegalStateException("No Gemini models configured.")
}

/**
 * Built-in Gemini AI client powered by Firebase AI Logic (Firebase.ai) and App Check.
 * Uses gemini-4-hydrogen (ThinkingLevel.LOW) with streaming and automatic failover across
 * gemini-3.5-flash-lite (ThinkingLevel.MINIMAL) and gemini-3.8-flash on timeouts or HTTP 503/429.
 * Requires no bundled GEMINI_API_KEY in source, BuildConfig, or .env.
 */
class FirebaseAiService(
    private val modelName: String = DEFAULT_MODEL,
    private val fallbackModelName: String = FALLBACK_MODEL,
    private val retryDelayMs: Long = RETRY_DELAY_MS,
    private val backupModelName: String = BACKUP_MODEL
) : BuiltInGeminiAiClient {

    companion object {
        private const val TAG = "FirebaseAiService"
        const val DEFAULT_MODEL = "gemini-4-hydrogen"
        const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        const val BACKUP_MODEL = "gemini-3.8-flash"
        private const val RETRY_DELAY_MS = 1_200L
        internal const val PRIMARY_TIMEOUT_MS = 25_000L
        internal const val FALLBACK_TIMEOUT_MS = 35_000L
        internal const val AUDIO_PRIMARY_TIMEOUT_MS = 90_000L
        internal const val AUDIO_FALLBACK_TIMEOUT_MS = 120_000L
        internal const val TTS_PRIMARY_TIMEOUT_MS = 20_000L
        internal const val TTS_FALLBACK_TIMEOUT_MS = 30_000L
        internal const val PDF_PRIMARY_TIMEOUT_MS = 45_000L
        internal const val PDF_FALLBACK_TIMEOUT_MS = 60_000L
    }

    private val scriptExtractionSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "originalLanguage" to Schema.string(description = "Detected primary language name"),
                "transcription" to Schema.string(description = "Extracted text in native script")
            )
        )
    }

    private val structuredScriptModel by lazy {
        createStructuredModel(modelName)
    }

    private val fallbackStructuredScriptModel by lazy {
        createStructuredModel(fallbackModelName)
    }

    private val textModel by lazy {
        createTextModel(modelName, systemInstruction = null, temperature = null)
    }

    private val fallbackTextModel by lazy {
        createTextModel(fallbackModelName, systemInstruction = null, temperature = null)
    }

    private fun resolveThinkingLevel(targetModelName: String): ThinkingLevel =
        if (targetModelName == FALLBACK_MODEL) ThinkingLevel.MINIMAL else ThinkingLevel.LOW

    private fun createStructuredModel(targetModelName: String) =
        Firebase.ai.generativeModel(
            modelName = targetModelName,
            generationConfig = generationConfig {
                temperature = 0.1f
                maxOutputTokens = 8192
                responseMimeType = "application/json"
                responseSchema = scriptExtractionSchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = resolveThinkingLevel(targetModelName)
                }
            }
        )

    private fun createTextModel(
        targetModelName: String,
        systemInstruction: String?,
        temperature: Float?,
        maxTokens: Int = 4096
    ) =
        Firebase.ai.generativeModel(
            modelName = targetModelName,
            generationConfig = generationConfig {
                maxOutputTokens = maxTokens
                if (temperature != null) this.temperature = temperature
                thinkingConfig = thinkingConfig {
                    thinkingLevel = resolveThinkingLevel(targetModelName)
                }
            },
            systemInstruction = systemInstruction?.let { content { text(it) } }
        )

    @OptIn(PublicPreviewAPI::class)
    private fun createTtsModel(targetModelName: String, voiceName: String) =
        Firebase.ai.generativeModel(
            modelName = targetModelName,
            // Gemini 3.8 TTS models reject temperature, topK, topP, and maxOutputTokens with HTTP 400.
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
                speechConfig = SpeechConfig(voice = Voice(voiceName))
            }
        )

    private fun resolveStructuredModel(targetModelName: String) =
        when (targetModelName) {
            modelName -> structuredScriptModel
            fallbackModelName -> fallbackStructuredScriptModel
            else -> createStructuredModel(targetModelName)
        }

    private fun resolveModel(targetModelName: String, systemInstruction: String?, temperature: Float?) =
        if (systemInstruction.isNullOrBlank() && temperature == null) {
            when (targetModelName) {
                modelName -> textModel
                fallbackModelName -> fallbackTextModel
                else -> createTextModel(targetModelName, null, null)
            }
        } else {
            createTextModel(targetModelName, systemInstruction, temperature)
        }

    override suspend fun transcribeAudio(
        audioBytes: ByteArray,
        mimeType: String,
        prompt: String
    ): String {
        return try {
            runWithHighDemandFallback(
                primaryModel = modelName,
                fallbackModel = fallbackModelName,
                retryDelayMs = retryDelayMs,
                primaryTimeoutMs = AUDIO_PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = AUDIO_FALLBACK_TIMEOUT_MS,
                tertiaryModel = backupModelName,
                onWarn = { msg, err -> Log.w(TAG, msg, err) }
            ) { targetModel ->
                val buffer = StringBuilder()
                resolveStructuredModel(targetModel).generateContentStream(
                    content {
                        inlineData(audioBytes, mimeType)
                        text(prompt)
                    }
                ).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString().trim().takeIf { it.isNotEmpty() }
                    ?: throw IllegalStateException("Gemini returned an empty transcription response.")
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Audio transcription timed out after fallback attempt", e)
            throw IllegalStateException("Audio transcription timed out after retrying with fallback model. Please check your connection and try again.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI audio transcription failed", e)
            throw IllegalStateException(e.localizedMessage ?: "Audio transcription failed.")
        }
    }

    override suspend fun performImageOcr(
        imageBytes: ByteArray,
        mimeType: String,
        prompt: String
    ): String {
        return try {
            runWithHighDemandFallback(
                primaryModel = modelName,
                fallbackModel = fallbackModelName,
                retryDelayMs = retryDelayMs,
                primaryTimeoutMs = PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = FALLBACK_TIMEOUT_MS,
                tertiaryModel = backupModelName,
                onWarn = { msg, err -> Log.w(TAG, msg, err) }
            ) { targetModel ->
                val buffer = StringBuilder()
                resolveStructuredModel(targetModel).generateContentStream(
                    content {
                        inlineData(imageBytes, mimeType)
                        text(prompt)
                    }
                ).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString().trim().takeIf { it.isNotEmpty() }
                    ?: throw IllegalStateException("Gemini OCR returned an empty response.")
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "OCR generation timed out after fallback attempt", e)
            throw IllegalStateException("OCR timed out after retrying with fallback model. Please check your connection and try again.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI OCR failed", e)
            throw IllegalStateException(e.localizedMessage ?: "OCR failed.")
        }
    }

    override suspend fun generateText(
        systemInstruction: String?,
        messages: List<Pair<String, String>>,
        temperature: Float?
    ): String {
        return try {
            runWithHighDemandFallback(
                primaryModel = modelName,
                fallbackModel = fallbackModelName,
                retryDelayMs = retryDelayMs,
                primaryTimeoutMs = PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = FALLBACK_TIMEOUT_MS,
                tertiaryModel = backupModelName,
                onWarn = { msg, err -> Log.w(TAG, msg, err) }
            ) { targetModel ->
                val activeModel = resolveModel(targetModel, systemInstruction, temperature)
                val stream = if (messages.size <= 1) {
                    val promptText = messages.firstOrNull()?.second.orEmpty()
                    activeModel.generateContentStream(promptText)
                } else {
                    val historyContents = messages.dropLast(1).map { (role, msg) ->
                        content(role = role) { text(msg) }
                    }
                    val lastPrompt = messages.last().second
                    val chat = activeModel.startChat(history = historyContents)
                    chat.sendMessageStream(lastPrompt)
                }
                val buffer = StringBuilder()
                stream.collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString().trim().takeIf { it.isNotEmpty() }
                    ?: throw IllegalStateException("Gemini returned an empty response.")
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Text generation timed out after fallback attempt", e)
            throw IllegalStateException("Gemini request timed out after retrying with fallback model. Please try again.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI text generation failed", e)
            throw IllegalStateException(e.localizedMessage ?: "Gemini request failed.")
        }
    }

    override fun generateTextStream(
        systemInstruction: String?,
        messages: List<Pair<String, String>>,
        temperature: Float?
    ): Flow<String> = flow {
        try {
            runStreamWithHighDemandFallback(
                primaryModel = modelName,
                fallbackModel = fallbackModelName,
                retryDelayMs = retryDelayMs,
                primaryTimeoutMs = PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = FALLBACK_TIMEOUT_MS,
                tertiaryModel = backupModelName,
                onWarn = { msg, err -> Log.w(TAG, msg, err) }
            ) { targetModel ->
                flow {
                    val activeModel = resolveModel(targetModel, systemInstruction, temperature)
                    val stream = if (messages.size <= 1) {
                        val promptText = messages.firstOrNull()?.second.orEmpty()
                        activeModel.generateContentStream(promptText)
                    } else {
                        val historyContents = messages.dropLast(1).map { (role, msg) ->
                            content(role = role) { text(msg) }
                        }
                        val lastPrompt = messages.last().second
                        val chat = activeModel.startChat(history = historyContents)
                        chat.sendMessageStream(lastPrompt)
                    }
                    stream.collect { chunk ->
                        val delta = chunk.text.orEmpty()
                        if (delta.isNotEmpty()) {
                            emit(delta)
                        }
                    }
                }
            }.collect { chunk ->
                emit(chunk)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Streaming generation timed out after fallback attempt", e)
            throw IllegalStateException("Gemini streaming timed out after retrying with fallback model. Please try again.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI streaming failed", e)
            throw IllegalStateException(e.localizedMessage ?: "Gemini streaming failed.")
        }
    }

    override suspend fun synthesizeSpeech(
        prompt: String,
        voiceName: String
    ): Pair<ByteArray, String> {
        return try {
            runWithHighDemandFallback(
                primaryModel = GeminiSpeechConfig.PRIMARY_TTS_MODEL,
                fallbackModel = GeminiSpeechConfig.FALLBACK_TTS_MODEL,
                retryDelayMs = retryDelayMs,
                primaryTimeoutMs = TTS_PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = TTS_FALLBACK_TIMEOUT_MS,
                onWarn = { msg, err -> Log.w(TAG, msg, err) }
            ) { targetModel ->
                val ttsModel = createTtsModel(targetModel, voiceName)
                val response = ttsModel.generateContent(prompt)
                val audioPart = response.inlineDataParts.firstOrNull { it.inlineData.isNotEmpty() }
                    ?: response.candidates
                        .firstOrNull()
                        ?.content
                        ?.parts
                        ?.filterIsInstance<com.google.firebase.ai.type.InlineDataPart>()
                        ?.firstOrNull { it.inlineData.isNotEmpty() }
                    ?: throw IllegalStateException("Gemini TTS returned no audio data.")
                audioPart.inlineData to audioPart.mimeType
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini TTS synthesis timed out after fallback attempt", e)
            throw IllegalStateException("Gemini speech synthesis timed out. Falling back to device voice.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI TTS synthesis failed", e)
            throw IllegalStateException(e.localizedMessage ?: "Gemini speech synthesis failed.")
        }
    }

    override fun scanPdfDocumentStream(
        pdfBytes: ByteArray,
        prompt: String,
        fastMode: Boolean
    ): Flow<String> = flow {
        val primary = if (fastMode) fallbackModelName else modelName
        val fallback = if (fastMode) modelName else fallbackModelName
        try {
            runStreamWithHighDemandFallback(
                primaryModel = primary,
                fallbackModel = fallback,
                retryDelayMs = retryDelayMs,
                primaryTimeoutMs = PDF_PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = PDF_FALLBACK_TIMEOUT_MS,
                tertiaryModel = backupModelName,
                onWarn = { msg, err -> Log.w(TAG, msg, err) }
            ) { targetModel ->
                flow {
                    val pdfModel = createTextModel(
                        targetModelName = targetModel,
                        systemInstruction = null,
                        temperature = if (fastMode) 0.1f else 0.05f,
                        maxTokens = 8192
                    )
                    val requestContent = content {
                        inlineData(pdfBytes, "application/pdf")
                        text(prompt)
                    }
                    pdfModel.generateContentStream(requestContent).collect { chunk ->
                        val delta = chunk.text.orEmpty()
                        if (delta.isNotEmpty()) {
                            emit(delta)
                        }
                    }
                }
            }.collect { chunk ->
                emit(chunk)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "PDF document scan timed out after fallback attempt", e)
            throw IllegalStateException("PDF document scan timed out. Try scanning a smaller page range.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI PDF scan failed", e)
            throw IllegalStateException(e.localizedMessage ?: "PDF document scan failed.")
        }
    }
}
