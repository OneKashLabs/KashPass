package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import org.onekash.kashpass.R
import org.onekash.kashpass.ui.components.ProtectWindow
import org.onekash.kashpass.ui.input.noAutofill

/** What the "New group name" field calls; see [EditorViewModel] for each. */
class GroupNameActions(
    val onOpen: () -> Unit = {},
    val onTyped: (String) -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onCancel: () -> Unit = {},
)

/**
 * Shows the group the entry goes into, as a menu of the vault's groups that ends with "New
 * group…". That row puts a name field in the menu's place until its check button, the keyboard's
 * Done or its cancel button closes it. [GroupFieldTest] covers both.
 */
@Composable
fun GroupField(state: EditorUiState, enabled: Boolean, onGroup: (String?) -> Unit, actions: GroupNameActions) {
    if (state.groupName == null) GroupMenu(state, enabled, onGroup, actions.onOpen) else GroupName(state.groupName, state.groupNamed != null, enabled, actions)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupMenu(state: EditorUiState, enabled: Boolean, onGroup: (String?) -> Unit, onNew: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val chosen = state.groups.firstOrNull { it.id == state.groupId } ?: state.groups.firstOrNull { it.isTopLevel }
    val topLabel = stringResource(R.string.editor_group_top_level)
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { if (enabled) open = it }) {
        OutlinedTextField(
            value = state.newGroup ?: chosen?.takeIf { !it.isTopLevel }?.label ?: topLabel,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(stringResource(R.string.editor_group)) },
            supportingText = if (state.newGroup == null) null else ({ Text(stringResource(R.string.editor_new_group_chosen)) }),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled).noAutofill(),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ProtectWindow()
            for (choice in state.groups) {
                val current = state.newGroup == null && choice === chosen
                DropdownMenuItem(
                    text = { Text(if (choice.isTopLevel) topLabel else choice.label) },
                    onClick = {
                        onGroup(if (choice.isTopLevel) null else choice.id)
                        open = false
                    },
                    trailingIcon = if (current) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null) }) else null,
                    modifier = Modifier.semantics { selected = current },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.editor_new_group)) },
                onClick = {
                    open = false
                    onNew()
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
            )
        }
    }
}

@Composable
private fun GroupName(name: String, taken: Boolean, enabled: Boolean, actions: GroupNameActions) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    // The cursor starts after a name chosen before.
    var typed by remember { mutableStateOf(TextFieldValue(name, TextRange(name.length))) }
    OutlinedTextField(
        value = typed,
        onValueChange = {
            typed = it
            actions.onTyped(it.text)
        },
        enabled = enabled,
        singleLine = true,
        label = { Text(stringResource(R.string.editor_new_group_name)) },
        supportingText = {
            Text(
                stringResource(if (taken) R.string.editor_new_group_taken else R.string.editor_new_group_note),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        trailingIcon = {
            Row {
                IconButton(onClick = actions.onCancel, enabled = enabled) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.editor_field_cancel))
                }
                IconButton(onClick = actions.onConfirm, enabled = enabled) {
                    Icon(painterResource(R.drawable.ic_check), stringResource(R.string.editor_new_group_use))
                }
            }
        },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { actions.onConfirm() }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus).noAutofill(),
    )
}
