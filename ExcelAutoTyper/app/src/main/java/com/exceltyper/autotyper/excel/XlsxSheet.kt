package com.exceltyper.autotyper.excel

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Thrown when the selected file is not a readable .xlsx workbook. */
class UnsupportedFileException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A lightweight, streaming reader for the first visible worksheet of an .xlsx file.
 *
 * Rows are parsed on demand with a pull parser, so memory use stays small even for very large
 * sheets. Reading rows in increasing order (the normal typing flow) is O(n) overall; asking for an
 * earlier row transparently restarts the stream.
 *
 * Empty cells are omitted from the returned maps. Keys are 1-based column indexes.
 */
class XlsxSheet private constructor(
    private val zip: ZipFile,
    private val sheetEntryName: String,
    private val sharedStrings: List<String>,
    private val dateFormatters: List<DateTimeFormatter?>,
    private val epoch: LocalDate,
    /** Last row according to the sheet's <dimension> tag, if present. Only a hint. */
    val rowCountHint: Int?
) : Closeable {

    private class ParsedRow(val number: Int, val cells: Map<Int, String>)

    private var stream: InputStream? = null
    private var parser: XmlPullParser? = null
    private var pending: ParsedRow? = null
    private var exhausted = false
    private var runningRow = 0
    private var lastRequested = 0
    private var lastResult: Map<Int, String>? = null

    /**
     * Returns the non-empty cells of [rowNumber] (1-based), an empty map for a blank row inside the
     * sheet, or null when the sheet ends before that row.
     */
    @Synchronized
    fun readRow(rowNumber: Int): Map<Int, String>? {
        require(rowNumber >= 1) { "Row must be >= 1" }
        if (rowNumber == lastRequested) return lastResult
        if (parser == null || rowNumber < lastRequested) openStream()
        val result = seek(rowNumber)
        lastRequested = rowNumber
        lastResult = result
        return result
    }

    @Synchronized
    override fun close() {
        closeStream()
        try {
            zip.close()
        } catch (ignored: IOException) {
        }
    }

    // ------------------------------------------------------------------ streaming

    private fun openStream() {
        closeStream()
        val entry = zip.getEntry(sheetEntryName)
            ?: throw UnsupportedFileException("Worksheet data is missing from the workbook.")
        val input = BufferedInputStream(zip.getInputStream(entry), 64 * 1024)
        stream = input
        parser = newParser(input)
        pending = null
        exhausted = false
        runningRow = 0
        lastRequested = 0
        lastResult = null
    }

    private fun closeStream() {
        try {
            stream?.close()
        } catch (ignored: IOException) {
        }
        stream = null
        parser = null
    }

    private fun seek(target: Int): Map<Int, String>? {
        while (true) {
            val row = pending ?: (if (exhausted) null else readNextRow())
            if (row == null) {
                exhausted = true
                return null
            }
            if (row.number < target) {
                pending = null
                continue
            }
            if (row.number == target) {
                pending = null
                return row.cells
            }
            pending = row // a later row exists, so `target` is a blank row inside the sheet
            return emptyMap()
        }
    }

    private fun readNextRow(): ParsedRow? {
        val p = parser ?: return null
        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) return null
            if (ev == XmlPullParser.START_TAG && p.name == "row") break
        }
        val number = p.getAttributeValue(null, "r")?.toIntOrNull() ?: (runningRow + 1)
        runningRow = number
        val cells = HashMap<Int, String>()
        var nextCol = 1
        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) break
            if (ev == XmlPullParser.END_TAG && p.name == "row") break
            if (ev == XmlPullParser.START_TAG && p.name == "c") {
                val (col, text) = readCell(p, nextCol)
                nextCol = col + 1
                if (text.isNotEmpty()) cells[col] = text
            }
        }
        return ParsedRow(number, cells)
    }

    private fun readCell(p: XmlPullParser, defaultCol: Int): Pair<Int, String> {
        val ref = p.getAttributeValue(null, "r")
        val col = ref?.let { ColumnUtils.indexFromCellRef(it) }?.takeIf { it > 0 } ?: defaultCol
        val type = p.getAttributeValue(null, "t")
        val style = p.getAttributeValue(null, "s")?.toIntOrNull()
        var value: String? = null
        var inlineText: StringBuilder? = null

        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) break
            if (ev == XmlPullParser.END_TAG && p.name == "c") break
            if (ev != XmlPullParser.START_TAG) continue
            when (p.name) {
                "v" -> value = p.nextText()
                "is" -> inlineText = StringBuilder()
                "rPh" -> skipSubtree(p)
                "t" -> inlineText?.append(p.nextText())
            }
        }

        val text = when (type) {
            "s" -> value?.trim()?.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: ""
            "inlineStr" -> inlineText?.toString() ?: value ?: ""
            "str", "e", "d" -> value ?: ""
            "b" -> when (value?.trim()) {
                "1" -> "TRUE"
                "0" -> "FALSE"
                else -> ""
            }
            else -> {
                val raw = value
                if (raw.isNullOrBlank()) {
                    ""
                } else {
                    val formatter = style?.let { dateFormatters.getOrNull(it) }
                    if (formatter != null) CellFormatter.date(raw, formatter, epoch) else CellFormatter.number(raw)
                }
            }
        }
        return col to text
    }

    // ------------------------------------------------------------------ opening

    companion object {
        private const val WORKBOOK = "xl/workbook.xml"
        private const val WORKBOOK_RELS = "xl/_rels/workbook.xml.rels"
        private const val SHARED_STRINGS = "xl/sharedStrings.xml"
        private const val STYLES = "xl/styles.xml"

        /** Opens and validates [file]. Throws [UnsupportedFileException] if it is not a valid .xlsx. */
        fun open(file: File): XlsxSheet {
            val zip = try {
                ZipFile(file)
            } catch (e: ZipException) {
                throw UnsupportedFileException(
                    "The file is not a valid .xlsx workbook (old .xls and encrypted files are not supported).", e
                )
            }
            try {
                val workbookEntry = zip.getEntry(WORKBOOK)
                    ?: throw UnsupportedFileException("The file is not an Excel .xlsx workbook.")
                val workbook = parseWorkbook(zip, workbookEntry)
                val rels = parseRelationships(zip)
                val target = rels[workbook.sheetRelId]
                    ?: throw UnsupportedFileException("The workbook contains no worksheet.")
                val sheetPath = if (target.startsWith("/")) target.removePrefix("/") else "xl/$target"
                val sheetEntry = zip.getEntry(sheetPath)
                    ?: throw UnsupportedFileException("The first worksheet could not be found in the file.")

                val epoch = if (workbook.date1904) CellFormatter.EPOCH_1904 else CellFormatter.EPOCH_1900
                return XlsxSheet(
                    zip = zip,
                    sheetEntryName = sheetPath,
                    sharedStrings = parseSharedStrings(zip),
                    dateFormatters = parseStyles(zip),
                    epoch = epoch,
                    rowCountHint = readDimensionRows(zip, sheetEntry)
                )
            } catch (e: UnsupportedFileException) {
                zip.close()
                throw e
            } catch (e: Exception) {
                zip.close()
                throw UnsupportedFileException("The workbook could not be read: ${e.message ?: "corrupt file"}", e)
            }
        }

        private class WorkbookInfo(val sheetRelId: String, val date1904: Boolean)

        private fun newParser(input: InputStream): XmlPullParser =
            XmlPullParserFactory.newInstance().newPullParser().apply { setInput(input, null) }

        private fun XmlPullParser.attributeEndingWith(name: String): String? {
            for (i in 0 until attributeCount) {
                val n = getAttributeName(i)
                if (n == name || n.endsWith(":$name")) return getAttributeValue(i)
            }
            return null
        }

        private fun skipSubtree(p: XmlPullParser) {
            var depth = 1
            while (depth > 0) {
                when (p.next()) {
                    XmlPullParser.START_TAG -> depth++
                    XmlPullParser.END_TAG -> depth--
                    XmlPullParser.END_DOCUMENT -> return
                }
            }
        }

        private fun parseWorkbook(zip: ZipFile, entry: java.util.zip.ZipEntry): WorkbookInfo {
            var visible: String? = null
            var first: String? = null
            var date1904 = false
            zip.getInputStream(entry).use { input ->
                val p = newParser(input)
                while (true) {
                    val ev = p.next()
                    if (ev == XmlPullParser.END_DOCUMENT) break
                    if (ev != XmlPullParser.START_TAG) continue
                    when (p.name) {
                        "workbookPr" -> {
                            val v = p.getAttributeValue(null, "date1904")
                            date1904 = v == "1" || v.equals("true", ignoreCase = true)
                        }
                        "sheet" -> {
                            val id = p.attributeEndingWith("id")
                            val state = p.getAttributeValue(null, "state")
                            if (first == null) first = id
                            if (visible == null && state != "hidden" && state != "veryHidden") visible = id
                        }
                    }
                }
            }
            val id = visible ?: first ?: throw UnsupportedFileException("The workbook contains no worksheet.")
            return WorkbookInfo(id, date1904)
        }

        private fun parseRelationships(zip: ZipFile): Map<String, String> {
            val entry = zip.getEntry(WORKBOOK_RELS) ?: return emptyMap()
            val map = HashMap<String, String>()
            zip.getInputStream(entry).use { input ->
                val p = newParser(input)
                while (true) {
                    val ev = p.next()
                    if (ev == XmlPullParser.END_DOCUMENT) break
                    if (ev == XmlPullParser.START_TAG && p.name == "Relationship") {
                        val id = p.getAttributeValue(null, "Id")
                        val target = p.getAttributeValue(null, "Target")
                        if (id != null && target != null) map[id] = target
                    }
                }
            }
            return map
        }

        private fun parseSharedStrings(zip: ZipFile): List<String> {
            val entry = zip.getEntry(SHARED_STRINGS) ?: return emptyList()
            val list = ArrayList<String>()
            zip.getInputStream(entry).use { input ->
                val p = newParser(input)
                var current: StringBuilder? = null
                while (true) {
                    val ev = p.next()
                    if (ev == XmlPullParser.END_DOCUMENT) break
                    if (ev == XmlPullParser.START_TAG) {
                        when (p.name) {
                            "si" -> current = StringBuilder()
                            "rPh" -> skipSubtree(p)
                            "t" -> current?.append(p.nextText())
                        }
                    } else if (ev == XmlPullParser.END_TAG && p.name == "si") {
                        list.add(current?.toString() ?: "")
                        current = null
                    }
                }
            }
            return list
        }

        /** Returns, per cell-format index (`s` attribute), a formatter for date/time styles or null. */
        private fun parseStyles(zip: ZipFile): List<DateTimeFormatter?> {
            val entry = zip.getEntry(STYLES) ?: return emptyList()
            val custom = HashMap<Int, String>()
            val xfNumFmtIds = ArrayList<Int>()
            zip.getInputStream(entry).use { input ->
                val p = newParser(input)
                var inCellXfs = false
                while (true) {
                    val ev = p.next()
                    if (ev == XmlPullParser.END_DOCUMENT) break
                    if (ev == XmlPullParser.START_TAG) {
                        when (p.name) {
                            "numFmt" -> {
                                val id = p.getAttributeValue(null, "numFmtId")?.toIntOrNull()
                                val code = p.getAttributeValue(null, "formatCode")
                                if (id != null && code != null) custom[id] = code
                            }
                            "cellXfs" -> inCellXfs = true
                            "xf" -> if (inCellXfs) {
                                xfNumFmtIds.add(p.getAttributeValue(null, "numFmtId")?.toIntOrNull() ?: 0)
                            }
                        }
                    } else if (ev == XmlPullParser.END_TAG && p.name == "cellXfs") {
                        inCellXfs = false
                    }
                }
            }
            return xfNumFmtIds.map { id ->
                val code = custom[id] ?: CellFormatter.builtinDateCode(id)
                if (code != null && CellFormatter.isDateFormat(code)) CellFormatter.formatterFor(code) else null
            }
        }

        private fun readDimensionRows(zip: ZipFile, entry: java.util.zip.ZipEntry): Int? {
            var result: Int? = null
            zip.getInputStream(entry).use { input ->
                val p = newParser(input)
                var ev = p.next()
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG) {
                        if (p.name == "dimension") {
                            val ref = p.getAttributeValue(null, "ref")
                            result = ref?.substringAfter(':')
                                ?.dropWhile { !it.isDigit() }
                                ?.takeWhile { it.isDigit() }
                                ?.toIntOrNull()
                            break
                        }
                        if (p.name == "sheetData") break
                    }
                    ev = p.next()
                }
            }
            return result
        }
    }
}
