package org.onekash.kashpass.ui.browse

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.testing.assertWhole
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.onekash.kashpass.vault.doc.ProtectedText
import org.onekash.kashpass.vault.index.EntryDetails
import org.onekash.kashpass.vault.index.EntryField
import org.onekash.kashpass.vault.index.FieldKind
import org.onekash.kashpass.vault.index.FieldValue
import org.onekash.kashpass.vault.index.PreviousPassword
import org.onekash.kashpass.vault.otp.OtpInput
import org.onekash.kashpass.vault.otp.OtpReading
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class PreviousPasswordsTest {

    @get:Rule
    val rule = createComposeRule()

    private val items = listOf(
        PreviousPassword(ProtectedText.of("second"), Instant.parse("2026-12-03T10:00:00Z")),
        PreviousPassword(ProtectedText.of("first"), null),
    )
    private var state by mutableStateOf<PreviousPasswordsState?>(PreviousPasswordsState(items))
    private val calls = mutableListOf<String>()

    private var details = EntryDetails(
        id = "1", title = "Bank", groupName = null, attachmentNames = emptyList(),
        fields = listOf(
            EntryField("UserName", FieldKind.USER_NAME, FieldValue.Plain("alice")),
            EntryField("Password", FieldKind.PASSWORD, FieldValue.Protected(ProtectedText.of("now"))),
            EntryField("URL", FieldKind.URL, FieldValue.Plain("https://bank.example")),
        ),
    )

    private fun show() = rule.setContent {
        KashPassTheme {
            EntrySheet(
                details = details,
                revealed = emptySet(),
                snackbar = SnackbarHostState(),
                onDismiss = {},
                onToggleReveal = {},
                onCopy = { _, _, _ -> },
                shown = details.fields.associate { it.name to ShownField(it.value, insertsPassword = false, keepsPlaceholders = false) },
                zone = ZoneOffset.UTC,
                previous = state,
                previousActions = PreviousPasswordActions(
                    onToggle = { calls += "toggle" },
                    onToggleReveal = { calls += "reveal $it" },
                    onCopy = { i, copied, failed -> calls += "copy $i, $copied, $failed" },
                ),
            )
        }
    }

    private val row get() = rule.onNodeWithText("Previous passwords (2)")

    @Test
    fun `the row sits between the password and the next field, closed`() {
        show()
        val at = row.getUnclippedBoundsInRoot()
        assertTrue(rule.onNodeWithText("Password").getUnclippedBoundsInRoot().bottom <= at.top)
        assertTrue(at.bottom <= rule.onNodeWithText("URL").getUnclippedBoundsInRoot().top)
        rule.onNode(hasText("Previous passwords (2)") and hasStateDescription("Closed")).performClick()
        assertEquals(listOf("toggle"), calls)
        rule.onNodeWithText("Until", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the row comes before the one-time code`() {
        val setup = (OtpInput.parse("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ") as OtpInput.Valid).setup
        details = details.copy(oneTimeCode = OtpReading.Code(setup.spec(), "TimeOtp-Secret-Base32", setup.secret, setOf("TimeOtp-Secret-Base32"), false))
        show()
        assertTrue(row.getUnclippedBoundsInRoot().bottom <= rule.onNodeWithText("One-time code", useUnmergedTree = true).getUnclippedBoundsInRoot().top)
    }

    @Test
    fun `an entry without previous passwords has no row`() {
        state = null
        show()
        rule.onNodeWithText("Previous passwords", substring = true).assertDoesNotExist()
    }

    @Test
    fun `open, each row is masked, named by its date, and shows and copies its own password`() {
        state = PreviousPasswordsState(items, open = true, revealed = setOf(1))
        show()
        rule.onNodeWithText("Until Dec 3, 2026").assertExists()
        rule.onNodeWithText("second").assertDoesNotExist()
        rule.onNodeWithText("first").assertExists()
        rule.onNodeWithContentDescription("Show previous password until Dec 3, 2026").performClick()
        rule.onNodeWithContentDescription("Copy previous password until Dec 3, 2026").performClick()
        rule.onNodeWithContentDescription("Hide Previous password").performClick()
        assertEquals(listOf("reveal 0", "copy 0, Previous password copied. Clears in 30 s., Couldn't copy Previous password.", "reveal 1"), calls)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h2000dp", fontScale = 2.0f)
    fun `at 200 percent font size on a narrow screen the rows show whole`() {
        state = PreviousPasswordsState(items, open = true)
        show()
        rule.assertWhole("Previous passwords (2)", "Until Dec 3, 2026")
    }
}
