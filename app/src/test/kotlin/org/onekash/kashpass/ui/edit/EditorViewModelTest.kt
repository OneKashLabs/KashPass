package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import java.time.Instant
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.session.SaveCoordinator
import org.onekash.kashpass.session.SessionHolder
import org.onekash.kashpass.session.Unlocked
import org.onekash.kashpass.testing.FakeGeneratorOptionsStore
import org.onekash.kashpass.vault.edit.EntryEdits
import org.onekash.kashpass.vault.edit.EntryGroups
import org.onekash.kashpass.vault.edit.Place
import org.onekash.kashpass.vault.generate.CharacterSet
import org.onekash.kashpass.vault.generate.GeneratorKind
import org.onekash.kashpass.vault.generate.GeneratorOptions
import org.onekash.kashpass.vault.index.VaultView
import org.onekash.kashpass.vault.open.OpenResult
import org.onekash.kashpass.vault.open.RefreshResult
import org.onekash.kashpass.vault.otp.OtpInput
import org.onekash.kashpass.vault.save.SaveResult
import org.onekash.kashpass.vault.storage.StorageFailure
import org.onekash.kashpass.vault.storage.Writability
import org.onekash.kashpass.vault.testing.FakeVaultOpener
import org.onekash.kashpass.vault.testing.FakeVaultSaver
import org.onekash.kashpass.vault.testing.TestVaults
import org.onekash.kashpass.vault.testing.views
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EditorViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val sessions = SessionHolder()
    private val saver = FakeVaultSaver()
    private val opener = FakeVaultOpener()
    private val generatorOptions = FakeGeneratorOptionsStore()
    private val now = Instant.parse("2026-10-20T12:00:00Z")
    private lateinit var unlocked: Unlocked
    private lateinit var vm: EditorViewModel
    private lateinit var coordinator: SaveCoordinator

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val opened = runBlocking { TestVaults.unlock(TestVaults.browserVault(aesRounds = 1_000UL)) }
        unlocked = Unlocked(TestVaults.LOCATION, opened.session, opened.kdf, false)
        sessions.set(unlocked)
        coordinator = SaveCoordinator(sessions, saver, opener, CoroutineScope(SupervisorJob() + dispatcher), compute = dispatcher)
        vm = EditorViewModel(sessions, coordinator, generatorOptions, { now }, dispatcher)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun rows() = sessions.current.value!!.session.index.rows(VaultView.All, "")

    private fun id(title: String) = rows().first { it.title == title }.id

    @Test
    fun `adding starts with the default user name, an empty password and the view's group`() = runTest(dispatcher) {
        val email = (sessions.current.value!!.session.index.views().first { it is VaultView.Group && it.label.contains("Email") } as VaultView.Group).id
        vm.startAdd(email)
        advanceUntilIdle()
        val state = vm.state.value!!
        assertTrue(state.adding)
        assertEquals(email, state.groupId)
        assertEquals("", text())
        assertEquals(GeneratorState(), state.generator)
        assertTrue("the recycle bin is never offered", state.groups.none { it.label == "Recycle Bin" })
        vm.startAdd("no-such-group")
        advanceUntilIdle()
        assertNull(vm.state.value!!.groupId)
    }

    private fun text() = vm.password.text.toString()

    private fun generator() = vm.state.value!!.generator

    // Types into the field as the keyboard does; the screen then reports the change.
    private fun type(value: String) {
        vm.password.setTextAndPlaceCursorAtEnd(value)
        vm.passwordChanged()
    }

    @Test
    fun `generate fills an empty field by the options last used, shows it and offers Copy without Undo`() = runTest(dispatcher) {
        generatorOptions.stored = GeneratorOptions(length = 12, sets = setOf(CharacterSet.DIGITS))
        vm.startAdd(null)
        advanceUntilIdle()
        vm.generate()
        val first = text()
        assertTrue(first, first.matches(Regex("[0-9]{12}")))
        assertEquals(GeneratorState(generatorOptions.stored, shown = true, canCopy = true), generator())
        vm.generate()
        assertNotEquals(first, text())
        assertFalse("there was no old password", generator().canUndo)
    }

    @Test
    fun `opening the options or changing one leaves a saved or typed password alone`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.toggleOptions()
        vm.setOptions { withLength(40) }
        vm.setOptions { toggling(CharacterSet.SYMBOLS) }
        vm.setOptions { copy(kind = GeneratorKind.WORDS) }
        assertEquals("router-pass", text())
        assertTrue(generator().open)
        assertFalse(generator().shown)
        assertFalse(generator().canCopy || generator().canUndo)
        type("typed by hand")
        vm.setOptions { withWords(7) }
        assertEquals("typed by hand", text())
        assertEquals("nothing was generated, so nothing is remembered", emptyList<GeneratorOptions>(), generatorOptions.writes)
    }

    @Test
    fun `after generating, each option change makes a new password until a hand edit`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.generate()
        vm.setOptions { withLength(30) }
        assertEquals(30, text().length)
        val made = text()
        vm.setOptions { withLength(30) }
        assertEquals("the value it has already", made, text())
        type(made + "x")
        vm.setOptions { withLength(12) }
        assertEquals(made + "x", text())
        assertTrue("Copy and Undo stay", generator().canCopy && generator().canUndo)
    }

    @Test
    fun `an option tapped right after typing keeps the typed text`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.generate()
        // The screen has not reported this edit yet.
        vm.password.edit { append("x") }
        val edited = text()
        vm.setOptions { withLength(12) }
        assertEquals(edited, text())
    }

    @Test
    fun `Undo brings back each password that was replaced, hidden, and the editor is unchanged again`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.toggleOptions()
        vm.generate()
        vm.generate()
        type("typed after")
        vm.generate()
        vm.undoGenerate()
        assertEquals("typed after", text())
        assertTrue("the saved one is next", generator().canUndo)
        vm.undoGenerate()
        assertEquals("router-pass", text())
        val state = generator()
        assertFalse(state.open || state.shown || state.canCopy || state.canUndo)
        vm.setOptions { withLength(12) }
        assertEquals("the old password is not a generated one", "router-pass", text())
        vm.requestClose()
        assertNull(vm.state.value)
    }

    @Test
    fun `generating after emptying the field brings back the saved password on Undo`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        type("")
        vm.generate()
        assertTrue(generator().canUndo)
        vm.undoGenerate()
        assertEquals("router-pass", text())
    }

    @Test
    fun `a new entry offers Undo only for a password edited by hand, and no Copy once emptied`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.generate()
        type("")
        assertFalse(generator().canCopy)
        type("mine")
        vm.generate()
        vm.undoGenerate()
        assertEquals("mine", text())
        vm.generate()
        val edited = text() + "!"
        type(edited)
        vm.generate()
        vm.undoGenerate()
        assertEquals(edited, text())
        vm.undoGenerate()
        assertEquals("mine", text())
        assertFalse(generator().canUndo)
    }

    @Test
    fun `a copied password is not replaced by an option change, and Undo brings it back`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.generate()
        vm.copyPassword { true }
        val copied = text()
        vm.setOptions { withLength(30) }
        assertEquals("it may be on a site by now", copied, text())
        vm.generate()
        assertEquals(30, text().length)
        assertTrue(generator().canUndo)
        vm.undoGenerate()
        assertEquals(copied, text())
    }

    @Test
    fun `a copied password stays kept after an edit is undone by hand, a failed second Copy, or emptying the field`() = runTest(dispatcher) {
        val after = listOf<(String) -> Unit>(
            { copied ->
                type(copied + "x")
                type(copied)
            },
            { vm.copyPassword { false } },
            { type("") },
        )
        for (change in after) {
            vm.startAdd(null)
            advanceUntilIdle()
            vm.generate()
            vm.copyPassword { true }
            val copied = text()
            change(copied)
            vm.generate()
            vm.undoGenerate()
            assertEquals(copied, text())
            vm.close()
        }
    }

    @Test
    fun `whatever Copy took last can be brought back after the next generate`() = runTest(dispatcher) {
        // An edited password copied, then cleared; one brought back by Undo, then cleared; one
        // typed over.
        val sequences = listOf<() -> String>(
            {
                type(text() + "!")
                vm.copyPassword { true }
                text().also { type("") }
            },
            {
                vm.copyPassword { true }
                val copied = text()
                vm.generate()
                vm.undoGenerate()
                type("")
                copied
            },
            {
                vm.copyPassword { true }
                text().also { type("typed over") }
            },
        )
        for (sequence in sequences) for (start in listOf({ vm.startAdd(null) }, { vm.startEdit(id("Router")) })) {
            start()
            advanceUntilIdle()
            vm.generate()
            val copied = sequence()
            vm.generate()
            val back = mutableListOf<String>()
            while (generator().canUndo) {
                vm.undoGenerate()
                back += text()
            }
            assertTrue("$copied in $back", copied in back)
            vm.close()
        }
    }

    @Test
    fun `while Reload runs the editor is disabled`() = runTest(dispatcher) {
        saver.result = { vault, prepared -> SaveResult.Conflict(vault, prepared) }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setTitle("Router 2")
        vm.save()
        advanceUntilIdle()
        opener.hold()
        val reload = launch { coordinator.reload() }
        runCurrent()
        coordinator.clearProblem()
        runCurrent()
        assertTrue(vm.state.value!!.saving)
        opener.release()
        reload.join()
        advanceUntilIdle()
        assertFalse(vm.state.value!!.saving)
    }

    @Test
    fun `while Save as copy runs the editor is disabled`() = runTest(dispatcher) {
        saver.result = { vault, prepared -> SaveResult.NotReachable(vault, prepared) }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setTitle("Router 2")
        vm.save()
        advanceUntilIdle()
        saver.hold()
        val copy = launch { coordinator.saveCopy("content://fake/copy") }
        runCurrent()
        coordinator.clearProblem()
        runCurrent()
        assertTrue(vm.state.value!!.saving)
        saver.release()
        copy.join()
        advanceUntilIdle()
        assertFalse(vm.state.value!!.saving)
    }

    @Test
    fun `while a Retry runs the editor is disabled, and a failed one enables it with the edits`() = runTest(dispatcher) {
        saver.result = { vault, prepared -> SaveResult.NotReachable(vault, prepared) }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setTitle("Router 2")
        vm.save()
        advanceUntilIdle()
        saver.hold()
        coordinator.retry()
        // The sheet is swiped away while the retry runs.
        coordinator.clearProblem()
        advanceUntilIdle()
        assertTrue(vm.state.value!!.saving)
        vm.generate()
        assertEquals("router-pass", text())
        saver.release()
        advanceUntilIdle()
        assertFalse(vm.state.value!!.saving)
        assertEquals("Router 2", vm.state.value!!.title)
    }

    @Test
    fun `Copy copies the field, reads copied until the password changes, and can be pressed again`() = runTest(dispatcher) {
        val copies = mutableListOf<String>()
        val copy = { value: String -> copies.add(value) }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.generate()
        vm.copyPassword(copy)
        vm.copyPassword(copy)
        assertEquals(listOf(text(), text()), copies)
        assertEquals(PasswordCopy.COPIED, generator().copyResult)
        // The field reports itself again after a rotation, with the same text.
        vm.passwordChanged()
        assertEquals(PasswordCopy.COPIED, generator().copyResult)
        type(text() + "x")
        assertEquals(PasswordCopy.NONE, generator().copyResult)
        vm.copyPassword { false }
        assertEquals(PasswordCopy.FAILED, generator().copyResult)
        vm.generate()
        assertEquals(PasswordCopy.NONE, generator().copyResult)
        vm.copyPassword(copy)
        vm.undoGenerate()
        assertEquals(PasswordCopy.NONE, generator().copyResult)
    }

    @Test
    fun `the options are remembered when a password is made with them`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.setOptions { withLength(12) }
        vm.generate()
        vm.setOptions { withLength(100) }
        assertEquals(listOf(12, 64), generatorOptions.writes.map { it.length })
        vm.close()
        vm.startAdd(null)
        advanceUntilIdle()
        assertEquals(64, generator().options.length)
        assertEquals("", text())
    }

    @Test
    fun `a refused save keeps Copy and Undo, and nothing changes the password while it runs`() = runTest(dispatcher) {
        saver.result = { vault, _ -> SaveResult.NotWritable(vault, Writability.NO_WRITE_GRANT) }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.generate()
        vm.copyPassword { true }
        val before = generator()
        val made = text()
        vm.save()
        vm.generate()
        vm.setOptions { withLength(12) }
        vm.undoGenerate()
        vm.copyPassword { error("copied while saving") }
        assertEquals(made, text())
        advanceUntilIdle()
        assertNotNull(vm.state.value!!.problem)
        assertEquals(before, generator())
        vm.undoGenerate()
        assertEquals("router-pass", text())
    }

    @Test
    fun `closing and locking wipe the passwords held for Copy and Undo`() = runTest(dispatcher) {
        for (end in listOf({ vm.close() }, { sessions.lock() })) {
            vm.startEdit(id("Router"))
            advanceUntilIdle()
            vm.generate()
            vm.copyPassword { true }
            assertTrue(vm.holdsPasswords)
            end()
            advanceUntilIdle()
            assertNull(vm.state.value)
            assertFalse(vm.holdsPasswords)
        }
    }

    @Test
    fun `the eye shows and hides the password, and a new edit starts hidden`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.toggleShown()
        assertTrue(generator().shown)
        vm.toggleShown()
        assertFalse(generator().shown)
        vm.toggleShown()
        vm.close()
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        assertFalse(generator().shown)
    }

    @Test
    fun `a new entry is saved at once, the editor closes and the session holds it`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.setTitle("Phone account")
        vm.save()
        advanceUntilIdle()
        assertNull(vm.state.value)
        assertEquals(listOf("save" to TestVaults.LOCATION), saver.calls)
        assertTrue(rows().any { it.title == "Phone account" })
    }

    @Test
    fun `a new entry needs a title that isn't blank`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.setNotes("a note")
        for (blank in listOf("", "  ")) {
            vm.setTitle(blank)
            assertTrue(state().blocksSave)
            vm.save()
            advanceUntilIdle()
            assertFalse("the editor stays open", state().saving)
        }
        assertEquals(emptyList<Any>(), saver.calls)
        vm.setTitle("Phone account")
        assertFalse(state().blocksSave)
        vm.save()
        advanceUntilIdle()
        assertTrue(rows().any { it.title == "Phone account" })
    }

    @Test
    fun `an entry with a title keeps one`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        assertFalse(state().blocksSave)
        vm.setTitle(" ")
        assertTrue(state().blocksSave)
        vm.save()
        advanceUntilIdle()
        assertEquals(emptyList<Any>(), saver.calls)
    }

    @Test
    fun `an entry that was untitled is edited without a title`() = runTest(dispatcher) {
        val untitled = rows().first { it.title == null }.id
        vm.startEdit(untitled)
        advanceUntilIdle()
        vm.setNotes("a note")
        vm.setTitle("Router 2")
        vm.setTitle("")
        assertFalse(state().blocksSave)
        vm.save()
        advanceUntilIdle()
        assertNull(vm.state.value)
        assertEquals("a note", EntryEdits.draftOf(document(), untitled)!!.notes)
    }

    @Test
    fun `New entry re-reads the file first and opens on the latest version`() = runTest(dispatcher) {
        val notices = mutableListOf<EditorNotice>()
        backgroundScope.launch { vm.messages.collect { notices += it } }
        runCurrent()
        val desktop = runBlocking { TestVaults.unlock(TestVaults.browserVault(aesRounds = 1_000UL)) }
        opener.refreshResult = { RefreshResult.Reloaded(desktop) }
        vm.startAdd("group-gone-in-the-new-version")
        advanceUntilIdle()
        runCurrent()
        assertTrue("refresh" in opener.calls)
        assertEquals(listOf(EditorNotice.UPDATED), notices)
        assertTrue(sessions.current.value!!.session === desktop.session)
        assertNull("a group missing in the latest version falls back to the top level", vm.state.value!!.groupId)
    }

    @Test
    fun `New entry on an unreadable file reports it, and after a timeout Try again checks again`() = runTest(dispatcher) {
        val notices = mutableListOf<EditorNotice>()
        backgroundScope.launch { vm.messages.collect { notices += it } }
        runCurrent()
        opener.refreshResult = { RefreshResult.Failed(OpenResult.Unreadable(StorageFailure.IO_FAILURE)) }
        vm.startAdd(null)
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf(EditorNotice.CHECK_FAILED), notices)
        assertNull(vm.state.value)
        opener.refreshResult = { RefreshResult.Failed(OpenResult.Unreadable(StorageFailure.TIMED_OUT)) }
        vm.startAdd(null)
        advanceUntilIdle()
        runCurrent()
        assertEquals(EditorNotice.TIMED_OUT, notices.last())
        opener.refreshResult = { RefreshResult.Unchanged }
        vm.retryCheck()
        advanceUntilIdle()
        assertTrue(vm.state.value!!.adding)
    }

    @Test
    fun `a second New entry tap while the check runs is ignored`() = runTest(dispatcher) {
        vm.startAdd(null)
        vm.startAdd(null)
        advanceUntilIdle()
        assertEquals(1, opener.calls.count { it == "refresh" })
        assertTrue(vm.state.value!!.adding)
    }

    @Test
    fun `closing an unchanged editor closes at once`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.requestClose()
        assertNull(vm.state.value)
        vm.startAdd(null)
        advanceUntilIdle()
        vm.requestClose()
        assertNull(vm.state.value)
    }

    @Test
    fun `closing after a change offers Discard first and the second close discards`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setNotes("changed")
        vm.requestClose()
        assertTrue(vm.state.value!!.discardConfirm)
        assertEquals("changed", vm.state.value!!.notes)
        vm.requestClose()
        assertNull(vm.state.value)
        assertTrue(saver.calls.isEmpty())
        assertEquals("", vm.password.text.toString())
    }

    @Test
    fun `a password or generated change counts, and undoing the edit by hand does not`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.password.edit { append("x") }
        vm.requestClose()
        assertTrue(vm.state.value!!.discardConfirm)
        vm.close()

        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setTitle("Other")
        vm.setTitle("Router")
        vm.requestClose()
        assertNull("the fields match the entry again", vm.state.value)

        vm.startAdd(null)

        advanceUntilIdle()
        vm.generate()
        vm.requestClose()
        assertTrue("a regenerated password is a change", vm.state.value!!.discardConfirm)
    }

    @Test
    fun `close requests are ignored while a save runs, and a refused save keeps the confirm`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setNotes("changed")
        saver.result = { vault, _ -> SaveResult.NotWritable(vault, Writability.NO_WRITE_GRANT) }
        vm.save()
        assertTrue(vm.state.value!!.saving)
        vm.requestClose()
        assertFalse(vm.state.value!!.discardConfirm)
        advanceUntilIdle()
        assertNotNull(vm.state.value!!.problem)
        vm.requestClose()
        assertTrue("the edit is still unsaved", vm.state.value!!.discardConfirm)
    }

    @Test
    fun `the dismiss rule blocks while saving, dismisses clean forms and confirms dirty ones once`() {
        assertEquals(EditorDismiss.BLOCKED, resolveEditorDismiss(saving = true, hasChanges = true, confirmShowing = true))
        assertEquals(EditorDismiss.DISMISS, resolveEditorDismiss(saving = false, hasChanges = false, confirmShowing = false))
        assertEquals(EditorDismiss.SHOW_CONFIRM, resolveEditorDismiss(saving = false, hasChanges = true, confirmShowing = false))
        assertEquals(EditorDismiss.DISMISS, resolveEditorDismiss(saving = false, hasChanges = true, confirmShowing = true))
    }

    @Test
    fun `an edit with nothing changed closes without saving`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        assertEquals("Router", vm.state.value!!.title)
        assertEquals("router-pass", vm.password.text.toString())
        vm.save()
        advanceUntilIdle()
        assertNull(vm.state.value)
        assertTrue(saver.calls.isEmpty())
    }

    @Test
    fun `a title edit keeps a protected password holding a character XML can't carry as text`() = runTest(dispatcher) {
        val entry = "<Entry><UUID>AAAAAAAAAAAAAAAAAAAAAQ==</UUID>" +
            "<String><Key>Title</Key><Value>Control</Value></String>" +
            "<String><Key>Password</Key><Value Protected=\"True\">{{p:ab\u0001c}}</Value></String></Entry>"
        val opened = runBlocking { TestVaults.unlock(TestVaults.rawXmlVault(TestVaults.keePassXml(entries = entry))) }
        sessions.set(Unlocked(TestVaults.LOCATION, opened.session, opened.kdf, false))
        vm.startEdit(id("Control"))
        advanceUntilIdle()
        assertEquals("ab\u0001c", vm.password.text.toString())
        vm.setTitle("Control 2")
        vm.save()
        advanceUntilIdle()
        val document = sessions.current.value!!.session.opened.document
        val draft = org.onekash.kashpass.vault.edit.EntryEdits.draftOf(document, id("Control 2"))!!
        assertEquals("ab\u0001c", draft.password.reveal())
    }

    @Test
    fun `the editor shows and saves field references as stored`() = runTest(dispatcher) {
        val opened = runBlocking { TestVaults.unlock(TestVaults.referenceVault()) }
        sessions.set(Unlocked(TestVaults.LOCATION, opened.session, opened.kdf, false))
        vm.startEdit(id("Reference Holder"))
        advanceUntilIdle()
        assertEquals("{REF:U@T:Example Bank}", vm.state.value!!.userName)
        assertEquals("{REF:P@I:${TestVaults.refHex(11)}}", vm.password.text.toString())
        vm.setTitle("Reference Holder 2")
        vm.save()
        advanceUntilIdle()
        val document = sessions.current.value!!.session.opened.document
        val draft = org.onekash.kashpass.vault.edit.EntryEdits.draftOf(document, id("Reference Holder 2"))!!
        assertEquals("{REF:U@T:Example Bank}", draft.userName)
        assertEquals("{REF:P@I:${TestVaults.refHex(11)}}", draft.password.reveal())
        assertEquals("https://{REF:U@T:Example Bank}.example", draft.url)
        assertEquals("pw {REF:P@T:Example Bank} and {S:Account}", draft.notes)
    }

    @Test
    fun `a changed edit is saved and reported`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setTitle("Home router")
        vm.save()
        advanceUntilIdle()
        assertNull(vm.state.value)
        // The browser collects only once the editor has closed.
        assertEquals(SaveNotice.Saved, vm.saved.first())
        assertTrue(rows().any { it.title == "Home router" })
        assertEquals(1, saver.saved.size)
    }

    private fun document() = sessions.current.value!!.session.opened.document
    private fun groupId(label: String) = EntryEdits.groups(document()).first { it.label == label }.id
    private fun place(title: String) = EntryGroups.placeOf(document(), id(title))
    private fun state() = vm.state.value!!

    @Test
    fun `editing shows the entry's group and tags, and changing neither saves nothing`() = runTest(dispatcher) {
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        val before = place("Example Mail") as Place.InGroup
        assertEquals(before.id, state().groupId)
        assertTrue(state().groups.any { it.isTopLevel })
        assertFalse(state().inRecycleBin)
        val tags = state().tags
        vm.changeTags { open().typed("brand new,").remove("brand new") }
        assertEquals(tags.applied, state().tags.applied)
        vm.selectGroup(before.id)
        vm.changeTags { cancel() }
        vm.requestClose()
        assertNull("nothing changed", vm.state.value)
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        vm.selectGroup(before.id)
        vm.save()
        advanceUntilIdle()
        assertNull(vm.state.value)
        assertEquals(0, saver.saved.size)
    }

    @Test
    fun `another group moves the entry in the same save as its changed fields, and the notice names it`() = runTest(dispatcher) {
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        val target = EntryEdits.groups(document()).first { !it.isTopLevel && it.id != state().groupId }
        vm.setTitle("Moved mail")
        vm.changeTags { open().typed("home").commit() }
        vm.selectGroup(target.id)
        vm.save()
        advanceUntilIdle()
        assertEquals(1, saver.saved.size)
        assertEquals(Place.InGroup(target.id), place("Moved mail"))
        assertEquals(listOf("home", "personal"), EntryEdits.draftOf(document(), id("Moved mail"))!!.tags)
        assertEquals(SaveNotice.SavedIn(target.label), vm.saved.first())
    }

    @Test
    fun `an entry moves to the top level, and picking it again there saves nothing`() = runTest(dispatcher) {
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        vm.selectGroup(null)
        vm.save()
        advanceUntilIdle()
        assertEquals(Place.InGroup(null), place("Example Mail"))
        assertEquals(SaveNotice.SavedIn(null), vm.saved.first())
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        assertNull(state().groupId)
        vm.selectGroup(null)
        vm.save()
        advanceUntilIdle()
        assertEquals(1, saver.saved.size)
    }

    @Test
    fun `a new group is made only by the save, also from a name and a tag typed but not confirmed`() = runTest(dispatcher) {
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        vm.openGroupName()
        vm.typeGroupName(" Travel ")
        vm.changeTags { open().typed("half typed") }
        assertEquals("nothing is saved yet", 0, saver.saved.size)
        vm.save()
        advanceUntilIdle()
        assertEquals(Place.InGroup(groupId("Travel")), place("Example Mail"))
        assertEquals(listOf("half typed", "personal"), EntryEdits.draftOf(document(), id("Example Mail"))!!.tags)
        assertEquals(SaveNotice.SavedIn("Travel"), vm.saved.first())
        assertEquals(1, saver.saved.size)
    }

    @Test
    fun `a new entry goes into a new group`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.setTitle("Hotel")
        vm.openGroupName()
        vm.typeGroupName("Travel")
        vm.confirmGroupName()
        assertEquals("Travel" to null, state().newGroup to state().groupName)
        vm.save()
        advanceUntilIdle()
        assertEquals(Place.InGroup(groupId("Travel")), place("Hotel"))
        assertEquals(SaveNotice.SavedIn("Travel"), vm.saved.first())
    }

    @Test
    fun `a taken group name picks that group, a blank one and cancel keep the choice before`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        val email = EntryEdits.groups(document()).first { it.depth == 1 }
        vm.openGroupName()
        vm.typeGroupName(email.label.uppercase())
        assertEquals(email, state().groupNamed)
        vm.confirmGroupName()
        assertEquals(email.id, state().groupId)
        assertNull(state().newGroup)
        for (blank in listOf("", "  ", "\u0001")) {
            vm.openGroupName()
            vm.typeGroupName(blank)
            vm.confirmGroupName()
            assertEquals(Triple(email.id, null, null), Triple(state().groupId, state().newGroup, state().groupName))
        }
        vm.openGroupName()
        vm.typeGroupName("Travel")
        vm.confirmGroupName()
        vm.openGroupName()
        assertEquals("the chosen name can be changed", "Travel", state().groupName)
        vm.typeGroupName("Trips")
        vm.cancelGroupName()
        assertEquals("Travel", state().newGroup)
        vm.selectGroup(email.id)
        assertNull(state().newGroup)
    }

    @Test
    fun `opening one inline field confirms what was typed in the other`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.openGroupName()
        vm.typeGroupName("Travel")
        vm.changeTags { open() }
        assertEquals("Travel" to null, state().newGroup to state().groupName)
        vm.changeTags { open().typed("trip") }
        vm.openGroupName()
        assertEquals(listOf("trip") to null, state().tags.applied to state().tags.input)
    }

    @Test
    fun `back closes an open inline field and drops its text before it closes the editor`() = runTest(dispatcher) {
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        vm.openGroupName()
        vm.typeGroupName("Travel")
        vm.back()
        // The field sends its text again as it leaves the screen.
        vm.typeGroupName("Travel")
        assertNull(state().groupName)
        vm.changeTags { open().typed("trip") }
        vm.back()
        vm.changeTags { typed("trip") }
        assertNull(state().tags.input)
        assertFalse(state().discardConfirm)
        vm.back()
        assertNull(vm.state.value)
    }

    @Test
    fun `a changed group, a typed group name and changed or typed tags ask before closing`() = runTest(dispatcher) {
        val edits = listOf<() -> Unit>(
            { vm.selectGroup(null) },
            { vm.openGroupName(); vm.typeGroupName("Travel") },
            { vm.changeTags { open().typed("trip") } },
            { vm.changeTags { add("trip") } },
        )
        for ((i, edit) in edits.withIndex()) {
            vm.startEdit(id("Example Mail"))
            advanceUntilIdle()
            edit()
            vm.requestClose()
            assertTrue("$i", state().discardConfirm)
            vm.close()
        }
        assertEquals("closing makes no group", 0, saver.saved.size)
    }

    @Test
    fun `a removed tag asks before closing, and one removed and added again does not`() = runTest(dispatcher) {
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        vm.changeTags { add("trip") }
        vm.save()
        advanceUntilIdle()
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        val (first, second) = state().tags.applied
        vm.changeTags { remove(first) }
        vm.requestClose()
        assertTrue(state().discardConfirm)
        vm.close()
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        vm.changeTags { remove(first).add(first) }
        assertEquals(listOf(second, first), state().tags.applied)
        vm.requestClose()
        assertNull(vm.state.value)
    }

    @Test
    fun `an entry gone from the open vault when Save runs is reported`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setTitle("Home router")
        val other = TestVaults.unlock(TestVaults.bytes())
        sessions.set(Unlocked(TestVaults.LOCATION, other.session, other.kdf, false))
        vm.save()
        advanceUntilIdle()
        assertNull(vm.state.value)
        assertEquals(SaveNotice.EntryGone, vm.saved.first())
        assertEquals(0, saver.saved.size)
    }

    @Test
    fun `a save that ends under a lock leaves no notice for the next unlock`() = runTest(dispatcher) {
        // Resumes in place when already on it, as the main thread's immediate dispatcher does: the
        // lock that waits for the save then runs before the editor sees the save's result.
        val immediate = object : CoroutineDispatcher() {
            private var here = false
            override fun isDispatchNeeded(context: CoroutineContext) = !here
            override fun dispatch(context: CoroutineContext, block: Runnable) = dispatcher.dispatch(context) {
                here = true
                try { block.run() } finally { here = false }
            }
        }
        Dispatchers.setMain(immediate)
        val scope = CoroutineScope(SupervisorJob() + immediate)
        coordinator = SaveCoordinator(sessions, saver, opener, scope, compute = dispatcher)
        vm = EditorViewModel(sessions, coordinator, generatorOptions, { now }, dispatcher)
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setTitle("Home router")
        saver.hold()
        vm.save()
        advanceUntilIdle()
        scope.launch {
            coordinator.settle(coordinator.runningSave())
            sessions.lock()
        }
        saver.release()
        advanceUntilIdle()
        assertEquals(1, saver.saved.size)
        assertNull(sessions.current.value)
        val late = mutableListOf<SaveNotice>()
        backgroundScope.launch { vm.saved.collect { late += it } }
        runCurrent()
        assertEquals(emptyList<SaveNotice>(), late)
    }

    @Test
    fun `an entry in the recycle bin stays there`() = runTest(dispatcher) {
        val gone = sessions.current.value!!.session.index.rows(VaultView.RecycleBin, "").first()
        vm.startEdit(gone.id)
        advanceUntilIdle()
        assertTrue(state().inRecycleBin)
        vm.setTitle("Still gone")
        vm.save()
        advanceUntilIdle()
        assertEquals(1, saver.saved.size)
        val row = sessions.current.value!!.session.index.rows(VaultView.RecycleBin, "").first { it.title == "Still gone" }
        assertEquals(Place.InRecycleBin, EntryGroups.placeOf(document(), row.id))
        assertEquals(SaveNotice.Saved, vm.saved.first())
    }

    @Test
    fun `a move saved by Retry names its group, and a lock drops a notice nobody read`() = runTest(dispatcher) {
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        val works = saver.result
        saver.result = { vault, prepared -> SaveResult.NotReachable(vault, prepared) }
        vm.selectGroup(null)
        vm.save()
        advanceUntilIdle()
        assertNotNull(state().problem)
        saver.result = works
        coordinator.retry()
        advanceUntilIdle()
        assertNull(vm.state.value)
        assertEquals(SaveNotice.SavedIn(null), vm.saved.first())
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        vm.setTitle("x")
        vm.save()
        advanceUntilIdle()
        sessions.lock()
        advanceUntilIdle()
        val late = mutableListOf<SaveNotice>()
        backgroundScope.launch { vm.saved.collect { late += it } }
        runCurrent()
        assertEquals(emptyList<SaveNotice>(), late)
    }

    @Test
    fun `a file changed elsewhere reloads before editing, or reports the entry gone`() = runTest(dispatcher) {
        val notices = mutableListOf<EditorNotice>()
        backgroundScope.launch { vm.messages.collect { notices += it } }
        runCurrent()
        val router = id("Router")
        // The "desktop" renamed Router; the refresh hands back that version.
        val desktop = runBlocking { TestVaults.unlock(TestVaults.browserVault(aesRounds = 1_000UL)) }
        opener.refreshResult = { RefreshResult.Reloaded(desktop) }
        val desktopRouter = desktop.session.index.rows(VaultView.All, "").first { it.title == "Router" }.id
        vm.startEdit(desktopRouter)
        advanceUntilIdle()
        // advanceUntilIdle leaves work that only background coroutines (the collector) have.
        runCurrent()
        assertEquals(listOf(EditorNotice.UPDATED), notices)
        assertNotNull(vm.state.value)
        notices.clear()
        vm.close()
        val again = runBlocking { TestVaults.unlock(TestVaults.browserVault(aesRounds = 1_000UL)) }
        opener.refreshResult = { RefreshResult.Reloaded(again) }
        vm.startEdit(router)
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf(EditorNotice.ENTRY_GONE), notices)
        assertNull(vm.state.value)
        opener.refreshResult = { RefreshResult.Failed(OpenResult.WrongPassword) }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        runCurrent()
        assertEquals(EditorNotice.CHECK_FAILED, notices.last())
    }

    @Test
    fun `an edit check the file doesn't answer in time says so, and Try again checks again`() = runTest(dispatcher) {
        val notices = mutableListOf<EditorNotice>()
        backgroundScope.launch { vm.messages.collect { notices += it } }
        runCurrent()
        opener.refreshResult = { RefreshResult.Failed(OpenResult.Unreadable(StorageFailure.TIMED_OUT)) }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf(EditorNotice.TIMED_OUT), notices)
        assertNull(vm.state.value)
        opener.refreshResult = { RefreshResult.Unchanged }
        vm.retryCheck()
        advanceUntilIdle()
        assertEquals("Router", vm.state.value!!.title)
    }

    @Test
    fun `a refused save keeps the editor open with the reason`() = runTest(dispatcher) {
        saver.result = { vault, _ -> SaveResult.NotWritable(vault, Writability.NO_WRITE_GRANT) }
        vm.startAdd(null)
        advanceUntilIdle()
        vm.setTitle("Keep me")
        vm.save()
        advanceUntilIdle()
        val state = vm.state.value!!
        assertFalse(state.saving)
        assertEquals(Writability.NO_WRITE_GRANT, (state.problem as SaveResult.NotWritable).reason)
        assertEquals("Keep me", state.title)
    }

    @Test
    fun `a save that throws keeps the editor open with the edits and reports it`() = runTest(dispatcher) {
        saver.result = { _, _ -> throw IllegalStateException("unexpected") }
        vm.startAdd(null)
        advanceUntilIdle()
        vm.setTitle("Keep me")
        vm.save()
        advanceUntilIdle()
        val state = vm.state.value!!
        assertFalse(state.saving)
        assertTrue(state.problem is SaveResult.UnexpectedError)
        assertEquals("Keep me", state.title)
    }

    @Test
    fun `controls report saving while a save runs`() = runTest(dispatcher) {
        saver.hold()
        vm.startAdd(null)
        advanceUntilIdle()
        vm.setTitle("Phone account")
        vm.save()
        runCurrent()
        assertTrue(vm.state.value!!.saving)
        vm.save()
        runCurrent()
        assertEquals("a second save waits for the first", 1, saver.calls.size)
        saver.release()
        advanceUntilIdle()
        assertNull(vm.state.value)
    }

    @Test
    fun `a lock while the edit is being built drops the save without a crash`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.setTitle("Too late")
        vm.save()
        // The edit is built on the compute dispatcher; the lock lands before it finishes.
        sessions.lock()
        advanceUntilIdle()
        assertNull(vm.state.value)
        assertTrue(saver.calls.isEmpty())
    }

    @Test
    fun `a lock discards the edit and wipes the password field`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setTitle("unsaved")
        sessions.lock()
        advanceUntilIdle()
        assertNull(vm.state.value)
        assertEquals("", vm.password.text.toString())
        assertTrue(saver.calls.isEmpty())
    }

    // The one-time code of [title]'s entry as the session's index reads it.
    private fun codeOf(title: String) = sessions.current.value!!.session.index.details(id(title))!!.oneTimeCode

    private fun typeKey(text: String) {
        vm.otpKey.setTextAndPlaceCursorAtEnd(text)
        vm.otpKeyChanged()
    }

    @Test
    fun `an entry with an otp link shows its code's settings and the field a new key replaces`() = runTest(dispatcher) {
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        val otp = vm.state.value!!.otp
        assertEquals(OtpSummary(6, 30), otp.current)
        assertEquals(listOf("otp"), otp.replaces)
        assertTrue(otp.hasKeyFields)
        assertFalse(otp.keyOpen)
    }

    @Test
    fun `a typed key is checked as it changes, and Save writes it and reports the set-up entry`() = runTest(dispatcher) {
        val setUps = mutableListOf<String>()
        backgroundScope.launch { vm.codeSetUp.collect { setUps += it } }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("jbsw y3dp ehpk 3pxp")
        assertTrue(vm.state.value!!.otp.keyValid)
        vm.setOtpDigits(8)
        vm.save()
        advanceUntilIdle()
        runCurrent()
        assertNull(vm.state.value)
        assertEquals(listOf(id("Router")), setUps)
        val code = codeOf("Router") as org.onekash.kashpass.vault.otp.OtpReading.Code
        assertEquals("TimeOtp-Secret-Base32", code.keyField)
        assertEquals("JBSWY3DPEHPK3PXP", code.keyText.reveal())
        assertEquals(8, code.spec.digits)
        assertEquals("", vm.otpKey.text.toString())
    }

    @Test
    fun `an invalid key names the character and blocks Save, and a blank one changes nothing`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("J")
        assertEquals(OtpInput.Problem.TOO_SHORT, vm.state.value!!.otp.keyProblem!!.problem)
        typeKey("JBSW0")
        val problem = vm.state.value!!.otp.keyProblem!!
        assertEquals(OtpInput.Problem.BAD_CHARACTER, problem.problem)
        assertEquals('0', problem.character)
        assertEquals(listOf('O'), problem.likely)
        assertTrue(vm.state.value!!.otp.blocksSave)
        vm.save()
        advanceUntilIdle()
        assertTrue(saver.calls.isEmpty())
        typeKey("otpauth://totp/x?secret=")
        assertEquals(OtpInput.Problem.EMPTY_KEY, vm.state.value!!.otp.keyProblem!!.problem)
        typeKey("otpauth://hotp/x?secret=JBSWY3DPEHPK3PXP&counter=1")
        assertEquals(OtpInput.Problem.HOTP, vm.state.value!!.otp.keyProblem!!.problem)
        typeKey("  ")
        assertFalse(vm.state.value!!.otp.blocksSave)
        assertFalse(vm.state.value!!.otp.changes)
        vm.save()
        advanceUntilIdle()
        assertNull(vm.state.value)
        assertTrue("nothing changed, so nothing is saved", saver.calls.isEmpty())
    }

    @Test
    fun `a period outside 1 to 86400 seconds blocks Save`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("JBSWY3DPEHPK3PXP")
        vm.setOtpPeriod("0")
        assertTrue(vm.state.value!!.otp.blocksSave)
        vm.setOtpPeriod("90000")
        assertTrue(vm.state.value!!.otp.blocksSave)
        vm.setOtpPeriod("60")
        assertFalse(vm.state.value!!.otp.blocksSave)
    }

    @Test
    fun `a link sets the settings and fills only an empty title and user name`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.setUserName("kept")
        vm.openOtpKey()
        typeKey("otpauth://totp/Site:me%40site.test?secret=JBSWY3DPEHPK3PXP&issuer=Site&digits=7&period=45&algorithm=SHA256")
        val s = vm.state.value!!
        assertEquals("Site", s.title)
        assertEquals("kept", s.userName)
        assertEquals(7, s.otp.digits)
        assertEquals("45", s.otp.period)
        assertEquals(org.onekash.kashpass.vault.otp.OtpAlgorithm.SHA256, s.otp.algorithm)
    }

    @Test
    fun `switching off and Undo, and a saved removal deletes every key field without a set-up report`() = runTest(dispatcher) {
        val setUps = mutableListOf<String>()
        backgroundScope.launch { vm.codeSetUp.collect { setUps += it } }
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        vm.setOtpOn(false)
        assertTrue(vm.state.value!!.otp.removed)
        vm.setOtpOn(true)
        assertFalse(vm.state.value!!.otp.removed)
        vm.requestClose()
        assertNull("nothing changed after Undo", vm.state.value)
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        vm.setOtpOn(false)
        vm.requestClose()
        assertTrue("a removal counts as a change", vm.state.value!!.discardConfirm)
        vm.save()
        advanceUntilIdle()
        runCurrent()
        assertNull(codeOf("Example Mail"))
        assertTrue(sessions.current.value!!.session.index.details(id("Example Mail"))!!.fields.none { it.name == "otp" })
        assertEquals(emptyList<String>(), setUps)
    }

    @Test
    fun `a Retry that succeeds after a refused save reports the set-up entry`() = runTest(dispatcher) {
        val setUps = mutableListOf<String>()
        backgroundScope.launch { vm.codeSetUp.collect { setUps += it } }
        saver.result = { vault, prepared -> SaveResult.NotReachable(vault, prepared) }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("JBSWY3DPEHPK3PXP")
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value!!.problem != null)
        assertEquals(emptyList<String>(), setUps)
        saver.result = { vault, _ -> SaveResult.Saved(vault.withBaseline(org.onekash.kashpass.vault.doc.OpenedVault.Baseline.Known("0".repeat(64)))) }
        coordinator.retry()
        advanceUntilIdle()
        runCurrent()
        assertNull(vm.state.value)
        assertEquals(listOf(id("Router")), setUps)
    }

    @Test
    fun `Save as copy after a refused save reports no set-up`() = runTest(dispatcher) {
        val setUps = mutableListOf<String>()
        backgroundScope.launch { vm.codeSetUp.collect { setUps += it } }
        saver.result = { vault, prepared -> SaveResult.Conflict(vault, prepared) }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("JBSWY3DPEHPK3PXP")
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value!!.problem != null)
        assertEquals(org.onekash.kashpass.vault.save.CopyResult.Saved("copy.kdbx"), coordinator.saveCopy("content://fake/copy"))
        vm.close()
        advanceUntilIdle()
        runCurrent()
        assertEquals(emptyList<String>(), setUps)
    }

    @Test
    fun `the switch is off for an entry without a code and on for one with a code`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        assertFalse(vm.state.value!!.otp.switchOn)
        vm.setOtpOn(true)
        assertTrue(vm.state.value!!.otp.switchOn)
        assertTrue(vm.state.value!!.otp.setupOpen)
        vm.close()
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        assertTrue(vm.state.value!!.otp.switchOn)
        vm.setOtpOn(false)
        assertTrue(vm.state.value!!.otp.removed)
        assertFalse(vm.state.value!!.otp.switchOn)
        vm.setOtpOn(true)
        assertFalse(vm.state.value!!.otp.removed)
        assertTrue(vm.state.value!!.otp.switchOn)
    }

    @Test
    fun `switching off a key not yet saved drops it, its link fields and settings, and Save leaves the code alone`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.setOtpOn(true)
        vm.openOtpKey()
        typeKey("otpauth://totp/GitHub:me%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=GitHub&digits=8")
        vm.toggleOtpSettings()
        assertEquals(8, vm.state.value!!.otp.digits)
        vm.setOtpOn(false)
        val otp = vm.state.value!!.otp
        assertEquals("", vm.otpKey.text.toString())
        assertFalse(otp.switchOn)
        assertFalse(otp.keyOpen)
        assertFalse(otp.keyValid)
        assertFalse(otp.settingsOpen)
        assertNull(otp.linkIssuer)
        assertNull(otp.linkAccount)
        assertEquals(6, otp.digits)
        assertEquals("30", otp.period)
        assertFalse(otp.changes)
        // The same link again after off and on applies its settings again.
        vm.setOtpOn(true)
        vm.openOtpKey()
        typeKey("otpauth://totp/GitHub:me%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=GitHub&digits=8")
        assertEquals(8, vm.state.value!!.otp.digits)
        vm.setOtpOn(false)
        vm.save()
        advanceUntilIdle()
        runCurrent()
        assertNull(codeOf("Router"))
    }

    @Test
    fun `a link's issuer and account are kept for display, without bidi controls, and a typed key has none`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("otpauth://totp/GitHub:me%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=GitHub")
        assertEquals("GitHub", vm.state.value!!.otp.linkIssuer)
        assertEquals("me@example.com", vm.state.value!!.otp.linkAccount)
        typeKey("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&issuer=Git%E2%80%AEbuH")
        assertEquals("GitbuH", vm.state.value!!.otp.linkIssuer)
        typeKey("JBSWY3DPEHPK3PXP")
        assertNull(vm.state.value!!.otp.linkIssuer)
        assertNull(vm.state.value!!.otp.linkAccount)
    }

    @Test
    fun `reading the same link again keeps the settings the user changed`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("otpauth://totp/Site:me?secret=JBSWY3DPEHPK3PXP&digits=8")
        vm.setOtpDigits(6)
        vm.setTitle("")
        vm.otpKeyChanged()
        assertEquals(6, vm.state.value!!.otp.digits)
        assertEquals("", vm.state.value!!.title)
    }

    @Test
    fun `Replace with the same key and settings reports no set-up`() = runTest(dispatcher) {
        val setUps = mutableListOf<String>()
        backgroundScope.launch { vm.codeSetUp.collect { setUps += it } }
        val router = id("Router")
        vm.startEdit(router)
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("JBSWY3DPEHPK3PXP")
        vm.save()
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf(router), setUps)
        vm.startEdit(router)
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("JBSWY3DPEHPK3PXP")
        vm.setTitle("Router 2")
        vm.save()
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf(router), setUps)
        assertEquals("Router 2", sessions.current.value!!.session.index.details(router)!!.title)
    }

    @Test
    fun `closing or a lock wipes the key field, and the state never shows the key`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("JBSWY3DPEHPK3PXP")
        assertFalse(vm.state.value.toString().contains("JBSW"))
        assertFalse(vm.state.value!!.otp.toString().contains("JBSW"))
        vm.close()
        assertEquals("", vm.otpKey.text.toString())
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("JBSWY3DPEHPK3PXP")
        sessions.lock()
        advanceUntilIdle()
        assertEquals("", vm.otpKey.text.toString())
    }

    @Test
    fun `a scanned setup link closes the scanner and fills the key, and other codes keep it scanning`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.startScan()
        val generation = vm.scanGeneration
        assertFalse(vm.onScanned("https://example.test/not-a-setup", generation))
        assertEquals(ScanProblem.NOT_A_SETUP_LINK, vm.state.value!!.otp.scanProblem)
        assertTrue(vm.state.value!!.otp.scanning)
        assertTrue(vm.onScanned("otpauth://totp/Site:me?secret=JBSWY3DPEHPK3PXP&period=60", generation))
        val otp = vm.state.value!!.otp
        assertFalse(otp.scanning)
        assertTrue(otp.keyOpen)
        assertTrue(otp.keyValid)
        assertEquals("60", otp.period)
        assertEquals("otpauth://totp/Site:me?secret=JBSWY3DPEHPK3PXP&period=60", vm.otpKey.text.toString())
    }

    @Test
    fun `a scan or image result after the edit closed or the vault locked is dropped`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.startScan()
        val generation = vm.scanGeneration
        vm.imagePickStarted()
        vm.close()
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.startScan()
        assertFalse(vm.onScanned("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP", generation))
        vm.readImage { org.onekash.kashpass.platform.ImageScan.Found("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP") }
        advanceUntilIdle()
        assertEquals("", vm.otpKey.text.toString())
        vm.imagePickStarted()
        sessions.lock()
        advanceUntilIdle()
        vm.readImage { org.onekash.kashpass.platform.ImageScan.Found("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP") }
        advanceUntilIdle()
        assertNull(vm.state.value)
        assertEquals("", vm.otpKey.text.toString())
    }

    @Test
    fun `an image that fails to read says it can't be read`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.imagePickStarted()
        vm.readImage { throw IllegalStateException("provider") }
        advanceUntilIdle()
        assertEquals(ScanProblem.UNREADABLE_IMAGE, vm.state.value!!.otp.scanProblem)
    }

    @Test
    fun `a key typed while an image is read stays`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        val decoded = kotlinx.coroutines.CompletableDeferred<org.onekash.kashpass.platform.ImageScan>()
        vm.imagePickStarted()
        vm.readImage { decoded.await() }
        runCurrent()
        vm.openOtpKey()
        typeKey("GEZDGNBVGY3TQOJQ")
        decoded.complete(org.onekash.kashpass.platform.ImageScan.Found("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&digits=8"))
        advanceUntilIdle()
        assertEquals("GEZDGNBVGY3TQOJQ", vm.otpKey.text.toString())
        assertEquals(6, vm.state.value!!.otp.digits)
    }

    @Test
    fun `scanning a counter-based, Steam or unsupported link keeps the scanner open and says why`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.startScan()
        val generation = vm.scanGeneration
        val cases = listOf(
            "otpauth://hotp/x?secret=JBSWY3DPEHPK3PXP&counter=1" to ScanProblem.HOTP_LINK,
            "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&encoder=steam" to ScanProblem.STEAM_LINK,
            "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&algorithm=MD5" to ScanProblem.LINK_SETTINGS,
            "otpauth://foo/x?secret=JBSWY3DPEHPK3PXP" to ScanProblem.NOT_A_SETUP_LINK,
        )
        for ((text, problem) in cases) {
            assertFalse(text, vm.onScanned(text, generation))
            assertEquals(text, problem, vm.state.value!!.otp.scanProblem)
            assertTrue(vm.state.value!!.otp.scanning)
        }
        assertEquals("", vm.otpKey.text.toString())
    }

    @Test
    fun `a key typed in the open field while an image is read stays, and so does the scanner`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.openOtpKey()
        val first = kotlinx.coroutines.CompletableDeferred<org.onekash.kashpass.platform.ImageScan>()
        vm.imagePickStarted()
        vm.readImage { first.await() }
        runCurrent()
        typeKey("GEZDGNBVGY3TQOJQ")
        first.complete(org.onekash.kashpass.platform.ImageScan.Found("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP"))
        advanceUntilIdle()
        assertEquals("GEZDGNBVGY3TQOJQ", vm.otpKey.text.toString())

        val second = kotlinx.coroutines.CompletableDeferred<org.onekash.kashpass.platform.ImageScan>()
        vm.imagePickStarted()
        vm.readImage { second.await() }
        runCurrent()
        vm.startScan()
        second.complete(org.onekash.kashpass.platform.ImageScan.Found("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP"))
        advanceUntilIdle()
        assertTrue(vm.state.value!!.otp.scanning)
        assertEquals("GEZDGNBVGY3TQOJQ", vm.otpKey.text.toString())
    }

    @Test
    fun `an image with a counter-based link keeps the typed key and says why`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.imagePickStarted()
        vm.readImage { org.onekash.kashpass.platform.ImageScan.Found("otpauth://hotp/x?secret=JBSWY3DPEHPK3PXP&counter=1") }
        advanceUntilIdle()
        assertEquals(ScanProblem.HOTP_LINK, vm.state.value!!.otp.scanProblem)
        assertEquals("", vm.otpKey.text.toString())
    }

    @Test
    fun `an image still being read when the switch goes off is dropped`() = runTest(dispatcher) {
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        val decoded = kotlinx.coroutines.CompletableDeferred<org.onekash.kashpass.platform.ImageScan>()
        vm.imagePickStarted()
        vm.readImage { decoded.await() }
        runCurrent()
        vm.setOtpOn(false)
        decoded.complete(org.onekash.kashpass.platform.ImageScan.Found("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP"))
        advanceUntilIdle()
        val otp = vm.state.value!!.otp
        assertTrue(otp.removed)
        assertFalse(otp.keyOpen)
        assertEquals("", vm.otpKey.text.toString())
    }

    @Test
    fun `switching off an entry with a code also drops a pasted link's settings`() = runTest(dispatcher) {
        vm.startEdit(id("Example Mail"))
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&digits=8&algorithm=SHA256")
        vm.toggleOtpSettings()
        vm.setOtpOn(false)
        vm.setOtpOn(true)
        val otp = vm.state.value!!.otp
        assertEquals(6, otp.digits)
        assertEquals(org.onekash.kashpass.vault.otp.OtpAlgorithm.SHA1, otp.algorithm)
        assertFalse(otp.settingsOpen)
        assertFalse(otp.keyOpen)
    }

    @Test
    fun `a link fills a new entry's title and user name without bidi controls`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        vm.openOtpKey()
        typeKey("otpauth://totp/Git%E2%80%AEbuH:me%E2%80%8F%40x.test?secret=JBSWY3DPEHPK3PXP&issuer=Git%E2%80%AEbuH")
        assertEquals("GitbuH", vm.state.value!!.title)
        assertEquals("me@x.test", vm.state.value!!.userName)
    }

    @Test
    fun `an image gives its key, or says it holds no code, another code, or can't be read`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        val cases = listOf(
            org.onekash.kashpass.platform.ImageScan.NoQrCode to ScanProblem.NO_QR_CODE,
            org.onekash.kashpass.platform.ImageScan.Unreadable to ScanProblem.UNREADABLE_IMAGE,
            org.onekash.kashpass.platform.ImageScan.Found("WIFI:S:home;;") to ScanProblem.NOT_A_SETUP_LINK,
        )
        for ((scan, problem) in cases) {
            vm.imagePickStarted()
            vm.readImage { scan }
            advanceUntilIdle()
            assertEquals(problem, vm.state.value!!.otp.scanProblem)
        }
        vm.imagePickStarted()
        vm.readImage(null)
        advanceUntilIdle()
        assertEquals("a cancelled picker changes nothing", ScanProblem.NOT_A_SETUP_LINK, vm.state.value!!.otp.scanProblem)
        vm.imagePickStarted()
        vm.readImage { org.onekash.kashpass.platform.ImageScan.Found("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP") }
        advanceUntilIdle()
        assertTrue(vm.state.value!!.otp.keyValid)
        assertNull(vm.state.value!!.otp.scanProblem)
    }

    @Test
    fun `a refused camera or one that fails to start says so and leaves the other ways`() = runTest(dispatcher) {
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        vm.cameraUnavailable()
        assertEquals(ScanProblem.CAMERA_OFF, vm.state.value!!.otp.scanProblem)
        vm.startScan()
        assertNull(vm.state.value!!.otp.scanProblem)
        vm.cameraFailed()
        assertFalse(vm.state.value!!.otp.scanning)
        assertEquals(ScanProblem.CAMERA_FAILED, vm.state.value!!.otp.scanProblem)
    }

    @Test
    fun `groups for a new entry come from the document`() = runTest(dispatcher) {
        vm.startAdd(null)
        advanceUntilIdle()
        assertEquals(EntryEdits.groups(sessions.current.value!!.session.opened.document), vm.state.value!!.groups)
        assertEquals(true, vm.state.first()!!.adding)
    }


    @Test
    fun `an edit check on a file whose unlock settings became much slower says so`() = runTest(dispatcher) {
        val notices = mutableListOf<EditorNotice>()
        backgroundScope.launch { vm.messages.collect { notices += it } }
        runCurrent()
        opener.refreshResult = { RefreshResult.Failed(OpenResult.TooSlow(org.onekash.kashpass.vault.policy.SlowKdf(org.onekash.kashpass.vault.header.KdfSettings.AesKdf(100_000_000UL), 100, 166))) }
        vm.startEdit(id("Router"))
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf(EditorNotice.SLOW), notices)
        assertNull(vm.state.value)
    }
}
