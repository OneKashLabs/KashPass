package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.onekash.kashpass.vault.generate.CharacterSet
import org.onekash.kashpass.vault.generate.GeneratorKind
import org.onekash.kashpass.vault.generate.GeneratorOptions
import org.onekash.kashpass.vault.generate.WordSeparator
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class PasswordSectionTest {

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val calls = mutableListOf<String>()
    private val password = TextFieldState("hunter2")
    private var state by mutableStateOf(GeneratorState())

    // Applies each option change, as the view model does.
    private fun show(initial: GeneratorState = GeneratorState(), enabled: Boolean = true) {
        state = initial
        val actions = PasswordActions(
            onGenerate = { calls += "generate" },
            onToggleShown = { calls += "shown" },
            onToggleOptions = { state = state.copy(open = !state.open) },
            onOptions = { state = state.copy(options = state.options.it()) },
            onCopy = { calls += "copy" },
            onUndo = { calls += "undo" },
        )
        rule.setContent {
            KashPassTheme { Column(Modifier.verticalScroll(rememberScrollState())) { PasswordSection(state, password, enabled, actions) } }
        }
    }

    private fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()

    private fun tapNamed(name: String) = rule.onNodeWithContentDescription(name).performScrollTo().performClick()

    private fun slider(name: String) = rule.onNode(hasContentDescription(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))

    private fun slide(name: String, value: Float) {
        slider(name).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        rule.waitForIdle()
    }

    @Test
    fun `the field's one button generates when empty or the options are open, else shows or hides`() {
        val names = listOf("Generate a password now", "Show password", "Hide password")
        fun only(name: String) = names.forEach { if (it == name) rule.onNodeWithContentDescription(it).assertExists() else rule.onNodeWithContentDescription(it).assertDoesNotExist() }
        show()
        only("Show password")
        tapNamed("Show password")
        state = state.copy(shown = true)
        only("Hide password")
        state = state.copy(open = true)
        only("Generate a password now")
        state = GeneratorState()
        rule.runOnIdle { password.clearText() }
        only("Generate a password now")
        rule.onNodeWithContentDescription("Generate a password now").assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp)
        tapNamed("Generate a password now")
        assertEquals(listOf("shown", "generate"), calls)
    }

    @Test
    fun `the row sums up the options and opens them in place`() {
        show()
        rule.onNodeWithText("20 characters · A–Z a–z 0–9").assertExists()
        rule.onNodeWithText("Avoid look-alikes").assertDoesNotExist()
        rule.onNodeWithText("Generate password").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        rule.onNodeWithText("Generate password").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Closed"))
        tap("Generate password")
        rule.onNodeWithText("Generate password").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Open"))
        rule.onNodeWithText("Avoid look-alikes").assertExists()
        state = state.copy(options = GeneratorOptions(sets = CharacterSet.entries.toSet()))
        rule.onNodeWithText("20 characters · A–Z a–z 0–9 symbols").assertExists()
        state = state.copy(options = GeneratorOptions(GeneratorKind.WORDS, addNumber = true))
        rule.onNodeWithText("5 words · - · capitals · number").assertExists()
        state = state.copy(options = GeneratorOptions(GeneratorKind.WORDS, separator = WordSeparator.SPACE, capitalize = false))
        rule.onNodeWithText("5 words · space").assertExists()
    }

    @Test
    fun `each characters control changes its option`() {
        show(GeneratorState(open = true))
        tapNamed("Longer")
        assertEquals(21, state.options.length)
        tapNamed("Shorter")
        tapNamed("Shorter")
        assertEquals(19, state.options.length)
        slide("Length", 40f)
        assertEquals(40, state.options.length)
        tap("Symbols")
        tap("A–Z")
        assertEquals(setOf(CharacterSet.LOWER, CharacterSet.DIGITS, CharacterSet.SYMBOLS), state.options.sets)
        rule.onNodeWithText("A–Z").assertIsNotSelected()
        rule.onNodeWithText("Symbols").assertIsSelected()
        tap("Avoid look-alikes")
        assertTrue(state.options.avoidLookAlikes)
        state = state.copy(options = GeneratorOptions(length = 8))
        rule.onNodeWithContentDescription("Shorter").assertIsNotEnabled()
        state = state.copy(options = GeneratorOptions(length = 64))
        rule.onNodeWithContentDescription("Longer").assertIsNotEnabled()
    }

    @Test
    fun `each words control changes its option`() {
        show(GeneratorState(open = true))
        tap("Words")
        assertEquals(GeneratorKind.WORDS, state.options.kind)
        tapNamed("More words")
        slide("Number of words", 9f)
        assertEquals(9, state.options.words)
        slide("Number of words", 6f)
        assertEquals(6, state.options.words)
        tapNamed("Underscore")
        assertEquals(WordSeparator.UNDERSCORE, state.options.separator)
        tap("Capitalize")
        tap("Add a number")
        assertEquals(GeneratorOptions(GeneratorKind.WORDS, words = 6, separator = WordSeparator.UNDERSCORE, capitalize = false, addNumber = true), state.options)
        state = state.copy(options = state.options.copy(words = 3))
        rule.onNodeWithContentDescription("Fewer words").assertIsNotEnabled()
        rule.onNodeWithContentDescription("More words").assertIsEnabled()
    }

    @Test
    fun `the strength follows the options`() {
        show(GeneratorState(open = true))
        rule.onNodeWithText("Very strong · about 119 bits").assertExists()
        state = state.copy(options = GeneratorOptions(GeneratorKind.WORDS))
        rule.onNodeWithText("Strong · about 65 bits").assertExists()
        state = state.copy(options = GeneratorOptions(length = 8))
        rule.onNodeWithText("Weak", substring = true).assertExists()
    }

    @Test
    fun `Copy and Undo show only when they apply`() {
        show()
        rule.onNodeWithText("Copy").assertDoesNotExist()
        rule.onNodeWithText("Undo").assertDoesNotExist()
        state = state.copy(canCopy = true)
        rule.onNodeWithText("Undo").assertDoesNotExist()
        tap("Copy")
        state = state.copy(canUndo = true, copyResult = PasswordCopy.COPIED)
        rule.onNodeWithText("Save this entry before you leave KashPass.").assertExists()
        tap("Copied")
        tapNamed("Undo, bring back the old password")
        assertEquals(listOf("copy", "copy", "undo"), calls)
        state = state.copy(copyResult = PasswordCopy.FAILED)
        rule.onNodeWithText("Couldn't copy Password.").assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule.onNodeWithText("Copy").assertExists()
    }

    @Test
    fun `while saving every control is disabled`() {
        for (kind in GeneratorKind.entries) {
            if (kind == GeneratorKind.CHARACTERS) show(GeneratorState(open = true, canCopy = true, canUndo = true), enabled = false)
            state = state.copy(options = GeneratorOptions(kind))
            val controls = rule.onAllNodes(hasClickAction())
            val count = controls.fetchSemanticsNodes().size
            assertTrue("$count controls", count >= 10)
            repeat(count) { controls[it].assertIsNotEnabled() }
            slider(if (kind == GeneratorKind.CHARACTERS) "Length" else "Number of words").assertIsNotEnabled()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp", fontScale = 2.0f)
    fun `at 200 percent font size every control can be reached`() {
        show(GeneratorState(open = true, canCopy = true, canUndo = true))
        for (text in listOf("Copy", "Undo", "Generate password", "Characters", "A–Z", "a–z", "0–9", "Symbols", "Avoid look-alikes")) rule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        reach("Generate a password now", "Shorter", "Longer", "Length")
        tap("Words")
        for (text in listOf("Space", "Capitalize", "Add a number")) rule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        reach("Fewer words", "More words", "Number of words", "Hyphen", "Dot", "Underscore")
    }

    private fun reach(vararg names: String) {
        for (name in names) rule.onNodeWithContentDescription(name).performScrollTo().assertIsDisplayed()
    }
}
