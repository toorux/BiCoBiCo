package ink.tooru.bicobico

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import ink.tooru.bicobico.content.SliderSetting
import ink.tooru.bicobico.content.SettingsSlider
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import com.pico.spatial.ui.design.PicoTheme
import ink.tooru.bicobico.content.CinemaSliders
import ink.tooru.bicobico.content.PlaybackOptions
import ink.tooru.bicobico.content.ManualTuning
import ink.tooru.bicobico.platform.LaunchActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class CinemaSettingsDeviceTest {
    @Test fun tapLeavesSliderAloneAndVerticalSwipeScrollsThePage() {
        val ready = CountDownLatch(1)
        val scroll = ScrollState(0)
        val changes = mutableListOf<Float>()
        lateinit var panel: ComposeView
        ActivityScenario.launch(LaunchActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                panel = ComposeView(activity).apply {
                    alpha = 0f
                    setContent {
                        PicoTheme {
                            Column(Modifier.height(180.dp).verticalScroll(scroll)
                                .onGloballyPositioned { ready.countDown() }) {
                                Spacer(Modifier.height(80.dp))
                                SliderSetting("亮度",.5f,0f..1f,default = .5f) { changes.add(it) }
                                Spacer(Modifier.height(320.dp))
                            }
                        }
                    }
                }
                val width = (320 * activity.resources.displayMetrics.density).roundToInt()
                activity.addContentView(panel,ViewGroup.LayoutParams(width,ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            assertTrue(ready.await(8,TimeUnit.SECONDS))
            scenario.onActivity {
                val root = (panel.getChildAt(0) as ViewRootForTest).semanticsOwner.unmergedRootSemanticsNode
                fun findSlider(node: SemanticsNode): SemanticsNode? {
                    if (node.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("亮度")) return node
                    return node.children.firstNotNullOfOrNull(::findSlider)
                }
                val bounds = requireNotNull(findSlider(root)).boundsInRoot
                // Exercise only this isolated test view, using its measured track geometry.
                fun gesture(start: Float, dx: Float, dy: Float) {
                    val time = SystemClock.uptimeMillis()
                    fun send(action: Int, step: Int) {
                        val x = bounds.left + bounds.width*(start + dx*step/6)
                        val y = bounds.center.y + bounds.height*dy*step/6
                        val event = MotionEvent.obtain(time,time+step*16L,action,x,y,0)
                        try { panel.dispatchTouchEvent(event) } finally { event.recycle() }
                    }
                    send(MotionEvent.ACTION_DOWN,0)
                    for (i in 1..6) send(MotionEvent.ACTION_MOVE,i)
                    send(MotionEvent.ACTION_UP,6)
                }
                gesture(.8f,0f,0f)
                assertTrue(changes.isEmpty())
                gesture(.5f,.35f,.05f)
                assertTrue("Horizontal drag should adjust the slider",changes.lastOrNull()?.let { it > .7f } == true)
                changes.clear()
                gesture(.45f,.05f,-2f)
                assertTrue("Vertical swipe changed the value",changes.isEmpty())
            }
            scenario.onActivity { assertTrue("Page did not scroll",scroll.value > 0) }
        }
    }

    @Test fun hoveringOverTheTrackEnlargesOnlyTheThumbWithoutChangingTheValue() {
        val ready = CountDownLatch(1)
        lateinit var panel: ComposeView
        var edits = 0
        ActivityScenario.launch(LaunchActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                panel = ComposeView(activity).apply {
                    alpha = 0f
                    setContent {
                        PicoTheme {
                            SettingsSlider("测试",.5f,0f..1f,"50%",
                                Modifier.height(38.dp).onGloballyPositioned { ready.countDown() },default = .5f) { edits++ }
                        }
                    }
                }
                val width = (208 * activity.resources.displayMetrics.density).roundToInt()
                activity.addContentView(panel,ViewGroup.LayoutParams(width,ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            assertTrue(ready.await(8,TimeUnit.SECONDS))
            // Render just this test view. Measure the solid thumb, excluding its soft shadow.
            fun thumbHeight(): Int {
                var height = 0
                scenario.onActivity {
                    val frame = Bitmap.createBitmap(panel.width,panel.height,Bitmap.Config.ARGB_8888)
                    panel.draw(Canvas(frame))
                    height = (0 until frame.height).count { y ->
                        Color.alpha(frame.getPixel(frame.width/2,y)) > 180
                    }
                    frame.recycle()
                }
                return height
            }
            fun hover(action: Int) {
                scenario.onActivity {
                    val now = SystemClock.uptimeMillis()
                    val event = MotionEvent.obtain(now,now,action,panel.width*.25f,panel.height*.5f,0)
                    event.source = InputDevice.SOURCE_MOUSE
                    try { panel.dispatchGenericMotionEvent(event) } finally { event.recycle() }
                }
            }
            val rest = thumbHeight()
            assertTrue("Missing thumb",rest > 0)
            hover(MotionEvent.ACTION_HOVER_ENTER)
            hover(MotionEvent.ACTION_HOVER_MOVE)
            SystemClock.sleep(350)
            val focused = thumbHeight()
            assertTrue("Thumb height did not increase enough ($rest to $focused)",focused >= rest*1.35f)
            hover(MotionEvent.ACTION_HOVER_EXIT)
            SystemClock.sleep(350)
            assertEquals(rest,thumbHeight())
            assertEquals(0,edits)
        }
    }

    @Test fun manualTuningShowsCommonControlsAndExpandsAdvancedSectionsIndependently() {
        val ready = CountDownLatch(1)
        lateinit var panel: ComposeView
        ActivityScenario.launch(LaunchActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val opts = PlaybackOptions(activity.getSharedPreferences("manual-layout-test",0))
                panel = ComposeView(activity).apply {
                    alpha = 0f
                    setContent {
                        PicoTheme {
                            Column(Modifier.height(240.dp).verticalScroll(rememberScrollState())
                                .onGloballyPositioned { ready.countDown() }) {
                                ManualTuning(opts.sound,hasLoudness = false)
                            }
                        }
                    }
                }
                val width = (360 * activity.resources.displayMetrics.density).roundToInt()
                activity.addContentView(panel,ViewGroup.LayoutParams(width,ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            assertTrue("Manual tuning did not lay out",ready.await(8,TimeUnit.SECONDS))
            val basic = listOf("人声与背景","鼓点冲击力","低音","高频明亮度")
            val advanced = listOf("厚度","人声清晰度","立体声宽度","左右平衡","虚拟低音")
            val bands = listOf("超低音","低音","鼓点力度","中低音","人声厚度","中音","人声清晰","中高音","高音","空气感")
            fun checkSliders(expected: List<String>, toggle: String? = null) {
                val deadline = SystemClock.uptimeMillis()+3000
                val names = mutableListOf<String>()
                do {
                    scenario.onActivity {
                        names.clear()
                        val root = (panel.getChildAt(0) as ViewRootForTest).semanticsOwner.unmergedRootSemanticsNode
                        var button: SemanticsNode? = null
                        fun collect(node: SemanticsNode, parent: SemanticsNode?) {
                            val action = if (node.config.getOrNull(SemanticsActions.OnClick) != null) node else parent
                            if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == toggle } == true) button = action
                            if (node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null) {
                                names.add(node.config[SemanticsProperties.ContentDescription].single())
                            }
                            node.children.forEach { collect(it,action) }
                        }
                        collect(root,null)
                        if (names == expected && toggle != null) {
                            assertTrue(requireNotNull(button).config[SemanticsActions.OnClick].action?.invoke() == true)
                        }
                    }
                    if (names == expected) return
                    SystemClock.sleep(32)
                } while (SystemClock.uptimeMillis() < deadline)
                assertEquals(expected,names)
            }
            checkSliders(basic,"更多调音")
            checkSliders(basic+advanced,"十段均衡器")
            checkSliders(basic+advanced+bands,"更多调音")
            checkSliders(basic+bands,"十段均衡器")
            checkSliders(basic)
        }
    }

    @Test fun narrowPanelShowsAllSixSlidersInSeparateRows() {
        val ready = CountDownLatch(1)
        lateinit var panel: ComposeView
        ActivityScenario.launch(LaunchActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val opts = PlaybackOptions(activity.getSharedPreferences("cinema-layout-test",0))
                panel = ComposeView(activity).apply {
                    alpha = 0f
                    setContent {
                        PicoTheme {
                            Column(Modifier.onGloballyPositioned { ready.countDown() }) {
                                CinemaSliders(opts)
                            }
                        }
                    }
                }
                val width = (224 * activity.resources.displayMetrics.density).roundToInt()
                activity.addContentView(panel,ViewGroup.LayoutParams(width,ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            assertTrue("Cinema settings did not lay out",ready.await(8,TimeUnit.SECONDS))
            scenario.onActivity {
                val root = (panel.getChildAt(0) as ViewRootForTest).semanticsOwner.unmergedRootSemanticsNode
                val sliders = mutableListOf<SemanticsNode>()
                fun collect(node: SemanticsNode) {
                    if (node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null) sliders.add(node)
                    node.children.forEach(::collect)
                }
                collect(root)
                assertEquals(listOf("前方开角","环绕强度","后方增益","天空声道","人声增强","房间混响"),
                    sliders.map { it.config[SemanticsProperties.ContentDescription].single() })
                val bounds = sliders.map { it.boundsInRoot }
                assertTrue(bounds.all { it.width > 0 && it.height > 0 })
                assertTrue(bounds.zipWithNext().all { (above,below) -> above.bottom <= below.top })
            }
        }
    }
}
