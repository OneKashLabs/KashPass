package org.onekash.kashpass

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser

/**
 * Checks the permissions the app requests, as merged from its own manifest and every library's.
 * Without the internet permission Android refuses the app's network sockets.
 *
 * It reads every `uses-permission` and `uses-permission-sdk-23` element of the compiled manifest,
 * whatever its `maxSdkVersion`: the package parser drops an element whose `maxSdkVersion` is below
 * the SDK the test runs on, and a device at the app's minimum SDK requests it. The manifest is the
 * debug variant's; the release variant has no dependency, source set or manifest placeholder of its
 * own, so it requests no permission the debug variant lacks.
 */
@RunWith(RobolectricTestRunner::class)
class ManifestPermissionsTest {

    @Test
    fun `the app requests only biometric, hide overlays, camera and AndroidX's receiver permission`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // AndroidX defines DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION at signature level under the
        // app's own package, so only apps signed with KashPass's key hold it; it limits who can
        // send to the app's receivers.
        val allowed = setOf(
            "android.permission.USE_BIOMETRIC",
            "android.permission.HIDE_OVERLAY_WINDOWS",
            // Runtime: asked for only when the user taps Scan QR code in the editor.
            "android.permission.CAMERA",
            "${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
        )
        assertEquals(allowed, requestedPermissions(context))
    }

    private fun requestedPermissions(context: Context): Set<String> {
        val names = mutableSetOf<String>()
        context.assets.openXmlResourceParser("AndroidManifest.xml").use { parser ->
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG &&
                    parser.name in REQUEST_TAGS
                ) {
                    names += parser.getAttributeValue(ANDROID_NS, "name")
                }
            }
        }
        return names
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        val REQUEST_TAGS = setOf("uses-permission", "uses-permission-sdk-23")
    }
}
