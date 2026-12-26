package ink.tooru.bicobico.content

import ink.tooru.bicobico.player.DepthMode

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.*
import androidx.compose.ui.semantics.*
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.input.pointer.interactionKindExtra
import com.pico.spatial.ui.platform.HandControllerHapticType
import com.pico.spatial.ui.platform.HandController
import com.pico.spatial.ui.platform.LocalHandControllerHaptic
import com.pico.spatial.ui.platform.toHandController
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import ink.tooru.bicobico.data.*
import ink.tooru.bicobico.player.StereoTuning
import ink.tooru.bicobico.player.stereoDisparity
import ink.tooru.bicobico.player.Playback
import ink.tooru.bicobico.player.PlayerSize
import ink.tooru.bicobico.player.AudioMode
import ink.tooru.bicobico.data.AudioQuality
import ink.tooru.bicobico.player.AudioBalance
import ink.tooru.bicobico.player.Cinema
import ink.tooru.bicobico.player.SkipPolicy
import ink.tooru.bicobico.player.SkipMode
import ink.tooru.bicobico.player.TimelineOptions
import ink.tooru.bicobico.player.TopBarMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import ink.tooru.bicobico.data.consume
import okhttp3.Request
import org.json.JSONObject
import kotlin.math.abs

internal object DanmakuDefaults {
    const val SPATIAL = true
    const val OPACITY = .8f
    const val FONT = 21f
    const val LINES = 6
    const val DURATION = 7500
}

internal enum class StereoDanmaku(val label: String, val hint: String? = null) {
    KEEP("不做处理"),
    DIM("降低透明度","转 3D 时，弹幕不透明度临时减半。"),
    HIDE("关闭弹幕","转 3D 时暂时关闭弹幕，退出后恢复原设置。");

    companion object {
        fun restore(value: String?) = entries.find { it.name == value } ?: KEEP
    }
}

internal enum class DanmakuColor(val label: String, val argb: Long) {
    WHITE("白色",0xFFFFFFFF), BLACK("黑色",0xFF000000), RED("红色",0xFFFF5252),
    PINK("粉色",0xFFFF85B6), GOLD("金色",0xFFFFD54F), GREEN("绿色",0xFF69ED9A),
    BLUE("蓝色",0xFF70CFFF), PURPLE("紫色",0xFFC2A0FF);

    companion object {
        fun restore(name: String?, fallback: DanmakuColor) = entries.find { it.name == name } ?: fallback
    }
}

internal data class DanmakuStyle(
    val spacing: Int = 4,
    val fill: DanmakuColor = DanmakuColor.WHITE,
    val outline: DanmakuColor = DanmakuColor.PINK,
    val strokeHalfDp: Int = 1
) {
    val strokeDp get() = strokeHalfDp / 2f
    companion object {
        val spacingRange = 0..24
        val strokeRange = 0..8
        fun read(prefs: android.content.SharedPreferences): DanmakuStyle {
            val defaults = DanmakuStyle()
            return DanmakuStyle(
                prefs.getInt("danSpacing",defaults.spacing).coerceIn(spacingRange),
                DanmakuColor.restore(prefs.getString("danFill",null),defaults.fill),
                DanmakuColor.restore(prefs.getString("danOutline",null),defaults.outline),
                prefs.getInt("danStrokeHalfDp",defaults.strokeHalfDp).coerceIn(strokeRange))
        }
    }
}

internal class PlaybackOptions(private val prefs: android.content.SharedPreferences) {
    var gestures by mutableStateOf(GestureSettings.read(prefs))
        private set

    // The earlier wheel-only tip did not ask the viewer to choose a mode.
    private var gestureModeChosen by mutableStateOf(prefs.getBoolean("gestureModeChosen",false))
    val guidePage get() = when {
        !gestureModeChosen -> GestureGuidePage.CHOOSE
        gestures.mode == GestureMode.TRADITIONAL -> GestureGuidePage.SETTINGS
        else -> GestureGuidePage.PRACTICE
    }

    fun chooseGestureMode(mode: GestureMode) {
        gestures = gestures.copy(mode = mode)
        gestureModeChosen = true
        prefs.edit().putString("gestureMode",mode.name).putBoolean("gestureModeChosen",true).apply()
    }

    fun changeGestures(next: GestureSettings) {
        gestures = next
        prefs.edit().putString("gestureMode",next.mode.name)
            .putString("wheelDelay",next.delay.name)
            .putString("wheelDistance",next.distance.name).apply()
    }

    var autoHideControls by mutableStateOf(prefs.getBoolean("autoHideControls",false))
        private set
    fun changeAutoHideControls(enabled: Boolean) {
        autoHideControls = enabled
        prefs.edit().putBoolean("autoHideControls",enabled).apply()
    }
    var matchPictureHeight by mutableStateOf(prefs.getBoolean("sidePanelsMatchPictureHeight",PlayerSize.DEFAULT_MATCH_PICTURE))
        private set
    fun changeSidePanelHeight(matchPicture: Boolean = PlayerSize.DEFAULT_MATCH_PICTURE) {
        matchPictureHeight = matchPicture
        prefs.edit().putBoolean("sidePanelsMatchPictureHeight",matchPicture).apply()
    }
    var convert by mutableStateOf(prefs.getBoolean("stereo",false))
    var audioMode by mutableStateOf(AudioMode.restore(
        prefs.getString("audioMode",null), prefs.getBoolean("spatialAudio",true)))
    var pauseOnInput by mutableStateOf(prefs.getBoolean("pauseOnInput",true))
    var quickSpeed by mutableFloatStateOf(prefs.getFloat("quickSpeed",prefs.getFloat("normalSpeed",1f))
        .takeUnless { it == 1f } ?: 2f)
    val dan = mutableStateOf(prefs.getBoolean("dan",true))
    val alpha = mutableFloatStateOf(prefs.getFloat("alpha",DanmakuDefaults.OPACITY))
    val font = mutableFloatStateOf(prefs.getFloat("size",DanmakuDefaults.FONT))
    val lines = mutableIntStateOf(prefs.getInt("rows",DanmakuDefaults.LINES))
    var audioQuality by mutableStateOf(AudioQuality.entries.firstOrNull {
        it.name == prefs.getString("audioQuality",null) } ?: AudioQuality.AUTO)
    var cinema by mutableStateOf(Cinema().run { copy(
        enabled = prefs.getBoolean("cinemaEnabled",enabled),
        width = prefs.getFloat("cinemaWidth",width),
        surround = prefs.getFloat("cinemaSurround",surround),
        dialogue = prefs.getFloat("cinemaDialogue",dialogue),
        room = prefs.getFloat("cinemaRoom",room),
        rear = prefs.getFloat("cinemaRear",rear),
        height = prefs.getFloat("cinemaHeight",height),
        bass = prefs.getBoolean("cinemaBass",bass),
        contrast = prefs.getBoolean("cinemaContrast",contrast),
        compensate = prefs.getBoolean("cinemaCompensate",compensate)) })
    var balance by mutableStateOf(AudioBalance.entries.firstOrNull {
        it.name == prefs.getString("audioBalance",null) } ?: AudioBalance.DYNAMIC)
    val volume = mutableFloatStateOf(prefs.getFloat("volume",1f).coerceIn(0f,2f))
    val muted = mutableStateOf(prefs.getBoolean("muted",false))
    var brightness by mutableFloatStateOf(prefs.getFloat("brightness",1f))
    var holdSpeed by mutableFloatStateOf(prefs.getFloat("holdSpeed",2f))
    val tuningState = mutableStateOf(StereoTuning(
        prefs.getFloat("stereoDisparity",stereoDisparity(prefs.getFloat("depthAmount",.25f),false)),
        prefs.getFloat("stereoDepth",1f),prefs.getFloat("stereoPop",0f)))
    var tuning by tuningState
    var depthMode by mutableStateOf(DepthMode.restore(
        prefs.getBoolean("depthPerformance",true), prefs.getBoolean("depthDetail",false)))
    var stereoDanmaku by mutableStateOf(StereoDanmaku.restore(prefs.getString("stereoDanmaku",null)))

    // Use the current conversion state, since the saved preference can survive a 2D fallback.
    fun danmakuMode(stereo: Boolean) = if (stereo) stereoDanmaku else StereoDanmaku.KEEP

    fun danmakuOpacity(stereo: Boolean): Float {
        if (!dan.value) return 0f
        return when (danmakuMode(stereo)) {
            StereoDanmaku.KEEP -> alpha.floatValue
            StereoDanmaku.DIM -> alpha.floatValue * .5f
            StereoDanmaku.HIDE -> 0f
        }
    }

    var flip by mutableStateOf(prefs.getBoolean("flipEyes",false))
    var edgeBlur by mutableFloatStateOf(prefs.getFloat("edgeBlur",if (prefs.getBoolean("soft",true)) .5f else 0f))
    var edgeFeather by mutableFloatStateOf(prefs.getFloat("edgeFeather",if (edgeBlur == 0f) 0f else .5f))
    var danStyle by mutableStateOf(DanmakuStyle.read(prefs))
    var spatialDan by mutableStateOf(prefs.getBoolean("spatialDan",DanmakuDefaults.SPATIAL))
    var danDuration by mutableIntStateOf(prefs.getInt("danDuration",DanmakuDefaults.DURATION))
    var tiltEnabled by mutableStateOf(prefs.getBoolean("panelTiltEnabled",DEFAULT_PANEL_TILT_ENABLED))
    var tiltDegrees by mutableIntStateOf(prefs.getInt("panelTiltDegrees",DEFAULT_PANEL_TILT).coerceIn(panelTiltRange))
    val panelTilt get() = if (tiltEnabled) tiltDegrees else 0
    var playerBarTiltDegrees by mutableIntStateOf(
        restorePlayerBarTilt(prefs.getInt("playerBarTiltDegrees",DEFAULT_PLAYER_BAR_TILT))
    )
    var autoNext by mutableStateOf(prefs.getBoolean("autoNext",false))
    private fun readPolicy(key: String, defaults: SkipPolicy): SkipPolicy {
        // Older builds wrote Auto=true even if the user never picked a mode.
        val saved = prefs.getString(key+"Mode",null)
        val mode = SkipMode.entries.find { it.name == saved }
            ?: if (prefs.getBoolean(key+"Auto",true)) defaults.mode else SkipMode.REMIND
        return SkipPolicy(prefs.getBoolean(key,defaults.enabled),mode,
            prefs.getBoolean(key+"Early",true),prefs.getInt(key+"Seconds",5).coerceIn(1,15))
    }

    var communitySources by mutableStateOf(decodeSources(prefs.getString("communitySources",null),
        upgrade = prefs.getInt("communitySourcesVersion",1) < 2))
        private set

    fun changeCommunitySources(sources: List<CommunitySource>) {
        communitySources = sources
        prefs.edit().putString("communitySources",encodeSources(sources)).putInt("communitySourcesVersion",2).apply()
    }

    var showTopLabels by mutableStateOf(prefs.getBoolean("showTopLabels",true))
        private set
    fun changeTopLabels(visible: Boolean) {
        showTopLabels = visible
        prefs.edit().putBoolean("showTopLabels", visible).apply()
    }
    var timeline by mutableStateOf(TimelineOptions(
        chapters = prefs.getBoolean("videoChapters",true),
        top = TopBarMode.restore(prefs.getString("topBar",null)),
        official = readPolicy("skipOfficial",TimelineOptions().official),
        community = readPolicy("skipCommunity",TimelineOptions().community),
        preferCommunity = prefs.getBoolean("preferCommunity",false),
        categories = TimelineOptions().categories.filterTo(mutableSetOf()) {
            prefs.getBoolean("skipCategory."+it.category,true)
        }
    ))

    private fun android.content.SharedPreferences.Editor.policy(key: String, value: SkipPolicy) =
        putBoolean(key,value.enabled).putString(key+"Mode",value.mode.name)
            .putBoolean(key+"Early",value.early).putInt(key+"Seconds",value.seconds)

    fun resetStereo() {
        tuning = StereoTuning()
        flip = false
        edgeBlur = .5f
        edgeFeather = .5f
        depthMode = DepthMode.PERFORMANCE
        stereoDanmaku = StereoDanmaku.KEEP
    }

    fun save() {
        prefs.edit().putBoolean("stereo",convert).putBoolean("pauseOnInput",pauseOnInput)
            .putBoolean("videoChapters",timeline.chapters).putString("topBar",timeline.top.name)
            .policy("skipOfficial",timeline.official).policy("skipCommunity",timeline.community)
            .putBoolean("preferCommunity",timeline.preferCommunity)
            .apply {
                TimelineOptions().categories.forEach { putBoolean("skipCategory."+it.category,it in timeline.categories) }
            }
            .putString("audioQuality",audioQuality.name).putString("audioBalance",balance.name)
            .putBoolean("cinemaEnabled",cinema.enabled).putFloat("cinemaWidth",cinema.width)
            .putFloat("cinemaSurround",cinema.surround).putFloat("cinemaDialogue",cinema.dialogue)
            .putFloat("cinemaRoom",cinema.room).putBoolean("cinemaBass",cinema.bass)
            .putFloat("cinemaRear",cinema.rear).putFloat("cinemaHeight",cinema.height)
            .putBoolean("cinemaContrast",cinema.contrast)
            .putBoolean("cinemaCompensate",cinema.compensate)
            .putString("audioMode",audioMode.name).remove("spatialAudio")
            .putFloat("quickSpeed",quickSpeed).remove("normalSpeed").putBoolean("dan",dan.value).putFloat("alpha",alpha.floatValue)
            .putFloat("size",font.floatValue).putInt("rows",lines.intValue)
            .putFloat("volume",volume.floatValue).putBoolean("muted",muted.value)
            .putFloat("brightness",brightness).putFloat("holdSpeed",holdSpeed)
            .putFloat("stereoDisparity",tuning.disparity).putFloat("stereoDepth",tuning.depth)
            .putFloat("stereoPop",tuning.pop).putBoolean("flipEyes",flip).putFloat("edgeBlur",edgeBlur)
            .putFloat("edgeFeather",edgeFeather)
            .putBoolean("depthPerformance",depthMode != DepthMode.BALANCED)
            .putBoolean("depthDetail",depthMode == DepthMode.DETAIL)
            .putString("stereoDanmaku",stereoDanmaku.name)
            .remove("stereoMode")
            .putBoolean("panelTiltEnabled",tiltEnabled).putInt("panelTiltDegrees",tiltDegrees)
            .putInt("playerBarTiltDegrees",playerBarTiltDegrees)
            .putInt("danSpacing",danStyle.spacing).putInt("danStrokeHalfDp",danStyle.strokeHalfDp)
            .putString("danFill",danStyle.fill.name).putString("danOutline",danStyle.outline.name)
            .putBoolean("spatialDan",spatialDan).putInt("danDuration",danDuration).putBoolean("autoNext",autoNext).apply()
    }
}

// One pointer sequence owns exactly one action through release or cancellation.
internal fun usesWheelHaptics(controller: HandController) =
    controller == HandController.Left || controller == HandController.Right

internal enum class VideoGesture {
    PENDING, ACCELERATE, SEEK, LEVEL;

    fun hold() = if (this == PENDING) ACCELERATE else this
    fun move(dx: Float, dy: Float, slop: Float): VideoGesture = when {
        // Allow one slop of pinch drift on both axes before committing to a drag.
        this != PENDING || dx*dx + dy*dy <= 2f*slop*slop -> this
        abs(dx) >= abs(dy) -> SEEK
        else -> LEVEL
    }
}

internal fun seekTarget(start: Long, fraction: Float, duration: Long): Long =
    (start + fraction.coerceIn(-1f,1f).times(minOf(duration,180000L)).toLong()).coerceIn(0,duration.coerceAtLeast(0))

// A hover pointer from an Augment can accompany the new press on the video.
internal fun canvasDown(changes: List<PointerInputChange>): PointerInputChange? =
    changes.singleOrNull { it.pressed }?.takeUnless { it.previousPressed || it.isConsumed }

internal fun hoverOnly(changes: List<PointerInputChange>) =
    changes.none { it.pressed || it.previousPressed }

internal suspend fun AwaitPointerEventScope.awaitCanvasDown(practicing: Boolean): PointerInputChange {
    // In practice the only interactive controls are outside this subtree. Capture
    // the initial pinch before SpatialView can consume it. Normally let links go first.
    val pass = if (practicing) PointerEventPass.Initial else PointerEventPass.Main
    while (true) {
        val event = awaitPointerEvent(pass)
        val down = canvasDown(event.changes) ?: continue
        if (down.type != PointerType.Mouse || !event.buttons.isSecondaryPressed) return down
    }
}

internal const val DOUBLE_TAP_MS = 380L
internal fun isDoubleTap(elapsedMs: Long, distance: Float, slop: Float) =
    elapsedMs in 30L..DOUBLE_TAP_MS && distance < slop * 6

internal fun previewIndex(points: org.json.JSONArray, ms: Long): Int {
    val first = if (points.length() > 1 && points.optLong(1) == 0L) 1 else 0
    var lo = first
    var hi = points.length()
    while (lo + 1 < hi) {
        val mid = (lo + hi) / 2
        if (points.optLong(mid) * 1000L <= ms) lo = mid else hi = mid
    }
    return lo - first
}

private class Shots(info: JSONObject,private val referer: String) {
    private val grid = ShotGrid(info)
    private var cached = -1
    private var page: Bitmap? = null
    suspend fun frame(ms: Long): Bitmap? {
        val points = grid.times ?: return null
        if (points.length() == 0) return null
        val idx = previewIndex(points,ms)
        val sheet = idx/grid.capacity
        if (sheet != cached) {
            val url = grid.url(sheet) ?: return null
            val request = Request.Builder().url(url).header("Referer",referer).header("User-Agent",Bili.WEB_UA).build()
            page = Bili.assets.newCall(request).consume { response ->
                if (!response.isSuccessful) null else BitmapFactory.decodeStream(response.body?.byteStream())
            } ?: return null
            cached = sheet
        }
        val img = page ?: return null
        val width = img.width / grid.columns
        val height = img.height / grid.rows
        return Bitmap.createBitmap(img,(idx%grid.columns)*width,(idx/grid.columns%grid.rows)*height,width,height)
    }
}

internal class BulletLinks {
    var canvas: LayoutCoordinates? = null
    val labels = mutableMapOf<Any, Pair<LayoutCoordinates, Long>>()

    fun hit(point: androidx.compose.ui.geometry.Offset, padding: Float): Long? {
        val root = canvas?.takeIf { it.isAttached } ?: return null
        var closest = Float.POSITIVE_INFINITY
        var result: Long? = null
        for ((label, millis) in labels.values) {
            if (!label.isAttached) continue
            val rect = root.localBoundingBoxOf(label, clipBounds = false)
            if (rect.right <= 0 || rect.left >= root.size.width || rect.isEmpty) continue
            val distance = bulletHitDistance(rect, point, padding)
            if (distance < closest) {
                closest = distance
                result = millis
            }
        }
        return result
    }
}

internal fun bulletHitDistance(rect: androidx.compose.ui.geometry.Rect, point: androidx.compose.ui.geometry.Offset,
                               padding: Float): Float {
    val dx = maxOf(rect.left - point.x, point.x - rect.right, 0f)
    val dy = maxOf(rect.top - point.y, point.y - rect.bottom, 0f)
    return if (dx <= padding && dy <= padding) dx * dx + dy * dy else Float.POSITIVE_INFINITY
}

private fun SemanticsPropertyReceiver.videoActions(p: Playback,bar: PlayerBarVisibility?) {
    if (bar == null) {
        onClick("播放或暂停") { p.toggle(); true }
    } else {
        onClick(if (bar.visible) "隐藏播放控制栏" else "显示播放控制栏") { bar.toggle(); true }
        customActions = listOf(CustomAccessibilityAction("播放或暂停") { bar.activity(); p.toggle(); true })
    }
}

@Composable
internal fun PlaybackGestures(p: Playback,clip: Clip,options: PlaybackOptions,locked: Boolean,bar: PlayerBarVisibility?,
                              chapters: List<VideoMark>,guide: WheelGuide?,bullets: @Composable (BulletLinks?) -> Unit,content: @Composable () -> Unit) {
    val settings = options.gestures
    val wheelMode = settings.mode == GestureMode.WHEEL
    val panorama = p.format.vr && (!wheelMode || p.immersive)
    val account = LocalAccount.current
    var feedback by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<Long?>(null) }
    var holding by remember { mutableStateOf(false) }
    var wheelCenter by remember { mutableStateOf<Offset?>(null) }
    var wheelDelta by remember { mutableStateOf(Offset.Zero) }
    var selectedSpeed by remember { mutableStateOf<SpeedStop?>(null) }
    val haptics = LocalHandControllerHaptic.current
    val sounds = rememberWheelSound(wheelMode && !locked && !panorama)
    var adjusting by remember { mutableStateOf(false) }
    var shots by remember(clip.cid) { mutableStateOf<Shots?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(preview != null) { if (preview != null) android.util.Log.i("BiCoBiCo","Seek preview frame ready") }
    LaunchedEffect(clip.cid,panorama) {
        if (panorama || shots != null || clip.live || clip.cid <= 0 || clip.bvid.isBlank()) return@LaunchedEffect
        try {
            val data = account.read("/x/player/videoshot?bvid=${clip.bvid}&cid=${clip.cid}&index=1")
            if ((data.optJSONArray("image")?.length() ?: 0) > 0) shots = Shots(data,"https://www.bilibili.com/video/${clip.bvid}")
        } catch (e: Exception) { e.readable() }
    }
    LaunchedEffect(shots) {
        preview = null
        val source = shots ?: return@LaunchedEffect
        snapshotFlow { target?.div(500L) }.distinctUntilChanged().conflate().collect { tick ->
            try {
                val frame = if (tick == null) null else withContext(Dispatchers.IO) { source.frame(tick*500) }
                preview = frame.takeIf { target != null }
            } catch (e: Exception) { e.readable(); preview = null }
        }
    }
    LaunchedEffect(feedback,holding,adjusting,target != null) {
        if (feedback.isNotEmpty() && !holding && !adjusting && target == null) { delay(950); feedback = "" }
    }
    fun adjust(left: Boolean, value: Float) {
        if (left) {
            options.brightness = value.coerceIn(.12f,1f)
            feedback = "亮度  ${(options.brightness*100).toInt()}%"
        } else {
            p.adjustVolume(value)
            feedback = "音量  ${(p.volume*100).toInt()}%"
        }
    }
    val links = remember(p) { BulletLinks() }
    // Keep the recognizer above both hit targets. PICO can dispatch directly to SpatialView.
    val gestures = if (panorama) Modifier else Modifier
        .onGloballyPositioned { links.canvas = it }
        .semantics {
            contentDescription = "视频画面"
            role = Role.Button
            if (!locked) videoActions(p,bar)
        }
        .pointerInput(p,locked,wheelMode) {
            if (locked || wheelMode) return@pointerInput
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type == PointerEventType.Scroll) event.changes.forEach { change ->
                        val left = change.position.x < size.width/2
                        adjust(left,(if (left) options.brightness else p.volume)-change.scrollDelta.y.coerceIn(-1f,1f)*.05f)
                        change.consume()
                    }
                }
            }
        }
        .pointerInput(p,locked,bar,settings,clip.key,haptics,sounds,guide) {
            if (locked) return@pointerInput
            var lastTap = -1000L
            var lastPoint = androidx.compose.ui.geometry.Offset.Zero
            awaitEachGesture {
                val down = awaitCanvasDown(guide != null)
                // Capture before the label scrolls away. A drag or hold still takes precedence.
                val link = links.hit(down.position, 6.dp.toPx())
                down.consume()
                val slop = maxOf(viewConfiguration.touchSlop,10.dp.toPx())
                android.util.Log.d("BiCoBiCo","Video press input=${down.type}")
                val old = p.speed
                var initial = p.position
                val left = down.position.x < size.width/2
                val base = if (left) options.brightness else p.volume
                val wheel = if (wheelMode) {
                    val controller = down.interactionKindExtra.toHandController()
                    WheelPress(maxOf(slop,12.dp.toPx()),settings.distance.dp.dp.toPx(),p.live,density) { cue ->
                        android.util.Log.i("WheelSound","cue=$cue controller=$controller")
                        if (usesWheelHaptics(controller)) {
                            val type = if (cue == WheelCue.STEP) HandControllerHapticType.Step else HandControllerHapticType.Press
                            haptics.feedback(type,controller)
                        } else {
                            sounds(cue)
                        }
                    }
                } else null
                val holdMs = if (wheelMode) settings.delay.millis else 460L
                var released = false
                var level = 0f
                var previousDrag = Offset.Zero
                var gesture = VideoGesture.PENDING
                val press = scope.launch {
                    delay(holdMs)
                    if (wheel != null) {
                        wheel.hold()
                        if (wheel.open) {
                            lastTap = -1000L
                            feedback = ""
                            wheelDelta = Offset.Zero
                            wheelCenter = down.position
                            guide?.opened(down.position.y >= size.height / 2f)
                        }
                        return@launch
                    }
                    if (gesture == VideoGesture.PENDING && p.live) {
                        feedback = "直播暂不支持快进"
                    } else if (gesture == VideoGesture.PENDING && (p.playing || p.playRequested)) {
                        // A drag or release cancels this wait even during buffering.
                        snapshotFlow { p.playing }.first { it }
                        if (gesture != VideoGesture.PENDING || p.locked) return@launch
                        gesture = gesture.hold()
                        lastTap = -1000L
                        holding = true
                        p.changeSpeed(maxOf(old,options.holdSpeed))
                        feedback = "快进  ${p.speed}×"
                        android.util.Log.i("BiCoBiCo","Gesture hold ${p.speed}")
                    }
                }
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (hoverOnly(event.changes)) continue
                        val step = event.changes.firstOrNull { it.id == down.id && (it.pressed || it.previousPressed) } ?: break
                        if (event.changes.any { it.id != down.id && it.pressed }) {
                            android.util.Log.d("BiCoBiCo","Video gesture cancelled: multiple pointers")
                            break
                        }
                        val delta = step.position - down.position
                        if (!step.pressed) {
                            released = true
                            if ((gesture == VideoGesture.SEEK || wheel?.action == WheelAction.SEEK) && target != null) {
                                p.seek(requireNotNull(target),origin = initial,gestureMs = step.uptimeMillis - down.uptimeMillis)
                                android.util.Log.i("BiCoBiCo","Gesture seek committed")
                            } else if (gesture == VideoGesture.LEVEL) {
                                android.util.Log.i("BiCoBiCo",if (left) "Gesture brightness ${options.brightness}" else "Gesture volume ${p.volume}")
                            } else if (guide == null && gesture == VideoGesture.PENDING && step.uptimeMillis - down.uptimeMillis < holdMs &&
                                (wheel == null || (!wheel.open && !wheel.cancelled && delta.getDistance() <= slop))) {
                                if (link != null && link <= p.duration && delta.getDistance() <= slop) {
                                    lastTap = -1000L
                                    android.util.Log.i("BiCoBiCo","Bullet time seek")
                                    p.seek(link,origin = initial,gestureMs = step.uptimeMillis - down.uptimeMillis)
                                } else if (isDoubleTap(step.uptimeMillis-lastTap,
                                        (step.position-lastPoint).getDistance(),slop)) {
                                    feedback = if (p.playing) "暂停" else "播放"
                                    p.toggle()
                                    lastTap = -1000L
                                    android.util.Log.i("BiCoBiCo","Gesture double tap")
                                } else {
                                    lastTap = step.uptimeMillis
                                    lastPoint = step.position
                                    if (gesture.move(delta.x,delta.y,slop) == VideoGesture.PENDING) bar?.canvasTap()
                                }
                            }
                            step.consume()
                            break
                        }
                        if (wheel != null) {
                            step.consume()
                            if (!delta.isFinite) continue
                            val prior = wheel.action
                            val drag = wheel.move(delta)
                            if (wheel.cancelled) {
                                press.cancel()
                                lastTap = -1000L
                            }
                            if (!wheel.open) continue
                            val action = wheel.action
                            if (action == null) {
                                wheelDelta = drag
                                continue
                            }
                            if (prior == null) {
                                guide?.locked(action)
                                adjusting = true
                                if (action != WheelAction.SPEED) wheelCenter = null
                                initial = p.position
                                level = if (action == WheelAction.BRIGHTNESS) options.brightness
                                    else if (p.muted) 0f else p.volume
                            } else if (drag == previousDrag) continue
                            previousDrag = drag
                            when (action) {
                                WheelAction.BRIGHTNESS, WheelAction.VOLUME -> {
                                    if (prior != null) {
                                        adjust(action == WheelAction.BRIGHTNESS,level-drag.y/size.height*1.5f)
                                        val current = if (action == WheelAction.BRIGHTNESS) options.brightness else p.volume
                                        if (current != level) guide?.adjusted()
                                    } else feedback = "${action.label}  ${(level*100).toInt()}%  ↕"
                                }
                                WheelAction.SEEK -> if (p.duration > 0) {
                                    if (drag.x != 0f || target != null) {
                                        target = seekTarget(initial,drag.x/size.width,p.duration)
                                        p.previewMs = target
                                        if (target != initial) guide?.adjusted()
                                    }
                                    feedback = timeLabel((target ?: initial)/1000)+" / "+timeLabel(p.duration/1000)
                                }
                                WheelAction.SPEED -> {
                                    val stop = wheel.selectSpeed(drag.x.toDp().value)
                                    selectedSpeed = stop
                                    if (stop != SpeedStop.DOUBLE) guide?.adjusted()
                                    val next = stop.speed ?: old
                                    if (next != p.speed) {
                                        holding = true
                                        p.changeSpeed(next)
                                    }
                                }
                            }
                            continue
                        }
                        val moved = gesture.move(delta.x,delta.y,slop)
                        if (moved != gesture) {
                            lastTap = -1000L
                            press.cancel()
                            gesture = moved
                        }
                        if (gesture == VideoGesture.SEEK && p.live) feedback = "直播暂不支持拖动进度"
                        else if (gesture == VideoGesture.SEEK && p.duration > 0) {
                            target = seekTarget(initial,delta.x/size.width,p.duration)
                            p.previewMs = target
                            feedback = timeLabel((target ?: 0)/1000)+" / "+timeLabel(p.duration/1000)
                        } else if (gesture == VideoGesture.LEVEL) adjust(left,base-delta.y/size.height*1.5f)
                        step.consume()
                    }
                } finally {
                    press.cancel()
                    if (wheel?.open == true) guide?.released(released)
                    wheelCenter = null
                    selectedSpeed = null
                    adjusting = false
                    if (holding) {
                        p.restoreHoldSpeed(old)
                        android.util.Log.i("BiCoBiCo","Gesture hold released speed=${p.speed}")
                        holding = false
                        feedback = ""
                    }
                    if (target != null) p.previewMs = null
                    target = null
                }
            }
        }
    // Keep the SpatialView at the same composition position across gesture modes.
    Box(Modifier.fillMaxSize().then(gestures),contentAlignment = Alignment.Center) {
        content()
        if (panorama) {
            if (!p.immersive) {
                val hitSurface = if (locked) Modifier else Modifier.spatialHoverEffect { _ -> alpha(1f) }
                Box(Modifier.matchParentSize().zOffset { 10.dp.toPx() }.then(hitSurface)
                    .background(Color.Black.copy((1f-options.brightness).coerceAtLeast(.005f))))
            }
            bullets(null)
            return@Box
        }
        // PICO hits the frontmost render node. The teaching scrim must itself
        // belong to the gesture receiver, not sit in a sibling above it.
        if (!locked) {
            val hit = Modifier.matchParentSize().zOffset { if (guide == null) 10.dp.toPx() else 20.dp.toPx() }
                .spatialHoverEffect { _ -> alpha(1f) }
            if (guide != null) WheelGuideTarget(guide,hit) else Spacer(hit)
        }
        bullets(links)
        Box(Modifier.matchParentSize().zOffset { 18.dp.toPx() }
            .background(if (p.stereo) Color.Transparent else Color.Black.copy((1f-options.brightness).coerceAtLeast(0f))),
            contentAlignment = Alignment.Center) {
            val previewTime = p.previewMs
            val previewChapter = previewTime?.let { chapters.chapterAt(it) }
            val center = wheelCenter
            val stop = selectedSpeed
            if (center != null && stop != null) SpeedStops(center,stop)
            else if (center != null) GestureWheel(center,wheelDelta,settings.distance,p.live)
            else if (feedback.isNotEmpty() || previewChapter != null) Column(Modifier.background(Color.Black.copy(.75f),RoundedCornerShape(17.dp))
                .padding(14.dp,9.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                if (target != null) preview?.let { Image(it.asImageBitmap(),"进度预览",Modifier.size(170.dp,96.dp)) }
                previewChapter?.let {
                    Text(it.title,color = Color.White,fontSize = 16.sp,maxLines = 2)
                }
                Text(if (previewTime != null) timeLabel(previewTime/1000)+" / "+timeLabel(p.duration/1000) else feedback,
                    color = Color.White,fontSize = 17.sp)
            }
        }
    }
}

// Eye-hand rays can send hover-only packets between updates from the pinching hand.
// Only the active hand's release ends a drag. Never project its release coordinates.
internal fun panoramaPointer(changes: List<PointerInputChange>, active: PointerId?): PointerInputChange? =
    if (active == null) changes.firstOrNull { it.pressed && !it.previousPressed }
    else changes.firstOrNull { it.id == active && (it.pressed || it.previousPressed) }

@Composable
internal fun Modifier.panoramaInput(p: Playback, locked: Boolean, bar: PlayerBarVisibility?): Modifier {
    if (!p.format.vr || p.immersive || locked) return this
    val context = LocalContext.current
    var spatialDrag by remember(p) { mutableStateOf(false) }
    return this
        .pointerInput(p,context) {
            detectSpatialDragGesture(context) { event ->
                val delta = event.dragAmount
                if (delta.x.isFinite() && delta.y.isFinite() && (delta.x != 0f || delta.y != 0f)) {
                    spatialDrag = true
                    p.look(p.angle.drag(p.format.projection,delta.x/size.width,delta.y/size.height))
                }
            }
        }
        .semantics {
            contentDescription = "视频画面"
            role = Role.Button
            videoActions(p,bar)
        }
        .pointerInput(p,bar) {
            val slop = viewConfiguration.touchSlop
            var lastTap = -1000L
            var lastPoint = androidx.compose.ui.geometry.Offset.Zero
            awaitPointerEventScope {
                var down: PointerInputChange? = null
                var start = p.angle
                var dragging = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    // Reacquire a new pinch after a system cancellation without a matching up.
                    if (event.type == PointerEventType.Press && event.changes.none {
                            it.id == down?.id && it.previousPressed && it.pressed
                        }) {
                        down = null
                    }
                    val first = down
                    if (first == null && event.type == PointerEventType.Scroll) {
                        event.changes.forEach { step ->
                            val scroll = step.scrollDelta
                            p.look(p.angle.drag(p.format.projection,-scroll.x*.05f,-scroll.y*.05f))
                            step.consume()
                        }
                        continue
                    }
                    val step = panoramaPointer(event.changes,first?.id) ?: continue
                    if (first == null) {
                        if (step.type == PointerType.Mouse && event.buttons.isSecondaryPressed) continue
                        spatialDrag = false
                        down = step
                        start = p.angle
                        dragging = false
                    } else if (step.pressed) {
                        val delta = step.position - first.position
                        if (!spatialDrag && delta.isFinite && (dragging || delta.getDistance() > slop)) {
                            dragging = true
                            lastTap = -1000L
                            p.look(start.drag(p.format.projection,delta.x/size.width,delta.y/size.height))
                        }
                    } else {
                        if (dragging || spatialDrag) {
                            lastTap = -1000L
                        } else if (step.uptimeMillis-first.uptimeMillis < 460) {
                            if (isDoubleTap(step.uptimeMillis-lastTap,(first.position-lastPoint).getDistance(),slop)) {
                                p.toggle()
                                lastTap = -1000L
                            } else {
                                lastTap = step.uptimeMillis
                                lastPoint = first.position
                                if ((step.position-first.position).getDistance() <= slop) bar?.canvasTap()
                            }
                        }
                        down = null
                    }
                    if (dragging) step.consume()
                }
            }
        }
}
