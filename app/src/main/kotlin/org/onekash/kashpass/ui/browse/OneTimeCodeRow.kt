package org.onekash.kashpass.ui.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import org.onekash.kashpass.R
import org.onekash.kashpass.vault.otp.NoCodeReason
import org.onekash.kashpass.vault.otp.OtpReading

/**
 * Shows the entry's one-time code: the code grouped for reading, a ring with the seconds left and
 * the next code under it. While [revealed] is false both codes show as dots; the ring and seconds
 * stay. The eye button calls [onToggleReveal]; the copy button and a tap anywhere on the row pass
 * the current code to [onCopy], shown or hidden. The row recomputes on each whole second of
 * [clock] (milliseconds since the epoch) only while the screen is resumed, and at once on resume.
 * For TalkBack the code, the seconds and the next code are one node with the digits spaced, or
 * the seconds alone while hidden; it is not a live region, so the seconds are never announced.
 * Adds the two-keys line when another key gives different codes and the automatic-time line when
 * [manualTime] is true.
 */
@Composable
fun OneTimeCodeRow(
    code: OtpReading.Code,
    clock: () -> Long,
    manualTime: Boolean,
    revealed: Boolean,
    onToggleReveal: () -> Unit,
    onCopy: (String) -> Unit,
) {
    var now by remember { mutableLongStateOf(clock()) }
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(code, resumed) {
        while (resumed) {
            now = clock()
            delay(CodeClock.untilNextSecond(now))
        }
    }
    val state = CodeClock.state(code.spec, now)
    val seconds = state.secondsLeft.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val spoken = if (revealed) {
        pluralStringResource(R.plurals.otp_spoken, seconds, CodeClock.spoken(state.code), seconds, CodeClock.spoken(state.next))
    } else {
        pluralStringResource(R.plurals.otp_spoken_hidden, seconds, seconds)
    }
    val ringColor = when (state.stage) {
        CodeStage.NORMAL -> MaterialTheme.colorScheme.primary
        CodeStage.SOON -> MaterialTheme.colorScheme.tertiary
        CodeStage.URGENT -> MaterialTheme.colorScheme.error
    }
    val copyLabel = stringResource(R.string.otp_copy)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = copyLabel) { onCopy(state.code) }
            .padding(start = 24.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = spoken }) {
            Text(stringResource(R.string.otp_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // At large font scales the ring wraps under the code.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.Center) {
                Text(
                    CodeClock.display(state.code, revealed),
                    // Digits alone take the layout's direction, which swaps the two halves in a
                    // right-to-left one. EntrySheetTest pins it.
                    style = MaterialTheme.typography.headlineMedium.copy(textDirection = TextDirection.Ltr),
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                Box(Modifier.size(36.dp).align(Alignment.CenterVertically), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { state.secondsLeft.toFloat() / state.period },
                        modifier = Modifier.size(36.dp),
                        color = ringColor,
                        strokeWidth = 3.dp,
                    )
                    Text(
                        state.secondsLeft.toString(),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = ringColor,
                    )
                }
            }
            Text(
                stringResource(R.string.otp_next, CodeClock.display(state.next, revealed)),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onToggleReveal) {
            Icon(
                painterResource(if (revealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                stringResource(if (revealed) R.string.otp_hide_codes else R.string.otp_show_codes),
            )
        }
        IconButton(onClick = { onCopy(state.code) }) {
            Icon(painterResource(R.drawable.ic_content_copy), copyLabel)
        }
    }
    if (code.otherKeyDiffers) OtpNote(stringResource(R.string.otp_two_keys))
    if (manualTime) OtpNote(stringResource(R.string.otp_manual_time))
}

/** Shows why an entry with one-time code fields shows no code. */
@Composable
fun NoCodeLine(reason: NoCodeReason) {
    OtpNote(
        stringResource(
            when (reason) {
                NoCodeReason.INVALID_KEY -> R.string.otp_invalid_key
                NoCodeReason.UNSUPPORTED_SETTINGS -> R.string.otp_unsupported_settings
                NoCodeReason.HOTP -> R.string.otp_hotp
                NoCodeReason.STEAM -> R.string.otp_steam
            },
        ),
    )
}

@Composable
private fun OtpNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp),
    )
}
