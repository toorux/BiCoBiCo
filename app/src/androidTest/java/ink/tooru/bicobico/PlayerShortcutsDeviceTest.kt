package ink.tooru.bicobico

import android.view.ViewGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.pico.spatial.ui.design.PicoTheme
import ink.tooru.bicobico.content.*
import ink.tooru.bicobico.content.PlayerAction.*
import ink.tooru.bicobico.platform.LaunchActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class PlayerShortcutsDeviceTest {
    @Test fun splitPanelButtonsAndShortcutEditorStayInteractive() {
        val mode = ShortcutMode(live = false,panorama = false)
        val order = mutableStateOf(mode.defaults)
        val editing = mutableStateOf(false)
        val ready = CountDownLatch(1)
        lateinit var panel: ComposeView
        var activated: PlayerAction? = null
        ActivityScenario.launch(LaunchActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                panel = ComposeView(activity).apply {
                    alpha = 0f
                    setContent {
                        PicoTheme {
                            val layout = mode.layout(320,order.value,true,true,false)
                            CompositionLocalProvider(LocalPlayerBar provides true) {
                                val render = shortcutRenderer(layout,{ action ->
                                    ShortcutButton(action,click = {
                                        activated = action
                                        if (action == CUSTOMIZE) editing.value = true
                                    })
                                },false,{}) { _,_ -> }
                                Column(Modifier.onGloballyPositioned { ready.countDown() }.verticalScroll(rememberScrollState())) {
                                    Box(Modifier.width(304.dp).height(46.dp)) {
                                        ShortcutRow(layout,render) { Tool(R.drawable.ic_player_play,"播放",buttonSize = 46.dp) {} }
                                    }
                                    ShortcutButtons(layout.grid,render)
                                    if (editing.value) ShortcutEditor(mode,order.value,layout) { order.value = it }
                                }
                            }
                        }
                    }
                }
                val width = (344 * activity.resources.displayMetrics.density).roundToInt()
                activity.addContentView(panel,ViewGroup.LayoutParams(width,ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            assertTrue(ready.await(10,TimeUnit.SECONDS))
            fun root() = (panel.getChildAt(0) as ViewRootForTest).semanticsOwner.rootSemanticsNode
            fun find(node: SemanticsNode, label: String): SemanticsNode? {
                val config = node.config
                if (label in config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                    config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return node
                return node.children.firstNotNullOfOrNull { find(it,label) }
            }
            fun click(label: String) {
                val updated = CountDownLatch(1)
                scenario.onActivity {
                    val target = requireNotNull(find(root(),label)) { "Missing $label" }
                    assertTrue(label,target.config[SemanticsActions.OnClick].action!!.invoke())
                    panel.postOnAnimation { panel.postOnAnimation { updated.countDown() } }
                }
                assertTrue(updated.await(5,TimeUnit.SECONDS))
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            }
            scenario.onActivity {
                val bounds = listOf("返回主窗口","画质与音质","实时转 3D","播放","播放倍速","弹幕","播放与弹幕设置")
                    .map { requireNotNull(find(root(),it)) { "Missing $it" }.boundsInRoot }
                assertTrue(bounds.all { it.width > 0 })
                assertTrue(bounds.zipWithNext().all { (a,b) -> a.right <= b.left })
                assertEquals(bounds.first().left + bounds.last().right,2 * bounds[3].center.x,2f)
                assertNull(find(root(),"更多"))
                assertNull(find(root(),"恢复默认"))
                val grid = mode.layout(320,order.value,true,true,false).grid
                val rows = grid.rows.map { row -> row.map { requireNotNull(find(root(),it.title)).boundsInRoot } }
                assertEquals(2,rows.size)
                assertTrue(rows.first().first().bottom < rows.last().first().top)
                assertTrue(rows.all { row -> row.zipWithNext().all { (a,b) -> a.right < b.left } })
            }
            click("实时转 3D")
            assertEquals(STEREO,activated)
            click("播放与弹幕设置")
            assertEquals(SETTINGS,activated)
            click("字幕")
            assertEquals(SUBTITLES,activated)
            click("自定义快捷按钮")
            assertEquals(CUSTOMIZE,activated)
            click("将字幕加到左侧")
            assertEquals(SUBTITLES,order.value.left.first())
            click("下移字幕")
            assertEquals(SUBTITLES,order.value.left[1])
            click("将字幕移到右侧")
            assertEquals(SUBTITLES,order.value.right.first())
            click("移除字幕")
            assertEquals(mode.defaults,order.value)
            click("移除音量")
            assertFalse(VOLUME in order.value.left)
            click("恢复默认")
            assertEquals(mode.defaults,order.value)
        }
    }
}
