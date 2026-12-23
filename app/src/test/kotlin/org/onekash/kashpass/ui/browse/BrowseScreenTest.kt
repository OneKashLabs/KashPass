package org.onekash.kashpass.ui.browse

import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.test.hasContentDescription
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.onekash.kashpass.ui.components.KASH_ASPECT_RATIO
import org.onekash.kashpass.ui.components.KASH_TAG
import org.onekash.kashpass.vault.doc.ReadOnlyReason
import org.junit.Assert.assertNull
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertAll
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.platform.ClipboardDeadlineStore
import org.onekash.kashpass.platform.SensitiveClipboard
import org.onekash.kashpass.session.SessionHolder
import org.onekash.kashpass.session.Unlocked
import org.onekash.kashpass.testing.RecordingAlarm
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.ui.browse.INITIAL_TAG
import org.onekash.kashpass.ui.browse.LIST_TAG
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.onekash.kashpass.vault.header.Argon2Variant
import org.onekash.kashpass.vault.header.KdfSettings
import org.onekash.kashpass.vault.index.MenuItem
import org.onekash.kashpass.vault.index.VaultView
import org.onekash.kashpass.vault.testing.FakeVaultOpener
import org.onekash.kashpass.vault.testing.TestVaults
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.assertIsNotEnabled

// A phone-sized screen, so every row and sheet field is laid out.
@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class BrowseScreenTest {

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clipboardManager = context.getSystemService(ClipboardManager::class.java)
    private val sessions = SessionHolder()
    private val opener = FakeVaultOpener()
    private val clipboard = SensitiveClipboard(
        clipboard = clipboardManager,
        deadlines = ClipboardDeadlineStore(context),
        alarm = RecordingAlarm(),
        scope = CoroutineScope(Dispatchers.Unconfined),
        isForeground = { true },
    )
    private var locks = 0

    private lateinit var vm: BrowseViewModel

    private fun show(bytes: ByteArray = browser, copy: (String) -> Boolean = clipboard::copy, bytesAfterEnd: Boolean = false) {
        val result = runBlocking { TestVaults.unlock(bytes) }
        sessions.set(Unlocked(TestVaults.LOCATION, result.session, result.kdf, result.showWeakWarning, bytesAfterEnd = bytesAfterEnd))
        vm = BrowseViewModel(sessions, opener, copyToClipboard = copy)
        rule.setContent {
            KashPassTheme {
                val state by vm.uiState.collectAsState()
                state?.let {
                    BrowseScreen(
                        state = it,
                        onQueryChange = vm::setQuery,
                        onSelectView = vm::selectView,
                        onOpenEntry = vm::openEntry,
                        onCloseEntry = vm::closeEntry,
                        onToggleReveal = vm::toggleReveal,
                        onCopy = vm::copy,
                        onDismissWeakWarning = vm::dismissWeakWarning,
                        onDismissBytesAfterEnd = vm::dismissBytesAfterEnd,
                        onOpenSettings = { locks++ },
                        onSubmitSearch = vm::openSingleResult,
                        onSearchFocused = vm::consumeSearchFocus,
                    )
                }
            }
        }
    }

    private fun search(text: String) = field.performTextInput(text)

    private fun title(name: String) = rule.onNode(hasText(name) and hasStateDescription("Collapsed"))

    private fun choose(view: String) {
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        rule.onNode(hasText(view) and isSelectable()).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun `data after the end of the file shows a dismissible row`() {
        show(bytesAfterEnd = true)
        rule.onNodeWithText("This file has extra data after its end; saving removes it").assertExists()
        rule.onAllNodesWithText("Dismiss").onLast().performClick()
        rule.onNodeWithText("This file has extra data after its end; saving removes it").assertDoesNotExist()
    }

    @Test
    fun `rows show title, user name and group, untitled entries read (untitled), under All entries`() {
        show()
        rule.onNodeWithText("Example Mail").assertExists()
        rule.onNodeWithText("alice · Email").assertExists()
        rule.onNodeWithText("admin").assertExists()
        rule.onNodeWithText("(untitled)").assertExists()
        rule.onNodeWithText("nobody · Banking").assertExists()
        title("All entries").assertExists()
        rule.onNodeWithText("Old Bank").assertDoesNotExist()
    }

    @Test
    fun `All shows letter headers and a decorative initial on every row`() {
        show()
        for (letter in listOf("E", "R", "W", "#")) rule.onNode(hasText(letter) and isHeading()).assertExists()
        rule.onAllNodesWithTag(INITIAL_TAG, useUnmergedTree = true).assertCountEquals(5)
        // The initial is decoration; a screen reader reads the title.
        rule.onAllNodesWithText("E").assertCountEquals(1)
    }

    @Test
    fun `a selected group drops headers and the repeated group name, and shows a count`() {
        show()
        choose("Banking")
        rule.onNode(isHeading() and hasText("E")).assertDoesNotExist()
        rule.onNode(hasText("Banking") and hasContentDescription("2 entries")).assertExists()
        rule.onNodeWithText("bob").assertExists()
        rule.onNodeWithText("bob · Banking").assertDoesNotExist()
    }

    @Test
    fun `search results have no headers and name each entry's group`() {
        show()
        search("mail")
        rule.onNode(isHeading() and hasText("E")).assertDoesNotExist()
        rule.onNodeWithText("alice · Email").assertExists()
        rule.onNodeWithText("carol · Email").assertExists()
    }

    private fun highlightedText(text: String): List<String> {
        val node = rule.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()
        return node.config[SemanticsProperties.Text].flatMap { s -> s.spanStyles.map { s.text.substring(it.start, it.end) } }
    }

    @Test
    fun `a match in a field the row doesn't show names the field and highlights the match`() {
        show()
        for ((query, line, highlight) in listOf(
            Triple("mail.example", "URL · https://mail.example.com", "mail.example"),
            Triple("recovery", "Notes · Recovery hint: ünïcödé", "Recovery"),
            Triple("personal", "Tag · personal", "personal"),
            Triple("a-1234", "Account ID · A-1234", "A-1234"),
            Triple("account", "Field · Account ID", "Account"),
        )) {
            field.performTextClearance()
            search(query)
            rule.onNodeWithText(line).assertExists()
            assertEquals(query, listOf(highlight), highlightedText(line))
        }
    }

    @Test
    fun `a match in the title or user name is highlighted in place`() {
        show()
        search("alice")
        assertEquals(listOf("alice"), highlightedText("alice · Email"))
        assertEquals(emptyList<String>(), highlightedText("Example Mail"))
        field.performTextClearance()
        search("router")
        assertEquals(listOf("Router"), highlightedText("Router"))
    }

    @Test
    fun `a title stored protected is searched and highlighted`() {
        show(TestVaults.protectedTitleVault())
        search("bank")
        rule.onNodeWithText("Notes · bank login").assertDoesNotExist()
        assertEquals(listOf("bank"), highlightedText("Secret bank"))
    }

    @Test
    fun `a query that only a password matches shows no results`() {
        show()
        search("mail-pass")
        rule.onNodeWithText("No matches for \"mail-pass\"").assertExists()
    }

    private val field get() = rule.onNode(hasSetTextAction())

    @Test
    fun `the search field has focus when the browser first appears`() {
        show()
        field.assertIsFocused()
    }

    @Test
    fun `Enter with exactly one result opens it, and the field stays unfocused after the sheet closes`() {
        show()
        search("a-1234")
        field.performImeAction()
        rule.onNode(hasText("Example Mail") and isHeading()).assertExists()
        rule.runOnIdle { vm.closeEntry() }
        rule.onNode(hasText("Example Mail") and isHeading()).assertDoesNotExist()
        field.assertIsNotFocused()
    }

    @Test
    fun `Enter with several results opens nothing and clears the field's focus`() {
        show()
        search("mail")
        field.performImeAction()
        rule.onNode(hasText("Example Mail") and isHeading()).assertDoesNotExist()
        field.assertIsNotFocused()
    }

    @Test
    fun `an accessibility click on a row and opening the menu also clear the field's focus`() {
        show()
        rule.onNodeWithText("Router").performSemanticsAction(SemanticsActions.OnClick)
        field.assertIsNotFocused()
        rule.runOnIdle { vm.closeEntry() }
        field.performClick()
        field.assertIsFocused()
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        field.assertIsNotFocused()
    }

    @Test
    fun `opening Settings clears the field's focus`() {
        show()
        field.assertIsFocused()
        rule.onNodeWithContentDescription("Settings").performClick()
        field.assertIsNotFocused()
    }

    @Test
    fun `a match in the group name is highlighted in place`() {
        show()
        search("banking")
        assertEquals(listOf("Banking"), highlightedText("bob · Banking"))
    }

    @Test
    fun `tapping a row, tapping empty list space, or swiping the list clears the field's focus`() {
        show()
        rule.onNodeWithText("Router").performClick()
        field.assertIsNotFocused()
        rule.runOnIdle { vm.closeEntry() }

        field.performClick()
        field.assertIsFocused()
        rule.onNodeWithTag(LIST_TAG).performTouchInput { click(bottomCenter.copy(y = bottom - 20f)) }
        field.assertIsNotFocused()

        field.performClick()
        rule.onNodeWithTag(LIST_TAG).performTouchInput { swipeUp() }
        field.assertIsNotFocused()
    }

    @Test
    fun `a chosen group filters the list, and the title tells same-named groups apart`() {
        show()
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        rule.onAllNodes(hasText("Email") and isSelectable()).assertCountEquals(2)
        rule.onAllNodes(hasText("Email") and isSelectable())[1].performClick()
        title("Work / Email").assertExists()
        rule.onNodeWithText("Work Mail").assertExists()
        rule.onNodeWithText("Example Mail").assertDoesNotExist()
        choose("All entries")
        rule.onNodeWithText("Example Mail").assertExists()
    }

    @Test
    fun `the Recycle bin shows only the bin's entries, with a count`() {
        show()
        choose("Recycle bin")
        rule.onNodeWithText("Old Bank").assertExists()
        rule.onNodeWithText("dave").assertExists()
        rule.onNode(hasText("Recycle bin") and hasContentDescription("1 entry")).assertExists()
        rule.onNodeWithText("Example Mail").assertDoesNotExist()
    }

    @Test
    fun `One-time codes lists entries with a code and shows no code`() {
        show()
        choose("One-time codes")
        title("One-time codes").assertExists()
        rule.onNodeWithText("alice · Email").assertExists()
        rule.onNodeWithText("Router").assertDoesNotExist()
        rule.onAllNodes(hasText("One-time code")).assertCountEquals(0)
    }

    @Test
    fun `a query turns the title into Results with the number of matches, and clearing it restores the view`() {
        show()
        choose("Banking")
        search("mail")
        rule.onNodeWithText("Results").assertExists()
        rule.onNodeWithContentDescription("2 matches").assertExists()
        rule.onNode(hasStateDescription("Collapsed")).assertDoesNotExist()
        rule.onNodeWithContentDescription("Settings").assertExists()
        rule.onNodeWithContentDescription("Clear search").performClick()
        title("Banking").assertExists()
    }

    @Test
    fun `the menu opens over a list that doesn't move and drops the field's focus`() {
        show()
        field.assertIsFocused()
        val before = rule.onNodeWithText("Router").getUnclippedBoundsInRoot()
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        rule.onNode(hasStateDescription("Expanded")).assertExists()
        field.assertIsNotFocused()
        assertEquals(before, rule.onNodeWithText("Router").getUnclippedBoundsInRoot())
    }

    @Test
    fun `a view whose rows are gone says No entries here and keeps its title, an empty vault has no menu`() {
        var state by mutableStateOf(emptyState().copy(vaultEmpty = false, selectedView = VaultView.OneTimeCodes))
        rule.setContent { KashPassTheme { showState(state) } }
        rule.onNodeWithText("No entries here").assertExists()
        title("One-time codes").assertExists()
        state = emptyState()
        rule.onNodeWithText("No entries in this vault").assertExists()
        rule.onNodeWithText("All entries").assertExists()
        rule.onNode(hasStateDescription("Collapsed")).assertDoesNotExist()
        rule.onNodeWithContentDescription("Settings").assertExists()
    }

    private fun rows(count: Int) = (1..count).map { org.onekash.kashpass.vault.index.EntryRow("$it", "Entry $it", "user", null, false) }

    // Colours at the right edge of the title row, the list and the bottom bar, outside the
    // title's ripple.
    private fun edgeColors(): List<Color> {
        rule.waitForIdle()
        val pixels = rule.onAllNodes(androidx.compose.ui.test.isRoot())[0].captureToImage().toPixelMap()
        val middle = { node: androidx.compose.ui.test.SemanticsNodeInteraction -> with(rule.density) { ((bounds(node).top + bounds(node).bottom) / 2).roundToPx() } }
        return listOf(middle(gear), pixels.height / 2, middle(field)).map { pixels[pixels.width - 2, it] }
    }

    private val viewsMenu = listOf(MenuItem(VaultView.All, null, 0, 40), MenuItem(VaultView.OneTimeCodes, null, 0, 40))

    // [close] runs with the menu open and closes it; the dimming must end with it.
    private fun assertDimsUntil(close: () -> Unit, state: () -> BrowseUiState = { full.copy(menu = viewsMenu) }) {
        showInset(state, top = 24, bottom = 24)
        val before = edgeColors()
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        val open = edgeColors()
        assertEquals("the title row keeps its colour", before[0], open[0])
        for (i in 1..2) assertTrue("$i: ${before[i]} ${open[i]}", open[i].luminance() < before[i].luminance() / 2)
        close()
        rule.waitForIdle()
        rule.onNodeWithTag(VIEWS_MENU_TAG).assertDoesNotExist()
        assertEquals(before, edgeColors())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the open menu dims the list and the bar until a view is chosen`() =
        assertDimsUntil({ rule.onNode(isSelectable() and hasText("One-time codes")).performClick() })

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the dimming ends on Back`() = assertDimsUntil({ androidx.test.espresso.Espresso.pressBack() })

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the dimming ends when a search takes the title's place, and the menu stays closed after it`() {
        var state by mutableStateOf(full.copy(menu = viewsMenu))
        assertDimsUntil({ state = state.copy(query = "user", searching = true) }) { state }
        state = full.copy(menu = viewsMenu)
        rule.onNode(hasStateDescription("Collapsed")).assertExists()
        rule.onNodeWithTag(VIEWS_MENU_TAG).assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the dimming ends when a reload leaves the vault without a menu`() {
        var state by mutableStateOf(full.copy(menu = viewsMenu))
        assertDimsUntil({ state = emptyState() }) { state }
    }

    // The menu is in its own window: compare positions on the screen.
    private fun assertUnderTitleStart(width: Int) {
        showInset({ full.copy(menu = viewsMenu) }, top = 24, side = 48)
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        rule.waitForIdle()
        val title = rule.onNode(hasStateDescription("Expanded")).fetchSemanticsNode()
        val menu = rule.onNodeWithTag(VIEWS_MENU_TAG).fetchSemanticsNode()
        with(rule.density) {
            assertEquals(12f, (menu.positionOnScreen.x - title.positionOnScreen.x).toDp().value, 1f)
            assertEquals(width.toFloat(), menu.size.width.toDp().value, 1f)
            assertEquals(6f, (menu.positionOnScreen.y - title.positionOnScreen.y - title.size.height).toDp().value, 1f)
        }
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun `in landscape the menu starts under the title, clear of the navigation bar`() = assertUnderTitleStart(480)

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun `in a narrow window the menu keeps clear of bars at both sides`() = assertUnderTitleStart(400 - 96 - 24)

    private val full = emptyState().copy(vaultEmpty = false, rows = rows(40), canEdit = true)

    // Shows [state] on a screen of the test's size with these window insets, in dp.
    private fun showInset(state: () -> BrowseUiState, top: Int = 0, side: Int = 0, bottom: Int = 0, keyboard: () -> Int = { 0 }, fontScale: Float = 1f) {
        rule.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val px = { dp: Int -> with(density) { dp.dp.roundToPx() } }
            val insets = androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars(), androidx.core.graphics.Insets.of(px(side), px(top), px(side), px(bottom)))
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.ime(), androidx.core.graphics.Insets.of(0, 0, 0, px(keyboard())))
                .build()
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets) then DeviceConfigurationOverride.FontScale(fontScale)) {
                KashPassTheme { showState(state()) }
            }
        }
    }

    private fun bounds(node: androidx.compose.ui.test.SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot()
    private val add get() = rule.onNodeWithContentDescription("Add entry")
    private val gear get() = rule.onNodeWithContentDescription("Settings")
    private val list get() = rule.onNodeWithTag(LIST_TAG)

    @Test
    fun `search and Add are at the bottom above the navigation bar, and the last row scrolls above them`() {
        showInset({ full }, top = 24, bottom = 40)
        val root = bounds(rule.onAllNodes(androidx.compose.ui.test.isRoot())[0])
        assertTrue(bounds(field).top > root.bottom / 2)
        assertTrue(bounds(field).bottom <= root.bottom - 40.dp)
        assertTrue(bounds(add).bottom <= root.bottom - 40.dp)
        assertTrue(bounds(add).left >= bounds(field).right)
        assertTrue("no row is drawn behind the bar", bounds(list).bottom <= bounds(field).top)
        list.performScrollToNode(hasText("Entry 40"))
        assertTrue(bounds(rule.onNodeWithText("Entry 40")).bottom <= bounds(field).top)
    }

    @Test
    fun `the bar sits right above the keyboard, and No matches shows in the space above it`() {
        var keyboard by mutableStateOf(0)
        var state by mutableStateOf(full)
        showInset({ state }, bottom = 24, keyboard = { keyboard })
        val root = bounds(rule.onAllNodes(androidx.compose.ui.test.isRoot())[0])
        val gap = root.bottom - 24.dp - bounds(field).bottom
        keyboard = 300
        rule.waitForIdle()
        assertEquals("the keyboard covers the navigation bar", (root.bottom - 300.dp - gap).value, bounds(field).bottom.value, 1f)
        state = full.copy(query = "zzz", searching = true, rows = emptyList())
        rule.waitForIdle()
        val message = bounds(rule.onNodeWithText("No matches for \"zzz\""))
        assertTrue(message.bottom < bounds(field).top)
        assertTrue(message.top > bounds(gear).bottom)
    }

    @Test
    fun `Add is hidden while searching and in a vault that can't be saved, disabled while a save runs`() {
        var state by mutableStateOf(full)
        rule.setContent { KashPassTheme { showState(state) } }
        add.assertIsEnabled()
        val narrow = bounds(field).width
        state = full.copy(canEdit = false)
        add.assertIsNotEnabled()
        assertEquals("the field doesn't move while a save runs", narrow, bounds(field).width)
        state = full.copy(query = "e", searching = true)
        add.assertDoesNotExist()
        assertTrue(bounds(field).width > narrow)
        state = full.copy(canEdit = false, readOnly = ReadOnlyBanner(ReadOnlyReason.PROVIDER_READ_ONLY, null))
        add.assertDoesNotExist()
        assertTrue(bounds(field).width > narrow)
    }

    @Test
    fun `banners and the fingerprint offer sit between the top row and the list`() {
        rule.setContent { KashPassTheme { showState(full.copy(biometricOffer = true, bytesAfterEnd = true)) } }
        for (text in listOf("Turn on", "This file has extra data after its end; saving removes it")) {
            val banner = bounds(rule.onNodeWithText(text))
            assertTrue(text, banner.top >= bounds(gear).bottom && banner.bottom <= bounds(list).top)
        }
    }

    @Test
    fun `Undo shows above the bar`() {
        showInset({ full.copy(pendingDeletes = 1) }, bottom = 24, keyboard = { 300 })
        val undo = bounds(rule.onNodeWithText("Undo"))
        assertTrue(undo.bottom <= bounds(field).top)
        assertTrue(undo.top > bounds(gear).bottom)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp")
    fun `at twice the font size on a narrow screen nothing in the bars is cut and every target is 48 dp`() {
        showInset({ full.copy(selectedView = VaultView.OneTimeCodes) }, fontScale = 2f)
        val root = bounds(rule.onAllNodes(androidx.compose.ui.test.isRoot())[0])
        for (node in listOf(rule.onNode(hasStateDescription("Collapsed")), gear, field, add)) {
            val b = bounds(node)
            assertTrue("$b", b.left >= 0.dp && b.right <= root.right && b.top >= 0.dp && b.bottom <= root.bottom)
            val touch = node.fetchSemanticsNode().touchBoundsInRoot
            with(rule.density) { assertTrue("$touch", touch.height.toDp() >= 47.5.dp && touch.width.toDp() >= 47.5.dp) }
        }
        val count = bounds(rule.onNode(hasContentDescription("40 entries") and hasText("40"), useUnmergedTree = true))
        assertTrue(count.right <= bounds(gear).left)
        assertTrue(count.width >= 24.dp)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun `in landscape the bars stay clear of the sides and the field shows with the keyboard open`() {
        showInset({ full }, top = 24, side = 48, keyboard = { 200 })
        val root = bounds(rule.onAllNodes(androidx.compose.ui.test.isRoot())[0])
        for (node in listOf(rule.onNode(hasStateDescription("Collapsed")), gear, field, add)) {
            assertTrue(bounds(node).left >= 48.dp)
            assertTrue(bounds(node).right <= root.right - 48.dp)
        }
        assertTrue(bounds(gear).top >= 24.dp)
        assertTrue(bounds(field).bottom <= root.bottom - 200.dp)
        assertTrue(bounds(field).top >= bounds(gear).bottom)
    }

    @Test
    fun `a screen reader goes title, Settings, list, search, Add`() {
        rule.setContent { KashPassTheme { showState(full) } }
        // Compose reads top to bottom, and left to right in one line, unless told otherwise.
        assertTrue(bounds(rule.onNode(hasStateDescription("Collapsed"))).right <= bounds(gear).left)
        assertTrue(bounds(gear).bottom <= bounds(list).top)
        assertTrue(bounds(list).bottom <= bounds(field).top)
        assertTrue(bounds(field).right <= bounds(add).left)
        assertTrue("no traversal override", rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TraversalIndex)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `the field keeps its name while it holds a query`() {
        show()
        search("mail")
        field.assert(hasContentDescription("Search entries"))
    }

    @Test
    fun `a vault with no entries shows the empty state with Kash`() {
        show(empty)
        rule.onNodeWithText("No entries in this vault").assertExists()
        rule.onNodeWithTag(KASH_TAG).assertExists()
    }

    @Test
    fun `an empty vault under the weak-KDF banner shows the text without Kash`() =
        assertEmptyWithoutKash(emptyState().copy(weakKdf = org.onekash.kashpass.vault.header.KdfSettings.AesKdf(6_000UL)))

    @Test
    fun `an empty vault under the older-file banner shows the text without Kash`() =
        assertEmptyWithoutKash(emptyState().copy(olderThan = java.time.Instant.EPOCH))

    @Test
    fun `an empty vault under the bytes-after-the-end notice shows the text without Kash`() =
        assertEmptyWithoutKash(emptyState().copy(bytesAfterEnd = true))

    @Test
    fun `an empty vault under the read-only banner shows the text without Kash`() =
        assertEmptyWithoutKash(emptyState().copy(readOnly = ReadOnlyBanner(ReadOnlyReason.LAST_COPY, null)))

    @Test
    fun `the biometric offer is not a warning and leaves Kash above the empty vault`() {
        rule.setContent { KashPassTheme { showState(emptyState().copy(biometricOffer = true)) } }
        rule.onNodeWithText("No entries in this vault").assertExists()
        rule.onNodeWithTag(KASH_TAG).assertExists()
    }

    @Test
    fun `at twice the font size the empty vault shows its text`() {
        rule.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f),
            ) { KashPassTheme { showState(emptyState()) } }
        }
        rule.onNodeWithText("No entries in this vault").assertExists()
    }

    private fun assertEmptyWithoutKash(state: BrowseUiState) {
        rule.setContent { KashPassTheme { showState(state) } }
        rule.onNodeWithText("No entries in this vault").assertExists()
        rule.onNodeWithTag(KASH_TAG).assertDoesNotExist()
    }

    @androidx.compose.runtime.Composable
    private fun showState(state: BrowseUiState) =
        BrowseScreen(state, {}, {}, {}, {}, {}, { CopyOutcome.FAILED }, {}, onOpenSettings = {}, onSubmitSearch = {}, onSearchFocused = {})

    @Test
    fun `no matches has no Kash`() {
        show()
        search("zzz")
        rule.onNodeWithText("No matches for \"zzz\"").assertExists()
        rule.onNodeWithTag(KASH_TAG).assertDoesNotExist()
    }

    @Test
    fun `Kash sizes to the space left and is left out below 48 dp`() {
        assertEquals(120.dp, emptyVaultKashSize(heightLeft = 400.dp, width = 360.dp))
        assertEquals(84.dp, emptyVaultKashSize(heightLeft = 84.dp / KASH_ASPECT_RATIO, width = 360.dp))
        assertEquals(60.dp, emptyVaultKashSize(heightLeft = 400.dp, width = 60.dp))
        assertNull(emptyVaultKashSize(heightLeft = 40.dp, width = 360.dp))
        assertNull(emptyVaultKashSize(heightLeft = 400.dp, width = 40.dp))
    }

    private fun emptyState() = BrowseUiState(
        menu = emptyList(), selectedView = VaultView.All, query = "", searching = false, letterHeaders = false,
        groupInRows = true, rows = emptyList(), vaultEmpty = true, weakKdf = null, openEntry = null, revealed = emptySet(),
    )

    @Test
    fun `typing filters, no match says so, and clearing returns to the list`() {
        show()
        search("a-1234")
        rule.onNodeWithText("Example Mail").assertExists()
        rule.onNodeWithText("Router").assertDoesNotExist()
        rule.onNodeWithContentDescription("Clear search").performClick()
        search("zzz")
        rule.onNodeWithText("No matches for \"zzz\"").assertExists()
        rule.onNodeWithContentDescription("Clear search").performClick()
        rule.onNodeWithText("Router").assertExists()
    }

    @Test
    fun `rows of entries with a one-time code carry a marker`() {
        show()
        rule.onNode(hasText("Example Mail") and hasContentDescription("Has a one-time code")).assertExists()
        rule.onNode(hasText("Router") and hasContentDescription("Has a one-time code")).assertDoesNotExist()
    }

    @Test
    fun `the sheet lists fields in order with protected values masked and no history`() {
        show()
        rule.onNodeWithText("Example Mail").performClick()
        val labels = listOf("User name", "Password", "URL", "Account ID", "Notes", "One-time code key")
        val tops = labels.map { rule.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
        rule.onNodeWithText("https://mail.example.com").assertExists()
        rule.onNodeWithText("Recovery hint: ünïcödé").assertExists()
        rule.onNodeWithText("mail-pass").assertDoesNotExist()
        rule.onAllNodesWithText("••••••••").assertCountEquals(2)
        rule.onNodeWithText("Example Mail (old)").assertDoesNotExist()
        rule.onNodeWithText("alice-old").assertDoesNotExist()
    }

    @Test
    fun `screen readers hear Hidden for masked values and the entry title as a heading`() {
        show()
        rule.onNodeWithText("Example Mail").performClick()
        rule.onAllNodesWithContentDescription("Hidden").assertCountEquals(2)
        rule.onNode(hasText("Example Mail") and isHeading()).assertExists()
    }

    @Test
    fun `reveal shows the value and the button toggles back`() {
        show()
        rule.onNodeWithText("Example Mail").performClick()
        rule.onNodeWithContentDescription("Show Password").performClick()
        rule.onNodeWithText("mail-pass").assertExists()
        rule.onNodeWithContentDescription("Hide Password").performClick()
        rule.onNodeWithText("mail-pass").assertDoesNotExist()
        rule.onNodeWithContentDescription("Show Password").assertExists()
    }

    @Test
    fun `copy puts the value on the clipboard marked sensitive and the snackbar names only the field`() {
        show()
        rule.onNodeWithText("Example Mail").performClick()
        rule.onNodeWithContentDescription("Copy Password").performClick()
        rule.waitForIdle()
        assertEquals("mail-pass", clipboardManager.primaryClip?.getItemAt(0)?.text?.toString())
        assertTrue(clipboardManager.primaryClipDescription!!.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        rule.onNodeWithText("Password copied. Clears in 30 s.").assertExists()
        rule.onNodeWithText("mail-pass").assertDoesNotExist()
    }

    @Test
    fun `copying a custom field keeps its vault-defined name out of the clip label and stored state`() {
        show()
        rule.onNodeWithText("Example Mail").performClick()
        rule.onNodeWithContentDescription("Copy Account ID").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("A-1234", clipboardManager.primaryClip?.getItemAt(0)?.text?.toString())
        assertFalse(clipboardManager.primaryClipDescription!!.label.contains("Account ID"))
        val stored = context.getSharedPreferences(ClipboardDeadlineStore.FILE, Context.MODE_PRIVATE).all
        assertFalse(stored.toString(), stored.values.any { it.toString().contains("Account ID") })
        rule.onNodeWithText("Account ID copied. Clears in 30 s.").assertExists()
    }

    @Test
    fun `a copy the system refuses says so instead of claiming it was copied`() {
        show(copy = { false })
        rule.onNodeWithText("Example Mail").performClick()
        rule.onNodeWithContentDescription("Copy Notes").performScrollTo().performClick()
        rule.onNodeWithText("Couldn't copy Notes.").assertExists()
        rule.onNodeWithText("Notes copied. Clears in 30 s.").assertDoesNotExist()
    }

    @Test
    fun `a vault with repeated entry and group ids lists every entry and opens the right one`() {
        show(TestVaults.repeatedIdsVault())
        rule.onNodeWithText("First").assertExists()
        rule.onNodeWithText("Second").performClick()
        rule.onNodeWithText("second-user").assertExists()
    }

    @Test
    fun `attachments are listed as not openable yet and cannot be opened`() {
        show()
        rule.onNodeWithText("Example Bank").performClick()
        rule.onNodeWithText("recovery-codes.txt").assertExists().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        rule.onNodeWithText("Can't be opened in KashPass").assertExists()
    }

    @Test
    fun `weak AES-KDF settings show the banner and Dismiss hides it`() {
        show(weak)
        rule.onNodeWithText("Weak security settings: AES-KDF with 6,000 iterations. KeePass 2 recommends at least 600,000. Change it in KeePass 2 under File, Database Settings, Security.").assertExists()
        rule.onNodeWithText("Dismiss").performClick()
        rule.onNodeWithText("Dismiss").assertDoesNotExist()
        assertEquals(1, opener.dismissed.size)
    }

    @Test
    fun `weak Argon2 settings use the iterations and MiB wording, and the gear opens Settings`() {
        val state = BrowseUiState(
            menu = emptyList(),
            selectedView = VaultView.All,
            query = "",
            searching = false,
            letterHeaders = false,
            groupInRows = true,
            rows = emptyList(),
            vaultEmpty = true,
            weakKdf = KdfSettings.Argon2(Argon2Variant.ARGON2ID, 1UL, 33_554_432UL, 2U, 19U),
            openEntry = null,
            revealed = emptySet(),
        )
        rule.setContent {
            KashPassTheme {
                BrowseScreen(state, {}, {}, {}, {}, {}, { CopyOutcome.FAILED }, {}, onOpenSettings = { locks++ }, onSubmitSearch = {}, onSearchFocused = {})
            }
        }
        rule.onNodeWithText(
            "Weak security settings: Argon2 with 1 iteration and 32 MiB. KeePass 2 recommends at least 2 iterations and 64 MiB. Change it in KeePass 2 under File, Database Settings, Security.",
        ).assertExists()
        rule.onNodeWithContentDescription("Lock").assertDoesNotExist()
        rule.onNodeWithContentDescription("Backups").assertDoesNotExist()
        rule.onNodeWithContentDescription("Settings").performClick()
        assertEquals(1, locks)
    }

    @Test
    fun `the Undo snackbar follows the pending count and Undo restores`() {
        val base = BrowseUiState(
            menu = emptyList(), selectedView = VaultView.All, query = "", searching = false, letterHeaders = false,
            groupInRows = true, rows = emptyList(), vaultEmpty = true, weakKdf = null, openEntry = null, revealed = emptySet(),
        )
        var state by mutableStateOf(base.copy(pendingDeletes = 1))
        var undos = 0
        rule.setContent {
            KashPassTheme {
                BrowseScreen(state, {}, {}, {}, {}, {}, { CopyOutcome.FAILED }, {}, onOpenSettings = {}, onSubmitSearch = {}, onSearchFocused = {}, onUndoDelete = { undos++ })
            }
        }
        rule.onNodeWithText("Moved to the recycle bin").assertExists()
        state = base.copy(pendingDeletes = 2)
        rule.waitForIdle()
        rule.onNodeWithText("2 moved to the recycle bin").assertExists()
        rule.onNodeWithText("Moved to the recycle bin").assertDoesNotExist()
        rule.onAllNodesWithText("Undo").assertCountEquals(1)
        rule.onNodeWithText("Undo").performClick()
        assertEquals(1, undos)
        state = base.copy(pendingDeletes = 1)
        rule.waitForIdle()
        rule.onNodeWithText("Moved to the recycle bin").assertExists()
        // The window ended or another save carried the deletes.
        state = base.copy(pendingDeletes = 0)
        rule.waitForIdle()
        rule.onNodeWithText("Moved to the recycle bin").assertDoesNotExist()
        rule.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test
    fun `an expired entry is struck through and says Expired, a later one doesn't`() {
        val now = java.time.Instant.parse("2026-10-21T12:00:00Z")
        val rows = listOf(
            org.onekash.kashpass.vault.index.EntryRow("1", "Old card", "bob", null, false, expiry = now.minusSeconds(60)),
            org.onekash.kashpass.vault.index.EntryRow("2", "New card", "amy", null, false, expiry = now.plusSeconds(86_400 * 30L)),
        )
        val state = BrowseUiState(
            menu = emptyList(), selectedView = VaultView.All, query = "", searching = false, letterHeaders = false,
            groupInRows = false, rows = rows, vaultEmpty = false, weakKdf = null, openEntry = null, revealed = emptySet(), now = now,
        )
        rule.setContent {
            KashPassTheme {
                BrowseScreen(state, {}, {}, {}, {}, {}, { CopyOutcome.FAILED }, {}, onOpenSettings = {}, onSubmitSearch = {}, onSearchFocused = {})
            }
        }
        rule.onNodeWithText("Expired · bob").assertExists()
        rule.onNodeWithText("amy").assertExists()
        rule.onNodeWithText("Expired · amy").assertDoesNotExist()
    }

    @Test
    fun `another message hides Undo while the deletes stay pending`() {
        val base = BrowseUiState(
            menu = emptyList(), selectedView = VaultView.All, query = "", searching = false, letterHeaders = false,
            groupInRows = true, rows = emptyList(), vaultEmpty = true, weakKdf = null, openEntry = null, revealed = emptySet(),
            pendingDeletes = 1,
        )
        val messages = kotlinx.coroutines.flow.MutableSharedFlow<org.onekash.kashpass.ui.format.UiMessage>(extraBufferCapacity = 1)
        rule.setContent {
            KashPassTheme {
                BrowseScreen(base, {}, {}, {}, {}, {}, { CopyOutcome.FAILED }, {}, onOpenSettings = {}, onSubmitSearch = {}, onSearchFocused = {}, messages = messages)
            }
        }
        rule.onNodeWithText("Undo").assertExists()
        messages.tryEmit(org.onekash.kashpass.ui.format.UiMessage("Saved"))
        rule.waitForIdle()
        rule.onNodeWithText("Saved").assertExists()
        rule.onNodeWithText("Undo").assertDoesNotExist()
    }

    private fun showMessages(): kotlinx.coroutines.flow.MutableSharedFlow<org.onekash.kashpass.ui.format.UiMessage> {
        val state = BrowseUiState(
            menu = emptyList(), selectedView = VaultView.All, query = "", searching = false, letterHeaders = false,
            groupInRows = true, rows = emptyList(), vaultEmpty = true, weakKdf = null, openEntry = null, revealed = emptySet(),
        )
        val messages = kotlinx.coroutines.flow.MutableSharedFlow<org.onekash.kashpass.ui.format.UiMessage>(extraBufferCapacity = 1)
        rule.setContent {
            KashPassTheme {
                BrowseScreen(state, {}, {}, {}, {}, {}, { CopyOutcome.FAILED }, {}, onOpenSettings = {}, onSubmitSearch = {}, onSearchFocused = {}, messages = messages)
            }
        }
        return messages
    }

    @Test
    fun `a message has Dismiss on the right and Dismiss hides it`() {
        val messages = showMessages()
        messages.tryEmit(org.onekash.kashpass.ui.format.UiMessage("Saved"))
        rule.waitForIdle()
        rule.onNodeWithText("Saved").assertExists()
        rule.onNodeWithText("Dismiss").performClick()
        rule.onNodeWithText("Saved").assertDoesNotExist()
    }

    @Test
    fun `a message closes after the short duration`() {
        val messages = showMessages()
        rule.mainClock.autoAdvance = false
        messages.tryEmit(org.onekash.kashpass.ui.format.UiMessage("Saved"))
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Saved").assertExists()
        rule.mainClock.advanceTimeBy(5_000)
        rule.onNodeWithText("Saved").assertDoesNotExist()
    }

    @Test
    fun `a message with its own action shows that action, not Dismiss`() {
        val messages = showMessages()
        var tries = 0
        messages.tryEmit(org.onekash.kashpass.ui.format.UiMessage("Timed out", "Try again") { tries++ })
        rule.waitForIdle()
        rule.onNodeWithText("Dismiss").assertDoesNotExist()
        rule.onNodeWithText("Try again").performClick()
        rule.waitForIdle()
        assertEquals(1, tries)
    }

    @Test
    fun `scrolling the list closes an open row`() {
        show()
        rule.onNodeWithText("Example Mail").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        val closedLeft = rule.onNodeWithText("admin").getUnclippedBoundsInRoot().left
        assertTrue("the swipe opened the row", rule.onNodeWithText("Example Mail").getUnclippedBoundsInRoot().left < closedLeft)
        rule.onNodeWithTag(LIST_TAG).performTouchInput { swipeUp() }
        rule.waitForIdle()
        rule.onNodeWithText("Example Mail").assertLeftPositionInRootIsEqualTo(closedLeft)
    }

    @Test
    fun `settings KeePass 2 accepts show no banner`() {
        show()
        rule.onNodeWithText("Dismiss").assertDoesNotExist()
    }

    private companion object {
        val browser: ByteArray by lazy { TestVaults.browserVault() }
        val weak: ByteArray by lazy { TestVaults.browserVault(aesRounds = 6_000UL) }
        val empty: ByteArray by lazy { TestVaults.bytes(entries = emptyList()) }
    }

    @Test
    fun `the search field opts out of autofill`() {
        show()
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).assertAll(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDataType, androidx.compose.ui.autofill.ContentDataType.None))
    }

    @Test
    fun `the fingerprint offer shows with Not now and Turn on, and the list stays usable`() {
        var turnOn = 0
        var notNow = 0
        var shown = 0
        val state = BrowseUiState(
            menu = emptyList(), selectedView = VaultView.All, query = "", searching = false, letterHeaders = false, groupInRows = true,
            rows = emptyList(), vaultEmpty = true, weakKdf = null, openEntry = null, revealed = emptySet(), biometricOffer = true,
        )
        rule.setContent {
            KashPassTheme {
                BrowseScreen(
                    state, {}, {}, {}, {}, {}, { CopyOutcome.FAILED }, {}, onOpenSettings = {}, onSubmitSearch = {}, onSearchFocused = {},
                    offerNoun = "fingerprint", onTurnOnBiometric = { turnOn++ }, onDismissOffer = { notNow++ }, onOfferShown = { shown++ },
                )
            }
        }
        rule.onNodeWithText("Unlock with your fingerprint next time?").assertExists()
        rule.onNodeWithText("Skip typing the vault password on this device. Turn it off in Settings.").assertExists()
        rule.onNodeWithText("Turn on").performClick()
        rule.onNodeWithText("Not now").performClick()
        assertEquals(1, turnOn)
        assertEquals(1, notNow)
        assertEquals(1, shown)
    }

    private fun showWorking(working: Boolean, enabling: Boolean = false) {
        val state = BrowseUiState(
            menu = emptyList(), selectedView = VaultView.All, query = "", searching = false, letterHeaders = false, groupInRows = true,
            rows = emptyList(), vaultEmpty = true, weakKdf = null, openEntry = null, revealed = emptySet(),
            biometricOffer = enabling, working = working, enabling = enabling,
        )
        rule.setContent {
            KashPassTheme {
                BrowseScreen(state, {}, {}, {}, {}, {}, { CopyOutcome.FAILED }, {}, onOpenSettings = {}, onSubmitSearch = {}, onSearchFocused = {}, offerNoun = "fingerprint")
            }
        }
    }

    @Test
    fun `a bar under the top row shows while the app works on the file`() {
        showWorking(working = true)
        val bar = bounds(rule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)))
        val row = bounds(rule.onNodeWithText("All entries"))
        assertTrue("$bar $row", bar.top >= row.bottom && bar.top <= 60.dp)
    }

    @Test
    fun `no bar shows while the app is idle`() {
        showWorking(working = false)
        rule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()
    }

    @Test
    fun `while fingerprint unlock turns on, the card shows a spinner and its buttons are disabled`() {
        showWorking(working = false, enabling = true)
        rule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        rule.onNodeWithText("Turn on").assertIsNotEnabled()
        rule.onNodeWithText("Not now").assertIsNotEnabled()
    }
}
