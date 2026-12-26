package com.rasid.gradescanner.data

/**
 * Converts raw Arabic OCR text lines into a structured GradeSheet.
 * Works well with printed school assessment tables separated by pipes, tabs, or spaces.
 */
object OcrTableParser {

    private val tableSplitRegex = Regex("\\s*[|\\t؛]+\\s*")
    private val multiSpaceSplitRegex = Regex("\\s{2,}")
    private val leadingSerialRegex = Regex("^\\s*[\\d٠-٩]+[.\\-)/]\\s*")

    fun parseRawText(
        rawText: String,
        title: String,
        source: SheetSource,
        engineLabel: String
    ): GradeSheet {
        val cleanedLines = rawText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && it.any { ch -> ch.isLetterOrDigit() } }

        if (cleanedLines.isEmpty()) {
            return GradeSheet(
                title = title,
                headers = listOf("اسم الطالب", "الدرجة"),
                rows = emptyList(),
                source = source,
                ocrEngineUsed = engineLabel
            )
        }

        val parsedRows = cleanedLines.map { parseLineToCells(it) }
            .filter { cells -> cells.any { it.isNotBlank() } }

        if (parsedRows.isEmpty()) {
            return GradeSheet(
                title = title,
                headers = listOf("اسم الطالب", "الدرجة"),
                rows = emptyList(),
                source = source,
                ocrEngineUsed = engineLabel
            )
        }

        // Keep rows that have a plausible tabular structure
        val maxCols = parsedRows.maxOfOrNull { it.size } ?: 2
        val padded = parsedRows.map { row ->
            if (row.size >= maxCols) row else row + List(maxCols - row.size) { "" }
        }

        val firstRow = padded.first()
        val firstRowIsHeader = firstRow.any { cell ->
            val n = ArabicTextUtils.normalizeArabic(cell)
            n.contains("اسم") || n.contains("طالب") || n.contains("واجب") ||
                n.contains("تقييم") || n.contains("درج") || n.contains("اختبار") ||
                n.contains("اداء") || n.contains("مجموع") || n.contains("امتحان")
        } || firstRow.none { ArabicTextUtils.parseDouble(it) != null }

        val headers = if (firstRowIsHeader && padded.size > 1) {
            firstRow.mapIndexed { idx, value ->
                value.trim().ifEmpty { if (idx == 0) "اسم الطالب" else "تقييم $idx" }
            }
        } else {
            (0 until maxCols).map { idx ->
                if (idx == 0) "اسم الطالب" else "تقييم $idx"
            }
        }

        val dataRows = (if (firstRowIsHeader && padded.size > 1) padded.drop(1) else padded)
            .map { row ->
                row.map { cell ->
                    val num = ArabicTextUtils.parseDouble(cell)
                    if (num != null && cell.trim().matches(Regex("^[\\d٠-٩.,٫\\-]+$"))) {
                        ArabicTextUtils.formatStorageNumber(num)
                    } else {
                        cell.trim()
                    }
                }
            }

        return GradeSheet(
            title = title,
            headers = headers,
            rows = dataRows,
            source = source,
            ocrEngineUsed = engineLabel
        ).normalizedCopy()
    }

    private fun parseLineToCells(line: String): List<String> {
        val noSerial = leadingSerialRegex.replace(line, "").trim()

        // 1. Explicit delimiter (pipe, tab, Arabic semicolon)
        if (noSerial.contains('|') || noSerial.contains('\t')) {
            return noSerial.split(tableSplitRegex).map { it.trim() }.filter { it.isNotEmpty() }
        }

        // 2. Wide column spacing (common in printed PDF/OCR output)
        val wideCols = noSerial.split(multiSpaceSplitRegex).map { it.trim() }.filter { it.isNotEmpty() }
        if (wideCols.size >= 2) {
            return wideCols
        }

        // 3. Heuristic Arabic name + trailing grade tokens (e.g. "أحمد محمد علي ١٠ ٨ ٩ ١٨")
        val tokens = noSerial.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val firstNumIdx = tokens.indexOfFirst { ArabicTextUtils.parseDouble(it) != null }
        if (firstNumIdx > 0) {
            val name = tokens.subList(0, firstNumIdx).joinToString(" ")
            val grades = tokens.subList(firstNumIdx, tokens.size).map { tok ->
                ArabicTextUtils.parseDouble(tok)?.let { ArabicTextUtils.formatStorageNumber(it) } ?: tok
            }
            return listOf(name) + grades
        }

        // 4. Fallback single cell
        return listOf(noSerial)
    }
}
