package org.onekash.kashpass.platform

import org.junit.Assert.assertEquals
import org.junit.Test

class FileNameTest {

    @Test
    fun `characters that show as nothing are left out`() {
        val hidden = listOf(0x0A, 0x7F, 0xAD, 0x034F, 0x115F, 0x180E, 0x200B, 0x202E, 0x2028, 0x2065, 0x3164, 0xFE0F, 0xFFA0, 0xFFF0, 0xE0061, 0xE0100)
        for (c in hidden) assertEquals("%04X".format(c), "Vault.kdbx", shownName("Vau" + String(Character.toChars(c)) + "lt.kdbx"))
    }

    @Test
    fun `each run of spaces shows as one plain space, and none at either end`() {
        for (space in listOf(" ", "   ", "\u00A0", "\u2003", "\u2800", " \u200B\u3000 ")) {
            assertEquals("My vault.kdbx", shownName("${space}My${space}vault.kdbx$space"))
        }
        assertEquals("", shownName(" \u00A0\u2800"))
    }

    @Test
    fun `other names stay as they are`() {
        for (name in listOf("Vault.kdbx", "r\u00E9sum\u00E9 \u4E2D\u6587.kdbx", "\uD83D\uDD11.kdbx", "\u0645\u062E\u0632\u0646.kdbx")) assertEquals(name, shownName(name))
    }

    @Test
    fun `a long name is cut to 255 characters, never inside one`() {
        assertEquals("a".repeat(255), shownName("a".repeat(300)))
        assertEquals("a".repeat(254), shownName("a".repeat(254) + "\uD83D\uDD11"))
    }
}
