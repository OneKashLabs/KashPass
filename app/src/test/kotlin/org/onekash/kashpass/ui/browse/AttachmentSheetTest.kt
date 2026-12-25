package org.onekash.kashpass.ui.browse

import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.session.SessionHolder
import org.onekash.kashpass.session.Unlocked
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.testing.assertLeftToRight
import org.onekash.kashpass.testing.assertProtected
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.onekash.kashpass.vault.testing.FakeVaultOpener
import org.onekash.kashpass.vault.testing.TestVaults
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The attachment rows and the viewer, driven through the browser's view model. */
@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class AttachmentSheetTest {

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val sessions = SessionHolder()
    private val copies = mutableListOf<String>()
    private var copyWorks = true

    // Whether the next composition starts locked, read once by each composition, and the lock of
    // the current one.
    private var startLocked = false
    private lateinit var locked: MutableState<Boolean>

    // Runs reads at once, or keeps them in [held] while it is not null.
    private var held: MutableList<Runnable>? = null
    private val compute = object : CoroutineDispatcher() {
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            held?.add(block) ?: block.run()
        }
    }
    private val vm = BrowseViewModel(sessions, FakeVaultOpener(), compute = compute) { text -> copyWorks.also { if (it) copies += text } }

    private fun unlock(bytes: ByteArray) {
        val result = runBlocking { TestVaults.unlock(bytes) }
        sessions.set(Unlocked(TestVaults.LOCATION, result.session, result.kdf, result.showWeakWarning))
    }

    private fun show(vararg attachments: Pair<String, ByteArray>): StateRestorationTester {
        unlock(TestVaults.attachmentVault(*attachments))
        val tester = StateRestorationTester(rule)
        tester.setContent {
            KashPassTheme {
                val state by vm.uiState.collectAsState()
                locked = remember { mutableStateOf(startLocked) }
                state?.takeIf { !locked.value }?.let {
                    BrowseScreen(
                        state = it, onQueryChange = {}, onSelectView = {}, onOpenEntry = vm::openEntry, onCloseEntry = vm::closeEntry,
                        onToggleReveal = {}, onCopy = vm::copy, onDismissWeakWarning = {}, onOpenSettings = {}, onSubmitSearch = {},
                        onSearchFocused = vm::consumeSearchFocus, onOpenAttachment = vm::openAttachment,
                        onCloseAttachment = vm::closeAttachment, onCopyAttachment = vm::copyAttachment,
                    )
                }
            }
        }
        rule.onNodeWithText("Files").performClick()
        rule.waitForIdle()
        return tester
    }

    private fun open(name: String) {
        rule.onNodeWithText(name).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private val text get() = rule.onNodeWithTag(ATTACHMENT_TEXT_TAG)
    private val note = "note.txt" to "line one\r\nline two".toByteArray()

    @Test
    fun `a text attachment is a button, and the others say they can't be opened`() {
        show(note, "photo.jpg" to byteArrayOf(0, 1), "big.txt" to ByteArray((1 shl 20) + 1))
        rule.onNodeWithText("note.txt").assertHasClickAction().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithText("photo.jpg").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        rule.onNodeWithText("big.txt").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        rule.onAllNodesWithText("Can't be opened in KashPass").assertCountEquals(1)
        rule.onAllNodesWithText("Too large to open in KashPass").assertCountEquals(1)
    }

    @Test
    fun `until the attachments are read a row shows only its name`() {
        held = mutableListOf()
        show("photo.jpg" to byteArrayOf(0, 1))
        rule.onNodeWithText("photo.jpg").assertExists().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        rule.onNodeWithText("Can't be opened in KashPass").assertDoesNotExist()
    }

    @Test
    fun `the viewer shows the name as a heading and the text, which can't be selected`() {
        show(note)
        open("note.txt")
        rule.onNode(hasText("note.txt") and isHeading()).assertIsDisplayed()
        rule.onNodeWithText("line one\nline two").assertIsDisplayed().performTouchInput { down(center); advanceEventTime(1_000); up() }
        rule.waitForIdle()
        rule.onNodeWithText("line one\nline two").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetSelection))
        rule.onAllNodes(androidx.compose.ui.test.isPopup()).assertCountEquals(0)
    }

    @Test
    fun `Copy copies the file as it is and says so in the viewer, then in the entry once it closes`() {
        show(note)
        open("note.txt")
        rule.onNodeWithContentDescription("Copy note.txt").performClick()
        val copied = "note.txt copied. Clears in 30 s."
        rule.onAllNodesWithText(copied).assertCountEquals(1)
        rule.onNode(hasText(copied) and hasAnyAncestor(hasTestTag(ATTACHMENT_SHEET_TAG))).assertIsDisplayed()
        assertEquals(listOf("line one\r\nline two"), copies)
        rule.runOnIdle { vm.closeAttachment() }
        rule.waitForIdle()
        rule.onAllNodesWithText(copied).assertCountEquals(1)
    }

    @Test
    fun `a copy the system refuses says so`() {
        copyWorks = false
        show(note)
        open("note.txt")
        rule.onNodeWithContentDescription("Copy note.txt").performClick()
        rule.onAllNodesWithText("Couldn't copy note.txt.").assertCountEquals(1)
    }

    @Test
    fun `an empty file says so and has no Copy`() {
        show("empty.txt" to ByteArray(0))
        open("empty.txt")
        rule.onNodeWithText("This file is empty.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Copy empty.txt").assertDoesNotExist()
        text.assertDoesNotExist()
    }

    @Test
    fun `a text too long to copy says so and has no Copy`() {
        show("long.txt" to ByteArray(100_001) { 'a'.code.toByte() })
        open("long.txt")
        rule.onNodeWithText("Too long to copy.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Copy long.txt").assertDoesNotExist()
        text.assertIsDisplayed()
    }

    @Test
    fun `until the text is read only the name shows, and Copy is off`() {
        show(note)
        held = mutableListOf()
        open("note.txt")
        rule.onNode(hasText("note.txt") and isHeading()).assertIsDisplayed()
        rule.onNodeWithContentDescription("Copy note.txt").assertIsNotEnabled()
        rule.onNodeWithText("This file is empty.").assertDoesNotExist()
        text.assertDoesNotExist()
        rule.runOnIdle { held!!.toList().forEach(Runnable::run) }
        rule.waitForIdle()
        text.assertIsDisplayed()
        rule.onNodeWithContentDescription("Copy note.txt").assertIsEnabled()
    }

    @Test
    fun `Back and a swipe down close only the viewer, and a lock closes both sheets`() {
        show(note)
        val closes = listOf<() -> Unit>(
            { androidx.test.espresso.Espresso.pressBack() },
            { rule.onNode(hasText("note.txt") and isHeading()).performTouchInput { swipeDown(startY = centerY, endY = centerY + 1_500f, durationMillis = 100) } },
        )
        for (close in closes) {
            open("note.txt")
            text.assertExists()
            close()
            rule.waitForIdle()
            text.assertDoesNotExist()
            rule.onNodeWithText("Attachments").assertExists()
        }
        open("note.txt")
        rule.runOnIdle { sessions.lock() }
        rule.waitForIdle()
        text.assertDoesNotExist()
        rule.onNodeWithText("Attachments").assertDoesNotExist()
        assertNull(vm.uiState.value)
    }

    private fun lines(changed: String = "") = "log.txt" to List(1_000) { "line $it$changed" }.joinToString("\n").toByteArray()

    @Test
    fun `the blocks show in order, and a reload keeps the scroll position`() {
        show(lines())
        open("log.txt")
        rule.onNode(hasText("line 0\n", substring = true) and hasAnyAncestor(hasTestTag(ATTACHMENT_TEXT_TAG))).assertIsDisplayed()
        text.performScrollToIndex(10)
        val block = hasText("line 500\n", substring = true)
        val before = rule.onNode(block).getUnclippedBoundsInRoot().top
        val again = runBlocking { TestVaults.unlock(TestVaults.attachmentVault(lines(" new"))) }
        held = mutableListOf()
        rule.runOnIdle { assertTrue(sessions.replace(sessions.current.value!!, again.session, again.kdf)) }
        rule.waitForIdle()
        text.assertDoesNotExist()
        while (held!!.isNotEmpty()) {
            rule.runOnIdle { held!!.removeAt(0).run() }
            rule.waitForIdle()
        }
        assertEquals(before, rule.onNode(hasText("line 500 new\n", substring = true)).getUnclippedBoundsInRoot().top)
    }

    @Test
    fun `a rebuilt screen, as after a rotation, shows the same place, and closing forgets it`() {
        show(lines())
        open("log.txt")
        text.performScrollToIndex(10)
        val block = hasText("line 500\n", substring = true)
        val before = rule.onNode(block).getUnclippedBoundsInRoot().top
        rule.runOnIdle { locked.value = true }
        rule.waitForIdle()
        rule.runOnIdle { locked.value = false }
        assertEquals(before, rule.onNode(block).getUnclippedBoundsInRoot().top)
        rule.runOnIdle { vm.closeAttachment() }
        open("log.txt")
        rule.onNode(hasText("line 0\n", substring = true)).assertIsDisplayed()
    }

    @Test
    fun `the viewer's window is secure and marked as sensitive`() {
        show(note)
        val before = WindowInspector.getGlobalWindowViews().toSet()
        open("note.txt")
        val viewer = (WindowInspector.getGlobalWindowViews().toSet() - before).single()
        assertTrue((viewer.layoutParams as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        assertProtected(viewer)
    }

    @Test
    fun `after the app was closed by the system, another file opens at its top`() {
        val tester = show(lines(), "other.txt" to List(1_000) { "other $it" }.joinToString("\n").toByteArray())
        open("log.txt")
        text.performScrollToIndex(10)
        rule.waitForIdle()
        // The saved state comes back with the vault locked and nothing open.
        startLocked = true
        tester.emulateSavedInstanceStateRestore()
        rule.runOnIdle { vm.closeEntry() }
        rule.runOnIdle { locked.value = false }
        rule.onNodeWithText("Files").performClick()
        rule.waitForIdle()
        open("other.txt")
        rule.onNode(hasText("other 0\n", substring = true)).assertIsDisplayed()
    }

    @Test
    fun `a very long name leaves room for the text and Copy`() {
        val name = "long ".repeat(400) + ".txt"
        show(name to "body".toByteArray())
        open(name)
        rule.onNodeWithText("body").assertIsDisplayed()
        rule.onNodeWithContentDescription("Copy $name").assertIsDisplayed()
    }

    @Test
    fun `the text is monospace, so columns line up`() {
        show("table.txt" to "iiii\nWWWW".toByteArray())
        open("table.txt")
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        rule.onNodeWithText("iiii\nWWWW").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(androidx.compose.ui.text.font.FontFamily.Monospace, layouts.single().layoutInput.style.fontFamily)
    }

    @Test
    fun `the viewer shows again above the entry when the screen is rebuilt`() {
        val tester = show(note)
        open("note.txt")
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText("line one\nline two").assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        rule.waitForIdle()
        text.assertDoesNotExist()
        rule.onNodeWithText("Attachments").assertExists()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ar-w411dp-h891dp")
    fun `a line of digits keeps its order on a right-to-left phone`() {
        show("codes.txt" to "1111 2222".toByteArray())
        open("codes.txt")
        rule.assertLeftToRight("1111 2222")
    }
}
