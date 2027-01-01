package ink.tooru.bicobico.content

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.layout.zOffset
import ink.tooru.bicobico.player.Playback

internal enum class GuideStep { HOLD, DIRECTION, ADJUST, RELEASE, PRACTICE }

internal class WheelGuide(val input: GuideInput = GuideInput()) {
    var step by mutableStateOf(GuideStep.HOLD)
        private set
    var action by mutableStateOf<WheelAction?>(null)
        private set
    var panelBounds by mutableStateOf<Rect?>(null)
    private var practiced = false

    fun opened() {
        panelBounds = null
        step = GuideStep.DIRECTION
    }

    fun locked(next: WheelAction) {
        action = next
        step = GuideStep.ADJUST
    }

    fun adjusted() {
        if (step == GuideStep.ADJUST) step = GuideStep.RELEASE
    }

    fun released(committed: Boolean) {
        if (committed && step == GuideStep.RELEASE) practiced = true
        action = null
        panelBounds = null
        step = if (practiced) GuideStep.PRACTICE else GuideStep.HOLD
    }

    fun hint(live: Boolean): String {
        val trigger = input.controller
        val release = if (trigger) "松开扳机" else "松开手指"
        return when (step) {
            GuideStep.HOLD -> if (trigger) "指向圆点，食指扣住底部扳机" else "看向圆点，拇指和食指捏住"
            GuideStep.DIRECTION -> if (live) "向左选亮度，向右选音量"
                else if (trigger) "按住扳机，向图标滑动" else "保持捏合，向图标滑动"
            GuideStep.ADJUST -> when (requireNotNull(action)) {
                WheelAction.BRIGHTNESS -> "上下滑动，调节亮度"
                WheelAction.VOLUME -> "上下滑动，调节音量"
                WheelAction.SEEK -> "左右滑动，预览进度"
                WheelAction.SPEED -> "左右滑动，切换倍速"
            }
            GuideStep.RELEASE -> when (action) {
                WheelAction.SEEK -> "停稳后${release}跳转"
                WheelAction.SPEED -> "${release}恢复原倍速"
                else -> "${release}完成调节"
            }
            GuideStep.PRACTICE -> if (trigger) "再按住扳机，试试其他方向" else "再捏住，试试其他方向"
        }
    }
}

@Composable
internal fun activeGestureGuide(p: Playback, options: PlaybackOptions, guide: WheelGuide, enabled: Boolean): WheelGuide? {
    if (!enabled) return null
    if (options.guidePage == GestureGuidePage.CHOOSE && !p.pausedFor(guide)) {
        // Cypress reports playback progress instead of a first-frame callback.
        val loaded = p.ready && p.playing && (if (p.fallback) p.rendered else p.position > 0L)
        LaunchedEffect(guide,loaded) {
            if (loaded && options.guidePage == GestureGuidePage.CHOOSE) p.pauseForGuide(guide)
        }
    }
    if (!p.pausedFor(guide)) return null
    DisposableEffect(guide) {
        onDispose { p.inputBlurred(guide) }
    }
    return guide
}

@Composable
internal fun WheelGuideTarget(guide: WheelGuide, modifier: Modifier) {
    // Keep the same gaze target mounted through the hold, drag and release.
    val pulseProgress = if (guide.step == GuideStep.HOLD) {
        val pulse = rememberInfiniteTransition(label = "长按位置")
        pulse.animateFloat(0f,1f,infiniteRepeatable(tween(1500,easing = LinearOutSlowInEasing)),
            label = "长按光圈")
    } else null
    val poses = guidePoses(guide.input.controller)
    val demo = if (pulseProgress != null) rememberGuideMotion(guide) else null
    Canvas(modifier.observeGuideInput(guide.input)) {
        val progress = pulseProgress?.value ?: return@Canvas
        drawRect(Brush.radialGradient(listOf(Color.Black.copy(alpha = .25f),Color.Black.copy(alpha = .54f)),
            radius = size.maxDimension * .6f))
        drawCircle(SakuraPink.copy(alpha = .28f),22.dp.toPx())
        drawCircle(Color.White.copy(alpha = 1f-progress),(22+22*progress).dp.toPx(),style = Stroke(2.dp.toPx()))
        drawCircle(Color.White,20.dp.toPx(),style = Stroke(2.dp.toPx()))
        drawCircle(Color.White,8.dp.toPx())
        drawHoldDemo(poses,guide.input.controller,demo?.value ?: return@Canvas)
    }
}

internal fun guideCardPosition(area: IntSize, target: Rect, card: IntSize, gap: Int, preferSide: Boolean): IntOffset {
    val left = target.left.roundToInt()-gap-card.width
    val right = target.right.roundToInt()+gap
    val above = target.top.roundToInt()-gap-card.height
    val below = target.bottom.roundToInt()+gap
    val maxX = (area.width-card.width).coerceAtLeast(0)
    val maxY = (area.height-card.height).coerceAtLeast(0)
    val x = if (right <= maxX) right else left
    val y = if (below <= maxY) below else above
    val beside = x in 0..maxX && (preferSide || y !in 0..maxY)
    val px = if (beside) x else (target.center.x-card.width/2f).roundToInt()
    val py = when {
        beside -> (target.center.y-card.height/2f).roundToInt()
        y in 0..maxY -> y
        target.center.y > area.height/2f -> 0
        else -> maxY
    }
    return IntOffset(px.coerceIn(0,maxX),py.coerceIn(0,maxY))
}

@Composable
internal fun BoxScope.WheelGuideMenu(guide: WheelGuide, live: Boolean, resumePlayback: Boolean, finish: () -> Unit) {
    val step = guide.step
    val done = step == GuideStep.PRACTICE
    val idle = step == GuideStep.HOLD || done
    val shape = RoundedCornerShape(24.dp)
    val surface = Modifier.windowMaterial(shape)
    BoxWithConstraints(Modifier.align(Alignment.TopStart)
        .layout { measurable, constraints ->
            val area = IntSize(constraints.maxWidth,constraints.maxHeight)
            val gap = 12.dp.roundToPx()
            val radius = minOf(78.dp.toPx(),area.width/6f,area.height/5f)
            val anchor = if (idle) Rect(-radius,-radius,radius,radius) else guide.panelBounds ?: Rect.Zero
            val target = anchor.translate(area.width/2f,area.height/2f)
            val sideRoom = maxOf(target.left,area.width-target.right).toInt()-2*gap
            val preferSide = !idle && target.height >= target.width
            val width = when {
                idle -> 460.dp.roundToPx()
                preferSide && sideRoom >= 280.dp.roundToPx() -> minOf(sideRoom,342.dp.roundToPx())
                else -> 342.dp.roundToPx()
            }.coerceAtMost((area.width-2*gap).coerceAtLeast(0))
            val card = measurable.measure(constraints.copy(minWidth = width,maxWidth = width))
            val position = guideCardPosition(area,target,IntSize(card.width,card.height),gap,preferSide)
            layout(area.width,area.height) { card.place(position) }
        }
        .zOffset { 30.dp.toPx() }
        .then(if (primary.red > .5f) surface else surface.playerBarGlass(shape))) {
        val button = when {
            !done -> "跳过教学"
            resumePlayback -> "完成并播放"
            else -> "完成练习"
        }
        if (idle && maxWidth >= 432.dp) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp,end = 16.dp,top = 14.dp,bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                GuideInstruction(guide,live,Modifier.weight(1f),centered = false)
                GuideButton(button,done,click = finish)
            }
        } else {
            Column(Modifier.fillMaxWidth().padding(14.dp),horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!idle) GuideMotionIcon(guide,live)
                    GuideInstruction(guide,live,Modifier.weight(1f,fill = false),centered = true)
                }
                if (idle) GuideButton(button,done,click = finish)
            }
        }
    }
}

@Composable
private fun GuideInstruction(guide: WheelGuide, live: Boolean, modifier: Modifier, centered: Boolean) {
    val (stage,heading) = when (guide.step) {
        GuideStep.HOLD -> 1 to "唤出轮盘"
        GuideStep.DIRECTION -> 2 to "选择功能"
        GuideStep.ADJUST, GuideStep.RELEASE -> 3 to "调节${guide.action?.label.orEmpty()}"
        GuideStep.PRACTICE -> 3 to "轮盘练习完成"
    }
    Column(modifier,horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) { index ->
                Box(Modifier.size(16.dp,5.dp).background(if (index < stage) pink else primary.copy(alpha = .15f),CircleShape))
            }
            Text(heading,Modifier.padding(start = 6.dp),color = secondary,fontSize = 16.sp,fontWeight = FontWeight.Medium)
        }
        Text(guide.hint(live),color = primary,fontSize = 22.sp,lineHeight = 29.sp,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,fontWeight = FontWeight.Bold)
    }
}
