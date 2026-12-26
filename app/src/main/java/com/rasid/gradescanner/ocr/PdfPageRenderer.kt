package com.rasid.gradescanner.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor

object PdfPageRenderer {

    /**
     * Renders up to [maxPages] pages of a PDF URI into high-resolution white-backed Bitmaps
     * suitable for Arabic OCR (both Tesseract and Gemini Vision).
     */
    fun renderPdfPages(
        context: Context,
        uri: Uri,
        maxPages: Int = 4,
        targetWidthPx: Int = 1600
    ): Result<List<Bitmap>> {
        return runCatching {
            val descriptor: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: throw IllegalStateException("تعذر فتح ملف PDF")
            descriptor.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount.coerceAtMost(maxPages)
                    if (count == 0) {
                        throw IllegalStateException("ملف PDF فارغ ولا يحتوي على صفحات")
                    }
                    buildList {
                        for (i in 0 until count) {
                            renderer.openPage(i).use { page ->
                                val scale = targetWidthPx.toFloat() / page.width.coerceAtLeast(1)
                                val w = (page.width * scale).toInt().coerceIn(800, 2200)
                                val h = (page.height * scale).toInt().coerceIn(800, 3000)
                                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                add(bitmap)
                            }
                        }
                    }
                }
            }
        }
    }
}
