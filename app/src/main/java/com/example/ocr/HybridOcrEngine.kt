package com.example.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.data.OcrResult
import com.example.data.api.RetrofitClient
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class OcrEngineMode(
    val storageKey: String,
    val label: String,
    val shortLabel: String
) {
    AUTOMATIC("automatic", "Automatic", "Automatic · Gemini first"),
    ONLINE_GEMINI("online_gemini", "Online Gemini", "Online Gemini"),
    TESSERACT("tesseract", "Tesseract", "Tesseract (Offline)"),
    ML_KIT("ml_kit", "ML Kit", "ML Kit (Offline)");

    companion object {
        fun fromStorageKey(key: String?): OcrEngineMode {
            return entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: AUTOMATIC
        }
    }
}

enum class OcrLanguagePack(
    val code: String,
    val displayName: String,
    val scriptLabel: String,
    val approxSizeLabel: String,
    val downloadUrl: String
) {
    ENGLISH(
        code = "eng",
        displayName = "English",
        scriptLabel = "Latin script",
        approxSizeLabel = "4.1 MB",
        downloadUrl = "https://github.com/tesseract-ocr/tessdata_fast/raw/main/eng.traineddata"
    ),
    AMHARIC(
        code = "amh",
        displayName = "አማርኛ · Amharic",
        scriptLabel = "Ge'ez script",
        approxSizeLabel = "5.5 MB",
        downloadUrl = "https://github.com/tesseract-ocr/tessdata_fast/raw/main/amh.traineddata"
    )
}

data class OcrLanguagePackState(
    val pack: OcrLanguagePack,
    val isDownloaded: Boolean,
    val sizeBytes: Long,
    val isDownloading: Boolean = false,
    val progress: Float? = null,
    val error: String? = null
) {
    fun formattedSize(): String {
        if (!isDownloaded || sizeBytes <= 0L) return pack.approxSizeLabel
        val mb = sizeBytes / (1024.0 * 1024.0)
        return if (mb >= 0.1) {
            String.format(Locale.US, "%.1f MB", mb)
        } else {
            val kb = (sizeBytes / 1024L).coerceAtLeast(1L)
            "$kb KB"
        }
    }
}

/**
 * Manages static non-executable Tesseract LSTM `.traineddata` packs stored strictly
 * inside app-private storage (`filesDir/tesseract/tessdata/`).
 */
class OcrLanguagePackManager(
    context: Context,
    private val httpClient: OkHttpClient = RetrofitClient.okHttpClient,
    private val minValidBytes: Long = DEFAULT_MIN_VALID_BYTES,
    private val urlResolver: (OcrLanguagePack) -> String = { it.downloadUrl }
) {
    companion object {
        private const val DEFAULT_MIN_VALID_BYTES = 64 * 1024L
        private const val MAX_PACK_BYTES = 40 * 1024 * 1024L
        private const val BUFFER_SIZE = 16 * 1024
    }

    private val appContext = context.applicationContext

    fun getTessDataRootDir(): File = File(appContext.filesDir, "tesseract")

    fun getTessDataDir(): File = File(getTessDataRootDir(), "tessdata")

    fun getPackFile(pack: OcrLanguagePack): File {
        return File(getTessDataDir(), "${pack.code}.traineddata")
    }

    fun isPackInstalled(pack: OcrLanguagePack): Boolean {
        val file = getPackFile(pack)
        return file.isFile && file.length() >= minValidBytes
    }

    fun snapshotStates(): List<OcrLanguagePackState> {
        return OcrLanguagePack.entries.map { pack ->
            val file = getPackFile(pack)
            val installed = file.isFile && file.length() >= minValidBytes
            OcrLanguagePackState(
                pack = pack,
                isDownloaded = installed,
                sizeBytes = if (installed) file.length() else 0L
            )
        }
    }

    fun resolveTesseractLanguageArg(sourceLangHint: String): String? {
        val hasAmh = isPackInstalled(OcrLanguagePack.AMHARIC)
        val hasEng = isPackInstalled(OcrLanguagePack.ENGLISH)
        return when {
            HybridOcrRouter.isEthiopicHint(sourceLangHint) -> when {
                hasAmh && hasEng -> "amh+eng"
                hasAmh -> "amh"
                else -> null
            }
            HybridOcrRouter.isLatinHint(sourceLangHint) -> when {
                hasEng && hasAmh -> "eng+amh"
                hasEng -> "eng"
                else -> null
            }
            else -> when {
                hasAmh && hasEng -> "amh+eng"
                hasAmh -> "amh"
                hasEng -> "eng"
                else -> null
            }
        }
    }

    suspend fun downloadPack(
        pack: OcrLanguagePack,
        onProgress: (Float?) -> Unit
    ): Result<Long> = withContext(Dispatchers.IO) {
        val dir = getTessDataDir()
        if (!dir.exists() && !dir.mkdirs()) {
            return@withContext Result.failure(IllegalStateException("Could not create offline OCR folder."))
        }
        val targetFile = getPackFile(pack)
        val tempFile = File(dir, "${pack.code}.traineddata.part")
        if (tempFile.exists()) tempFile.delete()

        val url = urlResolver(pack)
        val request = Request.Builder().url(url).get().build()

        try {
            onProgress(0f)
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Download failed (HTTP ${response.code}). Check your internet connection.")
                    )
                }
                val body = response.body
                    ?: return@withContext Result.failure(IllegalStateException("Empty download response."))
                val totalBytes = body.contentLength()
                if (totalBytes > MAX_PACK_BYTES) {
                    return@withContext Result.failure(IllegalStateException("Language pack exceeded maximum allowed size."))
                }

                var downloaded = 0L
                val buffer = ByteArray(BUFFER_SIZE)
                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            downloaded += read
                            if (downloaded > MAX_PACK_BYTES) {
                                throw IllegalStateException("Language pack download exceeded safe limit.")
                            }
                            output.write(buffer, 0, read)
                            if (totalBytes > 0L) {
                                onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                            } else {
                                onProgress(null)
                            }
                        }
                    }
                }

                if (downloaded < minValidBytes) {
                    tempFile.delete()
                    return@withContext Result.failure(
                        IllegalStateException("Downloaded file was incomplete. Please try again.")
                    )
                }

                if (targetFile.exists()) targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                onProgress(1f)
                Result.success(targetFile.length())
            }
        } catch (ce: CancellationException) {
            tempFile.delete()
            throw ce
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(IllegalStateException(e.message ?: "Failed to download ${pack.displayName} language data.", e))
        }
    }

    fun deletePack(pack: OcrLanguagePack): Boolean {
        val file = getPackFile(pack)
        val part = File(getTessDataDir(), "${pack.code}.traineddata.part")
        if (part.exists()) part.delete()
        return if (file.exists()) file.delete() else true
    }
}

interface LocalOcrRunner {
    suspend fun recognizeWithTesseract(imageFile: File, dataPath: String, languages: String): String
    suspend fun recognizeWithMlKit(imageFile: File): String
}

class AndroidLocalOcrRunner(context: Context) : LocalOcrRunner {
    private val appContext = context.applicationContext

    override suspend fun recognizeWithTesseract(
        imageFile: File,
        dataPath: String,
        languages: String
    ): String = withContext(Dispatchers.IO) {
        val bitmap = decodeBoundedBitmap(imageFile, maxDimension = 2048)
            ?: throw IllegalStateException("Unable to decode image for Tesseract OCR.")
        val tess = TessBaseAPI()
        try {
            val initialized = tess.init(dataPath, languages)
            if (!initialized) {
                throw IllegalStateException("Could not initialize Tesseract language pack ($languages).")
            }
            tess.setImage(bitmap)
            tess.utF8Text.orEmpty().trim()
        } finally {
            try {
                tess.recycle()
            } catch (_: Exception) {}
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    override suspend fun recognizeWithMlKit(imageFile: File): String = withContext(Dispatchers.IO) {
        val image = InputImage.fromFilePath(appContext, Uri.fromFile(imageFile))
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            suspendCancellableCoroutine { continuation ->
                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        if (continuation.isActive) {
                            continuation.resume(visionText.text.trim())
                        }
                    }
                    .addOnFailureListener { error ->
                        if (continuation.isActive) {
                            continuation.resumeWithException(error)
                        }
                    }
            }
        } finally {
            try {
                recognizer.close()
            } catch (_: Exception) {}
        }
    }

    private fun decodeBoundedBitmap(imageFile: File, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imageFile.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(imageFile.absolutePath, opts)
    }
}

object HybridOcrRouter {
    fun isEthiopicHint(sourceLangHint: String): Boolean {
        val normalized = sourceLangHint.lowercase(Locale.US)
        return normalized.contains("amharic") ||
            normalized.contains("tigrinya") ||
            normalized.contains("ge'ez") ||
            normalized.contains("geez") ||
            sourceLangHint.contains("አማርኛ") ||
            sourceLangHint.contains("ትግርኛ")
    }

    fun isLatinHint(sourceLangHint: String): Boolean {
        val normalized = sourceLangHint.lowercase(Locale.US)
        return normalized.contains("english") ||
            normalized.contains("oromo") ||
            normalized.contains("somali") ||
            normalized.contains("french") ||
            normalized.contains("latin")
    }

    suspend fun execute(
        imageFile: File,
        sourceLangHint: String,
        engineMode: OcrEngineMode,
        isOfflineMode: Boolean,
        packManager: OcrLanguagePackManager?,
        localRunner: LocalOcrRunner?,
        onlineGeminiScan: suspend () -> OcrResult
    ): OcrResult {
        return when (engineMode) {
            OcrEngineMode.ONLINE_GEMINI -> {
                if (isOfflineMode) {
                    OcrResult(
                        error = "Offline mode is active. Turn off Offline Mode for Online Gemini OCR, or switch engine to Automatic, Tesseract, or ML Kit."
                    )
                } else {
                    val res = onlineGeminiScan()
                    if (res.error == null && res.engineUsed.isBlank()) {
                        res.copy(engineUsed = "Online Gemini")
                    } else {
                        res
                    }
                }
            }

            OcrEngineMode.TESSERACT -> runTesseract(
                imageFile = imageFile,
                sourceLangHint = sourceLangHint,
                packManager = packManager,
                localRunner = localRunner,
                engineLabel = "Tesseract (Offline)"
            )

            OcrEngineMode.ML_KIT -> runMlKit(
                imageFile = imageFile,
                sourceLangHint = sourceLangHint,
                localRunner = localRunner,
                engineLabel = "ML Kit (Offline)"
            )

            OcrEngineMode.AUTOMATIC -> {
                var onlineError: String? = null
                if (!isOfflineMode) {
                    val onlineResult = onlineGeminiScan()
                    if (onlineResult.error == null && onlineResult.transcription.isNotBlank()) {
                        return onlineResult.copy(
                            engineUsed = onlineResult.engineUsed.ifBlank { "Online Gemini" }
                        )
                    }
                    onlineError = onlineResult.error
                }

                // Gemini-first failed or offline mode is active: attempt best available offline engine
                val offlineAttempt = attemptAutomaticOfflineFallback(
                    imageFile = imageFile,
                    sourceLangHint = sourceLangHint,
                    packManager = packManager,
                    localRunner = localRunner
                )
                if (offlineAttempt != null && offlineAttempt.error == null && offlineAttempt.transcription.isNotBlank()) {
                    return offlineAttempt
                }

                val missingHint = if (isEthiopicHint(sourceLangHint)) {
                    "Download the Amharic offline Tesseract pack (5.5 MB) for offline Ge'ez OCR."
                } else {
                    "Download an offline Tesseract language pack (Amharic 5.5 MB / English 4.1 MB) in Text recognition settings."
                }
                val combinedError = when {
                    !onlineError.isNullOrBlank() -> "$onlineError Offline fallback unavailable — $missingHint"
                    offlineAttempt?.error != null -> offlineAttempt.error
                    else -> "Offline mode is active. $missingHint"
                }
                OcrResult(error = combinedError)
            }
        }
    }

    private suspend fun attemptAutomaticOfflineFallback(
        imageFile: File,
        sourceLangHint: String,
        packManager: OcrLanguagePackManager?,
        localRunner: LocalOcrRunner?
    ): OcrResult? {
        if (localRunner == null) return null
        return if (isLatinHint(sourceLangHint)) {
            val mlKit = runMlKit(imageFile, sourceLangHint, localRunner, "ML Kit (Offline fallback)")
            if (mlKit.error == null && mlKit.transcription.isNotBlank()) {
                mlKit
            } else if (packManager?.resolveTesseractLanguageArg(sourceLangHint) != null) {
                runTesseract(imageFile, sourceLangHint, packManager, localRunner, "Tesseract (Offline fallback)")
            } else {
                mlKit
            }
        } else if (isEthiopicHint(sourceLangHint)) {
            runTesseract(imageFile, sourceLangHint, packManager, localRunner, "Tesseract (Offline fallback)")
        } else {
            if (packManager?.resolveTesseractLanguageArg(sourceLangHint) != null) {
                val tess = runTesseract(imageFile, sourceLangHint, packManager, localRunner, "Tesseract (Offline fallback)")
                if (tess.error == null && tess.transcription.isNotBlank()) return tess
            }
            val mlKit = runMlKit(imageFile, sourceLangHint, localRunner, "ML Kit (Offline fallback)")
            if (mlKit.error == null && mlKit.transcription.isNotBlank()) mlKit else null
        }
    }

    private suspend fun runTesseract(
        imageFile: File,
        sourceLangHint: String,
        packManager: OcrLanguagePackManager?,
        localRunner: LocalOcrRunner?,
        engineLabel: String
    ): OcrResult {
        if (packManager == null || localRunner == null) {
            return OcrResult(error = "Offline Tesseract OCR is unavailable in this environment.")
        }
        val langArg = packManager.resolveTesseractLanguageArg(sourceLangHint)
        if (langArg.isNullOrBlank()) {
            val needed = if (isEthiopicHint(sourceLangHint)) {
                "Amharic (5.5 MB)"
            } else if (isLatinHint(sourceLangHint)) {
                "English (4.1 MB)"
            } else {
                "Amharic (5.5 MB) or English (4.1 MB)"
            }
            return OcrResult(error = "Offline Tesseract data not downloaded. Download $needed under Language data first.")
        }
        return try {
            val text = localRunner.recognizeWithTesseract(
                imageFile = imageFile,
                dataPath = packManager.getTessDataRootDir().absolutePath,
                languages = langArg
            ).trim()
            if (text.isBlank()) {
                OcrResult(error = "Tesseract could not detect readable text. Try Online Gemini or a clearer photo.")
            } else {
                val detected = when {
                    text.any { it in '\u1200'..'\u137F' } -> "Amharic / Ge'ez"
                    langArg.startsWith("amh") -> "Amharic / Ge'ez"
                    else -> "English / Latin"
                }
                OcrResult(
                    originalLanguage = detected,
                    transcription = text,
                    translation = "",
                    engineUsed = engineLabel
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: UnsatisfiedLinkError) {
            OcrResult(error = "Tesseract native engine is unavailable on this device. Switch to Online Gemini.")
        } catch (e: Exception) {
            OcrResult(error = "Tesseract OCR failed: ${e.message ?: "Unknown error"}")
        }
    }

    private suspend fun runMlKit(
        imageFile: File,
        sourceLangHint: String,
        localRunner: LocalOcrRunner?,
        engineLabel: String
    ): OcrResult {
        if (localRunner == null) {
            return OcrResult(error = "Offline ML Kit OCR is unavailable in this environment.")
        }
        return try {
            val text = localRunner.recognizeWithMlKit(imageFile).trim()
            if (text.isBlank()) {
                val tip = if (isEthiopicHint(sourceLangHint)) {
                    "ML Kit only reads Latin script and does not support Amharic/Ge'ez. Switch to Online Gemini or Tesseract."
                } else {
                    "ML Kit could not detect readable Latin text. For Amharic or handwriting, switch to Online Gemini."
                }
                OcrResult(error = tip)
            } else {
                OcrResult(
                    originalLanguage = "Latin / English",
                    transcription = text,
                    translation = "",
                    engineUsed = engineLabel
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            OcrResult(error = "ML Kit OCR failed: ${e.message ?: "Unknown error"}")
        }
    }
}
