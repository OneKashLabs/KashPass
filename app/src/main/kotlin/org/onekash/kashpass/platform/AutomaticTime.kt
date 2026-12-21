package org.onekash.kashpass.platform

import android.content.Context
import android.provider.Settings

/**
 * Reads whether the phone sets its clock automatically (`Settings.Global.AUTO_TIME`). One-time
 * codes depend on the clock; when this is off the code row says so. Reading this setting needs no
 * permission.
 */
object AutomaticTime {
    /** Returns true when automatic time is off; an unreadable setting counts as on. */
    fun isOff(context: Context): Boolean = Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME, 1) == 0
}
