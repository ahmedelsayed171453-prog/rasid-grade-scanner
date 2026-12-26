package com.rasid.gradescanner.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.FileOutputStream

data class LocalOcrResult(
    val text: String,
    val confidencePercent: Int
)

/**
 * Offline Arabic + English OCR powered by Tesseract4Android with bundled tessdata.
 * Works completely without internet access for printed school grade sheets.
 */
class TesseractOcrEngine(private val context: Context) {

    private val tessBaseDir: File get() = File(context.filesDir, "tesseract")
    private val tessDataDir: File get() = File(tessBaseDir, "tessdata")

    @Synchronized
    private fun ensureTessDataCopied() {
        if (!tessDataDir.exists()) tessDataDir.mkdirs()
        val files = listOf("ara.traineddata", "eng.traineddata")
        for (fileName in files) {
            val outFile = File(tessDataDir, fileName)
            if (!outFile.exists() || outFile.length() == 0L) {
                context.assets.open("tessdata/$fileName").use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
    }

    fun recognizeBitmap(bitmap: Bitmap): Result<LocalOcrResult> {
        return runCatching {
            ensureTessDataCopied()
            val prepared = preprocessForArabicOcr(bitmap)
            val tess = TessBaseAPI()
            try {
                val initialized = tess.init(tessBaseDir.absolutePath, "ara+eng")
                if (!initialized) {
                    throw IllegalStateException("تعذر تهيئة محرك القراءة المحلي (Tesseract Arabic)")
                }
                tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                tess.setImage(prepared)
                val text = tess.utF8Text?.trim().orEmpty()
                val confidence = tess.meanConfidence()
                LocalOcrResult(text = text, confidencePercent = confidence.coerceIn(0, 100))
            } finally {
                tess.recycle()
                if (prepared !== bitmap) {
                    prepared.recycle()
                }
            }
        }
    }

    /**
     * Scales image to crisp OCR resolution and enhances contrast in grayscale
     * to improve Arabic ligature and digit recognition on photographed sheets.
     */
    private fun preprocessForArabicOcr(src: Bitmap): Bitmap {
        val maxDim = 1800
        val scale = if (src.width > maxDim || src.height > maxDim) {
            maxDim.toFloat() / maxOf(src.width, src.height)
        } else if (src.width < 900 && src.height < 900) {
            (1200f / maxOf(src.width, src.height)).coerceAtMost(2.0f)
        } else {
            1.0f
        }

        val targetW = (src.width * scale).toInt().coerceAtLeast(1)
        val targetH = (src.height * scale).toInt().coerceAtLeast(1)
        val scaled = if (scale != 1.0f) {
            Bitmap.createScaledBitmap(src, targetW, targetH, true)
        } else {
            src
        }

        val result = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        // Grayscale
        val grayMatrix = ColorMatrix().apply { setSaturation(0f) }
        // High-contrast lift to separate ink from off-white school paper
        val contrast = 1.45f
        val translate = (-0.5f * contrast + 0.5f) * 255f + 12f
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        grayMatrix.postConcat(contrastMatrix)
        paint.colorFilter = ColorMatrixColorFilter(grayMatrix)
        canvas.drawBitmap(scaled, 0f, 0f, paint)

        if (scaled !== src) scaled.recycle()
        return result
    }
}
