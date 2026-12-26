package com.rasid.gradescanner.data

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

/**
 * Pure Kotlin parser for CSV/TSV (UTF-8 & Arabic Windows-1256) and Excel (.xlsx) files.
 * Zero heavy third-party dependencies so Android APK stays small and reliable.
 */
object SheetFileParser {

    fun parseCsv(
        bytes: ByteArray,
        title: String,
        source: SheetSource = SheetSource.CSV
    ): GradeSheet {
        val text = decodeBestArabicText(bytes)
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")

        val nonEmptyLines = text.lines().filter { it.isNotBlank() }
        if (nonEmptyLines.isEmpty()) {
            return GradeSheet(title = title, headers = listOf("اسم الطالب", "الدرجة"), rows = emptyList(), source = source)
        }

        val delimiter = detectDelimiter(nonEmptyLines.first())
        val parsed = nonEmptyLines.map { splitCsvLine(it, delimiter) }
        val maxCols = parsed.maxOfOrNull { it.size } ?: 0
        val padded = parsed.map { row ->
            if (row.size >= maxCols) row else row + List(maxCols - row.size) { "" }
        }

        val firstRow = padded.first()
        val hasHeader = firstRow.any { cell ->
            cell.isNotBlank() && ArabicTextUtils.parseDouble(cell) == null
        }

        val headers = if (hasHeader) {
            firstRow.mapIndexed { idx, s -> s.trim().ifEmpty { "عمود ${idx + 1}" } }
        } else {
            firstRow.indices.map { idx -> if (idx == 0) "اسم الطالب" else "تقييم $idx" }
        }

        val rows = (if (hasHeader) padded.drop(1) else padded)
            .map { row -> row.map { it.trim() } }
            .filter { row -> row.any { it.isNotEmpty() } }

        return GradeSheet(
            title = title,
            headers = headers,
            rows = rows,
            source = source,
            ocrEngineUsed = "استيراد ملف جدول"
        ).normalizedCopy()
    }

    fun parseXlsx(input: InputStream, title: String): GradeSheet {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name.replace("\\", "/")
                    if (name == "xl/sharedStrings.xml" || name.startsWith("xl/worksheets/sheet")) {
                        entries[name] = zip.readBytes()
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
        val sheetEntry = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .minOrNull()
            ?: throw IllegalArgumentException("ملف Excel لا يحتوي على ورقة بيانات صالحة")

        val tableRows = parseWorksheetXml(entries.getValue(sheetEntry), sharedStrings)
        if (tableRows.isEmpty()) {
            return GradeSheet(
                title = title,
                headers = listOf("اسم الطالب", "الدرجة"),
                rows = emptyList(),
                source = SheetSource.EXCEL,
                ocrEngineUsed = "استيراد Excel (.xlsx)"
            )
        }

        val maxCols = tableRows.maxOfOrNull { it.size } ?: 0
        val normalized = tableRows.map { r ->
            if (r.size >= maxCols) r else r + List(maxCols - r.size) { "" }
        }
        val headers = normalized.first().mapIndexed { idx, value ->
            value.trim().ifEmpty { "عمود ${idx + 1}" }
        }
        val rows = normalized.drop(1)
            .map { row -> row.map { it.trim() } }
            .filter { row -> row.any { it.isNotEmpty() } }

        return GradeSheet(
            title = title,
            headers = headers,
            rows = rows,
            source = SheetSource.EXCEL,
            ocrEngineUsed = "استيراد Excel (.xlsx)"
        ).normalizedCopy()
    }

    private fun decodeBestArabicText(bytes: ByteArray): String {
        // UTF-8 BOM check
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, Charsets.UTF_8)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        // If replacement characters appear, fall back to Windows-1256 (common in Arabic Excel CSVs)
        return if (utf8.contains('\uFFFD')) {
            runCatching { String(bytes, Charset.forName("windows-1256")) }.getOrDefault(utf8)
        } else {
            utf8
        }
    }

    private fun detectDelimiter(firstLine: String): Char {
        val candidates = listOf('\t', ';', ',')
        return candidates.maxByOrNull { ch -> firstLine.count { it == ch } } ?: ','
    }

    internal fun splitCsvLine(line: String, delimiter: Char): List<String> {
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    cells.add(current.toString().trim())
                    current.clear()
                }
                else -> current.append(ch)
            }
            i++
        }
        cells.add(current.toString().trim())
        return cells
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val strings = mutableListOf<String>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        var inT = false
        var inSi = false
        val current = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (localName(parser.name)) {
                    "si" -> {
                        inSi = true
                        current.clear()
                    }
                    "t" -> if (inSi) inT = true
                }
                XmlPullParser.TEXT -> if (inSi && inT) current.append(parser.text)
                XmlPullParser.END_TAG -> when (localName(parser.name)) {
                    "t" -> inT = false
                    "si" -> {
                        strings.add(current.toString())
                        inSi = false
                    }
                }
            }
            event = parser.next()
        }
        return strings
    }

    private fun parseWorksheetXml(xmlBytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        var currentRow = mutableMapOf<Int, String>()
        var currentColIdx = -1
        var currentCellType = ""
        var inValue = false
        var inInlineText = false
        val textBuf = StringBuilder()
        var event = parser.eventType

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (localName(parser.name)) {
                    "row" -> currentRow = mutableMapOf()
                    "c" -> {
                        val cellRef = parser.getAttributeValue(null, "r") ?: ""
                        currentColIdx = columnIndexFromRef(cellRef, currentRow.size)
                        currentCellType = parser.getAttributeValue(null, "t") ?: ""
                        textBuf.clear()
                    }
                    "v" -> {
                        inValue = true
                        textBuf.clear()
                    }
                    "t" -> {
                        inInlineText = true
                        textBuf.clear()
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inValue || inInlineText) textBuf.append(parser.text)
                }
                XmlPullParser.END_TAG -> when (localName(parser.name)) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "c" -> {
                        val raw = textBuf.toString().trim()
                        val value = when (currentCellType) {
                            "s" -> raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: raw
                            "b" -> if (raw == "1") "نعم" else "لا"
                            else -> formatExcelNumeric(raw)
                        }
                        if (currentColIdx >= 0) {
                            currentRow[currentColIdx] = value
                        }
                    }
                    "row" -> {
                        if (currentRow.isNotEmpty()) {
                            val maxCol = currentRow.keys.maxOrNull() ?: 0
                            val rowList = (0..maxCol).map { currentRow[it] ?: "" }
                            if (rowList.any { it.isNotBlank() }) {
                                rows.add(rowList)
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun formatExcelNumeric(raw: String): String {
        val d = raw.toDoubleOrNull() ?: return raw
        return ArabicTextUtils.formatStorageNumber(d)
    }

    private fun columnIndexFromRef(ref: String, fallback: Int): Int {
        val letters = ref.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return fallback
        var index = 0
        for (ch in letters) {
            index = index * 26 + (ch - 'A' + 1)
        }
        return index - 1
    }

    private fun localName(tag: String?): String {
        if (tag == null) return ""
        val idx = tag.indexOf(':')
        return if (idx >= 0) tag.substring(idx + 1) else tag
    }
}
