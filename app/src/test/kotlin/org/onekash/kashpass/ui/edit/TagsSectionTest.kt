package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.testing.assertWhole
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class TagsSectionTest {

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private var state by mutableStateOf(TagEditorState(applied = listOf("finance"), known = listOf("finance", "home", "travel", "work")))
    private var enabled by mutableStateOf(true)

    private fun show() = rule.setContent {
        KashPassTheme { Column { TagsSection(state, enabled, { state = state.it() }) } }
    }

    private val field get() = rule.onNode(hasSetTextAction())

    @Test
    fun `tags come last in the editor, below the notes`() {
        val editor = EditorUiState("id", "Bank", "alice", "u", "n", null, emptyList(), tags = state)
        rule.setContent { KashPassTheme { EntryEditor(editor, TextFieldState(), TextFieldState(), OtpSectionActions(), PasswordActions(), {}, {}, {}, {}, {}, {}, {}) } }
        rule.onNodeWithText("Add tag").performScrollTo()
        assertTrue(rule.onNodeWithText("Tags").getUnclippedBoundsInRoot().top >= rule.onNodeWithText("Notes").getUnclippedBoundsInRoot().bottom)
    }

    @Test
    @Config(qualifiers = "w411dp-h480dp")
    fun `on a short screen Add tag scrolls its list and the Create row into view`() {
        var editor by mutableStateOf(EditorUiState("id", "Bank", "alice", "u", "n", null, emptyList(), tags = TagEditorState(known = (1..30).map { "tag %02d".format(it) })))
        rule.setContent {
            KashPassTheme {
                EntryEditor(
                    editor, TextFieldState(), TextFieldState(), OtpSectionActions(), PasswordActions(), {}, {}, {}, {}, {}, {}, {},
                    onTags = { editor = editor.copy(tags = editor.tags.it()) },
                )
            }
        }
        rule.onNodeWithText("Add tag").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_LIST_TAG).assertIsDisplayed()
        editor = editor.copy(tags = editor.tags.typed("tag"))
        rule.waitForIdle()
        val screen = rule.onRoot().getUnclippedBoundsInRoot()
        assertTrue(rule.onNodeWithText("Create \"tag\"").getUnclippedBoundsInRoot().bottom <= screen.bottom)
    }

    @Test
    fun `a tap on a chip removes its tag, and its label says so`() {
        show()
        rule.onNodeWithContentDescription("Remove tag finance").performClick()
        assertEquals(emptyList<String>(), state.applied)
    }

    @Test
    fun `Add tag opens a focused field over the vault's other tags, and a tap adds one`() {
        show()
        rule.onNodeWithText("Add tag").performClick()
        field.assertIsFocused()
        rule.onNodeWithText("Create", substring = true).assertDoesNotExist()
        rule.onNodeWithText("home").assertExists()
        field.performTextInput("tr")
        rule.onNodeWithText("home").assertDoesNotExist()
        rule.onNodeWithText("travel").performClick()
        assertEquals(TagEditorState(listOf("finance", "travel"), state.known), state)
        rule.onNodeWithText("Add tag").assertExists()
    }

    @Test
    fun `a new tag comes from the Create row or Done, and a comma keeps the field open`() {
        show()
        rule.onNodeWithText("Add tag").performClick()
        field.performTextInput("bank")
        rule.onNodeWithText("Create \"bank\"").performClick()
        rule.onNodeWithText("Add tag").performClick()
        field.performTextInput("one,")
        field.assertIsFocused()
        field.performTextInput("Work")
        rule.onNodeWithText("Create", substring = true).assertDoesNotExist()
        field.performImeAction()
        assertEquals(listOf("finance", "bank", "one", "work"), state.applied)
    }

    @Test
    fun `Cancel closes the field without its text`() {
        state = state.open().typed("half")
        show()
        rule.onNodeWithContentDescription("Cancel").performClick()
        assertEquals(listOf("finance") to null, state.applied to state.input)
    }

    @Test
    fun `a long list shows three and a half rows and scrolls, with Create below it`() {
        state = TagEditorState(known = (1..30).map { "tag %02d".format(it) }, input = "tag")
        show()
        val list = rule.onNodeWithTag(TAG_LIST_TAG).getUnclippedBoundsInRoot()
        assertEquals(168f, (list.bottom - list.top).value, 1f)
        assertTrue(rule.onNodeWithText("Create \"tag\"").getUnclippedBoundsInRoot().top >= list.bottom)
    }

    @Test
    fun `a running save disables the chips, the field and the rows`() {
        enabled = false
        show()
        rule.onNodeWithContentDescription("Remove tag finance").assertIsNotEnabled()
        rule.onNodeWithText("Add tag").assertIsNotEnabled()
        state = state.open().typed("w")
        rule.waitForIdle()
        rule.onNodeWithText("Tag").assertIsNotEnabled()
        for (row in listOf("work", "Create \"w\"")) rule.onNodeWithText(row).assertIsNotEnabled()
        rule.onNodeWithContentDescription("Cancel").assertIsNotEnabled()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h2000dp", fontScale = 2.0f)
    fun `at 200 percent font size on a narrow screen the texts show whole`() {
        val long = "a tag with a long name that needs more than one line"
        state = TagEditorState(applied = listOf(long), known = listOf("$long too"))
        show()
        rule.assertWhole("Tags", long, "Add tag")
        state = state.open().typed("a tag with")
        rule.waitForIdle()
        rule.assertWhole("$long too", "Create \"a tag with\"")
    }
}
