package org.onekash.kashpass.ui.browse

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import org.onekash.kashpass.vault.index.VaultView

/**
 * Holds where the entry list is scrolled to, and which view and query it was last shown for. Only
 * the scroll index and offset go to saved instance state, never the query or a group's id.
 */
class ListPosition internal constructor(internal val scroll: LazyListState) {

    private var shown: Pair<Any, String>? = null

    /**
     * Shows the list from its top when [state] has another view or query than the last call. Runs
     * before the new rows are laid out; without the request the list would follow the row that was
     * on top.
     */
    internal fun show(state: BrowseUiState) {
        val view = state.selectedView
        val now = Pair((view as? VaultView.Group)?.id ?: view, state.query)
        if (shown != null && shown != now) scroll.requestScrollToItem(0)
        shown = now
    }
}

/**
 * Returns the list position for the current place in the composition. The caller keeps it above
 * whatever replaces the list for a while (the editor), under a key that changes with each unlock.
 */
@Composable
fun rememberListPosition(): ListPosition {
    val scroll = rememberLazyListState()
    return remember(scroll) { ListPosition(scroll) }
}

/** Calls [ListPosition.show] after each composition of [state], before its layout. */
@Composable
internal fun ListPosition.Follow(state: BrowseUiState) = SideEffect { show(state) }
