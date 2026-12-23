package org.onekash.kashpass

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.platform.FakeDocumentsProvider
import org.onekash.kashpass.session.Unlocked
import org.onekash.kashpass.testing.OverlayPermissionRule
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.ui.edit.SAVE_TAG
import org.onekash.kashpass.vault.edit.EntryGroups
import org.onekash.kashpass.vault.edit.Place
import org.onekash.kashpass.vault.index.VaultView
import org.onekash.kashpass.vault.testing.TestVaults
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks the message on the list after a save, which the editor covers until the save ends. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class SavedNoticeTest {

    @get:Rule(order = -1)
    val overlay = OverlayPermissionRule()

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    @After
    fun resetProvider() = FakeDocumentsProvider.reset()

    private fun unlock() {
        val bytes = TestVaults.browserVault(aesRounds = 1_000UL)
        Robolectric.setupContentProvider(FakeDocumentsProvider::class.java, FakeDocumentsProvider.AUTHORITY)
        FakeDocumentsProvider.file = File.createTempFile("saved", ".kdbx").apply { writeBytes(bytes) }
        FakeDocumentsProvider.size = bytes.size.toLong()
        val result = runBlocking { TestVaults.unlock(bytes) }
        rule.runOnUiThread { rule.activity.graph.sessions.set(Unlocked(FakeDocumentsProvider.URI.toString(), result.session, result.kdf, false)) }
        rule.waitForIdle()
    }

    private fun edit(title: String) {
        rule.onNodeWithText(title).performClick()
        rule.onNodeWithContentDescription("Edit $title").performClick()
        rule.waitUntilAtLeastOneExists(hasText("Edit entry"), TIMEOUT)
    }

    @Test
    fun `a move to a new group is saved in the file and named on the list`() {
        unlock()
        edit("Example Mail")
        rule.onNodeWithText("Group").performClick()
        rule.onNodeWithText("New group…").performClick()
        rule.onNodeWithText("New group name").performTextInput("Travel")
        rule.onNodeWithTag(SAVE_TAG).performClick()
        rule.waitUntilAtLeastOneExists(hasText("Saved in Travel"), TIMEOUT)
        val document = runBlocking { TestVaults.unlock(FakeDocumentsProvider.file!!.readBytes()) }.session
        val id = document.index.rows(VaultView.All, "").first { it.title == "Example Mail" }.id
        val travel = document.index.menu(java.time.Instant.EPOCH, emptySet(), VaultView.All).map { it.view }.filterIsInstance<VaultView.Group>().first { it.label == "Travel" }
        assertEquals(Place.InGroup(travel.id), EntryGroups.placeOf(document.opened.document, id))
    }

    @Test
    fun `an edited field says Saved`() {
        unlock()
        edit("Router")
        rule.onNodeWithText("Title").performTextInput("New ")
        rule.onNodeWithTag(SAVE_TAG).performClick()
        rule.waitUntilAtLeastOneExists(hasText("Saved"), TIMEOUT)
    }

    @Test
    fun `Back closes the open name field and leaves the editor open`() {
        unlock()
        edit("Router")
        rule.onNodeWithText("Group").performClick()
        rule.onNodeWithText("New group…").performClick()
        rule.onNodeWithText("New group name").performTextInput("Travel")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithText("New group name").assertDoesNotExist()
        rule.onNodeWithText("Discard?").assertDoesNotExist()
        rule.onNodeWithText("Edit entry").assertExists()
    }

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
