package com.rasid.gradescanner

import com.rasid.gradescanner.data.ArabicTextUtils
import com.rasid.gradescanner.data.GradeSheet
import com.rasid.gradescanner.engine.ArabicCommandEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArabicCommandEngineTest {

    private val sampleSheet = GradeSheet(
        title = "اختبار الصف الأول",
        headers = listOf("اسم الطالب", "الواجبات", "التقييم الأسبوعي", "اختبار الشهر"),
        rows = listOf(
            listOf("أحمد محمد علي", "10", "8", "18"),
            listOf("فاطمة حسن", "8", "9", "20"),
            listOf("يوسف خالد", "6", "7", "8")
        )
    )

    @Test
    fun parsesArabicIndicDigitsAndDecimals() {
        assertEquals(18.5, ArabicTextUtils.parseDouble("١٨٫٥")!!, 0.001)
        assertEquals(20.0, ArabicTextUtils.parseDouble("٢٠")!!, 0.001)
        assertEquals("١٨٫٥", ArabicTextUtils.formatNumber(18.5, useArabicIndic = true))
    }

    @Test
    fun calculatesColumnAverageInArabic() {
        val result = ArabicCommandEngine.execute(sampleSheet, "احسب متوسط الواجبات")
        assertTrue(result.handledLocally)
        assertEquals("8", result.metrics.first { it.label == "المتوسط" }.value)
    }

    @Test
    fun calculatesStudentSumWithFuzzyArabicName() {
        val result = ArabicCommandEngine.execute(sampleSheet, "اجمع درجات احمد")
        assertTrue(result.handledLocally)
        assertEquals("36", result.metrics.first { it.label == "المجموع" }.value)
    }

    @Test
    fun addsSumColumnForAllStudents() {
        val result = ArabicCommandEngine.execute(sampleSheet, "اجمع درجات كل طالب في عمود جديد")
        assertNotNull(result.updatedSheet)
        val updated = result.updatedSheet!!
        assertEquals(5, updated.columnCount)
        assertEquals("المجموع", updated.headers.last())
        assertEquals("36", updated.rows[0].last())
        assertEquals("37", updated.rows[1].last())
        assertEquals("21", updated.rows[2].last())
    }

    @Test
    fun subtractsConstantFromColumn() {
        val result = ArabicCommandEngine.execute(sampleSheet, "اطرح ٢ من اختبار الشهر")
        assertNotNull(result.updatedSheet)
        val updated = result.updatedSheet!!
        assertEquals("16", updated.rows[0][3])
        assertEquals("18", updated.rows[1][3])
        assertEquals("6", updated.rows[2][3])
    }

    @Test
    fun multipliesColumnByFactor() {
        val result = ArabicCommandEngine.execute(sampleSheet, "اضرب التقييم الأسبوعي في 2")
        assertNotNull(result.updatedSheet)
        val updated = result.updatedSheet!!
        assertEquals("16", updated.rows[0][2])
        assertEquals("18", updated.rows[1][2])
        assertEquals("14", updated.rows[2][2])
    }

    @Test
    fun convertsColumnScaleFrom10To20() {
        val result = ArabicCommandEngine.execute(sampleSheet, "حول الواجبات من 10 إلى 20")
        assertNotNull(result.updatedSheet)
        assertEquals("20", result.updatedSheet!!.rows[0][1])
        assertEquals("16", result.updatedSheet!!.rows[1][1])
    }

    @Test
    fun computesDifferenceBetweenTwoColumns() {
        val result = ArabicCommandEngine.execute(sampleSheet, "الفرق بين اختبار الشهر والواجبات")
        assertTrue(result.handledLocally)
        // diffs: 8, 12, 2 -> avg = 7.33
        assertEquals("7.33", result.metrics.first { it.label == "متوسط الفرق" }.value)
    }

    @Test
    fun sortsStudentsDescending() {
        val result = ArabicCommandEngine.execute(sampleSheet, "رتب الطلاب من الأعلى للأقل")
        assertNotNull(result.updatedSheet)
        assertEquals("فاطمة حسن", result.updatedSheet!!.rows[0][0]) // 37
        assertEquals("أحمد محمد علي", result.updatedSheet!!.rows[1][0]) // 36
        assertEquals("يوسف خالد", result.updatedSheet!!.rows[2][0]) // 21
    }

    @Test
    fun computesPassRate() {
        val result = ArabicCommandEngine.execute(sampleSheet, "نسبة النجاح في اختبار الشهر")
        assertEquals("66.67%", result.metrics.first { it.label == "نسبة النجاح" }.value)
        assertEquals("2", result.metrics.first { it.label == "الناجحون" }.value)
        assertEquals("1", result.metrics.first { it.label == "الراسبون" }.value)
    }

    @Test
    fun editsSingleStudentCell() {
        val result = ArabicCommandEngine.execute(sampleSheet, "خلي درجة يوسف في الواجبات 9")
        assertNotNull(result.updatedSheet)
        assertEquals("9", result.updatedSheet!!.rows[2][1])
    }

    @Test
    fun evaluatesDirectArabicDigitArithmetic() {
        val result = ArabicCommandEngine.execute(sampleSheet, "١٥ + ٢٠ × ٢")
        assertEquals("55", result.metrics.first { it.label == "الناتج" }.value)
    }
}
