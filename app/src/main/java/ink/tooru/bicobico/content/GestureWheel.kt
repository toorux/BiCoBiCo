package ink.tooru.bicobico.content

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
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

// Scroll packets have no guaranteed neutral event. A pause or a direction
// change starts a new stroke. Holding repeats only after the initial delay.
internal class StickSteps {
    private var direction: WheelAction? = null
    private var last = 0L
    private var repeatAt = 0L
    private var waitingForRelease = false

    fun suppressUntilIdle(now: Long) {
        waitingForRelease = true
        last = now
    }

    fun read(delta: Offset, now: Long, interval: Long): WheelAction? {
        if (!delta.isFinite) return null
        if (delta == Offset.Zero) {
            direction = null
            waitingForRelease = false
            return null
        }
        if (waitingForRelease) {
            waitingForRelease = now - last < 180
            last = now
            if (waitingForRelease) return null
            direction = null
        }
        val next = wheelDirection(delta)
        val fresh = next != direction || now - last >= 180
        last = now
        direction = next
        if (!fresh && now < repeatAt) return null
        repeatAt = now + if (fresh) 400L else interval
        return next
    }
}

// Gaze-pinch tracking can report a normal UP in the middle of a stroke.
// Count stillness from the last meaningful horizontal displacement, not
// from the last packet: stationary pinches can keep sending noisy moves.
internal class PinchSeek(private val tolerance: Float) {
    companion object {
        const val SETTLE_MS = 200L
        const val RESUME_MS = 3500L
    }

    private var lastX = 0f
    var readyAt: Long? = null
        private set

    fun moved(x: Float, now: Long) {
        if (readyAt == null || abs(x-lastX) >= tolerance) {
            lastX = x
            readyAt = now + SETTLE_MS
        }
    }

    fun canCommit(now: Long) = readyAt?.let { now >= it } ?: false

    fun resume(now: Long) {
        lastX = 0f
        readyAt = now + SETTLE_MS
    }
}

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
    private val dead = 10f*density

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

    // A new pinch gets its own screen coordinates. Keep SEEK locked without
    // replaying the wheel or applying the old downward stroke a second time.
    fun resumeSeek() {
        check(action == WheelAction.SEEK)
        anchor = Offset.Zero
        filtered = 0f
    }

    // The downward stroke can drift sideways. Measure from where SEEK locked,
    // using the same dead zone as move(), so both edges reach their endpoint.
    fun seekPosition(start: Long, duration: Long, pressX: Float, width: Int): Long {
        if (duration <= 0L) return 0L
        val origin = start.coerceIn(0L,duration)
        if (action != WheelAction.SEEK || filtered == 0f || width <= 0) return origin
        val right = filtered > 0f
        val lockX = (pressX + anchor.x).coerceIn(0f,width.toFloat())
        val reach = (if (right) width - lockX else lockX) - dead
        val distance = abs(filtered)
        if (distance >= reach - 2f*density) return if (right) duration else 0L

        // Keep fine control near the lock point and ease out at the edge.
        // Otherwise the last few pixels can skip minutes on a long film.
        val fine = seekTarget(origin,filtered/width,duration)
        val end = if (right) duration else 0L
        val t = distance.toDouble()/reach
        val blend = t*t*t*t * (5 - 4*t)
        return fine + ((end - fine) * blend).toLong()
    }

    var usingStick = false
        private set
    private val steps = StickSteps()

    // Convert each stick stroke to a displacement from the same anchor as a hand drag.
    fun stick(delta: Offset, now: Long, width: Int, height: Int): Offset? {
        if (!open) return null
        val direction = steps.read(delta,now,if (action == WheelAction.SPEED) 260L else 110L) ?: return null
        val horizontal = direction == WheelAction.VOLUME || direction == WheelAction.BRIGHTNESS
        val sign = if (direction == WheelAction.VOLUME || direction == WheelAction.SEEK) 1f else -1f
        val displacement = when (action) {
            null -> {
                if (!direction.available(live)) return null
                val reach = sign * maxOf(radius,13f*density)
                if (horizontal) Offset(reach,0f) else Offset(0f,reach)
            }
            WheelAction.BRIGHTNESS, WheelAction.VOLUME -> {
                if (horizontal) return null
                anchor + Offset(0f,withDeadZone(filtered + sign*height/30f))
            }
            WheelAction.SEEK -> {
                if (!horizontal) return null
                anchor + Offset(withDeadZone(filtered + sign*width/40f),0f)
            }
            WheelAction.SPEED -> {
                if (!horizontal) return null
                val index = (stop.ordinal + sign.toInt()).coerceIn(0,SpeedStop.entries.lastIndex)
                anchor + Offset((index - SpeedStop.DOUBLE.ordinal)*52f*density,0f)
            }
        }
        usingStick = true
        return move(displacement)
    }

    private fun withDeadZone(value: Float) = when {
        value > 0f -> value + dead
        value < 0f -> value - dead
        else -> 0f
    }

    private fun lock(next: WheelAction, delta: Offset) {
        action = next
        anchor = delta
        cue(WheelCue.LOCK)
    }

    fun move(delta: Offset): Offset {
        if (!open) {
            if (delta.getDistance() > slop) cancelled = true
            return Offset.Zero
        }
        if (action == null && delta.getDistance() <= 12f*density) return Offset.Zero
        if (action == null && delta.getDistance() >= radius) {
            val next = wheelDirection(delta)
            if (next.available(live)) lock(next,delta)
        }
        val drag = delta - anchor
        val vertical = when (action) {
            null, WheelAction.SPEED -> return drag
            WheelAction.VOLUME, WheelAction.BRIGHTNESS -> true
            WheelAction.SEEK -> false
        }
        // Remove the dead zone from the displacement so crossing it never jumps.
        val raw = if (vertical) drag.y else drag.x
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
internal fun WheelIcon(action: WheelAction, tint: Color, muted: Boolean = false) {
    val modifier = Modifier.size(23.dp)
    when (action) {
        WheelAction.SPEED, WheelAction.VOLUME -> {
            val icon = when {
                action == WheelAction.SPEED -> R.drawable.ic_playback_speed
                muted -> R.drawable.ic_volume_slash
                else -> R.drawable.ic_volume_loud
            }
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

internal val wheelDiameter = 200.dp

// First recover the wheel's on-screen center, including any shift at the edge.
internal fun wheelOverlayStart(press: Float, extent: Int, diameter: Int, overlay: Int): Int {
    // Portrait pictures may have transparent margins in the 320 dp minimum window.
    if (overlay > extent) return (extent-overlay)/2
    val wheel = minOf(diameter,extent)
    val start = (press-wheel/2).roundToInt().coerceIn(0,extent-wheel)
    return (start + wheel/2 - overlay/2).coerceIn(0,extent-overlay)
}

@Composable
internal fun GestureWheel(delta: Offset, distance: WheelDistance, live: Boolean, teaching: Boolean) {
    val accent = pink
    val label = primary
    val highlight = if (delta != Offset.Zero)
        wheelDirection(delta).takeIf { it.available(live) } else null
    Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) {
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
        if (teaching) WheelDirectionArrows(live,highlight)
        for (item in WheelAction.entries) {
            if (teaching && !item.available(live)) continue
            val d = 60.dp
            val x = when(item) { WheelAction.BRIGHTNESS -> -d; WheelAction.VOLUME -> d; else -> 0.dp }
            val y = when(item) { WheelAction.SPEED -> -d; WheelAction.SEEK -> d; else -> 0.dp }
            val tint = if (item.available(live)) label else label.copy(alpha=.32f)
            Column(Modifier.absoluteOffset(x,y).size(58.dp)
                .background(if (item == highlight) accent.copy(alpha=.32f) else Color.Transparent,CircleShape),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp,Alignment.CenterVertically)) {
                WheelIcon(item,tint)
                Text(item.label,color=tint,fontSize=13.sp,
                    fontWeight = if (item == highlight) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable
internal fun SpeedStops(selected: SpeedStop) {
    Row(Modifier.fillMaxSize().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        SpeedStop.entries.forEach { speed ->
            Box(Modifier.weight(1f).fillMaxHeight().background(if (speed == selected) pink.copy(alpha=.36f) else Color.Transparent,
                CircleShape),contentAlignment=Alignment.Center) {
                Text(speed.label,color = primary,fontSize = 16.sp,
                    fontWeight = if (speed == selected) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}
