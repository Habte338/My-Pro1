package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.example.data.api.RetrofitClient
import com.example.utils.AudioRecorder
import com.example.utils.KeystoreCryptoManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

enum class VoiceCaptureMode(val storageKey: String, val label: String) {
    STANDARD("standard", "Standard"),
    LIVE("live", "Live");

    companion object {
        fun fromStorageKey(key: String?): VoiceCaptureMode {
            return entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: STANDARD
        }
    }
}

enum class LiveStreamStatus {
    IDLE,
    CONNECTING,
    LISTENING_LIVE,
    FINALIZING,
    ERROR
}

data class LiveTranscriptionUiState(
    val status: LiveStreamStatus = LiveStreamStatus.IDLE,
    val transportLabel: String = "",
    val errorMessage: String? = null
)

sealed class LiveServerEvent {
    data object SetupComplete : LiveServerEvent()
    data class TranscriptText(val text: String, val isTurnComplete: Boolean) : LiveServerEvent()
    data class Error(val message: String) : LiveServerEvent()
    data object Ignored : LiveServerEvent()
}

/**
 * Serialization, parsing, and PCM WAV utilities for Gemini Transcribe Live 1
 * (`BidiGenerateContent` WebSocket streaming using 16 kHz mono 16-bit little-endian PCM).
 */
object GeminiTranscribeLiveProtocol {
    const val LIVE_MODEL_ID = "gemini-transcribe-live-1"
    const val LIVE_MODEL_RESOURCE = "models/$LIVE_MODEL_ID"
    const val SAMPLE_RATE_HZ = 16_000
    const val CHANNEL_COUNT = 1
    const val BITS_PER_SAMPLE = 16
    const val LIVE_WS_ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    fun buildSetupMessageJson(sourceLangHint: String, speakerLabels: Boolean): String {
        val hintText = if (sourceLangHint.isNotBlank() && sourceLangHint != "Auto-Detect") {
            "Expected spoken language: $sourceLangHint."
        } else {
            "Automatically detect the spoken language (e.g. Amharic, Tigrinya, Oromo, Somali, English)."
        }
        val speakerClause = if (speakerLabels) {
            " Prefix speaker changes with 'Speaker 1:', 'Speaker 2:', etc."
        } else {
            ""
        }
        val instruction = "Transcribe live spoken speech verbatim into proper native script " +
            "(use Ge'ez/Ethiopic script for Amharic and Tigrinya; never romanize). Do not translate or add commentary. " +
            "$hintText$speakerClause"

        val root = JSONObject().apply {
            put("setup", JSONObject().apply {
                put("model", LIVE_MODEL_RESOURCE)
                put("generation_config", JSONObject().apply {
                    put("response_modalities", JSONArray().put("TEXT"))
                })
                put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", instruction)))
                })
            })
        }
        return root.toString()
    }

    fun buildRealtimePcmChunkJson(
        pcmBytes: ByteArray,
        length: Int = pcmBytes.size,
        sampleRateHz: Int = SAMPLE_RATE_HZ
    ): String {
        val slice = if (length == pcmBytes.size) pcmBytes else pcmBytes.copyOf(length)
        val encoded = KeystoreCryptoManager.SafeBase64.encodeToString(slice)
        val root = JSONObject().apply {
            put("realtime_input", JSONObject().apply {
                put("media_chunks", JSONArray().put(JSONObject().apply {
                    put("mime_type", "audio/pcm;rate=$sampleRateHz")
                    put("data", encoded)
                }))
            })
        }
        return root.toString()
    }

    fun buildAudioStreamEndJson(): String {
        return JSONObject().apply {
            put("realtime_input", JSONObject().put("audio_stream_end", true))
        }.toString()
    }

    fun extractServerEvent(rawJson: String): LiveServerEvent {
        if (rawJson.isBlank()) return LiveServerEvent.Ignored
        return try {
            val root = JSONObject(rawJson)
            if (root.has("error")) {
                val errObj = root.optJSONObject("error")
                val msg = errObj?.optString("message")?.ifBlank { null }
                    ?: root.optString("error", "Live transcription error.")
                return LiveServerEvent.Error(msg)
            }
            if (root.has("setupComplete") || root.has("setup_complete")) {
                return LiveServerEvent.SetupComplete
            }
            val serverContent = root.optJSONObject("serverContent")
                ?: root.optJSONObject("server_content")
                ?: return LiveServerEvent.Ignored

            val turnComplete = serverContent.optBoolean("turnComplete", false) ||
                serverContent.optBoolean("turn_complete", false)

            val collected = StringBuilder()

            val inputTranscript = serverContent.optJSONObject("inputTranscription")
                ?: serverContent.optJSONObject("input_transcription")
            val inputText = inputTranscript?.optString("text", "").orEmpty()
            if (inputText.isNotEmpty()) {
                collected.append(inputText)
            }

            val outputTranscript = serverContent.optJSONObject("outputTranscription")
                ?: serverContent.optJSONObject("output_transcription")
            val outputText = outputTranscript?.optString("text", "").orEmpty()
            if (outputText.isNotEmpty() && collected.isEmpty()) {
                collected.append(outputText)
            }

            val modelTurn = serverContent.optJSONObject("modelTurn")
                ?: serverContent.optJSONObject("model_turn")
            val parts = modelTurn?.optJSONArray("parts")
            if (parts != null && collected.isEmpty()) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    val t = part.optString("text", "")
                    if (t.isNotEmpty()) collected.append(t)
                }
            }

            val resultText = collected.toString()
            if (resultText.isNotEmpty() || turnComplete) {
                LiveServerEvent.TranscriptText(text = resultText, isTurnComplete = turnComplete)
            } else {
                LiveServerEvent.Ignored
            }
        } catch (_: Exception) {
            LiveServerEvent.Ignored
        }
    }

    fun computePcmPeakAmplitude(pcmBuffer: ByteArray, readBytes: Int): Int {
        var peak = 0
        var i = 0
        val limit = readBytes - (readBytes % 2)
        while (i < limit) {
            val lo = pcmBuffer[i].toInt() and 0xFF
            val hi = pcmBuffer[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val magnitude = abs(sample)
            if (magnitude > peak) peak = magnitude
            i += 2
        }
        return peak
    }

    fun writeWavHeader(
        out: RandomAccessFile,
        totalPcmBytes: Long,
        sampleRate: Int = SAMPLE_RATE_HZ,
        channels: Int = CHANNEL_COUNT,
        bitsPerSample: Int = BITS_PER_SAMPLE
    ) {
        val byteRate = sampleRate.toLong() * channels * bitsPerSample / 8L
        val blockAlign = (channels * bitsPerSample / 8)
        val totalDataLen = totalPcmBytes + 36L
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        writeIntLE(header, 4, totalDataLen.toInt())
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        writeIntLE(header, 16, 16)
        writeShortLE(header, 20, 1) // PCM
        writeShortLE(header, 22, channels)
        writeIntLE(header, 24, sampleRate)
        writeIntLE(header, 28, byteRate.toInt())
        writeShortLE(header, 32, blockAlign)
        writeShortLE(header, 34, bitsPerSample)
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        writeIntLE(header, 40, totalPcmBytes.toInt())
        out.seek(0L)
        out.write(header)
    }

    fun wrapPcmAsWavFile(
        pcmBytes: ByteArray,
        targetFile: File,
        sampleRate: Int = SAMPLE_RATE_HZ
    ): File {
        targetFile.parentFile?.mkdirs()
        RandomAccessFile(targetFile, "rw").use { raf ->
            raf.setLength(0L)
            writeWavHeader(raf, pcmBytes.size.toLong(), sampleRate)
            raf.seek(44L)
            raf.write(pcmBytes)
        }
        return targetFile
    }

    private fun writeIntLE(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value shr 8) and 0xFF).toByte()
        dst[offset + 2] = ((value shr 16) and 0xFF).toByte()
        dst[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }
}

/**
 * Captures 16 kHz mono 16-bit PCM microphone audio, writes a full local WAV backup for
 * the Voice Library, emits live normalized amplitude samples for the waveform meter,
 * and streams speech via Gemini Transcribe Live 1 WebSockets (when a Gemini BYOK key
 * is active) with seamless automatic fallback to rolling built-in Gemini segments.
 */
class LiveTranscriptionController(
    baseHttpClient: OkHttpClient = RetrofitClient.okHttpClient
) {
    companion object {
        private const val STREAM_FRAME_BYTES = 8_000 // 250 ms at 16 kHz * 2 bytes/sample
        private const val ROLLING_SEGMENT_BYTES = 144_000 // ~4.5 s of 16 kHz mono PCM
        private const val MIN_TRAILING_SEGMENT_BYTES = 24_000 // ~0.75 s
        private const val SPEECH_ACTIVITY_THRESHOLD = 450
        private const val MAX_PENDING_WS_FRAMES = 8
    }

    private val wsClient: OkHttpClient = baseHttpClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val active = AtomicBoolean(false)
    private val useRollingFallback = AtomicBoolean(false)
    private val wsSetupReady = AtomicBoolean(false)

    private var sessionScope: CoroutineScope? = null
    private var captureJob: Job? = null
    private var segmentWorkerJob: Job? = null
    private var webSocket: WebSocket? = null
    private var backupFile: File? = null

    private val pendingWsFrames = ConcurrentLinkedQueue<ByteArray>()
    private val rollingSegmentQueue = ConcurrentLinkedQueue<ByteArray>()

    fun isActive(): Boolean = active.get()

    @SuppressLint("MissingPermission")
    fun start(
        outputWavFile: File,
        tempCacheDir: File,
        geminiByokApiKey: String?,
        sourceLangHint: String,
        speakerLabels: Boolean,
        onStatusChanged: (LiveStreamStatus, String, String?) -> Unit,
        onAmplitude: (Float) -> Unit,
        onLiveTextAppended: (String) -> Unit,
        onTranscribeRollingSegment: suspend (File) -> String?
    ): Boolean {
        if (!active.compareAndSet(false, true)) return false

        val minBuf = AudioRecord.getMinBufferSize(
            GeminiTranscribeLiveProtocol.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            active.set(false)
            return false
        }
        val bufferSize = maxOf(minBuf * 2, STREAM_FRAME_BYTES)
        val audioRecord = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                GeminiTranscribeLiveProtocol.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (_: Exception) {
            active.set(false)
            return false
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            try { audioRecord.release() } catch (_: Exception) {}
            active.set(false)
            return false
        }

        try {
            audioRecord.startRecording()
        } catch (_: Exception) {
            try { audioRecord.release() } catch (_: Exception) {}
            active.set(false)
            return false
        }

        backupFile = outputWavFile
        pendingWsFrames.clear()
        rollingSegmentQueue.clear()
        wsSetupReady.set(false)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        sessionScope = scope

        val hasByokGemini = !geminiByokApiKey.isNullOrBlank()
        useRollingFallback.set(!hasByokGemini)

        if (hasByokGemini) {
            onStatusChanged(LiveStreamStatus.CONNECTING, "Gemini Transcribe Live 1", null)
            openGeminiLiveSocket(
                apiKey = geminiByokApiKey!!,
                sourceLangHint = sourceLangHint,
                speakerLabels = speakerLabels,
                onStatusChanged = onStatusChanged,
                onLiveTextAppended = onLiveTextAppended
            )
        } else {
            onStatusChanged(LiveStreamStatus.LISTENING_LIVE, "Built-in Live Stream", null)
        }

        // Background consumer for rolling WAV segment fallback / built-in live mode
        segmentWorkerJob = scope.launch {
            var segCounter = 0
            while (active.get() || rollingSegmentQueue.isNotEmpty()) {
                val pcm = rollingSegmentQueue.poll()
                if (pcm == null) {
                    kotlinx.coroutines.delay(150)
                    continue
                }
                val segFile = File(tempCacheDir, "live_seg_${System.currentTimeMillis()}_${segCounter++}.wav")
                try {
                    GeminiTranscribeLiveProtocol.wrapPcmAsWavFile(pcm, segFile)
                    val text = onTranscribeRollingSegment(segFile)?.trim()
                    if (!text.isNullOrEmpty()) {
                        onLiveTextAppended(text)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    // Preserve continuous backup WAV even if a single rolling slice encounters network noise
                } finally {
                    try { segFile.delete() } catch (_: Exception) {}
                }
            }
        }

        captureJob = scope.launch {
            outputWavFile.parentFile?.mkdirs()
            val frameReadBuffer = ByteArray(STREAM_FRAME_BYTES)
            val rollingBuffer = ByteArrayOutputStream()
            var rollingPeak = 0
            var totalPcmBytes = 0L
            var raf: RandomAccessFile? = null

            try {
                raf = RandomAccessFile(outputWavFile, "rw").apply {
                    setLength(0L)
                    GeminiTranscribeLiveProtocol.writeWavHeader(this, 0L)
                    seek(44L)
                }
                while (active.get()) {
                    val read = audioRecord.read(frameReadBuffer, 0, frameReadBuffer.size)
                    if (read <= 0) {
                        kotlinx.coroutines.delay(25)
                        continue
                    }
                    raf.write(frameReadBuffer, 0, read)
                    totalPcmBytes += read

                    val peak = GeminiTranscribeLiveProtocol.computePcmPeakAmplitude(frameReadBuffer, read)
                    onAmplitude(AudioRecorder.normalizeAmplitude(peak))

                    val frameCopy = frameReadBuffer.copyOf(read)
                    if (!useRollingFallback.get()) {
                        sendOrQueueWsFrame(frameCopy)
                    } else {
                        rollingBuffer.write(frameCopy)
                        if (peak > rollingPeak) rollingPeak = peak
                        if (rollingBuffer.size() >= ROLLING_SEGMENT_BYTES) {
                            val bytes = rollingBuffer.toByteArray()
                            rollingBuffer.reset()
                            if (rollingPeak >= SPEECH_ACTIVITY_THRESHOLD) {
                                rollingSegmentQueue.offer(bytes)
                            }
                            rollingPeak = 0
                        }
                    }
                }

                if (useRollingFallback.get() &&
                    rollingBuffer.size() >= MIN_TRAILING_SEGMENT_BYTES &&
                    rollingPeak >= SPEECH_ACTIVITY_THRESHOLD
                ) {
                    rollingSegmentQueue.offer(rollingBuffer.toByteArray())
                    rollingBuffer.reset()
                }
            } finally {
                try { audioRecord.stop() } catch (_: Exception) {}
                try { audioRecord.release() } catch (_: Exception) {}
                try {
                    if (raf != null) {
                        GeminiTranscribeLiveProtocol.writeWavHeader(raf, totalPcmBytes)
                        raf.close()
                    }
                } catch (_: Exception) {}
            }
        }

        return true
    }

    private fun openGeminiLiveSocket(
        apiKey: String,
        sourceLangHint: String,
        speakerLabels: Boolean,
        onStatusChanged: (LiveStreamStatus, String, String?) -> Unit,
        onLiveTextAppended: (String) -> Unit
    ) {
        val request = Request.Builder()
            .url(GeminiTranscribeLiveProtocol.LIVE_WS_ENDPOINT)
            .addHeader("x-goog-api-key", apiKey)
            .build()

        webSocket = wsClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(GeminiTranscribeLiveProtocol.buildSetupMessageJson(sourceLangHint, speakerLabels))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncomingSocketText(text, onStatusChanged, onLiveTextAppended)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleIncomingSocketText(bytes.utf8(), onStatusChanged, onLiveTextAppended)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (active.get() && useRollingFallback.compareAndSet(false, true)) {
                    pendingWsFrames.clear()
                    onStatusChanged(LiveStreamStatus.LISTENING_LIVE, "Built-in Live Stream", null)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (active.get() && code != 1000 && useRollingFallback.compareAndSet(false, true)) {
                    pendingWsFrames.clear()
                    onStatusChanged(LiveStreamStatus.LISTENING_LIVE, "Built-in Live Stream", null)
                }
            }
        })
    }

    private fun handleIncomingSocketText(
        rawText: String,
        onStatusChanged: (LiveStreamStatus, String, String?) -> Unit,
        onLiveTextAppended: (String) -> Unit
    ) {
        when (val event = GeminiTranscribeLiveProtocol.extractServerEvent(rawText)) {
            is LiveServerEvent.SetupComplete -> {
                wsSetupReady.set(true)
                onStatusChanged(LiveStreamStatus.LISTENING_LIVE, "Gemini Transcribe Live 1", null)
                flushPendingWsFrames()
            }
            is LiveServerEvent.TranscriptText -> {
                if (event.text.isNotEmpty()) {
                    onLiveTextAppended(event.text)
                }
            }
            is LiveServerEvent.Error -> {
                if (active.get() && useRollingFallback.compareAndSet(false, true)) {
                    pendingWsFrames.clear()
                    try { webSocket?.close(1000, "Switching to fallback") } catch (_: Exception) {}
                    onStatusChanged(LiveStreamStatus.LISTENING_LIVE, "Built-in Live Stream", null)
                }
            }
            LiveServerEvent.Ignored -> Unit
        }
    }

    private fun sendOrQueueWsFrame(frame: ByteArray) {
        val socket = webSocket ?: return
        if (wsSetupReady.get()) {
            socket.send(GeminiTranscribeLiveProtocol.buildRealtimePcmChunkJson(frame))
        } else {
            while (pendingWsFrames.size >= MAX_PENDING_WS_FRAMES) {
                pendingWsFrames.poll()
            }
            pendingWsFrames.offer(frame)
        }
    }

    private fun flushPendingWsFrames() {
        val socket = webSocket ?: return
        while (true) {
            val next = pendingWsFrames.poll() ?: break
            socket.send(GeminiTranscribeLiveProtocol.buildRealtimePcmChunkJson(next))
        }
    }

    suspend fun stop(waitForTrailingSegmentMs: Long = 10_000L): File? = withContext(Dispatchers.IO) {
        active.set(false)
        try {
            captureJob?.join()
        } catch (_: Exception) {}
        captureJob = null

        try {
            webSocket?.let { socket ->
                if (wsSetupReady.get()) {
                    socket.send(GeminiTranscribeLiveProtocol.buildAudioStreamEndJson())
                }
                socket.close(1000, "Recording stopped")
            }
        } catch (_: Exception) {}
        webSocket = null
        wsSetupReady.set(false)
        pendingWsFrames.clear()

        try {
            kotlinx.coroutines.withTimeoutOrNull(waitForTrailingSegmentMs) {
                segmentWorkerJob?.join()
            }
            segmentWorkerJob?.cancelAndJoin()
        } catch (_: Exception) {}
        segmentWorkerJob = null
        rollingSegmentQueue.clear()
        sessionScope = null

        val out = backupFile
        backupFile = null
        if (out != null && out.exists() && out.length() > 44L) out else null
    }

    fun releaseImmediate() {
        active.set(false)
        try { webSocket?.cancel() } catch (_: Exception) {}
        webSocket = null
        captureJob?.cancel()
        segmentWorkerJob?.cancel()
        pendingWsFrames.clear()
        rollingSegmentQueue.clear()
    }
}
