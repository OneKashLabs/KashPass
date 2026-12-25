package org.onekash.kashpass.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.onekash.kashpass.R
import org.onekash.kashpass.ui.format.BackupFormat

/**
 * Shows the Switch vault sheet while [sheet] is open. [onSwitch] gets the vault tapped and
 * [onOpenAnother] asks for the file picker; each runs before [onShown] reports that the sheet
 * closed. The sheet closes when the screen stops or this leaves the screen. Set [darkScreen] when
 * the screen behind is dark in every theme: the status bar icons then stay light.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultSheet(
    sheet: VaultSheetViewModel,
    onSwitch: (String) -> Unit,
    onOpenAnother: () -> Unit,
    onShown: (Boolean) -> Unit = {},
    darkScreen: Boolean = false,
) {
    val state by sheet.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { sheet.close() }
    DisposableEffect(sheet) { onDispose { sheet.close() } }
    ReportShown(state.open, onShown)
    if (!state.open) return
    ModalBottomSheet(
        onDismissRequest = sheet::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // The sheet is its own window; SecureOn sets FLAG_SECURE on it whatever the activity sets.
        properties = if (darkScreen) {
            ModalBottomSheetProperties(
                isAppearanceLightStatusBars = false,
                // This constructor has no default; the value is the one a sheet gets without it.
                isAppearanceLightNavigationBars = MaterialTheme.colorScheme.surfaceContainerLow.luminance() > 0.5f,
                securePolicy = SecureFlagPolicy.SecureOn,
            )
        } else {
            ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOn)
        },
    ) {
        ProtectWindow()
        VaultSheetContent(
            state,
            onRow = { if (sheet.take(it)) onSwitch(it) },
            onAsk = sheet::ask,
            onCancel = sheet::cancel,
            onRemove = sheet::remove,
            onOpenAnother = { if (sheet.takeOpenAnother()) onOpenAnother() },
        )
    }
}

@Composable
private fun VaultSheetContent(
    state: VaultSheetState,
    onRow: (String) -> Unit,
    onAsk: (String) -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onOpenAnother: () -> Unit,
) {
    val revealed = remember { RevealedRow() }
    // Takes a sideways swipe on a card that has nothing to reveal; it would count as a tap.
    val noSwipe = Modifier.draggable(rememberDraggableState {}, Orientation.Horizontal)
    // A tap with a card swiped open or a question showing only closes that.
    val tap: (() -> Unit) -> Unit = { action ->
        val asking = state.rows.any { it.question != null }
        if (asking) onCancel()
        if (!revealed.close() && !asking) action()
    }
    Column(
        Modifier.testTag(VAULT_SHEET_TAG).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.vault_sheet_switch),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp).semantics { heading() },
        )
        for (row in state.rows) {
            key(row.location) {
                // Clipped to the card's corners, so a swipe shows Remove inside its shape.
                Box(Modifier.clip(CardShape).then(if (row.removable) Modifier else noSwipe)) {
                    if (row.question != null) {
                        RemoveQuestion(row, row.question, enabled = !state.removing, state.waiting, onCancel, onRemove)
                    } else {
                        SwipeRevealRow(
                            enabled = row.removable && !state.removing,
                            open = revealed.openId == row.location,
                            onOpenChange = { open ->
                                revealed.set(row.location, open)
                                if (open) onCancel()
                            },
                            deleteLabel = stringResource(R.string.vault_sheet_remove_row, row.name),
                            onDelete = {
                                revealed.close()
                                onAsk(row.location)
                            },
                            buttonText = stringResource(R.string.vault_sheet_remove),
                        ) { actions ->
                            SheetCard(
                                if (row.selected) R.drawable.ic_check else R.drawable.ic_description,
                                row.name,
                                lastOpenedText(row),
                                enabled = !state.removing,
                                highlighted = row.selected,
                                modifier = actions.semantics { selected = row.selected },
                            ) { tap { onRow(row.location) } }
                        }
                    }
                }
            }
        }
        SheetCard(
            R.drawable.ic_add,
            stringResource(R.string.vault_sheet_open_another),
            stringResource(R.string.vault_sheet_swipe_first).takeIf { state.full },
            enabled = !state.full && !state.removing,
            highlighted = false,
            modifier = noSwipe,
        ) { tap(onOpenAnother) }
    }
}

private val CardShape = RoundedCornerShape(12.dp)

// One card: an icon, a name on one line and a smaller second line. The passed modifier goes on the
// clickable node, where TalkBack finds its actions.
@Composable
private fun SheetCard(
    @DrawableRes icon: Int,
    text: String,
    second: String?,
    enabled: Boolean,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val content = if (highlighted) colors.onSecondaryContainer else colors.onSurface
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CardShape,
        color = if (highlighted) colors.secondaryContainer else colors.surfaceContainer,
        contentColor = if (enabled) content else content.copy(alpha = 0.38f),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(painterResource(icon), contentDescription = null)
            Column(Modifier.weight(1f)) {
                Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (second != null) Text(second, style = MaterialTheme.typography.bodySmall, color = LocalContentColor.current)
            }
        }
    }
}

// Tells vaults with the same name apart; null for a name only one vault has.
@Composable
private fun lastOpenedText(row: VaultSheetRow): String? = row.lastOpened?.let { last ->
    last.time?.let { stringResource(R.string.vault_sheet_last_opened, BackupFormat.dateTime(it)) } ?: stringResource(R.string.vault_sheet_last_opened_unknown)
}

// The question takes the card's place and is scrolled into view and read out.
@Composable
private fun RemoveQuestion(row: VaultSheetRow, question: Question, enabled: Boolean, waiting: Boolean, onCancel: () -> Unit, onRemove: () -> Unit) {
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(question.failed, waiting) { view.bringIntoView() }
    Surface(
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = CardShape,
        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(view).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp)) {
            if (question.failed) {
                Text(stringResource(R.string.vault_sheet_remove_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            if (waiting) Text(stringResource(R.string.vault_sheet_remove_waiting), style = MaterialTheme.typography.bodyMedium)
            val ask = stringResource(if (question.unverified) R.string.vault_sheet_remove_unverified else R.string.vault_sheet_remove_question, row.name)
            InlineConfirm(
                text = listOfNotNull(ask, lastOpenedText(row)).joinToString("\n"),
                action = stringResource(R.string.vault_sheet_remove),
                enabled = enabled,
                onCancel = onCancel,
                onConfirm = onRemove,
                cancelEnabled = enabled,
            )
        }
    }
}

/** Tag of the sheet's scrolling content, for tests. */
internal const val VAULT_SHEET_TAG = "vault_sheet"
