package com.example.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class StagedSharedAudio(
    val file: File,
    val displayName: String,
    val extension: String,
    val mimeType: String
)

data class PendingSharedAudioBatch(
    val id: Long = System.nanoTime(),
    val items: List<StagedSharedAudio>,
    val failedCount: Int = 0
)

/**
 * Extracts and stages audio files shared via Android ACTION_SEND / ACTION_SEND_MULTIPLE
 * (e.g. WhatsApp .opus PTT notes, Telegram .ogg/.oga voice messages, and standard audio clips).
 */
object SharedAudioInbox {
    private const val STAGING_DIR_NAME = "shared_audio_inbox"
    private const val STALE_STAGE_MAX_AGE_MS = 60L * 60L * 1000L // 1 hour

    private val KNOWN_AUDIO_EXTENSIONS = setOf(
        "opus", "ogg", "oga", "mp3", "wav", "m4a", "aac", "mp4", "3gp", "3gpp", "amr", "flac", "webm"
    )

    fun extractSharedAudioUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val action = intent.action ?: return emptyList()
        val uris = LinkedHashSet<Uri>()

        when (action) {
            Intent.ACTION_SEND -> {
                val single = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (single != null) {
                    uris.add(single)
                } else {
                    val clip = intent.clipData
                    if (clip != null) {
                        for (i in 0 until clip.itemCount) {
                            clip.getItemAt(i)?.uri?.let { uris.add(it) }
                        }
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val multiple = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (!multiple.isNullOrEmpty()) {
                    uris.addAll(multiple)
                } else {
                    val clip = intent.clipData
                    if (clip != null) {
                        for (i in 0 until clip.itemCount) {
                            clip.getItemAt(i)?.uri?.let { uris.add(it) }
                        }
                    }
                }
            }
        }
        return uris.toList()
    }

    /**
     * Extracts shared URIs and clears the share payload from the Intent so configuration changes
     * never replay an already-consumed share.
     */
    fun consumeShareActionFromIntent(intent: Intent?): List<Uri> {
        val uris = extractSharedAudioUris(intent)
        if (uris.isNotEmpty() && intent != null) {
            intent.action = Intent.ACTION_MAIN
            intent.removeExtra(Intent.EXTRA_STREAM)
            intent.clipData = null
        }
        return uris
    }

    fun resolveAudioExtension(
        mimeType: String?,
        displayName: String?,
        uriPath: String? = null
    ): String {
        val nameExt = displayName
            ?.substringAfterLast('.', missingDelimiterValue = "")
            ?.trim()
            ?.lowercase()
            .orEmpty()
        if (nameExt in KNOWN_AUDIO_EXTENSIONS) {
            return if (nameExt == "3gpp") "3gp" else nameExt
        }

        val pathExt = uriPath
            ?.substringAfterLast('/', missingDelimiterValue = uriPath)
            ?.substringAfterLast('.', missingDelimiterValue = "")
            ?.trim()
            ?.lowercase()
            .orEmpty()
        if (pathExt in KNOWN_AUDIO_EXTENSIONS) {
            return if (pathExt == "3gpp") "3gp" else pathExt
        }

        val mime = mimeType?.lowercase().orEmpty()
        return when {
            mime.contains("opus") -> "opus"
            mime.contains("ogg") || mime.contains("oga") -> "ogg"
            mime.contains("mpeg") || mime.contains("mp3") -> "mp3"
            mime.contains("wav") || mime.contains("wave") -> "wav"
            mime.contains("m4a") -> "m4a"
            mime.contains("aac") -> "aac"
            mime.contains("3gpp") || mime.contains("3gp") -> "3gp"
            mime.contains("amr") -> "amr"
            mime.contains("webm") -> "webm"
            mime.contains("flac") -> "flac"
            mime.contains("mp4") -> "mp4"
            else -> "mp4"
        }
    }

    fun extensionToGeminiMimeType(extension: String): String {
        return when (extension.trim().lowercase()) {
            "opus", "oga", "ogg" -> "audio/ogg"
            "mp3" -> "audio/mp3"
            "wav" -> "audio/wav"
            "m4a" -> "audio/m4a"
            "aac" -> "audio/aac"
            "3gp", "3gpp" -> "audio/3gpp"
            "amr" -> "audio/amr"
            "webm" -> "audio/webm"
            "flac" -> "audio/flac"
            else -> "audio/mp4"
        }
    }

    fun isSupportedIncomingAudio(mimeType: String?, displayName: String?, uriPath: String?): Boolean {
        val mime = mimeType?.lowercase().orEmpty()
        if (mime.startsWith("audio/") || mime == "application/ogg") return true
        if (mime.isNotBlank() && mime != "application/octet-stream" && mime != "*/*") {
            return false
        }
        val nameExt = displayName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val pathExt = uriPath?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return nameExt in KNOWN_AUDIO_EXTENSIONS || pathExt in KNOWN_AUDIO_EXTENSIONS || mime == "application/octet-stream"
    }

    fun buildCleanDisplayName(rawDisplayName: String?, fallbackIndex: Int): String {
        val base = rawDisplayName
            ?.substringBeforeLast('.', missingDelimiterValue = rawDisplayName)
            ?.trim()
            .orEmpty()
        return base.ifBlank { "Shared Voice Note #$fallbackIndex" }
    }

    suspend fun stageSharedUris(
        context: Context,
        uris: List<Uri>
    ): PendingSharedAudioBatch? = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext null

        val stagingDir = File(context.cacheDir, STAGING_DIR_NAME).apply { mkdirs() }
        val now = System.currentTimeMillis()
        stagingDir.listFiles()?.forEach { existing ->
            if (now - existing.lastModified() > STALE_STAGE_MAX_AGE_MS) {
                existing.delete()
            }
        }

        val contentResolver = context.contentResolver
        val stagedItems = mutableListOf<StagedSharedAudio>()
        var failedCount = 0

        uris.forEachIndexed { index, uri ->
            try {
                val rawMime = contentResolver.getType(uri)
                val rawName = queryDisplayName(context, uri)
                if (!isSupportedIncomingAudio(rawMime, rawName, uri.lastPathSegment)) {
                    failedCount++
                    return@forEachIndexed
                }

                val ext = resolveAudioExtension(rawMime, rawName, uri.lastPathSegment)
                val geminiMime = extensionToGeminiMimeType(ext)
                val stagedFile = File(stagingDir, "shared_${now}_${index}.$ext")

                val copied = contentResolver.openInputStream(uri)?.use { input ->
                    stagedFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                    true
                } ?: false

                if (copied && stagedFile.exists() && stagedFile.length() > 0L) {
                    stagedItems.add(
                        StagedSharedAudio(
                            file = stagedFile,
                            displayName = buildCleanDisplayName(rawName, index + 1),
                            extension = ext,
                            mimeType = geminiMime
                        )
                    )
                } else {
                    stagedFile.delete()
                    failedCount++
                }
            } catch (_: Exception) {
                failedCount++
            }
        }

        if (stagedItems.isEmpty() && failedCount == 0) {
            null
        } else {
            PendingSharedAudioBatch(items = stagedItems, failedCount = failedCount)
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        } ?: uri.lastPathSegment
    }
}
