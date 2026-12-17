package com.exceltyper.autotyper.excel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.format.DateTimeFormatter

class CellFormatterTest {
    @Test
    fun numbersAreCleaned() {
        assertEquals("42", CellFormatter.number("42"))
        assertEquals("0.3", CellFormatter.number("0.30000000000000004"))
        assertEquals("0.00001", CellFormatter.number("1E-05"))
        assertEquals("1000", CellFormatter.number("1E+3"))
        assertEquals("abc", CellFormatter.number("abc"))
    }

    @Test
    fun detectsDateFormats() {
        assertTrue(CellFormatter.isDateFormat("yyyy-mm-dd"))
        assertTrue(CellFormatter.isDateFormat("h:mm AM/PM"))
        assertFalse(CellFormatter.isDateFormat("0.00"))
        assertFalse(CellFormatter.isDateFormat("#,##0 \"days\""))
        assertFalse(CellFormatter.isDateFormat("General"))
    }

    @Test
    fun translatesPatterns() {
        assertEquals("yyyy'-'MM'-'dd", CellFormatter.toJavaPattern("yyyy-mm-dd"))
        assertEquals("H':'mm':'ss", CellFormatter.toJavaPattern("h:mm:ss"))
    }

    @Test
    fun formatsSerialDates() {
        val f = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        assertEquals("2023-03-15", CellFormatter.date("45000", f, CellFormatter.EPOCH_1900))
    }
}
