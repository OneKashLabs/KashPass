package org.onekash.kashpass.ui.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.time.ZoneId
import org.onekash.kashpass.R
import org.onekash.kashpass.ui.components.ExpandIcon
import org.onekash.kashpass.ui.format.EntryTimes
import org.onekash.kashpass.vault.index.FieldValue
import org.onekash.kashpass.vault.index.PreviousPassword

/**
 * The open entry's previous passwords ([items], never empty): whether their rows show, and which
 * rows, by position, show their password in clear.
 */
data class PreviousPasswordsState(val items: List<PreviousPassword>, val open: Boolean = false, val revealed: Set<Int> = emptySet())

/** What the previous passwords' controls call; see [BrowseViewModel] for each. */
class PreviousPasswordActions(
    val onToggle: () -> Unit = {},
    val onToggleReveal: (index: Int) -> Unit = {},
    val onCopy: (index: Int, copied: String, failed: String) -> Unit = { _, _, _ -> },
)

/**
 * Shows a row that opens the entry's previous passwords under it, each masked and named by the
 * date it was replaced, with show and copy. [PreviousPasswordsTest] covers the rows.
 */
@Composable
internal fun PreviousPasswords(state: PreviousPasswordsState, zone: ZoneId, actions: PreviousPasswordActions) {
    val openness = stringResource(if (state.open) R.string.row_open else R.string.row_closed)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = actions.onToggle)
            .semantics { stateDescription = openness }
            .heightIn(min = 48.dp)
            // The chevron lines up with the icons of the buttons above and below.
            .padding(start = 24.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.entry_previous, state.items.size), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        ExpandIcon(state.open)
    }
    if (!state.open) return
    val name = stringResource(R.string.entry_previous_one)
    val copied = stringResource(R.string.entry_copied, name)
    val failed = stringResource(R.string.entry_copy_failed, name)
    state.items.forEachIndexed { i, item ->
        val date = item.until?.let { EntryTimes.date(it, zone) }
        FieldRow(
            label = if (date == null) name else stringResource(R.string.entry_previous_until, date),
            spoken = if (date == null) name else stringResource(R.string.entry_previous_spoken, date),
            isProtected = true,
            value = ShownField(FieldValue.Protected(item.password), insertsPassword = false, keepsPlaceholders = false),
            revealed = i in state.revealed,
            onToggleReveal = { actions.onToggleReveal(i) },
            onCopy = { actions.onCopy(i, copied, failed) },
        )
    }
}
