package org.onekash.kashpass.ui.browse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.onekash.kashpass.vault.otp.OtpInput

class CodeClockTest {

    private val spec = (OtpInput.parse("JBSWY3DPEHPK3PXP") as OtpInput.Valid).setup.spec()

    // A period start: 1_766_000_010 is a multiple of 30.
    private val start = 1_766_000_010_000L

    @Test
    fun `at the start of a period the whole period is left`() {
        val s = CodeClock.state(spec, start)
        assertEquals(30L, s.secondsLeft)
        assertEquals(CodeStage.NORMAL, s.stage)
        assertEquals(spec.code(1_766_000_010), s.code)
        assertEquals(spec.code(1_766_000_040), s.next)
    }

    @Test
    fun `the stage turns soon at 10 seconds left and urgent at 5`() {
        assertEquals(CodeStage.NORMAL, CodeClock.state(spec, start + 19_999).stage)
        assertEquals(11L, CodeClock.state(spec, start + 19_999).secondsLeft)
        assertEquals(CodeStage.SOON, CodeClock.state(spec, start + 20_000).stage)
        assertEquals(CodeStage.SOON, CodeClock.state(spec, start + 24_999).stage)
        assertEquals(CodeStage.URGENT, CodeClock.state(spec, start + 25_000).stage)
        assertEquals(1L, CodeClock.state(spec, start + 29_999).secondsLeft)
    }

    @Test
    fun `the code changes at the boundary and the next code becomes the current one`() {
        val last = CodeClock.state(spec, start + 29_999)
        val first = CodeClock.state(spec, start + 30_000)
        assertNotEquals(last.code, first.code)
        assertEquals(last.next, first.code)
        assertEquals(30L, first.secondsLeft)
    }

    @Test
    fun `codes are grouped for reading and spaced for screen readers`() {
        assertEquals("12 345", CodeClock.grouped("12345"))
        assertEquals("123 456", CodeClock.grouped("123456"))
        assertEquals("123 4567", CodeClock.grouped("1234567"))
        assertEquals("1234 5678", CodeClock.grouped("12345678"))
        assertEquals("1234", CodeClock.grouped("1234"))
        assertEquals("4 8 2 9 1 3", CodeClock.spoken("482913"))
    }

    @Test
    fun `a hidden code keeps its grouping with every digit masked`() {
        assertEquals("••• •••", CodeClock.masked("123456"))
        assertEquals("•••• ••••", CodeClock.masked("12345678"))
    }

    @Test
    fun `the row shows dots until revealed`() {
        assertEquals("••• •••", CodeClock.display("123456", revealed = false))
        assertEquals("123 456", CodeClock.display("123456", revealed = true))
    }

    @Test
    fun `the tick waits until the next whole second`() {
        assertEquals(1000L, CodeClock.untilNextSecond(start))
        assertEquals(1L, CodeClock.untilNextSecond(start + 999))
    }
}
