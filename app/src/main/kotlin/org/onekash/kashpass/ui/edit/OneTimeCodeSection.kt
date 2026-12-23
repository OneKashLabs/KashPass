package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import org.onekash.kashpass.R
import org.onekash.kashpass.ui.input.NoPersonalizedLearning
import org.onekash.kashpass.ui.input.noAutofill
import org.onekash.kashpass.vault.otp.OtpAlgorithm
import org.onekash.kashpass.vault.otp.OtpInput

/** What the one-time code section's controls call; see [EditorViewModel] for each. */
class OtpSectionActions(
    val onScan: () -> Unit = {},
    val onChooseImage: () -> Unit = {},
    val onEnterKey: () -> Unit = {},
    val onKeyChanged: () -> Unit = {},
    val onSwitch: (Boolean) -> Unit = {},
    val onUndoRemove: () -> Unit = {},
    val onToggleSettings: () -> Unit = {},
    val onDigits: (Int) -> Unit = {},
    val onPeriod: (String) -> Unit = {},
    val onAlgorithm: (OtpAlgorithm) -> Unit = {},
)

/**
 * Shows the editor's one-time code section under a switch. Off, the section is the switch alone,
 * or "Removed when you save." with Undo after switching off an entry with a code or key
 * fields. On, an entry
 * with a code shows its settings with Replace; otherwise a full-width Scan QR code button, then
 * Choose image and Enter key ([EqualButtons]). The key field is a secure field with no keyboard
 * learning, autocorrect or autofill; under it the key's settings or what is wrong with it, and
 * what a link is for. No code is shown before Save, so the key is saved before the user confirms
 * a code on the site and is never lost. [EntryEditorTest] covers the texts and buttons.
 */
@Composable
fun OneTimeCodeSection(otp: OtpEditorState, key: TextFieldState, enabled: Boolean, actions: OtpSectionActions) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = EDITOR_ROW_HEIGHT)
                .toggleable(value = otp.switchOn, enabled = enabled, role = Role.Switch, onValueChange = actions.onSwitch)
                .semantics { heading() }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.otp_section), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Switch(checked = otp.switchOn, onCheckedChange = null, enabled = enabled)
        }
        when {
            otp.removed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.otp_removed), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = actions.onUndoRemove, enabled = enabled) { Text(stringResource(R.string.otp_undo)) }
            }
            !otp.switchOn -> Unit
            otp.current != null && !otp.keyOpen -> {
                Text(stringResource(R.string.otp_current, otp.current.digits, otp.current.period), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = actions.onEnterKey, enabled = enabled) { Text(stringResource(R.string.otp_replace)) }
            }
            else -> {
                if (otp.current != null) Text(stringResource(R.string.otp_replaces_current), style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton(onClick = actions.onScan, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    ButtonIcon(R.drawable.ic_qr_code_scanner, OTP_SCAN_ICON_TAG)
                    Text(stringResource(R.string.otp_scan))
                }
                EqualButtons {
                    OutlinedButton(onClick = actions.onChooseImage, enabled = enabled, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                        ButtonIcon(R.drawable.ic_image, OTP_IMAGE_ICON_TAG)
                        Text(stringResource(R.string.otp_choose_image), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (!otp.keyOpen) {
                        OutlinedButton(onClick = actions.onEnterKey, enabled = enabled, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                            ButtonIcon(R.drawable.ic_key, OTP_KEY_ICON_TAG)
                            Text(stringResource(R.string.otp_enter_key), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                otp.scanProblem?.let { Note(stringResource(scanMessage(it)), error = true) }
                if (otp.keyOpen) KeyInput(otp, key, enabled, actions)
            }
        }
    }
}

// Test tags of the icons on the setup buttons.
const val OTP_SCAN_ICON_TAG = "otp_scan_icon"
const val OTP_IMAGE_ICON_TAG = "otp_image_icon"
const val OTP_KEY_ICON_TAG = "otp_key_icon"

/**
 * Lays out [buttons] at one width: side by side when the widest fits its share of the row whole,
 * else one above the other across the row.
 */
@Composable
private fun EqualButtons(buttons: @Composable () -> Unit) = Layout(buttons, Modifier.fillMaxWidth()) { measurables, constraints ->
    val gap = 8.dp.roundToPx()
    val share = (constraints.maxWidth - gap * (measurables.size - 1)) / measurables.size
    val row = measurables.all { it.maxIntrinsicWidth(constraints.maxHeight) <= share }
    val width = if (row) share else constraints.maxWidth
    val placed = measurables.map { it.measure(constraints.copy(minWidth = width, maxWidth = width, minHeight = 0)) }
    layout(constraints.maxWidth, if (row) placed.maxOf { it.height } else placed.sumOf { it.height }) {
        var at = 0
        for (button in placed) {
            if (row) button.placeRelative(at, 0) else button.placeRelative(0, at)
            at += if (row) width + gap else button.height
        }
    }
}

// The button's text names it, so the icon is not read.
@Composable
internal fun ButtonIcon(icon: Int, tag: String = "") {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize).testTag(tag))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
}

@Composable
private fun KeyInput(otp: OtpEditorState, key: TextFieldState, enabled: Boolean, actions: OtpSectionActions) {
    LaunchedEffect(key) {
        snapshotFlow { key.text.toString() }.distinctUntilChanged().collect { actions.onKeyChanged() }
    }
    var revealed by remember { mutableStateOf(false) }
    NoPersonalizedLearning {
        OutlinedSecureTextField(
            state = key,
            modifier = Modifier.fillMaxWidth().noAutofill(),
            enabled = enabled,
            label = { Text(stringResource(R.string.otp_key_label)) },
            isError = otp.keyProblem != null,
            supportingText = {
                val period = otp.periodSeconds
                Text(
                    when {
                        otp.keyProblem != null -> problemMessage(otp.keyProblem)
                        otp.keyValid && period != null -> stringResource(R.string.otp_valid, otp.digits, period, algorithmLabel(otp.algorithm))
                        otp.keyValid -> stringResource(R.string.otp_period_needed)
                        else -> stringResource(R.string.otp_key_supporting)
                    },
                )
            },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            textObfuscationMode = if (revealed) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
            trailingIcon = {
                val description = stringResource(if (revealed) R.string.otp_hide_key else R.string.otp_show_key)
                IconButton(onClick = { revealed = !revealed }, modifier = Modifier.semantics { contentDescription = description }) {
                    Icon(painterResource(if (revealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility), contentDescription = null)
                }
            },
        )
    }
    linkFor(otp.linkIssuer, otp.linkAccount)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    Note(stringResource(R.string.otp_save_first))
    if (otp.replaces.isNotEmpty()) Note(pluralStringResource(R.plurals.otp_replaces, otp.replaces.size, otp.replaces.joinToString(", ") { "'$it'" }))
    TextButton(onClick = actions.onToggleSettings, enabled = enabled) { Text(stringResource(R.string.otp_other_settings)) }
    if (otp.settingsOpen) Settings(otp, enabled, actions)
}

@Composable
private fun Settings(otp: OtpEditorState, enabled: Boolean, actions: OtpSectionActions) {
    Text(stringResource(R.string.otp_digits), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (d in OtpInput.DIGITS) {
            FilterChip(selected = otp.digits == d, onClick = { actions.onDigits(d) }, label = { Text(d.toString()) }, enabled = enabled)
        }
    }
    OutlinedTextField(
        value = otp.period,
        onValueChange = actions.onPeriod,
        modifier = Modifier.fillMaxWidth().noAutofill(),
        enabled = enabled,
        label = { Text(stringResource(R.string.otp_period)) },
        isError = otp.periodSeconds == null,
        supportingText = if (otp.periodSeconds == null) ({ Text(stringResource(R.string.otp_period_error)) }) else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    Text(stringResource(R.string.otp_algorithm), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (a in OtpAlgorithm.entries) {
            FilterChip(selected = otp.algorithm == a, onClick = { actions.onAlgorithm(a) }, label = { Text(algorithmLabel(a)) }, enabled = enabled)
        }
    }
}

// Names what a link is for: "For issuer · account", either alone, or null when it names neither.
@Composable
private fun linkFor(issuer: String?, account: String?): String? = when {
    issuer != null && account != null -> stringResource(R.string.otp_link_for_both, issuer, account)
    else -> (issuer ?: account)?.let { stringResource(R.string.otp_link_for, it) }
}

@Composable
internal fun Note(text: String, error: Boolean = false, modifier: Modifier = Modifier, align: TextAlign? = null) {
    Text(
        text,
        modifier = modifier,
        textAlign = align,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun algorithmLabel(algorithm: OtpAlgorithm) = stringResource(
    when (algorithm) {
        OtpAlgorithm.SHA1 -> R.string.otp_sha1
        OtpAlgorithm.SHA256 -> R.string.otp_sha256
        OtpAlgorithm.SHA512 -> R.string.otp_sha512
    },
)

@Composable
private fun problemMessage(invalid: OtpInput.Invalid): String = when (invalid.problem) {
    OtpInput.Problem.BAD_CHARACTER -> {
        val character = invalid.character?.toString().orEmpty()
        when (invalid.likely.size) {
            0 -> stringResource(R.string.otp_bad_character, character)
            1 -> stringResource(R.string.otp_bad_character_likely, character, invalid.likely[0].toString())
            else -> stringResource(
                R.string.otp_bad_character_likely, character,
                stringResource(R.string.otp_or, invalid.likely[0].toString(), invalid.likely[1].toString()),
            )
        }
    }
    OtpInput.Problem.EMPTY_KEY -> stringResource(R.string.otp_empty_key)
    OtpInput.Problem.TOO_SHORT -> stringResource(R.string.otp_too_short)
    OtpInput.Problem.NOT_A_LINK -> stringResource(R.string.otp_not_a_link)
    OtpInput.Problem.HOTP -> stringResource(R.string.otp_link_hotp)
    OtpInput.Problem.STEAM -> stringResource(R.string.otp_link_steam)
    OtpInput.Problem.UNSUPPORTED_ALGORITHM, OtpInput.Problem.UNSUPPORTED_DIGITS, OtpInput.Problem.BAD_PERIOD -> stringResource(R.string.otp_link_settings)
}

internal fun scanMessage(problem: ScanProblem) = when (problem) {
    ScanProblem.CAMERA_OFF -> R.string.otp_camera_off
    ScanProblem.CAMERA_FAILED -> R.string.otp_camera_failed
    ScanProblem.NOT_A_SETUP_LINK -> R.string.otp_qr_not_setup
    ScanProblem.HOTP_LINK -> R.string.otp_link_hotp
    ScanProblem.STEAM_LINK -> R.string.otp_link_steam
    ScanProblem.LINK_SETTINGS -> R.string.otp_link_settings
    ScanProblem.NO_QR_CODE -> R.string.otp_no_qr
    ScanProblem.UNREADABLE_IMAGE -> R.string.otp_unreadable_image
}
