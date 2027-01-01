package ink.tooru.bicobico.content

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import ink.tooru.bicobico.R
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.input.pointer.InteractionModality
import com.pico.spatial.ui.input.pointer.interactionKindExtra
import com.pico.spatial.ui.input.pointer.toInteractionModality
import kotlin.math.sin
import kotlin.math.roundToInt

// Keep the last explicit source across the dialog -> player surface handoff.
internal class GuideInput {
    var controller by mutableStateOf(false)
        private set

    fun observe(source: InteractionModality) {
        when (source) {
            InteractionModality.Controller -> controller = true
            InteractionModality.GazeHand, InteractionModality.HeadHand, InteractionModality.Hand -> controller = false
            else -> Unit
        }
    }
}

internal fun Modifier.observeGuideInput(input: GuideInput) = pointerInput(input) {
    awaitPointerEventScope {
        while (true) {
            val changes = awaitPointerEvent(PointerEventPass.Initial).changes
            val change = changes.firstOrNull { it.pressed } ?: changes.firstOrNull() ?: continue
            input.observe(change.interactionKindExtra.toInteractionModality())
        }
    }
}

@Composable
internal fun rememberGuideMotion(guide: WheelGuide) = key(guide.step,guide.input.controller) {
    rememberInfiniteTransition(label = "轮盘示范").animateFloat(0f,1f,
        infiniteRepeatable(tween(2100,easing = LinearEasing)),label = "手指动作")
}

private fun Float.ramp(start: Float, end: Float) =
    FastOutSlowInEasing.transform(((this-start)/(end-start)).coerceIn(0f,1f))

internal fun DrawScope.drawHoldDemo(poses: ImageBitmap, controller: Boolean, phase: Float) {
    val grip = phase.ramp(.10f,.34f) - phase.ramp(.76f,.94f)
    val radius = minOf(78.dp.toPx(),size.width/6f,size.height/5f)
    val origin = center + Offset(radius*1.86f,0f)
    drawCircle(Color(0xED1A1D2B),radius,origin)
    drawCircle(Color.White.copy(alpha = .3f),radius,origin,style = Stroke(1.dp.toPx()))
    drawArc(SakuraPink,-90f,360f*phase.ramp(.34f,.68f),false,
        origin-Offset(radius,radius),Size(radius*2,radius*2),alpha = grip,
        style = Stroke(3.dp.toPx(),cap = StrokeCap.Round))
    drawDevice(poses,controller,grip,origin,radius-2.dp.toPx())
}

private val horizontal = listOf(WheelAction.BRIGHTNESS,WheelAction.VOLUME)
private val vertical = listOf(WheelAction.SPEED,WheelAction.SEEK)

// The item's angle only describes its position on the wheel. Once locked,
// show the axis of the adjustment instead of the original selection stroke.
internal fun guideDirections(action: WheelAction?,live: Boolean) = when (action) {
    null -> if (live) horizontal else WheelAction.entries
    WheelAction.BRIGHTNESS, WheelAction.VOLUME -> vertical
    WheelAction.SEEK, WheelAction.SPEED -> horizontal
}

private fun DrawScope.drawGuideArrow(tip: Offset, angle: Float, length: Float, color: Color, width: Float) {
    rotate(angle,tip) {
        val head = length*.39f
        fun stroke(tint: Color, weight: Float) {
            drawLine(tint,tip-Offset(length,0f),tip,weight,StrokeCap.Round)
            drawLine(tint,tip-Offset(head,head),tip,weight,StrokeCap.Round)
            drawLine(tint,tip-Offset(head,-head),tip,weight,StrokeCap.Round)
        }
        stroke(Color.Black.copy(alpha = .38f),width*1.7f)
        stroke(color,width)
    }
}

@Composable
internal fun WheelDirectionArrows(live: Boolean, highlight: WheelAction?) {
    val pulse = rememberInfiniteTransition(label = "滑向图标").animateFloat(0f,1f,
        infiniteRepeatable(tween(650),RepeatMode.Reverse),label = "方向")
    val accent = pink
    Canvas(Modifier.size(wheelDiameter)) {
        for (item in guideDirections(null,live)) {
            if (highlight != null && item != highlight) continue
            rotate(item.angle) {
                drawGuideArrow(center+Offset((31+4*pulse.value).dp.toPx(),0f),0f,
                    12.dp.toPx(),accent,2.5.dp.toPx())
            }
        }
    }
}

@Composable
internal fun GuideMotionIcon(guide: WheelGuide, live: Boolean) {
    val poses = guidePoses(guide.input.controller)
    val phase = rememberGuideMotion(guide)
    val directions = guideDirections(guide.action,live)
    Canvas(Modifier.size(84.dp)) {
        val t = phase.value
        val release = guide.step == GuideStep.RELEASE
        val grip = if (release) 1f-t.ramp(.22f,.48f)+t.ramp(.8f,1f) else 1f
        val shift = if (release) 0f else sin(t*6.283185f)*7.dp.toPx()
        val offset = when {
            directions.size == 4 -> {
                val sweep = sin(t*12.56637f)*7.dp.toPx()
                if (t < .5f) Offset(sweep,0f) else Offset(0f,sweep)
            }
            directions == vertical -> Offset(0f,shift)
            else -> Offset(shift,0f)
        }
        drawCircle(Color(0xFF252938))
        drawDevice(poses,guide.input.controller,grip,center+offset,23.dp.toPx())
        for (direction in directions) {
            rotate(direction.angle) {
                drawGuideArrow(center+Offset(38.dp.toPx(),0f),0f,12.dp.toPx(),SakuraPink,2.6.dp.toPx())
            }
        }
    }
}

@Composable
internal fun guidePoses(controller: Boolean) =
    ImageBitmap.imageResource(if (controller) R.drawable.wheel_trigger else R.drawable.wheel_poses)

// The controller sheet contains nine frames of PICO 4 Ultra trigger travel.
// The hand sheet uses the two poses in its top row.
private fun DrawScope.drawDevice(poses: ImageBitmap, controller: Boolean, grip: Float,
                                 origin: Offset, radius: Float) {
    val columns = if (controller) 3 else 2
    val cell = poses.width / columns
    val side = (radius * 2).toInt()
    val destination = IntOffset((origin.x-radius).toInt(),(origin.y-radius).toInt())
    fun pose(frame: Int, opacity: Float = 1f) {
        if (opacity <= 0f) return
        drawImage(poses,srcOffset = IntOffset(frame%columns*cell,frame/columns*cell),
            srcSize = IntSize(cell,cell),dstOffset = destination,dstSize = IntSize(side,side),
            alpha = opacity,filterQuality = FilterQuality.Medium)
    }
    if (controller) {
        pose((grip*8).roundToInt().coerceIn(0,8))
        if (radius > 40.dp.toPx()) {
            val tip = origin + Offset(-.63f+.08f*grip,-.24f)*radius
            drawGuideArrow(tip,0f,radius*.27f,Color.White,radius*.042f)
        }
    } else {
        val mask = Path().apply { addOval(androidx.compose.ui.geometry.Rect(origin,radius)) }
        clipPath(mask) {
            val engaged = grip.ramp(.32f,.68f)
            pose(0,1f-engaged)
            pose(1,engaged)
            drawCircle(SakuraPink,radius*.19f,origin+Offset(-.70f,-.11f)*radius,
                alpha = engaged,style = Stroke(radius*.032f))
        }
    }
}
