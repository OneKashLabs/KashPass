package org.onekash.kashpass.testing

import android.view.View
import android.view.WindowInsetsController

/** Returns whether the opened window asks for dark status bar icons, by either Android API. */
@Suppress("DEPRECATION")
fun openedWindowHasDarkStatusIcons(): Boolean = openedWindow().run {
    systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR != 0 ||
        windowInsetsController!!.systemBarsAppearance and WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS != 0
}
