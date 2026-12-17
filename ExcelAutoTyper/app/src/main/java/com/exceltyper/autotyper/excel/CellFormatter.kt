package com.exceltyper.autotyper.excel

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor

/** Converts raw XLSX cell values into the text a user would see in Excel. */
object CellFormatter {

    val EPOCH_1900: LocalDate = LocalDate.of(1899, 12, 30)
    val EPOCH_1904: LocalDate = LocalDate.of(1904, 1, 1)

    /** "42" -> "42", "0.30000000000000004" -> "0.3", "1E-05" -> "0.00001". */
    fun number(raw: String): String {
        val t = raw.trim()
        return try {
            BigDecimal(t).round(MathContext(15)).stripTrailingZeros().toPlainString()
        } catch (e: NumberFormatException) {
            t
        }
    }

    /** Formats an Excel serial date/time using [formatter]. */
    fun date(raw: String, formatter: DateTimeFormatter, epoch: LocalDate): String {
        val serial = raw.trim().toDoubleOrNull()
        if (serial == null || serial.isNaN() || serial.isInfinite() || serial < 0) return number(raw)
        val wholeDays = floor(serial)
        var days = wholeDays.toLong()
        if (epoch == EPOCH_1900 && serial < 60) days += 1 // Excel's fictitious 1900-02-29
        val seconds = Math.round((serial - wholeDays) * 86400.0)
        val dateTime = epoch.atStartOfDay().plusDays(days).plusSeconds(seconds)
        return try {
            formatter.format(dateTime)
        } catch (e: Exception) {
            number(raw)
        }
    }

    private val BUILTIN_DATE_CODES = mapOf(
        14 to "m/d/yyyy", 15 to "d-mmm-yy", 16 to "d-mmm", 17 to "mmm-yy",
        18 to "h:mm AM/PM", 19 to "h:mm:ss AM/PM", 20 to "h:mm", 21 to "h:mm:ss",
        22 to "m/d/yyyy h:mm", 45 to "mm:ss", 46 to "h:mm:ss", 47 to "mm:ss"
    )

    fun builtinDateCode(id: Int): String? =
        BUILTIN_DATE_CODES[id] ?: if (id in 27..36 || id in 50..58) "yyyy-mm-dd" else null

    /** True when an Excel number-format code describes a date and/or time. */
    fun isDateFormat(code: String): Boolean =
        stripLiterals(code).lowercase().any { it in "ymdhs" }

    fun formatterFor(code: String): DateTimeFormatter =
        try {
            DateTimeFormatter.ofPattern(toJavaPattern(code), Locale.getDefault())
        } catch (e: IllegalArgumentException) {
            DateTimeFormatter.ISO_LOCAL_DATE
        }

    /** Translates an Excel date/time format code to a java.time pattern (first section only). */
    fun toJavaPattern(code: String): String {
        val hasAmPm = Regex("AM/PM|A/P", RegexOption.IGNORE_CASE).containsMatchIn(stripLiterals(code))
        val out = StringBuilder()
        val lit = StringBuilder()

        fun flush() {
            if (lit.isNotEmpty()) {
                out.append('\'').append(lit.toString().replace("'", "''")).append('\'')
                lit.setLength(0)
            }
        }

        var lastUnit = ' '
        var i = 0
        loop@ while (i < code.length) {
            val c = code[i]
            when {
                c == ';' -> break@loop
                c == '"' -> {
                    val end = code.indexOf('"', i + 1).let { if (it < 0) code.length else it }
                    lit.append(code, i + 1, end)
                    i = end + 1
                }
                c == '\\' -> {
                    if (i + 1 < code.length) lit.append(code[i + 1])
                    i += 2
                }
                c == '_' || c == '*' -> i += 2
                c == '[' -> {
                    val end = code.indexOf(']', i)
                    i = if (end < 0) code.length else end + 1
                }
                c.isLetter() -> {
                    if (code.regionMatches(i, "AM/PM", 0, 5, ignoreCase = true)) {
                        flush(); out.append('a'); i += 5
                        continue@loop
                    }
                    if (code.regionMatches(i, "A/P", 0, 3, ignoreCase = true)) {
                        flush(); out.append('a'); i += 3
                        continue@loop
                    }
                    val lc = c.lowercaseChar()
                    var j = i
                    while (j < code.length && code[j].lowercaseChar() == lc) j++
                    val n = j - i
                    when (lc) {
                        'y' -> { flush(); out.append(if (n >= 3) "yyyy" else "yy") }
                        'd' -> {
                            flush()
                            out.append(
                                when (n) { 1 -> "d"; 2 -> "dd"; 3 -> "EEE"; else -> "EEEE" }
                            )
                        }
                        'h' -> {
                            flush()
                            out.append(
                                if (hasAmPm) (if (n >= 2) "hh" else "h") else (if (n >= 2) "HH" else "H")
                            )
                            lastUnit = 'h'
                        }
                        's' -> {
                            flush(); out.append(if (n >= 2) "ss" else "s"); lastUnit = 's'
                        }
                        'm' -> {
                            flush()
                            if (lastUnit == 'h' || nextUnitIsSeconds(code, j)) {
                                out.append(if (n >= 2) "mm" else "m")
                                lastUnit = 'm'
                            } else {
                                out.append(
                                    when (n) { 1 -> "M"; 2 -> "MM"; 3 -> "MMM"; else -> "MMMM" }
                                )
                            }
                        }
                        else -> lit.append(code, i, j)
                    }
                    i = j
                }
                else -> {
                    lit.append(c)
                    i++
                }
            }
        }
        flush()
        return out.toString()
    }

    private fun nextUnitIsSeconds(code: String, from: Int): Boolean {
        var k = from
        while (k < code.length) {
            if (code[k].isLetter()) return code[k].lowercaseChar() == 's'
            k++
        }
        return false
    }

    /** Removes quoted text, escapes, [bracketed] sections and padding markers. */
    private fun stripLiterals(code: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < code.length) {
            val c = code[i]
            when (c) {
                '"' -> {
                    i++
                    while (i < code.length && code[i] != '"') i++
                }
                '\\', '_', '*' -> i++
                '[' -> while (i < code.length && code[i] != ']') i++
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }
}
