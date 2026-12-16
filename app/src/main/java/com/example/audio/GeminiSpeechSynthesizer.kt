package com.example.audio

import com.example.utils.KeystoreCryptoManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale

enum class TtsVoicePreset(
    val voiceName: String,
    val displayLabel: String,
    val toneDescription: String
) {
    KORE("Kore", "Kore", "Warm & clear"),
    PUCK("Puck", "Puck", "Bright & upbeat"),
    CHARON("Charon", "Charon", "Deep & calm"),
    ZEPHYR("Zephyr", "Zephyr", "Soft & natural"),
    FENRIR("Fenrir", "Fenrir", "Strong & expressive");

    companion object {
        fun fromVoiceName(name: String?): TtsVoicePreset {
            val clean = name?.trim().orEmpty()
            return entries.firstOrNull { it.voiceName.equals(clean, ignoreCase = true) } ?: KORE
        }
    }
}

sealed class SpeechPronunciationResult {
    data class GeminiAudio(
        val wavFile: File,
        val voiceName: String,
        val modelUsed: String,
        val fromCache: Boolean
    ) : SpeechPronunciationResult()

    data class FallbackDeviceTts(
        val reason: String
    ) : SpeechPronunciationResult()
}

object GeminiSpeechConfig {
    const val PRIMARY_TTS_MODEL = "gemini-3.8-flash-lite-tts"
    const val FALLBACK_TTS_MODEL = "gemini-3.8-flash-tts"
    const val DEFAULT_MAX_SPEECH_CHARS = 1800

    fun prepareSpeechText(rawText: String, maxChars: Int = DEFAULT_MAX_SPEECH_CHARS): Pair<String, Boolean> {
        val clean = rawText.trim().replace(Regex("\\s+"), " ")
        if (clean.length <= maxChars) return clean to false
        val slice = clean.substring(0, maxChars)
        val breakIdx = maxOf(
            slice.lastIndexOf('።'),
            slice.lastIndexOf('.'),
            slice.lastIndexOf(' '),
        )
        val trimmed = if (breakIdx > maxChars / 2) slice.substring(0, breakIdx + 1).trim() else slice.trim()
        return trimmed to true
    }

    fun buildTtsPrompt(text: String, languageHint: String): String {
        val hasEthiopic = text.any { it in '\u1200'..'\u137F' }
        val hint = when {
            hasEthiopic && languageHint.contains("Tigrinya", ignoreCase = true) -> "Tigrinya (Ge'ez script)"
            hasEthiopic -> "Amharic / Ge'ez script"
            languageHint.isNotBlank() && languageHint != "Auto-Detect" -> languageHint
            else -> "natural spoken language"
        }
        return "Read aloud naturally and clearly in $hint with authentic pronunciation. Speak ONLY the text below with no added commentary:\n\n$text"
    }
}

/**
 * Ensures synthesized audio bytes from Gemini TTS are packaged inside a valid RIFF/WAVE container
 * so Android's MediaPlayer can play both pre-wrapped `audio/wav` and raw `audio/L16` PCM responses.
 */
object WavAudioNormalizer {
    private const val DEFAULT_SAMPLE_RATE = 24_000
    private const val PCM_CHANNELS = 1
    private const val BITS_PER_SAMPLE = 16

    fun ensurePlayableWav(audioBytes: ByteArray, mimeType: String?): ByteArray {
        if (audioBytes.size >= 12 &&
            audioBytes[0] == 'R'.code.toByte() &&
            audioBytes[1] == 'I'.code.toByte() &&
            audioBytes[2] == 'F'.code.toByte() &&
            audioBytes[3] == 'F'.code.toByte() &&
            audioBytes[8] == 'W'.code.toByte() &&
            audioBytes[9] == 'A'.code.toByte() &&
            audioBytes[10] == 'V'.code.toByte() &&
            audioBytes[11] == 'E'.code.toByte()
        ) {
            return audioBytes
        }

        val sampleRate = extractSampleRate(mimeType)
        val byteRate = sampleRate * PCM_CHANNELS * (BITS_PER_SAMPLE / 8)
        val blockAlign = PCM_CHANNELS * (BITS_PER_SAMPLE / 8)
        val dataSize = audioBytes.size
        val chunkSize = 36 + dataSize

        val out = ByteArrayOutputStream(44 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(chunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // Subchunk1Size for PCM
            putShort(1.toShort()) // AudioFormat = 1 (PCM)
            putShort(PCM_CHANNELS.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(BITS_PER_SAMPLE.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        out.write(header.array())
        out.write(audioBytes)
        return out.toByteArray()
    }

    fun extractSampleRate(mimeType: String?): Int {
        if (mimeType.isNullOrBlank()) return DEFAULT_SAMPLE_RATE
        val match = Regex("rate=(\\d+)", RegexOption.IGNORE_CASE).find(mimeType)
        return match?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 8000..96000 } ?: DEFAULT_SAMPLE_RATE
    }
}

/**
 * Pure request/response codec for Gemini TTS REST (`gemini-3.8-flash-lite-tts` / `gemini-3.8-flash-tts`).
 * Strictly omits temperature, topK, topP, and maxOutputTokens in `generationConfig` (passing those
 * triggers HTTP 400 on Gemini 3.8 TTS endpoints).
 */
object GeminiTtsRestProtocol {
    fun buildTtsRequestJson(prompt: String, voiceName: String): String {
        val cleanVoice = voiceName.trim().ifEmpty { TtsVoicePreset.KORE.voiceName }
        val root = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().apply {
                    put("text", prompt)
                }))
            }))
            put("generationConfig", JSONObject().apply {
                put("responseModalities", JSONArray().put("AUDIO"))
                put("speechConfig", JSONObject().apply {
                    put("voiceConfig", JSONObject().apply {
                        put("prebuiltVoiceConfig", JSONObject().apply {
                            put("voiceName", cleanVoice)
                        })
                    })
                })
            })
        }
        return root.toString()
    }

    fun extractInlineAudioFromJson(responseJson: String): Pair<ByteArray, String>? {
        return try {
            val root = JSONObject(responseJson)
            val candidates = root.optJSONArray("candidates") ?: return null
            for (c in 0 until candidates.length()) {
                val parts = candidates.optJSONObject(c)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts") ?: continue
                for (p in 0 until parts.length()) {
                    val part = parts.optJSONObject(p) ?: continue
                    val inlineObj = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data") ?: continue
                    val base64 = inlineObj.optString("data", "").trim()
                    if (base64.isNotEmpty()) {
                        val mime = inlineObj.optString("mimeType", inlineObj.optString("mime_type", "audio/wav"))
                            .ifBlank { "audio/wav" }
                        val decoded = KeystoreCryptoManager.SafeBase64.decode(base64)
                        if (decoded.isNotEmpty()) {
                            return decoded to mime
                        }
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Bounded LRU disk cache for synthesized WAV pronunciation clips inside app-private cache storage.
 */
class TtsAudioCache(
    private val cacheDir: File,
    private val maxFiles: Int = 32,
    private val maxTotalBytes: Long = 24L * 1024L * 1024L,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()

    fun buildKey(text: String, voiceName: String, languageHint: String): String {
        val normalized = "${text.trim()}|${voiceName.trim().lowercase(Locale.US)}|${languageHint.trim().lowercase(Locale.US)}"
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun getCachedWav(text: String, voiceName: String, languageHint: String): File? {
        val key = buildKey(text, voiceName, languageHint)
        synchronized(lock) {
            val file = File(cacheDir, "$key.wav")
            if (file.isFile && file.length() > 44L) {
                try {
                    file.setLastModified(clock())
                } catch (_: Exception) {}
                return file
            }
            return null
        }
    }

    fun putCachedWav(text: String, voiceName: String, languageHint: String, wavBytes: ByteArray): File {
        val key = buildKey(text, voiceName, languageHint)
        synchronized(lock) {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val target = File(cacheDir, "$key.wav")
            val temp = File(cacheDir, "$key.wav.part")
            temp.writeBytes(wavBytes)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            try {
                target.setLastModified(clock())
            } catch (_: Exception) {}
            enforceBoundsLocked(protectedFileName = target.name)
            return target
        }
    }

    fun clear() {
        synchronized(lock) {
            cacheDir.listFiles()?.forEach { file ->
                try {
                    file.delete()
                } catch (_: Exception) {}
            }
        }
    }

    internal fun listCachedFiles(): List<File> {
        synchronized(lock) {
            return cacheDir.listFiles()?.filter { it.isFile && it.name.endsWith(".wav") }.orEmpty()
        }
    }

    private fun enforceBoundsLocked(protectedFileName: String) {
        val wavFiles = cacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".wav") }
            ?.sortedBy { it.lastModified() }
            ?.toMutableList()
            ?: return

        var totalBytes = wavFiles.sumOf { it.length() }
        while (wavFiles.size > maxFiles || totalBytes > maxTotalBytes) {
            val victimIndex = wavFiles.indexOfFirst { it.name != protectedFileName }
            if (victimIndex < 0) break
            val victim = wavFiles.removeAt(victimIndex)
            totalBytes -= victim.length()
            try {
                victim.delete()
            } catch (_: Exception) {}
        }
    }
}
