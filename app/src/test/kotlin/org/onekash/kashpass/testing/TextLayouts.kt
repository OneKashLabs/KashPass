package org.onekash.kashpass.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import org.junit.Assert.assertEquals

/** Asserts that [text] is laid out left to right; run it on a right-to-left locale. */
fun ComposeTestRule.assertLeftToRight(text: String) {
    val layouts = mutableListOf<TextLayoutResult>()
    onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
    assertEquals(ResolvedTextDirection.Ltr, layouts.single().getParagraphDirection(0))
}
