package org.onekash.kashpass.platform

import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AutomaticTimeTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun `automatic time off is read from the global setting`() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.AUTO_TIME, 0)
        assertEquals(true, AutomaticTime.isOff(context))
        Settings.Global.putInt(context.contentResolver, Settings.Global.AUTO_TIME, 1)
        assertEquals(false, AutomaticTime.isOff(context))
    }
}
