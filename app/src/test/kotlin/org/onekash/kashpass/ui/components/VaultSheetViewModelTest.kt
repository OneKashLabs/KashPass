package org.onekash.kashpass.ui.components

import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.platform.RememberedVault
import org.onekash.kashpass.platform.RemoveResult
import org.onekash.kashpass.platform.shownName
import org.onekash.kashpass.testing.FakeVaultFiles
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class VaultSheetViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val time = Instant.ofEpochSecond(1_800_000_000)
    private val files = FakeVaultFiles().apply {
        vault = RememberedVault(A, "a.kdbx")
        others = listOf(RememberedVault(B, "b.kdbx"), RememberedVault(C, "c.kdbx"))
    }
    private val saving = MutableStateFlow(false)
    private val sheet by lazy { VaultSheetViewModel(files, saving) }
    private val state get() = sheet.state.value
    private fun row(location: String) = state.rows.single { it.location == location }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the current vault is first, marked and can't be removed`() = runTest(dispatcher) {
        sheet.open()
        advanceUntilIdle()
        assertTrue(state.open && state.full)
        assertEquals(listOf(A, B, C), state.rows.map { it.location })
        assertEquals(listOf(true, false, false), state.rows.map { it.selected })
        assertEquals(listOf(false, true, true), state.rows.map { it.removable })
    }

    @Test
    fun `with a session-only file open no vault is marked and the current one switches`() = runTest(dispatcher) {
        sheet.open(noneMarked = true)
        advanceUntilIdle()
        assertTrue(state.rows.none { it.selected })
        assertFalse(state.rows.first().removable)
        assertTrue(sheet.take(A))
    }

    @Test
    fun `a tap on a vault closes the sheet and counts once, one on the marked vault doesn't switch`() = runTest(dispatcher) {
        sheet.open()
        assertTrue(sheet.take(B))
        assertFalse("a second tap", sheet.take(B))
        advanceUntilIdle()
        assertFalse(state.open)
        sheet.open()
        assertFalse(sheet.take(A))
        advanceUntilIdle()
        assertFalse(state.open)
    }

    @Test
    fun `asking removes nothing, and cancel, closing and opening again clear the question`() = runTest(dispatcher) {
        sheet.open()
        for (clear in listOf(sheet::cancel, sheet::close)) {
            sheet.ask(B)
            advanceUntilIdle()
            assertEquals(Question(unverified = false, failed = false), row(B).question)
            clear()
            advanceUntilIdle()
            assertTrue(state.rows.all { it.question == null })
            sheet.open()
        }
        sheet.remove()
        advanceUntilIdle()
        assertTrue("nothing asked, nothing removed", files.removals.isEmpty())
    }

    @Test
    fun `the current vault is not asked about`() = runTest(dispatcher) {
        sheet.open()
        sheet.ask(A)
        advanceUntilIdle()
        assertTrue(state.rows.all { it.question == null })
    }

    @Test
    fun `a vault whose last save is unverified gets its own question`() = runTest(dispatcher) {
        files.pendingSaves = setOf(B)
        sheet.open()
        sheet.ask(B)
        advanceUntilIdle()
        assertEquals(true, row(B).question?.unverified)
        sheet.ask(C)
        advanceUntilIdle()
        assertEquals(false, row(C).question?.unverified)
        assertEquals("one question at a time", null, row(B).question)
    }

    @Test
    fun `Remove runs once, blocks the rows while it runs, then the row is gone and there is room`() = runTest(dispatcher) {
        files.removeGate = CompletableDeferred()
        sheet.open()
        sheet.ask(B)
        sheet.remove()
        sheet.remove()
        advanceUntilIdle()
        assertTrue(state.removing)
        assertFalse("no switch while it runs", sheet.take(C))
        sheet.cancel()
        advanceUntilIdle()
        assertTrue("Cancel comes too late", row(B).question != null)
        files.removeGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(B), files.removals)
        assertEquals(listOf(A, C), state.rows.map { it.location })
        assertFalse(state.removing || state.full)
        assertTrue("two are left", state.open)
    }

    @Test
    fun `removing down to one vault closes the sheet`() = runTest(dispatcher) {
        files.others = listOf(RememberedVault(B, "b.kdbx"))
        sheet.open()
        sheet.ask(B)
        sheet.remove()
        advanceUntilIdle()
        assertFalse(state.open)
    }

    @Test
    fun `a failed removal says so in the row, and a second try can finish it`() = runTest(dispatcher) {
        files.removeResult = RemoveResult.Failed
        sheet.open()
        sheet.ask(B)
        sheet.remove()
        advanceUntilIdle()
        assertEquals(true, row(B).question?.failed)
        assertFalse(state.removing)
        files.removeResult = RemoveResult.Removed
        sheet.remove()
        advanceUntilIdle()
        assertEquals(listOf(B, B), files.removals)
        assertEquals(listOf(A, C), state.rows.map { it.location })
    }

    @Test
    fun `a removal goes on when the sheet closes, and the next opening shows it, or once that it failed`() = runTest(dispatcher) {
        files.removeResult = RemoveResult.Failed
        files.removeGate = CompletableDeferred()
        saving.value = true
        sheet.open()
        sheet.ask(B)
        sheet.remove()
        sheet.close()
        sheet.open()
        advanceUntilIdle()
        assertTrue("the row says what is going on", row(B).question != null && state.waiting)
        saving.value = false
        advanceUntilIdle()
        assertTrue(state.removing)
        assertFalse("no save runs now", state.waiting)
        sheet.close()
        files.removeGate!!.complete(Unit)
        advanceUntilIdle()
        assertFalse(state.removing)
        sheet.open()
        advanceUntilIdle()
        assertEquals(true, row(B).question?.failed)
        sheet.close()
        sheet.open()
        advanceUntilIdle()
        assertTrue(state.rows.all { it.question == null })
    }

    @Test
    fun `Remove waits until no save runs`() = runTest(dispatcher) {
        saving.value = true
        sheet.open()
        sheet.ask(B)
        sheet.remove()
        advanceUntilIdle()
        assertTrue(files.removals.isEmpty())
        assertTrue(state.removing)
        saving.value = false
        advanceUntilIdle()
        assertEquals(listOf(B), files.removals)
    }

    @Test
    fun `Open another vault counts once, and not while the list is full`() = runTest(dispatcher) {
        sheet.open()
        assertFalse(sheet.takeOpenAnother())
        files.others = listOf(RememberedVault(B, "b.kdbx"))
        assertTrue(sheet.takeOpenAnother())
        assertFalse(sheet.takeOpenAnother())
    }

    @Test
    fun `only vaults that share a name, letter case ignored, say when they were last opened`() = runTest(dispatcher) {
        files.vault = RememberedVault(A, "Vault.kdbx", openedAt = time)
        files.others = listOf(RememberedVault(B, "vault.KDBX"), RememberedVault(C, "c.kdbx", openedAt = time))
        sheet.open()
        advanceUntilIdle()
        assertEquals(listOf(LastOpened(time), LastOpened(null), null), state.rows.map { it.lastOpened })
    }

    @Test
    fun `names that look the same say when they were last opened`() = runTest(dispatcher) {
        val names = listOf("Vault\u00E9.kdbx ", "Vault\u00E9.kdbx\u00A0", "Vault\u00E9\uFE0F.kdbx", "Vault\u00E9.kdbx\uDB40\uDC61", "Vaulte\u0301.kdbx", "\uFF36ault\u00E9.kdbx")
        for (name in names) {
            files.vault = RememberedVault(A, "Vault\u00E9.kdbx", openedAt = time)
            files.others = listOf(RememberedVault(B, shownName(name)))
            sheet.open()
            advanceUntilIdle()
            assertEquals(name, listOf(LastOpened(time), LastOpened(null)), state.rows.map { it.lastOpened })
        }
    }

    private companion object {
        const val A = "content://a"
        const val B = "content://b"
        const val C = "content://c"
    }
}
