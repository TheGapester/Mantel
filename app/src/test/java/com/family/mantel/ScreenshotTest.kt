package com.family.mantel

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows
import java.io.File
import java.time.Duration

/** Draws each screen. Pictures land in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-hdpi")
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val library by lazy { PhotoLibrary.get(context) }
    private val out = File("build/screens").apply { mkdirs() }

    @Before fun reset() {
        // Each test gets a new simulated tablet, so the library must not outlive the last one.
        PhotoLibrary::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        library.prefs.run { intervalSec = 15; shuffle = true; night = false; zoom = true; fileName = false }
    }

    private fun shoot(name: String, v: View = rule.activity.window.decorView) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(b)) }
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun picture(w: Int, h: Int, hue: Float): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.HSVToColor(floatArrayOf(hue, .45f, .95f)), Color.HSVToColor(floatArrayOf(hue + 30, .3f, .98f)), Shader.TileMode.CLAMP)
        c.drawPaint(p); p.shader = null
        p.color = 0xFFFFF6DD.toInt(); c.drawCircle(w * .7f, h * .3f, w * .08f, p)
        for (i in 0..2) { p.color = Color.HSVToColor(floatArrayOf(hue + 150, .4f, .55f - i * .15f))
            c.drawPath(Path().apply { moveTo(0f, h * (.6f + i * .12f)); quadTo(w * (.2f + .3f * i), h * (.4f + i * .15f), w.toFloat(), h * (.68f + i * .1f)); lineTo(w.toFloat(), h.toFloat()); lineTo(0f, h.toFloat()); close() }, p) }
    }
    private fun save(f: File, b: Bitmap) = f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }

    @Test fun settings() {
        library.prefs.night = true
        rule.setContent { MantelTheme { SettingsScreen(library, {}) {} } }
        rule.waitForIdle(); shoot("settings")
        rule.onNodeWithText("10 sec").performClick(); assertEquals(10, library.prefs.intervalSec)
        rule.onNodeWithText("Shuffle").performClick(); assertFalse(library.prefs.shuffle)
        rule.onNodeWithText("File name").performScrollTo().performClick(); assertTrue(library.prefs.fileName)
    }

    @Test @Config(qualifiers = "w600dp-h960dp-port-hdpi") fun settingsPortrait() {
        rule.setContent { MantelTheme { SettingsScreen(library, {}) {} } }
        rule.waitForIdle(); shoot("settings-portrait")
    }

    @Test fun nas() {
        rule.setContent { MantelTheme { NasScreen(library, 0) {} } }
        rule.onNodeWithText("Address and folder").performTextInput("192.168.1.20")
        rule.onNodeWithText("Connect").performClick()
        rule.onNodeWithText("Add the shared folder", substring = true).assertExists(); shoot("nas")
    }

    /** Places are filled, one goes offline, one is removed: the others must not notice. */
    @Test fun severalNasPlaces() {
        val at = System.getenv("NAS_GUEST_TEST"); org.junit.Assume.assumeTrue(at != null)
        val sub = listOf("one", "two", "three", "four", "five")
        // Guest logins: the simulator has no Android key store to encrypt a password with.
        sub.forEachIndexed { i, f -> assertEquals(i + 1, library.nas[i].connect(NasLogin("$at/$f", "", ""))) }
        assertEquals(15, library.list().size)
        assertTrue(library.list().all { library.load(it, 400) != null })
        assertEquals("a fresh start finds them again", 15, sub.indices.sumOf { NasLocation(context, library.prefs, it).files().size })

        rule.setContent { MantelTheme { SettingsScreen(library, {}) {} } }
        rule.waitUntil(5000) { rule.onAllNodesWithText("NAS, 5 photos").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Add a NAS folder").assertDoesNotExist(); shoot("settings-five")

        library.prefs.saveNas("2", NasLogin("no-such-nas.invalid/x", "", ""))
        val off = NasLocation(context, library.prefs, 2); off.refresh()
        assertEquals("keeps its list while offline", 3, off.files().size)
        assertTrue("saved copies still open", off.files().all { off.load(it, 400) != null })
        library.nas[1].forget()
        assertEquals(listOf(1, 0, 3, 4, 5), library.nas.map { it.files().size })
        assertTrue(library.nas[1].cache.list()!!.isEmpty()); assertTrue(library.nas[0].cache.list()!!.isNotEmpty())
    }

    /** Version 1.0 had one NAS. Its settings must carry over as the first place. */
    @Test fun oldSingleNasIsKept() {
        context.getSharedPreferences("mantel", 0).edit().putString("nasAddress", "nas/photos").putString("nasUser", "me").commit()
        File(context.filesDir, "nas-index.tsv").writeText("10\t20\ta.jpg\n")
        assertEquals(NasLogin("nas/photos", "me", ""), library.nas[0].login)
        assertEquals(listOf(NasFile("a.jpg", 10, 20)), library.nas[0].files())
    }

    @Test fun phone() {
        val files = (0..6).map { File(context.cacheDir, "p$it.jpg").apply { save(this, picture(600, 450, it * 45f)) } }
        rule.setContent { MantelTheme { PhoneContent("http://192.168.1.42:8080/?t=a1b2c3d4e5f6", files, {}) {} } }
        rule.waitUntil(8000) { rule.onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().size >= 6 }
        shoot("phone")
    }

    @Test fun rotatedPhotoIsTurned() {
        val f = File(context.cacheDir, "r.jpg"); save(f, picture(800, 400, 10f))
        androidx.exifinterface.media.ExifInterface(f).apply { setAttribute("Orientation", "6"); saveAttributes() }
        val b = decodePhoto(300) { f.inputStream() }!!
        assertEquals(150 to 300, b.width to b.height)
        assertNull(decodePhoto(300) { "not a photo".byteInputStream() })
    }

    private val clipboard get() = context.getSystemService(android.content.ClipboardManager::class.java)
    private fun copied() = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
    private fun tap(v: View, x: Float, y: Float) = listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
        val now = android.os.SystemClock.uptimeMillis()
        MotionEvent.obtain(now, now, action, x, y, 0).also(v::dispatchTouchEvent).recycle()
    }

    /** The real loop: real files, one broken, moving by itself. */
    @Test fun slideshowRuns() {
        library.prefs.intervalSec = 5; library.prefs.shuffle = false; library.prefs.night = false
        save(File(library.fromPhone, "3_IMG_2041 beach.jpg"), picture(1200, 1600, 200f))
        File(library.fromPhone, "2").writeText("broken")
        save(File(library.fromPhone, "1"), picture(1600, 1000, 20f))
        library.prefs.fileName = true
        library.prefs.zoom = false // an endless animation would run the simulated clock wild
        val shown = java.util.Collections.synchronizedList(ArrayList<String>())
        lateinit var v: SlideshowView
        rule.runOnUiThread {
            v = SlideshowView(rule.activity, library) {}
            (v.getChildAt(0) as ViewGroup).setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                override fun onChildViewAdded(stage: View, slide: View) {
                    val d = ((slide as ViewGroup).getChildAt(slide.childCount - 1) as ImageView).drawable
                    shown.add(if (d.intrinsicWidth > d.intrinsicHeight) "wide" else "tall")
                }
                override fun onChildViewRemoved(stage: View, slide: View) {}
            })
            rule.activity.setContentView(v); v.start()
        }
        val began = android.os.SystemClock.uptimeMillis()
        fun waitFor(slides: Int) {
            val end = System.currentTimeMillis() + 30_000
            while (shown.size < slides) {
                assertTrue("stuck after $shown", System.currentTimeMillis() < end)
                Thread.sleep(20)
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            }
        }
        waitFor(1)
        rule.runOnUiThread {
            v.keepControls()
            v.measure(View.MeasureSpec.makeMeasureSpec(v.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(v.height, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, v.width, v.height)
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
            File(out, "frame.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        rule.runOnUiThread {
            val label = (0 until v.childCount).map { v.getChildAt(it) }.filterIsInstance<android.widget.TextView>().first()
            assertEquals("IMG_2041 beach.jpg", label.text.toString()); assertEquals(View.VISIBLE, label.visibility)
            tap(v, v.width / 2f, v.height / 2f); assertNull("a tap elsewhere copies nothing", copied())
            tap(v, label.x + label.width / 2f, label.y + label.height / 2f)
        }
        assertEquals("IMG_2041 beach.jpg", copied())
        waitFor(6)
        val each = (android.os.SystemClock.uptimeMillis() - began) / 5
        println("$shown, about $each ms apart")
        assertEquals(listOf("tall", "wide", "tall", "wide", "tall", "wide"), shown.take(6))
        assertTrue("one every 5 seconds, was $each", each in 4_900..6_500)
        assertTrue("old slides are let go", (v.getChildAt(0) as ViewGroup).childCount <= 2)

        clipboard.clearPrimaryClip()
        library.prefs.run { night = true; nightStart = 0; nightEnd = 24 }
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))
        rule.runOnUiThread { tap(v, 80f, 60f) }
        assertNull("in the dark, a tap only wakes the frame", copied())
        rule.runOnUiThread { v.stop() }
    }
}
