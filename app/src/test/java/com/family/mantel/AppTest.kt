package com.family.mantel

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-hdpi")
class AppTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    private fun inSettings() = rule.onAllNodesWithText("Start the slideshow").fetchSemanticsNodes().isNotEmpty()

    @Test fun opensInSettingsAndBackReturnsThere() {
        assertTrue(inSettings())
        for (button in listOf("Start the slideshow", "Add a NAS folder", "From a phone")) {
            rule.onNodeWithText(button).performClick(); assertFalse(button, inSettings())
            back(); assertTrue(button, inSettings()); assertFalse(rule.activity.isFinishing)
        }
        back(); assertTrue("back in settings closes the app", rule.activity.isFinishing)
    }

    @Test fun onlyTheSlideshowKeepsTheScreenOn() {
        fun View.holdsScreen(): Boolean = keepScreenOn || (this is ViewGroup && (0 until childCount).any { getChildAt(it).holdsScreen() })
        fun awake() = rule.activity.window.run {
            attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0 || decorView.holdsScreen()
        }
        assertFalse("settings", awake())
        rule.onNodeWithText("Start the slideshow").performClick(); rule.waitForIdle(); assertTrue("slideshow", awake())
        back(); rule.waitForIdle(); assertFalse("settings again", awake())
    }

    @Test fun findsOnlyNewerVersions() {
        val d = Files.createTempDirectory("v").toFile()
        fun check(code: Int): Update? {
            File(d, "update.json").writeText("""{"code":$code,"version":"9.9.9","notes":"Something new"}""")
            return Updates.check(d.toURI().toString().removeSuffix("/"))
        }
        assertEquals("9.9.9", check(BuildConfig.VERSION_CODE + 1)?.version)
        assertNull(check(BuildConfig.VERSION_CODE)); assertNull(check(1))
    }
}
