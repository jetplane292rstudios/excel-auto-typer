package com.exceltyper.autotyper.excel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ColumnUtilsTest {
    @Test
    fun lettersToIndex() {
        assertEquals(1, ColumnUtils.toIndex("A"))
        assertEquals(2, ColumnUtils.toIndex("b"))
        assertEquals(28, ColumnUtils.toIndex("AB"))
        assertEquals(16384, ColumnUtils.toIndex("XFD"))
    }

    @Test
    fun invalidColumns() {
        assertNull(ColumnUtils.toIndex(""))
        assertNull(ColumnUtils.toIndex("A1"))
        assertNull(ColumnUtils.toIndex("XFE"))
        assertNull(ColumnUtils.toIndex("ABCD"))
    }

    @Test
    fun indexToLetters() {
        assertEquals("A", ColumnUtils.toLetters(1))
        assertEquals("Z", ColumnUtils.toLetters(26))
        assertEquals("AA", ColumnUtils.toLetters(27))
        assertEquals("XFD", ColumnUtils.toLetters(16384))
    }

    @Test
    fun cellReference() {
        assertEquals(2, ColumnUtils.indexFromCellRef("B10"))
        assertEquals(28, ColumnUtils.indexFromCellRef("AB7"))
        assertEquals(0, ColumnUtils.indexFromCellRef("12"))
    }
}
