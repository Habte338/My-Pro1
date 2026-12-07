package com.example.utils

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil

data class AudioChunk(
    val file: File,
    val isTemporary: Boolean,
    val partIndex: Int,
    val totalParts: Int
)

/**
 * Splits long or large audio files into smaller sequential segments so long voice recordings
 * and large uploads never hit inline-payload size limits or single-request timeouts.
 */
object AudioChunker {
    const val CHUNK_THRESHOLD_BYTES: Long = 10L * 1024L * 1024L // 10 MB
    const val MAX_CHUNK_DURATION_US: Long = 8L * 60L * 1_000_000L // 8 minutes
    const val HARD_INLINE_LIMIT_BYTES: Long = 19L * 1024L * 1024L // 19 MB Gemini inline cap
    private const val MIN_FILE_BYTES_FOR_INSPECTION: Long = 128L * 1024L // Skip media extractors for tiny clips/tests

    fun splitIfNeeded(
        sourceFile: File,
        cacheDir: File? = sourceFile.parentFile
    ): List<AudioChunk> {
        if (!sourceFile.exists() || sourceFile.length() == 0L) {
            return emptyList()
        }

        val ext = sourceFile.extension.lowercase()
        val fileSize = sourceFile.length()

        // Fast path for tiny files and JVM test stubs
        if (fileSize <= MIN_FILE_BYTES_FOR_INSPECTION) {
            return listOf(AudioChunk(file = sourceFile, isTemporary = false, partIndex = 1, totalParts = 1))
        }

        val targetDir = (cacheDir ?: sourceFile.parentFile ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp"))
            .apply { mkdirs() }

        if (ext == "wav") {
            val wavChunks = splitWavFileIfNeeded(
                sourceFile = sourceFile,
                outDir = targetDir,
                maxBytesPerChunk = CHUNK_THRESHOLD_BYTES,
                maxDurationSeconds = (MAX_CHUNK_DURATION_US / 1_000_000L).toInt()
            )
            if (wavChunks.isNotEmpty()) {
                return wavChunks
            }
        }

        if (ext in setOf("mp4", "m4a", "3gp", "aac")) {
            val muxedChunks = splitMediaContainerIfNeeded(sourceFile, targetDir)
            if (muxedChunks.isNotEmpty()) {
                return muxedChunks
            }
        }

        if (fileSize <= HARD_INLINE_LIMIT_BYTES) {
            return listOf(AudioChunk(file = sourceFile, isTemporary = false, partIndex = 1, totalParts = 1))
        }

        throw IllegalStateException(
            "This $ext audio file (${fileSize / (1024 * 1024)} MB) exceeds the 19 MB single-request limit and could not be auto-split. Convert to M4A, MP4, or WAV to transcribe large files."
        )
    }

    internal fun splitWavFileIfNeeded(
        sourceFile: File,
        outDir: File,
        maxBytesPerChunk: Long = CHUNK_THRESHOLD_BYTES,
        maxDurationSeconds: Int = 480
    ): List<AudioChunk> {
        return try {
            RandomAccessFile(sourceFile, "r").use { raf ->
                if (raf.length() < 44L) return emptyList()
                val header = ByteArray(12)
                raf.readFully(header)
                val riff = String(header, 0, 4, Charsets.US_ASCII)
                val wave = String(header, 8, 4, Charsets.US_ASCII)
                if (riff != "RIFF" || wave != "WAVE") return emptyList()

                var audioFormat = 1
                var numChannels = 1
                var sampleRate = 16000
                var byteRate = 32000
                var blockAlign = 2
                var bitsPerSample = 16
                var dataOffset = -1L
                var dataSize = 0L

                while (raf.filePointer + 8 <= raf.length()) {
                    val subHeader = ByteArray(8)
                    raf.readFully(subHeader)
                    val chunkId = String(subHeader, 0, 4, Charsets.US_ASCII)
                    val chunkSize = ByteBuffer.wrap(subHeader, 4, 4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .int.toLong() and 0xFFFFFFFFL

                    if (chunkId == "fmt " && chunkSize >= 16L && raf.filePointer + chunkSize <= raf.length()) {
                        val fmtBytes = ByteArray(16)
                        raf.readFully(fmtBytes)
                        val buf = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = buf.short.toInt() and 0xFFFF
                        numChannels = buf.short.toInt() and 0xFFFF
                        sampleRate = buf.int
                        byteRate = buf.int
                        blockAlign = (buf.short.toInt() and 0xFFFF).coerceAtLeast(1)
                        bitsPerSample = buf.short.toInt() and 0xFFFF
                        val remaining = chunkSize - 16L
                        if (remaining > 0L) raf.seek(raf.filePointer + remaining)
                    } else if (chunkId == "data") {
                        dataOffset = raf.filePointer
                        dataSize = minOf(chunkSize, raf.length() - dataOffset)
                        break
                    } else {
                        raf.seek((raf.filePointer + chunkSize).coerceAtMost(raf.length()))
                    }
                    if (chunkSize % 2L == 1L && raf.filePointer < raf.length()) {
                        raf.seek(raf.filePointer + 1L)
                    }
                }

                if (dataOffset < 0L || dataSize <= 0L || audioFormat != 1) {
                    return emptyList()
                }

                val durationSec = if (byteRate > 0) dataSize.toDouble() / byteRate.toDouble() else 0.0
                if (sourceFile.length() <= maxBytesPerChunk && durationSec <= maxDurationSeconds) {
                    return listOf(AudioChunk(file = sourceFile, isTemporary = false, partIndex = 1, totalParts = 1))
                }

                val durationCapBytes = if (byteRate > 0 && maxDurationSeconds > 0) {
                    byteRate.toLong() * maxDurationSeconds.toLong()
                } else {
                    maxBytesPerChunk
                }
                val rawChunkLimit = minOf(maxBytesPerChunk - 44L, durationCapBytes).coerceAtLeast(blockAlign.toLong())
                val alignedChunkDataBytes = ((rawChunkLimit / blockAlign) * blockAlign).coerceAtLeast(blockAlign.toLong())
                val totalParts = ceil(dataSize.toDouble() / alignedChunkDataBytes.toDouble()).toInt().coerceAtLeast(1)

                if (totalParts <= 1) {
                    return listOf(AudioChunk(file = sourceFile, isTemporary = false, partIndex = 1, totalParts = 1))
                }

                outDir.mkdirs()
                val chunks = mutableListOf<AudioChunk>()
                val stamp = System.currentTimeMillis()
                val copyBuffer = ByteArray(64 * 1024)
                var remaining = dataSize
                var offset = dataOffset
                var part = 1

                while (remaining > 0L) {
                    val partBytes = minOf(remaining, alignedChunkDataBytes)
                    val outFile = File(outDir, "chunk_${stamp}_$part.wav")
                    outFile.outputStream().use { out ->
                        out.write(
                            buildPcmWavHeader(
                                dataSize = partBytes.toInt(),
                                numChannels = numChannels,
                                sampleRate = sampleRate,
                                byteRate = byteRate,
                                blockAlign = blockAlign,
                                bitsPerSample = bitsPerSample
                            )
                        )
                        raf.seek(offset)
                        var toRead = partBytes
                        while (toRead > 0L) {
                            val readNow = raf.read(copyBuffer, 0, minOf(copyBuffer.size.toLong(), toRead).toInt())
                            if (readNow <= 0) break
                            out.write(copyBuffer, 0, readNow)
                            toRead -= readNow
                        }
                    }
                    chunks.add(AudioChunk(file = outFile, isTemporary = true, partIndex = part, totalParts = totalParts))
                    offset += partBytes
                    remaining -= partBytes
                    part++
                }
                chunks
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun buildPcmWavHeader(
        dataSize: Int,
        numChannels: Int,
        sampleRate: Int,
        byteRate: Int,
        blockAlign: Int,
        bitsPerSample: Int
    ): ByteArray {
        val totalDataLen = dataSize + 36
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM subchunk size
            putShort(1.toShort()) // AudioFormat = 1 (PCM)
            putShort(numChannels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()
    }

    private fun splitMediaContainerIfNeeded(
        sourceFile: File,
        outDir: File
    ): List<AudioChunk> {
        val extractor = MediaExtractor()
        val createdFiles = mutableListOf<File>()
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return emptyList()

            val durationUs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                audioFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            val fileSize = sourceFile.length()

            if (fileSize <= CHUNK_THRESHOLD_BYTES && (durationUs <= 0L || durationUs <= MAX_CHUNK_DURATION_US)) {
                return listOf(AudioChunk(file = sourceFile, isTemporary = false, partIndex = 1, totalParts = 1))
            }
            if (durationUs <= 0L) {
                return emptyList()
            }

            val partsBySize = ceil(fileSize.toDouble() / CHUNK_THRESHOLD_BYTES.toDouble()).toInt().coerceAtLeast(1)
            val partsByDuration = ceil(durationUs.toDouble() / MAX_CHUNK_DURATION_US.toDouble()).toInt().coerceAtLeast(1)
            val totalParts = maxOf(partsBySize, partsByDuration)
            if (totalParts <= 1) {
                return listOf(AudioChunk(file = sourceFile, isTemporary = false, partIndex = 1, totalParts = 1))
            }

            val segmentDurationUs = ceil(durationUs.toDouble() / totalParts.toDouble()).toLong().coerceAtLeast(1_000_000L)
            extractor.selectTrack(audioTrackIndex)

            val maxInputSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(64 * 1024)
            } else {
                256 * 1024
            }
            val buffer = ByteBuffer.allocate(maxInputSize)
            val bufferInfo = MediaCodec.BufferInfo()
            val stamp = System.currentTimeMillis()
            val resultChunks = mutableListOf<AudioChunk>()

            for (partIdx in 0 until totalParts) {
                val startUs = partIdx.toLong() * segmentDurationUs
                val endUs = if (partIdx == totalParts - 1) Long.MAX_VALUE else (partIdx + 1).toLong() * segmentDurationUs
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

                val outFile = File(outDir, "chunk_${stamp}_${partIdx + 1}.mp4")
                createdFiles.add(outFile)

                val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                var muxerStarted = false
                var wroteSample = false
                try {
                    val dstTrack = muxer.addTrack(audioFormat)
                    muxer.start()
                    muxerStarted = true

                    var basePtsUs = -1L
                    while (true) {
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) break

                        val sampleTimeUs = extractor.sampleTime
                        if (sampleTimeUs >= endUs) break

                        if (sampleTimeUs >= startUs) {
                            if (basePtsUs < 0L) basePtsUs = sampleTimeUs
                            bufferInfo.offset = 0
                            bufferInfo.size = sampleSize
                            bufferInfo.presentationTimeUs = (sampleTimeUs - basePtsUs).coerceAtLeast(0L)
                            @Suppress("DEPRECATION")
                            bufferInfo.flags = extractor.sampleFlags
                            muxer.writeSampleData(dstTrack, buffer, bufferInfo)
                            wroteSample = true
                        }
                        if (!extractor.advance()) break
                    }
                } finally {
                    try {
                        if (muxerStarted) muxer.stop()
                    } catch (_: Throwable) {}
                    try {
                        muxer.release()
                    } catch (_: Throwable) {}
                }

                if (wroteSample && outFile.exists() && outFile.length() > 0L) {
                    resultChunks.add(
                        AudioChunk(
                            file = outFile,
                            isTemporary = true,
                            partIndex = resultChunks.size + 1,
                            totalParts = totalParts
                        )
                    )
                } else {
                    outFile.delete()
                    createdFiles.remove(outFile)
                }
            }

            if (resultChunks.isEmpty()) {
                createdFiles.forEach { it.delete() }
                return emptyList()
            }

            // Normalize totalParts if any trailing empty segment was skipped
            val finalTotal = resultChunks.size
            return resultChunks.mapIndexed { idx, chunk ->
                chunk.copy(partIndex = idx + 1, totalParts = finalTotal)
            }
        } catch (_: Throwable) {
            createdFiles.forEach { it.delete() }
            return emptyList()
        } finally {
            try {
                extractor.release()
            } catch (_: Throwable) {}
        }
    }
}
