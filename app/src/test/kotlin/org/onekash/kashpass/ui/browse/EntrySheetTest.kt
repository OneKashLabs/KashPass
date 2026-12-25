package org.onekash.kashpass.ui.browse

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.time.Instant
import java.time.ZoneOffset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.testing.assertLeftToRight
import org.onekash.kashpass.ui.format.EntryTimes
import org.onekash.kashpass.testing.assertOpenedWindowProtected
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.onekash.kashpass.vault.doc.ProtectedText
import org.onekash.kashpass.vault.index.EntryDetails
import org.onekash.kashpass.vault.index.EntryField
import org.onekash.kashpass.vault.index.FieldKind
import org.onekash.kashpass.vault.index.FieldValue
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class EntrySheetTest {

    @get:Rule
    val rule = createComposeRule()

    private val zone = ZoneOffset.UTC
    private val now = Instant.parse("2026-10-21T12:00:00Z")
    private val opened = mutableListOf<String>()
    private val tags = mutableListOf<String>()

    private fun details(url: FieldValue = FieldValue.Plain("https://bank.example/login"), expiry: Instant? = null) = EntryDetails(
        id = "1",
        title = "Bank",
        groupName = "Banking",
        fields = listOf(EntryField("URL", FieldKind.URL, url)),
        attachmentNames = emptyList(),
        created = Instant.parse("2024-03-12T09:30:00Z"),
        modified = Instant.parse("2026-10-18T12:00:00Z"),
        expiry = expiry,
        tags = listOf("work", "money"),
    )

    private val copied = mutableListOf<String>()
    private val confirmed = mutableListOf<String>()
    private var cancels = 0

    // Each field shown as stored, as when it holds no reference.
    private fun asStored(details: EntryDetails) = details.fields.associate { it.name to ShownField(it.value, false, false) }

    private fun show(
        details: EntryDetails,
        shown: Map<String, ShownField>? = asStored(details),
        confirming: String? = null,
        revealed: Set<String> = emptySet(),
    ) = rule.setContent {
        KashPassTheme {
            EntrySheet(
                details = details,
                revealed = revealed,
                snackbar = SnackbarHostState(),
                onDismiss = {},
                onToggleReveal = {},
                onCopy = { field, _, _ -> copied += field.name },
                shown = shown,
                confirming = confirming,
                onConfirmCopy = { field, _, _ -> confirmed += field.name },
                onCancelCopy = { cancels++ },
                now = now,
                zone = zone,
                onOpenUrl = { opened += it; true },
                onTag = { tags += it },
            )
        }
    }

    // The RFC 6238 SHA-1 key "12345678901234567890" in Base32.
    private val otpSetup = (org.onekash.kashpass.vault.otp.OtpInput.parse("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ") as org.onekash.kashpass.vault.otp.OtpInput.Valid).setup

    private fun codeDetails(otherKeyDiffers: Boolean = false) = details().copy(
        fields = listOf(
            EntryField("Password", FieldKind.PASSWORD, FieldValue.Protected(org.onekash.kashpass.vault.doc.ProtectedText.of("pw"))),
            EntryField("URL", FieldKind.URL, FieldValue.Plain("https://example.com")),
            EntryField("TimeOtp-Secret-Base32", FieldKind.OTP_KEY, FieldValue.Protected(otpSetup.secret)),
        ),
        oneTimeCode = org.onekash.kashpass.vault.otp.OtpReading.Code(otpSetup.spec(), "TimeOtp-Secret-Base32", otpSetup.secret, setOf("TimeOtp-Secret-Base32"), otherKeyDiffers),
    )

    private val codes = mutableListOf<String>()
    private var codeToggles = 0

    // 59 s after the epoch, in the RFC 6238 test vector's period; the sheet's clock follows the
    // test's main clock.
    private fun showCode(details: EntryDetails, startMillis: Long = 59_000L, manualTime: Boolean = false, codeRevealed: Boolean = true) {
        rule.mainClock.autoAdvance = false
        val base = rule.mainClock.currentTime
        rule.setContent {
            KashPassTheme {
                EntrySheet(
                    details = details,
                    revealed = emptySet(),
                    snackbar = SnackbarHostState(),
                    onDismiss = {},
                    onToggleReveal = {},
                    onCopy = { field, _, _ -> copied += field.name },
                    shown = asStored(details),
                    now = now,
                    zone = zone,
                    codeClock = { startMillis + rule.mainClock.currentTime - base },
                    manualTime = manualTime,
                    onCopyCode = { code, _, _ -> codes += code },
                    codeRevealed = codeRevealed,
                    onToggleCodeReveal = { codeToggles++ },
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()
    }

    @Test
    fun `codes are hidden until shown, the ring's seconds stay, and the row copies while hidden`() {
        showCode(codeDetails(), codeRevealed = false)
        rule.onNodeWithContentDescription("One-time code, hidden. 1 second left.").assertExists()
        rule.onNodeWithContentDescription("2 8 7 0 8 2", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Show one-time code").performClick()
        assertEquals(1, codeToggles)
        rule.onNodeWithContentDescription("One-time code, hidden. 1 second left.").performClick()
        rule.onNodeWithContentDescription("Copy one-time code").performClick()
        assertEquals(listOf("287082", "287082"), codes)
    }

    @Test
    fun `shown codes offer Hide`() {
        showCode(codeDetails(), codeRevealed = true)
        rule.onNodeWithContentDescription("Hide one-time code").performClick()
        assertEquals(1, codeToggles)
    }

    @Test
    fun `the code row sits after the password and the key line comes last`() {
        showCode(codeDetails(), codeRevealed = false)
        fun top(node: androidx.compose.ui.test.SemanticsNodeInteraction) = node.fetchSemanticsNode().positionInRoot.y
        val password = top(rule.onNodeWithText("Password"))
        val code = top(rule.onNodeWithContentDescription("One-time code, hidden. 1 second left."))
        val url = top(rule.onNodeWithText("URL"))
        val key = top(rule.onNodeWithText("One-time code key"))
        assertEquals(listOf(password, code, url, key), listOf(password, code, url, key).sorted())
        assertTrue(password < code && code < url)
    }

    @Test
    fun `the code row shows the code, the seconds left and the next code as one TalkBack node`() {
        showCode(codeDetails())
        // RFC 6238 at 59 s: 287082 (6 digits of 94287082); the next period's code is 359152.
        rule.onNodeWithContentDescription("One-time code, 2 8 7 0 8 2. 1 second left. Next code, 3 5 9 1 5 2.").assertExists()
        rule.onNodeWithText("One-time code key").assertExists()
        rule.onNodeWithContentDescription("Copy one-time code").performClick()
        assertEquals(listOf("287082"), codes)
    }

    @Test
    fun `the code changes at the period boundary and the next code becomes the current one`() {
        showCode(codeDetails())
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithContentDescription("One-time code, 3 5 9 1 5 2. 30 seconds left.", substring = true).assertExists()
        rule.onNodeWithContentDescription("Copy one-time code").performClick()
        assertEquals(listOf("359152"), codes)
    }

    @Test
    fun `the set-up banner shows above the code row and dismisses`() {
        var dismissed = 0
        rule.setContent {
            KashPassTheme {
                val d = codeDetails()
                EntrySheet(
                    details = d, revealed = emptySet(), snackbar = SnackbarHostState(), onDismiss = {}, onToggleReveal = {},
                    onCopy = { _, _, _ -> }, shown = asStored(d), now = now, zone = zone,
                    codeSetUpBanner = true, onDismissCodeSetUp = { dismissed++ },
                )
            }
        }
        rule.onNodeWithText("Enter this code on the site to finish turning on two-step verification.").assertExists()
        rule.onNodeWithContentDescription("Dismiss").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `two different keys and manual time each add a line`() {
        showCode(codeDetails(otherKeyDiffers = true), manualTime = true)
        rule.onNodeWithText("This entry has two different keys. This code matches KeePass 2; some other apps show a different one.").assertExists()
        rule.onNodeWithText("Codes depend on the phone's time, and automatic time is off.").assertExists()
    }

    @Test
    fun `fields that give no code say why and show no code row`() {
        val reasons = mapOf(
            org.onekash.kashpass.vault.otp.NoCodeReason.INVALID_KEY to "No code: the key isn't valid.",
            org.onekash.kashpass.vault.otp.NoCodeReason.UNSUPPORTED_SETTINGS to "No code: KashPass can't make codes with these settings.",
            org.onekash.kashpass.vault.otp.NoCodeReason.HOTP to "No code: counter-based codes (HOTP) aren't supported.",
            org.onekash.kashpass.vault.otp.NoCodeReason.STEAM to "No code: Steam codes aren't supported.",
        )
        var reason by androidx.compose.runtime.mutableStateOf(org.onekash.kashpass.vault.otp.NoCodeReason.INVALID_KEY)
        rule.setContent {
            KashPassTheme {
                val d = details().copy(oneTimeCode = org.onekash.kashpass.vault.otp.OtpReading.NoCode(reason))
                EntrySheet(details = d, revealed = emptySet(), snackbar = SnackbarHostState(), onDismiss = {}, onToggleReveal = {}, onCopy = { _, _, _ -> }, shown = asStored(d), now = now, zone = zone)
            }
        }
        for ((r, text) in reasons) {
            reason = r
            rule.onNodeWithText(text).assertExists()
            rule.onNodeWithContentDescription("Copy one-time code").assertDoesNotExist()
        }
    }

    @Test
    fun `the footer says when it was created and edited`() {
        show(details())
        val created = EntryTimes.date(Instant.parse("2024-03-12T09:30:00Z"), zone)
        rule.onNodeWithText("Created $created · Edited 3 days ago").performScrollTo().assertExists()
    }

    @Test
    fun `an expired entry says so under the title`() {
        show(details(expiry = Instant.parse("2026-10-01T00:00:00Z")))
        rule.onNodeWithText("Expired 2 weeks ago · ${EntryTimes.date(Instant.parse("2026-10-01T00:00:00Z"), zone)}").assertExists()
    }

    @Test
    fun `an expiry within the week counts the days`() {
        val soon = Instant.parse("2026-10-24T12:00:00Z")
        show(details(expiry = soon))
        rule.onNodeWithText("Expires in 3 days · ${EntryTimes.date(soon, zone)}").assertExists()
    }

    @Test
    fun `a later expiry joins the footer`() {
        val later = Instant.parse("2027-12-01T00:00:00Z")
        show(details(expiry = later))
        rule.onNodeWithText("Expires ${EntryTimes.date(later, zone)}", substring = true).performScrollTo().assertExists()
    }

    @Test
    fun `tapping a tag chip searches for that tag`() {
        show(details())
        rule.onNodeWithText("money").performClick()
        assertEquals(listOf("money"), tags)
    }

    @Test
    fun `a web URL opens in the browser`() {
        show(details())
        rule.onNodeWithContentDescription("Open URL").performClick()
        assertEquals(listOf("https://bank.example/login"), opened)
    }

    @Test
    fun `a command URL has no open button`() {
        show(details(url = FieldValue.Plain("cmd://calc.exe")))
        rule.onNodeWithContentDescription("Open URL").assertDoesNotExist()
    }

    @Test
    fun `an unresolved field reference has no open button`() {
        show(details(url = FieldValue.Plain("{REF:U@I:1234}")))
        rule.onNodeWithContentDescription("Open URL").assertDoesNotExist()
    }

    private fun holder() = EntryDetails(
        id = "14",
        title = "Reference Holder",
        groupName = null,
        fields = listOf(
            EntryField("UserName", FieldKind.USER_NAME, FieldValue.Plain("{REF:U@T:Example Bank}")),
            EntryField("URL", FieldKind.URL, FieldValue.Plain("https://{REF:U@T:Example Bank}.example")),
            EntryField("Notes", FieldKind.NOTES, FieldValue.Plain("pw {REF:P@T:Example Bank} and {S:Account}")),
        ),
        attachmentNames = emptyList(),
    )

    private fun resolved(notes: String = "pw bank-pass and {S:Account}") = mapOf(
        "UserName" to ShownField(FieldValue.Plain("bob"), insertsPassword = false, keepsPlaceholders = false),
        "URL" to ShownField(FieldValue.Plain("https://bob.example"), insertsPassword = false, keepsPlaceholders = false),
        "Notes" to ShownField(protectedValue(notes), insertsPassword = true, keepsPlaceholders = true),
    )

    private fun protectedValue(text: String): FieldValue = FieldValue.Protected(org.onekash.kashpass.vault.doc.ProtectedText.of(text))

    @Test
    fun `fields show their resolved values, a value inserting a password masked until revealed`() {
        show(holder(), shown = resolved())
        rule.onNodeWithText("bob").assertExists()
        rule.onNodeWithText("{REF:U@T:Example Bank}").assertDoesNotExist()
        rule.onNodeWithText("pw bank-pass and {S:Account}").assertDoesNotExist()
        rule.onNodeWithContentDescription("Show Notes").assertExists()
    }

    @Test
    fun `a revealed field inserting a password shows the resolved text`() {
        show(holder(), shown = resolved(), revealed = setOf("Notes"))
        rule.onNodeWithText("pw bank-pass and {S:Account}").performScrollTo().assertExists()
    }

    @Test
    fun `a field keeping another placeholder says KeePass 2 fills it in`() {
        show(holder(), shown = resolved())
        rule.onNodeWithText("Filled in by KeePass 2 when used. KashPass shows it as stored.").performScrollTo().assertExists()
    }

    @Test
    fun `the open button uses the resolved URL`() {
        show(holder(), shown = resolved())
        rule.onNodeWithContentDescription("Open URL").performClick()
        assertEquals(listOf("https://bob.example"), opened)
    }

    @Test
    fun `a URL inserting a password has no open button`() {
        val shown = resolved() + ("URL" to ShownField(protectedValue("https://bank-pass.example"), insertsPassword = true, keepsPlaceholders = false))
        show(holder(), shown = shown)
        rule.onNodeWithContentDescription("Open URL").assertDoesNotExist()
    }

    @Test
    fun `the inline confirm names the field and copies or cancels`() {
        show(holder(), shown = resolved(), confirming = "Notes")
        rule.onNodeWithText("Notes inserts another entry's password. Copy it?").performScrollTo().assertExists()
        rule.onNodeWithText("Copy").performScrollTo().performClick()
        assertEquals(listOf("Notes"), confirmed)
        rule.onNodeWithText("Cancel").performScrollTo().performClick()
        assertEquals(1, cancels)
    }

    @Test
    fun `before resolution no value shows and copy and reveal are off`() {
        show(holder(), shown = null)
        rule.onNodeWithText("{REF:U@T:Example Bank}").assertDoesNotExist()
        rule.onNodeWithText("bob").assertDoesNotExist()
        rule.onNodeWithContentDescription("Copy User name").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Copy User name").performClick()
        assertEquals(emptyList<String>(), copied)
        rule.onNodeWithContentDescription("Open URL").assertDoesNotExist()
    }

    @Test
    fun `only accessibility tools can read the entry sheet`() {
        show(details())
        rule.waitForIdle()
        assertOpenedWindowProtected()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ar-w411dp-h891dp")
    fun `a shown code keeps its order on a right-to-left phone`() {
        showCode(codeDetails())
        rule.assertLeftToRight(CodeClock.display("287082", true))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ar-w411dp-h891dp")
    fun `a shown password with no letters keeps its order on a right-to-left phone`() {
        val password = "1111 2222"
        show(
            details().copy(fields = listOf(EntryField("Password", FieldKind.PASSWORD, FieldValue.Protected(ProtectedText.of(password))))),
            revealed = setOf("Password"),
        )
        rule.assertLeftToRight(password)
    }
}
