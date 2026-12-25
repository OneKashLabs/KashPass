package org.onekash.kashpass.testing

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/**
 * Turns accessibility on, as an enabled service does, so views and Compose send events; [sent]
 * returns them. Order this rule before the Compose test rule. Robolectric records the events but
 * doesn't filter them by service.
 */
class AccessibilityEvents : ExternalResource() {
    private val manager get() = shadowOf(ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java))

    val sent: List<AccessibilityEvent> get() = manager.sentAccessibilityEvents

    override fun before() = turnOn()

    fun turnOn() {
        manager.setEnabled(true)
        // Compose sends nothing while the list of enabled services is empty.
        manager.setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
    }
}

/** Waits until Compose has sent the events for the changes so far; it sends them after a delay. */
fun ComposeTestRule.settleEvents() {
    waitForIdle()
    mainClock.advanceTimeBy(1_000)
    ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
    waitForIdle()
}

/** Asserts that there are [events] and that each is marked sensitive. */
fun assertSensitive(events: List<AccessibilityEvent>) {
    assertTrue("no events were sent", events.isNotEmpty())
    assertEquals(emptyList<AccessibilityEvent>(), events.filterNot { it.isAccessibilityDataSensitive })
}

/**
 * Asserts that the one window open over the activity marks its root view and its Compose view as
 * sensitive accessibility data.
 */
fun assertOpenedWindowProtected() = assertProtected(openedWindow())

/** Returns the root view of the one window open over the activity. */
fun openedWindow(): View =
    WindowInspector.getGlobalWindowViews().single { (it.layoutParams as WindowManager.LayoutParams).type != WindowManager.LayoutParams.TYPE_BASE_APPLICATION }

/**
 * Asserts that [root] and each Compose view in it are marked as sensitive accessibility data, and
 * that a service that is not an accessibility tool finds no child under [root].
 */
fun assertProtected(root: View) {
    assertTrue("root view", root.isAccessibilityDataSensitive)
    assertEquals("children", emptyList<View>(), root.accessibilityChildren())
    val compose = root.descendants().filter { it is ViewRootForTest }.toList()
    assertTrue("no Compose view in the window", compose.isNotEmpty())
    assertTrue("Compose view", compose.all { it.isAccessibilityDataSensitive })
}

/**
 * Returns the views Android lists under this one for a service that is not an accessibility tool.
 */
fun View.accessibilityChildren(): List<View> = ArrayList<View>().also(::addChildrenForAccessibility)

private fun View.descendants(): Sequence<View> =
    sequenceOf(this) + ((this as? ViewGroup)?.let { group -> (0 until group.childCount).asSequence().flatMap { group.getChildAt(it).descendants() } } ?: emptySequence())
