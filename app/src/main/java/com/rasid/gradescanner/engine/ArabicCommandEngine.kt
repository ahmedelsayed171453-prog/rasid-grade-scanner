package com.rasid.gradescanner.engine

import com.rasid.gradescanner.data.ArabicTextUtils
import com.rasid.gradescanner.data.CommandExecutionResult
import com.rasid.gradescanner.data.GradeSheet
import com.rasid.gradescanner.data.ResultMetric

/**
 * Offline Egyptian & MSA Arabic NLP engine for school grade calculations.
 * Supports: متوسط (average), جمع/إضافة (sum/add), طرح/نقص/فرق (subtract/diff),
 * ضرب/تحويل (multiply/scale), قسمة (divide), ترتيب (sort), إحصائيات (stats),
 * أعلى/أقل (min/max), نسبة النجاح (pass rate), direct arithmetic, and cell edits.
 */
object ArabicCommandEngine {

    fun execute(
        sheet: GradeSheet,
        rawRequest: String,
        useArabicIndic: Boolean = false,
        defaultPassingScore: Double = 10.0
    ): CommandExecutionResult {
        val request = rawRequest.trim()
        if (request.isEmpty()) {
            return helpResult()
        }

        val norm = ArabicTextUtils.normalizeArabic(request)
        val fmt: (Double) -> String = { ArabicTextUtils.formatNumber(it, useArabicIndic) }

        // 0. Help / greeting
        if (isHelpQuery(norm)) {
            return helpResult()
        }

        // 1. Direct arithmetic expression (e.g., "15 + 20 * 2" or "١٢ + ٨ - ٣")
        tryEvaluatePureArithmetic(request, fmt)?.let { return it }

        if (sheet.rows.isEmpty() || sheet.headers.isEmpty()) {
            return CommandExecutionResult(
                replyText = "الشيت الحالي فاضي. اعمل سكان لصورة أو استورد ملف Excel/CSV الأول وبعدين اسألني.",
                handledLocally = true
            )
        }

        val matchedCols = findMentionedColumns(sheet, norm)
        val matchedRowIdx = findMentionedStudentRow(sheet, norm)
        val numbers = ArabicTextUtils.extractNumbers(request)
        val wantsNewColumn = containsAny(
            norm,
            "عمود جديد", "في عمود", "كعمود", "اضف عمود", "ضيف عمود", "لكل طالب", "اعمل عمود"
        )

        // 2. Direct cell edit: "خلي درجة أحمد في الواجب 9"
        if (containsAny(norm, "خلي", "عدل", "غير", "اجعل") &&
            matchedRowIdx != null && matchedCols.isNotEmpty() && numbers.isNotEmpty()
        ) {
            val colIdx = matchedCols.first()
            val newVal = numbers.last()
            val studentName = sheet.rows[matchedRowIdx].getOrElse(sheet.nameColumnIndex()) { "الطالب" }
            val oldVal = sheet.rows[matchedRowIdx].getOrElse(colIdx) { "—" }
            val updatedRows = sheet.rows.mapIndexed { rIdx, row ->
                if (rIdx == matchedRowIdx) {
                    row.toMutableList().apply { set(colIdx, ArabicTextUtils.formatStorageNumber(newVal)) }
                } else row
            }
            val updated = sheet.copy(rows = updatedRows, updatedAt = System.currentTimeMillis())
            return CommandExecutionResult(
                replyText = "تمام، عدلت درجة $studentName في «${sheet.headers[colIdx]}».",
                metrics = listOf(
                    ResultMetric("القيمة السابقة", oldVal),
                    ResultMetric("القيمة الجديدة", fmt(newVal))
                ),
                updatedSheet = updated
            )
        }

        // 3. Sorting students
        if (containsAny(norm, "رتب", "ترتيب")) {
            return handleSort(sheet, norm, matchedCols, fmt)
        }

        // 4. Highest / Lowest
        if (containsAny(norm, "اعلي", "اعلى", "الاول", "متفوق", "اكبر")) {
            return handleExtreme(sheet, matchedCols, findMax = true, fmt = fmt)
        }
        if (containsAny(norm, "اقل", "الادني", "اصغر", "اضعف") && !containsAny(norm, "ناجح", "راسب", "نسبه", "نسبة")) {
            return handleExtreme(sheet, matchedCols, findMax = false, fmt = fmt)
        }

        // 5. Pass / Fail / Threshold filtering
        if (containsAny(norm, "ناجح", "راسب", "نجاح", "رسوب", "اقل من", "اكبر من", "اعلي من", "تعدي", "فوق")) {
            return handlePassStats(sheet, norm, matchedCols, numbers, defaultPassingScore, fmt)
        }

        // 6. Scale conversion: "حول التقييم من 10 إلى 20"
        if (containsAny(norm, "حول", "تحويل") && numbers.size >= 2) {
            val fromMax = numbers[0]
            val toMax = numbers[1]
            if (fromMax != 0.0) {
                val factor = toMax / fromMax
                return handleMultiplyColumn(
                    sheet = sheet,
                    colIdx = matchedCols.firstOrNull() ?: sheet.numericColumnIndices().lastOrNull() ?: 0,
                    factor = factor,
                    description = "حولت درجات «${sheet.headers[matchedCols.firstOrNull() ?: sheet.numericColumnIndices().lastOrNull() ?: 0]}» من ${fmt(fromMax)} إلى ${fmt(toMax)} (× ${fmt(factor)}).",
                    fmt = fmt
                )
            }
        }

        // 7. Summary / Full stats
        if (containsAny(norm, "ملخص", "احصائيات", "احصاء", "تقرير", "تحليل")) {
            return handleSummary(sheet, fmt)
        }

        // 8. Average (متوسط / معدل)
        if (containsAny(norm, "متوسط", "معدل", "افرج", "average", "avg")) {
            return handleAverage(sheet, matchedCols, matchedRowIdx, wantsNewColumn, fmt)
        }

        // 9. Difference / Subtract (اطرح / نقص / شيل / الفرق بين / خصم)
        if (containsAny(norm, "اطرح", "طرح", "نقص", "شيل", "اخصم", "خصم", "فرق بين", "الفرق", "minus", "subtract")) {
            return handleSubtract(sheet, norm, matchedCols, matchedRowIdx, numbers, wantsNewColumn, fmt)
        }

        // 10. Multiply (اضرب / ضرب / ضاعف)
        if (containsAny(norm, "اضرب", "ضرب", "ضاعف", "مضاعف", "multiply")) {
            val factor = when {
                containsAny(norm, "ضاعف", "ضعف") -> 2.0
                numbers.isNotEmpty() -> numbers.first()
                else -> null
            }
            if (factor != null) {
                return handleMultiply(sheet, matchedCols, matchedRowIdx, factor, fmt)
            }
        }

        // 11. Divide (اقسم / قسمة / نص)
        if (containsAny(norm, "اقسم", "قسمه", "قسمة", "divide")) {
            val divisor = numbers.firstOrNull()
            if (divisor != null && divisor != 0.0) {
                return handleMultiply(
                    sheet = sheet,
                    matchedCols = matchedCols,
                    matchedRowIdx = matchedRowIdx,
                    factor = 1.0 / divisor,
                    fmt = fmt,
                    customLabel = "تمت القسمة على ${fmt(divisor)}"
                )
            } else if (divisor == 0.0) {
                return CommandExecutionResult(replyText = "لا يمكن القسمة على صفر.")
            }
        }

        // 12. Sum / Add constant (اجمع / جمع / مجموع / زود / ضيف)
        if (containsAny(norm, "اجمع", "جمع", "مجموع", "زود", "اضف", "ضيف", "اجمالي", "sum", "total", "add")) {
            val isConstantAdd = containsAny(norm, "زود", "اضف", "ضيف", "علي") &&
                !wantsNewColumn && numbers.isNotEmpty() &&
                !containsAny(norm, "مجموع", "اجمع", "جمع", "اجمالي")
            if (isConstantAdd) {
                return handleAddConstant(sheet, matchedCols, matchedRowIdx, numbers.first(), fmt)
            }
            return handleSum(sheet, matchedCols, matchedRowIdx, wantsNewColumn, fmt)
        }

        // 13. Student profile lookup if only a student's name was mentioned
        if (matchedRowIdx != null) {
            return handleStudentSummary(sheet, matchedRowIdx, fmt)
        }

        // 14. Column stats lookup if only a column name was mentioned
        if (matchedCols.size == 1) {
            val col = matchedCols.first()
            return handleColumnStats(sheet, col, fmt)
        }

        // Not confidently understood locally -> signal caller for optional Gemini AI fallback
        return CommandExecutionResult(
            replyText = "مش متأكد إني فهمت طلبك بدقة، جرّب تكتب مثلاً:\n• احسب متوسط التقييم الأسبوعي\n• اجمع درجات كل طالب في عمود جديد\n• اطرح 2 من اختبار الشهر\n• اضرب الواجبات في 1.5\n• مين أعلى طالب؟",
            handledLocally = false
        )
    }

    private fun handleAverage(
        sheet: GradeSheet,
        matchedCols: List<Int>,
        matchedRowIdx: Int?,
        wantsNewColumn: Boolean,
        fmt: (Double) -> String
    ): CommandExecutionResult {
        val numericCols = sheet.numericColumnIndices()
        if (numericCols.isEmpty()) {
            return CommandExecutionResult(replyText = "مفيش أعمدة أرقام واضحة في الشيت لحساب المتوسط.")
        }

        // Add average column for every student
        if (wantsNewColumn) {
            val targetCols = if (matchedCols.size >= 2) matchedCols else numericCols
            val newHeader = "المتوسط"
            val existingIdx = sheet.headers.indexOf(newHeader)
            val updatedRows = sheet.rows.map { row ->
                val vals = targetCols.mapNotNull { row.getOrNull(it)?.let { v -> ArabicTextUtils.parseDouble(v) } }
                val avgStr = if (vals.isNotEmpty()) ArabicTextUtils.formatStorageNumber(vals.average()) else ""
                if (existingIdx >= 0) {
                    row.toMutableList().apply { set(existingIdx, avgStr) }
                } else {
                    row + avgStr
                }
            }
            val updatedHeaders = if (existingIdx >= 0) sheet.headers else sheet.headers + newHeader
            val updated = sheet.copy(headers = updatedHeaders, rows = updatedRows, updatedAt = System.currentTimeMillis())
            val classAvg = updated.rows.mapNotNull {
                val c = if (existingIdx >= 0) existingIdx else updatedHeaders.lastIndex
                it.getOrNull(c)?.let { v -> ArabicTextUtils.parseDouble(v) }
            }.takeIf { it.isNotEmpty() }?.average() ?: 0.0

            return CommandExecutionResult(
                replyText = "تم حساب المتوسط لكل طالب وإضافته في عمود «$newHeader».",
                metrics = listOf(
                    ResultMetric("متوسط الفصل", fmt(classAvg)),
                    ResultMetric("عدد الطلاب", fmt(updated.rowCount.toDouble()))
                ),
                updatedSheet = updated
            )
        }

        // Single student average
        if (matchedRowIdx != null) {
            val row = sheet.rows[matchedRowIdx]
            val name = row.getOrElse(sheet.nameColumnIndex()) { "الطالب" }
            val colsToUse = if (matchedCols.isNotEmpty()) matchedCols else numericCols
            val vals = colsToUse.mapNotNull { row.getOrNull(it)?.let { v -> ArabicTextUtils.parseDouble(v) } }
            if (vals.isEmpty()) {
                return CommandExecutionResult(replyText = "لا توجد درجات رقمية مسجلة لـ $name.")
            }
            val avg = vals.average()
            val sum = vals.sum()
            return CommandExecutionResult(
                replyText = "متوسط درجات $name:",
                metrics = listOf(
                    ResultMetric("المتوسط", fmt(avg)),
                    ResultMetric("المجموع", fmt(sum)),
                    ResultMetric("عدد التقييمات", fmt(vals.size.toDouble()))
                ),
                detailLines = colsToUse.mapNotNull { c ->
                    val v = row.getOrNull(c)?.let { ArabicTextUtils.parseDouble(it) } ?: return@mapNotNull null
                    "${sheet.headers[c]}: ${fmt(v)}"
                }
            )
        }

        // Specific column(s) average
        if (matchedCols.isNotEmpty()) {
            val targetCols = matchedCols.filter { it in numericCols }.ifEmpty { matchedCols }
            if (targetCols.size == 1) {
                val col = targetCols.first()
                val vals = columnNumbers(sheet, col)
                if (vals.isEmpty()) return CommandExecutionResult(replyText = "عمود «${sheet.headers[col]}» لا يحتوي على أرقام.")
                return CommandExecutionResult(
                    replyText = "متوسط عمود «${sheet.headers[col]}»:",
                    metrics = listOf(
                        ResultMetric("المتوسط", fmt(vals.average())),
                        ResultMetric("أعلى درجة", fmt(vals.maxOrNull() ?: 0.0)),
                        ResultMetric("أقل درجة", fmt(vals.minOrNull() ?: 0.0)),
                        ResultMetric("عدد القيم", fmt(vals.size.toDouble()))
                    )
                )
            } else {
                val allVals = targetCols.flatMap { columnNumbers(sheet, it) }
                if (allVals.isEmpty()) return CommandExecutionResult(replyText = "لا توجد درجات رقمية في الأعمدة المحددة.")
                return CommandExecutionResult(
                    replyText = "متوسط الأعمدة المحددة:",
                    metrics = listOf(
                        ResultMetric("المتوسط المشترك", fmt(allVals.average())),
                        ResultMetric("المجموع الكلي", fmt(allVals.sum()))
                    ),
                    detailLines = targetCols.map { c ->
                        val vs = columnNumbers(sheet, c)
                        val avg = if (vs.isNotEmpty()) fmt(vs.average()) else "—"
                        "${sheet.headers[c]}: $avg"
                    }
                )
            }
        }

        // Whole sheet average
        val details = numericCols.map { c ->
            val vs = columnNumbers(sheet, c)
            val avg = if (vs.isNotEmpty()) fmt(vs.average()) else "—"
            "${sheet.headers[c]}: $avg"
        }
        val allGrades = numericCols.flatMap { columnNumbers(sheet, it) }
        val overallAvg = if (allGrades.isNotEmpty()) allGrades.average() else 0.0
        val studentAverages = sheet.rows.mapNotNull { row ->
            val nums = numericCols.mapNotNull { row.getOrNull(it)?.let { v -> ArabicTextUtils.parseDouble(v) } }
            if (nums.isNotEmpty()) nums.average() else null
        }

        return CommandExecutionResult(
            replyText = "المتوسط العام للشيت «${sheet.title}»:",
            metrics = listOf(
                ResultMetric("متوسط كل الدرجات", fmt(overallAvg)),
                ResultMetric("متوسط الطلاب", fmt(if (studentAverages.isNotEmpty()) studentAverages.average() else 0.0)),
                ResultMetric("عدد الطلاب", fmt(sheet.rowCount.toDouble()))
            ),
            detailLines = details
        )
    }

    private fun handleSum(
        sheet: GradeSheet,
        matchedCols: List<Int>,
        matchedRowIdx: Int?,
        wantsNewColumn: Boolean,
        fmt: (Double) -> String
    ): CommandExecutionResult {
        val numericCols = sheet.numericColumnIndices()
        if (numericCols.isEmpty()) {
            return CommandExecutionResult(replyText = "مفيش أعمدة أرقام واضحة في الشيت لحساب المجموع.")
        }

        // Add sum column for every student
        if (wantsNewColumn || (matchedCols.size >= 2 && matchedRowIdx == null)) {
            val targetCols = if (matchedCols.size >= 2) matchedCols else numericCols
            val newHeader = if (matchedCols.size >= 2) {
                "مجموع (${matchedCols.take(2).joinToString(" + ") { sheet.headers[it] }})"
            } else "المجموع"
            val existingIdx = sheet.headers.indexOf(newHeader)
            val updatedRows = sheet.rows.map { row ->
                val sumVal = targetCols.mapNotNull { row.getOrNull(it)?.let { v -> ArabicTextUtils.parseDouble(v) } }.sum()
                val sumStr = ArabicTextUtils.formatStorageNumber(sumVal)
                if (existingIdx >= 0) row.toMutableList().apply { set(existingIdx, sumStr) } else row + sumStr
            }
            val updatedHeaders = if (existingIdx >= 0) sheet.headers else sheet.headers + newHeader
            val updated = sheet.copy(headers = updatedHeaders, rows = updatedRows, updatedAt = System.currentTimeMillis())
            val totals = updatedRows.mapNotNull {
                val c = if (existingIdx >= 0) existingIdx else updatedHeaders.lastIndex
                it.getOrNull(c)?.let { v -> ArabicTextUtils.parseDouble(v) }
            }
            return CommandExecutionResult(
                replyText = "تم جمع الدرجات لكل طالب وإضافتها في عمود «$newHeader».",
                metrics = listOf(
                    ResultMetric("مجموع الفصل", fmt(totals.sum())),
                    ResultMetric("متوسط المجموع", fmt(if (totals.isNotEmpty()) totals.average() else 0.0)),
                    ResultMetric("أعلى مجموع", fmt(totals.maxOrNull() ?: 0.0))
                ),
                updatedSheet = updated
            )
        }

        // Single student sum
        if (matchedRowIdx != null) {
            val row = sheet.rows[matchedRowIdx]
            val name = row.getOrElse(sheet.nameColumnIndex()) { "الطالب" }
            val colsToUse = if (matchedCols.isNotEmpty()) matchedCols else numericCols
            val vals = colsToUse.mapNotNull { row.getOrNull(it)?.let { v -> ArabicTextUtils.parseDouble(v) } }
            return CommandExecutionResult(
                replyText = "مجموع درجات $name:",
                metrics = listOf(
                    ResultMetric("المجموع", fmt(vals.sum())),
                    ResultMetric("المتوسط", fmt(if (vals.isNotEmpty()) vals.average() else 0.0))
                ),
                detailLines = colsToUse.mapNotNull { c ->
                    val v = row.getOrNull(c)?.let { ArabicTextUtils.parseDouble(it) } ?: return@mapNotNull null
                    "${sheet.headers[c]}: ${fmt(v)}"
                }
            )
        }

        // Single column sum
        if (matchedCols.size == 1) {
            val col = matchedCols.first()
            val vals = columnNumbers(sheet, col)
            return CommandExecutionResult(
                replyText = "مجموع عمود «${sheet.headers[col]}»:",
                metrics = listOf(
                    ResultMetric("المجموع", fmt(vals.sum())),
                    ResultMetric("المتوسط", fmt(if (vals.isNotEmpty()) vals.average() else 0.0)),
                    ResultMetric("عدد الطلاب", fmt(vals.size.toDouble()))
                )
            )
        }

        // Whole sheet sum
        val details = numericCols.map { c -> "${sheet.headers[c]}: ${fmt(columnNumbers(sheet, c).sum())}" }
        val grandTotal = numericCols.flatMap { columnNumbers(sheet, it) }.sum()
        return CommandExecutionResult(
            replyText = "المجموع الكلي للشيت:",
            metrics = listOf(
                ResultMetric("المجموع الكلي", fmt(grandTotal)),
                ResultMetric("عدد الأعمدة الرقمية", fmt(numericCols.size.toDouble()))
            ),
            detailLines = details
        )
    }

    private fun handleAddConstant(
        sheet: GradeSheet,
        matchedCols: List<Int>,
        matchedRowIdx: Int?,
        delta: Double,
        fmt: (Double) -> String
    ): CommandExecutionResult {
        val numericCols = sheet.numericColumnIndices()
        val colIdx = matchedCols.firstOrNull() ?: numericCols.lastOrNull()
            ?: return CommandExecutionResult(replyText = "حدد العمود اللي عايز تضيف له الرقم.")

        val updatedRows = sheet.rows.mapIndexed { rIdx, row ->
            if (matchedRowIdx == null || rIdx == matchedRowIdx) {
                val cur = row.getOrNull(colIdx)?.let { ArabicTextUtils.parseDouble(it) }
                if (cur != null) {
                    row.toMutableList().apply { set(colIdx, ArabicTextUtils.formatStorageNumber(cur + delta)) }
                } else row
            } else row
        }
        val updated = sheet.copy(rows = updatedRows, updatedAt = System.currentTimeMillis())
        val scope = matchedRowIdx?.let { sheet.rows[it].getOrElse(sheet.nameColumnIndex()) { "الطالب" } } ?: "كل الطلاب"
        val newAvg = columnNumbers(updated, colIdx).takeIf { it.isNotEmpty() }?.average() ?: 0.0

        return CommandExecutionResult(
            replyText = "تمت إضافة ${fmt(delta)} إلى عمود «${sheet.headers[colIdx]}» ($scope).",
            metrics = listOf(
                ResultMetric("الزيادة", "+${fmt(delta)}"),
                ResultMetric("المتوسط الجديد", fmt(newAvg))
            ),
            updatedSheet = updated
        )
    }

    private fun handleSubtract(
        sheet: GradeSheet,
        norm: String,
        matchedCols: List<Int>,
        matchedRowIdx: Int?,
        numbers: List<Double>,
        wantsNewColumn: Boolean,
        fmt: (Double) -> String
    ): CommandExecutionResult {
        // Case A: Difference between two columns (e.g. "الفرق بين اختبار الشهر والتقييم الأسبوعي")
        if (matchedCols.size >= 2 && (numbers.isEmpty() || containsAny(norm, "فرق", "بين"))) {
            val colA = matchedCols[0]
            val colB = matchedCols[1]
            val newHeader = "الفرق (${sheet.headers[colA]} - ${sheet.headers[colB]})"
            val details = mutableListOf<String>()
            val diffs = mutableListOf<Double>()

            val updatedRows = sheet.rows.map { row ->
                val a = row.getOrNull(colA)?.let { ArabicTextUtils.parseDouble(it) }
                val b = row.getOrNull(colB)?.let { ArabicTextUtils.parseDouble(it) }
                val name = row.getOrElse(sheet.nameColumnIndex()) { "" }
                val diffStr = if (a != null && b != null) {
                    val d = a - b
                    diffs.add(d)
                    details.add("$name: ${fmt(d)}")
                    ArabicTextUtils.formatStorageNumber(d)
                } else ""
                if (wantsNewColumn) row + diffStr else row
            }

            val avgDiff = if (diffs.isNotEmpty()) diffs.average() else 0.0
            val updated = if (wantsNewColumn) {
                sheet.copy(
                    headers = sheet.headers + newHeader,
                    rows = updatedRows,
                    updatedAt = System.currentTimeMillis()
                )
            } else null

            return CommandExecutionResult(
                replyText = "الفرق بين «${sheet.headers[colA]}» و«${sheet.headers[colB]}»${if (wantsNewColumn) " (أضيف في عمود جديد)" else ""}:",
                metrics = listOf(
                    ResultMetric("متوسط الفرق", fmt(avgDiff)),
                    ResultMetric("أكبر فرق", fmt(diffs.maxOrNull() ?: 0.0)),
                    ResultMetric("أقل فرق", fmt(diffs.minOrNull() ?: 0.0))
                ),
                detailLines = details.take(12),
                updatedSheet = updated
            )
        }

        // Case B: Subtract constant from column / student
        val amount = numbers.firstOrNull()
            ?: return CommandExecutionResult(replyText = "اكتب الرقم اللي عايز تطرحه أو اسم العمودين، مثلاً: «اطرح 2 من اختبار الشهر».")
        val numericCols = sheet.numericColumnIndices()
        val colIdx = matchedCols.firstOrNull() ?: numericCols.lastOrNull()
            ?: return CommandExecutionResult(replyText = "لا يوجد عمود رقمي للطرح منه.")

        val updatedRows = sheet.rows.mapIndexed { rIdx, row ->
            if (matchedRowIdx == null || rIdx == matchedRowIdx) {
                val cur = row.getOrNull(colIdx)?.let { ArabicTextUtils.parseDouble(it) }
                if (cur != null) {
                    val next = (cur - amount).coerceAtLeast(0.0)
                    row.toMutableList().apply { set(colIdx, ArabicTextUtils.formatStorageNumber(next)) }
                } else row
            } else row
        }
        val updated = sheet.copy(rows = updatedRows, updatedAt = System.currentTimeMillis())
        val scope = matchedRowIdx?.let { sheet.rows[it].getOrElse(sheet.nameColumnIndex()) { "الطالب" } } ?: "كل الطلاب"
        val newAvg = columnNumbers(updated, colIdx).takeIf { it.isNotEmpty() }?.average() ?: 0.0

        return CommandExecutionResult(
            replyText = "تم طرح ${fmt(amount)} من عمود «${sheet.headers[colIdx]}» ($scope) مع منع النزول تحت الصفر.",
            metrics = listOf(
                ResultMetric("المقدار المطروح", "-${fmt(amount)}"),
                ResultMetric("المتوسط الجديد", fmt(newAvg))
            ),
            updatedSheet = updated
        )
    }

    private fun handleMultiply(
        sheet: GradeSheet,
        matchedCols: List<Int>,
        matchedRowIdx: Int?,
        factor: Double,
        fmt: (Double) -> String,
        customLabel: String? = null
    ): CommandExecutionResult {
        val numericCols = sheet.numericColumnIndices()
        if (numericCols.isEmpty()) {
            return CommandExecutionResult(replyText = "لا توجد أعمدة رقمية لتنفيذ عملية الضرب.")
        }

        val targetCols = if (matchedCols.isNotEmpty()) matchedCols else numericCols
        if (targetCols.size == 1 && matchedRowIdx == null) {
            return handleMultiplyColumn(
                sheet = sheet,
                colIdx = targetCols.first(),
                factor = factor,
                description = customLabel ?: "تم ضرب عمود «${sheet.headers[targetCols.first()]}» × ${fmt(factor)}.",
                fmt = fmt
            )
        }

        val updatedRows = sheet.rows.mapIndexed { rIdx, row ->
            if (matchedRowIdx == null || rIdx == matchedRowIdx) {
                row.toMutableList().apply {
                    for (c in targetCols) {
                        val cur = getOrNull(c)?.let { ArabicTextUtils.parseDouble(it) }
                        if (cur != null) {
                            set(c, ArabicTextUtils.formatStorageNumber(cur * factor))
                        }
                    }
                }
            } else row
        }
        val updated = sheet.copy(rows = updatedRows, updatedAt = System.currentTimeMillis())
        val stats = updated.computeQuickStats()
        val scope = matchedRowIdx?.let { sheet.rows[it].getOrElse(sheet.nameColumnIndex()) { "الطالب" } } ?: "كل الطلاب"

        return CommandExecutionResult(
            replyText = customLabel ?: "تم الضرب في ${fmt(factor)} ($scope).",
            metrics = listOf(
                ResultMetric("المعامل", "× ${fmt(factor)}"),
                ResultMetric("المتوسط العام الجديد", fmt(stats.overallAverage))
            ),
            updatedSheet = updated
        )
    }

    private fun handleMultiplyColumn(
        sheet: GradeSheet,
        colIdx: Int,
        factor: Double,
        description: String,
        fmt: (Double) -> String
    ): CommandExecutionResult {
        val oldAvg = columnNumbers(sheet, colIdx).takeIf { it.isNotEmpty() }?.average() ?: 0.0
        val updatedRows = sheet.rows.map { row ->
            val cur = row.getOrNull(colIdx)?.let { ArabicTextUtils.parseDouble(it) }
            if (cur != null) {
                row.toMutableList().apply { set(colIdx, ArabicTextUtils.formatStorageNumber(cur * factor)) }
            } else row
        }
        val updated = sheet.copy(rows = updatedRows, updatedAt = System.currentTimeMillis())
        val newAvg = columnNumbers(updated, colIdx).takeIf { it.isNotEmpty() }?.average() ?: 0.0

        return CommandExecutionResult(
            replyText = description,
            metrics = listOf(
                ResultMetric("المتوسط السابق", fmt(oldAvg)),
                ResultMetric("المتوسط الجديد", fmt(newAvg))
            ),
            updatedSheet = updated
        )
    }

    private fun handleSort(
        sheet: GradeSheet,
        norm: String,
        matchedCols: List<Int>,
        fmt: (Double) -> String
    ): CommandExecutionResult {
        val nameIdx = sheet.nameColumnIndex()
        val ascending = containsAny(norm, "تصاعدي", "من الاقل", "الاقل للاعلي", "الاصغر للاكبر")
        val alphabetical = containsAny(norm, "ابجدي", "بالاسم", "حسب الاسم", "اسماء")

        val sortedRows = if (alphabetical) {
            sheet.rows.sortedWith(compareBy { it.getOrElse(nameIdx) { "" } })
                .let { if (ascending) it else it }
        } else {
            val numericCols = sheet.numericColumnIndices()
            val scoreFn: (List<String>) -> Double = { row ->
                if (matchedCols.isNotEmpty()) {
                    row.getOrNull(matchedCols.first())?.let { ArabicTextUtils.parseDouble(it) } ?: Double.NEGATIVE_INFINITY
                } else {
                    numericCols.mapNotNull { row.getOrNull(it)?.let { v -> ArabicTextUtils.parseDouble(v) } }.sum()
                }
            }
            if (ascending) sheet.rows.sortedBy(scoreFn) else sheet.rows.sortedByDescending(scoreFn)
        }

        val updated = sheet.copy(rows = sortedRows, updatedAt = System.currentTimeMillis())
        val basis = when {
            alphabetical -> "أبجدياً حسب اسم الطالب"
            matchedCols.isNotEmpty() -> "حسب «${sheet.headers[matchedCols.first()]}»"
            else -> "حسب مجموع الدرجات"
        }
        val dir = if (alphabetical) "" else if (ascending) "تصاعدياً" else "تنازلياً"
        val top3 = sortedRows.take(3).mapIndexed { idx, row ->
            "${idx + 1}. ${row.getOrElse(nameIdx) { "—" }}"
        }

        return CommandExecutionResult(
            replyText = "تم ترتيب الطلاب $basis $dir.",
            metrics = listOf(ResultMetric("عدد الطلاب", fmt(sortedRows.size.toDouble()))),
            detailLines = top3,
            updatedSheet = updated
        )
    }

    private fun handleExtreme(
        sheet: GradeSheet,
        matchedCols: List<Int>,
        findMax: Boolean,
        fmt: (Double) -> String
    ): CommandExecutionResult {
        val nameIdx = sheet.nameColumnIndex()
        val numericCols = sheet.numericColumnIndices()
        if (numericCols.isEmpty()) {
            return CommandExecutionResult(replyText = "لا توجد درجات رقمية للمقارنة.")
        }

        val label = if (matchedCols.isNotEmpty()) {
            "في «${sheet.headers[matchedCols.first()]}»"
        } else {
            "في مجموع الدرجات"
        }

        val scored = sheet.rows.mapNotNull { row ->
            val score = if (matchedCols.isNotEmpty()) {
                row.getOrNull(matchedCols.first())?.let { ArabicTextUtils.parseDouble(it) }
            } else {
                val vals = numericCols.mapNotNull { row.getOrNull(it)?.let { v -> ArabicTextUtils.parseDouble(v) } }
                if (vals.isNotEmpty()) vals.sum() else null
            }
            if (score != null) row.getOrElse(nameIdx) { "طالب" } to score else null
        }

        if (scored.isEmpty()) {
            return CommandExecutionResult(replyText = "لا توجد درجات كافية لعرض النتيجة.")
        }

        val target = if (findMax) scored.maxByOrNull { it.second }!! else scored.minByOrNull { it.second }!!
        val sorted = if (findMax) scored.sortedByDescending { it.second } else scored.sortedBy { it.second }

        return CommandExecutionResult(
            replyText = "${if (findMax) "أعلى" else "أقل"} طالب $label:",
            metrics = listOf(
                ResultMetric("الطالب", target.first),
                ResultMetric("الدرجة", fmt(target.second))
            ),
            detailLines = sorted.take(5).mapIndexed { i, (name, score) -> "${i + 1}. $name — ${fmt(score)}" }
        )
    }

    private fun handlePassStats(
        sheet: GradeSheet,
        norm: String,
        matchedCols: List<Int>,
        numbers: List<Double>,
        defaultPassingScore: Double,
        fmt: (Double) -> String
    ): CommandExecutionResult {
        val nameIdx = sheet.nameColumnIndex()
        val numericCols = sheet.numericColumnIndices()
        val targetCol = matchedCols.firstOrNull() ?: numericCols.lastOrNull()
            ?: return CommandExecutionResult(replyText = "لا توجد أعمدة رقمية لحساب نسبة النجاح.")

        val colValues = columnNumbers(sheet, targetCol)
        val autoThreshold = if (numbers.isNotEmpty()) {
            numbers.first()
        } else {
            val maxSeen = colValues.maxOrNull() ?: defaultPassingScore
            when {
                maxSeen <= 10.0 -> 5.0
                maxSeen <= 20.0 -> 10.0
                maxSeen <= 50.0 -> 25.0
                maxSeen <= 100.0 -> 50.0
                else -> defaultPassingScore
            }
        }

        val passed = mutableListOf<Pair<String, Double>>()
        val failed = mutableListOf<Pair<String, Double>>()
        for (row in sheet.rows) {
            val v = row.getOrNull(targetCol)?.let { ArabicTextUtils.parseDouble(it) } ?: continue
            val name = row.getOrElse(nameIdx) { "طالب" }
            if (v >= autoThreshold) passed.add(name to v) else failed.add(name to v)
        }

        val total = passed.size + failed.size
        if (total == 0) return CommandExecutionResult(replyText = "لا توجد درجات مسجلة في «${sheet.headers[targetCol]}».")
        val passRate = (passed.size.toDouble() / total) * 100.0

        val showFailed = containsAny(norm, "راسب", "رسوب", "اقل من")
        val list = if (showFailed) failed else passed
        val listHeader = if (showFailed) "الطلاب أقل من ${fmt(autoThreshold)}:" else "الناجحون (${fmt(autoThreshold)} فأكثر):"

        return CommandExecutionResult(
            replyText = "تحليل النجاح لعمود «${sheet.headers[targetCol]}» (درجة النجاح: ${fmt(autoThreshold)}):",
            metrics = listOf(
                ResultMetric("نسبة النجاح", "${fmt(passRate)}%"),
                ResultMetric("الناجحون", fmt(passed.size.toDouble())),
                ResultMetric("الراسبون", fmt(failed.size.toDouble()))
            ),
            detailLines = if (list.isEmpty()) listOf("لا يوجد طلاب في هذه الفئة.")
            else listOf(listHeader) + list.take(10).map { (n, s) -> "• $n — ${fmt(s)}" }
        )
    }

    private fun handleSummary(sheet: GradeSheet, fmt: (Double) -> String): CommandExecutionResult {
        val stats = sheet.computeQuickStats()
        val numericCols = sheet.numericColumnIndices()
        val details = numericCols.map { c ->
            val vs = columnNumbers(sheet, c)
            if (vs.isEmpty()) "${sheet.headers[c]}: —"
            else "${sheet.headers[c]} — متوسط: ${fmt(vs.average())} | أعلى: ${fmt(vs.maxOrNull() ?: 0.0)} | أقل: ${fmt(vs.minOrNull() ?: 0.0)}"
        }
        return CommandExecutionResult(
            replyText = "ملخص شيت «${sheet.title}»:",
            metrics = listOf(
                ResultMetric("الطلاب", fmt(stats.studentCount.toDouble())),
                ResultMetric("المتوسط العام", fmt(stats.overallAverage)),
                ResultMetric("أعلى درجة", fmt(stats.highestGrade)),
                ResultMetric("أقل درجة", fmt(stats.lowestGrade))
            ),
            detailLines = details
        )
    }

    private fun handleStudentSummary(sheet: GradeSheet, rowIdx: Int, fmt: (Double) -> String): CommandExecutionResult {
        val row = sheet.rows[rowIdx]
        val name = row.getOrElse(sheet.nameColumnIndex()) { "الطالب" }
        val numericCols = sheet.numericColumnIndices()
        val vals = numericCols.mapNotNull { row.getOrNull(it)?.let { v -> ArabicTextUtils.parseDouble(v) } }
        return CommandExecutionResult(
            replyText = "ملخص درجات الطالب «$name»:",
            metrics = listOf(
                ResultMetric("المجموع", fmt(vals.sum())),
                ResultMetric("المتوسط", fmt(if (vals.isNotEmpty()) vals.average() else 0.0))
            ),
            detailLines = numericCols.map { c -> "${sheet.headers[c]}: ${row.getOrElse(c) { "—" }}" }
        )
    }

    private fun handleColumnStats(sheet: GradeSheet, colIdx: Int, fmt: (Double) -> String): CommandExecutionResult {
        val vals = columnNumbers(sheet, colIdx)
        if (vals.isEmpty()) return CommandExecutionResult(replyText = "عمود «${sheet.headers[colIdx]}» لا يحتوي على درجات رقمية.")
        return CommandExecutionResult(
            replyText = "إحصائيات عمود «${sheet.headers[colIdx]}»:",
            metrics = listOf(
                ResultMetric("المتوسط", fmt(vals.average())),
                ResultMetric("المجموع", fmt(vals.sum())),
                ResultMetric("أعلى", fmt(vals.maxOrNull() ?: 0.0)),
                ResultMetric("أقل", fmt(vals.minOrNull() ?: 0.0))
            )
        )
    }

    private fun findMentionedColumns(sheet: GradeSheet, normQuery: String): List<Int> {
        val matches = mutableListOf<Triple<Int, Double, Int>>()
        for (i in sheet.headers.indices) {
            val h = ArabicTextUtils.normalizeArabic(sheet.headers[i])
            if (h.length < 2) continue
            val directPos = normQuery.indexOf(h)
            val direct = if (directPos >= 0) 1.0 else 0.0
            val stripped = ArabicTextUtils.stripAl(h)
            val strippedPos = if (stripped.length >= 3) normQuery.indexOf(stripped) else -1
            val strippedScore = if (strippedPos >= 0) 0.92 else 0.0
            val fuzzy = tokenOverlapInQuery(normQuery, h)
            val best = maxOf(direct, strippedScore, fuzzy)
            if (best >= 0.65) {
                val pos = when {
                    directPos >= 0 -> directPos
                    strippedPos >= 0 -> strippedPos
                    else -> h.split(" ")
                        .map { ArabicTextUtils.stripAl(it) }
                        .filter { it.length >= 3 }
                        .mapNotNull { tok -> normQuery.indexOf(tok).takeIf { it >= 0 } }
                        .minOrNull() ?: Int.MAX_VALUE
                }
                matches.add(Triple(i, best, pos))
            }
        }
        return matches
            .sortedWith(compareBy<Triple<Int, Double, Int>> { it.third }.thenByDescending { it.second })
            .map { it.first }
    }

    private fun findMentionedStudentRow(sheet: GradeSheet, normQuery: String): Int? {
        val nameCol = sheet.nameColumnIndex()
        var bestIdx: Int? = null
        var bestScore = 0.0
        for (r in sheet.rows.indices) {
            val student = sheet.rows[r].getOrElse(nameCol) { "" }
            val ns = ArabicTextUtils.normalizeArabic(student)
            if (ns.length < 2) continue

            val firstWord = ns.split(" ").firstOrNull().orEmpty()
            val score = when {
                normQuery.contains(ns) -> 1.0
                firstWord.length >= 3 && normQuery.split(" ").any { it == firstWord } -> 0.85
                else -> tokenOverlapInQuery(normQuery, ns)
            }
            if (score > bestScore && score >= 0.72) {
                bestScore = score
                bestIdx = r
            }
        }
        return bestIdx
    }

    private fun tokenOverlapInQuery(query: String, target: String): Double {
        val qTokens = query.split(" ").map { ArabicTextUtils.stripAl(it) }.filter { it.length >= 3 }.toSet()
        val tTokens = target.split(" ").map { ArabicTextUtils.stripAl(it) }.filter { it.length >= 3 }.toSet()
        if (tTokens.isEmpty() || qTokens.isEmpty()) return 0.0
        val overlap = qTokens.intersect(tTokens).size
        return overlap.toDouble() / tTokens.size
    }

    private fun columnNumbers(sheet: GradeSheet, colIdx: Int): List<Double> {
        return sheet.rows.mapNotNull { it.getOrNull(colIdx)?.let { v -> ArabicTextUtils.parseDouble(v) } }
    }

    private fun containsAny(text: String, vararg keywords: String): Boolean {
        return keywords.any { kw -> text.contains(ArabicTextUtils.normalizeArabic(kw)) }
    }

    private fun isHelpQuery(norm: String): Boolean {
        return containsAny(norm, "مساعده", "تقدر تعمل ايه", "اوامر", "كيف استخدم", "ساعدني", "اهلا", "مرحبا", "سلام")
    }

    private fun helpResult(): CommandExecutionResult {
        return CommandExecutionResult(
            replyText = "أهلاً بك! اكتب أي طلب بالعربي وسأنفذه فوراً على الشيت الحالي:",
            detailLines = listOf(
                "• حساب المتوسط: «احسب متوسط التقييم الأسبوعي» أو «متوسط الشيت»",
                "• الجمع: «اجمع درجات أحمد» أو «اجمع درجات كل طالب في عمود جديد»",
                "• الطرح: «اطرح 2 من اختبار الشهر» أو «الفرق بين اختبار الشهر والواجبات»",
                "• الضرب والتحويل: «اضرب الواجبات في 2» أو «حول التقييم من 10 إلى 20»",
                "• الإحصاء والترتيب: «مين أعلى طالب؟»، «نسبة النجاح»، «رتب الطلاب تنازلياً»"
            )
        )
    }

    /** Evaluates pure arithmetic expressions like "١٥ + ٢٠ × ٢" or "(18 + 14) / 2". */
    private fun tryEvaluatePureArithmetic(raw: String, fmt: (Double) -> String): CommandExecutionResult? {
        val cleaned = ArabicTextUtils.toWesternDigits(raw.trim())
            .replace("×", "*")
            .replace("÷", "/")
            .replace("،", ".")
            .replace("=", "")
            .trim()
        if (!cleaned.matches(Regex("^[0-9.+\\-*/()\\s]+$"))) return null
        if (!cleaned.any { it == '+' || it == '-' || it == '*' || it == '/' }) return null

        val value = runCatching { SimpleExprParser(cleaned).parse() }.getOrNull() ?: return null
        return CommandExecutionResult(
            replyText = "نتيجة العملية الحسابية:",
            metrics = listOf(
                ResultMetric("المعادلة", cleaned),
                ResultMetric("الناتج", fmt(value))
            )
        )
    }

    private class SimpleExprParser(private val input: String) {
        private var pos = 0

        fun parse(): Double {
            val result = parseExpr()
            skipSpaces()
            require(pos == input.length) { "Unexpected char" }
            return result
        }

        private fun parseExpr(): Double {
            var x = parseTerm()
            while (true) {
                skipSpaces()
                when {
                    eat('+') -> x += parseTerm()
                    eat('-') -> x -= parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                skipSpaces()
                when {
                    eat('*') -> x *= parseFactor()
                    eat('/') -> {
                        val d = parseFactor()
                        require(d != 0.0) { "Division by zero" }
                        x /= d
                    }
                    else -> return x
                }
            }
        }

        private fun parseFactor(): Double {
            skipSpaces()
            if (eat('+')) return parseFactor()
            if (eat('-')) return -parseFactor()
            if (eat('(')) {
                val x = parseExpr()
                require(eat(')')) { "Missing )" }
                return x
            }
            val start = pos
            while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) pos++
            require(pos > start) { "Expected number" }
            return input.substring(start, pos).toDouble()
        }

        private fun skipSpaces() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun eat(ch: Char): Boolean {
            if (pos < input.length && input[pos] == ch) {
                pos++
                return true
            }
            return false
        }
    }
}
