package ink.tooru.bicobico

import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import ink.tooru.bicobico.content.HomeNavigation
import ink.tooru.bicobico.content.HomeWindow
import ink.tooru.bicobico.platform.LaunchActivity
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeResumeTest {
    @Test fun returningAfterFocusModeSurvivesPostedDecorHide() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(LaunchActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val navigation = HomeNavigation()
                val home = HomeWindow({ false }, {
                    activity.decorHiddenByPlayer = false
                    true
                }, hideTask = hide@{
                    activity.decorHiddenByPlayer = true
                    navigation.markHomeHidden()
                    return@hide { true }
                })
                navigation.attachHome(home) {}
                home.hide(42)
                instrumentation.callActivityOnPause(activity)
                val checkReturn = navigation.watchHomeReturn(home)
                home.restore()
                // The system resumed the old task without delivering a replacement.
                instrumentation.callActivityOnResume(activity)
                checkReturn()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertEquals(View.VISIBLE, it.window.decorView.visibility)
                val hiddenFlags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                assertEquals(0, it.window.attributes.flags and hiddenFlags)
            }
        }
    }

    @Test fun hiddenHomeSurvivesTheaterStopAndResume() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(LaunchActivity::class.java).use { home ->
            home.onActivity {
                it.decorHiddenByPlayer = true
                assertEquals(View.INVISIBLE, it.window.decorView.visibility)
                // PICO keeps adjacent activities resumed. Replay the callbacks
                // recorded during a system theater transition on the headset.
                instrumentation.callActivityOnPause(it)
                instrumentation.callActivityOnStop(it)
                instrumentation.callActivityOnRestart(it)
                instrumentation.callActivityOnStart(it)
                instrumentation.callActivityOnResume(it)
                it.window.decorView.visibility = View.VISIBLE
            }
            instrumentation.waitForIdleSync()
            home.onActivity {
                assertEquals(View.INVISIBLE, it.window.decorView.visibility)
                it.decorHiddenByPlayer = false
                assertEquals(View.VISIBLE, it.window.decorView.visibility)
            }
        }
    }
}
