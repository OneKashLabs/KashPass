package org.onekash.kashpass.ui.browse

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.session.SaveCoordinator
import org.onekash.kashpass.session.SessionHolder
import org.onekash.kashpass.session.Unlocked
import org.onekash.kashpass.vault.edit.DeleteKind
import org.onekash.kashpass.vault.index.VaultView
import org.onekash.kashpass.vault.save.SaveResult
import org.onekash.kashpass.vault.testing.FakeVaultOpener
import org.onekash.kashpass.vault.testing.FakeVaultSaver
import org.onekash.kashpass.vault.testing.TestVaults
import org.onekash.kashpass.vault.testing.views
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DeleteTest {

    private val dispatcher = StandardTestDispatcher()
    private val sessions = SessionHolder()
    private val saver = FakeVaultSaver()
    private lateinit var vm: BrowseViewModel
    private lateinit var coordinator: SaveCoordinator

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val opened = runBlocking { TestVaults.unlock(TestVaults.browserVault(aesRounds = 1_000UL)) }
        sessions.set(Unlocked(TestVaults.LOCATION, opened.session, opened.kdf, false))
        coordinator = SaveCoordinator(sessions, saver, FakeVaultOpener(), CoroutineScope(SupervisorJob() + dispatcher), compute = dispatcher)
        vm = BrowseViewModel(sessions, FakeVaultOpener(), coordinator, compute = dispatcher) { true }
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun titles(view: VaultView = VaultView.All) = sessions.current.value!!.session.index.rows(view, "").map { it.title }
    private fun id(title: String, view: VaultView = VaultView.All) = sessions.current.value!!.session.index.rows(view, "").first { it.title == title }.id

    private val window = 4.seconds

    private fun shown() = vm.uiState.value!!.rows.map { it.title }

    @Test
    fun `a delete hides the row at once and saves once when the window ends`() = runTest(dispatcher) {
        assertEquals(DeleteKind.TO_RECYCLE_BIN, vm.deleteKind(id("Router")))
        vm.delete(id("Router"), window)
        runCurrent()
        assertFalse("Router" in shown())
        assertEquals(1, vm.uiState.value!!.pendingDeletes)
        assertEquals(0, saver.calls.size)
        advanceUntilIdle()
        assertEquals(1, saver.calls.size)
        assertTrue("Router" in titles(VaultView.RecycleBin))
        assertFalse("Router" in shown())
        assertEquals(0, vm.uiState.value!!.pendingDeletes)
    }

    @Test
    fun `Undo brings every staged row back and saves nothing`() = runTest(dispatcher) {
        vm.delete(id("Router"), window)
        vm.delete(id("Example Mail"), window)
        runCurrent()
        assertEquals(2, vm.uiState.value!!.pendingDeletes)
        vm.undoDeletes()
        advanceUntilIdle()
        assertEquals(0, saver.calls.size)
        assertTrue("Router" in shown())
        assertTrue("Example Mail" in shown())
    }

    @Test
    fun `two deletes in one window save once`() = runTest(dispatcher) {
        vm.delete(id("Router"), window)
        advanceTimeBy(window.inWholeMilliseconds - 1)
        vm.delete(id("Example Mail"), window)
        advanceUntilIdle()
        assertEquals(1, saver.calls.size)
        assertTrue(titles(VaultView.RecycleBin).containsAll(listOf("Router", "Example Mail")))
    }

    @Test
    fun `a permanent delete saves at once and carries staged deletes`() = runTest(dispatcher) {
        val events = mutableListOf<DeleteEvent>()
        backgroundScope.launch { vm.deletes.collect { events += it } }
        runCurrent()
        vm.delete(id("Router"), window)
        val old = id("Old Bank", VaultView.RecycleBin)
        assertEquals(DeleteKind.PERMANENT, vm.deleteKind(old))
        vm.delete(old, window)
        runCurrent()
        assertTrue("a permanent delete is never staged", "Old Bank" in titles(VaultView.RecycleBin))
        vm.deletePermanently(old)
        runCurrent()
        assertEquals(1, saver.calls.size)
        runCurrent()
        assertEquals(listOf(DeleteEvent.Deleted), events)
        assertFalse("Old Bank" in titles(VaultView.RecycleBin))
        assertTrue("Router" in titles(VaultView.RecycleBin))
        advanceUntilIdle()
        assertEquals("the window has nothing left to save", 1, saver.calls.size)
    }

    @Test
    fun `a permanent delete that isn't saved says so`() = runTest(dispatcher) {
        val events = mutableListOf<DeleteEvent>()
        backgroundScope.launch { vm.deletes.collect { events += it } }
        runCurrent()
        saver.result = { vault, prepared -> SaveResult.WriteFailed(vault, prepared) }
        vm.deletePermanently(id("Old Bank", VaultView.RecycleBin))
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf(DeleteEvent.NotSaved), events)
        assertTrue("Old Bank" in titles(VaultView.RecycleBin))
    }

    @Test
    fun `edit, add and delete are off while a save runs`() = runTest(dispatcher) {
        saver.hold()
        vm.delete(id("Router"), window)
        advanceTimeBy(window.inWholeMilliseconds + 1)
        runCurrent()
        assertEquals(false, vm.uiState.value!!.canEdit)
        assertFalse("hidden while its save runs", "Router" in shown())
        saver.release()
        advanceUntilIdle()
        assertEquals(true, vm.uiState.value!!.canEdit)
    }

    @Test
    fun `a delete closes its open entry, and the vault reads empty when every entry is staged`() = runTest(dispatcher) {
        val router = id("Router")
        vm.openEntry(router)
        vm.delete(router, window)
        runCurrent()
        assertEquals(null, vm.uiState.value!!.openEntry)
        for (row in sessions.current.value!!.session.index.rows(VaultView.All, "")) vm.delete(row.id, window)
        runCurrent()
        assertTrue(vm.uiState.value!!.vaultEmpty)
        vm.undoDeletes()
        runCurrent()
        assertFalse(vm.uiState.value!!.vaultEmpty)
    }

    @Test
    fun `a tag closes the entry and searches for that tag`() = runTest(dispatcher) {
        vm.openEntry(id("Router"))
        vm.searchTag("network")
        runCurrent()
        assertEquals("network", vm.uiState.value!!.query)
        assertEquals(null, vm.uiState.value!!.openEntry)
    }

    @Test
    fun `a tag with spaces or a leading minus searches as one phrase`() = runTest(dispatcher) {
        vm.searchTag("home network")
        runCurrent()
        assertEquals("\"home network\"", vm.uiState.value!!.query)
        vm.searchTag("-urgent")
        runCurrent()
        assertEquals("\"urgent\"", vm.uiState.value!!.query)
    }

    @Test
    fun `a lock saves staged deletes behind the cover`() = runTest(dispatcher) {
        val locker = org.onekash.kashpass.lock.LockController(sessions, backgroundScope, { testScheduler.currentTime }, coordinator) { "Passwords.kdbx" }
        vm.delete(id("Router"), window)
        locker.lock()
        advanceUntilIdle()
        assertEquals(1, saver.calls.size)
        assertEquals(null, sessions.current.value)
    }

    @Test
    fun `an entry opened during the undo window stays open when the delete is saved`() = runTest(dispatcher) {
        vm.delete(id("Router"), window)
        vm.openEntry(id("Example Mail"))
        runCurrent()
        assertEquals("Example Mail", vm.uiState.value!!.openEntry?.title)
        advanceUntilIdle()
        assertEquals(1, saver.calls.size)
        assertEquals("Example Mail", vm.uiState.value!!.openEntry?.title)
    }

    @Test
    fun `Enter during the undo window opens no deleted entry, then or after the save`() = runTest(dispatcher) {
        vm.delete(id("Router"), window)
        vm.setQuery("router")
        vm.openSingleResult()
        runCurrent()
        assertEquals(null, vm.uiState.value!!.openEntry)
        advanceUntilIdle()
        assertEquals(1, saver.calls.size)
        assertEquals(null, vm.uiState.value!!.openEntry)
    }

    @Test
    fun `Undo brings an entry back with its match reason, and into One-time codes`() = runTest(dispatcher) {
        vm.delete(id("Example Mail"), window)
        vm.setQuery("a-1234")
        runCurrent()
        assertEquals(emptyList<String?>(), shown())
        vm.undoDeletes()
        runCurrent()
        assertEquals(listOf<String?>("Example Mail"), shown())
        assertEquals(1, vm.uiState.value!!.matches.size)
        vm.setQuery("")
        vm.selectView(VaultView.OneTimeCodes)
        vm.delete(id("Example Mail"), window)
        runCurrent()
        assertEquals(emptyList<String?>(), shown())
        assertEquals(VaultView.OneTimeCodes, vm.uiState.value!!.selectedView)
        vm.undoDeletes()
        runCurrent()
        assertEquals(listOf<String?>("Example Mail"), shown())
    }

    @Test
    fun `Add in an emptied vault goes to the top level, as its title says`() = runTest(dispatcher) {
        val group = sessions.current.value!!.session.index.views().filterIsInstance<VaultView.Group>().first { it.label == "Banking" }
        vm.selectView(group)
        runCurrent()
        assertEquals(group.id, vm.addTarget())
        for (row in sessions.current.value!!.session.index.rows(VaultView.All, "")) vm.delete(row.id, window)
        runCurrent()
        assertTrue(vm.uiState.value!!.vaultEmpty)
        assertEquals(null, vm.addTarget())
        advanceUntilIdle()
        assertEquals(null, vm.addTarget())
    }

    @Test
    fun `the query and the selected group stay when a delete is saved`() = runTest(dispatcher) {
        val group = sessions.current.value!!.session.index.views().filterIsInstance<VaultView.Group>().first { it.label == "Banking" }
        vm.selectView(group)
        vm.setQuery("mail")
        vm.delete(id("Router"), window)
        advanceUntilIdle()
        assertEquals(1, saver.calls.size)
        assertEquals("mail", vm.uiState.value!!.query)
        assertEquals(group, vm.uiState.value!!.selectedView)
    }

    @Test
    fun `One-time codes stays chosen and listed once its last entry is deleted`() = runTest(dispatcher) {
        fun count() = vm.uiState.value!!.menu.single { it.view == VaultView.OneTimeCodes }.count
        vm.selectView(VaultView.OneTimeCodes)
        runCurrent()
        assertEquals(listOf("Example Mail"), shown())
        assertEquals(1, count())
        vm.delete(id("Example Mail"), window)
        runCurrent()
        assertEquals(0, count())
        advanceUntilIdle()
        assertEquals(1, saver.calls.size)
        assertEquals(VaultView.OneTimeCodes, vm.uiState.value!!.selectedView)
        assertEquals(0, count())
        vm.selectView(VaultView.All)
        runCurrent()
        assertTrue(vm.uiState.value!!.menu.none { it.view == VaultView.OneTimeCodes })
    }

    @Test
    fun `a new entry goes to the selected group, else to the top level`() = runTest(dispatcher) {
        val views = sessions.current.value!!.session.index.views()
        val group = views.filterIsInstance<VaultView.Group>().first()
        vm.selectView(group)
        assertEquals(group.id, vm.addTarget())
        vm.selectView(VaultView.All)
        assertEquals(null, vm.addTarget())
        for (view in listOf(VaultView.RecycleBin, VaultView.OneTimeCodes, VaultView.Expired)) {
            vm.selectView(view)
            assertEquals("$view", null, vm.addTarget())
        }
        vm.selectView(group)
        vm.setQuery("mail")
        assertEquals("a search shows entries from every group", null, vm.addTarget())
    }

}
