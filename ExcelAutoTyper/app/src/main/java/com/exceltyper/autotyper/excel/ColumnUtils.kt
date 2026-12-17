package com.exceltyper.autotyper.excel

/** Helpers for converting between Excel column letters ("A", "AB") and 1-based indexes. */
object ColumnUtils {
    const val MAX_COLUMNS = 16384 // XFD

    /** "B" -> 2. Returns null when the text is not a valid column (A..XFD). */
    fun toIndex(letters: String): Int? {
        val t = letters.trim().uppercase()
        if (t.isEmpty() || t.length > 3 || !t.all { it in 'A'..'Z' }) return null
        var index = 0
        for (c in t) index = index * 26 + (c - 'A' + 1)
        return index.takeIf { it in 1..MAX_COLUMNS }
    }

    /** 2 -> "B", 28 -> "AB". */
    fun toLetters(index: Int): String {
        require(index >= 1) { "Column index must be >= 1" }
        var n = index
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append('A' + rem)
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    /** "B12" -> 2, "AB7" -> 28. Returns 0 when the reference has no column letters. */
    fun indexFromCellRef(ref: String): Int {
        var index = 0
        for (c in ref) {
            val u = c.uppercaseChar()
            if (u in 'A'..'Z') index = index * 26 + (u - 'A' + 1) else break
        }
        return index
    }
}
