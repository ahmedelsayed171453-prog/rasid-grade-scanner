package com.rasid.gradescanner.data

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import com.rasid.gradescanner.R
import java.io.File
import java.io.FileOutputStream

object SheetExporter {

    fun exportCsvAndShare(context: Context, sheet: GradeSheet, useArabicIndic: Boolean): Result<File> {
        return runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val safeName = sanitizeFilename(sheet.title)
            val file = File(exportDir, "$safeName.csv")

            val sb = StringBuilder()
            // UTF-8 BOM so Microsoft Excel renders Arabic text cleanly
            sb.append('\uFEFF')
            sb.append(sheet.headers.joinToString(",") { escapeCsv(it) }).append("\r\n")
            for (row in sheet.rows) {
                sb.append(
                    row.joinToString(",") { cell ->
                        val num = ArabicTextUtils.parseDouble(cell)
                        val formatted = if (num != null && useArabicIndic) {
                            ArabicTextUtils.formatNumber(num, true)
                        } else cell
                        escapeCsv(formatted)
                    }
                ).append("\r\n")
            }

            file.writeText(sb.toString(), Charsets.UTF_8)
            shareFile(context, file, "text/csv", "مشاركة شيت CSV - ${sheet.title}")
            file
        }
    }

    fun exportPdfAndShare(context: Context, sheet: GradeSheet, useArabicIndic: Boolean): Result<File> {
        return runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val safeName = sanitizeFilename(sheet.title)
            val file = File(exportDir, "$safeName.pdf")

            val pageWidth = 842 // A4 Landscape for wide grade sheets
            val pageHeight = 595
            val margin = 32f
            val tableWidth = pageWidth - margin * 2

            val regularFont = ResourcesCompat.getFont(context, R.font.tajawal_regular) ?: Typeface.DEFAULT
            val boldFont = ResourcesCompat.getFont(context, R.font.tajawal_bold) ?: Typeface.DEFAULT_BOLD

            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#0F6B5E")
                textSize = 20f
                typeface = boldFont
            }
            val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#4B5563")
                textSize = 11f
                typeface = regularFont
            }
            val headerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 11f
                typeface = boldFont
            }
            val cellPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1F2937")
                textSize = 10.5f
                typeface = regularFont
            }
            val bgHeaderPaint = Paint().apply { color = Color.parseColor("#0F6B5E") }
            val zebraPaint = Paint().apply { color = Color.parseColor("#F3F6F4") }
            val borderPaint = Paint().apply {
                color = Color.parseColor("#D1D5DB")
                style = Paint.Style.STROKE
                strokeWidth = 0.8f
            }

            val doc = PdfDocument()
            val colCount = maxOf(1, sheet.headers.size)
            val nameIdx = sheet.nameColumnIndex()
            val colWidths = FloatArray(colCount) { idx ->
                if (idx == nameIdx && colCount > 1) tableWidth * 0.28f
                else {
                    val remaining = if (colCount > 1) tableWidth * 0.72f else tableWidth
                    remaining / maxOf(1, colCount - if (colCount > 1) 1 else 0)
                }
            }

            val rowHeight = 26f
            val headerHeight = 32f
            val rowsPerPage = 15
            val chunks = if (sheet.rows.isEmpty()) listOf(emptyList()) else sheet.rows.chunked(rowsPerPage)
            val stats = sheet.computeQuickStats()

            chunks.forEachIndexed { pageIndex, pageRows ->
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
                val page = doc.startPage(pageInfo)
                val canvas = page.canvas

                // Draw Title RTL right-aligned
                drawRtlText(canvas, sheet.title, margin, 26f, tableWidth, titlePaint)
                val meta = buildString {
                    if (sheet.subject.isNotBlank()) append("المادة: ${sheet.subject}  •  ")
                    if (sheet.className.isNotBlank()) append("الفصل: ${sheet.className}  •  ")
                    append("عدد الطلاب: ${ArabicTextUtils.formatNumber(stats.studentCount.toDouble(), useArabicIndic)}")
                    append("  •  المتوسط العام: ${ArabicTextUtils.formatNumber(stats.overallAverage, useArabicIndic)}")
                    append("  •  صفحة ${pageIndex + 1}/${chunks.size}")
                }
                drawRtlText(canvas, meta, margin, 54f, tableWidth, subPaint)

                var y = 78f
                // Header Row (drawn Right-to-Left!)
                canvas.drawRect(margin, y, margin + tableWidth, y + headerHeight, bgHeaderPaint)
                var xRight = margin + tableWidth
                for (c in 0 until colCount) {
                    val w = colWidths[c]
                    val left = xRight - w
                    canvas.drawRect(left, y, xRight, y + headerHeight, borderPaint)
                    drawCenteredText(canvas, sheet.headers.getOrElse(c) { "" }, left + 4f, y + 7f, w - 8f, headerPaint)
                    xRight = left
                }
                y += headerHeight

                // Data Rows
                pageRows.forEachIndexed { rIdx, row ->
                    if (rIdx % 2 == 1) {
                        canvas.drawRect(margin, y, margin + tableWidth, y + rowHeight, zebraPaint)
                    }
                    var rx = margin + tableWidth
                    for (c in 0 until colCount) {
                        val w = colWidths[c]
                        val left = rx - w
                        canvas.drawRect(left, y, rx, y + rowHeight, borderPaint)
                        val raw = row.getOrElse(c) { "" }
                        val num = ArabicTextUtils.parseDouble(raw)
                        val display = if (num != null && raw.trim().matches(Regex("^[\\d٠-٩.,٫\\-]+$"))) {
                            ArabicTextUtils.formatNumber(num, useArabicIndic)
                        } else raw
                        drawCenteredText(canvas, display, left + 4f, y + 6f, w - 8f, cellPaint)
                        rx = left
                    }
                    y += rowHeight
                }

                // Footer
                drawRtlText(
                    canvas,
                    "تم التصدير بواسطة تطبيق راصد - ماسح شيتات الدرجات",
                    margin,
                    pageHeight - 28f,
                    tableWidth,
                    subPaint
                )
                doc.finishPage(page)
            }

            FileOutputStream(file).use { doc.writeTo(it) }
            doc.close()

            shareFile(context, file, "application/pdf", "مشاركة تقرير PDF - ${sheet.title}")
            file
        }
    }

    private fun drawRtlText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        width: Float,
        paint: TextPaint
    ) {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt().coerceAtLeast(10))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun drawCenteredText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        width: Float,
        paint: TextPaint
    ) {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt().coerceAtLeast(10))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(1)
            .build()
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun escapeCsv(value: String): String {
        val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
        return if (needsQuotes) "\"${value.replace("\"", "\"\"")}\"" else value
    }

    private fun sanitizeFilename(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "rasid_sheet" }
    }

    private fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
