package org.onekash.kashpass.ui.browse

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.session.SaveCoordinator
import org.onekash.kashpass.session.SessionHolder
import org.onekash.kashpass.session.Unlocked
import org.onekash.kashpass.vault.backup.BackupInfo
import org.onekash.kashpass.vault.backup.BackupKind
import org.onekash.kashpass.vault.header.KdfSettings
import org.onekash.kashpass.vault.index.VaultView
import org.onekash.kashpass.vault.index.EntryField
import org.onekash.kashpass.vault.index.FieldKind
import org.onekash.kashpass.vault.testing.FakeVaultOpener
import org.onekash.kashpass.vault.testing.FakeVaultSaver
import org.onekash.kashpass.vault.testing.TestVaults
import org.robolectric.RobolectricTestRunner

/** What the browser keeps when a save, a reload or a backup puts another session in place. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SessionSwapTest {

    private val dispatcher = StandardTestDispatcher()
    private val sessions = SessionHolder()
    private val opener = FakeVaultOpener(dispatcher)
    private val copies = mutableListOf<String>()
    private val clock = Clock.fixed(Instant.parse("2026-12-20T10:00:15Z"), ZoneOffset.UTC)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun entry(n: Int, title: String, user: String = "user", password: String = "old-pass", more: String = "") =
        "<Entry><UUID>${TestVaults.refUuid(n)}</UUID>" +
            "<String><Key>Title</Key><Value>$title</Value></String><String><Key>UserName</Key><Value>$user</Value></String>" +
            "<String><Key>Password</Key><Value Protected=\"True\">{{p:$password}}</Value></String>$more</Entry>"

    private fun group(n: Int, name: String, content: String = "") =
        "<Group><UUID>${TestVaults.refUuid(n)}</UUID><Name>$name</Name>$content</Group>"

    private val otp = "<String><Key>otp</Key><Value Protected=\"True\">{{p:otpauth://totp/a?secret=JBSWY3DPEHPK3PXP}}</Value></String>"

    private val pin = "<String><Key>Other</Key><Value>{REF:P@I:${TestVaults.refHex(11)}}</Value></String>"

    private fun vault(content: String) = TestVaults.rawXmlVault(TestVaults.keePassXml(entries = content))

    private fun standard(password: String = "old-pass", mail: String = "Mail") = vault(
        group(100, "Accounts", entry(10, "Gmail", password = password, more = otp + pin)) +
            group(101, mail, entry(11, "Bank", user = "bob") + entry(12, "Proton")) + entry(13, "Router"),
    )

    private suspend fun open(bytes: ByteArray) {
        val result = TestVaults.unlock(bytes)
        sessions.set(Unlocked(TestVaults.LOCATION, result.session, result.kdf, result.showWeakWarning))
    }

    // Puts [bytes] in place of the open session, as a save or reload does.
    private suspend fun swap(bytes: ByteArray) {
        val result = TestVaults.unlock(bytes)
        assertTrue(sessions.replace(sessions.current.value!!, result.session, result.kdf))
    }

    private fun vm(coordinator: SaveCoordinator? = null) =
        BrowseViewModel(sessions, opener, coordinator, clock, compute = dispatcher) { text -> copies += text; true }

    private fun BrowseViewModel.state(): BrowseUiState {
        dispatcher.scheduler.advanceUntilIdle()
        return uiState.value!!
    }

    private fun id(n: Int) = java.util.UUID(0, n.toLong()).toString()

    private fun BrowseViewModel.choose(label: String) = selectView(state().menu.mapNotNull { it.view }.single { it is VaultView.Group && it.label == label })

    private fun BrowseUiState.group() = selectedView as? VaultView.Group

    private val password = EntryField("Password", FieldKind.PASSWORD, org.onekash.kashpass.vault.index.FieldValue.Plain(""))

    @Test
    fun `a reload keeps the query, the group and the open entry, which shows the new values`() = runTest(dispatcher) {
        open(standard())
        val coordinator = SaveCoordinator(sessions, FakeVaultSaver(), opener, backgroundScope, compute = dispatcher)
        val vm = vm(coordinator)
        vm.choose("Mail")
        vm.setQuery("gmail")
        vm.openEntry(id(10))
        assertEquals("old-pass", vm.state().shownFields!!.getValue("Password").value.reveal())
        val reloaded = TestVaults.unlock(standard(password = "new-pass"))
        opener.reopenResult = { reloaded }
        assertNotNull(coordinator.reload())
        val state = vm.state()
        assertEquals("gmail", state.query)
        assertEquals("Mail", state.group()?.label)
        assertEquals("Gmail", state.openEntry?.title)
        assertEquals("new-pass", state.shownFields!!.getValue("Password").value.reveal())
        vm.copy(password)
        assertEquals(listOf("new-pass"), copies)
    }

    @Test
    fun `a swap masks revealed values and codes and drops a waiting copy confirm`() = runTest(dispatcher) {
        open(standard())
        val vm = vm()
        vm.openEntry(id(10))
        val other = vm.state().openEntry!!.fields.single { it.name == "Other" }
        vm.toggleReveal("Password")
        vm.toggleCodeReveal()
        assertEquals(CopyOutcome.CONFIRM, vm.copy(other))
        assertEquals("Other", vm.state().copyConfirm)
        swap(standard())
        val state = vm.state()
        assertEquals("Gmail", state.openEntry?.title)
        assertEquals(emptySet<String>(), state.revealed)
        assertFalse(state.codeRevealed)
        assertNull(state.copyConfirm)
        assertFalse(vm.confirmCopy(other))
        assertTrue(copies.isEmpty())
    }

    @Test
    fun `a swap closes and masks the previous passwords and reads the new ones`() = runTest(dispatcher) {
        fun mail(vararg old: String) = vault(
            group(100, "Accounts", entry(10, "Gmail", password = "now", more = "<History>" + old.joinToString("") { entry(10, "Gmail", password = it) } + "</History>")),
        )
        open(mail("one"))
        val vm = vm()
        vm.openEntry(id(10))
        vm.state()
        vm.togglePrevious()
        vm.togglePreviousReveal(0)
        swap(mail("one", "two"))
        val previous = vm.state().previous!!
        assertEquals(listOf("two", "one"), previous.items.map { it.password.reveal() })
        assertEquals(PreviousPasswordsState(previous.items), previous)
    }

    // One entry with an attachment "a" holding [content], or none.
    private fun withFile(content: ByteArray?) = TestVaults.rawXmlVault(
        TestVaults.keePassXml(entry(10, "Gmail", more = if (content == null) "" else "<Binary><Key>a</Key><Value Ref=\"0\" /></Binary>")),
        listOfNotNull(content),
    )

    @Test
    fun `an open attachment stays open over a swap and shows the new text`() = runTest(dispatcher) {
        for (readFirst in listOf(true, false)) {
            open(withFile("old".toByteArray()))
            val vm = vm()
            vm.openEntry(id(10))
            vm.state()
            vm.openAttachment("a")
            if (readFirst) assertEquals("old", vm.state().openAttachment?.text)
            swap(withFile("new".toByteArray()))
            assertFalse("nothing is copied from the old session", vm.copyAttachment())
            // A change made before the view model sees the swap.
            vm.setQuery("gmail")
            assertEquals("new", vm.state().openAttachment?.text)
            assertEquals(listOf("new"), vm.state().openAttachment?.blocks)
        }
        assertTrue(copies.isEmpty())
    }

    @Test
    fun `an open attachment closes when the new session has none of its name or no text in it`() = runTest(dispatcher) {
        for (content in listOf(null, byteArrayOf(0, 1))) {
            open(withFile("old".toByteArray()))
            val vm = vm()
            vm.openEntry(id(10))
            vm.state()
            vm.openAttachment("a")
            assertNotNull(vm.state().openAttachment?.text)
            swap(withFile(content))
            assertNull(vm.state().openAttachment)
            assertEquals("Gmail", vm.state().openEntry?.title)
        }
    }

    @Test
    fun `an open attachment closes when the new session has no such entry`() = runTest(dispatcher) {
        open(withFile("old".toByteArray()))
        val vm = vm()
        vm.openEntry(id(10))
        vm.state()
        vm.openAttachment("a")
        assertNotNull(vm.state().openAttachment?.text)
        swap(vault(entry(11, "Bank")))
        assertNull(vm.state().openEntry)
        assertNull(vm.state().openAttachment)
    }

    @Test
    fun `before the view model sees a swap its state already shows no value of the old session`() = runTest(dispatcher) {
        open(standard())
        val vm = vm()
        vm.openEntry(id(10))
        vm.toggleReveal("Password")
        vm.state()
        swap(standard(password = "new-pass"))
        assertEquals("nothing is copied from the old session", CopyOutcome.FAILED, vm.copy(password))
        assertTrue(copies.isEmpty())
        // A change made now must not leave the entry without its values.
        vm.setQuery("gmail")
        assertEquals("new-pass", vm.state().shownFields!!.getValue("Password").value.reveal())
        assertEquals(emptySet<String>(), vm.state().revealed)
    }

    @Test
    fun `a swap while the open entry is being resolved shows the new values`() = runTest(dispatcher) {
        open(standard())
        val vm = vm()
        vm.state()
        vm.openEntry(id(10))
        swap(standard(password = "new-pass"))
        assertEquals("new-pass", vm.state().shownFields!!.getValue("Password").value.reveal())
    }

    @Test
    fun `the search field is not asked to take focus again`() = runTest(dispatcher) {
        open(standard())
        val vm = vm()
        vm.consumeSearchFocus()
        swap(standard())
        assertFalse(vm.state().searchFocusPending)
    }

    @Test
    fun `the set-up banner stays with its entry`() = runTest(dispatcher) {
        open(standard())
        val vm = vm()
        vm.showCodeSetUp(id(10))
        assertTrue(vm.state().codeSetUpBanner)
        swap(standard())
        assertTrue(vm.state().codeSetUpBanner)
        vm.closeEntry()
        assertFalse(vm.state().codeSetUpBanner)
    }

    @Test
    fun `an entry the new vault doesn't have closes, stays closed when it returns, and the query stays`() = runTest(dispatcher) {
        open(standard())
        val vm = vm()
        vm.setQuery("bank")
        vm.openEntry(id(10))
        vm.state()
        swap(vault(group(101, "Mail", entry(11, "Bank"))))
        assertNull(vm.state().openEntry)
        assertEquals("bank", vm.state().query)
        swap(standard())
        assertNull(vm.state().openEntry)
        assertEquals("bank", vm.state().query)
    }

    @Test
    fun `a group the new vault doesn't have, or has in the bin, becomes All and stays All`() = runTest(dispatcher) {
        val binned = TestVaults.rawXmlVault(
            TestVaults.keePassXml(
                entries = entry(13, "Router") + group(199, "Recycle Bin", group(101, "Mail", entry(11, "Bank"))),
                meta = "<Generator>test</Generator><RecycleBinEnabled>True</RecycleBinEnabled><RecycleBinUUID>${TestVaults.refUuid(199)}</RecycleBinUUID>",
            ),
        )
        for (without in listOf(vault(entry(13, "Router")), binned)) {
            open(standard())
            val vm = vm()
            vm.choose("Mail")
            vm.setQuery("r")
            vm.state()
            swap(without)
            assertEquals(VaultView.All, vm.state().selectedView)
            assertEquals("r", vm.state().query)
            swap(standard())
            assertEquals(VaultView.All, vm.state().selectedView)
            sessions.lock()
        }
    }

    @Test
    fun `a renamed group stays chosen under its new name, and one with no entries left takes Add`() = runTest(dispatcher) {
        open(standard())
        val vm = vm()
        vm.choose("Mail")
        swap(standard(mail = "Post"))
        assertEquals("Post", vm.state().group()?.label)
        assertEquals(id(101), vm.addTarget())
        swap(vault(group(101, "Post") + entry(13, "Router")))
        assertEquals("Post", vm.state().group()?.label)
        assertTrue(vm.state().rows.isEmpty())
        assertEquals(id(101), vm.addTarget())
    }

    @Test
    fun `an entry or group whose UUID repeats in the old or the new vault is not carried over`() = runTest(dispatcher) {
        val twice = vault(group(100, "Alpha", entry(10, "First")) + group(100, "Beta", entry(10, "Second")))
        val once = vault(group(100, "Beta", entry(10, "Second")))
        for ((before, after) in listOf(twice to once, once to twice)) {
            open(before)
            val vm = vm()
            vm.selectView(vm.state().menu.mapNotNull { it.view }.first { it is VaultView.Group })
            vm.openEntry(id(10))
            assertNotNull(vm.state().openEntry)
            swap(after)
            assertNull(vm.state().openEntry)
            assertEquals(VaultView.All, vm.state().selectedView)
            sessions.lock()
        }
    }

    @Test
    fun `opening and closing a backup start at All with no query and no open entry`() = runTest(dispatcher) {
        open(standard())
        val coordinator = SaveCoordinator(sessions, FakeVaultSaver(), opener, backgroundScope, compute = dispatcher)
        val vm = vm(coordinator)
        fun place() {
            vm.choose("Mail")
            vm.setQuery("a")
            vm.openEntry(id(11))
            assertEquals("Bank", vm.state().openEntry?.title)
        }
        fun assertStart(step: String) {
            val state = vm.state()
            assertEquals(step, "", state.query)
            assertEquals(step, VaultView.All, state.selectedView)
            assertNull(step, state.openEntry)
            assertNull(step, state.shownFields)
            assertFalse(step, vm.holdsSearchMatches)
        }
        place()
        val backup = TestVaults.unlock(standard())
        opener.backupResult = backup
        coordinator.openBackup(BACKUP)
        assertStart("opened")
        place()
        val file = TestVaults.unlock(standard())
        opener.reopenResult = { file }
        coordinator.closeBackup()
        assertStart("closed")
    }

    // The next vault is decoded first, so nothing suspends between the lock and the unlock and the
    // view model sees only the new session.
    private suspend fun lockAndOpenNext() {
        val next = TestVaults.unlock(standard())
        sessions.lock()
        sessions.set(Unlocked(TestVaults.LOCATION, next.session, next.kdf, false))
    }

    @Test
    fun `a lock leaves nothing, also while an entry is resolved or when the next unlock comes first`() = runTest(dispatcher) {
        open(standard())
        val vm = vm()
        vm.choose("Mail")
        vm.setQuery("bank")
        vm.openEntry(id(11))
        lockAndOpenNext()
        val state = vm.state()
        assertEquals("", state.query)
        assertEquals(VaultView.All, state.selectedView)
        assertNull(state.openEntry)
        assertNull(state.shownFields)
        assertFalse(vm.holdsSearchMatches)
        vm.openEntry(id(11))
        sessions.lock()
        advanceUntilIdle()
        assertNull(vm.uiState.value)
    }

    @Test
    fun `an action after a new unlock the view model has not seen keeps no old search results`() = runTest(dispatcher) {
        open(standard())
        val vm = vm()
        vm.setQuery("bank")
        vm.state()
        assertTrue(vm.holdsSearchMatches)
        lockAndOpenNext()
        vm.selectView(VaultView.All)
        vm.state()
        assertFalse(vm.holdsSearchMatches)
    }

    @Test
    fun `a dismissed weak banner stays hidden after a save and shows for other weak settings`() = runTest(dispatcher) {
        val result = TestVaults.unlock(standard())
        sessions.set(Unlocked(TestVaults.LOCATION, result.session, KdfSettings.AesKdf(6_000UL), showWeakWarning = true))
        val vm = vm()
        vm.dismissWeakWarning()
        assertNull(vm.state().weakKdf)
        sessions.replace(sessions.current.value!!, TestVaults.unlock(standard()).session)
        assertNull(vm.state().weakKdf)
        sessions.replace(sessions.current.value!!, TestVaults.unlock(standard()).session, kdf = KdfSettings.AesKdf(5_000UL))
        assertEquals(KdfSettings.AesKdf(5_000UL), vm.state().weakKdf)
    }

    private companion object {
        val BACKUP = BackupInfo("b", Instant.parse("2026-12-19T10:00:00Z"), 1, BackupKind.OPENED, "0".repeat(64))
    }
}
