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
import ink.tooru.bicobico.data.VideoCodec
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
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
import ink.tooru.bicobico.content.PlayerAction.*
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
private val LocalBarWindowDensity = staticCompositionLocalOf<Density?> { null }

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
internal fun PlayerSpatialPopup(popupPositionProvider: PopupPositionProvider, onDismissRequest: () -> Unit,
                               disableMaterialBackground: Boolean = false, content: @Composable () -> Unit) {
    SpatialPopup(popupPositionProvider = popupPositionProvider, onDismissRequest = onDismissRequest,
        defaultMinHeight = Dp.Unspecified, defaultMinWidth = Dp.Unspecified,
        disableMaterialBackground = disableMaterialBackground) {
        // Use the same app theme tint as the side panels over the system glass.
        if (disableMaterialBackground) PlayerMenuContent(content)
        else Box(Modifier.menuSurface()) { PlayerMenuContent(content) }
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
    // Sibling popup windows use unscaled window coordinates.
    val density = LocalBarWindowDensity.current ?: LocalDensity.current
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
internal fun Tool(icon: Int, label: String, enabled: Boolean = true, selected: Boolean = false,
                  description: String = "", iconSize: Dp? = null, buttonSize: Dp? = null,
                  containerColor: Color = Color.Transparent, click: () -> Unit) {
    ToolButton(label,enabled,barContentColor(icon,enabled,selected),click,description,buttonSize,containerColor) {
        val size = iconSize ?: if (LocalPlayerBar.current) 21.dp else 20.dp
        Icon(painterResource(icon), null, Modifier.size(size))
    }
}

@Composable
internal fun ToolButton(label: String, enabled: Boolean, contentColor: Color, click: () -> Unit,
                       description: String = "", buttonSize: Dp? = null,
                       containerColor: Color = Color.Transparent, content: @Composable () -> Unit) {
    IconButton(onClick = click, shape = CircleShape, enabled = enabled,
        modifier = Modifier.clip(CircleShape)
            .semantics { contentDescription = if (description.isEmpty()) label else "$label，$description" }
            .tooltip(text = label,description = description,direction = LocalToolTipDirection.current),
        size = IconButtonDefaults.iconButtonSize(buttonSize ?: if (LocalPlayerBar.current) ShortcutGrid.ICON_BUTTON.dp else LocalHomeScale.current.control(38.dp)),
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

internal class PanoramaControls(
    val packing: Packing, val automatic: Packing, val manual: Boolean,
    val select: (Packing?) -> Unit, val exit: () -> Unit
)

@Composable
internal fun PlayerTools(
    p: Playback?, active: Boolean, layout: PlayerSize, mode: ShortcutMode,
    controls: ShortcutLayout, sideHeight: Int,
    belowPicture: Boolean, bar: PlayerBarVisibility?, onBarSize: (IntSize) -> Unit,
    returnHome: (() -> Unit)?, settings: Boolean, focused: Boolean, locked: Boolean,
    unlock: () -> Unit, toggleFocus: () -> Unit, reconnect: () -> Unit,
    toggleSettings: () -> Unit, openShortcuts: () -> Unit, settingsContent: @Composable () -> Unit,
    subtitles: SubtitleState, navigation: PlayerNavigation?, opts: PlaybackOptions,
    input: Stream?, qualityReady: Boolean, changeAudio: (AudioQuality) -> Unit, changeQuality: (Int) -> Unit,
    videoTracks: List<Stream>, preferredCodec: VideoCodec?, changeCodec: (VideoCodec?) -> Unit,
    stereo: Boolean, changeStereo: (Boolean) -> Unit, formatSelected: Boolean,
    formatMenu: @Composable (() -> Unit) -> Unit, videoSpeed: VideoSpeed,
    panorama: PanoramaControls?, loading: Boolean
) {
    val live = mode.live
    val muted = p?.muted == true
    val speed = p?.speed ?: videoSpeed.current
    val hiddenDan = opts.danmakuMode(stereo) == StereoDanmaku.HIDE
    fun button(action: PlayerAction): ShortcutButton = when (action) {
        HOME -> ShortcutButton(action, click = returnHome)
        VOLUME -> ShortcutButton(action, icon = if (muted) R.drawable.ic_volume_slash else action.icon,
            enabled = active, selected = muted, doubleClick = { p?.toggleMute() })
        PREVIOUS -> ShortcutButton(action, enabled = navigation?.previous != null, click = navigation?.previous)
        NEXT -> ShortcutButton(action, enabled = navigation?.next != null, click = navigation?.next)
        BACK -> ShortcutButton(action, enabled = active, click = { p?.seek(p.position - 10000) })
        FORWARD -> ShortcutButton(action, enabled = active, click = { p?.seek(p.position + 10000) })
        QUALITY -> ShortcutButton(action, icon = qualityIcon(input,live), enabled = active && qualityReady && input != null,
            title = if (live) "画质" else action.title, detail = qualityButtonLabel(input,live))
        FORMAT -> ShortcutButton(action, enabled = active, selected = formatSelected,
            title = if (mode.panorama) "全景设置" else action.title)
        STEREO -> ShortcutButton(action, enabled = active, selected = stereo, doubleClick = { changeStereo(!stereo) })
        SPEED -> ShortcutButton(action, enabled = active, selected = speed != 1f,
            detail = speed.toString().removeSuffix(".0") + "×",
            doubleClick = { if (p != null) videoSpeed.select(p,videoSpeed.toggleTarget(speed)) })
        SUBTITLES -> ShortcutButton(action, selected = subtitles.enabled, doubleClick = { subtitles.toggle(!subtitles.enabled) })
        DANMAKU -> if (hiddenDan) ShortcutButton(action, detail = "转 3D 时已暂时关闭")
            else ShortcutButton(action, selected = opts.dan.value, doubleClick = { opts.dan.value = !opts.dan.value })
        FOCUS -> ShortcutButton(action, selected = focused, click = toggleFocus,
            title = if (focused) "退出聚焦模式" else action.title,
            icon = if (focused) R.drawable.ic_player_focus_exit else action.icon)
        SETTINGS -> ShortcutButton(action, selected = settings, click = toggleSettings)
        CUSTOMIZE -> ShortcutButton(action, click = openShortcuts)
        RECONNECT -> ShortcutButton(action, enabled = !loading, click = reconnect)
        PACKING -> ShortcutButton(action, enabled = active, icon = packingIcon(requireNotNull(panorama).packing),
            detail = panorama.packing.label)
        EXIT -> ShortcutButton(action, selected = true, click = requireNotNull(panorama).exit)
        MORE -> ShortcutButton(action)
    }

    val render = key(p,mode,focused,locked) {
        shortcutRenderer(controls,::button,focusSettings = focused && settings && !mode.panorama,
            closeSettings = toggleSettings) { action, dismiss ->
            when (action) {
                FORMAT -> formatMenu(dismiss)
                PACKING -> PackingPopup(requireNotNull(panorama),dismiss)
                QUALITY -> if (input != null) QualityPopup(input,active,live,opts.audioQuality,changeAudio,changeQuality,
                    videoTracks,preferredCodec,changeCodec,dismiss)
                VOLUME -> if (p != null) VolumePopup(p,dismiss)
                SPEED -> if (p != null) SpeedPopup(p,videoSpeed,dismiss)
                STEREO -> StereoPopup(active,stereo,opts,layout.windowWidth < 432,dismiss,changeStereo)
                DANMAKU -> PlayerSettingsPopup(272.dp,dismiss) { DanmakuSettings(opts,stereo,popup = true) }
                SUBTITLES -> {
                    DisposableEffect(subtitles) {
                        subtitles.expanded = true
                        onDispose { subtitles.expanded = false }
                    }
                    PlayerSettingsPopup(236.dp,dismiss) { SubtitleSettings(subtitles) }
                }
                SETTINGS -> PlayerSpatialPopup(playerPopupPosition(),dismiss) {
                    Box(Modifier.size(328.dp,388.dp)) {
                        CompositionLocalProvider(LocalPlayerBar provides false) { settingsContent() }
                    }
                }
                else -> Unit
            }
        }
    }
    CompositionLocalProvider(LocalPlayerBar provides true, LocalToolTipDirection provides TooltipDirection.Top) {
        val scale = if (locked) 1f else controls.scale
        val radius = PLAYER_BAR_RADIUS * scale
        PlayerBarWindow(belowPicture,layout,opts.playerBarTiltDegrees,bar,radius,faceViewer = mode.panorama) {
            val surface = Modifier.onSizeChanged(onBarSize).clip(RoundedCornerShape(radius)).observeBarActivity(bar)
            if (locked) {
                Row(surface.padding(horizontal = 12.dp,vertical = 7.dp)) {
                    Tool(R.drawable.ic_lock,"解锁播放控制",selected = true,click = unlock)
                }
            } else {
                val window = LocalDensity.current
                val scaled = remember(window,scale) { Density(window.density * scale,window.fontScale) }
                Box(surface.width(controls.width.dp)) {
                    CompositionLocalProvider(LocalBarWindowDensity provides window, LocalDensity provides scaled) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = if (controls.width < 350) 8.dp else 12.dp)
                            .padding(top = 7.dp,bottom = if (live) 7.dp else 0.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                            ShortcutRow(controls,render,mode.liveWindow) { PlayButton(p,active,loading) }
                            if (mode.panorama) ShortcutButtons(controls.grid,render)
                            if (!live) Timeline(p,width = 0,compact = true,modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
                        }
                    }
                }
            }
        }
        if (!locked && controls.sidePanelHeight > 0) {
            PlayerSideWindow(SubwindowPlacement.Right,opts.panelTilt,controls.sidePanelHeight,
                topOffset = sideHeight - controls.sidePanelHeight) {
                Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) {
                    ShortcutButtons(controls.grid,render)
                }
            }
        }
    }
}

@Composable
private fun PlayButton(p: Playback?, active: Boolean, loading: Boolean) {
    val playing = p?.playing == true
    if (loading) LoadingTool()
    else Tool(if (playing) R.drawable.ic_player_pause else R.drawable.ic_player_play,
        when { playing -> "暂停"; p?.ended == true -> "重播"; else -> "播放" },
        active, iconSize = 24.dp, buttonSize = 46.dp, containerColor = primary.copy(.10f)) { p?.toggle() }
}

internal fun packingIcon(packing: Packing) = when (packing) {
    Packing.MONO, Packing.YOUTUBE -> R.drawable.ic_packing_mono
    Packing.LR, Packing.HALF_LR, Packing.YOUTUBE_LR -> R.drawable.ic_packing_lr
    Packing.TB, Packing.HALF_TB -> R.drawable.ic_packing_tb
}

@Composable
private fun PackingPopup(panorama: PanoramaControls, dismiss: () -> Unit) {
    PlayerSettingsPopup(284.dp,dismiss) {
        Text(if (panorama.manual) "分眼方式 · 已记住" else "分眼方式 · 自动",color = secondary,fontSize = 14.sp)
        OptionGrid(panoramaPackings.map { it.label },panoramaPackings.indexOf(panorama.packing),3) { index ->
            dismiss()
            panorama.select(panoramaPackings[index])
        }
        if (panorama.manual) Box(Modifier.fillMaxWidth().height(40.dp).target(RoundedCornerShape(18.dp)) {
            dismiss()
            panorama.select(null)
        },contentAlignment = Alignment.Center) {
            Text("恢复自动 · ${panorama.automatic.label}",color = pink,fontSize = 14.sp)
        }
    }
}

@Composable
private fun PlayerBarWindow(belowPicture: Boolean, layout: PlayerSize, bottomTiltDegrees: Int = DEFAULT_PLAYER_BAR_TILT,
                            bar: PlayerBarVisibility?, radius: Dp, faceViewer: Boolean = false, content: @Composable () -> Unit) {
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
            cornerRadius = radius,
            enableMaterialBackground = visible) {
            PlayerPanelBackHandler()
            val view = LocalView.current
            if (!visible && view.rootView !== playerView.rootView) DisposableEffect(view) {
                val surface = view.rootSurfaceControl
                surface?.setTouchableRegion(android.graphics.Region())
                onDispose { surface?.setTouchableRegion(null) }
            }
            // Keep the system handle in place without placing hidden controls.
            val panel = if (visible) Modifier.playerBarGlass(RoundedCornerShape(radius)) else Modifier.layout { measurable, constraints ->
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
            contentPadding = PaddingValues(0.dp), itemGap = 0.dp)) {
            PlayerPanelBackHandler()
            Box(Modifier.playerBarGlass(RoundedCornerShape(radius))) { content() }
        }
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
private fun SpeedPopup(p: Playback, videoSpeed: VideoSpeed, dismiss: () -> Unit) {
    val speeds = listOf(.5f,.75f,1f,1.25f,1.5f,1.75f,2f,3f)
    PlayerSettingsPopup(264.dp,dismiss) {
        Text("播放倍速",color = secondary,fontSize = 15.sp)
        OptionGrid(speeds.map { it.toString().removeSuffix(".0") + "×" },speeds.indexOf(p.speed),4) { index ->
            dismiss()
            videoSpeed.select(p,speeds[index])
        }
    }
}

@Composable
internal fun playerPopupPosition() = LocalPlayerMenuPosition.current ?: rememberSpatialPopupPositionProvider(
    horizontalPlacement = HorizontalPlacement.center(),
    verticalPlacement = VerticalPlacement.above(offset = (-18).dp))

@Composable
private fun PlayerSettingsPopup(width: Dp, dismiss: () -> Unit, content: @Composable () -> Unit) {
    PlayerSpatialPopup(playerPopupPosition(),dismiss) {
        Column(Modifier.width(width).heightIn(max = 320.dp)
            .verticalScroll(rememberScrollState()).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun VolumePopup(p: Playback, dismiss: () -> Unit) {
    PlayerSpatialPopup(playerPopupPosition(),dismiss,disableMaterialBackground = true) {
        val level = if (p.muted) 0f else p.volume
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val maximum = AudioMode.MAX_VOLUME
            SliderReading("音量","${(level*100).roundToInt()}%",level,1f,"100%",Modifier.width(56.dp),true,p::adjustVolume)
            VerticalControl(level/maximum,"音量控制",180.dp,default = 1f/maximum) { p.adjustVolume(it*maximum) }
        }
    }
}

@Composable
internal fun VerticalControl(level: Float,label: String,height: Dp,width: Dp=52.dp,default: Float,change: (Float)->Unit) {
    val snap = remember(default,height,width) { DefaultSnap(default,(height-width).value,1f) }
    val display by animateFloatAsState(level,tween(if (level == default) 130 else 0),label = "恢复默认值")
    val track = if (primary.red > .5f) Color.DarkGray else Color(0xFFC1BFBF) // design-style: fixed-figma-color PICO system player reference 4, volume track
    // Give the native slider horizontal constraints. Its outer slot and pointer transform are vertical.
    Slider(value = display,onValueChange = { change(snap.apply(it)) },
        modifier = Modifier.size(width,height).clip(CircleShape)
            .drawWithContent {
                drawContent()
                val y = size.width/2 + (size.height-size.width)*(1f-default)
                if (kotlin.math.abs(display-default)*(size.height-size.width) > size.width/2-7.dp.toPx()) {
                    drawLine(Color.White,Offset(center.x-6.dp.toPx(),y),Offset(center.x+6.dp.toPx(),y),2.dp.toPx())
                }
            }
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
private fun QualityPopup(input: Stream, active: Boolean, live: Boolean, preferredAudio: AudioQuality,
                         changeAudio: (AudioQuality) -> Unit, change: (Int) -> Unit,
                         videoTracks: List<Stream>, preferredCodec: VideoCodec?,
                         changeCodec: (VideoCodec?) -> Unit, dismiss: () -> Unit) {
    val quality = input.quality
    PlayerMenu(positionProvider = playerPopupPosition(),onDismissRequest = dismiss) {
        Row(Modifier.heightIn(max = 332.dp).height(IntrinsicSize.Min)) {
            QualityColumn("画质") {
                input.options.sortedDescending().forEach { q ->
                    Choice(input.labels[q] ?: if (live) liveQualityLabel(q) else qualityLabel(q),q == quality,compact = true) {
                        dismiss()
                        if (q != quality) change(q)
                    }
                }
            }
            if (!live) {
                val codecs = videoTracks.filter { it.quality == quality }.mapNotNull { VideoCodec.fromId(it.codecId) }
                if (input.audio != null && codecs.isNotEmpty()) {
                    QualityDivider()
                    QualityColumn("解码器",132) {
                        Choice("自动",preferredCodec == null,compact = true) {
                            dismiss()
                            if (preferredCodec != null) changeCodec(null)
                        }
                        codecs.forEach { codec ->
                            Choice(codec.label,codec == preferredCodec,compact = true) {
                                dismiss()
                                if (codec != preferredCodec || codec.id != input.codecId) changeCodec(codec)
                            }
                        }
                        val current = VideoCodec.fromId(input.codecId)
                        if (current != null) {
                            Text("当前 · ${current.label}",Modifier.padding(10.dp,8.dp),color = secondary,fontSize = 13.sp)
                        }
                        if (preferredCodec != null && preferredCodec !in codecs) {
                            Text("${preferredCodec.label} 此档不可用",Modifier.padding(horizontal = 10.dp),
                                color = secondary,fontSize = 13.sp)
                        }
                    }
                }
                QualityDivider()
                QualityColumn("音质") {
                    if (input.audioTracks.isNotEmpty()) {
                        val selected = input.audioSelection(preferredAudio)
                        input.audioOptions.forEach { q ->
                            Choice(q.label,q == selected,compact = true) {
                                dismiss()
                                if (q != preferredAudio || q != selected) changeAudio(q)
                            }
                        }
                    }
                    Text(input.audioStatus(active),Modifier.padding(10.dp,8.dp),
                        color = secondary,fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun QualityDivider() {
    Spacer(Modifier.padding(horizontal = 6.dp,vertical = 8.dp).width(1.dp)
        .fillMaxHeight().background(Color.White.copy(alpha = .16f)))
}

@Composable
private fun QualityColumn(title: String, width: Int = 176, content: @Composable () -> Unit) {
    Column(Modifier.width(width.dp)) {
        Text(title,Modifier.padding(10.dp,6.dp),color = secondary,fontSize = 14.sp,fontWeight = FontWeight.Bold)
        Column(Modifier.verticalScroll(rememberScrollState())) { content() }
    }
}

@Composable
internal fun DepthModeSelector(opts: PlaybackOptions) {
    OptionGrid(DepthMode.entries.map { it.label },opts.depthMode.ordinal,3,"深度模式") {
        opts.depthMode = DepthMode.entries[it]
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
