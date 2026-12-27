package ink.tooru.bicobico.content

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.Text
import ink.tooru.bicobico.R
import ink.tooru.bicobico.content.PlayerAction.MORE
import ink.tooru.bicobico.content.PlayerAction.SETTINGS
import kotlinx.coroutines.delay

internal class ShortcutPreferences(private val prefs: SharedPreferences, val mode: ShortcutMode) {
    private val key = if (mode.liveWindow) mode.key + ".row" else mode.key
    var order by mutableStateOf(if (mode.liveWindow && !prefs.contains(key))
        mode.restoreLiveRow(prefs.getString(mode.key,null)) else mode.decode(prefs.getString(key,null)))
        private set

    fun save(next: ShortcutOrder) {
        order = next
        prefs.edit().putString(key,next.encode()).apply()
    }
}

internal class ShortcutButton(
    val action: PlayerAction,
    val icon: Int = action.icon,
    val title: String = action.title,
    val detail: String = "",
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val click: (() -> Unit)? = null,
    val doubleClick: (() -> Unit)? = null
)

@Composable
internal fun shortcutRenderer(
    layout: ShortcutLayout,
    button: (PlayerAction) -> ShortcutButton, focusSettings: Boolean, closeSettings: () -> Unit,
    popup: @Composable (PlayerAction, () -> Unit) -> Unit
): @Composable (PlayerAction) -> Unit {
    var opened by remember(layout) { mutableStateOf<PlayerAction?>(null) }
    val panel = if (focusSettings) SETTINGS else opened
    // Submenus replace More on the same anchor. Never place a second popup inside the tilted menu.
    val anchor = if (layout.hasMore && panel in layout.overflow) MORE else panel
    fun activate(item: ShortcutButton) {
        if (!item.enabled) return
        if (focusSettings) closeSettings()
        opened = if (item.click == null && panel != item.action) item.action else null
        if (!(focusSettings && item.action == SETTINGS)) item.click?.invoke()
    }

    val render: @Composable (PlayerAction) -> Unit = { action ->
        val item = button(action)
        Box(contentAlignment = Alignment.Center) {
            ShortcutIcon(item,anchor == action) { activate(item) }
            if (panel != null && anchor == action) PlayerPopup {
                key(panel) {
                    val dismiss: () -> Unit = {
                        if (panel == SETTINGS && focusSettings) closeSettings()
                        else if (opened == panel) opened = null
                    }
                    if (panel == MORE) {
                        PlayerSpatialPopup(playerPopupPosition(),dismiss) {
                            ShortcutButtons(layout.grid) { extra ->
                                val extraButton = button(extra)
                                ShortcutIcon(extraButton,false) { activate(extraButton) }
                            }
                        }
                    } else popup(panel,dismiss)
                }
            }
        }
    }
    return render
}

@Composable
internal fun ShortcutRow(layout: ShortcutLayout, render: @Composable (PlayerAction) -> Unit,
                         liveWindow: Boolean = false, play: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().height(46.dp),verticalAlignment = Alignment.CenterVertically) {
        ShortcutSide(layout.left,true,liveWindow,render)
        play()
        ShortcutSide(layout.right,false,liveWindow,render)
    }
}

// Keep a contiguous group of transport keys next to Play without changing the saved order.
@Composable
private fun RowScope.ShortcutSide(items: List<PlayerAction>, left: Boolean, liveWindow: Boolean,
                                  render: @Composable (PlayerAction) -> Unit) {
    val middle = if (left) items.indexOfLast { !it.transport } + 1
        else items.indexOfFirst { !it.transport }.let { if (it < 0) items.size else it }
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { index, action ->
            if (index == middle) Spacer(Modifier.weight(1f))
            if (liveWindow) {
                val divider = if (left) PlayerAction.FORMAT else PlayerAction.FOCUS
                if (index > 0 && action == divider) {
                    Spacer(Modifier.padding(horizontal = 3.dp).width(1.dp).height(18.dp).background(primary.copy(.14f)))
                }
            } else if (!left || index > 0) Spacer(Modifier.width(3.dp))
            key(action) { render(action) }
        }
        if (left && !liveWindow) Spacer(Modifier.width(3.dp))
        if (middle == items.size) Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun ShortcutIcon(item: ShortcutButton, expanded: Boolean, click: () -> Unit) {
    val double = item.doubleClick
    val tip = if (item.detail.isEmpty()) item.title else "${item.title} · ${item.detail}"
    if (double == null) {
        Tool(item.icon,tip,item.enabled,item.selected || expanded,click = click)
        return
    }
    // Keep the native IconButton's hand/controller click handling and double-tap shortcuts.
    var pending by remember(item.enabled,item.selected,expanded) { mutableStateOf(false) }
    val latest by rememberUpdatedState(click)
    val timeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
    LaunchedEffect(pending,item.enabled,item.selected,expanded) {
        if (pending) {
            delay(timeout)
            pending = false
            latest()
        }
    }
    Tool(item.icon,tip,item.enabled,item.selected || expanded,description = "双击快速切换") {
        if (pending) {
            pending = false
            double()
        } else pending = true
    }
}

@Composable
internal fun ShortcutButtons(grid: ShortcutGrid, render: @Composable (PlayerAction) -> Unit) {
    if (grid.rows.isEmpty()) return
    Column(Modifier.padding(ShortcutGrid.PADDING.dp),horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ShortcutGrid.GAP.dp)) {
        grid.rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(ShortcutGrid.GAP.dp)) {
                row.forEach { action -> key(action) { render(action) } }
            }
        }
    }
}

@Composable
internal fun ShortcutEditor(
    mode: ShortcutMode, order: ShortcutOrder, layout: ShortcutLayout, save: (ShortcutOrder) -> Unit
) {
    val available = layout.left + layout.right + layout.overflow
    val destination = when {
        mode.panorama -> "底栏第二行"
        layout.hasMore -> "「更多」"
        else -> "右侧面板下方"
    }
    fun hint(action: PlayerAction) = when {
        action == layout.fixedExit -> "聚焦时固定显示退出"
        mode.liveWindow && action !in order.left && action !in order.right -> null
        action !in available -> "当前不可用"
        action in layout.overflow -> "显示在$destination"
        else -> null
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),verticalAlignment = Alignment.CenterVertically) {
            Text(mode.title + "快捷按钮", Modifier.weight(1f), color = primary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            ShortcutText("恢复默认",enabled = order != mode.defaults) { save(mode.defaults) }
        }
        SettingHint(when {
            mode.panorama -> "底栏放不下的按钮会显示在第二行。调整后自动保存。"
            mode.liveWindow -> "直播按钮常驻底栏。移除的按钮可以在下方重新添加。"
            else -> "实时转 3D 和播放设置固定在底栏。其余未在底栏显示的按钮放在右侧面板下方，聚焦时收进「更多」。"
        },Modifier.padding(horizontal = 4.dp))
        listOf(true,false).forEach { left ->
            val side = if (left) order.left else order.right
            Group(if (left) "播放键左侧" else "播放键右侧") {
                if (side.isEmpty()) SettingHint("从下方添加按钮",Modifier.padding(8.dp))
                side.forEachIndexed { i, action ->
                    key(action) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp),verticalAlignment = Alignment.CenterVertically) {
                            ShortcutLabel(action,mode,hint(action))
                            MoveShortcut(action,true,i > 0) { save(order.move(action,left,i - 1)) }
                            MoveShortcut(action,false,i < side.lastIndex) { save(order.move(action,left,i + 1)) }
                            ToolButton(if (left) "将${action.title}移到右侧" else "将${action.title}移到左侧",
                                true,primary,{ save(order.move(action,!left,0)) },buttonSize = 40.dp) {
                                Icon(painterResource(R.drawable.ic_arrow_left),null,Modifier.size(18.dp).rotate(if (left) 180f else 0f))
                            }
                            Tool(R.drawable.ic_minus_circle,"移除${action.title}",buttonSize = 40.dp) { save(order.remove(action)) }
                        }
                    }
                }
            }
        }
        val unused = mode.actions - order.left.toSet() - order.right.toSet()
        if (unused.isNotEmpty()) Group("添加按钮") {
            unused.forEach { action ->
                key(action) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp),verticalAlignment = Alignment.CenterVertically) {
                        ShortcutLabel(action,mode,hint(action))
                        ShortcutText("加到左侧",description = "将${action.title}加到左侧") {
                            save(order.move(action,true,0))
                        }
                        ShortcutText("加到右侧",description = "将${action.title}加到右侧") {
                            save(order.move(action,false,0))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ShortcutLabel(action: PlayerAction, mode: ShortcutMode, hint: String?) {
    val title = when {
        mode.live && action == PlayerAction.QUALITY -> "画质"
        mode.panorama && action == PlayerAction.FORMAT -> "全景设置"
        else -> action.title
    }
    Icon(painterResource(action.icon),null,Modifier.size(19.dp),tint = primary)
    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
        Text(title,color = primary,fontSize = 15.sp)
        if (hint != null) SettingHint(hint)
    }
}

@Composable
private fun MoveShortcut(action: PlayerAction, earlier: Boolean, enabled: Boolean, click: () -> Unit) {
    val title = (if (earlier) "上移" else "下移") + action.title
    ToolButton(title,enabled,primary,click,buttonSize = 40.dp) {
        Icon(painterResource(R.drawable.ic_chevron_down),null,Modifier.size(17.dp).rotate(if (earlier) 180f else 0f))
    }
}

@Composable
private fun ShortcutText(
    label: String, description: String = label, enabled: Boolean = true, selected: Boolean = false, click: () -> Unit
) {
    val modifier = if (enabled) Modifier.target(RoundedCornerShape(14.dp),click) else Modifier.semantics { disabled() }
    Box(Modifier.height(42.dp).semantics { contentDescription = description }.then(modifier).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center) {
        Text(label,color = if (!enabled) primary.copy(.35f) else if (selected) pink else primary,fontSize = 14.sp)
    }
}
