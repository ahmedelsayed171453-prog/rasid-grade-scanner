package com.rasid.gradescanner.data

import kotlin.math.abs
import kotlin.math.roundToInt

object ArabicTextUtils {

    private val arabicIndicToWestern = mapOf(
        '٠' to '0', '١' to '1', '٢' to '2', '٣' to '3', '٤' to '4',
        '٥' to '5', '٦' to '6', '٧' to '7', '٨' to '8', '٩' to '9',
        '۰' to '0', '۱' to '1', '۲' to '2', '۳' to '3', '۴' to '4',
        '۵' to '5', '۶' to '6', '۷' to '7', '۸' to '8', '۹' to '9',
        '٫' to '.', '٬' to ','
    )

    private val westernToArabicIndic = mapOf(
        '0' to '٠', '1' to '١', '2' to '٢', '3' to '٣', '4' to '٤',
        '5' to '٥', '6' to '٦', '7' to '٧', '8' to '٨', '9' to '٩',
        '.' to '٫'
    )

    private val diacriticsRegex = Regex("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED\\u0640]")
    private val multiSpaceRegex = Regex("\\s+")
    private val numberRegex = Regex("-?\\d+(?:\\.\\d+)?")

    /** Converts Arabic-Indic and Persian digits to standard Western digits. */
    fun toWesternDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(arabicIndicToWestern[ch] ?: ch)
        }
        return sb.toString()
    }

    /** Formats a number optionally using Arabic-Indic digits. */
    fun formatNumber(value: Double, useArabicIndic: Boolean = false): String {
        if (value.isNaN() || value.isInfinite()) return "—"
        val roundedInt = value.roundToInt()
        val raw = if (abs(value - roundedInt) < 1e-6) {
            roundedInt.toString()
        } else {
            val formatted = String.format(java.util.Locale.US, "%.2f", value)
            formatted.trimEnd('0').trimEnd('.')
        }
        return if (useArabicIndic) {
            buildString {
                for (ch in raw) append(westernToArabicIndic[ch] ?: ch)
            }
        } else {
            raw
        }
    }

    /** Formats numeric storage value cleanly using Western digits for consistent parsing. */
    fun formatStorageNumber(value: Double): String = formatNumber(value, useArabicIndic = false)

    /** Parses a numeric cell or command token accepting Arabic digits and decimal marks. */
    fun parseDouble(raw: String): Double? {
        val cleaned = toWesternDigits(raw.trim())
            .replace("،", ",")
            .replace("%", "")
            .replace("درجة", "")
            .replace("درجات", "")
            .replace("درجه", "")
            .trim()
        if (cleaned.isEmpty()) return null
        val normalizedDecimal = if (cleaned.contains(",") && !cleaned.contains(".")) {
            cleaned.replace(",", ".")
        } else {
            cleaned.replace(",", "")
        }
        return normalizedDecimal.toDoubleOrNull()
    }

    /** Extracts all floating-point numbers from text after converting Arabic digits. */
    fun extractNumbers(text: String): List<Double> {
        val western = toWesternDigits(text)
            .replace(",", ".")
        return numberRegex.findAll(western).mapNotNull { it.value.toDoubleOrNull() }.toList()
    }

    /** Normalizes Arabic text for robust fuzzy matching across spelling variations. */
    fun normalizeArabic(input: String): String {
        var s = toWesternDigits(input.trim().lowercase())
        s = diacriticsRegex.replace(s, "")
        s = s.replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ٱ', 'ا')
            .replace('ة', 'ه')
            .replace('ى', 'ي')
            .replace('ؤ', 'و')
            .replace('ئ', 'ي')
            .replace('ـ', ' ')
        s = s.replace(Regex("[\\p{Punct}،؟؛:!\"'«»()\\[\\]{}]"), " ")
        s = multiSpaceRegex.replace(s, " ").trim()
        return s
    }

    /** Strips leading definite article "ال" for flexible column/keyword comparison. */
    fun stripAl(word: String): String {
        return if (word.length > 3 && word.startsWith("ال")) word.substring(2) else word
    }

    /** Token-level fuzzy similarity score in [0.0, 1.0]. */
    fun similarityScore(queryRaw: String, targetRaw: String): Double {
        val q = normalizeArabic(queryRaw)
        val t = normalizeArabic(targetRaw)
        if (q.isEmpty() || t.isEmpty()) return 0.0
        if (q == t) return 1.0
        if (t.contains(q) && q.length >= 2) return 0.88 + 0.1 * (q.length.toDouble() / t.length)
        if (q.contains(t) && t.length >= 2) return 0.85

        val qTokens = q.split(" ").map { stripAl(it) }.filter { it.length >= 2 }.toSet()
        val tTokens = t.split(" ").map { stripAl(it) }.filter { it.length >= 2 }.toSet()
        if (qTokens.isEmpty() || tTokens.isEmpty()) return 0.0

        val exactOverlap = qTokens.intersect(tTokens).size
        if (exactOverlap > 0) {
            return (0.55 * exactOverlap / tTokens.size) + (0.4 * exactOverlap / qTokens.size)
        }

        // Prefix/substring partial match fallback for Egyptian spelling differences
        var partial = 0.0
        for (qt in qTokens) {
            for (tt in tTokens) {
                if (qt.length >= 3 && tt.length >= 3 && (tt.startsWith(qt) || qt.startsWith(tt))) {
                    partial += 0.6
                    break
                }
            }
        }
        return (partial / maxOf(qTokens.size, tTokens.size)).coerceAtMost(0.75)
    }

    fun containsArabic(text: String): Boolean {
        return text.any { it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' }
    }
}
