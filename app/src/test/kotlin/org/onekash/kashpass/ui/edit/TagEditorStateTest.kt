package org.onekash.kashpass.ui.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TagEditorStateTest {

    private val open = TagEditorState(applied = listOf("finance"), known = listOf("Finance", "network", "Travel", "Work", "work"), input = "")

    @Test
    fun `an open field lists the vault's other tags, those starting with the text first`() {
        assertEquals(emptyList<String>(), open.copy(input = null).suggestions)
        assertEquals(listOf("network", "Travel", "Work", "work"), open.suggestions)
        assertEquals(listOf("Work", "work", "network"), open.typed("WOR").suggestions)
        assertEquals(emptyList<String>(), open.typed("fin").suggestions)
    }

    @Test
    fun `Create shows only for a tag neither the vault nor the entry has`() {
        assertEquals("new one", open.typed(" new one ").creates)
        for (text in listOf("", "  ", "\u0001", "travel", "FINANCE")) assertNull(text, open.typed(text).creates)
        assertEquals("wor", open.typed("wor").creates)
    }

    @Test
    fun `Done adds the typed tag, in the vault's spelling when it has one, and closes the field`() {
        assertEquals(listOf("finance", "Travel"), open.typed("travel").commit().applied)
        assertEquals("an exact spelling wins", listOf("finance", "work"), open.typed("work").commit().applied)
        assertEquals(listOf("finance", "new"), open.typed(" new\u0001 ").commit().applied)
        for (text in listOf("", " ", "Finance")) assertEquals(listOf("finance"), open.typed(text).commit().applied)
        assertNull(open.typed("x").commit().input)
        assertEquals(open.copy(input = null), open.copy(input = null).commit())
    }

    @Test
    fun `a comma or semicolon adds the text before it and keeps the field open`() {
        val one = open.typed("travel,")
        assertEquals(listOf("finance", "Travel") to "", one.applied to one.input)
        val pasted = open.typed("a; b,,c")
        assertEquals(listOf("finance", "a", "b") to "c", pasted.applied to pasted.input)
        assertEquals("", open.typed(",").input)
    }

    @Test
    fun `cancel drops the typed text, and removing takes off that spelling only`() {
        assertEquals(open.copy(input = null), open.typed("x").cancel())
        assertEquals(listOf("work"), TagEditorState(applied = listOf("Work", "work")).remove("Work").applied)
    }
}
