package org.onekash.kashpass.ui.components

import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.platform.RememberedVault
import org.onekash.kashpass.platform.RemoveResult
import org.onekash.kashpass.testing.FakeVaultFiles
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.testing.assertOpenedWindowProtected
import org.onekash.kashpass.testing.openedWindow
import org.onekash.kashpass.ui.format.BackupFormat
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@Config(qualifiers = "w360dp-h740dp")
@RunWith(RobolectricTestRunner::class)
class VaultSheetTest {

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val files = FakeVaultFiles().apply {
        vault = RememberedVault(A, "personal.kdbx")
        others = listOf(RememberedVault(B, "codes.kdbx"))
    }
    private val saving = MutableStateFlow(false)
    private val sheet by lazy { VaultSheetViewModel(files, saving) }
    private val switched = mutableListOf<String>()
    private val shown = mutableListOf<Boolean>()
    private var another = 0
    private var hosted by mutableStateOf(true)

    private fun show(sessionOnly: Boolean = false) {
        rule.setContent {
            KashPassTheme {
                if (hosted) VaultSheet(sheet, onSwitch = { switched += it }, onOpenAnother = { another++ }, onShown = { shown += it })
            }
        }
        rule.runOnIdle { sheet.open(noneMarked = sessionOnly) }
        rule.waitForIdle()
    }

    private fun three() {
        files.others += RememberedVault(C, "family.kdbx")
    }

    private fun row(name: String) = rule.onNode(hasText(name) and hasClickAction())

    // Swipes the card of [name] toward the start.
    private fun swipe(name: String) {
        row(name).performTouchInput { swipeLeft() }
        rule.waitForIdle()
    }

    // Swipes the card of [name], checks that it moved and taps the button behind it; the question
    // then shows.
    private fun remove(name: String) {
        val left = row(name).onScreen().left
        swipe(name)
        assertTrue("$name moved", row(name).onScreen().left < left)
        rule.onNodeWithText("Remove").performClick()
        rule.waitForIdle()
    }

    // The question's button; the one behind a card has no role.
    private val confirm get() = rule.onNode(hasText("Remove") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))

    private fun swipeDown() {
        rule.onNodeWithText("Switch vault").performTouchInput { swipeDown(startY = centerY, endY = centerY + 1_500f, durationMillis = 100) }
        rule.waitForIdle()
    }

    private val panel get() = rule.onNodeWithTag(VAULT_SHEET_TAG)

    private fun SemanticsNodeInteraction.onScreen(): Rect = fetchSemanticsNode().let { Rect(it.positionOnScreen, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    @Test
    fun `lists every vault with the current one selected, then Open another vault`() {
        show()
        row("personal.kdbx").assertIsSelected()
        rule.onAllNodes(isSelected()).assertCountEquals(1)
        val tops = listOf("personal.kdbx", "codes.kdbx", "Open another vault").map { row(it).onScreen().top }
        assertEquals(tops.sorted(), tops)
        row("Open another vault").performClick()
        rule.waitForIdle()
        assertEquals(1, another)
        panel.assertDoesNotExist()
    }

    @Test
    fun `another vault's row switches once and closes, before the sheet reports that it closed`() {
        show()
        assertEquals(listOf(true), shown)
        row("codes.kdbx").performClick()
        rule.waitForIdle()
        assertEquals(listOf(B), switched)
        panel.assertDoesNotExist()
        assertEquals(listOf(true, false), shown)
    }

    @Test
    fun `the current row, Back, a tap outside and a swipe down only close`() {
        show()
        val closes = listOf(
            { row("personal.kdbx").performClick(); Unit },
            { androidx.test.espresso.Espresso.pressBack() },
            { rule.onNodeWithContentDescription("Close sheet").performClick(); Unit },
            { swipeDown() },
        )
        for (close in closes) {
            rule.runOnIdle { sheet.open() }
            rule.waitForIdle()
            panel.assertExists()
            close()
            rule.waitForIdle()
            panel.assertDoesNotExist()
        }
        assertTrue(switched.isEmpty())
        assertTrue(files.removals.isEmpty())
    }

    @Test
    fun `with a session-only file open no row is selected and the current vault switches`() {
        show(sessionOnly = true)
        rule.onAllNodes(isSelected()).assertCountEquals(0)
        row("personal.kdbx").performClick()
        rule.waitForIdle()
        assertEquals(listOf(A), switched)
    }

    @Test
    fun `the swipe's Remove asks first, Cancel keeps the vault and Remove removes it`() {
        three()
        show()
        remove("codes.kdbx")
        rule.onNodeWithText("Remove codes.kdbx and all its backups from KashPass?").assertIsDisplayed()
        assertTrue(files.removals.isEmpty())
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        row("codes.kdbx").assertExists()
        remove("codes.kdbx")
        confirm.performClick()
        rule.waitForIdle()
        assertEquals(listOf(B), files.removals)
        row("codes.kdbx").assertDoesNotExist()
        row("Open another vault").assertIsEnabled()
    }

    @Test
    fun `an unverified last save changes the question`() {
        files.pendingSaves = setOf(B)
        show()
        remove("codes.kdbx")
        rule.onNodeWithText("The last save to codes.kdbx may not have finished. Remove it and all its backups?").assertIsDisplayed()
    }

    @Test
    fun `every row is off while a removal runs, and a failure shows in the row`() {
        files.removeGate = CompletableDeferred()
        files.removeResult = RemoveResult.Failed
        show()
        remove("codes.kdbx")
        confirm.performClick()
        rule.waitForIdle()
        for (text in listOf("personal.kdbx", "Open another vault", "Cancel", "Remove")) row(text).assertIsNotEnabled()
        files.removeGate!!.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithText("Couldn't remove it. Try again.").assertIsDisplayed()
        confirm.assertIsEnabled()
    }

    @Test
    fun `with three vaults Open another vault is off and says why until one is removed`() {
        three()
        show()
        row("Open another vault").assertIsNotEnabled().assert(hasText("Swipe a vault to remove it first"))
        remove("family.kdbx")
        confirm.performClick()
        rule.waitForIdle()
        row("Open another vault").assertIsEnabled()
        rule.onNodeWithText("Swipe a vault to remove it first").assertDoesNotExist()
    }

    @Test
    fun `leaving the screen and a stop both close the sheet and its question`() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                KashPassTheme { if (hosted) VaultSheet(sheet, {}, {}) }
            }
        }
        rule.runOnIdle { sheet.open(); sheet.ask(B) }
        rule.waitForIdle()
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        rule.waitForIdle()
        assertFalse(sheet.state.value.open)
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        rule.runOnIdle { sheet.open(); sheet.ask(B) }
        rule.waitForIdle()
        assertTrue(sheet.state.value.rows.any { it.question != null })
        hosted = false
        rule.waitForIdle()
        assertFalse(sheet.state.value.open)
        assertTrue(sheet.state.value.rows.all { it.question == null })
        assertTrue(files.removals.isEmpty())
    }

    @Test
    fun `vaults with the same name say when each was last opened`() {
        val time = Instant.ofEpochSecond(1_800_000_000)
        files.vault = RememberedVault(A, "vault.kdbx", openedAt = time)
        files.others = listOf(RememberedVault(B, "Vault.kdbx"))
        show()
        row("vault.kdbx").assert(hasText("Last opened: ${BackupFormat.dateTime(time)}"))
        row("Vault.kdbx").assert(hasText("Last opened: unknown"))
    }

    @Test
    fun `the question about a vault that shares its name says when it was last opened`() {
        val time = Instant.ofEpochSecond(1_800_000_000)
        files.vault = RememberedVault(A, "vault.kdbx")
        files.others = listOf(RememberedVault(B, "vault.kdbx", openedAt = time))
        show()
        rule.onNode(hasText("vault.kdbx") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
            .performCustomAccessibilityActionWithLabel("Remove vault.kdbx")
        rule.onNodeWithText("Remove vault.kdbx and all its backups from KashPass?\nLast opened: ${BackupFormat.dateTime(time)}").assertIsDisplayed()
    }

    @Test
    fun `a removal that waits for a save says so`() {
        saving.value = true
        show()
        remove("codes.kdbx")
        rule.onNodeWithText("Waiting for a save to finish.").assertDoesNotExist()
        confirm.performClick()
        rule.onNodeWithText("Waiting for a save to finish.").assertIsDisplayed()
        saving.value = false
        rule.waitForIdle()
        assertEquals(listOf(B), files.removals)
    }

    private fun lines(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNode(hasText(text), useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `long and right-to-left names take one line, and the question shows the whole name`() {
        val long = "a very long vault file name that can't fit on one line of the sheet.kdbx"
        val rtl = "كلمات المرور الخاصة بالعائلة والعمل والسفر والبنوك.kdbx"
        files.others = listOf(RememberedVault(B, long), RememberedVault(C, rtl))
        show()
        for (name in listOf(long, rtl)) {
            assertEquals(1, lines(name).lineCount)
            assertTrue(name, lines(name).isLineEllipsized(0))
        }
        remove(long)
        rule.waitForIdle()
        val question = lines("Remove $long and all its backups from KashPass?")
        assertTrue(question.lineCount > 1)
        assertFalse(question.hasVisualOverflow)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `at twice the font size every row and button can be reached and is at least 48 dp`() {
        RuntimeEnvironment.setFontScale(2f)
        three()
        show()
        fun assertReachable(node: SemanticsNodeInteraction, what: String) {
            node.performScrollTo().assertIsDisplayed()
            val size = node.fetchSemanticsNode().touchBoundsInRoot
            with(rule.density) {
                assertTrue("$what $size", size.height.toDp() >= 47.5.dp && size.width.toDp() >= 47.5.dp)
            }
        }
        for (name in listOf("personal.kdbx", "codes.kdbx", "family.kdbx", "Open another vault")) assertReachable(row(name), name)
        row("family.kdbx").performScrollTo()
        swipe("family.kdbx")
        val button = rule.onNodeWithText("Remove").onScreen()
        val layouts = mutableListOf<TextLayoutResult>()
        val label = rule.onAllNodes(hasText("Remove") and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes().single { it.positionOnScreen.y >= button.top && it.positionOnScreen.y < button.bottom }
        rule.runOnIdle { label.config[SemanticsActions.GetTextLayoutResult].action!!(layouts) }
        // hasVisualOverflow is also true for a line narrower than the space it was offered.
        val text = layouts.single()
        assertEquals(1, text.lineCount)
        assertTrue("Remove is cut: ${text.size}", text.size.width >= text.multiParagraph.maxIntrinsicWidth && !text.didOverflowHeight)
        assertReachable(rule.onNodeWithText("Remove"), "swiped Remove")
        rule.onNodeWithText("Remove").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Remove family.kdbx and all its backups from KashPass?").assertIsDisplayed()
        assertReachable(rule.onNodeWithText("Cancel"), "Cancel")
        assertReachable(confirm, "Remove")
    }

    @Test
    fun `the sheet's window is secure and only accessibility tools can read it`() {
        show()
        assertTrue((openedWindow().layoutParams as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        assertOpenedWindowProtected()
    }

    @Test
    fun `the sheet has a title, reaches the bottom of the window and is as tall as its content`() {
        show()
        rule.onNode(hasText("Switch vault") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertIsDisplayed()
        val window = openedWindow()
        val content = panel.onScreen()
        with(rule.density) {
            assertTrue("$content of ${window.height}", (window.height - content.bottom).toDp() < 60.dp)
            assertTrue("$content of ${window.height}", content.top > window.height * 0.4f)
        }
    }

    @Test
    fun `the current vault doesn't swipe and has no Remove action`() {
        show()
        swipe("personal.kdbx")
        panel.assertExists()
        rule.onNodeWithText("Remove").assertDoesNotExist()
        assertFalse(row("personal.kdbx").fetchSemanticsNode().config.contains(SemanticsActions.CustomActions))
    }

    @Test
    fun `a sideways swipe on Open another vault is no tap`() {
        show()
        swipe("Open another vault")
        assertEquals(0, another)
        panel.assertExists()
    }

    @Test
    fun `no vault swipes while a removal runs`() {
        three()
        files.removeGate = CompletableDeferred()
        show()
        remove("codes.kdbx")
        confirm.performClick()
        val left = row("family.kdbx").onScreen().left
        swipe("family.kdbx")
        assertEquals(left, row("family.kdbx").onScreen().left)
        files.removeGate!!.complete(Unit)
        rule.waitForIdle()
        assertEquals(listOf(B), files.removals)
    }

    @Test
    fun `TalkBack's Remove action asks the question`() {
        show()
        row("codes.kdbx").performCustomAccessibilityActionWithLabel("Remove codes.kdbx")
        rule.onNodeWithText("Remove codes.kdbx and all its backups from KashPass?").assertIsDisplayed()
        assertTrue(files.removals.isEmpty())
    }

    @Test
    fun `a tap with a card swiped open or a question showing only closes that`() {
        three()
        show()
        swipe("codes.kdbx")
        row("family.kdbx").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Remove").assertDoesNotExist()
        remove("codes.kdbx")
        row("family.kdbx").performClick()
        rule.waitForIdle()
        row("codes.kdbx").assertExists()
        assertTrue(switched.isEmpty())
        panel.assertExists()
        row("family.kdbx").performClick()
        assertEquals(listOf(C), switched)
    }

    @Test
    fun `swiping another card takes the question back`() {
        three()
        show()
        remove("codes.kdbx")
        swipe("family.kdbx")
        rule.onNodeWithText("Remove codes.kdbx and all its backups from KashPass?").assertDoesNotExist()
        assertTrue(files.removals.isEmpty())
    }

    @Test
    fun `a sheet swiped down during a removal lets it finish`() {
        three()
        files.removeGate = CompletableDeferred()
        show()
        remove("codes.kdbx")
        confirm.performClick()
        swipeDown()
        panel.assertDoesNotExist()
        files.removeGate!!.complete(Unit)
        rule.waitForIdle()
        assertEquals(listOf(B), files.removals)
        assertTrue(switched.isEmpty())
    }

    private companion object {
        const val A = "content://a"
        const val B = "content://b"
        const val C = "content://c"
    }
}
