package com.rasid.gradescanner

import com.rasid.gradescanner.data.OcrTableParser
import com.rasid.gradescanner.data.SheetFileParser
import com.rasid.gradescanner.data.SheetSource
import org.junit.Assert.assertEquals
import org.junit.Test

class SheetFileParserTest {

    @Test
    fun parsesUtf8BomArabicCsv() {
        val csv = "\uFEFFاسم الطالب,الواجبات,اختبار الشهر\r\nأحمد محمد,9,18\r\nفاطمة علي,10,19.5\r\n"
        val sheet = SheetFileParser.parseCsv(csv.toByteArray(Charsets.UTF_8), "كشف الفصل")
        assertEquals(3, sheet.columnCount)
        assertEquals(2, sheet.rowCount)
        assertEquals("اسم الطالب", sheet.headers[0])
        assertEquals("فاطمة علي", sheet.rows[1][0])
        assertEquals("19.5", sheet.rows[1][2])
    }

    @Test
    fun parsesRawArabicOcrLinesWithArabicIndicDigits() {
        val raw = """
            اسم الطالب  الواجبات  التقييم  اختبار الشهر
            ١. أحمد محمد علي ١٠ ٨ ١٨
            ٢. مريم سعيد ٩ ١٠ ٢٠
        """.trimIndent()
        val sheet = OcrTableParser.parseRawText(raw, "سكان تجريبي", SheetSource.CAMERA, "Tesseract")
        assertEquals(4, sheet.columnCount)
        assertEquals(2, sheet.rowCount)
        assertEquals("أحمد محمد علي", sheet.rows[0][0])
        assertEquals("10", sheet.rows[0][1])
        assertEquals("20", sheet.rows[1][3])
    }
}
