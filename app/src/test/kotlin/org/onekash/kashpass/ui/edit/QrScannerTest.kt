package org.onekash.kashpass.ui.edit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.ui.theme.KashPassTheme
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QrScannerTest {

    @get:Rule
    val rule = createComposeRule()

    private val torch = mutableListOf<Boolean>()

    private fun show(hasFlash: Boolean, torchOn: Boolean, problem: ScanProblem? = null) {
        rule.setContent {
            KashPassTheme {
                ScannerControls(problem = problem, hasFlash = hasFlash, torchOn = torchOn, onTorch = { torch += it }, onChooseImage = {})
            }
        }
    }

    @Test
    fun `a camera without a flash shows no flashlight button`() {
        show(hasFlash = false, torchOn = false)
        rule.onNodeWithContentDescription("Turn on flashlight").assertDoesNotExist()
        rule.onNodeWithText("Choose image instead").assertExists()
    }

    @Test
    fun `the flashlight button turns the light on`() {
        show(hasFlash = true, torchOn = false)
        rule.onNodeWithContentDescription("Turn on flashlight").performClick()
        assertEquals(listOf(true), torch)
    }

    @Test
    fun `with the light on, the button turns it off`() {
        show(hasFlash = true, torchOn = true)
        rule.onNodeWithContentDescription("Turn off flashlight").performClick()
        assertEquals(listOf(false), torch)
    }

    @Test
    fun `the scanner says why a link can't be used`() {
        var problem by mutableStateOf<ScanProblem?>(null)
        rule.setContent { KashPassTheme { ScannerControls(problem = problem, hasFlash = false, torchOn = false, onTorch = {}, onChooseImage = {}) } }
        val messages = mapOf(
            ScanProblem.NOT_A_SETUP_LINK to "This QR code isn't a one-time code setup link.",
            ScanProblem.HOTP_LINK to "Counter-based codes (HOTP) aren't supported.",
            ScanProblem.STEAM_LINK to "Steam codes aren't supported.",
            ScanProblem.LINK_SETTINGS to "This link uses settings KashPass can't make codes with.",
        )
        for ((p, text) in messages) {
            problem = p
            rule.onNodeWithText(text).assertExists()
        }
    }

    private class FakeHaptics : HapticFeedback {
        val types = mutableListOf<HapticFeedbackType>()
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            types += hapticFeedbackType
        }
    }

    @Test
    fun `an accepted setup link vibrates once and other codes do not`() {
        val haptics = FakeHaptics()
        assertFalse(acceptScan("https://example.com", { false }, haptics))
        assertEquals(emptyList<HapticFeedbackType>(), haptics.types)
        assertTrue(acceptScan("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP", { true }, haptics))
        assertEquals(listOf(HapticFeedbackType.Confirm), haptics.types)
    }
}
