package com.example.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

enum class PdfScanMode(
    val storageKey: String,
    val label: String,
    val shortLabel: String,
    val subtitle: String
) {
    FAST_STUDY_SCAN(
        storageKey = "fast_study_scan",
        label = "Fast Scan (100+ pages)",
        shortLabel = "Fast Scan",
        subtitle = "Streams key concepts, vocabulary & page summaries in seconds"
    ),
    VERBATIM(
        storageKey = "verbatim",
        label = "Verbatim Extraction",
        shortLabel = "Verbatim",
        subtitle = "Full native Ge'ez & Latin script extraction across selected pages"
    );

    companion object {
        fun fromStorageKey(key: String?): PdfScanMode {
            return entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: FAST_STUDY_SCAN
        }
    }
}

data class SelectedPdfDocument(
    val uri: Uri?,
    val localFilePath: String,
    val displayName: String,
    val pageCount: Int,
    val sizeBytes: Long
) {
    fun formattedSize(): String {
        if (sizeBytes <= 0L) return "0 KB"
        val mb = sizeBytes / (1024.0 * 1024.0)
        return if (mb >= 0.1) {
            String.format(Locale.US, "%.1f MB", mb)
        } else {
            val kb = (sizeBytes / 1024L).coerceAtLeast(1L)
            "$kb KB"
        }
    }

    fun formattedSummary(): String {
        val pageLabel = if (pageCount == 1) "1 page" else "$pageCount pages"
        return "$pageLabel • ${formattedSize()}"
    }

    fun requiresFilesApiForFullScan(): Boolean = sizeBytes > PdfDocumentHelper.MAX_INLINE_PDF_BYTES
}

object PdfDocumentHelper {
    const val MAX_INLINE_PDF_BYTES = 18L * 1024L * 1024L
    const val MAX_FILES_API_PDF_BYTES = 50L * 1024L * 1024L
    const val MAX_OFFLINE_RENDER_PAGES = 25
    const val MAX_SUBSET_PACK_PAGES = 25

    fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 0.1) {
            String.format(Locale.US, "%.1f MB", mb)
        } else {
            "${(bytes / 1024L).coerceAtLeast(1L)} KB"
        }
    }

    /**
     * Parses optional 1-based inclusive page range inputs. Returns `null` when both inputs are empty
     * (meaning scan all pages). Throws [IllegalArgumentException] on invalid bounds.
     */
    fun parsePageRange(startRaw: String, endRaw: String, totalPages: Int): IntRange? {
        val cleanStart = startRaw.trim()
        val cleanEnd = endRaw.trim()
        if (cleanStart.isEmpty() && cleanEnd.isEmpty()) return null
        val safeTotal = totalPages.coerceAtLeast(1)

        val parsedStart = if (cleanStart.isEmpty()) 1 else {
            cleanStart.toIntOrNull()
                ?: throw IllegalArgumentException("Start page must be a valid number.")
        }
        val parsedEnd = if (cleanEnd.isEmpty()) safeTotal else {
            cleanEnd.toIntOrNull()
                ?: throw IllegalArgumentException("End page must be a valid number.")
        }
        if (parsedStart < 1 || parsedEnd < 1) {
            throw IllegalArgumentException("Page numbers must start at 1 or higher.")
        }
        if (parsedStart > parsedEnd) {
            throw IllegalArgumentException("Start page ($parsedStart) cannot exceed end page ($parsedEnd).")
        }
        if (parsedStart > safeTotal) {
            throw IllegalArgumentException("Start page ($parsedStart) exceeds document length ($safeTotal pages).")
        }
        val clampedEnd = parsedEnd.coerceAtMost(safeTotal)
        return parsedStart..clampedEnd
    }

    fun buildPdfPrompt(
        sourceLangHint: String,
        fastMode: Boolean,
        totalPages: Int,
        pageRange: IntRange?,
        subsetAlreadySliced: Boolean = false
    ): String {
        val langClause = if (sourceLangHint.isNotBlank() && sourceLangHint != "Auto-Detect") {
            "Expected language/script hint: $sourceLangHint (verify directly from the document)."
        } else {
            "Detect the document languages automatically (Amharic, Tigrinya, Oromo, Somali, English)."
        }
        val scopeClause = when {
            pageRange != null && !subsetAlreadySliced ->
                "Focus strictly on pages ${pageRange.first} through ${pageRange.last} of this $totalPages-page PDF."
            pageRange != null && subsetAlreadySliced ->
                "This extract contains pages ${pageRange.first} through ${pageRange.last} (out of $totalPages total pages)."
            else ->
                "Read the entire $totalPages-page PDF document."
        }

        return if (fastMode) {
            buildString {
                appendLine("You are performing an ultra-fast study scan of an academic/language PDF.")
                appendLine(scopeClause)
                appendLine(langClause)
                appendLine("Rules:")
                appendLine("1. Do NOT translate the entire text unless specifically asked later; preserve native Ge'ez/Ethiopic script (never romanize Amharic or Tigrinya).")
                appendLine("2. Stream a structured, clean study extraction organized by section/page citations (e.g. [p. 1–12]): key headings, core passages/quotes, important Ge'ez/Ethiopian terms, and concise section takeaways.")
                appendLine("3. CRITICAL: Do NOT use any asterisks (*) for bold, headers, or bullets; use clean plain text headings and standard unicode bullets (•).")
            }.trim()
        } else {
            buildString {
                appendLine("Extract the visible text verbatim from this PDF document accurately. Do NOT translate.")
                appendLine(scopeClause)
                appendLine(langClause)
                appendLine("Rules:")
                appendLine("1. Preserve exact native script (Ge'ez/Ethiopic script for Amharic & Tigrinya; never romanize).")
                appendLine("2. Mark page boundaries clearly as [Page N] and preserve paragraph breaks and tables neatly.")
                appendLine("3. Do NOT use markdown asterisks (*).")
            }.trim()
        }
    }

    suspend fun inspectAndStagePdf(context: Context, uri: Uri): SelectedPdfDocument = withContext(Dispatchers.IO) {
        val stagingDir = File(context.cacheDir, "pdf_staging").apply {
            if (!exists()) mkdirs()
            // Remove older staged files so cache stays bounded
            listFiles()?.forEach { old ->
                try {
                    old.delete()
                } catch (_: Exception) {}
            }
        }

        val displayName = resolveDisplayName(context, uri)
            ?.trim()
            ?.ifBlank { null }
            ?: "study_document.pdf"
        val stagedFile = File(stagingDir, "staged_${System.currentTimeMillis()}.pdf")

        val resolver = context.contentResolver
        resolver.openInputStream(uri)?.use { input ->
            stagedFile.outputStream().use { output ->
                val buffer = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    total += read
                    if (total > MAX_FILES_API_PDF_BYTES) {
                        throw IllegalStateException("PDF exceeds the 50 MB document limit (${formatByteSize(total)}).")
                    }
                    output.write(buffer, 0, read)
                }
            }
        } ?: throw IllegalStateException("Could not open the selected PDF file.")

        if (!stagedFile.exists() || stagedFile.length() == 0L) {
            stagedFile.delete()
            throw IllegalStateException("Selected PDF file is empty.")
        }

        val pageCount = countPages(stagedFile)
        if (pageCount <= 0) {
            stagedFile.delete()
            throw IllegalStateException("Selected file does not appear to be a valid readable PDF.")
        }

        SelectedPdfDocument(
            uri = uri,
            localFilePath = stagedFile.absolutePath,
            displayName = displayName,
            pageCount = pageCount,
            sizeBytes = stagedFile.length()
        )
    }

    fun countPages(pdfFile: File): Int {
        return ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                renderer.pageCount
            }
        }
    }

    suspend fun renderPagesToImages(
        pdfFile: File,
        outputDir: File,
        pageRange: IntRange,
        maxPages: Int = MAX_OFFLINE_RENDER_PAGES,
        maxDimension: Int = 1400
    ): List<Pair<Int, File>> = withContext(Dispatchers.IO) {
        if (!outputDir.exists()) outputDir.mkdirs()
        val rendered = mutableListOf<Pair<Int, File>>()
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val total = renderer.pageCount
                val start = pageRange.first.coerceIn(1, total)
                val end = pageRange.last.coerceIn(start, total)
                val cappedEnd = minOf(end, start + maxPages - 1)
                for (pageNum in start..cappedEnd) {
                    renderer.openPage(pageNum - 1).use { page ->
                        val bitmap = renderPageBitmap(page, maxDimension)
                        val outFile = File(outputDir, "pdf_page_$pageNum.jpg")
                        outFile.outputStream().use { out ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
                        }
                        bitmap.recycle()
                        rendered.add(pageNum to outFile)
                    }
                }
            }
        }
        rendered
    }

    suspend fun createSubsetPdf(
        sourcePdf: File,
        outputPdf: File,
        pageRange: IntRange,
        maxPages: Int = MAX_SUBSET_PACK_PAGES,
        maxDimension: Int = 1280,
        jpegQuality: Int = 78
    ): File = withContext(Dispatchers.IO) {
        outputPdf.parentFile?.mkdirs()
        val outDoc = PdfDocument()
        try {
            ParcelFileDescriptor.open(sourcePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val total = renderer.pageCount
                    val start = pageRange.first.coerceIn(1, total)
                    val end = minOf(pageRange.last.coerceIn(start, total), start + maxPages - 1)
                    var outPageIndex = 1
                    for (pageNum in start..end) {
                        renderer.openPage(pageNum - 1).use { page ->
                            val rawBitmap = renderPageBitmap(page, maxDimension)
                            val jpegBytes = ByteArrayOutputStream()
                            rawBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, jpegBytes)
                            rawBitmap.recycle()

                            val compressedBytes = jpegBytes.toByteArray()
                            val compressedBitmap = BitmapFactory.decodeByteArray(compressedBytes, 0, compressedBytes.size)
                            val pageInfo = PdfDocument.PageInfo.Builder(
                                compressedBitmap.width,
                                compressedBitmap.height,
                                outPageIndex++
                            ).create()
                            val outPage = outDoc.startPage(pageInfo)
                            outPage.canvas.drawBitmap(compressedBitmap, 0f, 0f, null)
                            outDoc.finishPage(outPage)
                            compressedBitmap.recycle()
                        }
                    }
                }
            }
            outputPdf.outputStream().use { out ->
                outDoc.writeTo(out)
            }
            outputPdf
        } finally {
            outDoc.close()
        }
    }

    private fun renderPageBitmap(page: PdfRenderer.Page, maxDimension: Int): Bitmap {
        val longest = maxOf(page.width, page.height).coerceAtLeast(1)
        val scale = (maxDimension.toFloat() / longest.toFloat()).coerceIn(1.0f, 2.2f)
        val width = (page.width * scale).toInt().coerceAtLeast(1)
        val height = (page.height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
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
