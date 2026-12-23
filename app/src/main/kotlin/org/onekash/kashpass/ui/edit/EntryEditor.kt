package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.onekash.kashpass.R
import org.onekash.kashpass.ui.format.SaveProblem
import org.onekash.kashpass.ui.input.NoPersonalizedLearning
import org.onekash.kashpass.ui.input.noAutofill
import org.onekash.kashpass.vault.save.SaveResult

/**
 * Shows the entry editor: the group ([GroupField]; not for an entry in the recycle bin), title,
 * user name, the password with its generator ([PasswordSection]), the one-time code section
 * ([OneTimeCodeSection], its key in [otpKey]), URL, notes and the tags ([TagsSection]), between
 * [EditorTopBar] and, while the keyboard is closed, [SaveBar]. Both Saves are disabled while
 * [EditorUiState.blocksSave], and the title field says when it is the title that is missing. While
 * a save runs, every control is disabled. A refusal the editor can explain shows above the form,
 * or as its first item while the keyboard is open, where the field being edited needs the height.
 * [EditorBarsTest] covers the bars and the refusal's place.
 * Everything comes from [state] and the [password] and [otpKey] fields.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryEditor(
    state: EditorUiState,
    password: TextFieldState,
    otpKey: TextFieldState = TextFieldState(),
    otpActions: OtpSectionActions = OtpSectionActions(),
    passwordActions: PasswordActions = PasswordActions(),
    onTitle: (String) -> Unit,
    onUserName: (String) -> Unit,
    onUrl: (String) -> Unit,
    onNotes: (String) -> Unit,
    onGroup: (String?) -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
    groupNameActions: GroupNameActions = GroupNameActions(),
    onTags: (TagEditorState.() -> TagEditorState) -> Unit = {},
) {
    val enabled = !state.saving
    val canSave = enabled && !state.blocksSave
    val typing = WindowInsets.isImeVisible
    val focus = LocalFocusManager.current
    val save = {
        // Closes the keyboard, so a refusal shows above the form.
        focus.clearFocus()
        onSave()
    }
    // Refusals the editor can explain; the other results show their choices in a sheet.
    val refusal = state.problem?.takeIf(SaveProblem::inline)
    Scaffold(
        topBar = { EditorTopBar(state, canSave, save, onClose) },
        bottomBar = { if (!typing) SaveBar(state.saving, canSave, save) },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding()) {
            if (refusal != null && !typing) Problem(refusal, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
            Column(
                Modifier.weight(1f).fillMaxWidth().testTag(EDITOR_FORM_TAG).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (refusal != null && typing) Problem(refusal)
                if (!state.inRecycleBin) GroupField(state, enabled, onGroup, groupNameActions)
                Field(state.title, onTitle, R.string.field_title, "Title" in state.protectedKeys, enabled, hint = R.string.editor_title_missing, hinted = state.needsTitle)
                Field(state.userName, onUserName, R.string.field_user_name, "UserName" in state.protectedKeys, enabled)
                PasswordSection(state.generator, password, enabled, passwordActions)
                OneTimeCodeSection(state.otp, otpKey, enabled, otpActions)
                Field(state.url, onUrl, R.string.field_url, "URL" in state.protectedKeys, enabled)
                Field(state.notes, onNotes, R.string.field_notes, "Notes" in state.protectedKeys, enabled, singleLine = false)
                TagsSection(state.tags, enabled, onTags, Modifier.padding(bottom = 24.dp))
            }
        }
    }
}

/**
 * Shows Cancel, the title and Save. After a close with unsaved changes, "Discard?" takes Cancel's
 * place ([EditorUiState.discardConfirm]). The title is cut first when the three don't fit, and
 * hides when less than [MIN_TITLE_WIDTH] is left for it. While a save runs, a spinner covers
 * Save's label.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorTopBar(state: EditorUiState, canSave: Boolean, onSave: () -> Unit, onClose: () -> Unit) {
    val enabled = !state.saving
    CenterAlignedTopAppBar(
        title = {
            Text(
                stringResource(if (state.adding) R.string.editor_title_new else R.string.editor_title_edit),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.hideBelow(MIN_TITLE_WIDTH).semantics { heading() },
            )
        },
        navigationIcon = {
            // A tonal error box, so the second tap is an answer to a visible question.
            if (state.discardConfirm) {
                Button(
                    onClick = onClose,
                    enabled = enabled,
                    modifier = Modifier.padding(start = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
                ) {
                    Text(stringResource(R.string.editor_discard_confirm), maxLines = 1, softWrap = false)
                }
            } else {
                TextButton(onClick = onClose, enabled = enabled) {
                    Text(stringResource(R.string.editor_cancel), style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false)
                }
            }
        },
        actions = {
            val saving = stringResource(R.string.editor_saving)
            Button(
                onClick = onSave,
                enabled = canSave,
                modifier = Modifier.padding(end = 12.dp).testTag(SAVE_TAG).semantics {
                    if (state.saving) {
                        contentDescription = saving
                        liveRegion = LiveRegionMode.Polite
                    }
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    // Laid out while the spinner shows too, so the button keeps its width.
                    Text(
                        stringResource(R.string.editor_save),
                        maxLines = 1,
                        softWrap = false,
                        modifier = if (state.saving) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier,
                    )
                    if (state.saving) Spinner()
                }
            }
        },
    )
}

/** Shows a second Save across the bottom of the screen, above the navigation bar. */
@Composable
private fun SaveBar(saving: Boolean, canSave: Boolean, onSave: () -> Unit) {
    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        Button(
            onClick = onSave,
            enabled = canSave,
            // At least 40 dp high, in a touch target of at least 48 dp; the button grows when its
            // label needs more height.
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(SAVE_BOTTOM_TAG),
        ) {
            if (saving) {
                Spinner()
                Spacer(Modifier.width(8.dp))
            }
            Text(stringResource(if (saving) R.string.editor_saving else R.string.editor_save), maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun Spinner() = CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)

private val MIN_TITLE_WIDTH = 80.dp

/** Draws nothing when the width offered is under [width]. */
private fun Modifier.hideBelow(width: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        if (constraints.maxWidth >= width.roundToPx()) placeable.place(0, 0)
    }
}

// Height of a text field's box, for the section rows between the fields, which have no box.
internal val EDITOR_ROW_HEIGHT = 56.dp

/**
 * Shows a standard field other than the password, in clear whatever the vault stores. One the
 * vault stores protected gets no autocorrect or keyboard learning. Autofill fills and saves no
 * field. While [hinted], [hint] takes the label's place, or shows inside the box under the label
 * when the field is focused and empty, so the box keeps its height.
 */
@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    protected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    hint: Int? = null,
    hinted: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val hintInside = focused && value.isEmpty()
    val field = @Composable {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.noAutofill(),
            enabled = enabled,
            label = { Text(stringResource(if (hint != null && hinted && !hintInside) hint else label)) },
            // Material shows a placeholder only in an empty box whose label is on the border, and
            // ignores one that a field gets later, so a field with a hint has one from the start.
            placeholder = hint?.let { { if (hinted) Text(stringResource(it)) } },
            singleLine = singleLine,
            minLines = if (singleLine) 1 else 3,
            keyboardOptions = if (protected) KeyboardOptions(autoCorrectEnabled = false) else KeyboardOptions.Default,
        )
    }
    if (protected) NoPersonalizedLearning(field) else field()
}

@Composable
private fun Problem(result: SaveResult, modifier: Modifier = Modifier) {
    Text(
        stringResource(SaveProblem.message(result)),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Tag of the Save in the top bar, for tests. */
const val SAVE_TAG = "editor_save"

/** Tag of the Save at the bottom, for tests. */
const val SAVE_BOTTOM_TAG = "editor_save_bottom"

/** Tag of the editor's scrolling form, for tests. */
const val EDITOR_FORM_TAG = "editor_form"
