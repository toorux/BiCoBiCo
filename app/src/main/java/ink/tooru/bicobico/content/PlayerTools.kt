package ink.tooru.bicobico.content

import ink.tooru.bicobico.player.DepthMode

import androidx.compose.foundation.layout.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import com.pico.spatial.ui.design.windows.popup.*
import ink.tooru.bicobico.data.Stream
import ink.tooru.bicobico.data.AudioQuality
import ink.tooru.bicobico.data.audioOptions
import ink.tooru.bicobico.data.audioSelection
import ink.tooru.bicobico.data.audioStatus
import ink.tooru.bicobico.data.VideoMark
import ink.tooru.bicobico.data.chapterAt
import ink.tooru.bicobico.data.qualityLabel
import ink.tooru.bicobico.data.liveQualityLabel
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.platform.SpatialBuild
import com.pico.spatial.ui.design.*
import com.pico.spatial.ui.design.windows.*
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.spatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.tween as hoverTween
import com.pico.spatial.ui.foundation.tooltip
import com.pico.spatial.ui.graphics.TooltipDirection
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.geometry.Rotation3D
import com.pico.spatial.ui.foundation.geometry.RotationAxis3D
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import ink.tooru.bicobico.R
import ink.tooru.bicobico.data.timeLabel
import ink.tooru.bicobico.player.AudioMode
import ink.tooru.bicobico.player.Playback
import ink.tooru.bicobico.player.Packing
import ink.tooru.bicobico.player.panoramaPackings
import ink.tooru.bicobico.player.PlayerSize
import kotlin.math.roundToInt

internal class PlayerNavigation(val previous: (() -> Unit)?, val next: (() -> Unit)?)

internal val LocalPlayerBar = staticCompositionLocalOf { false }
internal class PlayerPopupAnchor(val content: State<@Composable () -> Unit>) {
    var center by mutableStateOf<Dp?>(null)
    var width by mutableStateOf(0.dp)
    var top by mutableStateOf(0.dp)
    var height by mutableStateOf(0.dp)
}

internal val LocalPlayerPopups = staticCompositionLocalOf<MutableList<PlayerPopupAnchor>?> { null }

private const val PLAYER_MENU_SCALE = .88f
private val LocalPlayerMenuDensity = staticCompositionLocalOf<Density?> { null }

// Measure text and controls together inside the popup. Anchors stay in window
// coordinates, and menus opened from focus settings reuse the same scale.
@Composable
private fun PlayerMenuContent(content: @Composable () -> Unit) {
    val window = LocalDensity.current
    val density = LocalPlayerMenuDensity.current ?: remember(window) {
        Density(window.density * PLAYER_MENU_SCALE, window.fontScale)
    }
    CompositionLocalProvider(LocalDensity provides density, LocalPlayerMenuDensity provides density,
        content = content)
}

@Composable
internal fun PlayerMenu(positionProvider: PopupPositionProvider, onDismissRequest: () -> Unit,
                        content: @Composable () -> Unit) {
    Menu(modifier = Modifier.menuSurface(), positionProvider = positionProvider, onDismissRequest = onDismissRequest,
        padding = PaddingValues(6.dp)) {
        PlayerMenuContent(content)
    }
}

@Composable
private fun PlayerSpatialPopup(popupPositionProvider: PopupPositionProvider, onDismissRequest: () -> Unit,
                               disableMaterialBackground: Boolean = false, content: @Composable () -> Unit) {
    SpatialPopup(popupPositionProvider = popupPositionProvider, onDismissRequest = onDismissRequest,
        defaultMinHeight = Dp.Unspecified, defaultMinWidth = Dp.Unspecified,
        disableMaterialBackground = disableMaterialBackground) {
        PlayerMenuContent(content)
    }
}

// A popup inherits the spatial orientation of its anchor. Only measure the
// trigger in the tilted window. Render the popup in a sibling with its own depth.
@Composable
internal fun PlayerPopup(content: @Composable () -> Unit) {
    val popups = LocalPlayerPopups.current
    if (popups == null) {
        content()
        return
    }
    val latest = rememberUpdatedState(content)
    val popup = remember { PlayerPopupAnchor(latest) }
    val density = LocalDensity.current
    Spacer(Modifier.size(1.dp).onGloballyPositioned { marker ->
        val button = marker.parentLayoutCoordinates ?: return@onGloballyPositioned
        val rootWidth = button.findRootCoordinates().size.width
        with(density) {
            popup.width = button.size.width.toDp()
            popup.top = button.positionInRoot().y.toDp()
            popup.height = button.size.height.toDp()
            popup.center = (button.positionInRoot().x + (button.size.width - rootWidth) / 2f).toDp()
        }
    })
    DisposableEffect(popups,popup) {
        popups.add(popup)
        onDispose { popups.remove(popup) }
    }
}

internal val LocalToolTipDirection = staticCompositionLocalOf { TooltipDirection.Bottom }

private val PLAYER_BAR_RADIUS = 30.dp

internal fun stackedBarWidth(windowWidth: Int, live: Boolean, hasReturnHome: Boolean, hasNavigation: Boolean): Int {
    val minimum = when {
        live && hasReturnHome -> 500
        live -> 448
        hasReturnHome && hasNavigation -> 684
        hasNavigation -> 672
        hasReturnHome -> 600
        else -> 580
    }
    val maximum = when {
        live && hasReturnHome -> 560
        live -> 520
        else -> maxOf(740,minimum)
    }
    return (windowWidth * .8f).roundToInt().coerceIn(minimum,maximum)
}

@Composable
private fun barContentColor(icon: Int, enabled: Boolean, selected: Boolean): Color {
    val color = if (selected) pink else primary
    if (!enabled || !LocalPlayerBar.current) return color
    val baseAlpha = if (!selected && color.red < .5f) color.alpha * .82f else color.alpha
    val emphasis = when {
        icon == R.drawable.ic_player_play || icon == R.drawable.ic_player_pause -> 1f
        selected -> .85f
        else -> .75f
    }
    return color.copy(alpha = baseAlpha * emphasis)
}

@Composable
private fun BarDivider() {
    Spacer(Modifier.padding(horizontal = 3.dp).width(1.dp).height(18.dp).background(primary.copy(.14f)))
}

@Composable
internal fun Tool(icon: Int, label: String, enabled: Boolean = true, selected: Boolean = false,
                  description: String = "", iconSize: Dp? = null, buttonSize: Dp? = null,
                  containerColor: Color = Color.Transparent, click: () -> Unit) {
    ToolButton(label,enabled,barContentColor(icon,enabled,selected),click,description,buttonSize,containerColor) {
        val size = iconSize ?: if (LocalPlayerBar.current) 21.dp else 20.dp
        Icon(painterResource(icon), null, Modifier.size(size))
    }
}

@Composable
private fun ToolButton(label: String, enabled: Boolean, contentColor: Color, click: () -> Unit,
                       description: String = "", buttonSize: Dp? = null,
                       containerColor: Color = Color.Transparent, content: @Composable () -> Unit) {
    IconButton(onClick = click, shape = CircleShape, enabled = enabled,
        modifier = Modifier.clip(CircleShape)
            .semantics { contentDescription = if (description.isEmpty()) label else "$label，$description" }
            .tooltip(text = label,description = description,direction = LocalToolTipDirection.current),
        size = IconButtonDefaults.iconButtonSize(buttonSize ?: if (LocalPlayerBar.current) 40.dp else LocalHomeScale.current.control(38.dp)),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = containerColor, contentColor = contentColor)) {
        content()
    }
}

@Composable
internal fun LoadingTool(label: String = "正在加载视频") {
    val transition = rememberInfiniteTransition(label = "播放加载旋转")
    val angle by transition.animateFloat(0f,360f,
        infiniteRepeatable(tween(760,easing = LinearEasing)),label = "播放加载旋转")
    IconButton(onClick = {}, shape = CircleShape,
        modifier = Modifier.clip(CircleShape).tooltip(text = label,direction = LocalToolTipDirection.current),
        size = IconButtonDefaults.iconButtonSize(if (LocalPlayerBar.current) 46.dp else 38.dp),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (LocalPlayerBar.current) primary.copy(.10f) else Color.Transparent,
            contentColor = primary)) {
        Icon(painterResource(R.drawable.ic_refresh),label,Modifier.size(if (LocalPlayerBar.current) 22.dp else 20.dp).rotate(angle))
    }
}

@Composable
internal fun PlayerTools(p: Playback?, active: Boolean, live: Boolean, layout: PlayerSize,
                         belowPicture: Boolean, bar: PlayerBarVisibility?, onBarSize: (IntSize) -> Unit,
                         bottomTiltDegrees: Int, returnHome: (() -> Unit)?,
                         settings: Boolean, focused: Boolean, locked: Boolean, unlock: () -> Unit, toggleFocus: () -> Unit,
                         reconnect: () -> Unit, toggleSettings: () -> Unit, settingsContent: @Composable () -> Unit,
                         subtitles: SubtitleState, navigation: PlayerNavigation?, quality: @Composable () -> Unit, stereoTool: @Composable () -> Unit, formatTool: @Composable () -> Unit, danTool: @Composable () -> Unit, speedTool: @Composable () -> Unit,
                         loading: Boolean = false) {
    PlayerBarWindow(belowPicture, layout, bottomTiltDegrees, bar) {
        CompositionLocalProvider(LocalPlayerBar provides true) {
            val baseSurface = Modifier.onSizeChanged(onBarSize).clip(RoundedCornerShape(PLAYER_BAR_RADIUS))
                .observeBarActivity(bar)
            val homeTool: @Composable () -> Unit = {
                if (returnHome != null) Tool(R.drawable.ic_arrow_left,"返回主窗口",click = returnHome)
            }
            val settingsTool: @Composable () -> Unit = {
                Box {
                    Tool(R.drawable.ic_player_gear,"播放与弹幕设置",selected = settings,click = toggleSettings)
                    if (focused && settings) PlayerPopup {
                        PlayerSpatialPopup(
                            popupPositionProvider = LocalPlayerMenuPosition.current ?: rememberSpatialPopupPositionProvider(
                                horizontalPlacement = HorizontalPlacement.alignEnd(),
                                verticalPlacement = VerticalPlacement.above(offset = (-12).dp)),
                            onDismissRequest = toggleSettings) {
                            Box(Modifier.size(328.dp,388.dp)) {
                                CompositionLocalProvider(LocalPlayerBar provides false) { settingsContent() }
                            }
                        }
                    }
                }
            }
            val focusTool: @Composable () -> Unit = {
                Tool(if (focused) R.drawable.ic_player_focus_exit else R.drawable.ic_player_focus_enter,
                    if (focused) "退出聚焦模式" else "聚焦模式",selected = focused,click = toggleFocus)
            }
            if (locked) {
                Row(baseSurface.padding(horizontal = 12.dp, vertical = 7.dp),verticalAlignment = Alignment.CenterVertically) {
                    Tool(R.drawable.ic_lock,"解锁播放控制",selected = true,click = unlock)
                }
            } else {
                // Keep all controls in one balanced top row and give the slim scrubber the full bottom width.
                val width = stackedBarWidth(layout.windowWidth,live,returnHome != null,navigation != null)
                Column(baseSurface.width(width.dp)
                    .padding(start = 12.dp,top = 7.dp,end = 12.dp,bottom = if (live) 7.dp else 0.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    CompositionLocalProvider(LocalToolTipDirection provides TooltipDirection.Top) {
                        Row(Modifier.fillMaxWidth().height(46.dp),verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f),verticalAlignment = Alignment.CenterVertically) {
                                homeTool()
                                VolumeTool(p,active)
                                BarDivider()
                                formatTool()
                                stereoTool()
                                quality()
                            }
                            Transport(p,active,live,loading,navigation)
                            Row(Modifier.weight(1f),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically) {
                                if (live) {
                                    Tool(R.drawable.ic_refresh,"重新连接直播",iconSize = 20.dp,click = reconnect)
                                    danTool()
                                    BarDivider()
                                    focusTool()
                                    settingsTool()
                                } else {
                                    speedTool()
                                    SubtitleTool(subtitles)
                                    danTool()
                                    BarDivider()
                                    focusTool()
                                    settingsTool()
                                }
                            }
                        }
                    }
                    if (!live) {
                        Timeline(p, width = 0, compact = true,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Transport(p: Playback?, active: Boolean, live: Boolean, loading: Boolean, navigation: PlayerNavigation? = null) {
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (!live && navigation != null) Tool(R.drawable.ic_player_previous,"上一个",navigation.previous != null) { navigation.previous?.invoke() }
        if (!live) Tool(R.drawable.ic_skip_back_10, "后退 10 秒", active, iconSize = 20.dp) { p?.seek(p.position - 10000) }
        val playing = p?.playing == true
        if (loading) LoadingTool()
        else Tool(if (playing) R.drawable.ic_player_pause else R.drawable.ic_player_play,
            when { playing -> "暂停"; p?.ended == true -> "重播"; else -> "播放" },
            active, iconSize = 24.dp, buttonSize = 46.dp, containerColor = primary.copy(.10f)) { p?.toggle() }
        if (!live) Tool(R.drawable.ic_skip_forward_10, "前进 10 秒", active, iconSize = 20.dp) { p?.seek(p.position + 10000) }
        if (!live && navigation != null) Tool(R.drawable.ic_player_next,"下一个",navigation.next != null) { navigation.next?.invoke() }
    }
}

@Composable
internal fun ImmersivePlayerTools(p: Playback?, active: Boolean, live: Boolean, layout: PlayerSize, loading: Boolean,
                                  formatTool: @Composable () -> Unit, quality: @Composable () -> Unit,
                                  packing: Packing, automaticPacking: Packing, manualPacking: Boolean,
                                  selectPacking: (Packing?) -> Unit,
                                  videoSpeed: VideoSpeed, subtitles: SubtitleState, reconnect: () -> Unit,
                                  exitImmersive: () -> Unit) {
    PlayerBarWindow(belowPicture = true,layout = layout,bar = null,faceViewer = true) {
        CompositionLocalProvider(LocalPlayerBar provides true,
            LocalToolTipDirection provides TooltipDirection.Top) {
            Column(Modifier.width(if (live) 448.dp else 528.dp)
                .padding(start = 12.dp,top = 7.dp,end = 12.dp,bottom = if (live) 7.dp else 0.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().height(46.dp),verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f),verticalAlignment = Alignment.CenterVertically) {
                        VolumeTool(p,active)
                        BarDivider()
                        formatTool()
                        PackingTool(packing,automaticPacking,manualPacking,active,selectPacking)
                    }
                    Transport(p,active,live,loading)
                    Row(Modifier.weight(1f),horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically) {
                        quality()
                        if (live) {
                            Tool(R.drawable.ic_refresh,"重新连接直播",!loading,iconSize = 20.dp,click = reconnect)
                        } else {
                            PlaybackSpeedTool(p,videoSpeed,active)
                            SubtitleTool(subtitles)
                        }
                        BarDivider()
                        Tool(R.drawable.ic_player_focus_exit,"退出全景",selected = true,click = exitImmersive)
                    }
                }
                if (!live) {
                    Timeline(p,width = 0,compact = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
                }
            }
        }
    }
}

internal fun packingIcon(packing: Packing) = when (packing) {
    Packing.MONO, Packing.YOUTUBE -> R.drawable.ic_packing_mono
    Packing.LR, Packing.HALF_LR, Packing.YOUTUBE_LR -> R.drawable.ic_packing_lr
    Packing.TB, Packing.HALF_TB -> R.drawable.ic_packing_tb
}

@Composable
private fun PackingTool(current: Packing, automatic: Packing, manual: Boolean, active: Boolean, select: (Packing?) -> Unit) {
    var expanded by remember(active) { mutableStateOf(false) }
    Box(contentAlignment = Alignment.Center) {
        Tool(packingIcon(current),"分眼方式",active,expanded,description = current.label) { expanded = true }
        if (expanded) PlayerSettingsPopup(284.dp,{ expanded = false }) {
            Text(if (manual) "分眼方式 · 已记住" else "分眼方式 · 自动",color = secondary,fontSize = 14.sp)
            OptionGrid(panoramaPackings.map { it.label },panoramaPackings.indexOf(current),3) { index ->
                expanded = false
                select(panoramaPackings[index])
            }
            if (manual) Box(Modifier.fillMaxWidth().height(40.dp).target(RoundedCornerShape(18.dp)) {
                expanded = false
                select(null)
            },contentAlignment = Alignment.Center) {
                Text("恢复自动 · ${automatic.label}",color = pink,fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun PlayerBarWindow(belowPicture: Boolean, layout: PlayerSize, bottomTiltDegrees: Int = DEFAULT_PLAYER_BAR_TILT,
                            bar: PlayerBarVisibility?, faceViewer: Boolean = false, content: @Composable () -> Unit) {
    if (belowPicture) {
        // Anchor below the picture without resizing the video.
        val clearance = layout.windowHeight - layout.height
        val popups = remember { mutableStateListOf<PlayerPopupAnchor>() }
        if (bar != null && popups.isNotEmpty()) DisposableEffect(bar) {
            bar.hold()
            onDispose { bar.release() }
        }
        val visible = bar?.visible != false
        val playerView = LocalView.current
        val barTop = (PlayerSize.BAR_GAP - clearance).dp
        val depth = 24.dp
        val density = LocalDensity.current
        var center by remember { mutableStateOf(0.dp) }
        var pressed by remember { mutableStateOf(false) }
        val rotation = if (faceViewer) {
            panoramaBarRotation(barTop + center,depth,pressed || popups.isNotEmpty())
        } else Rotation3D(bottomTiltDegrees.toFloat(),RotationAxis3D.X,NormalizedPoint3D.TopFront)
        Augment(anchor = NormalizedPoint3D.BottomFront, alignment = AugmentContentAlignment.TopCenter,
            // Keep the bar in front of the video window where the tilted top
            // row overlaps its lower edge. +Z points toward the viewer.
            offset = DpOffset3D(0.dp,barTop,depth),
            rotation3D = rotation,
            cornerRadius = PLAYER_BAR_RADIUS,
            enableMaterialBackground = visible) {
            val view = LocalView.current
            if (!visible && view.rootView !== playerView.rootView) DisposableEffect(view) {
                val surface = view.rootSurfaceControl
                surface?.setTouchableRegion(android.graphics.Region())
                onDispose { surface?.setTouchableRegion(null) }
            }
            // Keep the system handle in place without placing hidden controls.
            val panel = if (visible) Modifier.playerBarGlass(RoundedCornerShape(PLAYER_BAR_RADIUS)) else Modifier.layout { measurable, constraints ->
                val child = measurable.measure(constraints)
                layout(child.width,child.height) {}
            }
            val controls = if (!faceViewer) panel else panel
                .onSizeChanged { center = with(density) { it.height.toDp() / 2 } }
                .pointerInput(Unit) {
                    try {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                pressed = event.changes.any { it.pressed }
                            }
                        }
                    } finally { pressed = false }
                }
            Box(controls) {
                CompositionLocalProvider(LocalPlayerPopups provides popups) { content() }
            }
        }
        // Move the anchor and its material together. Offsetting just the popup
        // content in Z separates its corners from the system's rounded surface.
        val parallax = (layout.height * .033f).dp
        popups.forEach { popup ->
            val buttonX = popup.center ?: return@forEach
            key(popup) {
                // Project the trigger's top edge onto the flat popup plane.
                // Controls in row two have their own anchor below row one.
                val edge = rotation.toQuaternion().rotateVector(Vector3(buttonX.value,(popup.top - center).value,0f))
                val x = edge.x.dp
                val y = barTop + center + edge.y.dp - parallax
                val popupDepth = if (faceViewer) 48.dp + edge.z.coerceAtLeast(0f).dp else 48.dp
                Augment(anchor = NormalizedPoint3D.BottomFront, alignment = AugmentContentAlignment.BottomCenter,
                    offset = DpOffset3D(x,y,popupDepth),
                    enableMaterialBackground = false) {
                    Box(Modifier.width(popup.width).height(1.dp)) {
                        val position = barPopupPosition(x, layout.windowWidth)
                        CompositionLocalProvider(LocalPlayerBar provides true,
                            LocalPlayerMenuPosition provides position) { popup.content.value() }
                    }
                }
            }
        }
    } else {
        Toolbar(contentConfiguration = ToolbarDefaults.contentConfiguration(enableMaterial = true,
            contentPadding = PaddingValues(0.dp), itemGap = 0.dp)) { Box(Modifier.playerBarGlass(RoundedCornerShape(PLAYER_BAR_RADIUS))) { content() } }
    }
}

// Center each popup on its button. The forward plane projects a little
// wider than the picture, so keep its edges inside the projected video.
@Composable
private fun barPopupPosition(buttonX: Dp, pictureWidth: Int): PopupPositionProvider {
    val density = LocalDensity.current
    return remember(buttonX,pictureWidth,density) {
        val x = with(density) { buttonX.roundToPx() }
        val limit = with(density) { (pictureWidth * .46f).dp.roundToPx() }
        val gap = with(density) { 5.dp.roundToPx() }
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
                layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val half = popupContentSize.width / 2
                val room = (limit - half).coerceAtLeast(0)
                val center = (x * .93f).roundToInt().coerceIn(-room,room)
                return IntOffset(anchorBounds.center.x - x + center - half,
                    anchorBounds.top - gap - popupContentSize.height)
            }
        }
    }
}

@Composable
internal fun DanmakuTool(opts: PlaybackOptions, stereo: Boolean) {
    var expanded by remember(opts) { mutableStateOf(false) }
    Box(contentAlignment = Alignment.Center) {
        if (opts.danmakuMode(stereo) == StereoDanmaku.HIDE) {
            Tool(R.drawable.ic_danmaku,"弹幕",description = "转 3D 时已暂时关闭") { expanded = !expanded }
        } else QuickToggleTool(R.drawable.ic_danmaku, "弹幕", opts.dan.value,
            owner = opts, open = { expanded = !expanded }) {
            expanded = false
            opts.dan.value = it
        }
        if (expanded) PlayerSettingsPopup(272.dp, { expanded = false },offsetX = (-30).dp) {
            DanmakuSettings(opts,stereo,popup = true)
        }
    }
}

internal class VideoSpeed(initial: Float, private val save: (Float) -> Unit) {
    var current = 1f
        private set
    private var shortcut = initial

    fun toggleTarget(speed: Float) = if (speed == 1f) shortcut else 1f

    fun select(player: Playback, speed: Float) {
        player.changeSpeed(speed)
        if (player.speed == speed) selected(speed)
    }

    fun selected(speed: Float) {
        current = speed
        if (speed != 1f && speed != shortcut) {
            shortcut = speed
            save(speed)
        }
    }

    fun reset() {
        current = 1f
        shortcut = 2f
        save(shortcut)
    }
}

@Composable
internal fun PlaybackSpeedTool(p: Playback?, videoSpeed: VideoSpeed, active: Boolean) {
    var expanded by remember(p) { mutableStateOf(false) }
    val speeds = listOf(.5f,.75f,1f,1.25f,1.5f,1.75f,2f,3f)
    val current = p?.speed ?: videoSpeed.current
    val label = current.toString().removeSuffix(".0") + "×"
    Box(contentAlignment = Alignment.Center) {
        QuickToggleTool(R.drawable.ic_player_speed,"播放倍速 $label",current != 1f,expanded,
            active,p,open = { expanded = !expanded }) {
            expanded = false
            if (p != null) videoSpeed.select(p,videoSpeed.toggleTarget(p.speed))
        }
        if (expanded && active) PlayerSettingsPopup(264.dp, { expanded = false }) {
            Text("播放倍速",color = secondary,fontSize = 15.sp)
            OptionGrid(speeds.map { it.toString().removeSuffix(".0") + "×" },
                speeds.indexOfFirst { it == current }.coerceAtLeast(0),4) { index ->
                val speed = speeds[index]
                expanded = false
                if (p != null) videoSpeed.select(p,speed)
            }
        }
    }
}

@Composable
private fun SubtitleTool(state: SubtitleState) {
    DisposableEffect(state) { onDispose { state.expanded = false } }
    Box(contentAlignment = Alignment.Center) {
        QuickToggleTool(R.drawable.ic_player_subtitles, "字幕", state.enabled, state.expanded,
            owner = state, open = { state.expanded = !state.expanded }) {
            state.expanded = false
            state.toggle(it)
        }
        if (state.expanded) PlayerSettingsPopup(236.dp, { state.expanded = false }) {
            SubtitleSettings(state)
        }
    }
}

@Composable
private fun PlayerSettingsPopup(width: Dp, dismiss: () -> Unit, offsetX: Dp = (-6).dp,
                                content: @Composable () -> Unit) {
    PlayerPopup {
        PlayerSpatialPopup(
            popupPositionProvider = LocalPlayerMenuPosition.current ?: rememberSpatialPopupPositionProvider(
                horizontalPlacement = HorizontalPlacement.center(offset = offsetX),
                verticalPlacement = VerticalPlacement.above(offset = (-18).dp)),
            onDismissRequest = dismiss) {
            Column(Modifier.width(width).heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CompositionLocalProvider(LocalPlayerBar provides true) { content() }
            }
        }
    }
}

@Composable
internal fun VolumeTool(p: Playback?, active: Boolean) {
    var expanded by remember(p) { mutableStateOf(false) }
    val muted = p?.muted == true
    val toolbar = LocalPlayerBar.current
    Box(contentAlignment = Alignment.Center) {
        QuickToggleTool(if (muted) R.drawable.ic_volume_slash else R.drawable.ic_volume_loud,
            "音量",muted,expanded,active,p,open = { expanded = !expanded }) {
            expanded = false
            p?.toggleMute()
        }
        if (expanded && p != null) PlayerPopup {
            PlayerSpatialPopup(
                popupPositionProvider = LocalPlayerMenuPosition.current ?: rememberSpatialPopupPositionProvider(
                    // The raised popup projects slightly outward from the toolbar's right side.
                    horizontalPlacement = HorizontalPlacement.center(offset = if (toolbar) (-6).dp else 0.dp),
                    verticalPlacement = VerticalPlacement.above(offset = (-18).dp)),
                disableMaterialBackground = true,onDismissRequest = { expanded = false }) {
                val level = if (muted) 0f else p.volume
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${(level*100).roundToInt()}%",color = primary,fontSize = 14.sp)
                    val maximum = AudioMode.MAX_VOLUME
                    VerticalControl(level/maximum,"音量控制",180.dp) { p.adjustVolume(it*maximum) }
                }
            }
        }
    }
}

@Composable
internal fun VerticalControl(level: Float,label: String,height: androidx.compose.ui.unit.Dp,width: androidx.compose.ui.unit.Dp=52.dp,change: (Float)->Unit) {
    val track = if (primary.red > .5f) Color.DarkGray else Color(0xFFC1BFBF) // design-style: fixed-figma-color PICO system player reference 4, volume track
    // Give the native slider horizontal constraints. Its outer slot and pointer transform are vertical.
    Slider(value = level,onValueChange = change,
        modifier = Modifier.size(width,height).clip(CircleShape)
            .semantics { contentDescription = label }
            .layout { measurable, bounds ->
                val child = measurable.measure(Constraints.fixed(bounds.maxHeight,bounds.maxWidth))
                layout(bounds.maxWidth,bounds.maxHeight) {
                    child.place((bounds.maxWidth-child.width)/2,(bounds.maxHeight-child.height)/2)
                }
            }.graphicsLayer { rotationZ = -90f },
        sliderSpec = SliderDefaults.sliderSpec(thumbAreaSize = width,thumbSize = width - 15.dp,
            thumbHoverSize = width - 13.dp,thumbPressedSize = width - 13.dp,trackHeight = width),
        colors = SliderDefaults.sliderColors(trackColor = track,progressColor = track,
            progressHighColor = track,thumbColor = Color.White,thumbHighColor = Color.White))
}

// Consume a physical click or drag once, on release. Clicking any point on the
// track jumps preview immediately and drags smoothly from that position.
internal fun Modifier.timelineInput(player: Playback?, enabled: Boolean, thumbRadius: Dp,
                                    chapters: List<VideoMark> = emptyList()) =
    pointerInput(player,enabled,thumbRadius,chapters) {
        if (!enabled || player == null) return@pointerInput
        val radius = thumbRadius.toPx().coerceAtMost(size.width/4f)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true,pass = PointerEventPass.Initial)
            val duration = player.duration
            if (duration <= 0 || player.locked || player.previewMs != null) return@awaitEachGesture
            val origin = player.position
            val base = (origin.toFloat()/duration).coerceIn(0f,1f)
            val widthPx = size.width.toFloat()
            val startRatio = timelineRatio(down.position.x,down.position.x,base,widthPx,radius)
            down.consume()
            player.previewMs = (duration * startRatio.toDouble()).toLong()
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val step = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (event.changes.any { it.id != down.id && it.pressed } || player.locked) break
                    if (step.isConsumed) {
                        if (!step.pressed) break
                        continue
                    }
                    val value = timelineRatio(step.position.x,down.position.x,base,widthPx,radius)
                    val target = (duration * value.toDouble()).toLong()
                    step.consume()
                    if (!step.pressed) {
                        player.seek(chapters.chapterAt(target)?.start ?: target,origin = origin,
                            gestureMs = step.uptimeMillis - down.uptimeMillis)
                        android.util.Log.i("BiCoBiCo","Timeline seek committed")
                        break
                    }
                    player.previewMs = target
                }
            } finally { player.previewMs = null }
        }
    }

@Composable
internal fun Timeline(p: Playback?, width: Int = 322, compact: Boolean = false, modifier: Modifier = Modifier) {
    val duration = p?.duration ?: 0L
    val dragging = p?.previewMs != null
    val displayed = if (p == null) 0L else p.seekFeedback.displayedMs(p.position)
    val ratio = (displayed.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)
    val elapsed = timeLabel(displayed/1000)
    val total = timeLabel(duration/1000)
    val enabled = p != null && duration > 0 && !p.locked
    val rowModifier = if (width > 0) modifier.width(width.dp) else modifier
    // Place more hit-zone height above the slim bar (22dp above, 16dp below) so looking slightly
    // above the slim track triggers reliably without competing with the top row's icon magnets.
    val rowHeight = if (compact) 46.dp else 44.dp
    val visualOffsetY = if (compact) 3.dp else 0.dp
    val timeStyle = TextStyle(fontSize = if (compact) 13.sp else 14.sp, fontFeatureSettings = "tnum")
    val spatial = remember { SpatialBuild.isSpatialPlatform() }
    val barGroup = remember { SpatialHoverEffectGroup.obtain() }
    var hovered by remember(p,enabled) { mutableStateOf(false) }
    val pointerExpanded = enabled && (hovered || dragging)
    val expandedProgress by animateFloatAsState(if (pointerExpanded) 1f else 0f,
        tween(durationMillis = if (pointerExpanded) 160 else 130),label = "进度条展开")
    Row(rowModifier.height(rowHeight),verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val timeWidth = if (duration >= 3600000L) 54.dp else 38.dp
        Text(elapsed,Modifier.width(timeWidth).offset(y = visualOffsetY),style = timeStyle,
            color = if (dragging) SakuraPink else primary.copy(alpha = .78f),
            textAlign = TextAlign.End,maxLines = 1)
        // Own the physical gesture at the track boundary. Keep the native PICO Slider
        // visuals untouched: slim pill + dot at rest, tall capsule Slider on gaze/hover/drag.
        Box(Modifier.weight(1f).fillMaxHeight()
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Enter -> hovered = true
                            // Ignore pressed Move from eye-hand pinch drag (which sends no Exit on release).
                            PointerEventType.Move -> if (event.changes.none { it.pressed }) hovered = true
                            PointerEventType.Exit, PointerEventType.Press, PointerEventType.Release -> hovered = false
                        }
                    }
                }
            }
            .timelineInput(p,enabled,16.dp),contentAlignment = Alignment.CenterStart) {
            val slimModifier = when {
                spatial && enabled && !pointerExpanded ->
                    Modifier.spatialHoverEffectGroup(barGroup.behavior(SpatialHoverEffectGroup.Behavior.Responder))
                        .spatialHoverEffect { ctx ->
                            animation(hoverTween(durationMillis = if (ctx.isActive) 140 else 130)) {
                                alpha(if (ctx.isActive) 0f else 1f)
                            }
                        }
                spatial -> Modifier.graphicsLayer { alpha = if (pointerExpanded) 0f else 1f }
                else -> Modifier.graphicsLayer { alpha = 1f - expandedProgress }
            }
            val wideModifier = when {
                spatial && enabled && !pointerExpanded ->
                    Modifier.spatialHoverEffectGroup(barGroup.behavior(SpatialHoverEffectGroup.Behavior.Responder))
                        .spatialHoverEffect { ctx ->
                            animation(hoverTween(durationMillis = if (ctx.isActive) 160 else 130)) {
                                alpha(if (ctx.isActive) 1f else 0f)
                                scale(1f,if (ctx.isActive) 1f else .42f,origin = TransformOrigin.Center)
                            }
                        }
                spatial -> Modifier.graphicsLayer {
                    alpha = if (pointerExpanded) 1f else 0f
                    scaleY = if (pointerExpanded) 1f else .42f
                }
                else -> Modifier.graphicsLayer {
                    alpha = expandedProgress
                    scaleY = .42f + .58f * expandedProgress
                }
            }
            // Resting slim native slider (exact native colors & capsule ends).
            Slider(value = ratio,modifier = Modifier.fillMaxWidth().height(if (compact) 28.dp else 34.dp)
                .offset(y = visualOffsetY).then(slimModifier).clearAndSetSemantics { },
                sliderSpec = SliderDefaults.sliderSpec(thumbAreaSize = 26.dp,thumbSize = 15.dp,
                    thumbHoverSize = 15.dp,thumbPressedSize = 18.dp,trackHeight = 8.dp),
                enabled = enabled,onValueChange = {})
            // Expanded tall capsule native slider on gaze/hover/drag.
            Slider(value = ratio,modifier = Modifier.fillMaxWidth().height(if (compact) 32.dp else 38.dp)
                .offset(y = visualOffsetY).then(wideModifier).semantics { contentDescription = "播放进度" },
                sliderSpec = SliderDefaults.sliderSpec(thumbAreaSize = 32.dp,thumbSize = 20.dp,
                    thumbHoverSize = 22.dp,thumbPressedSize = 24.dp,trackHeight = 24.dp),
                enabled = enabled,onValueChange = { value ->
                    if (enabled && p?.previewMs == null) p?.seek((duration*value.toDouble()).toLong())
                })
            // Split the frontmost gaze trigger into 6 tiles sharing the same barGroup so
            // left, center and right sections each have a local eye-gaze magnet center.
            if (spatial && enabled) {
                Row(Modifier.matchParentSize()) {
                    repeat(6) {
                        Box(Modifier.weight(1f).fillMaxHeight()
                            .spatialHoverEffectGroup(barGroup.behavior(SpatialHoverEffectGroup.Behavior.Trigger))
                            .spatialHoverEffect { _ -> alpha(1f) })
                    }
                }
            }
        }
        if (width == 0 || width >= 190) {
            Text(total,Modifier.width(timeWidth).offset(y = visualOffsetY),style = timeStyle,color = secondary,
                textAlign = TextAlign.Start,maxLines = 1)
        }
    }
}

@Composable
internal fun Choice(label: String, selected: Boolean, compact: Boolean = false, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = if (compact) 40.dp else 44.dp)
        .choiceTarget(selected,RoundedCornerShape(14.dp),select)
        .padding(if (compact) 10.dp else 14.dp,if (compact) 6.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),fontSize = if (compact) 15.sp else 17.sp,color = if (selected) pink else primary)
        if (selected) Text("✓",color = pink,fontSize = if (compact) 15.sp else 18.sp)
    }
}

// Match PiliPlus VideoQuality.shortDesc for toolbar labels, keeping resolution prefixes for HDR and Dolby Vision.
internal fun qualityButtonLabel(input: Stream?, live: Boolean): String {
    if (input == null) return "画质"
    val quality = input.quality
    return when {
        live -> input.labels[quality] ?: liveQualityLabel(quality)
        quality == 125 || quality == 126 -> {
            val pixels = maxOf(input.width,input.height)
            (when { pixels >= 3800 -> "4K "; pixels >= 1900 -> "1080P "; else -> "" }) +
                if (quality == 125) "HDR" else "杜比"
        }
        quality == 112 -> "1080P+"
        quality == 116 -> "1080P60"
        quality == 74 -> "720P60"
        else -> qualityLabel(quality).takeIf { it != "默认" }
            ?: input.labels[quality]?.takeIf { it.isNotBlank() }
            ?: "默认"
    }
}

internal fun qualityIcon(input: Stream?, live: Boolean = false): Int {
    val quality = input?.quality ?: return R.drawable.ic_quality_hd
    if (live) return if (quality in 1..150) R.drawable.ic_quality_sd else R.drawable.ic_quality_hd
    return when (quality) {
        127 -> R.drawable.ic_quality_8k
        126 -> R.drawable.ic_quality_dv
        125, 129 -> R.drawable.ic_quality_hdr
        120 -> R.drawable.ic_quality_4k
        116 -> R.drawable.ic_quality_60p
        112 -> R.drawable.ic_quality_fhd_plus
        100 -> R.drawable.ic_quality_ai
        80 -> R.drawable.ic_quality_fhd
        74, 64 -> R.drawable.ic_quality_720
        32 -> R.drawable.ic_quality_480
        16 -> R.drawable.ic_quality_360
        6 -> R.drawable.ic_quality_240
        else -> R.drawable.ic_quality_hd
    }
}

@Composable
internal fun QualityMenu(input: Stream?, active: Boolean, live: Boolean, stackedInset: Dp?,
                         preferredAudio: AudioQuality, changeAudio: (AudioQuality) -> Unit, change: (Int) -> Unit) {
    var expanded by remember(input) { mutableStateOf(false) }
    val quality = input?.quality ?: 0
    Box {
        val resolution = qualityButtonLabel(input,live)
        val tip = if (live) "画质 · $resolution" else "画质与音质 · $resolution"
        Tool(qualityIcon(input,live),tip,active,expanded) { expanded = true }
        if (expanded && input != null) PlayerPopup {
            PlayerMenu(positionProvider = LocalPlayerMenuPosition.current ?: aboveBar(stackedInset),
                onDismissRequest = { expanded = false }) {
                Row(Modifier.heightIn(max = 332.dp).height(IntrinsicSize.Min)) {
                    QualityColumn("画质") {
                        input.options.sortedDescending().forEach { q ->
                            Choice(input.labels[q] ?: if (live) liveQualityLabel(q) else qualityLabel(q),q == quality,compact = true) {
                                expanded = false
                                if (q != quality) change(q)
                            }
                        }
                    }
                    if (!live) {
                        Spacer(Modifier.padding(horizontal = 6.dp,vertical = 8.dp).width(1.dp)
                            .fillMaxHeight().background(Color.White.copy(alpha = .16f)))
                        QualityColumn("音质") {
                            if (input.audioTracks.isNotEmpty()) {
                                val selected = input.audioSelection(preferredAudio)
                                input.audioOptions.forEach { q ->
                                    Choice(q.label,q == selected,compact = true) {
                                        expanded = false
                                        if (q != preferredAudio || q != selected) changeAudio(q)
                                    }
                                }
                            }
                            Text(input.audioStatus(preferredAudio,active),Modifier.padding(10.dp,8.dp),
                                color = secondary,fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QualityColumn(title: String, content: @Composable () -> Unit) {
    Column(Modifier.width(176.dp)) {
        Text(title,Modifier.padding(10.dp,6.dp),color = secondary,fontSize = 14.sp,fontWeight = FontWeight.Bold)
        Column(Modifier.verticalScroll(rememberScrollState())) { content() }
    }
}

@Composable
private fun aboveBar(stackedInset: Dp?) = rememberMenuPositionProvider(
    horizontalPlacement = if (stackedInset != null) HorizontalPlacement.alignStart(offset = stackedInset)
        else HorizontalPlacement.alignEnd(),
    verticalPlacement = VerticalPlacement.above(offset = (-12).dp)
)

@Composable
internal fun DepthModeSelector(opts: PlaybackOptions) {
    OptionGrid(DepthMode.entries.map { it.label },opts.depthMode.ordinal,3,"深度模式") {
        opts.depthMode = DepthMode.entries[it]
    }
}

@Composable
internal fun StereoButton(active: Boolean, stereo: Boolean, opened: Boolean, open: () -> Unit, change: (Boolean) -> Unit) {
    QuickToggleTool(R.drawable.ic_player_cube, "实时转 3D", stereo, opened, active, open = open, change = change)
}

@Composable
private fun QuickToggleTool(icon: Int, label: String, checked: Boolean, highlightOpen: Boolean = false,
                            active: Boolean = true, owner: Any? = null, open: () -> Unit, change: (Boolean) -> Unit) {
    var pending by remember(owner,active,checked) { mutableStateOf(false) }
    val currentOpen by rememberUpdatedState(open)
    val timeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
    // Keep the PICO button's native click handling for both hand and controller input.
    LaunchedEffect(owner,active,checked,pending) {
        if (pending) {
            delay(timeout)
            if (pending) {
                pending = false
                currentOpen()
            }
        }
    }
    Tool(icon,label,active,checked || highlightOpen,description = "双击快速切换") {
        if (pending) {
            pending = false
            change(!checked)
        } else pending = true
    }
}

@Composable
internal fun StereoPopup(active: Boolean, stereo: Boolean, opts: PlaybackOptions, portrait: Boolean,
                         dismiss: () -> Unit, change: (Boolean) -> Unit) {
    val position = LocalPlayerMenuPosition.current ?: rememberMenuPositionProvider(
        horizontalPlacement = HorizontalPlacement.center(offset = if (portrait) 0.dp else 72.dp),
        verticalPlacement = VerticalPlacement.above(offset = (-12).dp)
    )
    PlayerMenu(positionProvider = position,onDismissRequest = dismiss) {
        Column(Modifier.width(if (portrait) 256.dp else 272.dp).heightIn(max = 420.dp)
            .padding(start = 6.dp,end = 6.dp,bottom = 6.dp)) {
            Column(Modifier.weight(1f,fill = false).verticalScroll(rememberScrollState())) {
                Setting("实时转换",stereo,available = active,hint = STEREO_TEST_HINT,change = change)
                StereoControlRow("深度模式",compact = true) {
                    DepthModeSelector(opts)
                }
                Spacer(Modifier.height(6.dp))
                StereoControlRow("弹幕显示",compact = true) {
                    StereoDanmakuSelector(opts,compact = true)
                }
                Spacer(Modifier.height(4.dp))
                StereoSliders(opts.tuningState,opts,compact = true)
            }
            Spacer(Modifier.height(4.dp))
            val shape = RoundedCornerShape(20.dp)
            Box(Modifier.fillMaxWidth().height(40.dp).background(primary.copy(.09f),shape)
                .target(shape,opts::resetStereo),contentAlignment = Alignment.Center) {
                Text("重置为默认值",color = primary,fontSize = 15.sp)
            }
        }
    }
}
