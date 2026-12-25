package org.onekash.kashpass.ui.components

import android.content.Context
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.testing.AccessibilityEvents
import org.onekash.kashpass.testing.accessibilityChildren
import org.onekash.kashpass.testing.assertOpenedWindowProtected
import org.onekash.kashpass.testing.settleEvents
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
class ProtectWindowTest {

    @get:Rule(order = 0)
    val events = AccessibilityEvents()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private var open by mutableStateOf(false)
    private var text by mutableStateOf("secret-one")

    @Composable
    private fun Content() {
        ProtectWindow()
        Column { TextField(text, {}) }
    }

    // Opens [window] over a protected activity and changes the text it shows. The library adds the
    // Compose view to a [popup]'s window before it composes the content; Android reports that as
    // one content change, the only event that is not marked.
    private fun assertOnlySensitiveEvents(popup: Boolean, window: @Composable () -> Unit) {
        rule.setContent {
            ProtectWindow()
            Text("host")
            if (open) window()
        }
        rule.settleEvents()
        val before = events.sent.size
        open = true
        rule.settleEvents()
        text = "secret-two"
        rule.settleEvents()
        assertOpenedWindowProtected()
        val sent = events.sent.drop(before)
        val unmarked = sent.filterNot { it.isAccessibilityDataSensitive }
        assertEquals(if (popup) listOf(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) else emptyList(), unmarked.map { it.eventType })
        assertTrue("no text", unmarked.all { it.text.isEmpty() && it.contentDescription == null })
        assertTrue("the change is sent with its text, for screen readers", sent.any { "secret-two" in it.text.toString() })
    }

    @Test
    fun `every event of a sheet is sensitive, the first one included`() = assertOnlySensitiveEvents(popup = false) { ModalBottomSheet({}) { Content() } }

    @Test
    fun `every event of a dialog is sensitive, the first one included`() = assertOnlySensitiveEvents(popup = false) { AlertDialog({}, {}, text = { Content() }) }

    @Test
    fun `every event of a menu with content is sensitive`() = assertOnlySensitiveEvents(popup = true) { DropdownMenu(true, {}) { Content() } }

    @Test
    fun `every event of a tooltip with content is sensitive`() = assertOnlySensitiveEvents(popup = true) {
        val state = rememberTooltipState(initialIsVisible = true, isPersistent = true)
        TooltipBox(TooltipDefaults.rememberRichTooltipPositionProvider(), { RichTooltip { Content() } }, state) { Text("anchor") }
    }

    @Test
    fun `a second ProtectWindow and a recomposition keep the first delegate`() {
        lateinit var view: View
        var second by mutableStateOf(false)
        rule.setContent {
            view = LocalView.current
            ProtectWindow()
            Text(text)
            if (second) ProtectWindow()
        }
        val delegate = rule.runOnIdle { view.rootView.accessibilityDelegate }
        assertNotNull(delegate)
        second = true
        text = "secret-two"
        rule.runOnIdle { assertSame(delegate, view.rootView.accessibilityDelegate) }
        rule.runOnUiThread { view.protectAccessibilityData() }
        assertSame(delegate, view.rootView.accessibilityDelegate)
    }

    @Test
    fun `a view that already answered as not sensitive is marked`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val child = View(context)
        val root = FrameLayout(context).apply { addView(child) }
        assertFalse(child.isAccessibilityDataSensitive)
        child.protectAccessibilityData()
        assertTrue(child.isAccessibilityDataSensitive)
        assertTrue(root.isAccessibilityDataSensitive)
    }

    @Test
    fun `an event passing through the root is marked and sent on`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val child = View(context)
        val root = FrameLayout(context).apply { addView(child) }
        child.protectAccessibilityData()
        val event = AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED)
        assertTrue("sent on", root.accessibilityDelegate.onRequestSendAccessibilityEvent(root, child, event))
        assertTrue(event.isAccessibilityDataSensitive)
    }

    // Without protection the same check finds the content, so a pass means it was hidden.
    @Test
    fun `an unprotected window shows its content to every service`() {
        lateinit var view: View
        rule.setContent {
            view = LocalView.current
            Text("host")
        }
        rule.runOnIdle { assertTrue(view.rootView.accessibilityChildren().isNotEmpty()) }
    }

    // The flag is new in Android 14.
    @Test
    @Config(sdk = [33])
    fun `on Android 13 nothing is set`() {
        val view = View(ApplicationProvider.getApplicationContext())
        view.protectAccessibilityData()
        assertNull(view.accessibilityDelegate)
        rule.setContent { Content() }
        rule.waitForIdle()
    }
}
