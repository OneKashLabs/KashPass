package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.onekash.kashpass.R
import org.onekash.kashpass.ui.input.noAutofill

private val ROW = 48.dp

// Three rows and half of the next, which shows that the list scrolls.
private val LIST = ROW * 3.5f

/**
 * Shows the entry's tags as chips that a tap removes, then "Add tag", which opens a field over
 * the vault's other tags and, for a new one, a Create row. The section scrolls into view when the
 * field opens and as the keyboard rises. Every change goes through [onTags]. [TagsSectionTest]
 * covers the chips, the field and the rows.
 */
@Composable
fun TagsSection(state: TagEditorState, enabled: Boolean, onTags: (TagEditorState.() -> TagEditorState) -> Unit, modifier: Modifier = Modifier) {
    val view = remember { BringIntoViewRequester() }
    val open = state.input != null
    // The keyboard's rise recomposes this on every frame.
    val creates = remember(state) { state.creates }
    val suggestions = remember(state) { state.suggestions }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(open, keyboard, suggestions.size, creates == null) { if (open) view.bringIntoView() }
    Column(modifier.fillMaxWidth().bringIntoViewRequester(view)) {
        Text(stringResource(R.string.editor_tags), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (tag in state.applied) TagChip(tag, enabled) { onTags { remove(tag) } }
            if (!open) {
                AssistChip(
                    onClick = { onTags { open() } },
                    label = { Text(stringResource(R.string.editor_add_tag)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null, Modifier.size(InputChipDefaults.IconSize)) },
                    enabled = enabled,
                )
            }
        }
        if (state.input == null) return@Column
        TagField(state.input, enabled, onTags)
        if (suggestions.isEmpty() && creates == null) return@Column
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Column {
                LazyColumn(Modifier.heightIn(max = LIST).testTag(TAG_LIST_TAG)) {
                    items(suggestions, key = { it }) { tag ->
                        PickRow(tag, enabled) { onTags { add(tag).cancel() } }
                    }
                }
                if (creates != null) PickRow(stringResource(R.string.editor_create_tag, creates), enabled, R.drawable.ic_add) { onTags { commit() } }
            }
        }
    }
}

@Composable
private fun TagChip(tag: String, enabled: Boolean, onRemove: () -> Unit) {
    val remove = stringResource(R.string.editor_remove_tag, tag)
    InputChip(
        selected = false,
        onClick = onRemove,
        label = { Text(tag, Modifier.semantics { contentDescription = remove }) },
        enabled = enabled,
        trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = null, Modifier.size(InputChipDefaults.IconSize)) },
    )
}

@Composable
private fun TagField(input: String, enabled: Boolean, onTags: (TagEditorState.() -> TagEditorState) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    OutlinedTextField(
        value = input,
        onValueChange = { text -> onTags { typed(text) } },
        enabled = enabled,
        singleLine = true,
        label = { Text(stringResource(R.string.editor_tag)) },
        trailingIcon = {
            IconButton(onClick = { onTags { cancel() } }, enabled = enabled) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.editor_field_cancel))
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onTags { commit() } }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus).noAutofill(),
    )
}

@Composable
private fun PickRow(text: String, enabled: Boolean, icon: Int? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = ROW).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Tag of the list of the vault's tags, for tests. */
const val TAG_LIST_TAG = "editor_tag_list"
