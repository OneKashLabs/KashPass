package org.onekash.kashpass.ui.browse

import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.onekash.kashpass.vault.index.MenuItem
import org.onekash.kashpass.vault.index.VaultView
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class ViewsMenuTest {

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private fun group(name: String, depth: Int = 0, count: Int = 1) = MenuItem(VaultView.Group(name, name), name, depth, count)
    private val all = MenuItem(VaultView.All, null, 0, 9)
    private val bin = MenuItem(VaultView.RecycleBin, null, 0, 2)
    private val many = listOf(all) + (1..17).map { group("Group $it") } + bin

    private var open by mutableStateOf(true)
    private val chosen = mutableListOf<VaultView>()

    private fun show(items: List<MenuItem>, selected: VaultView = VaultView.All, room: Dp = 700.dp) = rule.setContent {
        KashPassTheme {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.padding(top = 24.dp).width(300.dp).height(56.dp)) {
                    ViewsMenu(open, items, selected, 300.dp, room, onDismiss = { open = false }) { chosen += it }
                }
            }
        }
    }

    private fun bounds(text: String) = rule.onNode(hasText(text), useUnmergedTree = true).getUnclippedBoundsInRoot()
    private val menu get() = rule.onNodeWithTag(VIEWS_MENU_TAG)

    @Test
    fun `items read their name, count and whether they are selected, in order`() {
        show(listOf(all, MenuItem(VaultView.OneTimeCodes, null, 0, 1), MenuItem(VaultView.Expired, null, 0, 3), group("Mail"), bin), VaultView.Expired)
        val names = listOf("All entries", "One-time codes", "Expired", "Mail", "Recycle bin")
        val tops = names.map { bounds(it).top }
        assertEquals(tops.sorted(), tops)
        rule.onAllNodes(isSelected()).assertCountEquals(1)
        rule.onNode(hasText("Expired") and hasContentDescription("3 entries")).assertIsSelected()
        rule.onNode(hasText("One-time codes") and hasContentDescription("1 entry") and isSelectable()).performClick()
        assertEquals(listOf<VaultView>(VaultView.OneTimeCodes), chosen)
    }

    @Test
    fun `subgroups are indented up to three levels, and a group without own entries is only a label`() {
        show(listOf(all, MenuItem(null, "Work", 0, 0), group("One", 1), group("Two", 2), group("Three", 3), group("Four", 4)))
        val lefts = listOf("Work", "One", "Two", "Three", "Four").map { bounds(it).left.value }
        for ((i, step) in listOf(16f, 16f, 16f, 0f).withIndex()) assertEquals("level ${i + 1}", step, lefts[i + 1] - lefts[i], 1.5f)
        assertEquals("names line up with the views", bounds("All entries").left.value, lefts[0], 1.5f)
        rule.onNodeWithText("Work")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
    }

    // A popup takes its font scale from the device's configuration, not from an override around it.
    private fun assertCut(selected: VaultView, fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        show(many, selected, room = 500.dp)
        val box = menu.getUnclippedBoundsInRoot()
        assertTrue("$box", box.bottom - box.top <= 500.dp)
        val rows = rule.onAllNodes(isSelectable()).fetchSemanticsNodes()
            .map { with(rule.density) { Pair(it.positionInRoot.y.toDp(), it.size.height.toDp()) } }
        val last = rows.single { (top, height) -> top < box.bottom && top + height > box.bottom }
        assertEquals("the last row is cut in the middle", 0.5f, (box.bottom - last.first) / last.second, 0.05f)
        val text = rule.onNode(hasText("Group 9"), useUnmergedTree = true).fetchSemanticsNode().size.height
        with(rule.density) { assertTrue("a name fits its row", text.toDp() <= last.second) }
        assertEquals(fontScale > 1.3f, last.second > 56.5.dp)
        rule.onNode(isSelected()).assertIsDisplayed()
    }

    private val ninth = VaultView.Group("Group 9", "Group 9")

    @Test
    fun `a menu that doesn't fit ends in the middle of a row`() = assertCut(VaultView.All, 1f)

    @Test
    fun `a menu opened at a group further down ends in the middle of a row`() = assertCut(ninth, 1f)

    @Test
    fun `at twice the font size rows grow and the menu ends in the middle of one`() = assertCut(VaultView.All, 2f)

    @Test
    fun `at twice the font size a menu opened further down ends in the middle of a row`() = assertCut(ninth, 2f)

    @Test
    fun `a menu that fits is not cut`() {
        show(listOf(all, group("Mail"), bin))
        val box = menu.getUnclippedBoundsInRoot()
        assertTrue(bounds("Recycle bin").bottom < box.bottom)
        assertTrue(box.bottom - box.top < 196.dp)
    }

    // At this density the rows, padding and lines each round up.
    @Test
    @Config(qualifiers = "w411dp-h891dp-420dpi")
    fun `a menu that fits doesn't scroll`() {
        show(listOf(all, group("Mail"), bin))
        val range = menu.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals(0f, range.maxValue())
    }

    @Test
    fun `the last rows open scrolled to the end`() {
        show(many, VaultView.RecycleBin, room = 300.dp)
        rule.onNode(isSelected()).assertIsDisplayed()
        assertTrue(bounds("Recycle bin").bottom < menu.getUnclippedBoundsInRoot().bottom)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a long name is cut before its count, which stays whole`() {
        show(listOf(all, group("A very long group name that can't fit on one line of the menu", 3, 1234)))
        val count = rule.onNode(hasText("1234"), useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("$count ${menu.getUnclippedBoundsInRoot()}", count.right <= menu.getUnclippedBoundsInRoot().right)
        assertTrue("$count", count.right - count.left > 20.dp)
    }

    @Test
    fun `Back closes the menu and chooses nothing`() {
        show(many)
        androidx.test.espresso.Espresso.pressBack()
        rule.waitForIdle()
        menu.assertDoesNotExist()
        assertEquals(false, open)
        assertTrue(chosen.isEmpty())
    }

    @Test
    fun `a tap outside closes the menu and chooses nothing`() {
        show(listOf(all, group("Mail")))
        // The popup's window gets a touch outside it as ACTION_OUTSIDE.
        rule.runOnUiThread {
            val popup = WindowInspector.getGlobalWindowViews().single { (it.layoutParams as WindowManager.LayoutParams).type != WindowManager.LayoutParams.TYPE_BASE_APPLICATION }
            popup.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_OUTSIDE, 0f, 0f, 0))
        }
        rule.waitForIdle()
        menu.assertDoesNotExist()
        assertTrue(chosen.isEmpty())
    }

    @Test
    fun `the menu's window is secure`() {
        show(many)
        rule.waitForIdle()
        val windows = WindowInspector.getGlobalWindowViews().map { it.layoutParams as WindowManager.LayoutParams }
        val popup = windows.single { it.type != WindowManager.LayoutParams.TYPE_BASE_APPLICATION }
        assertTrue(popup.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    private fun state(menu: List<MenuItem>) = BrowseUiState(
        menu = menu, selectedView = VaultView.All, query = "", searching = false, letterHeaders = false, groupInRows = true,
        rows = listOf(org.onekash.kashpass.vault.index.EntryRow("1", "Entry", "user", null, false)),
        vaultEmpty = false, weakKdf = null, openEntry = null, revealed = emptySet(),
    )

    private fun assertBelowTitle() {
        rule.setContent { KashPassTheme { BrowseTopRow(state(many), {}, {}, {}) } }
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        rule.waitForIdle()
        // The menu is in its own window: compare positions on the screen.
        val title = rule.onNode(hasStateDescription("Expanded")).fetchSemanticsNode()
        val box = menu.fetchSemanticsNode()
        val titleBottom = title.positionOnScreen.y + title.size.height
        assertTrue("${box.positionOnScreen.y} is above $titleBottom", box.positionOnScreen.y >= titleBottom - 1)
        with(rule.density) { assertEquals("under the start of the title", 12f, (box.positionOnScreen.x - title.positionOnScreen.x).toDp().value, 1f) }
    }

    @Test
    fun `a long menu starts below the title`() = assertBelowTitle()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun `a long menu starts below the title in landscape`() = assertBelowTitle()

    @Test
    fun `the menu starts at the title's start in a window whose visible part is narrower, and mirrors`() {
        // 400 wide with a navigation bar of 48 at the left, which the visible size leaves out.
        val title = IntRect(48, 24, 352, 80)
        val menu = IntSize(328, 500)
        val position = { direction: LayoutDirection -> BelowTitle(12, 6).calculatePosition(title, IntSize(352, 800), direction, menu) }
        assertEquals(IntOffset(60, 86), position(LayoutDirection.Ltr))
        assertEquals(IntOffset(352 - 12 - 328, 86), position(LayoutDirection.Rtl))
    }

    private fun openFromTitle(menu: List<MenuItem> = many) {
        rule.setContent { KashPassTheme { BrowseTopRow(state(menu), {}, {}, {}) } }
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        rule.waitForIdle()
    }

    private fun assertWidth(expected: Dp) {
        openFromTitle()
        val box = menu.getUnclippedBoundsInRoot()
        assertEquals(expected.value, (box.right - box.left).value, 1f)
        val count = rule.onNode(hasText("9"), useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals("the count is at the end of its row", 20f, (box.right - count.right).value, 8f)
    }

    @Test
    fun `the menu leaves 12 dp at both sides of a phone`() = assertWidth(387.dp)

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun `the menu is at most 480 dp wide`() = assertWidth(480.dp)

    @Test
    fun `rows are 56 dp high with 16 sp text, labels included`() {
        openFromTitle(listOf(all, MenuItem(null, "Work", 0, 0), group("One", 1)))
        val row = rule.onAllNodes(isSelectable())[0].getUnclippedBoundsInRoot()
        assertEquals(56f, (row.bottom - row.top).value, 0.5f)
        for (name in listOf("One", "Work")) {
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNode(hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals(name, 16.sp, layouts.single().layoutInput.style.fontSize)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the menu is one solid panel with a line between its sections`() {
        var panel = Color.Unspecified
        rule.setContent {
            KashPassTheme {
                panel = MaterialTheme.colorScheme.surfaceContainerHigh
                BrowseTopRow(state(listOf(all, MenuItem(null, "Work", 0, 0), group("One", 1), bin)), {}, {}, {})
            }
        }
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        rule.waitForIdle()
        val pixels = menu.captureToImage().toPixelMap()
        // Between names and counts: rows, labels and the space around the lines.
        val x = pixels.width * 3 / 4
        val box = menu.getUnclippedBoundsInRoot()
        fun y(text: String) = with(rule.density) { (bounds(text).let { (it.top + it.bottom) / 2 } - box.top).roundToPx() }
        for (name in listOf("Work", "One", "Recycle bin")) {
            assertEquals(name, panel, pixels[x, y(name)])
            assertEquals("margin beside $name", panel, pixels[2, y(name)])
        }
        fun others(from: String, to: String) = (y(from)..y(to)).count { pixels[x, it] != panel }
        assertEquals("no line inside a section", 0, others("Work", "One"))
        assertEquals("a line of 1 dp between sections", with(rule.density) { 1.dp.roundToPx() }, others("One", "Recycle bin"))
    }

    @Test
    fun `the title is a button that says its view, count and state`() {
        rule.setContent { KashPassTheme { BrowseTopRow(state(many), {}, {}, {}) } }
        rule.onNode(hasText("All entries") and hasContentDescription("1 entry") and hasStateDescription("Collapsed"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        rule.onNode(hasStateDescription("Expanded")).assertExists()
    }

    private val gear get() = rule.onNodeWithContentDescription("Settings")

    private fun entries(count: Int) = List(count) { org.onekash.kashpass.vault.index.EntryRow("$it", "Entry", "user", null, false) }

    @Test
    fun `a tap beside the gear opens neither the menu nor Settings`() {
        var settings = 0
        var menus = 0
        rule.setContent { KashPassTheme { BrowseTopRow(state(many), {}, { menus++ }, { settings++ }) } }
        val button = gear.getUnclippedBoundsInRoot()
        // The button is 40 dp wide with 8 dp around its icon; its touch area is 4 dp wider on each
        // side.
        assertEquals("the icon ends 16 dp from the side", 16f, 411f - (button.right.value - 8f), 0.5f)
        for (left in listOf(6.dp, 10.dp, 60.dp)) {
            rule.onRoot().performTouchInput { click(Offset((button.left - left).toPx(), ((button.top + button.bottom) / 2).toPx())) }
        }
        rule.waitForIdle()
        assertEquals("menu", 0, menus)
        assertEquals("settings", 0, settings)
        gear.performClick()
        assertEquals(1, settings)
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        assertEquals(1, menus)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the number of matches is beside Results`() {
        val results = state(many).copy(query = "e", searching = true, rows = entries(3))
        rule.setContent { KashPassTheme { BrowseTopRow(results, {}, {}, {}) } }
        assertEquals(8f, (bounds("3").left - bounds("Results").right).value, 1f)
    }

    @Test
    fun `the menu starts 12 dp from the title's start in a right-to-left layout`() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                KashPassTheme { BrowseTopRow(state(many), {}, {}, {}) }
            }
        }
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        rule.waitForIdle()
        val title = rule.onNode(hasStateDescription("Expanded")).fetchSemanticsNode()
        val box = menu.fetchSemanticsNode()
        val inset = title.positionOnScreen.x + title.size.width - box.positionOnScreen.x - box.size.width
        with(rule.density) { assertEquals(12f, inset.toDp().value, 1f) }
    }

    private fun assertCountBesideLongName(fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        val name = "A very long group name that can't fit on one line above the list"
        val long = state(many).copy(selectedView = VaultView.Group(name, name), rows = entries(1234))
        rule.setContent { KashPassTheme { BrowseTopRow(long, {}, {}, {}) } }
        val title = rule.onNode(hasStateDescription("Collapsed")).getUnclippedBoundsInRoot()
        val count = bounds("1234")
        assertTrue("$count is whole in $title", count.right <= title.right && count.right - count.left > 24.dp * fontScale)
        assertTrue("$title ends 8 dp before the gear's touch area", gear.getUnclippedBoundsInRoot().left - 4.dp - title.right >= 7.5.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a long name is cut before its count and the gear`() = assertCountBesideLongName(1f)

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a long name is cut before its count and the gear at twice the font size`() = assertCountBesideLongName(2f)
}
