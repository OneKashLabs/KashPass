package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import org.robolectric.annotation.GraphicsMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.onekash.kashpass.vault.edit.GroupChoice
import org.onekash.kashpass.vault.save.SaveResult
import org.onekash.kashpass.vault.storage.Writability
import org.onekash.kashpass.vault.testing.TestVaults
import kotlinx.coroutines.runBlocking
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.junit.Assert.assertTrue

@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class EntryEditorTest {

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val calls = mutableListOf<String>()
    private val password = TextFieldState("hunter2")
    private val groups = listOf(GroupChoice("root", "Database", 0), GroupChoice("g1", "Email", 1), GroupChoice("g2", "Work / Email", 2))

    private val otpKey = TextFieldState()

    private fun show(state: EditorUiState) {
        rule.setContent {
            KashPassTheme {
                EntryEditor(
                    state = state,
                    password = password,
                    otpKey = otpKey,
                    otpActions = OtpSectionActions(
                        onScan = { calls += "scan" },
                        onChooseImage = { calls += "image" },
                        onEnterKey = { calls += "key" },
                        onSwitch = { calls += "switch:$it" },
                        onUndoRemove = { calls += "undo" },
                    ),
                    passwordActions = PasswordActions(onGenerate = { calls += "generate" }, onToggleShown = { calls += "shown" }, onToggleOptions = { calls += "options" }),
                    onTitle = { calls += "title:$it" },
                    onUserName = {},
                    onUrl = {},
                    onNotes = {},
                    onGroup = { calls += "group:$it" },
                    onSave = { calls += "save" },
                    onClose = { calls += "close" },
                )
            }
        }
    }

    private fun editing(saving: Boolean = false, problem: SaveResult? = null) =
        EditorUiState("id", "Bank", "alice", "https://bank", "notes", null, emptyList(), saving = saving, problem = problem)

    @Test
    fun `an entry without a code shows the switch off and no setup buttons`() {
        show(editing())
        rule.onNodeWithText("Two-step verification (TOTP)").performScrollTo().assertIsOff()
        rule.onNodeWithText("Scan QR code").assertDoesNotExist()
        rule.onNodeWithText("Two-step verification (TOTP)").performClick()
        assertEquals(listOf("switch:true"), calls)
    }

    @Test
    fun `switched on, the section offers scan, image and key with icons`() {
        show(editing().copy(otp = OtpEditorState(setupOpen = true)))
        rule.onNodeWithText("Two-step verification (TOTP)").performScrollTo().assertIsOn()
        rule.onNodeWithText("Scan QR code").performScrollTo().performClick()
        rule.onNodeWithText("Choose image").performScrollTo().performClick()
        rule.onNodeWithText("Enter key").performScrollTo().performClick()
        assertEquals(listOf("scan", "image", "key"), calls)
        rule.onNodeWithText("Remove").assertDoesNotExist()
        rule.onNodeWithTag(OTP_SCAN_ICON_TAG, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(OTP_IMAGE_ICON_TAG, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(OTP_KEY_ICON_TAG, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `an entry with a code shows its settings with Replace, the switch turns it off, then Undo`() {
        var state by mutableStateOf(editing().copy(otp = OtpEditorState(current = OtpSummary(6, 30), hasKeyFields = true)))
        rule.setContent { KashPassTheme { EntryEditor(state, password, otpKey, OtpSectionActions(onEnterKey = { calls += "key" }, onSwitch = { calls += "switch:$it" }, onUndoRemove = { calls += "undo" }), PasswordActions(), {}, {}, {}, {}, {}, { calls += "save" }, {}) } }
        rule.onNodeWithText("Two-step verification (TOTP)").performScrollTo().assertIsOn()
        rule.onNodeWithText("One-time code · 6 digits · every 30 s").performScrollTo().assertExists()
        rule.onNodeWithText("Replace").performClick()
        rule.onNodeWithText("Two-step verification (TOTP)").performClick()
        assertEquals(listOf("key", "switch:false"), calls)
        state = state.copy(otp = state.otp.copy(removed = true))
        rule.onNodeWithText("Two-step verification (TOTP)").assertIsOff()
        rule.onNodeWithText("Removed when you save.").performScrollTo().assertExists()
        rule.onNodeWithText("Undo").performClick()
        assertEquals(listOf("key", "switch:false", "undo"), calls)
        state = state.copy(otp = state.otp.copy(removed = false, keyOpen = true, replaces = listOf("otp")))
        rule.onNodeWithText("Replaces the current key when you save.").performScrollTo().assertExists()
        rule.onNodeWithText("Replaces the 'otp' field. Some other apps use that field instead.").performScrollTo().assertExists()
        rule.onNodeWithText("Save first. Then enter a code from this entry on the site.").performScrollTo().assertExists()
    }

    @Test
    fun `the rows without a box are as high as a field's box`() {
        show(editing())
        for (row in listOf("Generate password", "Two-step verification (TOTP)")) rule.onNodeWithText(row).assertHeightIsAtLeast(56.dp)
    }

    @Test
    fun `a bad period shows under the key with Other settings closed, and Save is off`() {
        show2 { editing().copy(otp = OtpEditorState(setupOpen = true, keyOpen = true, keyValid = true, period = "")) }
        rule.onNodeWithText("Set a period of 1 to 86400 seconds in Other settings.").performScrollTo().assertExists()
        rule.onNodeWithText("every 0 s", substring = true).assertDoesNotExist()
        rule.onNodeWithTag(SAVE_TAG).assertIsNotEnabled()
    }

    @Test
    fun `a link's issuer and account show under the key field`() {
        var state by mutableStateOf(editing().copy(otp = OtpEditorState(setupOpen = true, keyOpen = true, keyValid = true, linkIssuer = "GitHub", linkAccount = "alex@example.com")))
        show2 { state }
        rule.onNodeWithText("For GitHub · alex@example.com").performScrollTo().assertExists()
        state = state.copy(otp = state.otp.copy(linkAccount = null))
        rule.onNodeWithText("For GitHub").performScrollTo().assertExists()
        state = state.copy(otp = state.otp.copy(linkIssuer = null))
        rule.onNodeWithText("For", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the key field shows the settings in use, or what is wrong, and an invalid key disables Save`() {
        var state by mutableStateOf(editing().copy(otp = OtpEditorState(setupOpen = true, keyOpen = true, keyValid = true)))
        show2 { state }
        rule.onNodeWithText("Setup key or link").performScrollTo().assertExists()
        state = state.copy(otp = state.otp.copy(keyValid = false))
        rule.onNodeWithText("On the site's setup page, often under \"Can't scan the code?\"").performScrollTo().assertExists()
        state = state.copy(otp = state.otp.copy(keyValid = true))
        rule.onNodeWithText("Valid key · 6 digits · every 30 s · SHA-1").performScrollTo().assertExists()
        rule.onNodeWithTag(SAVE_TAG).assertIsEnabled()
        state = state.copy(otp = state.otp.copy(keyValid = false, keyProblem = org.onekash.kashpass.vault.otp.OtpInput.Invalid(org.onekash.kashpass.vault.otp.OtpInput.Problem.BAD_CHARACTER, '1', listOf('I', 'L'))))
        rule.onNodeWithText("Setup keys use A to Z and 2 to 7. \"1\" isn't one; did you mean I or L?").performScrollTo().assertExists()
        rule.onNodeWithTag(SAVE_TAG).assertIsNotEnabled()
        state = state.copy(otp = state.otp.copy(keyProblem = org.onekash.kashpass.vault.otp.OtpInput.Invalid(org.onekash.kashpass.vault.otp.OtpInput.Problem.UNSUPPORTED_DIGITS)))
        rule.onNodeWithText("This link uses settings KashPass can't make codes with.").performScrollTo().assertExists()
        state = state.copy(otp = state.otp.copy(keyProblem = null, scanProblem = ScanProblem.CAMERA_OFF))
        rule.onNodeWithText("Camera access is off. Choose an image or enter the key instead.").performScrollTo().assertExists()
    }

    private fun show2(state: () -> EditorUiState) {
        rule.setContent { KashPassTheme { EntryEditor(state(), password, otpKey, OtpSectionActions(), PasswordActions(), {}, {}, {}, {}, {}, { calls += "save" }, {}) } }
    }

    @Test
    fun `the editor shows the five fields with the password masked and a reveal toggle`() {
        show(editing())
        rule.onNodeWithText("Bank").assertExists()
        rule.onNodeWithText("alice").assertExists()
        // The secure field marks itself as a password (masked on screen, never shown to autofill as
        // text).
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)).assertExists()
        rule.onNodeWithContentDescription("Show password").performClick()
        assertEquals(listOf("shown"), calls)
        rule.onNodeWithText("https://bank").performScrollTo().assertExists()
        rule.onNodeWithText("notes").performScrollTo().assertExists()
        rule.onNodeWithText("Edit entry").assertExists()
    }

    @Test
    fun `only the password is masked`() {
        show(editing())
        rule.onNodeWithContentDescription("Show Title").assertDoesNotExist()
        rule.onNodeWithContentDescription("Show Notes").assertDoesNotExist()
        assertEquals(1, rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)).fetchSemanticsNodes().size)
    }

    @Test
    fun `the generator row, Save and Cancel reach their actions`() {
        show(editing())
        rule.onNodeWithText("Generate password").performClick()
        rule.onNodeWithTag(SAVE_TAG).performClick()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("options", "save", "close"), calls)
    }

    @Test
    fun `after a first close with changes Cancel reads Discard and discards on tap`() {
        show(editing().copy(discardConfirm = true))
        rule.onNodeWithText("Cancel").assertDoesNotExist()
        rule.onNodeWithText("Discard?").performClick()
        assertEquals(listOf("close"), calls)
    }

    @Test
    fun `the one-time code switch follows the open generator options and comes before the URL`() {
        show(editing().copy(generator = GeneratorState(open = true)))
        val generate = rule.onNodeWithText("Very strong", substring = true).getUnclippedBoundsInRoot()
        val switch = rule.onNodeWithText("Two-step verification (TOTP)").getUnclippedBoundsInRoot()
        val url = rule.onNodeWithText("URL").getUnclippedBoundsInRoot()
        assertTrue("the switch sits below the generator", generate.bottom <= switch.top)
        assertTrue("the switch sits above the URL", switch.bottom <= url.top)
    }

    @Test
    fun `while saving every control of the form is disabled`() {
        show(editing(saving = true))
        rule.onNodeWithText("Generate password").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Show password").assertIsNotEnabled()
    }

    @Test
    fun `a refusal is explained in place`() {
        val vault = runBlocking { TestVaults.unlock(TestVaults.bytes(aesRounds = 1_000UL)) }.session.opened
        show(editing(problem = SaveResult.NotWritable(vault, Writability.NO_WRITE_GRANT)))
        rule.onNodeWithText("KashPass can only read this file. Choose it again to allow changes.").assertExists()
        rule.onNodeWithTag(SAVE_TAG).assertIsEnabled()
    }

    @Test
    fun `a new entry picks its group from the vault's groups`() {
        show(EditorUiState(null, "", "me", "", "", "g1", groups))
        rule.onNodeWithText("New entry").assertExists()
        rule.onNodeWithText("Email").performClick()
        rule.onNodeWithText("Work / Email").performClick()
        assertEquals(listOf("group:g2"), calls)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp", fontScale = 2.0f)
    fun `at 200 percent font size every field and action can be reached`() {
        show(EditorUiState(null, "T", "U", "https://u", "N", null, groups))
        rule.onNodeWithTag(SAVE_TAG).assertExists()
        for (text in listOf("T", "U", "Generate password", "https://u", "N")) rule.onNodeWithText(text).performScrollTo().assertExists()
    }


    private fun lines(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNode(hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h2000dp", fontScale = 2.0f)
    fun `at 200 percent font size on a narrow screen the code setup's buttons and choices show whole on one line`() {
        var otp by mutableStateOf(OtpEditorState(setupOpen = true))
        show2 { editing().copy(otp = otp) }
        fun assertWhole(vararg texts: String) {
            for (text in texts) lines(text).let { assertEquals(text, listOf(1, false), listOf(it.lineCount, it.isLineEllipsized(0))) }
        }
        assertWhole("Scan QR code", "Choose image", "Enter key")
        otp = OtpEditorState(setupOpen = true, keyOpen = true, settingsOpen = true)
        rule.waitForIdle()
        assertWhole("Choose image", "SHA-1", "SHA-256", "SHA-512", "6", "7", "8")
    }

    // Checks that both labels show whole in buttons of one width, side by side or Choose image
    // above Enter key.
    private fun assertCodeButtons(sideBySide: Boolean) {
        show(editing().copy(otp = OtpEditorState(setupOpen = true)))
        for (text in listOf("Choose image", "Enter key")) assertEquals("$text is cut", false, lines(text).isLineEllipsized(0))
        val image = rule.onNodeWithText("Choose image").getUnclippedBoundsInRoot()
        val key = rule.onNodeWithText("Enter key").getUnclippedBoundsInRoot()
        assertEquals((image.right - image.left).value, (key.right - key.left).value, 1f)
        if (sideBySide) assertEquals(image.top, key.top) else assertTrue("$image $key", key.top >= image.bottom)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h2000dp-xxhdpi")
    fun `Choose image and Enter key share one row at the normal font size`() = assertCodeButtons(sideBySide = true)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h2000dp-xxhdpi", fontScale = 1.15f)
    fun `Choose image is above Enter key when it needs more than half the row`() = assertCodeButtons(sideBySide = false)

    private fun editorInfoOf(view: android.view.View): android.view.inputmethod.EditorInfo {
        val info = android.view.inputmethod.EditorInfo()
        rule.runOnIdle { view.onCreateInputConnection(info) }
        return info
    }

    @Test
    fun `the password and fields the vault protects tell the keyboard not to learn, unmasked`() {
        lateinit var view: android.view.View
        rule.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            KashPassTheme {
                EntryEditor(
                    state = editing().copy(protectedKeys = setOf("Notes")), password = password,
                    onTitle = {}, onUserName = {}, onUrl = {}, onNotes = {}, onGroup = {},
                    onSave = {}, onClose = {},
                )
            }
        }
        val noLearning = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))[0].performScrollTo().performClick()
        assertEquals(noLearning, editorInfoOf(view).imeOptions and noLearning)
        rule.onNodeWithText("notes").performScrollTo().performClick()
        val notes = editorInfoOf(view)
        assertEquals(noLearning, notes.imeOptions and noLearning)
        assertEquals(0, notes.inputType and android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertEquals(1, rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)).fetchSemanticsNodes().size)
        rule.onNodeWithText("Bank").performScrollTo().performClick()
        assertEquals(0, editorInfoOf(view).imeOptions and noLearning)
    }

    @Test
    fun `every editor field opts out of autofill`() {
        var state by mutableStateOf(editing())
        show2 { state }
        fun assertNone(count: Int) = rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).assertCountEquals(count).assertAll(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDataType, androidx.compose.ui.autofill.ContentDataType.None))
        assertNone(5)
        for (open in listOf(editing().copy(groupName = "Travel"), editing().copy(tags = TagEditorState(input = "tr")))) {
            state = open
            rule.waitForIdle()
            assertNone(6)
        }
    }
}
