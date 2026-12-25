package org.onekash.kashpass.ui.components

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView

/**
 * Hides the window this is composed in from accessibility services that don't declare themselves
 * accessibility tools ([protectAccessibilityData]). A sheet, dialog, menu or tooltip is its own
 * window and needs its own call, first in its content lambda: the trailing lambda, `text` for an
 * `AlertDialog`, the trailing lambda of the `RichTooltip` or `PlainTooltip` for a tooltip.
 * `ArchitectureRulesTest` enforces it.
 *
 * A menu or tooltip sends one event before its content is composed, and that event is not marked.
 * It holds no text, and its source has no children for such a service (`ProtectWindowTest`). The
 * tooltip of a sheet's drag handle is Material's own window and is not marked; it says only that it
 * is a drag handle.
 */
@Composable
fun ProtectWindow() {
    val view = LocalView.current
    SideEffect { view.protectAccessibilityData() }
}

/**
 * Marks this view, its root view and every event sent through the root as sensitive accessibility
 * data. Android 14 and later then give them only to services that declare `isAccessibilityTool`,
 * such as TalkBack. Does nothing on Android 12 and 13, which have no such flag. A second call on
 * the same window changes nothing.
 */
fun View.protectAccessibilityData() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
    val root = rootView
    // The root's mark reaches its children; this view gets its own, so it doesn't depend on that.
    setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
    root.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
    if (root.accessibilityDelegate !== SensitiveEvents) root.accessibilityDelegate = SensitiveEvents
}

/**
 * Marks each event a root view's children send as sensitive and sends it on. Compose sets an
 * event's flag from the one element it is about, whatever its window says.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private object SensitiveEvents : View.AccessibilityDelegate() {
    override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent): Boolean {
        event.isAccessibilityDataSensitive = true
        return super.onRequestSendAccessibilityEvent(host, child, event)
    }
}
