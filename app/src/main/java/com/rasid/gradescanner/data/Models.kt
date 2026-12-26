package com.rasid.gradescanner.data

import java.util.UUID

enum class OcrMode(val labelAr: String, val descriptionAr: String) {
    AUTO(
        "تلقائي (هجين)",
        "يستخدم الذكاء الاصطناعي لخط اليد إن توفر مفتاح API، وإلا يستخدم القارئ المحلي المجاني"
    ),
    OFFLINE_TESSERACT(
        "محلي مجاني (بدون إنترنت)",
        "قراءة سريعة ومجانية للشيتات المطبوعة باللغة العربية والأرقام"
    ),
    GEMINI_VISION(
        "ذكاء اصطناعي (Gemini Vision)",
        "أعلى دقة للشيتات المكتوبة بخط اليد والجداول المعقدة (يتطلب مفتاح API)"
    )
}

enum class SheetSource(val labelAr: String) {
    CAMERA("كاميرا"),
    IMAGE("صورة"),
    PDF("ملف PDF"),
    EXCEL("Excel"),
    CSV("CSV"),
    MANUAL("يدوي / تجريبي")
}

data class GradeSheet(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val subject: String = "",
    val className: String = "",
    val headers: List<String>,
    val rows: List<List<String>>,
    val source: SheetSource = SheetSource.MANUAL,
    val ocrEngineUsed: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val columnCount: Int get() = headers.size
    val rowCount: Int get() = rows.size

    fun numericColumnIndices(): List<Int> {
        if (headers.isEmpty()) return emptyList()
        return headers.indices.filter { col ->
            val values = rows.mapNotNull { it.getOrNull(col) }.filter { it.isNotBlank() }
            if (values.isEmpty()) return@filter col > 0
            val numericCount = values.count { ArabicTextUtils.parseDouble(it) != null }
            numericCount * 2 >= values.size
        }
    }

    fun nameColumnIndex(): Int {
        val explicitIdx = headers.indexOfFirst { h ->
            val n = ArabicTextUtils.normalizeArabic(h)
            n.contains("اسم") || n.contains("طالب") || n.contains("name") || n.contains("student")
        }
        if (explicitIdx >= 0) return explicitIdx
        val numericCols = numericColumnIndices().toSet()
        return headers.indices.firstOrNull { it !in numericCols } ?: 0
    }

    fun normalizedCopy(): GradeSheet {
        val targetCols = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0)
        val safeHeaders = if (headers.size >= targetCols) {
            headers
        } else {
            headers + (headers.size until targetCols).map { "عمود ${it + 1}" }
        }
        val safeRows = rows.map { row ->
            if (row.size >= targetCols) row.take(targetCols)
            else row + List(targetCols - row.size) { "" }
        }
        return copy(headers = safeHeaders, rows = safeRows)
    }

    fun computeQuickStats(): SheetQuickStats {
        val numericCols = numericColumnIndices()
        val allGrades = mutableListOf<Double>()
        val rowAverages = mutableListOf<Double>()

        for (row in rows) {
            val rowNums = numericCols.mapNotNull { col ->
                row.getOrNull(col)?.let { ArabicTextUtils.parseDouble(it) }
            }
            if (rowNums.isNotEmpty()) {
                allGrades.addAll(rowNums)
                rowAverages.add(rowNums.average())
            }
        }

        val overallAvg = if (allGrades.isNotEmpty()) allGrades.average() else 0.0
        val highest = allGrades.maxOrNull() ?: 0.0
        val lowest = allGrades.minOrNull() ?: 0.0
        val totalSum = allGrades.sum()
        return SheetQuickStats(
            studentCount = rows.size,
            numericColumnCount = numericCols.size,
            overallAverage = overallAvg,
            totalSum = totalSum,
            highestGrade = highest,
            lowestGrade = lowest
        )
    }
}

data class SheetQuickStats(
    val studentCount: Int,
    val numericColumnCount: Int,
    val overallAverage: Double,
    val totalSum: Double,
    val highestGrade: Double,
    val lowestGrade: Double
)

enum class ChatRole { USER, ASSISTANT }

data class ResultMetric(
    val label: String,
    val value: String
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: ChatRole,
    val text: String,
    val metrics: List<ResultMetric> = emptyList(),
    val detailLines: List<String> = emptyList(),
    val appliedSheetChange: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

data class CommandExecutionResult(
    val replyText: String,
    val metrics: List<ResultMetric> = emptyList(),
    val detailLines: List<String> = emptyList(),
    val updatedSheet: GradeSheet? = null,
    val handledLocally: Boolean = true
)

data class AppSettings(
    val ocrMode: OcrMode = OcrMode.AUTO,
    val geminiApiKey: String = "",
    val geminiModel: String = "gemini-2.5-flash",
    val useArabicIndicDigits: Boolean = false,
    val passingScoreRatio: Double = 0.5,
    val passingScoreAbsolute: Double = 10.0,
    val enableAiChatFallback: Boolean = true
)
