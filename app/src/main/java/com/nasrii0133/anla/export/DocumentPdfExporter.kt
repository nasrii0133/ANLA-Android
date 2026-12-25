package com.nasrii0133.anla.export

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface PdfExportResult {
    data class Success(val pageCount: Int) : PdfExportResult
    data class Error(val message: String) : PdfExportResult
}

object DocumentPdfExporter {

    private const val PAGE_WIDTH_PT = 595
    private const val PAGE_HEIGHT_PT = 842
    private const val MARGIN_HORIZONTAL_PT = 48f
    private const val MARGIN_TOP_PT = 52f
    private const val MARGIN_BOTTOM_PT = 54f
    private const val FOOTER_SPACE_PT = 24f

    private const val HEADER_BRAND_SIZE_PT = 10f
    private const val HEADER_TITLE_SIZE_PT = 16f
    private const val BODY_TEXT_SIZE_PT = 11.5f
    private const val FOOTER_TEXT_SIZE_PT = 9.5f

    fun buildSuggestedFileName(prefix: String): String {
        val formatter = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US)
        val timestamp = formatter.format(Date())
        return "${prefix}_$timestamp.pdf"
    }

    suspend fun exportToUri(
        context: Context,
        uri: Uri,
        title: String,
        content: String
    ): PdfExportResult = withContext(Dispatchers.IO) {
        val cleanedContent = normalizeContent(content)
        if (cleanedContent.isBlank()) {
            return@withContext PdfExportResult.Error("Kaydedilecek metin bulunamadı.")
        }

        try {
            val outputStream = context.contentResolver.openOutputStream(uri, "wt")
                ?: context.contentResolver.openOutputStream(uri)
                ?: return@withContext PdfExportResult.Error(
                    "Seçilen PDF dosyasına yazılamadı. Lütfen farklı bir konum deneyin."
                )

            outputStream.use { stream ->
                writePdfToOutputStream(
                    title = title,
                    content = cleanedContent,
                    outputStream = stream
                )
            }
        } catch (_: SecurityException) {
            PdfExportResult.Error("Dosya yazma izni alınamadı. Lütfen konumu tekrar seçin.")
        } catch (_: Exception) {
            PdfExportResult.Error("PDF oluşturulurken bir hata oluştu. Lütfen tekrar deneyin.")
        }
    }

    fun writePdfToOutputStream(
        title: String,
        content: String,
        outputStream: OutputStream
    ): PdfExportResult {
        val cleanedContent = normalizeContent(content)
        if (cleanedContent.isBlank()) {
            return PdfExportResult.Error("Kaydedilecek metin bulunamadı.")
        }

        val safeTitle = title.trim().ifBlank { "ANLA Belge Çıktısı" }
        val contentWidth = (PAGE_WIDTH_PT - (MARGIN_HORIZONTAL_PT * 2)).toInt()

        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 131, 127) // ANLA Teal
            textSize = HEADER_BRAND_SIZE_PT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(23, 43, 77) // ANLA Navy
            textSize = HEADER_TITLE_SIZE_PT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(203, 213, 225)
            strokeWidth = 1f
        }

        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 41, 59)
            textSize = BODY_TEXT_SIZE_PT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(100, 116, 139)
            textSize = FOOTER_TEXT_SIZE_PT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        val titleLayout = StaticLayout.Builder
            .obtain(safeTitle, 0, safeTitle.length, titlePaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1.1f)
            .setIncludePad(false)
            .build()

        val bodyLayout = StaticLayout.Builder
            .obtain(cleanedContent, 0, cleanedContent.length, bodyPaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(3.5f, 1.15f)
            .setIncludePad(false)
            .build()

        val firstPageHeaderHeight = 16f + titleLayout.height.toFloat() + 20f
        val footerLimitY = PAGE_HEIGHT_PT - MARGIN_BOTTOM_PT - FOOTER_SPACE_PT
        val firstPageBodyCapacity = (footerLimitY - (MARGIN_TOP_PT + firstPageHeaderHeight)).coerceAtLeast(100f)
        val regularPageBodyCapacity = (footerLimitY - MARGIN_TOP_PT).coerceAtLeast(100f)

        val pageLineRanges = paginateLines(
            layout = bodyLayout,
            firstPageHeight = firstPageBodyCapacity,
            regularPageHeight = regularPageBodyCapacity
        )

        val totalPages = pageLineRanges.size.coerceAtLeast(1)
        val pdfDocument = PdfDocument()

        try {
            pageLineRanges.forEachIndexed { pageIndex, lineRange ->
                val pageNumber = pageIndex + 1
                val pageInfo = PdfDocument.PageInfo.Builder(
                    PAGE_WIDTH_PT,
                    PAGE_HEIGHT_PT,
                    pageNumber
                ).create()

                val page = pdfDocument.startPage(pageInfo)
                val canvas = page.canvas

                var bodyStartY = MARGIN_TOP_PT
                if (pageIndex == 0) {
                    canvas.drawText(
                        "ANLA • Akıllı Belge Asistanı",
                        MARGIN_HORIZONTAL_PT,
                        MARGIN_TOP_PT,
                        brandPaint
                    )

                    canvas.withTranslation(MARGIN_HORIZONTAL_PT, MARGIN_TOP_PT + 10f) {
                        titleLayout.draw(this)
                    }

                    val dividerY = MARGIN_TOP_PT + 16f + titleLayout.height.toFloat() + 6f
                    canvas.drawLine(
                        MARGIN_HORIZONTAL_PT,
                        dividerY,
                        PAGE_WIDTH_PT - MARGIN_HORIZONTAL_PT,
                        dividerY,
                        dividerPaint
                    )
                    bodyStartY = MARGIN_TOP_PT + firstPageHeaderHeight
                }

                val firstLine = lineRange.first
                val lastLine = lineRange.last
                if (firstLine <= lastLine && firstLine < bodyLayout.lineCount) {
                    val sliceTop = bodyLayout.getLineTop(firstLine).toFloat()
                    val sliceBottom = bodyLayout.getLineBottom(lastLine).toFloat()

                    canvas.withClip(
                        MARGIN_HORIZONTAL_PT,
                        bodyStartY,
                        PAGE_WIDTH_PT - MARGIN_HORIZONTAL_PT,
                        bodyStartY + (sliceBottom - sliceTop)
                    ) {
                        withTranslation(MARGIN_HORIZONTAL_PT, bodyStartY - sliceTop) {
                            bodyLayout.draw(this)
                        }
                    }
                }

                val footerY = PAGE_HEIGHT_PT - MARGIN_BOTTOM_PT + 10f
                canvas.drawLine(
                    MARGIN_HORIZONTAL_PT,
                    footerY - 14f,
                    PAGE_WIDTH_PT - MARGIN_HORIZONTAL_PT,
                    footerY - 14f,
                    dividerPaint
                )
                val footerText = "Sayfa $pageNumber / $totalPages"
                val footerWidth = footerPaint.measureText(footerText)
                canvas.drawText(
                    footerText,
                    PAGE_WIDTH_PT - MARGIN_HORIZONTAL_PT - footerWidth,
                    footerY,
                    footerPaint
                )
                canvas.drawText(
                    "ANLA",
                    MARGIN_HORIZONTAL_PT,
                    footerY,
                    footerPaint
                )

                pdfDocument.finishPage(page)
            }

            pdfDocument.writeTo(outputStream)
            outputStream.flush()
            return PdfExportResult.Success(pageCount = totalPages)
        } finally {
            pdfDocument.close()
        }
    }

    private fun paginateLines(
        layout: StaticLayout,
        firstPageHeight: Float,
        regularPageHeight: Float
    ): List<IntRange> {
        val totalLines = layout.lineCount
        if (totalLines <= 0) return emptyList()

        val pages = mutableListOf<IntRange>()
        var currentStartLine = 0

        while (currentStartLine < totalLines) {
            val capacity = if (pages.isEmpty()) firstPageHeight else regularPageHeight
            val startTop = layout.getLineTop(currentStartLine).toFloat()
            var endLine = currentStartLine

            while (endLine + 1 < totalLines) {
                val nextBottom = layout.getLineBottom(endLine + 1).toFloat()
                if (nextBottom - startTop <= capacity) {
                    endLine += 1
                } else {
                    break
                }
            }

            pages.add(currentStartLine..endLine)
            currentStartLine = endLine + 1
        }

        return pages
    }

    private fun normalizeContent(rawText: String): String {
        return rawText
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()
    }
}
