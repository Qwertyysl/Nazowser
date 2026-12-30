package app.nazowser

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.nazowser.core.Settings
import app.nazowser.core.Updates
import app.nazowser.download.Downloads
import app.nazowser.download.Offer
import app.nazowser.ui.Lock
import app.nazowser.web.Prompts
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What is different on the oldest Android the app runs on. In a class, and so a process, of its own: the Rust core loads for one Android at a time. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w400dp-h860dp-xhdpi")
class Android9Test {
    // Nor does the daily look, eight seconds after the start, come in between.
    init { Updates.source = "http://127.0.0.1:9/"; app.nazowser.core.Settings.mark("updateChecked", System.currentTimeMillis()) }
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        ui.waitForIdle()
        val file = File(System.getProperty("nazo.shots")!!, "$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun menu(item: String) { ui.onNodeWithContentDescription("Menu").performClick(); ui.onNodeWithText(item).performClick() }

    /** Android 9 has no store for downloads, no list of who is the browser, and a finger box without a PIN. */
    @Test fun android9() {
        fun until(what: () -> Boolean) = ui.waitUntil(8_000) { what() }
        val phone = org.robolectric.Shadows.shadowOf(ui.activity.application)
        val permission = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        assertEquals(permission, app.nazowser.download.Shelf.permission)
        val offer = Offer("http://127.0.0.1:9/a.zip", "a.zip", "application/zip", 0, emptyMap(), null)

        // Nothing begins before the user agrees, nor after a no.
        ui.runOnUiThread { Downloads.start(offer, "a.zip", 1); Downloads.start(offer, "b.zip", 1) }
        ui.onNodeWithText("Deny").performClick()
        until { Prompts.message.value != null }
        ui.waitForIdle()
        assertTrue(Downloads.list.value.isEmpty())
        ui.runOnUiThread { Prompts.message.value = null; Downloads.start(offer, "a.zip", 1); Downloads.start(offer, "b.zip", 1) }
        ui.waitForIdle()
        shot("android9-storage")
        phone.grantPermissions(permission)
        ui.onNodeWithText("Allow").performClick()
        until { Downloads.list.value.size == 2 }

        // Plain files behind an address other apps can open; no name is used twice.
        val shelf = app.nazowser.download.Shelf
        val a = shelf.create(ui.activity, "borang.tar.gz", "application/gzip")
        val b = shelf.create(ui.activity, "borang.tar.gz", "application/gzip")
        assertEquals("content", a.scheme)
        assertEquals("borang.tar.gz" to "borang.tar (1).gz", a.lastPathSegment to b.lastPathSegment)
        assertTrue(!shelf.gone(a) && !shelf.gone(b))
        shelf.publish(ui.activity, a)
        shelf.delete(ui.activity, a)
        assertTrue(shelf.gone(a) && !shelf.gone(b))

        // Passwords: only the lock screen's own yes opens them.
        org.robolectric.Shadows.shadowOf(ui.activity.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        val here = org.robolectric.Shadows.shadowOf(ui.activity)
        for ((answer, opens) in listOf(android.app.Activity.RESULT_CANCELED to false, android.app.Activity.RESULT_OK to true)) {
            var said: Boolean? = null
            ui.runOnUiThread { Lock.ask(ui.activity) { said = it } }
            assertEquals(null, said)
            ui.runOnUiThread { here.receiveResult(here.nextStartedActivityForResult.intent, answer, null) }
            assertEquals(opens, said)
        }

        menu("Settings")
        ui.waitForIdle()
        shot("android9-settings")
    }
}
