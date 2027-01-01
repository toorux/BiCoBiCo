package ink.tooru.bicobico.content

import ink.tooru.bicobico.R
import ink.tooru.bicobico.content.PlayerAction.*
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Names, not ordinals or translated labels, are persisted in viewing preferences.
internal enum class PlayerAction(val title: String, val icon: Int) {
    HOME("返回主窗口", R.drawable.ic_arrow_left),
    VOLUME("音量", R.drawable.ic_volume_loud),
    QUALITY("画质与音质", R.drawable.ic_quality_hd),
    PREVIOUS("上一个", R.drawable.ic_player_previous),
    BACK("后退 10 秒", R.drawable.ic_skip_back_10),
    FORWARD("前进 10 秒", R.drawable.ic_skip_forward_10),
    NEXT("下一个", R.drawable.ic_player_next),
    SPEED("播放倍速", R.drawable.ic_player_speed),
    DANMAKU("弹幕", R.drawable.ic_danmaku),
    SUBTITLES("字幕", R.drawable.ic_player_subtitles),
    FOCUS("聚焦模式", R.drawable.ic_player_focus_enter),
    FORMAT("视频类型", R.drawable.ic_video_format),
    STEREO("实时转 3D", R.drawable.ic_player_cube),
    PACKING("分眼方式", R.drawable.ic_packing_mono),
    RECONNECT("重新连接直播", R.drawable.ic_refresh),
    SETTINGS("播放与弹幕设置", R.drawable.ic_player_gear),
    CUSTOMIZE("自定义快捷按钮", R.drawable.ic_player_edit),
    EXIT("退出全景", R.drawable.ic_player_focus_exit),
    MORE("更多", R.drawable.ic_ellipsis);

    val transport get() = this == PREVIOUS || this == NEXT || this == BACK || this == FORWARD
}

internal data class ShortcutOrder(val left: List<PlayerAction>, val right: List<PlayerAction>) {
    fun encode() = left.joinToString(",") + "|" + right.joinToString(",")

    fun remove(action: PlayerAction) = ShortcutOrder(left - action, right - action)

    fun move(action: PlayerAction, toLeft: Boolean, index: Int): ShortcutOrder {
        val rest = remove(action)
        val side = (if (toLeft) rest.left else rest.right).toMutableList()
        side.add(index.coerceIn(0, side.size), action)
        return if (toLeft) rest.copy(left = side) else rest.copy(right = side)
    }
}

internal data class ShortcutLayout(
    val width: Int, val left: List<PlayerAction>, val right: List<PlayerAction>,
    val overflow: List<PlayerAction>, val fixedExit: PlayerAction?, val scale: Float = 1f
) {
    val hasMore get() = MORE in right
    // The editor participates in wrapping, but is never a movable playback action.
    val grid = ShortcutGrid(if (hasMore || (fixedExit == null && overflow.isNotEmpty())) overflow + CUSTOMIZE else overflow)
    val sidePanelHeight get() = if (fixedExit == null) grid.height else 0
    fun commentHeight(sideHeight: Int, locked: Boolean) =
        if (locked || sidePanelHeight == 0) sideHeight else sideHeight - sidePanelHeight - 12
}

// Balance the rows so an eighth icon never sits by itself on a second line.
internal class ShortcutGrid(actions: List<PlayerAction>) {
    companion object {
        const val PANEL_WIDTH = 360
        const val ICON_BUTTON = 40
        const val GAP = 8
        const val PADDING = 8
        private const val COLUMNS = (PANEL_WIDTH - 2 * PADDING + GAP) / (ICON_BUTTON + GAP)
    }
    private val count = (actions.size + COLUMNS - 1) / COLUMNS
    val rows = if (count == 0) emptyList() else actions.chunked((actions.size + count - 1) / count)
    val height = if (count == 0) 0 else 2 * PADDING + count * ICON_BUTTON + (count - 1) * GAP
}

internal data class ShortcutMode(val live: Boolean, val panorama: Boolean) {
    val liveWindow = live && !panorama
    val key = "playerShortcuts." + (if (panorama) "panorama." else "window.") + if (live) "live" else "video"
    val title = (if (panorama) "全景" else "") + if (live) "直播" else "点播"
    // Only editable shortcuts are persisted. Ignore older placements of the fixed buttons.
    val actions = PlayerAction.entries.filter {
        when (it) {
            MORE, EXIT, STEREO, SETTINGS, CUSTOMIZE -> false
            HOME, DANMAKU, FOCUS -> !panorama
            PACKING -> panorama
            PREVIOUS, NEXT -> !panorama && !live
            BACK, FORWARD, SPEED, SUBTITLES -> !live
            RECONNECT -> live
            VOLUME, QUALITY, FORMAT -> true
        }
    }
    val defaults = when {
        panorama -> ShortcutOrder(listOf(VOLUME, FORMAT, PACKING, BACK), listOf(FORWARD, QUALITY, RECONNECT))
        live -> ShortcutOrder(listOf(HOME, VOLUME, FORMAT, QUALITY), listOf(RECONNECT, DANMAKU, FOCUS))
        else -> ShortcutOrder(listOf(HOME, VOLUME, QUALITY, PREVIOUS, BACK), listOf(FORWARD, NEXT, SPEED, DANMAKU))
    }.let { order -> ShortcutOrder(order.left.filter { it in actions }, order.right.filter { it in actions }) }

    fun decode(value: String?): ShortcutOrder {
        if (value == null || value.count { it == '|' } != 1) return defaults
        val remaining = actions.toMutableSet()
        fun read(raw: String) = raw.split(',').mapNotNull { name ->
            remaining.firstOrNull { it.name == name }?.also { remaining.remove(it) }
        }
        return ShortcutOrder(read(value.substringBefore('|')), read(value.substringAfter('|')))
    }

    // Older live orders only listed the main row. Bring the former panel actions
    // back to their respective sides without disturbing the user's button order.
    fun restoreLiveRow(value: String?): ShortcutOrder {
        val saved = decode(value)
        val placed = saved.left + saved.right
        return ShortcutOrder(saved.left + defaults.left.filterNot { it in placed },
            saved.right + defaults.right.filterNot { it in placed })
    }

    fun layout(windowWidth: Int, order: ShortcutOrder, home: Boolean, navigation: Boolean, focused: Boolean): ShortcutLayout {
        val target = (windowWidth * .8f).roundToInt()
        // Grow the whole row more gradually than the video. Keep small hit targets at native size.
        val scale = if (panorama) 1f else sqrt(target / 640f).coerceIn(1f,1.8f)
        if (liveWindow) {
            // Live controls stay together even when a portrait stream is narrower than the bar.
            // The side windows already stop at the picture edge when the bar overhangs.
            val exit = FOCUS.takeIf { focused }
            fun visible(side: List<PlayerAction>) = side.filter { it in actions && (it != HOME || home) && it != exit }
            val left = visible(order.left).toMutableList()
            val quality = left.indexOf(QUALITY)
            left.add(if (quality < 0) left.size else quality + 1, STEREO)
            val right = visible(order.right) + listOfNotNull(exit, SETTINGS)
            val width = target.coerceAtLeast(if (home) 500 else 448)
            val minimum = 24 + 46 + 2 * (maxOf(left.size,right.size) * ShortcutGrid.ICON_BUTTON + 7)
            return ShortcutLayout(maxOf(width,kotlin.math.ceil(minimum * scale).toInt()),left,right,emptyList(),exit,scale)
        }
        val width = when {
            panorama -> if (live) 448 else 528 // Full Space has no flat window edge to fit.
            else -> target.coerceAtLeast(320).coerceAtMost(windowWidth)
        }
        val slots = when {
            width < 432 -> 3
            width < 544 -> 4
            width < 600 -> 5
            else -> 6
        }
        val available = actions.filter { action ->
            when (action) {
                HOME -> home
                PREVIOUS, NEXT -> navigation
                else -> true
            }
        }
        // An active mode must always have a direct way out, even with both sides cleared.
        val exit = when {
            panorama -> EXIT
            focused -> FOCUS
            else -> null
        }
        val leftSlots = if (panorama) slots else slots - 1
        // Focus replaces the side panel with More, even on wide windows.
        val pinnedRight = listOfNotNull(exit, SETTINGS.takeUnless { panorama }, MORE.takeIf { exit == FOCUS })
        val rightSlots = slots - pinnedRight.size

        // In the default layout keep Quality beside 3D and collapse transport pairs together.
        val transportSlots = (leftSlots - (if (home) 3 else 2)).coerceIn(0, if (navigation) 2 else 1)
        fun visible(side: List<PlayerAction>, defaultSide: List<PlayerAction>, limit: Int): List<PlayerAction> {
            val candidates = side.filter { it in available && it != exit }
            if (panorama || side != defaultSide) return candidates.take(limit)
            return candidates.filter { action ->
                when (action) {
                    VOLUME -> !home || leftSlots >= 3
                    PREVIOUS, NEXT -> transportSlots >= 1
                    BACK, FORWARD -> transportSlots >= (if (navigation) 2 else 1)
                    SPEED -> limit > transportSlots + 1
                    else -> true
                }
            }.take(limit)
        }
        val left = visible(order.left, defaults.left, leftSlots).toMutableList()
        if (!panorama) {
            val quality = left.indexOf(QUALITY)
            // If Quality was moved or hidden, keep 3D on the left before the transport keys.
            val after = if (quality >= 0) quality else left.indexOfLast { !it.transport }
            left.add(after + 1, STEREO)
        }
        val right = visible(order.right, defaults.right, rightSlots) + pinnedRight
        val overflow = available.filterNot { it in left || it in right }
        return ShortcutLayout(width, left, right, overflow, exit, scale)
    }
}
