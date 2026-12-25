package org.onekash.kashpass.ui.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import org.onekash.kashpass.R
import org.onekash.kashpass.ui.components.ProtectWindow
import org.onekash.kashpass.vault.index.AttachmentKind

/** Test tag of everything in the viewer. */
const val ATTACHMENT_SHEET_TAG = "attachment_sheet"

/** Test tag of the viewer's scrolling text. */
const val ATTACHMENT_TEXT_TAG = "attachment_text"

/** What the attachment rows and the viewer call; see [BrowseViewModel] for each. */
class AttachmentActions(
    val onOpen: (name: String) -> Unit = {},
    val onClose: () -> Unit = {},
    val onCopy: (copied: String, failed: String) -> Unit = { _, _ -> },
)

/**
 * Shows an attachment's [name]. A text one is a button that calls [onOpen]; any other says that it
 * can't be opened or is too large to. While [kind] is null, being read, only the name shows.
 */
@Composable
internal fun AttachmentRow(name: String, kind: AttachmentKind?, onOpen: () -> Unit) {
    val opens = kind == AttachmentKind.TEXT
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (opens) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier)
            .heightIn(min = 48.dp)
            // The chevron lines up with the icons of the buttons above.
            .padding(start = 24.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(R.drawable.ic_attach_file), contentDescription = null, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (kind != null && !opens) {
                Text(
                    stringResource(if (kind == AttachmentKind.TOO_LARGE) R.string.attachment_too_large else R.string.attachment_not_opened),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (opens) Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Shows a text attachment over the entry sheet: its name, Copy, and its text in blocks
 * ([TextBlocks]). The text can't be selected: a copy from a selection would not be marked
 * sensitive or cleared. Until the text is read only the name shows and Copy is off.
 * [AttachmentSheetTest] covers it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AttachmentSheet(attachment: OpenAttachment, snackbar: SnackbarHostState, actions: AttachmentActions) {
    // Held above the text, which goes and comes back when the vault is saved or reloaded, so the
    // position stays. Not saved instance state: that outlives the app's process and would move the
    // next file opened.
    val scroll = remember { LazyListState(attachment.position.block, attachment.position.offset) }
    // A rotation makes a new list; the view model keeps the position for it.
    DisposableEffect(attachment.position) {
        onDispose { attachment.position.set(scroll.firstVisibleItemIndex, scroll.firstVisibleItemScrollOffset) }
    }
    ModalBottomSheet(
        onDismissRequest = actions.onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.fillMaxHeight(),
        properties = ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        ProtectWindow()
        Box(Modifier.fillMaxSize().testTag(ATTACHMENT_SHEET_TAG)) {
            Column(Modifier.fillMaxSize()) {
                val blocks = attachment.blocks
                val name = attachment.name
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 24.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        name,
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        // The heading doesn't scroll, so a very long name must leave room for the
                        // text; the entry's row shows all of it.
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (blocks?.isEmpty() != true && !attachment.tooLongToCopy) {
                        val copied = stringResource(R.string.entry_copied, name)
                        val failed = stringResource(R.string.entry_copy_failed, name)
                        IconButton(onClick = { actions.onCopy(copied, failed) }, enabled = blocks != null) {
                            Icon(painterResource(R.drawable.ic_content_copy), stringResource(R.string.entry_copy, name))
                        }
                    }
                }
                if (attachment.tooLongToCopy) Note(stringResource(R.string.attachment_too_long_to_copy))
                if (blocks?.isEmpty() == true) Note(stringResource(R.string.attachment_empty))
                if (!blocks.isNullOrEmpty()) {
                    LazyColumn(
                        Modifier.fillMaxSize().testTag(ATTACHMENT_TEXT_TAG),
                        state = scroll,
                        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
                    ) {
                        items(blocks) { block ->
                            Text(
                                block,
                                Modifier.fillMaxWidth(),
                                // A line with no letters, as recovery codes have, reads left to
                                // right in every layout.
                                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.ContentOrLtr),
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun Note(text: String) = Text(
    text,
    Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)
