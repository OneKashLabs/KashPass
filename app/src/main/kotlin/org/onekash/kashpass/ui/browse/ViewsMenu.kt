package org.onekash.kashpass.ui.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.onekash.kashpass.R
import org.onekash.kashpass.ui.components.BelowTitle
import org.onekash.kashpass.ui.components.MENU_END_MARGIN
import org.onekash.kashpass.ui.components.MENU_GAP
import org.onekash.kashpass.ui.components.MENU_SECTION_LINE
import org.onekash.kashpass.ui.components.MENU_SECTION_PADDING
import org.onekash.kashpass.ui.components.MENU_SIDE_MARGIN
import org.onekash.kashpass.ui.components.MenuPanel
import org.onekash.kashpass.ui.components.ReportShown
import org.onekash.kashpass.ui.components.menuRowHeight
import org.onekash.kashpass.ui.components.menuStateText
import org.onekash.kashpass.ui.components.menuWidth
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
    ReportShown(open, onMenuShown)
    val expanded = menuStateText(open)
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
            (window.height - bars.getBottom(this) - bottom).toDp() - MENU_GAP - MENU_END_MARGIN
        }
        ViewsMenu(open, state.menu, state.selectedView, menuWidth(), room, onDismiss = { open = false }) { view ->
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
    val position = remember(density) { with(density) { BelowTitle(MENU_SIDE_MARGIN.roundToPx(), MENU_GAP.roundToPx()) } }
    MenuPanel(open, width, position, onDismiss) {
        val sections = listOf(
            items.filter { it.groupName == null && it.view != VaultView.RecycleBin },
            items.filter { it.groupName != null },
            items.filter { it.view == VaultView.RecycleBin },
        ).filter { it.isNotEmpty() }
        val rowHeight = menuRowHeight()
        val rows = MenuRows(sections.map { it.size }, rowHeight, room)
        val start = rows.scrollTo(sections.flatten().indexOfFirst { it.view == selected })
        val scroll = rememberScrollState(with(LocalDensity.current) { start.roundToPx() })
        // A menu that fits takes its content's height, which rounds each part to pixels.
        Column(Modifier.testTag(VIEWS_MENU_TAG).then(if (rows.fits) Modifier else Modifier.height(rows.height)).verticalScroll(scroll)) {
            sections.forEachIndexed { i, section ->
                if (i > 0) HorizontalDivider(thickness = MENU_SECTION_LINE, color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.padding(vertical = MENU_SECTION_PADDING)) {
                    section.forEachIndexed { at, item -> ViewRow(item, item.view == selected, at, section.size, Modifier.height(rowHeight), onSelect) }
                }
            }
        }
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
                if (i > 0) y += MENU_SECTION_LINE
                y += MENU_SECTION_PADDING
                repeat(count) {
                    add(y + rowHeight / 2)
                    y += rowHeight
                }
                y += MENU_SECTION_PADDING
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

// Deeper groups are not indented further, so their names keep some width.
private const val MAX_INDENT = 3
