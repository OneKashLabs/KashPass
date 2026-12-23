package org.onekash.kashpass.ui.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.SecureFlagPolicy
import org.onekash.kashpass.R
import org.onekash.kashpass.vault.index.MenuItem
import org.onekash.kashpass.vault.index.VaultView

/**
 * Shows the row above the list: the chosen view with its number of entries, which opens the menu of
 * views, and the Settings gear. With a query it reads "Results" with the number of matches, and in
 * a vault with no entries it shows the title alone; neither has a menu. [onOpenMenu] runs before
 * the menu opens. [onMenuShown] gets true when it opens and false when it closes, also when the
 * title with the menu goes away under it.
 */
@Composable
internal fun BrowseTopRow(
    state: BrowseUiState,
    onSelectView: (VaultView) -> Unit,
    onOpenMenu: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onMenuShown: (Boolean) -> Unit = {},
) {
    Column(modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
        // The gear's icon ends 16 dp from the side, as the title starts.
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // The space the title leaves takes no taps, so a tap beside the gear doesn't open the
            // menu.
            Box(Modifier.weight(1f).padding(end = 8.dp)) {
                when {
                    state.searching -> Title(
                        stringResource(R.string.browse_results),
                        state.rows.size,
                        pluralStringResource(R.plurals.browse_match_count, state.rows.size, state.rows.size),
                    )
                    state.vaultEmpty -> Title(stringResource(R.string.browse_view_all), null, "")
                    else -> ViewsTitle(state, onSelectView, onOpenMenu, onMenuShown)
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.browse_settings))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    }
}

// TalkBack reads [spoken] in place of [count].
@Composable
private fun Title(text: String, count: Int?, spoken: String, modifier: Modifier = Modifier, icon: @Composable () -> Unit = {}) {
    Row(
        modifier.heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            icon()
        }
        if (count != null) {
            Text(
                "$count",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = spoken },
            )
        }
    }
}

@Composable
private fun ViewsTitle(state: BrowseUiState, onSelectView: (VaultView) -> Unit, onOpenMenu: () -> Unit, onMenuShown: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var bottom by remember { mutableStateOf(0f) }
    if (open) {
        val shown by rememberUpdatedState(onMenuShown)
        DisposableEffect(Unit) {
            shown(true)
            onDispose { shown(false) }
        }
    }
    val expanded = stringResource(if (open) R.string.browse_menu_expanded else R.string.browse_menu_collapsed)
    Box(Modifier.onGloballyPositioned { bottom = it.boundsInWindow().bottom }) {
        Title(
            state.selectedView.label(),
            state.rows.size,
            pluralStringResource(R.plurals.browse_entry_count, state.rows.size, state.rows.size),
            modifier = Modifier
                .clickable(role = Role.Button) {
                    onOpenMenu()
                    open = true
                }
                .semantics { stateDescription = expanded },
        ) {
            Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null)
        }
        val density = LocalDensity.current
        val bars = WindowInsets.systemBars
        val window = LocalWindowInfo.current.containerSize
        val room = with(density) {
            (window.height - bars.getBottom(this) - bottom).toDp() - TITLE_GAP - BOTTOM_MARGIN
        }
        val sides = WindowInsets.safeDrawing
        val direction = LocalLayoutDirection.current
        val width = with(density) {
            (window.width - sides.getLeft(this, direction) - sides.getRight(this, direction)).toDp() - SIDE_MARGIN * 2
        }.coerceAtMost(MAX_WIDTH)
        ViewsMenu(open, state.menu, state.selectedView, width, room, onDismiss = { open = false }) { view ->
            open = false
            onSelectView(view)
        }
    }
}

/**
 * Shows [items] below the title in one panel of [width], with a line between the views, the groups
 * and the recycle bin, [selected] marked. [room] is the height below the title. A menu that doesn't
 * fit ends in the middle of a row and scrolls ([MenuRows]); it opens with [selected] visible.
 */
@Composable
internal fun ViewsMenu(
    open: Boolean,
    items: List<MenuItem>,
    selected: VaultView,
    width: Dp,
    room: Dp,
    onDismiss: () -> Unit,
    onSelect: (VaultView) -> Unit,
) {
    val density = LocalDensity.current
    DropdownMenuPopup(
        expanded = open,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(width),
        popupPositionProvider = remember(density) { with(density) { BelowTitle(SIDE_MARGIN.roundToPx(), TITLE_GAP.roundToPx()) } },
        // The menu is its own window; SecureOn sets FLAG_SECURE on it whatever the activity sets.
        // Back closes it only while it is focusable.
        properties = PopupProperties(focusable = true, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        val sections = listOf(
            items.filter { it.groupName == null && it.view != VaultView.RecycleBin },
            items.filter { it.groupName != null },
            items.filter { it.view == VaultView.RecycleBin },
        ).filter { it.isNotEmpty() }
        // A row holds one line of text in 12 dp of padding.
        val rowHeight = maxOf(56.dp, with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() } + 24.dp)
        val rows = MenuRows(sections.map { it.size }, rowHeight, room)
        val start = rows.scrollTo(sections.flatten().indexOfFirst { it.view == selected })
        val scroll = rememberScrollState(with(LocalDensity.current) { start.roundToPx() })
        // The second shape is the one Material changes to after a mouse leaves the panel.
        val shape = MaterialTheme.shapes.large
        DropdownMenuGroup(
            shapes = MenuDefaults.groupShapes(shape, shape),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentPadding = PaddingValues(),
        ) {
            // A menu that fits takes its content's height, which rounds each part to pixels.
            Column(Modifier.testTag(VIEWS_MENU_TAG).then(if (rows.fits) Modifier else Modifier.height(rows.height)).verticalScroll(scroll)) {
                sections.forEachIndexed { i, section ->
                    if (i > 0) HorizontalDivider(thickness = SECTION_LINE, color = MaterialTheme.colorScheme.outlineVariant)
                    Column(Modifier.padding(vertical = SECTION_PADDING)) {
                        section.forEachIndexed { at, item -> ViewRow(item, item.view == selected, at, section.size, Modifier.height(rowHeight), onSelect) }
                    }
                }
            }
        }
    }
}

/**
 * Puts the menu [gap] below the title and [margin] in from its start, both in pixels. Material's
 * own positions count a navigation bar at the left twice in a narrow window and put the menu under
 * it; [ViewsMenu]'s width and room already fit the window, so this one never moves the menu.
 */
internal class BelowTitle(private val margin: Int, private val gap: Int) : DropdownMenuPopupPositionProvider {
    override val transformOrigin = TransformOrigin(0.5f, 0f)

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left + margin else anchorBounds.right - margin - popupContentSize.width
        return IntOffset(x, anchorBounds.bottom + gap)
    }
}

@Composable
private fun ViewRow(item: MenuItem, selected: Boolean, index: Int, count: Int, modifier: Modifier, onSelect: (VaultView) -> Unit) {
    val view = item.view
    val name = item.groupName ?: view?.label().orEmpty()
    val indent = 16.dp * item.depth.coerceAtMost(MAX_INDENT)
    if (view == null) {
        // Lines up with the names below: the item's margin and padding, its icon and the gap.
        Box(modifier.padding(start = 44.dp + indent, end = 16.dp), contentAlignment = Alignment.CenterStart) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    val entries = pluralStringResource(R.plurals.browse_entry_count, item.count, item.count)
    SelectableDropdownMenuItem(
        selected = selected,
        onClick = { onSelect(view) },
        shapes = MenuDefaults.itemShape(index, count),
        modifier = modifier,
        // The panel's colour shows through.
        colors = MenuDefaults.selectableItemColors(containerColor = Color.Transparent),
        leadingIcon = { Spacer(Modifier.size(MenuDefaults.LeadingIconSize)) },
        selectedLeadingIcon = { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize)) },
        text = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = indent))
                Text(
                    "${item.count}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 16.dp).semantics { contentDescription = entries },
                )
            }
        },
    )
}

/**
 * The vertical layout of a menu whose [sections] hold that many rows of [rowHeight], in [room].
 * [height] is all of it when it fits, else the most that ends in the middle of a row, so a cut row
 * shows that the menu scrolls. ViewsMenuTest pins it.
 */
internal class MenuRows(sections: List<Int>, private val rowHeight: Dp, room: Dp) {
    private val total: Dp
    private val middles: List<Dp>

    init {
        var y = 0.dp
        middles = buildList {
            sections.forEachIndexed { i, count ->
                if (i > 0) y += SECTION_LINE
                y += SECTION_PADDING
                repeat(count) {
                    add(y + rowHeight / 2)
                    y += rowHeight
                }
                y += SECTION_PADDING
            }
        }
        total = y
    }

    val fits: Boolean = total <= room
    val height: Dp = if (fits) total else middles.lastOrNull { it <= room } ?: (rowHeight / 2)

    /**
     * Returns the scroll offset that shows [row] near the middle and keeps the last visible row
     * cut, or the end of the menu for the last rows.
     */
    fun scrollTo(row: Int): Dp {
        if (row < 0 || fits) return 0.dp
        val wanted = middles[row] + height / 2
        return (middles.firstOrNull { it >= wanted && it >= height } ?: total) - height
    }
}

@Composable
private fun VaultView.label(): String = when (this) {
    VaultView.All -> stringResource(R.string.browse_view_all)
    VaultView.OneTimeCodes -> stringResource(R.string.browse_view_codes)
    VaultView.Expired -> stringResource(R.string.browse_expired)
    is VaultView.Group -> label
    VaultView.RecycleBin -> stringResource(R.string.browse_view_recycle_bin)
}

/** Tag of the menu's scrolling content, for tests. */
internal const val VIEWS_MENU_TAG = "views_menu"

private val SIDE_MARGIN = 12.dp
private val TITLE_GAP = 6.dp
private val BOTTOM_MARGIN = 48.dp

// On a wide window the names stay near their counts.
private val MAX_WIDTH = 480.dp

private val SECTION_PADDING = 4.dp
private val SECTION_LINE = 1.dp

// Deeper groups are not indented further, so their names keep some width.
private const val MAX_INDENT = 3
