package ink.tooru.bicobico.content

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.*
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.Text
import ink.tooru.bicobico.R
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class GestureMode(val label: String) { TRADITIONAL("传统模式"), WHEEL("轮盘模式") }
internal enum class WheelDelay(val label: String, val millis: Long) {
    FAST("快",200), MEDIUM("中",450), SLOW("慢",650)
}
internal enum class WheelDistance(val label: String, val dp: Int) {
    SHORT("短",72), MEDIUM("中",100), LONG("长",132)
}

internal data class GestureSettings(
    val mode: GestureMode = GestureMode.WHEEL,
    val delay: WheelDelay = WheelDelay.FAST,
    val distance: WheelDistance = WheelDistance.MEDIUM
) {
    companion object {
        fun read(prefs: SharedPreferences) = GestureSettings().run {
            copy(
                mode = GestureMode.entries.find { it.name == prefs.getString("gestureMode",null) } ?: mode,
                delay = WheelDelay.entries.find { it.name == prefs.getString("wheelDelay",null) } ?: delay,
                distance = WheelDistance.entries.find { it.name == prefs.getString("wheelDistance",null) } ?: distance
            )
        }
    }
}

internal enum class WheelAction(val label: String, val angle: Float) {
    VOLUME("音量",0f), SEEK("进度",90f), BRIGHTNESS("亮度",180f), SPEED("倍速",270f);
    fun available(live: Boolean) = !live || this == VOLUME || this == BRIGHTNESS
}

internal fun wheelDirection(delta: Offset) = when {
    abs(delta.x) >= abs(delta.y) -> if (delta.x < 0) WheelAction.BRIGHTNESS else WheelAction.VOLUME
    delta.y < 0 -> WheelAction.SPEED
    else -> WheelAction.SEEK
}

internal enum class WheelCue { OPEN, LOCK, STEP }

// One instance per press. A pre-hold drag remains cancelled even if it drifts back.
internal class WheelPress(private val slop: Float, private val radius: Float, private val live: Boolean,
                          private val density: Float = 1f,
                          private val cue: (WheelCue) -> Unit = {}) {
    var cancelled = false
        private set
    var open = false
        private set
    var action: WheelAction? = null
        private set
    private var anchor = Offset.Zero
    private var stop = SpeedStop.DOUBLE
    private var filtered = 0f

    fun hold() {
        if (cancelled || open) return
        open = true
        cue(WheelCue.OPEN)
    }

    fun selectSpeed(dxDp: Float): SpeedStop {
        if (action != WheelAction.SPEED) return stop
        val next = speedStop(dxDp,stop)
        if (next != stop) {
            stop = next
            cue(WheelCue.STEP)
        }
        return stop
    }

    fun move(delta: Offset): Offset {
        if (!open) {
            if (delta.getDistance() > slop) cancelled = true
            return Offset.Zero
        }
        if (action == null && delta.getDistance() <= 12f*density) return Offset.Zero
        if (action == null && delta.getDistance() >= radius) {
            val next = wheelDirection(delta)
            if (next.available(live)) {
                action = next
                anchor = delta
                cue(WheelCue.LOCK)
            }
        }
        val drag = delta - anchor
        val vertical = when (action) {
            null, WheelAction.SPEED -> return drag
            WheelAction.VOLUME, WheelAction.BRIGHTNESS -> true
            WheelAction.SEEK -> false
        }
        // Remove the dead zone from the displacement so crossing it never jumps.
        val raw = if (vertical) drag.y else drag.x
        val dead = 10f*density
        val value = raw - raw.coerceIn(-dead,dead)
        if (value == 0f || abs(value-filtered) >= 2f*density) filtered = value
        return if (vertical) Offset(0f,filtered) else Offset(filtered,0f)
    }
}

internal enum class SpeedStop(val label: String, val speed: Float?) {
    HALF("0.5×",.5f), ORIGINAL("原速",null), DOUBLE("2×",2f), TRIPLE("3×",3f)
}

internal fun speedStop(dxDp: Float, current: SpeedStop = SpeedStop.DOUBLE) = when {
    current == SpeedStop.HALF && dxDp < -76f -> SpeedStop.HALF
    current == SpeedStop.TRIPLE && dxDp > 24f -> SpeedStop.TRIPLE
    current == SpeedStop.ORIGINAL && dxDp < -24f && dxDp > -84f -> SpeedStop.ORIGINAL
    dxDp <= -84f -> SpeedStop.HALF
    dxDp <= -32f -> SpeedStop.ORIGINAL
    dxDp >= 32f -> SpeedStop.TRIPLE
    else -> SpeedStop.DOUBLE
}

@Composable
private fun WheelIcon(action: WheelAction, tint: Color) {
    val modifier = Modifier.size(23.dp)
    when (action) {
        WheelAction.SPEED, WheelAction.VOLUME -> {
            val icon = if (action == WheelAction.SPEED) R.drawable.ic_playback_speed else R.drawable.ic_volume_loud
            Icon(painterResource(icon),null,modifier,tint = tint)
        }
        WheelAction.BRIGHTNESS -> Canvas(modifier) {
            val w = 1.8.dp.toPx()
            drawCircle(tint,size.width*.21f,style = Stroke(w))
            repeat(8) { i ->
                rotate(45f*i) {
                    drawLine(tint,center.copy(y=size.height*.06f),center.copy(y=size.height*.15f),w,StrokeCap.Round)
                }
            }
        }
        WheelAction.SEEK -> Canvas(modifier) {
            val w = 1.8.dp.toPx()
            val knob = center.copy(x=size.width*.62f)
            drawLine(tint,center.copy(x=w),knob,w,StrokeCap.Round)
            drawLine(tint.copy(alpha=.45f),knob,center.copy(x=size.width-w),w,StrokeCap.Round)
            drawCircle(tint,3.dp.toPx(),knob)
            for (x in listOf(w,size.width-w)) {
                drawLine(tint,Offset(x,center.y-4.dp.toPx()),Offset(x,center.y+4.dp.toPx()),w,StrokeCap.Round)
            }
        }
    }
}

private val wheelDiameter = 200.dp

// First recover the wheel's on-screen center, including any shift at the edge.
internal fun wheelOverlayStart(press: Float, extent: Int, diameter: Int, overlay: Int): Int {
    val wheel = minOf(diameter,extent)
    val start = (press-wheel/2).roundToInt().coerceIn(0,extent-wheel)
    return (start + wheel/2 - overlay/2).coerceIn(0,extent-overlay)
}

private fun Modifier.atWheel(center: Offset) = layout { measurable, constraints ->
    val child = measurable.measure(constraints)
    val diameter = wheelDiameter.roundToPx()
    layout(constraints.maxWidth,constraints.maxHeight) {
        val x = wheelOverlayStart(center.x,constraints.maxWidth,diameter,child.width)
        val y = wheelOverlayStart(center.y,constraints.maxHeight,diameter,child.height)
        child.place(x,y)
    }
}

@Composable
internal fun GestureWheel(center: Offset, delta: Offset, distance: WheelDistance, live: Boolean) {
    val accent = pink
    val label = primary
    val highlight = if (delta != Offset.Zero)
        wheelDirection(delta).takeIf { it.available(live) } else null
    Box(Modifier.fillMaxSize(),contentAlignment = Alignment.TopStart) {
        // Keep labels in frame, but measure gestures from the actual press.
        Box(Modifier.atWheel(center).size(wheelDiameter).clip(CircleShape).windowMaterial()
            .border(1.dp,Brush.verticalGradient(listOf(Color.White.copy(alpha=.38f),
                Color.White.copy(alpha=.06f),label.copy(alpha=.08f))),CircleShape),contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val limit = distance.dp.dp.toPx()
                val origin = this.center
                val ring = size.minDimension*.5f
                val track = 18.dp.toPx()
                drawCircle(label.copy(alpha=.07f),track)
                if (highlight != null) {
                    val length = delta.getDistance()
                    val t = (length/limit).coerceIn(0f,1f)
                    val r = ring-5.dp.toPx()
                    drawArc(accent,highlight.angle-24f,48f,false,origin-Offset(r,r),
                        Size(r*2,r*2),style=Stroke(2.5.dp.toPx(),cap=StrokeCap.Round))
                    drawArc(accent,-90f,360f*t,false,origin-Offset(track,track),
                        Size(track*2,track*2),style=Stroke(2.dp.toPx(),cap=StrokeCap.Round))
                    drawCircle(accent,4.dp.toPx(),origin+delta*(11.dp.toPx()/maxOf(limit,length)))
                } else drawCircle(label.copy(alpha=.48f),3.dp.toPx(),origin)
            }
            for (item in WheelAction.entries) {
                val d = 60.dp
                val x = when(item) { WheelAction.BRIGHTNESS -> -d; WheelAction.VOLUME -> d; else -> 0.dp }
                val y = when(item) { WheelAction.SPEED -> -d; WheelAction.SEEK -> d; else -> 0.dp }
                val tint = when {
                    !item.available(live) -> label.copy(alpha=.32f)
                    item == highlight -> accent
                    else -> label
                }
                Column(Modifier.absoluteOffset(x,y).size(58.dp)
                    .background(if (item == highlight) accent.copy(alpha=.12f) else Color.Transparent,CircleShape),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp,Alignment.CenterVertically)) {
                    WheelIcon(item,tint)
                    Text(item.label,color=tint,fontSize=13.sp)
                }
            }
        }
    }
}

@Composable
internal fun SpeedStops(center: Offset, selected: SpeedStop) {
    Row(Modifier.atWheel(center).clip(CircleShape).windowMaterial().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        SpeedStop.entries.forEach { speed ->
            Box(Modifier.size(62.dp,40.dp).background(if (speed == selected) pink.copy(alpha=.18f) else Color.Transparent,
                CircleShape),contentAlignment=Alignment.Center) {
                Text(speed.label,color=if (speed == selected) pink else primary,fontSize=16.sp)
            }
        }
    }
}
