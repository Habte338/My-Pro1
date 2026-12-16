package com.example.data.api

import com.example.ai.FirebaseAiService
import com.example.audio.GeminiSpeechConfig
import com.example.audio.GeminiTtsRestProtocol
import com.example.utils.ByokProvider
import com.example.utils.DecryptedByokConfig
import com.example.utils.KeystoreCryptoManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.HttpException
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

sealed class KeyValidationResult {
    data object Valid : KeyValidationResult()
    data class Invalid(val reason: String) : KeyValidationResult()
}

/**
 * Raised when a BYOK request fails due to temporary service demand, timeouts, network errors,
 * or unavailable model aliases so the repository can safely fail over to built-in Firebase AI.
 * Never used for HTTP 400/401/403 authentication or malformed request errors.
 */
class TransientByokException(
    message: String,
    val httpCode: Int? = null,
    cause: Throwable? = null
) : IllegalStateException(message, cause)

interface ByokNetworkClient {
    suspend fun validateKey(provider: ByokProvider, apiKey: String, modelId: String): KeyValidationResult
    suspend fun generateText(
        config: DecryptedByokConfig,
        systemInstruction: String?,
        messages: List<Pair<String, String>> // role ("user" / "model") to text
    ): String

    suspend fun performImageOcr(
        config: DecryptedByokConfig,
        base64Image: String,
        mimeType: String,
        prompt: String
    ): String

    suspend fun transcribeAudio(
        config: DecryptedByokConfig,
        audioBytes: ByteArray,
        mimeType: String,
        prompt: String
    ): String {
        throw TransientByokException("${config.provider.displayName} client does not implement audio transcription.")
    }

    suspend fun transcribeAudioFile(
        config: DecryptedByokConfig,
        audioFile: File,
        mimeType: String,
        prompt: String,
        speakerLabels: Boolean = false,
        onProgress: ((String) -> Unit)? = null
    ): Pair<String, String>? {
        return null
    }

    suspend fun synthesizeSpeech(
        config: DecryptedByokConfig,
        prompt: String,
        voiceName: String
    ): Pair<ByteArray, String> {
        throw TransientByokException("${config.provider.displayName} client does not implement Gemini Natural Speech TTS.")
    }

    suspend fun scanPdfDocument(
        config: DecryptedByokConfig,
        pdfFile: File,
        prompt: String,
        fastMode: Boolean = true,
        onProgress: ((String) -> Unit)? = null
    ): Pair<String, String> {
        throw TransientByokException("${config.provider.displayName} client does not support native PDF scanning.")
    }
}

/**
 * Pure request builder and response parser for Google's dedicated Gemini Transcribe 1 model
 * (`gemini-transcribe-1`) via the Gemini Files API + Interactions API.
 */
object GeminiTranscribeProtocol {
    const val MODEL_ID = "gemini-transcribe-1"
    const val FILES_UPLOAD_URL = "https://generativelanguage.googleapis.com/upload/v1beta/files"
    const val INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1beta/interactions"

    fun buildInteractionRequestJson(
        fileUri: String,
        mimeType: String,
        speakerLabels: Boolean
    ): String {
        val modeObj = JSONObject().apply {
            put("type", "verbatim")
            if (speakerLabels) {
                put("diarization_mode", "speaker")
            }
        }
        val root = JSONObject().apply {
            put("model", MODEL_ID)
            put("input", JSONArray().put(JSONObject().apply {
                put("type", "audio")
                put("uri", fileUri)
                put("mime_type", mimeType)
            }))
            put("generation_config", JSONObject().apply {
                put("transcription_config", JSONObject().apply {
                    put("mode", modeObj)
                })
            })
        }
        return root.toString()
    }

    fun extractUploadedFileUri(responseJson: String): String? {
        return try {
            val root = JSONObject(responseJson)
            root.optJSONObject("file")?.optString("uri")?.ifBlank { null }
                ?: root.optString("uri").ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    fun formatSpeakerTag(rawLabel: String?): String? {
        val clean = rawLabel?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val match = Regex("(?:spk|speaker)[:_\\s-]*(\\d+)", RegexOption.IGNORE_CASE).find(clean)
        if (match != null) {
            val idx = match.groupValues[1].toIntOrNull()
            if (idx != null) {
                val oneBased = if (clean.startsWith("spk", ignoreCase = true)) idx + 1 else idx.coerceAtLeast(1)
                return "Speaker $oneBased"
            }
        }
        return clean
    }

    fun extractTranscriptFromInteraction(responseJson: String, includeSpeakers: Boolean): String? {
        return try {
            val root = JSONObject(responseJson)
            val segments = mutableListOf<Pair<String?, String>>()

            fun collectOutputs(outputs: JSONArray?) {
                if (outputs == null) return
                for (i in 0 until outputs.length()) {
                    val item = outputs.optJSONObject(i) ?: continue
                    val speaker = item.optString("speaker_label").ifBlank {
                        item.optString("speaker").ifBlank { null }
                    }
                    val text = item.optString("text", "").trim()
                    if (text.isNotEmpty()) {
                        segments.add(speaker to text)
                    } else {
                        val contentParts = item.optJSONObject("content")?.optJSONArray("parts")
                        if (contentParts != null) {
                            for (p in 0 until contentParts.length()) {
                                val pt = contentParts.optJSONObject(p)?.optString("text", "").orEmpty().trim()
                                if (pt.isNotEmpty()) segments.add(speaker to pt)
                            }
                        }
                    }
                }
            }

            val steps = root.optJSONArray("steps")
            if (steps != null) {
                for (i in 0 until steps.length()) {
                    collectOutputs(steps.optJSONObject(i)?.optJSONArray("outputs"))
                }
            }
            if (segments.isEmpty()) {
                collectOutputs(root.optJSONArray("outputs"))
            }

            if (segments.isNotEmpty()) {
                val hasSpeakerMetadata = includeSpeakers && segments.any { !it.first.isNullOrBlank() }
                if (!hasSpeakerMetadata) {
                    return segments.joinToString(" ") { it.second }.trim().ifEmpty { null }
                }
                val grouped = mutableListOf<Pair<String, StringBuilder>>()
                for ((rawSpeaker, text) in segments) {
                    val label = formatSpeakerTag(rawSpeaker) ?: "Speaker"
                    val last = grouped.lastOrNull()
                    if (last != null && last.first == label) {
                        last.second.append(' ').append(text)
                    } else {
                        grouped.add(label to StringBuilder(text))
                    }
                }
                return grouped.joinToString("\n") { (label, sb) -> "$label: ${sb.toString().trim()}" }
                    .trim()
                    .ifEmpty { null }
            }

            root.optString("output_text", "").trim().ifEmpty {
                root.optString("transcript", "").trim().ifEmpty {
                    root.optString("text", "").trim().ifEmpty { null }
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Provider-specific BYOK adapter formatting outbound requests for Google Gemini, OpenAI,
 * and Anthropic using strict header authentication, retry/model fallback, and sanitized error handling.
 */
class ByokProviderAdapter(
    private val httpClient: OkHttpClient = RetrofitClient.okHttpClient,
    private val geminiService: GeminiApiService = RetrofitClient.service,
    private val retryDelayMs: Long = 1_200L
) : ByokNetworkClient {

    companion object {
        private const val OPENAI_BASE_URL = "https://api.openai.com/v1"
        private const val ANTHROPIC_BASE_URL = "https://api.anthropic.com/v1"
        private const val ANTHROPIC_VERSION = "2023-06-01"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private fun isTransientHttpCode(code: Int): Boolean =
        code == 429 || code == 500 || code == 502 || code == 503 || code == 504

    private fun geminiCandidateModels(configuredModel: String): List<String> =
        listOf(
            configuredModel.trim(),
            FirebaseAiService.DEFAULT_MODEL,
            FirebaseAiService.FALLBACK_MODEL,
            FirebaseAiService.BACKUP_MODEL
        ).filter { it.isNotBlank() }.distinct()

    private suspend fun <T> executeGeminiWithRetryAndFallback(
        config: DecryptedByokConfig,
        timeoutErrorMessage: String,
        block: suspend (activeModel: String) -> T
    ): T {
        val defaultModel = config.modelId.ifBlank { config.provider.defaultModel }
        val candidates = geminiCandidateModels(defaultModel)
        require(candidates.isNotEmpty()) { "No model configured for ${config.provider.displayName}." }

        var lastTransient: TransientByokException? = null

        for ((index, candidate) in candidates.withIndex()) {
            val hasNext = index < candidates.lastIndex
            var attempt = 0
            while (attempt < 2) {
                try {
                    return block(candidate)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: HttpException) {
                    val code = e.code()
                    if (code == 400 || code == 401 || code == 403) {
                        throw IllegalStateException(mapHttpError(config.provider, code))
                    }
                    if (code == 404) {
                        lastTransient = TransientByokException(mapHttpError(config.provider, code), code, e)
                        break // Advance immediately to next fallback Gemini model
                    }
                    if (isTransientHttpCode(code)) {
                        lastTransient = TransientByokException(mapHttpError(config.provider, code), code, e)
                        if (attempt == 0) {
                            attempt++
                            if (retryDelayMs > 0L) delay(retryDelayMs)
                            continue
                        }
                        break
                    }
                    throw IllegalStateException(mapHttpError(config.provider, code))
                } catch (e: SocketTimeoutException) {
                    lastTransient = TransientByokException(timeoutErrorMessage, null, e)
                    if (attempt == 0) {
                        attempt++
                        if (retryDelayMs > 0L) delay(retryDelayMs)
                        continue
                    }
                    break
                } catch (e: IOException) {
                    lastTransient = TransientByokException(sanitizeErrorMessage(e.message, config.apiKey), null, e)
                    if (attempt == 0) {
                        attempt++
                        if (retryDelayMs > 0L) delay(retryDelayMs)
                        continue
                    }
                    break
                } catch (e: TransientByokException) {
                    lastTransient = e
                    if (e.httpCode == 404) break
                    if (attempt == 0) {
                        attempt++
                        if (retryDelayMs > 0L) delay(retryDelayMs)
                        continue
                    }
                    break
                }
            }
            if (!hasNext && lastTransient != null) {
                throw lastTransient
            }
        }

        throw lastTransient ?: TransientByokException("No Gemini models available.")
    }

    private suspend fun <T> executeOkHttpWithRetry(
        config: DecryptedByokConfig,
        timeoutErrorMessage: String,
        buildRequest: () -> Request,
        parseBody: (String) -> T
    ): T {
        var attempt = 0
        var lastTransient: TransientByokException? = null
        while (attempt < 2) {
            try {
                httpClient.newCall(buildRequest()).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        return parseBody(bodyStr)
                    }
                    val code = resp.code
                    val msg = mapHttpError(config.provider, code)
                    if (isTransientHttpCode(code)) {
                        lastTransient = TransientByokException(msg, code)
                        if (attempt == 0) {
                            attempt++
                            if (retryDelayMs > 0L) delay(retryDelayMs)
                            return@use
                        }
                        throw lastTransient!!
                    }
                    throw IllegalStateException(msg)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: TransientByokException) {
                if (attempt == 0) {
                    lastTransient = e
                    attempt++
                    if (retryDelayMs > 0L) delay(retryDelayMs)
                    continue
                }
                throw e
            } catch (e: SocketTimeoutException) {
                val err = TransientByokException(timeoutErrorMessage, null, e)
                if (attempt == 0) {
                    lastTransient = err
                    attempt++
                    if (retryDelayMs > 0L) delay(retryDelayMs)
                    continue
                }
                throw err
            } catch (e: IOException) {
                val err = TransientByokException(sanitizeErrorMessage(e.message, config.apiKey), null, e)
                if (attempt == 0) {
                    lastTransient = err
                    attempt++
                    if (retryDelayMs > 0L) delay(retryDelayMs)
                    continue
                }
                throw err
            }
        }
        throw lastTransient ?: TransientByokException("${config.provider.displayName} request failed.")
    }

    override suspend fun validateKey(
        provider: ByokProvider,
        apiKey: String,
        modelId: String
    ): KeyValidationResult {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return KeyValidationResult.Invalid("API key is required.")
        }
        val effectiveModel = modelId.trim().ifEmpty { provider.defaultModel }
        if (provider != ByokProvider.GEMINI && effectiveModel.isEmpty()) {
            return KeyValidationResult.Invalid("Please specify a Model ID for ${provider.displayName}.")
        }

        return try {
            when (provider) {
                ByokProvider.GEMINI -> {
                    val response = geminiService.validateModelAndKey(
                        model = effectiveModel,
                        apiKey = cleanKey
                    )
                    if (response.isSuccessful) {
                        KeyValidationResult.Valid
                    } else {
                        KeyValidationResult.Invalid(mapHttpError(provider, response.code()))
                    }
                }
                ByokProvider.OPENAI -> {
                    val url = if (effectiveModel.isNotEmpty()) {
                        "$OPENAI_BASE_URL/models/$effectiveModel"
                    } else {
                        "$OPENAI_BASE_URL/models"
                    }
                    val req = Request.Builder()
                        .url(url)
                        .get()
                        .addHeader("Authorization", "Bearer $cleanKey")
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            KeyValidationResult.Valid
                        } else {
                            KeyValidationResult.Invalid(mapHttpError(provider, resp.code))
                        }
                    }
                }
                ByokProvider.ANTHROPIC -> {
                    val req = Request.Builder()
                        .url("$ANTHROPIC_BASE_URL/models")
                        .get()
                        .addHeader("x-api-key", cleanKey)
                        .addHeader("anthropic-version", ANTHROPIC_VERSION)
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            KeyValidationResult.Valid
                        } else {
                            KeyValidationResult.Invalid(mapHttpError(provider, resp.code))
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            KeyValidationResult.Invalid("Validation request failed: ${sanitizeErrorMessage(e.message, cleanKey)}")
        }
    }

    override suspend fun generateText(
        config: DecryptedByokConfig,
        systemInstruction: String?,
        messages: List<Pair<String, String>>
    ): String {
        val model = config.modelId.ifBlank { config.provider.defaultModel }
        require(model.isNotBlank()) { "No model configured for ${config.provider.displayName}." }
        val timeoutMessage = "${config.provider.displayName} request timed out. Check connection or try a faster model ID."

        return try {
            when (config.provider) {
                ByokProvider.GEMINI -> {
                    val contents = messages.map { (role, text) ->
                        Content(role = role, parts = listOf(Part(text = text)))
                    }
                    val sys = systemInstruction?.let { Content(parts = listOf(Part(text = it))) }
                    executeGeminiWithRetryAndFallback(config, timeoutMessage) { activeModel ->
                        val response = geminiService.generateContent(
                            model = activeModel,
                            apiKey = config.apiKey,
                            request = GeminiRequest(
                                contents = contents,
                                generationConfig = GenerationConfig(maxOutputTokens = 2048),
                                systemInstruction = sys
                            )
                        )
                        response.extractText()
                            ?: throw TransientByokException("Empty response from Gemini.")
                    }
                }
                ByokProvider.OPENAI -> {
                    val payload = JSONObject().apply {
                        put("model", model)
                        put("max_tokens", 2048)
                        val msgArray = JSONArray()
                        if (!systemInstruction.isNullOrBlank()) {
                            msgArray.put(JSONObject().apply {
                                put("role", "system")
                                put("content", systemInstruction)
                            })
                        }
                        messages.forEach { (role, text) ->
                            msgArray.put(JSONObject().apply {
                                put("role", if (role == "model") "assistant" else "user")
                                put("content", text)
                            })
                        }
                        put("messages", msgArray)
                    }
                    executeOkHttpWithRetry(
                        config = config,
                        timeoutErrorMessage = timeoutMessage,
                        buildRequest = {
                            Request.Builder()
                                .url("$OPENAI_BASE_URL/chat/completions")
                                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                                .addHeader("Authorization", "Bearer ${config.apiKey}")
                                .build()
                        }
                    ) { bodyStr ->
                        val json = JSONObject(bodyStr)
                        val content = json.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.optString("content", "")
                            ?.trim()
                        if (content.isNullOrEmpty()) "Empty response from OpenAI." else content
                    }
                }
                ByokProvider.ANTHROPIC -> {
                    val payload = JSONObject().apply {
                        put("model", model)
                        put("max_tokens", 2048)
                        if (!systemInstruction.isNullOrBlank()) {
                            put("system", systemInstruction)
                        }
                        val msgArray = JSONArray()
                        messages.forEach { (role, text) ->
                            msgArray.put(JSONObject().apply {
                                put("role", if (role == "model") "assistant" else "user")
                                put("content", text)
                            })
                        }
                        put("messages", msgArray)
                    }
                    executeOkHttpWithRetry(
                        config = config,
                        timeoutErrorMessage = timeoutMessage,
                        buildRequest = {
                            Request.Builder()
                                .url("$ANTHROPIC_BASE_URL/messages")
                                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                                .addHeader("x-api-key", config.apiKey)
                                .addHeader("anthropic-version", ANTHROPIC_VERSION)
                                .build()
                        }
                    ) { bodyStr ->
                        val json = JSONObject(bodyStr)
                        val contentArr = json.optJSONArray("content")
                        val textBuilder = StringBuilder()
                        if (contentArr != null) {
                            for (i in 0 until contentArr.length()) {
                                val block = contentArr.optJSONObject(i) ?: continue
                                if (block.optString("type") == "text") {
                                    textBuilder.append(block.optString("text", ""))
                                }
                            }
                        }
                        val out = textBuilder.toString().trim()
                        if (out.isEmpty()) "Empty response from Anthropic." else out
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: TransientByokException) {
            throw e
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(sanitizeErrorMessage(e.message, config.apiKey), e)
        }
    }

    override suspend fun performImageOcr(
        config: DecryptedByokConfig,
        base64Image: String,
        mimeType: String,
        prompt: String
    ): String {
        val model = config.modelId.ifBlank { config.provider.defaultModel }
        require(model.isNotBlank()) { "No model configured for ${config.provider.displayName}." }
        val timeoutMessage = "${config.provider.displayName} OCR timed out. Try a cropped image or faster model ID."

        return try {
            when (config.provider) {
                ByokProvider.GEMINI -> {
                    val request = GeminiRequest(
                        contents = listOf(
                            Content(
                                parts = listOf(
                                    Part(text = prompt),
                                    Part(inlineData = InlineData(mimeType = mimeType, data = base64Image))
                                )
                            )
                        ),
                        generationConfig = GenerationConfig(
                            temperature = 0.1f,
                            maxOutputTokens = 2048,
                            responseMimeType = "application/json"
                        )
                    )
                    executeGeminiWithRetryAndFallback(config, timeoutMessage) { activeModel ->
                        val response = geminiService.generateContent(activeModel, config.apiKey, request)
                        response.extractText()
                            ?: throw TransientByokException("OCR returned an empty response.")
                    }
                }
                ByokProvider.OPENAI -> {
                    val contentArr = JSONArray().apply {
                        put(JSONObject().apply {
                            put("type", "text")
                            put("text", prompt)
                        })
                        put(JSONObject().apply {
                            put("type", "image_url")
                            put("image_url", JSONObject().apply {
                                put("url", "data:$mimeType;base64,$base64Image")
                            })
                        })
                    }
                    val payload = JSONObject().apply {
                        put("model", model)
                        put("max_tokens", 2048)
                        put("messages", JSONArray().apply {
                            put(JSONObject().apply {
                                put("role", "user")
                                put("content", contentArr)
                            })
                        })
                    }
                    executeOkHttpWithRetry(
                        config = config,
                        timeoutErrorMessage = timeoutMessage,
                        buildRequest = {
                            Request.Builder()
                                .url("$OPENAI_BASE_URL/chat/completions")
                                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                                .addHeader("Authorization", "Bearer ${config.apiKey}")
                                .build()
                        }
                    ) { bodyStr ->
                        val json = JSONObject(bodyStr)
                        json.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.optString("content", "")
                            ?.trim()
                            ?.ifEmpty { null }
                            ?: throw TransientByokException("OCR returned an empty response.")
                    }
                }
                ByokProvider.ANTHROPIC -> {
                    val contentArr = JSONArray().apply {
                        put(JSONObject().apply {
                            put("type", "image")
                            put("source", JSONObject().apply {
                                put("type", "base64")
                                put("media_type", mimeType)
                                put("data", base64Image)
                            })
                        })
                        put(JSONObject().apply {
                            put("type", "text")
                            put("text", prompt)
                        })
                    }
                    val payload = JSONObject().apply {
                        put("model", model)
                        put("max_tokens", 2048)
                        put("messages", JSONArray().apply {
                            put(JSONObject().apply {
                                put("role", "user")
                                put("content", contentArr)
                            })
                        })
                    }
                    executeOkHttpWithRetry(
                        config = config,
                        timeoutErrorMessage = timeoutMessage,
                        buildRequest = {
                            Request.Builder()
                                .url("$ANTHROPIC_BASE_URL/messages")
                                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                                .addHeader("x-api-key", config.apiKey)
                                .addHeader("anthropic-version", ANTHROPIC_VERSION)
                                .build()
                        }
                    ) { bodyStr ->
                        val json = JSONObject(bodyStr)
                        val arr = json.optJSONArray("content")
                        val sb = StringBuilder()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val block = arr.optJSONObject(i) ?: continue
                                if (block.optString("type") == "text") {
                                    sb.append(block.optString("text", ""))
                                }
                            }
                        }
                        sb.toString().trim().ifEmpty { null }
                            ?: throw TransientByokException("OCR returned an empty response.")
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: TransientByokException) {
            throw e
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(sanitizeErrorMessage(e.message, config.apiKey), e)
        }
    }

    override suspend fun transcribeAudio(
        config: DecryptedByokConfig,
        audioBytes: ByteArray,
        mimeType: String,
        prompt: String
    ): String {
        if (config.provider != ByokProvider.GEMINI) {
            throw IllegalStateException("${config.provider.displayName} does not support multimodal audio transcription.")
        }
        val model = config.modelId.ifBlank { config.provider.defaultModel }
        require(model.isNotBlank()) { "No model configured for ${config.provider.displayName}." }

        val base64Bytes = KeystoreCryptoManager.SafeBase64.encodeToString(audioBytes)
        val request = GeminiRequest(
            contents = listOf(
                Content(
                    parts = listOf(
                        Part(text = prompt),
                        Part(inlineData = InlineData(mimeType = mimeType, data = base64Bytes))
                    )
                )
            ),
            generationConfig = GenerationConfig(
                temperature = 0.1f,
                maxOutputTokens = 8192,
                responseMimeType = "application/json"
            )
        )

        return try {
            executeGeminiWithRetryAndFallback(
                config = config,
                timeoutErrorMessage = "Audio transcription timed out. Please check your connection and try again."
            ) { activeModel ->
                val response = geminiService.generateContent(activeModel, config.apiKey, request)
                response.extractText()
                    ?: throw TransientByokException("Voice transcription returned an empty response.")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: TransientByokException) {
            throw e
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(sanitizeErrorMessage(e.message, config.apiKey), e)
        }
    }

    override suspend fun transcribeAudioFile(
        config: DecryptedByokConfig,
        audioFile: File,
        mimeType: String,
        prompt: String,
        speakerLabels: Boolean,
        onProgress: ((String) -> Unit)?
    ): Pair<String, String>? {
        if (config.provider != ByokProvider.GEMINI) return null

        val longAudioClient = httpClient.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(600, TimeUnit.SECONDS)
            .readTimeout(600, TimeUnit.SECONDS)
            .callTimeout(900, TimeUnit.SECONDS)
            .build()

        onProgress?.invoke("Uploading audio to Gemini Transcribe 1...")
        val uploadRequest = Request.Builder()
            .url(GeminiTranscribeProtocol.FILES_UPLOAD_URL)
            .addHeader("x-goog-api-key", config.apiKey)
            .addHeader("X-Goog-Upload-Protocol", "raw")
            .post(audioFile.asRequestBody(mimeType.toMediaType()))
            .build()

        val uploadedUri = try {
            longAudioClient.newCall(uploadRequest).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val code = resp.code
                    val msg = mapHttpError(config.provider, code)
                    if (code == 401 || code == 403) {
                        throw IllegalStateException(msg)
                    }
                    throw TransientByokException(msg, code)
                }
                GeminiTranscribeProtocol.extractUploadedFileUri(bodyStr)
                    ?: throw TransientByokException("Gemini Files API did not return a file URI.")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: TransientByokException) {
            throw e
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw TransientByokException(sanitizeErrorMessage(e.message, config.apiKey), null, e)
        }

        try {
            suspend fun callInteraction(withDiarization: Boolean): Pair<Int, String> {
                val payload = GeminiTranscribeProtocol.buildInteractionRequestJson(
                    fileUri = uploadedUri,
                    mimeType = mimeType,
                    speakerLabels = withDiarization
                )
                val req = Request.Builder()
                    .url(GeminiTranscribeProtocol.INTERACTIONS_URL)
                    .addHeader("x-goog-api-key", config.apiKey)
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                return longAudioClient.newCall(req).execute().use { resp ->
                    resp.code to resp.body?.string().orEmpty()
                }
            }

            onProgress?.invoke(
                if (speakerLabels) {
                    "Transcribing with Gemini Transcribe 1 (speaker labels)..."
                } else {
                    "Transcribing with Gemini Transcribe 1..."
                }
            )
            var (code, bodyStr) = callInteraction(withDiarization = speakerLabels)
            // Native diarization is capped at 15 min on gemini-transcribe-1; retry verbatim without diarization on HTTP 400
            if (code == 400 && speakerLabels) {
                val retryResult = callInteraction(withDiarization = false)
                code = retryResult.first
                bodyStr = retryResult.second
            }
            if (code !in 200..299) {
                val msg = mapHttpError(config.provider, code)
                if (code == 401 || code == 403) {
                    throw IllegalStateException(msg)
                }
                throw TransientByokException(msg, code)
            }
            val transcript = GeminiTranscribeProtocol.extractTranscriptFromInteraction(
                responseJson = bodyStr,
                includeSpeakers = speakerLabels
            ) ?: throw TransientByokException("Gemini Transcribe 1 returned an empty response.")
            return transcript to "Gemini Transcribe 1"
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: TransientByokException) {
            throw e
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw TransientByokException(sanitizeErrorMessage(e.message, config.apiKey), null, e)
        } finally {
            // Best-effort cleanup of uploaded remote audio file
            try {
                if (uploadedUri.startsWith("https://generativelanguage.googleapis.com/")) {
                    val delReq = Request.Builder()
                        .url(uploadedUri)
                        .addHeader("x-goog-api-key", config.apiKey)
                        .delete()
                        .build()
                    httpClient.newCall(delReq).execute().close()
                }
            } catch (_: Exception) {}
        }
    }

    override suspend fun synthesizeSpeech(
        config: DecryptedByokConfig,
        prompt: String,
        voiceName: String
    ): Pair<ByteArray, String> {
        if (config.provider != ByokProvider.GEMINI) {
            throw TransientByokException("${config.provider.displayName} does not support Gemini Natural Speech TTS.")
        }
        val payloadJson = GeminiTtsRestProtocol.buildTtsRequestJson(prompt = prompt, voiceName = voiceName)
        val ttsModels = listOf(GeminiSpeechConfig.PRIMARY_TTS_MODEL, GeminiSpeechConfig.FALLBACK_TTS_MODEL)
        var lastError: Exception? = null

        for (modelId in ttsModels) {
            try {
                return executeOkHttpWithRetry(
                    config = config,
                    timeoutErrorMessage = "Gemini TTS synthesis timed out.",
                    buildRequest = {
                        Request.Builder()
                            .url("https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent")
                            .addHeader("x-goog-api-key", config.apiKey)
                            .post(payloadJson.toRequestBody(JSON_MEDIA_TYPE))
                            .build()
                    }
                ) { bodyStr ->
                    GeminiTtsRestProtocol.extractInlineAudioFromJson(bodyStr)
                        ?: throw TransientByokException("Gemini TTS ($modelId) returned no audio payload.")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: TransientByokException) {
                lastError = e
            } catch (e: Exception) {
                throw e
            }
        }
        throw lastError ?: TransientByokException("Gemini BYOK TTS unavailable.")
    }

    override suspend fun scanPdfDocument(
        config: DecryptedByokConfig,
        pdfFile: File,
        prompt: String,
        fastMode: Boolean,
        onProgress: ((String) -> Unit)?
    ): Pair<String, String> {
        if (config.provider != ByokProvider.GEMINI) {
            throw TransientByokException("${config.provider.displayName} does not support Gemini PDF understanding.")
        }
        if (!pdfFile.exists() || pdfFile.length() == 0L) {
            throw IllegalStateException("PDF file is empty or missing.")
        }

        val pdfClient = httpClient.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.SECONDS)
            .callTimeout(420, TimeUnit.SECONDS)
            .build()

        val useFilesApi = pdfFile.length() > 18L * 1024L * 1024L
        var uploadedUri: String? = null
        val inlineBase64 = if (!useFilesApi) {
            KeystoreCryptoManager.SafeBase64.encodeToString(pdfFile.readBytes())
        } else {
            onProgress?.invoke("Uploading large PDF to Gemini Files API...")
            val uploadRequest = Request.Builder()
                .url(GeminiTranscribeProtocol.FILES_UPLOAD_URL)
                .addHeader("x-goog-api-key", config.apiKey)
                .addHeader("X-Goog-Upload-Protocol", "raw")
                .post(pdfFile.asRequestBody("application/pdf".toMediaType()))
                .build()
            val uri = try {
                pdfClient.newCall(uploadRequest).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val code = resp.code
                        val msg = mapHttpError(config.provider, code)
                        if (code == 401 || code == 403) throw IllegalStateException(msg)
                        throw TransientByokException(msg, code)
                    }
                    GeminiTranscribeProtocol.extractUploadedFileUri(bodyStr)
                        ?: throw TransientByokException("Gemini Files API did not return a PDF URI.")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: TransientByokException) {
                throw e
            } catch (e: IllegalStateException) {
                throw e
            } catch (e: Exception) {
                throw TransientByokException(sanitizeErrorMessage(e.message, config.apiKey), null, e)
            }
            uploadedUri = uri
            null
        }

        val candidateModels = if (fastMode) {
            listOf(FirebaseAiService.FALLBACK_MODEL, FirebaseAiService.DEFAULT_MODEL, FirebaseAiService.BACKUP_MODEL)
        } else {
            listOf(FirebaseAiService.DEFAULT_MODEL, FirebaseAiService.FALLBACK_MODEL, FirebaseAiService.BACKUP_MODEL)
        }.distinct()

        try {
            onProgress?.invoke(
                if (fastMode) "Fast-scanning PDF with Gemini..." else "Extracting PDF script with Gemini..."
            )
            var lastTransient: TransientByokException? = null
            for (modelId in candidateModels) {
                val thinkingLevel = if (modelId == FirebaseAiService.FALLBACK_MODEL) "MINIMAL" else "LOW"
                val parts = JSONArray().apply {
                    if (uploadedUri != null) {
                        put(JSONObject().apply {
                            put("file_data", JSONObject().apply {
                                put("mime_type", "application/pdf")
                                put("file_uri", uploadedUri)
                            })
                        })
                    } else if (inlineBase64 != null) {
                        put(JSONObject().apply {
                            put("inline_data", JSONObject().apply {
                                put("mime_type", "application/pdf")
                                put("data", inlineBase64)
                            })
                        })
                    }
                    put(JSONObject().apply {
                        put("text", prompt)
                    })
                }
                val payload = JSONObject().apply {
                    put("contents", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("parts", parts)
                    }))
                    put("generationConfig", JSONObject().apply {
                        put("temperature", if (fastMode) 0.1 else 0.05)
                        put("maxOutputTokens", 8192)
                        put("thinkingConfig", JSONObject().apply {
                            put("thinkingLevel", thinkingLevel)
                        })
                    })
                }.toString()

                try {
                    val text = executeOkHttpWithRetry(
                        config = config,
                        timeoutErrorMessage = "PDF scan timed out on $modelId.",
                        buildRequest = {
                            Request.Builder()
                                .url("https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent")
                                .addHeader("x-goog-api-key", config.apiKey)
                                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                                .build()
                        }
                    ) { bodyStr ->
                        val parsed = extractAnswerTextFromJson(bodyStr)
                        if (parsed.isNullOrBlank()) {
                            throw TransientByokException("Gemini PDF scan returned empty output on $modelId.")
                        }
                        parsed
                    }
                    val engineLabel = if (uploadedUri != null) "Gemini Files API (BYOK)" else "Gemini BYOK ($modelId)"
                    return text to engineLabel
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: TransientByokException) {
                    lastTransient = e
                }
            }
            throw lastTransient ?: TransientByokException("Gemini BYOK PDF scan unavailable.")
        } finally {
            try {
                if (uploadedUri != null && uploadedUri.startsWith("https://generativelanguage.googleapis.com/")) {
                    val delReq = Request.Builder()
                        .url(uploadedUri)
                        .addHeader("x-goog-api-key", config.apiKey)
                        .delete()
                        .build()
                    httpClient.newCall(delReq).execute().close()
                }
            } catch (_: Exception) {}
        }
    }

    private fun extractAnswerTextFromJson(responseJson: String): String? {
        return try {
            val root = JSONObject(responseJson)
            val parts = root.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: return null
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                if (p.optBoolean("thought", false)) continue
                val t = p.optString("text", "")
                if (t.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append("\n")
                    sb.append(t)
                }
            }
            sb.toString().trim().ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    fun mapHttpError(provider: ByokProvider, code: Int): String {
        return when (code) {
            400 -> "${provider.displayName} rejected the request (HTTP 400). Check your key or model ID."
            401, 403 -> "${provider.displayName} authentication failed (HTTP $code). Verify your API key."
            404 -> "${provider.displayName} model not found (HTTP 404). Check the Model ID in Settings."
            429 -> "${provider.displayName} rate limit or quota exceeded (HTTP 429)."
            500, 502, 503, 504 -> "${provider.displayName} is temporarily busy or unavailable (HTTP $code). Please try again in a moment."
            else -> "${provider.displayName} returned HTTP $code."
        }
    }

    private fun sanitizeErrorMessage(raw: String?, secret: String): String {
        val msg = raw ?: "Network error"
        return if (secret.isNotBlank()) msg.replace(secret, "[REDACTED]") else msg
    }
}
