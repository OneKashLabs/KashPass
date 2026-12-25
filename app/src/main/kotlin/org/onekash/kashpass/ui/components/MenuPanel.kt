package org.onekash.kashpass.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.SecureFlagPolicy
import org.onekash.kashpass.R

/**
 * Shows [content] while [open] as one solid panel of [width] over the screen, at [position]. Back
 * and a tap outside call [onDismiss].
 */
@Composable
internal fun MenuPanel(
    open: Boolean,
    width: Dp,
    position: DropdownMenuPopupPositionProvider,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenuPopup(
        expanded = open,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(width),
        popupPositionProvider = position,
        // The menu is its own window; SecureOn sets FLAG_SECURE on it whatever the activity sets.
        // Back closes it only while it is focusable.
        properties = PopupProperties(focusable = true, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        ProtectWindow()
        // The second shape is the one Material changes to after a mouse leaves the panel.
        val shape = MaterialTheme.shapes.large
        DropdownMenuGroup(
            shapes = MenuDefaults.groupShapes(shape, shape),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentPadding = PaddingValues(),
            content = content,
        )
    }
}

/**
 * Puts a menu [gap] below its anchor and [margin] in from the anchor's start, both in pixels.
 * Material's own positions count a navigation bar at the left twice in a narrow window and put the
 * menu under it; the caller's width and height already fit the window, so this one never moves the
 * menu.
 */
internal class BelowTitle(private val margin: Int, private val gap: Int) : DropdownMenuPopupPositionProvider {
    override val transformOrigin = TransformOrigin(0.5f, 0f)

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left + margin else anchorBounds.right - margin - popupContentSize.width
        return IntOffset(x, anchorBounds.bottom + gap)
    }
}

/**
 * Darkens everything below [top] pixels while [shown]. The fade and [top] are read
 * only while drawing, so it builds nothing again.
 */
@Composable
internal fun Modifier.dimBehindMenu(shown: Boolean, top: () -> Float): Modifier {
    val color = MaterialTheme.colorScheme.scrim
    val dim = animateFloatAsState(if (shown) MENU_DIM else 0f, label = "menu dim")
    return drawWithContent {
        drawContent()
        if (dim.value > 0f) drawRect(color, topLeft = Offset(0f, top()), alpha = dim.value)
    }
}

private const val MENU_DIM = 0.5f

/** The space beside a menu, between it and its anchor, and below it. */
internal val MENU_SIDE_MARGIN = 12.dp
internal val MENU_GAP = 6.dp
internal val MENU_END_MARGIN = 48.dp

/** On a wide window the names in a menu stay near what is at the end of their rows. */
private val MENU_MAX_WIDTH = 480.dp

internal val MENU_SECTION_PADDING = 4.dp
internal val MENU_SECTION_LINE = 1.dp

/** Returns the width of a menu: the window without its insets and side margins, up to a limit. */
@Composable
internal fun menuWidth(): Dp {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing
    val width = LocalWindowInfo.current.containerSize.width - safe.getLeft(density, direction) - safe.getRight(density, direction)
    return (with(density) { width.toDp() } - MENU_SIDE_MARGIN * 2).coerceAtMost(MENU_MAX_WIDTH)
}

/** Returns the height of a menu row: one line in 12 dp of padding. */
@Composable
internal fun menuRowHeight(): Dp = with(LocalDensity.current) {
    maxOf(MENU_ROW_HEIGHT, MaterialTheme.typography.bodyLarge.lineHeight.toDp() + 24.dp)
}

/**
 * Reports true to [onShown] when a menu or sheet opens and false when it closes or leaves the
 * screen.
 */
@Composable
internal fun ReportShown(open: Boolean, onShown: (Boolean) -> Unit) {
    if (!open) return
    val shown by rememberUpdatedState(onShown)
    DisposableEffect(Unit) {
        shown(true)
        onDispose { shown(false) }
    }
}

/** Returns what TalkBack says about a control that opens a menu. */
@Composable
internal fun menuStateText(open: Boolean): String = stringResource(if (open) R.string.browse_menu_expanded else R.string.browse_menu_collapsed)

/** The least height of a row. */
internal val MENU_ROW_HEIGHT = 56.dp
