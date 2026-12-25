package org.onekash.kashpass

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import org.onekash.kashpass.ui.browse.LIST_TAG
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds
import org.onekash.kashpass.lock.LockOnCrash
import org.onekash.kashpass.platform.ClipboardDeadlineStore
import org.onekash.kashpass.platform.FakeDocumentsProvider
import androidx.compose.ui.test.performScrollTo
import org.onekash.kashpass.session.Unlocked
import org.onekash.kashpass.vault.index.VaultView
import org.onekash.kashpass.testing.AccessibilityEvents
import org.onekash.kashpass.testing.askInSheet
import org.onekash.kashpass.testing.removeInSheet
import org.onekash.kashpass.ui.components.VAULT_SHEET_TAG
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.testing.assertProtected
import org.onekash.kashpass.testing.assertSensitive
import org.onekash.kashpass.testing.settleEvents
import org.onekash.kashpass.vault.open.VaultSession
import org.onekash.kashpass.vault.testing.TestVaults
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

// A phone-sized screen, so the sheet's fields are laid out.
@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class LockFlowTest {

    @get:Rule(order = -1)
    val overlay = org.onekash.kashpass.testing.OverlayPermissionRule()

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    private val graph get() = rule.activity.graph

    private val field get() = rule.onNode(hasSetTextAction())

    private fun unlock(): VaultSession {
        val result = runBlocking { TestVaults.unlock(vault) }
        rule.runOnUiThread {
            graph.sessions.set(Unlocked(TestVaults.LOCATION, result.session, result.kdf, result.showWeakWarning))
        }
        rule.waitForIdle()
        rule.onNodeWithText("Example Mail").assertExists()
        return result.session
    }

    private fun idleFor(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private fun assertLockScreen() {
        rule.waitForIdle()
        assertNull(graph.sessions.current.value)
        rule.onNodeWithText("Example Mail").assertDoesNotExist()
    }

    private fun lightStatusIcons(): Boolean {
        var light = false
        rule.runOnUiThread {
            val controller = WindowCompat.getInsetsController(rule.activity.window, rule.activity.window.decorView)
            light = controller.isAppearanceLightStatusBars && controller.isAppearanceLightNavigationBars
        }
        return light
    }

    // Robolectric runs in light mode: the navy lock screen needs light icons (dark bars false),
    // the light browser needs dark icons.
    @Test
    fun `system bar icons suit the navy lock screen and the light browser`() {
        rule.waitForIdle()
        assertFalse("lock screen", lightStatusIcons())
        unlock()
        assertTrue("browser", lightStatusIcons())
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Lock vault").performClick()
        rule.waitForIdle()
        assertFalse("lock screen after a lock", lightStatusIcons())
    }

    @Test
    fun `after unlock the search field has focus and Enter on a single result opens it`() {
        unlock()
        field.assertIsFocused()
        field.performTextInput("a-1234")
        field.performImeAction()
        rule.onNode(hasText("Example Mail") and isHeading()).assertExists()
    }

    @Test
    fun `rotation after unlock does not move focus back to the search field`() {
        unlock()
        field.assertIsFocused()
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        field.assertIsNotFocused()
    }

    @Test
    fun `the lock button shows the unlock screen and releases the session`() {
        val session = unlock()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Lock vault").performClick()
        assertLockScreen()
        assertFalse(session.isOpen)
    }

    @Test
    fun `screen off locks immediately`() {
        val session = unlock()
        rule.activity.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idleFor(0)
        assertLockScreen()
        assertFalse(session.isOpen)
    }

    @Test
    fun `a lock while the app is stopped disposes the screen that showed the vault`() {
        unlock()
        rule.onNodeWithText("Example Mail").performClick()
        rule.onNodeWithContentDescription("Show Password").performClick()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        // A stopped composition doesn't recompose, so it would keep the rows and the open entry.
        rule.runOnUiThread { graph.sessions.lock() }
        rule.waitForIdle()
        assertEquals(0, rule.activity.findViewById<ViewGroup>(android.R.id.content).childCount)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.onNodeWithText("Open your KeePass vault").assertExists()
        rule.onNodeWithText("mail-pass").assertDoesNotExist()
    }

    @Test
    fun `60 seconds after leaving the app the vault is locked on return`() {
        unlock()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse(graph.inForeground)
        idleFor(61)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertTrue(graph.inForeground)
        assertLockScreen()
    }

    @Test
    fun `returning within 60 seconds keeps the vault unlocked and stops the timer`() {
        unlock()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        idleFor(59)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        idleFor(120)
        rule.waitForIdle()
        assertNotNull(graph.sessions.current.value)
        rule.onNodeWithText("Example Mail").assertExists()
    }

    // Split screen and desktop windows keep KashPass resumed while another window has focus; the
    // system reports only the change of the top resumed activity.
    private fun focus(has: Boolean) {
        rule.runOnUiThread { rule.activity.onTopResumedActivityChanged(has) }
    }

    @Test
    fun `61 seconds with another window focused lock the vault while it stays resumed`() {
        unlock()
        focus(false)
        idleFor(61)
        assertEquals(Lifecycle.State.RESUMED, rule.activity.lifecycle.currentState)
        assertLockScreen()
    }

    @Test
    fun `focus back within 60 seconds keeps the vault unlocked and stops the timer`() {
        unlock()
        focus(false)
        idleFor(30)
        focus(true)
        idleFor(120)
        rule.waitForIdle()
        assertNotNull(graph.sessions.current.value)
        rule.onNodeWithText("Example Mail").assertExists()
    }

    @Test
    fun `a stop after a focus loss measures the 60 seconds from the focus loss`() {
        unlock()
        focus(false)
        idleFor(30)
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        idleFor(31)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertLockScreen()
    }

    @Test
    fun `focus lost to a KashPass picker allows 2 minutes`() {
        unlock()
        rule.runOnUiThread { graph.locker.onPickerOpened() }
        focus(false)
        idleFor(61)
        assertNotNull(graph.sessions.current.value)
        idleFor(60)
        assertLockScreen()
    }

    @Test
    fun `a focus regained after a rotation keeps the vault open`() {
        unlock()
        focus(false)
        rule.activityRule.scenario.recreate()
        focus(true)
        idleFor(120)
        rule.waitForIdle()
        assertNotNull(graph.sessions.current.value)
        rule.onNodeWithText("Example Mail").assertExists()
    }

    @Test
    fun `a rotation while another window has focus keeps the 60 seconds running`() {
        unlock()
        focus(false)
        idleFor(10)
        // A scenario's recreate gives the new activity the focus, which Android gives it only when
        // it had it, so the new one is started and resumed here.
        val recreated = Robolectric.buildActivity(MainActivity::class.java).create().start().resume()
        idleFor(51)
        assertNull(graph.sessions.current.value)
        recreated.pause().stop().destroy()
    }

    @Test
    fun `a focus loss saves staged deletes at once`() {
        val session = unlock()
        val id = session.index.rows(VaultView.All, "").first { it.title == "Example Mail" }.id
        rule.runOnUiThread { assertTrue(graph.saves.stageDelete(id, 30.seconds)) }
        focus(false)
        assertEquals(emptyList<String>(), graph.saves.pendingDeletes.value.staged)
    }

    // The lock 60 s after the focus loss clears a pending clip by the same rule as its deadline.
    // The deadline itself compares wall-clock time, which Robolectric doesn't advance.
    @Test
    fun `without focus a pending clip is cleared even when another app replaced it`() {
        unlock()
        val clipboard = rule.activity.getSystemService(ClipboardManager::class.java)
        rule.runOnUiThread { assertTrue(graph.clipboard.copy("b@nk-p4ss")) }
        focus(false)
        assertFalse(graph.inForeground)
        // On a device Android 10+ refuses the clip to a window without focus; Robolectric lets
        // KashPass read it, so the test shows the clear doesn't depend on reading it.
        clipboard.setPrimaryClip(ClipData.newPlainText("other app", "copied elsewhere"))
        idleFor(61)
        assertLockScreen()
        assertNull(clipboard.primaryClip?.getItemAt(0)?.text)
        focus(true)
        assertTrue(graph.inForeground)
    }

    @Test
    fun `rotation keeps the vault unlocked`() {
        unlock()
        rule.activityRule.scenario.recreate()
        assertTrue(graph.inForeground)
        idleFor(120)
        rule.waitForIdle()
        assertNotNull(graph.sessions.current.value)
        rule.onNodeWithText("Example Mail").assertExists()
    }

    // More entries than fit, so the list scrolls: "Entry 01" to "Entry 60", all in General.
    private fun unlockLong() {
        val names = (1..60).map { "Entry %02d".format(it) }
        val bytes = TestVaults.bytes(entries = names.map { TestVaults.TestEntry(it, "user") }, aesRounds = 1_000UL)
        // The editor reads the file again before it opens.
        org.robolectric.Robolectric.setupContentProvider(FakeDocumentsProvider::class.java, FakeDocumentsProvider.AUTHORITY)
        FakeDocumentsProvider.file = java.io.File.createTempFile("long", ".kdbx").apply { writeBytes(bytes) }
        FakeDocumentsProvider.size = bytes.size.toLong()
        val result = runBlocking { TestVaults.unlock(bytes) }
        val location = FakeDocumentsProvider.URI.toString()
        rule.runOnUiThread { graph.sessions.set(Unlocked(location, result.session, result.kdf, false)) }
        rule.waitForIdle()
    }

    private val list get() = rule.onNodeWithTag(LIST_TAG)
    private val first get() = rule.onNodeWithText("Entry 01")
    private val last get() = rule.onNodeWithText("Entry 60")

    private fun scrollDown() {
        list.performScrollToNode(hasText("Entry 60"))
        last.assertIsDisplayed()
        first.assertDoesNotExist()
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun handlesBack(): Boolean = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.hasEnabledCallbacks() }

    private fun choose(view: String) {
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        rule.onNode(hasText(view) and isSelectable()).performClick()
        rule.waitForIdle()
    }

    @Test
    fun `Back clears the query, then returns to All entries, then is left to the system`() {
        unlockLong()
        assertFalse("nothing to clear", handlesBack())
        choose("General")
        field.performTextInput("Entry 6")
        rule.onNodeWithText("Results").assertExists()
        back()
        rule.onNode(hasText("General") and hasStateDescription("Collapsed")).assertExists()
        back()
        rule.onNode(hasText("All entries") and hasStateDescription("Collapsed")).assertExists()
        assertFalse(handlesBack())
        assertNotNull(graph.sessions.current.value)
    }

    @Test
    fun `Back in Settings opened over a search in a group closes Settings and keeps both`() {
        unlockLong()
        choose("General")
        field.performTextInput("Entry 6")
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Lock vault").assertExists()
        back()
        rule.onNodeWithText("Lock vault").assertDoesNotExist()
        rule.onNodeWithText("Results").assertExists()
        rule.onNodeWithText("Entry 6").assertExists()
        back()
        rule.onNode(hasText("General") and hasStateDescription("Collapsed")).assertExists()
    }

    @Test
    fun `a changed query or view shows the list from its top`() {
        unlockLong()
        scrollDown()
        field.performTextInput("Entry")
        first.assertIsDisplayed()
        scrollDown()
        back()
        first.assertIsDisplayed()
        scrollDown()
        choose("General")
        first.assertIsDisplayed()
        field.performTextInput("Entry 60")
        rule.onNodeWithContentDescription("Clear search").performClick()
        first.assertIsDisplayed()
        // A query without results leaves no list in between.
        scrollDown()
        field.performTextInput("zzz")
        rule.onNodeWithContentDescription("Clear search").performClick()
        first.assertIsDisplayed()
    }

    @Test
    fun `the list stays where it was after the editor and after the activity is recreated`() {
        unlockLong()
        scrollDown()
        rule.onNodeWithContentDescription("Add entry").performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag(LIST_TAG)).fetchSemanticsNodes().isEmpty() }
        back()
        last.assertIsDisplayed()
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        last.assertIsDisplayed()
    }

    @Test
    fun `the list stays where it was after a save`() {
        unlockLong()
        scrollDown()
        val current = graph.sessions.current.value!!
        val saved = runBlocking { TestVaults.unlock(FakeDocumentsProvider.file!!.readBytes()) }
        rule.runOnUiThread { graph.sessions.replace(current, saved.session) }
        rule.waitForIdle()
        last.assertIsDisplayed()
    }

    @Test
    fun `a new unlock starts at the top`() {
        unlockLong()
        scrollDown()
        rule.runOnUiThread { graph.locker.lock() }
        rule.waitForIdle()
        unlockLong()
        first.assertIsDisplayed()
    }

    @Test
    fun `a lock with the menu open closes it`() {
        unlockLong()
        rule.onNode(hasStateDescription("Collapsed")).performClick()
        rule.onAllNodes(isSelectable()).assertCountEquals(2)
        rule.runOnUiThread { graph.locker.lock() }
        rule.waitForIdle()
        rule.onAllNodes(isSelectable()).assertCountEquals(0)
        unlockLong()
        rule.onNode(hasStateDescription("Collapsed")).assertExists()
    }

    @Test
    fun `saved instance state holds no vault content, query or revealed value`() {
        unlock()
        field.performTextInput("Example")
        rule.onNodeWithText("Example Mail").performClick()
        rule.onNodeWithContentDescription("Show Password").performClick()
        rule.onNodeWithText("mail-pass").assertExists()

        val bundle = Bundle()
        rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(rule.activity, bundle) }
        val parcel = Parcel.obtain()
        val bytes = try {
            bundle.writeToParcel(parcel, 0)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
        for (secret in listOf("mail-pass", "Example", "alice", "A-1234", "otpauth")) {
            val utf16 = secret.toByteArray(Charsets.UTF_16LE)
            val utf8 = secret.toByteArray(Charsets.UTF_8)
            assertFalse("saved state holds $secret", bytes.containsSlice(utf16) || bytes.containsSlice(utf8))
        }
    }

    @Test
    fun `a clip copied by an earlier process is cleared once overdue when the app starts`() {
        val clipboard = rule.activity.getSystemService(ClipboardManager::class.java)
        // The earlier process copied 40 s into this boot and froze before its timer or alarm ran:
        // only its clip and stored deadline are left.
        ShadowSystemClock.advanceBy(Duration.ofSeconds(70))
        clipboard.setPrimaryClip(ClipData.newPlainText("KashPass 0123456789ab", "b@nk-p4ss"))
        val deadlines = ClipboardDeadlineStore(rule.activity)
        deadlines.write(ClipboardDeadlineStore.Deadline(System.currentTimeMillis() - 1, "KashPass 0123456789ab"))
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertNull(clipboard.primaryClip?.getItemAt(0)?.text)
        assertNull(deadlines.read())
    }

    @Test
    fun `an uncaught exception locks the vault`() {
        val session = unlock()
        val installed = Thread.getDefaultUncaughtExceptionHandler() as LockOnCrash
        // Run without the previous handler, which ends the process on a device.
        rule.runOnUiThread { LockOnCrash(null, installed.lock).uncaughtException(Thread.currentThread(), IllegalStateException("crash")) }
        assertLockScreen()
        assertFalse(session.isOpen)
    }

    @Test
    fun `a fresh process starts locked`() {
        rule.waitForIdle()
        assertNull(graph.sessions.current.value)
        assertEquals(Lifecycle.State.RESUMED, rule.activity.lifecycle.currentState)
    }

    @After
    fun resetProvider() = FakeDocumentsProvider.reset()

    // Serves [shared] as "Shared.kdbx" from a documents provider, as a cloud storage app does for
    // Open with.
    private fun serveShared(): Intent {
        val file = java.io.File.createTempFile("shared", ".kdbx").apply { writeBytes(shared) }
        org.robolectric.Robolectric.setupContentProvider(FakeDocumentsProvider::class.java, FakeDocumentsProvider.AUTHORITY)
        FakeDocumentsProvider.reset()
        FakeDocumentsProvider.file = file
        FakeDocumentsProvider.name = "Shared.kdbx"
        FakeDocumentsProvider.size = shared.size.toLong()
        return Intent(Intent.ACTION_VIEW).setDataAndType(FakeDocumentsProvider.URI, "application/octet-stream")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private val openedLine = "Opened from another app, read-only. Make it your vault to edit and save."

    private fun waitForText(text: String) =
        rule.waitUntil(10_000) { runCatching { rule.onNodeWithText(text).assertExists() }.isSuccess }

    @Test
    fun `every accessibility event from the lock screen to a revealed password is sensitive`() {
        val events = AccessibilityEvents().apply { turnOn() }
        val view = serveShared()
        rule.runOnUiThread { rule.activity.onNewIntent(view) }
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        field.performTextInput(TestVaults.PASSWORD)
        rule.settleEvents()
        assertTrue("typing the password sends an event", events.sent.any { it.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED })
        rule.onNodeWithText("Unlock").performScrollTo().performClick()
        rule.waitUntil(20_000) { graph.sessions.current.value != null }
        // Compose reports a text change only for a field it has already seen.
        rule.settleEvents()
        field.performTextInput("Mail")
        rule.settleEvents()
        assertTrue("a screen reader gets the text", events.sent.any { "Mail" in it.text.toString() })
        rule.onNodeWithText("Example Mail").performClick()
        rule.onNodeWithContentDescription("Show Password").performClick()
        rule.settleEvents()
        assertSensitive(events.sent)
    }

    @Test
    fun `content built again after a lock is protected`() {
        unlock()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.runOnUiThread { graph.sessions.lock() }
        rule.waitForIdle()
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        assertProtected(rule.activity.window.decorView)
    }

    @Test
    fun `a file opened with KashPass unlocks read-only for the session and leaves nothing behind`() {
        val view = serveShared()
        rule.waitForIdle()
        rule.runOnUiThread { rule.activity.onNewIntent(view) }
        waitForText(openedLine)
        rule.onNodeWithText("Shared.kdbx").assertExists()
        // The header check that shows the password field finishes after the line appears.
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        field.performTextInput(TestVaults.PASSWORD)
        rule.onNodeWithText("Unlock").performScrollTo().performClick()
        rule.waitUntil(20_000) { graph.sessions.current.value != null }
        assertTrue(graph.sessions.current.value!!.sessionOnly)
        waitForText("Opened from another app, read-only.")
        rule.onNodeWithText("Save as new file").assertExists()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Shared.kdbx").assertExists()
        rule.onNodeWithText("Vault backups").assertDoesNotExist()
        rule.onNodeWithText("Lock vault").performClick()
        assertLockScreen()
        // The lock returns to the remembered vault: here none.
        rule.onNodeWithText("Open your KeePass vault").assertExists()
        rule.onNodeWithText(openedLine).assertDoesNotExist()
        val prefs = rule.activity.getSharedPreferences(org.onekash.kashpass.platform.PrefsVaultStateStore.FILE, Context.MODE_PRIVATE).all
        assertEquals(emptySet<String>(), prefs.keys)
        assertTrue(AppGraph.backupRoot(rule.activity).walkTopDown().none { it.isFile })
        assertTrue(rule.activity.contentResolver.persistedUriPermissions.isEmpty())
    }

    @Test
    fun `an Open with while unlocked leaves the vault open and is offered after the lock`() {
        val view = serveShared()
        val session = unlock()
        rule.runOnUiThread { rule.activity.onNewIntent(view) }
        rule.waitForIdle()
        assertTrue(session.isOpen)
        rule.onNodeWithText("Example Mail").assertExists()
        rule.onNodeWithText(openedLine).assertDoesNotExist()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Lock vault").performClick()
        assertLockScreen()
        waitForText(openedLine)
        rule.onNodeWithText("Shared.kdbx").assertExists()
    }

    @Test
    fun `an Open with is handled once, not again after a rotation`() {
        val view = serveShared()
        rule.waitForIdle()
        rule.runOnUiThread { rule.activity.onNewIntent(view) }
        waitForText(openedLine)
        rule.onNodeWithText("Cancel").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(openedLine).assertDoesNotExist()
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        rule.onNodeWithText(openedLine).assertDoesNotExist()
        rule.onNodeWithText("Open your KeePass vault").assertExists()
    }

    @Test
    fun `an Open with replayed from Recents is ignored`() {
        val view = serveShared().addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        rule.waitForIdle()
        rule.runOnUiThread { rule.activity.onNewIntent(view) }
        rule.waitForIdle()
        rule.onNodeWithText(openedLine).assertDoesNotExist()
        rule.onNodeWithText("Open your KeePass vault").assertExists()
    }

    @Test
    fun `with two vaults the sheet switches, the typed password goes and the other vault unlocks`() {
        serveShared()
        val first = FakeDocumentsProvider.URI.toString()
        val second = "content://${FakeDocumentsProvider.AUTHORITY}/document/2"
        rule.runOnUiThread {
            graph.state.saveVault(second, "Work.kdbx")
            graph.state.saveVault(first, "Personal.kdbx")
        }
        // A lock makes the lock screen look at the vaults.
        unlock()
        rule.runOnUiThread { graph.locker.lock() }
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        field.performTextInput("typed for the first vault")
        rule.onNodeWithText("Personal.kdbx").performClick()
        rule.onNodeWithText("Work.kdbx").performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Personal.kdbx").assertDoesNotExist()
        rule.onNodeWithText("Work.kdbx").assertExists()
        assertEquals("", field.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text)
        field.performTextInput(TestVaults.PASSWORD)
        rule.onNodeWithText("Unlock").performScrollTo().performClick()
        rule.waitUntil(20_000) { graph.sessions.current.value != null }
        assertEquals(second, graph.sessions.current.value!!.location)
        assertNotNull(graph.state.vaults().first().openedAt)
    }

    private fun doc(n: Int): Uri = Uri.parse("content://${FakeDocumentsProvider.AUTHORITY}/document/$n")

    private fun serve(uri: Uri, bytes: ByteArray): java.io.File =
        java.io.File.createTempFile("vault", ".kdbx").apply { writeBytes(bytes) }.also { FakeDocumentsProvider.files[uri] = it }

    // Lists [count] vaults, "Vault 1" the current one, and unlocks it through the lock screen.
    private fun unlockListed(count: Int): java.io.File {
        serveShared()
        val first = serve(doc(1), vault)
        for (n in 2..count) serve(doc(n), shared)
        // A lock makes the lock screen look at the vaults.
        unlock()
        rule.runOnUiThread {
            for (n in count downTo 1) graph.state.saveVault(doc(n).toString(), "Vault $n")
            graph.locker.lock()
        }
        unlockShown()
        assertEquals(doc(1).toString(), graph.sessions.current.value!!.location)
        return first
    }

    private fun unlockShown() {
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        field.performTextInput(TestVaults.PASSWORD)
        rule.onNodeWithText("Unlock").performScrollTo().performClick()
        rule.waitUntil(20_000) { graph.sessions.current.value != null }
        rule.waitForIdle()
    }

    @Test
    fun `Switch vault in Settings saves staged deletes to the open vault, locks and shows the other one`() {
        val first = unlockListed(2)
        val second = FakeDocumentsProvider.files.getValue(doc(2)).readBytes()
        val id = graph.sessions.current.value!!.session.index.rows(VaultView.All, "").first { it.title == "Example Mail" }.id
        rule.runOnUiThread { assertTrue(graph.saves.stageDelete(id, 60.seconds)) }
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Switch vault").performScrollTo().performClick()
        rule.onNodeWithText("Vault 2").performClick()
        rule.waitUntil(20_000) { graph.sessions.current.value == null && !graph.locker.covering.value }
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Vault 2").assertExists()
        rule.onNodeWithText("Vault 1").assertDoesNotExist()
        assertEquals(doc(2).toString(), graph.files.current()!!.location)
        assertFalse("the delete is saved to the vault that was open", first.readBytes().contentEquals(vault))
        assertTrue(second.contentEquals(FakeDocumentsProvider.files.getValue(doc(2)).readBytes()))
    }

    @Test
    fun `a lock with the remove question open in Settings removes nothing and shows no sheet`() {
        unlockListed(2)
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Switch vault").performScrollTo().performClick()
        rule.askInSheet("Vault 2")
        rule.onNodeWithText("Remove Vault 2 and all its backups from KashPass?").assertExists()
        rule.runOnUiThread { graph.locker.lock() }
        assertLockScreen()
        rule.onNodeWithTag(VAULT_SHEET_TAG).assertDoesNotExist()
        rule.onNodeWithText("Remove Vault 2 and all its backups from KashPass?").assertDoesNotExist()
        assertEquals(2, graph.files.vaults.value.size)
    }

    @Test
    fun `removing another vault in Settings keeps the open one open`() {
        unlockListed(2)
        val session = graph.sessions.current.value!!.session
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Switch vault").performScrollTo().performClick()
        rule.removeInSheet("Vault 2")
        rule.waitUntil(10_000) { graph.files.vaults.value.size == 1 }
        rule.waitForIdle()
        assertTrue(session.isOpen)
        rule.onNodeWithText("Open another vault").assertExists()
        assertTrue("the vault file stays", FakeDocumentsProvider.files.getValue(doc(2)).readBytes().contentEquals(shared))
    }

    // Opens "Shared.kdbx" from another app beside [count] listed vaults, then saves it as a new
    // file.
    private fun saveSharedAsNewFile(count: Int, listed: () -> Unit = {}): Uri {
        val view = serveShared()
        serve(FakeDocumentsProvider.URI, shared)
        val copy = doc(9)
        serve(copy, ByteArray(0))
        rule.runOnUiThread { for (n in count + 1 downTo 2) graph.state.saveVault(doc(n).toString(), "Vault $n") }
        listed()
        rule.runOnUiThread { rule.activity.onNewIntent(view) }
        waitForText(openedLine)
        unlockShown()
        rule.onNodeWithText("Save as new file").performClick()
        rule.waitForIdle()
        val picker = shadowOf(rule.activity).nextStartedActivityForResult
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(picker.intent, android.app.Activity.RESULT_OK, Intent().setData(copy)) }
        return copy
    }

    @Test
    fun `with three vaults Save as new file keeps the open file and the list, and says why`() {
        val copy = saveSharedAsNewFile(3)
        waitForText("Saved. To open it here, remove a vault first.")
        assertNotNull(graph.sessions.current.value)
        assertEquals(listOf(2, 3, 4).map { doc(it).toString() }, graph.files.vaults.value.map { it.location })
        assertTrue(FakeDocumentsProvider.files.getValue(copy).readBytes().contentEquals(shared))
    }

    @Test
    fun `with three vaults a lock during Save as new file leaves the message for the next unlock`() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val copy = saveSharedAsNewFile(3) {
            serve(doc(2), shared)
            FakeDocumentsProvider.writeGate = gate
        }
        rule.waitUntil(10_000) { graph.saves.busy.value }
        rule.runOnUiThread { graph.locker.lock() }
        gate.countDown()
        rule.waitUntil(20_000) { graph.sessions.current.value == null && !graph.locker.covering.value }
        rule.waitUntil(10_000) { FakeDocumentsProvider.files.getValue(copy).length() > 0 }
        unlockShown()
        waitForText("Saved. To open it here, remove a vault first.")
    }

    // Starts Save as new file beside three vaults and stops the app while the copy is written.
    private fun stopDuringCopy(): Uri {
        val gate = java.util.concurrent.CountDownLatch(1)
        val copy = saveSharedAsNewFile(3) {
            serve(doc(2), shared)
            FakeDocumentsProvider.writeGate = gate
        }
        rule.waitUntil(10_000) { graph.saves.busy.value }
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        rule.runOnUiThread { graph.locker.lock() }
        gate.countDown()
        rule.waitUntil(20_000) { graph.sessions.current.value == null && !graph.locker.covering.value && !graph.saves.busy.value }
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        return copy
    }

    @Test
    fun `with three vaults a copy that ends with the app stopped is reported once, also after a recreation`() {
        val copy = stopDuringCopy()
        assertTrue(FakeDocumentsProvider.files.getValue(copy).length() > 0)
        rule.activityRule.scenario.recreate()
        unlockShown()
        waitForText("Saved. To open it here, remove a vault first.")
        rule.runOnUiThread { graph.locker.lock() }
        unlockShown()
        rule.onNodeWithText("Saved. To open it here, remove a vault first.").assertDoesNotExist()
    }

    @Test
    fun `a copy reported after a vault was removed doesn't say to remove one`() {
        stopDuringCopy()
        kotlinx.coroutines.runBlocking { graph.files.remove(doc(4).toString()) }
        unlockShown()
        rule.waitForIdle()
        rule.onNodeWithText("Saved. To open it here, remove a vault first.").assertDoesNotExist()
    }

    @Test
    fun `with three vaults a copy saved into a listed vault's emptied file opens it`() {
        val copy = saveSharedAsNewFile(2) {
            rule.runOnUiThread { for (n in listOf(9, 2)) graph.state.saveVault(doc(n).toString(), "Vault $n") }
        }
        rule.waitUntil(20_000) { graph.files.vaults.value.firstOrNull()?.location == copy.toString() }
        assertNull(graph.sessions.current.value)
        assertEquals(listOf(9, 2, 3).map { doc(it).toString() }, graph.files.vaults.value.map { it.location })
    }

    @Test
    fun `a backup that can't be closed locks and drops the last save's vault`() {
        unlockListed(2)
        val id = graph.sessions.current.value!!.session.index.rows(org.onekash.kashpass.vault.index.VaultView.All, "").first { it.title == "Example Mail" }.id
        fun onMain(block: suspend () -> Unit) {
            var job: kotlinx.coroutines.Job? = null
            rule.runOnUiThread { job = graph.appScope.launch { block() } }
            rule.waitUntil(20_000) { rule.waitForIdle(); job!!.isCompleted }
        }
        rule.runOnUiThread { assertTrue(graph.saves.stageDelete(id, 60.seconds)) }
        onMain { graph.saves.commitPending() }
        assertTrue(graph.saves.holdsResult)
        val backup = kotlinx.coroutines.runBlocking { graph.backups.list(doc(1).toString()) }.first()
        onMain { graph.saves.openBackup(backup) }
        FakeDocumentsProvider.files.getValue(doc(1)).writeBytes(ByteArray(10))
        onMain { graph.saves.closeBackup() }
        assertNull(graph.sessions.current.value)
        assertFalse("the saved vault is dropped", graph.saves.holdsResult)
    }

    @Test
    fun `with two vaults Save as new file makes the copy current and keeps the others listed`() {
        val copy = saveSharedAsNewFile(2)
        rule.waitUntil(20_000) { graph.files.vaults.value.firstOrNull()?.location == copy.toString() }
        assertNull(graph.sessions.current.value)
        assertEquals(listOf(9, 2, 3).map { doc(it).toString() }, graph.files.vaults.value.map { it.location })
    }

    private fun assertLockScreenShowsTheCopy(count: Int) {
        val copy = saveSharedAsNewFile(count)
        rule.waitUntil(20_000) { graph.files.vaults.value.firstOrNull()?.location == copy.toString() }
        val name = graph.files.current()!!.displayName
        rule.waitUntil(5_000) { rule.onAllNodes(hasText(name)).fetchSemanticsNodes().isNotEmpty() }
        unlockShown()
        assertEquals(copy.toString(), graph.sessions.current.value!!.location)
    }

    @Test
    fun `with one vault the lock screen shows the copy after Save as new file`() = assertLockScreenShowsTheCopy(1)

    @Test
    fun `with two vaults the lock screen shows the copy after Save as new file`() = assertLockScreenShowsTheCopy(2)

    @Test
    fun `a copy that fails after a rotation offers to delete its file`() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val copy = saveSharedAsNewFile(1) { FakeDocumentsProvider.writeGate = gate }
        rule.waitUntil(10_000) { rule.waitForIdle(); FakeDocumentsProvider.modes.any { 'w' in it } }
        rule.activityRule.scenario.recreate()
        // The provider can't open the document any more.
        FakeDocumentsProvider.files.remove(copy)
        FakeDocumentsProvider.file = null
        gate.countDown()
        waitForText("The copy wasn't saved. Delete the file it left?")
    }

    @Test
    fun `Switch vault during Save as new file shows the vault tapped and lists the copy`() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val copy = saveSharedAsNewFile(2) {
            serve(doc(3), shared)
            FakeDocumentsProvider.writeGate = gate
        }
        rule.waitUntil(10_000) { graph.saves.busy.value }
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Switch vault").performScrollTo().performClick()
        rule.onNodeWithText("Vault 3").performClick()
        gate.countDown()
        rule.waitUntil(20_000) { graph.sessions.current.value == null && !graph.locker.covering.value }
        rule.waitUntil(20_000) { graph.files.vaults.value.any { it.location == copy.toString() } }
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(doc(3).toString(), graph.files.current()!!.location)
        rule.onNodeWithText("Vault 3").assertExists()
    }

    @Test
    fun `with no file picker on the phone the lock screen says so`() {
        unlockListed(1)
        rule.runOnUiThread { graph.locker.lock() }
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        shadowOf(rule.activity.application).checkActivities(true)
        rule.onNodeWithText("Open another vault").performScrollTo().performClick()
        waitForText("No app on this device can choose a file.")
        rule.onNode(hasSetTextAction()).assertExists()
    }

    private fun typeWithoutUnlocking() {
        serveShared()
        serve(doc(2), shared)
        unlock()
        rule.runOnUiThread {
            graph.state.saveVault(doc(2).toString(), "Vault 2")
            graph.locker.lock()
        }
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        field.performTextInput("typed-secret")
        assertEquals(12, typedLength())
    }

    private fun typedLength() = field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.length

    @Test
    fun `screen off clears a password typed on the lock screen`() {
        typeWithoutUnlocking()
        rule.runOnUiThread { graph.locker.onScreenOff() }
        rule.waitForIdle()
        assertEquals(0, typedLength())
    }

    @Test
    fun `61 seconds away clears a password typed on the lock screen`() {
        typeWithoutUnlocking()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        idleFor(61)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        assertEquals(0, typedLength())
    }

    private fun ByteArray.containsSlice(needle: ByteArray): Boolean =
        (0..size - needle.size).any { start -> needle.indices.all { this[start + it] == needle[it] } }

    private companion object {
        val vault: ByteArray by lazy { TestVaults.browserVault() }
        val shared: ByteArray by lazy { TestVaults.bytes(aesRounds = 1_000UL) }
    }
}
