package ink.tooru.bicobico.content

import android.graphics.Bitmap
import android.graphics.Region
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import ink.tooru.bicobico.data.timeLabel
import ink.tooru.bicobico.player.AudioMode
import ink.tooru.bicobico.player.Playback
import ink.tooru.bicobico.player.VideoFrost
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

internal sealed interface GesturePanel {
    data class Wheel(val delta: Offset) : GesturePanel
    data class Speed(val selected: SpeedStop) : GesturePanel
    data class Level(val action: WheelAction, val value: Float) : GesturePanel {
        val fraction get() = if (action == WheelAction.VOLUME) value / AudioMode.MAX_VOLUME
            else (value - MIN_BRIGHTNESS) / (1f - MIN_BRIGHTNESS)
    }
    data class Seek(val origin: Long, val position: Long, val duration: Long, val pinch: SeekHint? = null) : GesturePanel {
        val shiftLabel: String get() {
            val seconds = (position - origin) / 1000L
            return if (seconds == 0L) "进度" else (if (seconds > 0) "+" else "−") + timeLabel(abs(seconds))
        }
    }
}

internal data class SeekHint(val readyAt: Long? = null, val interrupted: Boolean = false)

internal const val MIN_BRIGHTNESS = .12f
internal val levelMeterWidth = 62.dp

@Composable
internal fun rememberVideoFrost(player: Playback): State<VideoFrost?> =
    produceState<VideoFrost?>(null,player,player.rendered,player.playing,player.format,player.stereo) {
        if (!player.rendered) {
            value = null
            return@produceState
        }
        // Only composed while a panel is visible. A newly bound surface can
        // briefly have no buffer. Retry once, then use the toolbar material.
        do {
            value = player.videoFrost() ?: run {
                delay(180L)
                player.videoFrost()
            }
            if (value == null || !player.playing) break
            delay(180L)
        } while (true)
    }

@Composable
internal fun GestureGlass(picture: Rect, press: Offset?, panel: GesturePanel,
                          distance: WheelDistance, live: Boolean, preview: Bitmap?, chapter: String?,
                          frost: State<VideoFrost?>, guide: WheelGuide?) {
    val playerView = LocalView.current
    val size = when (panel) {
        is GesturePanel.Wheel -> DpSize(wheelDiameter,wheelDiameter)
        is GesturePanel.Speed -> DpSize(272.dp,52.dp)
        is GesturePanel.Level -> DpSize(levelMeterWidth,222.dp)
        is GesturePanel.Seek -> DpSize(296.dp,76.dp + (if (panel.pinch != null) 24.dp else 0.dp) +
            (if (preview != null) 106.dp else 0.dp) + (if (chapter != null) 24.dp else 0.dp))
    }
    val radius = if (panel is GesturePanel.Seek) 24.dp else minOf(size.width,size.height) / 2
    val origin = with(LocalDensity.current) {
        val anchor = press ?: Offset(picture.width/2,picture.height/2)
        val diameter = wheelDiameter.roundToPx()
        val x = wheelOverlayStart(anchor.x,picture.width.roundToInt(),diameter,size.width.roundToPx())
        val y = wheelOverlayStart(anchor.y,picture.height.roundToInt(),diameter,size.height.roundToPx())
        IntOffset(x,y)
    }
    if (guide != null) {
        // The video and the teaching overlay share a center, including in portrait windows.
        val bounds = with(LocalDensity.current) {
            Rect(Offset(origin.x-picture.width/2,origin.y-picture.height/2),size.toSize())
        }
        SideEffect { guide.panelBounds = bounds }
    }
    val offset = with(LocalDensity.current) {
        DpOffset3D((picture.left+origin.x).toDp(),(picture.top+origin.y).toDp(),24.dp)
    }
    Augment(anchor = NormalizedPoint3D.TopLeftFront,alignment = AugmentContentAlignment.TopLeft,
        offset = offset,cornerRadius = radius,enableMaterialBackground = true,focusable = false) {
        // The video owns the whole press, including the drag after this surface opens.
        val view = LocalView.current
        if (view.rootView !== playerView.rootView) DisposableEffect(view) {
            val surface = view.rootSurfaceControl
            surface?.setTouchableRegion(Region())
            onDispose { surface?.setTouchableRegion(null) }
        }
        val shape = RoundedCornerShape(radius)
        Box(Modifier.size(size).clip(shape).drawBehind {
            val frame = frost.value ?: return@drawBehind
            // Match the centered video mesh, including letterboxing and cropping.
            val rect = frame.viewport
            val w = (picture.width * rect.width / rect.u).roundToInt()
            val h = (picture.height * rect.height / rect.v).roundToInt()
            val topLeft = IntOffset(((picture.width-w)/2).roundToInt(),((picture.height-h)/2).roundToInt())
            drawImage(frame.colors.asImageBitmap(),dstOffset = topLeft-origin,dstSize = IntSize(w,h),alpha = .53f)
        }.playerBarGlass(shape),contentAlignment = Alignment.Center) {
            when (panel) {
                is GesturePanel.Wheel -> GestureWheel(panel.delta,distance,live,guide != null)
                is GesturePanel.Speed -> SpeedStops(panel.selected)
                is GesturePanel.Level -> LevelMeter(panel)
                is GesturePanel.Seek -> SeekMeter(panel,preview,chapter)
            }
        }
    }
}

@Composable
private fun LevelMeter(level: GesturePanel.Level) {
    val volume = level.action == WheelAction.VOLUME
    val ink = primary
    val accent = pink
    Column(Modifier.fillMaxSize().padding(vertical = 14.dp),horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        WheelIcon(level.action,ink,muted = volume && level.value == 0f)
        Text(level.action.label,color = ink,fontSize = 14.sp)
        Canvas(Modifier.width(32.dp).weight(1f).padding(vertical = 8.dp)) {
            val width = 9.dp.toPx()
            val bottom = Offset(center.x,size.height)
            val top = Offset(center.x,0f)
            val thumb = Offset(center.x,size.height * (1f - level.fraction.coerceIn(0f,1f)))
            drawLine(ink.copy(alpha = .14f),bottom,top,width,StrokeCap.Round)
            if (level.fraction > 0f) drawLine(accent,bottom,thumb,width,StrokeCap.Round)
            if (volume) {
                // Unity gain sits halfway up the current 0–200% scale.
                val y = size.height * (1f - 1f / AudioMode.MAX_VOLUME)
                for (side in -1..1 step 2) {
                    drawLine(ink.copy(alpha = .78f),Offset(center.x + side * 8.dp.toPx(),y),
                        Offset(center.x + side * 13.dp.toPx(),y),2.dp.toPx(),StrokeCap.Round)
                }
            }
        }
        Text("${(level.value*100).roundToInt()}%",color = ink,fontSize = 16.sp,fontWeight = FontWeight.Bold,maxLines = 1)
    }
}

@Composable
private fun SeekMeter(seek: GesturePanel.Seek, preview: Bitmap?, chapter: String?) {
    val ink = primary
    val accent = pink
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp),horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        if (preview != null) {
            Image(preview.asImageBitmap(),"进度预览",Modifier.size(170.dp,96.dp).clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Fit)
            Spacer(Modifier.height(10.dp))
        }
        if (chapter != null) {
            Text(chapter,Modifier.height(24.dp),color = secondary,fontSize = 15.sp,
                maxLines = 1,overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            Text(timeLabel(seek.position/1000),color = ink,fontSize = 18.sp,fontWeight = FontWeight.Bold)
            Text(" / " + timeLabel(seek.duration/1000),color = secondary,fontSize = 15.sp)
            Spacer(Modifier.weight(1f))
            Text(seek.shiftLabel,color = ink,fontSize = 16.sp,fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(8.dp))
        Canvas(Modifier.fillMaxWidth().height(14.dp).padding(horizontal = 6.dp)) {
            fun point(ms: Long) = Offset(size.width * (ms.toFloat()/seek.duration).coerceIn(0f,1f),center.y)
            val start = point(0)
            val thumb = point(seek.position)
            val origin = point(seek.origin)
            val stroke = 5.dp.toPx()
            drawLine(ink.copy(alpha = .16f),start,point(seek.duration),stroke,StrokeCap.Round)
            drawLine(accent,start,thumb,stroke,StrokeCap.Round)
            if (abs(origin.x - thumb.x) > 8.dp.toPx()) {
                drawLine(ink.copy(alpha = .7f),origin.copy(y = 2.dp.toPx()),origin.copy(y = size.height-2.dp.toPx()),
                    2.dp.toPx(),StrokeCap.Round)
            }
            drawCircle(accent,6.dp.toPx(),thumb)
        }
        if (seek.pinch != null) {
            Spacer(Modifier.height(5.dp))
            SeekPinchHint(seek.pinch)
        }
    }
}

@Composable
private fun SeekPinchHint(hint: SeekHint) {
    // This timer updates only the label. Only an actual release can seek.
    var settled by remember(hint) { mutableStateOf(false) }
    LaunchedEffect(hint) {
        val readyAt = hint.readyAt ?: return@LaunchedEffect
        delay((readyAt-SystemClock.uptimeMillis()).coerceAtLeast(0L))
        settled = true
    }
    val text = when {
        hint.interrupted -> "重新捏合继续拖动，超时自动取消"
        settled -> "松手跳转"
        else -> "左右拖动，停稳后松手"
    }
    Text(text,color = primary,fontSize = 14.sp,fontWeight = FontWeight.Medium,maxLines = 1)
}
