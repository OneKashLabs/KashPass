package org.onekash.kashpass.testing

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft

/**
 * Swipes the card of the vault [name] in the open Switch vault sheet and taps Remove; the question
 * then shows.
 */
fun ComposeTestRule.askInSheet(name: String) {
    onNode(hasText(name) and hasClickAction()).performTouchInput { swipeLeft() }
    waitForIdle()
    onNodeWithText("Remove").performClick()
    waitForIdle()
}

/** Removes the vault [name] as [askInSheet] does, then confirms. */
fun ComposeTestRule.removeInSheet(name: String) {
    askInSheet(name)
    onNode(hasText("Remove") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
}
