package com.bitdroid.chat

import org.junit.Assert.*
import org.junit.Test

class CalculatorTest {
    @Test fun divisionRegression() {
        assertEquals("100/2 = 50",Calculator.answer("100/2"))
        assertEquals("100/2 = 50",Calculator.answer("what is 100 divided by 2?"))
        assertEquals("100 / 2 = 50",Calculator.answer("100 / 2"))
    }
    @Test fun precedenceAndDecimals() {
        assertEquals("2+3*4 = 14",Calculator.answer("2+3*4"))
        assertEquals("(2+3)*4 = 20",Calculator.answer("(2+3)*4"))
        assertEquals("0.1+0.2 = 0.3",Calculator.answer("0.1+0.2"))
        assertEquals("-2^2 = -4",Calculator.answer("-2^2"))
        assertEquals("2^3^2 = 512",Calculator.answer("2^3^2"))
    }
    @Test fun invalidAndUnsupported() {
        assertTrue(Calculator.answer("100/0")!!.contains("undefined"))
        assertNull(Calculator.answer("what is the meaning of life?"))
        assertNull(Calculator.answer("2+"))
        assertNull(Calculator.answer("2x+3=7"))
    }
}
