package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.testing.assertWhole
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.onekash.kashpass.vault.otp.OtpInput
import org.onekash.kashpass.vault.save.SaveResult
import org.onekash.kashpass.vault.storage.Writability
import org.onekash.kashpass.vault.testing.TestVaults
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Checks the editor's Cancel, title, two Saves and refusal, with and without the keyboard. */
@Config(qualifiers = "w411dp-h700dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class EditorBarsTest {

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val calls = mutableListOf<String>()
    private var state by mutableStateOf(EditorUiState("id", "Bank", "alice", "https://bank", "notes", null, emptyList()))
    private var keyboard by mutableStateOf(0)

    // Shows the editor under a 24 dp status bar and over a 24 dp navigation bar.
    private fun show(fontScale: Float = 1f) {
        rule.setContent {
            val density = LocalDensity.current
            val px = { dp: Int -> with(density) { dp.dp.roundToPx() } }
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, px(24), 0, px(24)))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px(keyboard)))
                .setVisible(WindowInsetsCompat.Type.ime(), keyboard > 0)
                .build()
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets) then DeviceConfigurationOverride.FontScale(fontScale)) {
                KashPassTheme {
                    EntryEditor(
                        state = state,
                        password = TextFieldState("hunter2"),
                        onTitle = {}, onUserName = {}, onUrl = {}, onNotes = {}, onGroup = {},
                        onSave = { calls += "save" },
                        onClose = { calls += "close" },
                    )
                }
            }
        }
    }

    private fun keyboard(height: Int) {
        keyboard = height
        rule.waitForIdle()
    }

    private fun bounds(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot()
    private val root get() = bounds(rule.onAllNodes(isRoot())[0])
    private val top get() = rule.onNodeWithTag(SAVE_TAG)
    private val bottom get() = rule.onNodeWithTag(SAVE_BOTTOM_TAG)
    private val form get() = rule.onNodeWithTag(EDITOR_FORM_TAG)
    private val title get() = rule.onNodeWithText("Edit entry")
    private val refusal get() = rule.onNodeWithText(REFUSAL)

    private fun refuse() {
        val vault = runBlocking { TestVaults.unlock(TestVaults.bytes(aesRounds = 1_000UL)) }.session.opened
        state = state.copy(problem = SaveResult.NotWritable(vault, Writability.NO_WRITE_GRANT))
    }

    @Test
    fun `Cancel, the title and Save are on top, and a second Save at the bottom`() {
        show()
        title.assert(isHeading())
        assertEquals((root.width / 2).value, ((bounds(title).left + bounds(title).right) / 2).value, 1f)
        top.performClick()
        bottom.performClick()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("save", "save", "close"), calls)
        // An X would be named by a description.
        rule.onNodeWithContentDescription("Cancel").assertDoesNotExist()
        assertEquals(FontWeight.Bold, styleOf("Edit entry").fontWeight)
        assertEquals(16.sp, styleOf("Cancel").fontSize)
    }

    @Test
    fun `the bottom Save is slim, spans the screen and clears the navigation bar`() {
        show()
        assertEquals(40f, bounds(bottom).height.value, 1f)
        assertEquals(48f, with(rule.density) { bottom.fetchSemanticsNode().touchBoundsInRoot.height.toDp().value }, 1f)
        assertEquals((root.width - 32.dp).value, bounds(bottom).width.value, 1f)
        // Above the navigation bar: the touch area, 4 dp on each side of it and a 1 dp line.
        assertEquals((root.bottom - 24.dp - 8.dp).value, bounds(bottom).bottom.value, 1f)
        assertEquals((root.bottom - 24.dp - 57.dp).value, bounds(form).bottom.value, 1f)
    }

    @Test
    fun `an invalid one-time code key or period disables both Saves`() {
        show()
        top.assertIsEnabled()
        bottom.assertIsEnabled()
        val valid = OtpEditorState(setupOpen = true, keyOpen = true, keyValid = true)
        val badKey = valid.copy(keyValid = false, keyProblem = OtpInput.Invalid(OtpInput.Problem.UNSUPPORTED_DIGITS))
        for (otp in listOf(badKey, valid.copy(period = ""))) {
            state = state.copy(otp = valid)
            top.assertIsEnabled()
            bottom.assertIsEnabled()
            state = state.copy(otp = otp)
            top.assertIsNotEnabled()
            bottom.assertIsNotEnabled()
        }
    }

    @Test
    fun `a missing title disables both Saves and the field says so until there is one`() {
        state = state.copy(entryId = null, title = "")
        show()
        top.assertIsNotEnabled()
        bottom.assertIsNotEnabled()
        rule.onNodeWithText("Add a title to save").assertIsDisplayed()
        state = state.copy(title = "Bank")
        top.assertIsEnabled()
        bottom.assertIsEnabled()
        rule.onNodeWithText("Add a title to save").assertDoesNotExist()
        state = state.copy(entryId = "id", title = "", openedUntitled = true)
        top.assertIsEnabled()
        rule.onNodeWithText("Add a title to save").assertDoesNotExist()
    }

    @Test
    fun `the hint for a missing title is in the box, which keeps its height, and Title joins it on focus`() {
        show()
        val height = bounds(rule.onNodeWithText("Bank")).height
        state = state.copy(entryId = null, title = "")
        rule.waitForIdle()
        val field = rule.onNode(hasText("Add a title to save") and hasSetTextAction())
        assertEquals(height.value, bounds(field).height.value, 0.5f)
        rule.onNodeWithText("Title").assertDoesNotExist()
        field.performClick()
        rule.waitForIdle()
        field.assertIsFocused().assert(hasText("Title")).assert(hasText("Add a title to save"))
        assertEquals(height.value, bounds(field).height.value, 0.5f)
        rule.assertWhole("Add a title to save")
        // Spaces hide what is inside an empty box, so the hint takes the label's place again.
        state = state.copy(title = "  ")
        rule.onNode(hasText("Add a title to save") and hasSetTextAction()).assertIsFocused()
        rule.onNodeWithText("Title").assertDoesNotExist()
    }

    @Test
    fun `a title cleared while typing shows the hint, and an entry that was untitled shows none`() {
        show()
        rule.onNodeWithText("Bank").performClick()
        state = state.copy(title = "")
        rule.waitForIdle()
        rule.onNode(isFocused()).assert(hasText("Title")).assert(hasText("Add a title to save"))
        state = state.copy(openedUntitled = true)
        rule.waitForIdle()
        rule.onNode(isFocused()).assert(hasText("Title"))
        rule.onNodeWithText("Add a title to save").assertDoesNotExist()
    }

    @Test
    fun `the keyboard hides the bottom Save and the form ends at its top edge`() {
        show()
        keyboard(300)
        bottom.assertDoesNotExist()
        top.assertIsDisplayed()
        assertEquals((root.bottom - 300.dp).value, bounds(form).bottom.value, 1f)
        keyboard(0)
        bottom.assertIsDisplayed()
    }

    @Test
    fun `while saving the top Save spins at its width and is read out, and the bottom one says Saving`() {
        show()
        val width = bounds(top).width
        state = state.copy(saving = true)
        rule.waitForIdle()
        assertEquals(width.value, bounds(top).width.value, 0.5f)
        top.assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Saving…")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        bottom.assertIsNotEnabled().assert(hasText("Saving…")).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        assertEquals(2, rule.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate), useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithText("Cancel").assertIsNotEnabled()
        state = state.copy(discardConfirm = true)
        rule.onNodeWithText("Discard?").assertIsNotEnabled()
    }

    @Test
    fun `a refusal stays above the form while the form scrolls`() {
        refuse()
        show()
        val before = bounds(refusal)
        assertTrue(before.bottom <= bounds(form).top)
        val field = bounds(rule.onNodeWithText("Title")).top
        rule.onNodeWithText("Add tag").performScrollTo()
        assertTrue("the form scrolled", bounds(rule.onNodeWithText("Title")).top < field)
        assertEquals(before, bounds(refusal))
    }

    @Test
    fun `with the keyboard open a refusal is part of the form, and the field being edited keeps the focus`() {
        refuse()
        show()
        rule.onNodeWithText("alice").performClick()
        keyboard(300)
        rule.onNode(hasText(REFUSAL) and hasAnyAncestor(hasTestTag(EDITOR_FORM_TAG))).assertExists()
        rule.onNodeWithText("alice").assertIsFocused()
        keyboard(0)
        assertTrue(bounds(refusal).bottom <= bounds(form).top)
        rule.onNodeWithText("alice").assertIsFocused()
    }

    @Test
    fun `Save takes the focus from the field, which closes the keyboard`() {
        show()
        rule.onNodeWithText("alice").performClick().assertIsFocused()
        top.performClick()
        rule.onNodeWithText("alice").assertIsNotFocused()
    }

    @Test
    @Config(qualifiers = "w360dp-h700dp")
    fun `at 200 percent text on a narrow screen the buttons are whole and the title gives way`() {
        show(fontScale = 2f)
        rule.assertWhole("Cancel")
        for (tag in listOf(SAVE_TAG, SAVE_BOTTOM_TAG)) assertSaveWhole(tag)
        title.assertIsDisplayed()
        state = state.copy(discardConfirm = true)
        rule.waitForIdle()
        rule.assertWhole("Discard?")
        assertSaveWhole(SAVE_TAG)
        title.assertIsNotDisplayed()
        state = state.copy(title = "")
        rule.waitForIdle()
        rule.assertWhole("Add a title to save")
        rule.onNode(hasText("Add a title to save") and hasSetTextAction()).performClick()
        rule.waitForIdle()
        rule.assertWhole("Add a title to save")
    }

    @Test
    fun `at the normal text size the title shows beside Discard`() {
        state = state.copy(discardConfirm = true)
        show()
        title.assertIsDisplayed()
        rule.assertWhole("Edit entry")
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land")
    fun `in landscape at 200 percent text a refusal shows whole, and typing gets all the height left`() {
        refuse()
        show(fontScale = 2f)
        rule.assertWhole(REFUSAL)
        assertTrue(bounds(refusal).bottom <= bounds(form).top)
        assertTrue(bounds(form).height >= 56.dp)
        val barBottom = bounds(refusal).top
        for (height in listOf(190, 240)) {
            keyboard(height)
            assertEquals((root.bottom - height.dp).value, bounds(form).bottom.value, 1f)
            assertTrue(bounds(form).top <= barBottom)
            refusal.performScrollTo().assertIsDisplayed()
        }
        // Taller than the space under the top bar.
        keyboard(300)
        top.assertIsDisplayed()
    }

    private fun assertSaveWhole(tag: String) = rule.assertWhole("Save in $tag", hasText("Save") and hasAnyAncestor(hasTestTag(tag)))

    private fun styleOf(text: String): TextStyle {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().layoutInput.style
    }

    private companion object {
        const val REFUSAL = "KashPass can only read this file. Choose it again to allow changes."
    }
}
