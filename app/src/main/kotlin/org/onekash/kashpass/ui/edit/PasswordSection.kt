package org.onekash.kashpass.ui.edit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import org.onekash.kashpass.R
import org.onekash.kashpass.ui.input.NoPersonalizedLearning
import org.onekash.kashpass.ui.input.noAutofill
import org.onekash.kashpass.vault.generate.CharacterSet
import org.onekash.kashpass.vault.generate.GeneratorKind
import org.onekash.kashpass.vault.generate.GeneratorOptions
import org.onekash.kashpass.vault.generate.Strength
import org.onekash.kashpass.vault.generate.WordSeparator

/** What the password section's controls call; see [EditorViewModel] for each. */
class PasswordActions(
    val onChanged: () -> Unit = {},
    val onGenerate: () -> Unit = {},
    val onToggleShown: () -> Unit = {},
    val onToggleOptions: () -> Unit = {},
    val onOptions: (GeneratorOptions.() -> GeneratorOptions) -> Unit = {},
    val onCopy: () -> Unit = {},
    val onUndo: () -> Unit = {},
)

/**
 * Shows the password field, Copy and Undo after a password was generated, and a row that opens
 * the generator's options under it. The field has one button: generate while it is empty or the
 * options are open, show or hide otherwise, so a stored password is not replaced by a stray tap.
 * The field is a secure field with no keyboard learning or autofill, and has no copy of its own,
 * so Copy is a button. [PasswordSectionTest] covers the texts and buttons.
 */
@Composable
fun PasswordSection(state: GeneratorState, password: TextFieldState, enabled: Boolean, actions: PasswordActions) {
    LaunchedEffect(password) {
        snapshotFlow { password.text.toString() }.distinctUntilChanged().collect { actions.onChanged() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PasswordField(state, password, enabled, actions)
        if (state.canCopy || state.canUndo) Buttons(state, enabled, actions)
        when (state.copyResult) {
            PasswordCopy.NONE -> Unit
            PasswordCopy.COPIED -> Line(stringResource(R.string.editor_save_first), error = false)
            PasswordCopy.FAILED -> Line(stringResource(R.string.entry_copy_failed, stringResource(R.string.field_password)), error = true)
        }
        OptionsRow(state, enabled, actions.onToggleOptions)
        AnimatedVisibility(
            visible = state.open,
            enter = expandVertically(tween(200)) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(150)) + fadeOut(tween(150)),
        ) {
            Options(state.options, enabled, actions.onOptions)
        }
    }
}

@Composable
private fun PasswordField(state: GeneratorState, password: TextFieldState, enabled: Boolean, actions: PasswordActions) = NoPersonalizedLearning {
    OutlinedSecureTextField(
        state = password,
        modifier = Modifier.fillMaxWidth().noAutofill(),
        enabled = enabled,
        label = { Text(stringResource(R.string.field_password)) },
        textObfuscationMode = if (state.shown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        trailingIcon = {
            when {
                password.text.isEmpty() || state.open -> FieldButton(R.drawable.ic_refresh, R.string.editor_generate_now, enabled, actions.onGenerate)
                state.shown -> FieldButton(R.drawable.ic_visibility_off, R.string.editor_hide_password, enabled, actions.onToggleShown)
                else -> FieldButton(R.drawable.ic_visibility, R.string.editor_show_password, enabled, actions.onToggleShown)
            }
        },
    )
}

@Composable
private fun FieldButton(icon: Int, description: Int, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { Icon(painterResource(icon), stringResource(description)) }
}

@Composable
private fun Buttons(state: GeneratorState, enabled: Boolean, actions: PasswordActions) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        if (state.canCopy) {
            val copied = state.copyResult == PasswordCopy.COPIED
            TextButton(onClick = actions.onCopy, enabled = enabled) {
                ButtonIcon(if (copied) R.drawable.ic_check else R.drawable.ic_content_copy)
                Text(stringResource(if (copied) R.string.editor_copied else R.string.editor_copy))
            }
        }
        if (state.canUndo) {
            val description = stringResource(R.string.editor_undo_description)
            TextButton(onClick = actions.onUndo, enabled = enabled, modifier = Modifier.semantics { contentDescription = description }) {
                ButtonIcon(R.drawable.ic_undo)
                Text(stringResource(R.string.editor_undo))
            }
        }
    }
}

// Read out when it appears.
@Composable
private fun Line(text: String, error: Boolean) =
    Note(text, error, Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, TextAlign.Center)

@Composable
private fun OptionsRow(state: GeneratorState, enabled: Boolean, onToggle: () -> Unit) {
    val focus = LocalFocusManager.current
    val openness = stringResource(if (state.open) R.string.editor_options_open else R.string.editor_options_closed)
    // Down when closed, up when open. The icon is mirrored in right-to-left layouts, so it turns
    // the other way there.
    val down = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -90f else 90f
    val turn by animateFloatAsState(if (state.open) -down else down, tween(200), label = "chevron")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            // The keyboard would cover the options.
            .clickable(enabled = enabled, role = Role.Button) {
                focus.clearFocus()
                onToggle()
            }
            .semantics { stateDescription = openness },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.editor_generate), style = MaterialTheme.typography.titleSmall)
            Text(summary(state.options), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, modifier = Modifier.rotate(turn))
    }
}

@Composable
private fun summary(options: GeneratorOptions): String = when (options.kind) {
    GeneratorKind.CHARACTERS -> {
        val sets = CharacterSet.entries.filter { it in options.sets }
            .map { stringResource(if (it == CharacterSet.SYMBOLS) R.string.editor_symbols_summary else setLabel(it)) }
        pluralStringResource(R.plurals.editor_characters, options.length, options.length) + " · " + sets.joinToString(" ")
    }
    GeneratorKind.WORDS -> listOfNotNull(
        pluralStringResource(R.plurals.editor_words, options.words, options.words),
        if (options.separator == WordSeparator.SPACE) stringResource(R.string.editor_space_summary) else options.separator.character.toString(),
        if (options.capitalize) stringResource(R.string.editor_capitals_summary) else null,
        if (options.addNumber) stringResource(R.string.editor_number_summary) else null,
    ).joinToString(" · ")
}

private fun setLabel(set: CharacterSet) = when (set) {
    CharacterSet.UPPER -> R.string.editor_upper
    CharacterSet.LOWER -> R.string.editor_lower
    CharacterSet.DIGITS -> R.string.editor_digits
    CharacterSet.SYMBOLS -> R.string.editor_symbols
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Options(options: GeneratorOptions, enabled: Boolean, onOptions: (GeneratorOptions.() -> GeneratorOptions) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            GeneratorKind.entries.forEachIndexed { i, kind ->
                SegmentedButton(
                    selected = options.kind == kind,
                    onClick = { onOptions { copy(kind = kind) } },
                    shape = SegmentedButtonDefaults.itemShape(i, GeneratorKind.entries.size),
                    enabled = enabled,
                ) {
                    Text(stringResource(if (kind == GeneratorKind.CHARACTERS) R.string.editor_kind_characters else R.string.editor_kind_words))
                }
            }
        }
        when (options.kind) {
            GeneratorKind.CHARACTERS -> {
                Count(
                    options.length, GeneratorOptions.LENGTHS, enabled, R.string.editor_length, R.string.editor_shorter, R.string.editor_longer,
                ) { onOptions { withLength(it) } }
                Chips {
                    for (set in CharacterSet.entries) {
                        CheckChip(stringResource(setLabel(set)), null, set in options.sets, enabled) { onOptions { toggling(set) } }
                    }
                }
                SwitchRow(R.string.editor_look_alikes, R.string.editor_look_alikes_list, options.avoidLookAlikes, enabled) {
                    onOptions { copy(avoidLookAlikes = it) }
                }
            }
            GeneratorKind.WORDS -> {
                Count(
                    options.words, GeneratorOptions.WORD_COUNTS, enabled, R.string.editor_word_count, R.string.editor_fewer_words, R.string.editor_more_words,
                ) { onOptions { withWords(it) } }
                Text(stringResource(R.string.editor_separator), style = MaterialTheme.typography.bodyMedium)
                Chips {
                    for (separator in WordSeparator.entries) {
                        val name = stringResource(separatorName(separator))
                        val label = if (separator == WordSeparator.SPACE) name else separator.character.toString()
                        CheckChip(label, name, separator == options.separator, enabled) { onOptions { copy(separator = separator) } }
                    }
                }
                SwitchRow(R.string.editor_capitalize, null, options.capitalize, enabled) { onOptions { copy(capitalize = it) } }
                SwitchRow(R.string.editor_add_number, null, options.addNumber, enabled) { onOptions { copy(addNumber = it) } }
            }
        }
        StrengthLine(options)
    }
}

private fun separatorName(separator: WordSeparator) = when (separator) {
    WordSeparator.HYPHEN -> R.string.editor_hyphen
    WordSeparator.DOT -> R.string.editor_dot
    WordSeparator.UNDERSCORE -> R.string.editor_underscore
    WordSeparator.SPACE -> R.string.editor_space
}

// A number with a button on each side and a slider under it.
@Composable
private fun Count(value: Int, range: IntRange, enabled: Boolean, label: Int, less: Int, more: Int, onValue: (Int) -> Unit) {
    val name = stringResource(label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        FieldButton(R.drawable.ic_remove, less, enabled && value > range.first) { onValue(value - 1) }
        Text(value.toString(), style = MaterialTheme.typography.titleMedium)
        FieldButton(R.drawable.ic_add, more, enabled && value < range.last) { onValue(value + 1) }
    }
    Slider(
        value = value.toFloat(),
        onValueChange = { onValue(it.roundToInt()) },
        enabled = enabled,
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = range.last - range.first - 1,
        modifier = Modifier.semantics {
            contentDescription = name
            stateDescription = value.toString()
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun CheckChip(label: String, name: String?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, if (name == null) Modifier else Modifier.semantics { contentDescription = name }) },
        enabled = enabled,
        leadingIcon = if (selected) ({ Icon(painterResource(R.drawable.ic_check), null, Modifier.size(FilterChipDefaults.IconSize)) }) else null,
    )
}

@Composable
private fun SwitchRow(label: Int, detail: Int?, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
            if (detail != null) Text(stringResource(detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

// The text says what the bar shows, so the bar is not read. The bar is full at 128 bits.
@Composable
private fun StrengthLine(options: GeneratorOptions) {
    val bits = options.roundedBits
    val strength = Strength.of(bits)
    val word = when (strength) {
        Strength.WEAK -> R.string.editor_weak
        Strength.STRONG -> R.string.editor_strong
        Strength.VERY_STRONG -> R.string.editor_very_strong
    }
    LinearProgressIndicator(
        progress = { (bits / 128f).coerceAtMost(1f) },
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
        color = if (strength == Strength.WEAK) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
    Text(
        stringResource(R.string.editor_strength, stringResource(word), bits),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
