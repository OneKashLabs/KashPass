package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.testing.TouchModeRule
import org.onekash.kashpass.testing.assertWhole
import org.onekash.kashpass.testing.assertOpenedWindowProtected
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.onekash.kashpass.vault.edit.GroupChoice
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class GroupFieldTest {

    @get:Rule(order = 0)
    val touchMode = TouchModeRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val groups = listOf(GroupChoice("root", "Database", 0), GroupChoice("g1", "Email", 1), GroupChoice("g2", "Work / Email", 2))
    private var state by mutableStateOf(EditorUiState("id", "Bank", "alice", "u", "n", "g1", groups))

    // The name field works on [state] as the view model does; the menu's choices go to [calls].
    private val calls = mutableListOf<String?>()

    private fun show() = rule.setContent {
        KashPassTheme {
            EntryEditor(
                state, TextFieldState(), TextFieldState(), OtpSectionActions(), PasswordActions(), {}, {}, {}, {}, { calls += it }, {}, {},
                groupNameActions = GroupNameActions(
                    onOpen = { state = state.copy(groupName = "") },
                    onTyped = { state = state.copy(groupName = it) },
                    onConfirm = { state = state.withGroupName() },
                    onCancel = { state = state.copy(groupName = null) },
                ),
            )
        }
    }

    @Test
    fun `editing starts with the entry's group, above the title`() {
        show()
        val group = rule.onNodeWithText("Group").getUnclippedBoundsInRoot()
        assertTrue(group.top < rule.onNodeWithText("Title").getUnclippedBoundsInRoot().top)
        rule.onNodeWithText("Group").assert(hasText("Email"))
    }

    @Test
    fun `the menu marks the current group and ends with New group`() {
        show()
        rule.onNodeWithText("Group").performClick()
        rule.onNodeWithText("Top level").assertIsNotSelected()
        rule.onAllNodesWithText("Email").let { all ->
            // The field and the row.
            assertEquals(2, all.fetchSemanticsNodes().size)
            all[1].assertIsSelected()
        }
        val last = rule.onNodeWithText("New group…").getUnclippedBoundsInRoot()
        assertTrue(last.top > rule.onNodeWithText("Work / Email").getUnclippedBoundsInRoot().top)
        rule.onNodeWithText("Top level").performClick()
        assertEquals(listOf<String?>(null), calls)
    }

    @Test
    fun `New group opens a focused name field that says what Save does`() {
        show()
        rule.onNodeWithText("Group").performClick()
        rule.onNodeWithText("New group…").performClick()
        rule.onNodeWithText("New group name").assertIsFocused().performTextInput("email")
        rule.onNodeWithText("You already have this group. The entry goes there.", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("New group name").performTextInput(" 2")
        rule.onNodeWithText("Created at the top level when you save.", useUnmergedTree = true)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        rule.onNodeWithText("New group name").performImeAction()
        assertEquals("email 2", state.newGroup)
        rule.onNodeWithText("Group").assert(hasText("email 2"))
        rule.onNodeWithText("New group. Created when you save.", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `the name field's buttons take the name or drop it`() {
        state = state.copy(groupName = "Travel")
        show()
        rule.onNodeWithContentDescription("Cancel").performClick()
        assertNull(state.newGroup)
        rule.onNodeWithText("Group").assert(hasText("Email"))
        state = state.copy(groupName = "Travel")
        rule.onNodeWithContentDescription("Use this group").performClick()
        assertEquals("Travel", state.newGroup)
    }

    @Test
    fun `reopened, the name field continues the name chosen before`() {
        state = state.copy(groupName = "Travel")
        show()
        rule.onNodeWithText("New group name").performTextInput(" 2")
        assertEquals("Travel 2", state.groupName)
    }

    @Test
    fun `an entry in the recycle bin shows no group`() {
        state = state.copy(inRecycleBin = true)
        show()
        rule.onNodeWithText("Group").assertDoesNotExist()
    }

    @Test
    fun `a running save disables the field and its buttons`() {
        state = state.copy(saving = true, groupName = "Travel")
        show()
        rule.onNodeWithText("New group name").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Cancel").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Use this group").assertIsNotEnabled()
        state = state.copy(groupName = null)
        rule.onNodeWithText("Group").assertIsNotEnabled()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h2000dp", fontScale = 2.0f)
    fun `at 200 percent font size on a narrow screen the texts show whole`() {
        state = state.copy(newGroup = "Travel")
        show()
        rule.assertWhole("New group. Created when you save.")
        state = state.copy(groupName = "Email")
        rule.waitForIdle()
        rule.assertWhole("You already have this group. The entry goes there.", "New group name")
    }

    @Test
    fun `only accessibility tools can read the group menu`() {
        show()
        rule.onNodeWithText("Group").performClick()
        rule.waitForIdle()
        assertOpenedWindowProtected()
    }
}
