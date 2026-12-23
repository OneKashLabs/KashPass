package org.onekash.kashpass.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** Asserts that each of [texts] shows whole: no line cut off at the bottom or side, no ellipsis. */
fun SemanticsNodeInteractionsProvider.assertWhole(vararg texts: String) = texts.forEach { assertWhole(it, hasText(it)) }

/** Asserts that the one text [matcher] finds shows whole; [text] names it in a failure. */
fun SemanticsNodeInteractionsProvider.assertWhole(text: String, matcher: SemanticsMatcher) {
    val layouts = mutableListOf<TextLayoutResult>()
    onNode(matcher and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
        .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
    // The text's own size is a fraction of a pixel, the box a whole number.
    val laid = layouts.single()
    assertTrue(text, laid.multiParagraph.height <= laid.size.height + 1)
    assertTrue(text, (0 until laid.lineCount).all { laid.getLineRight(it) <= laid.size.width + 1 })
    assertFalse(text, (0 until laid.lineCount).any(laid::isLineEllipsized))
}
