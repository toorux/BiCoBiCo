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

internal class WheelGuide {
    var step by mutableStateOf(GuideStep.HOLD)
        private set
    var action by mutableStateOf<WheelAction?>(null)
        private set
    var above by mutableStateOf(false)
        private set
    private var practiced = false

    fun opened(lowerHalf: Boolean) {
        above = lowerHalf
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
        above = false
        step = if (practiced) GuideStep.PRACTICE else GuideStep.HOLD
    }

    fun hint(live: Boolean) = when (step) {
        GuideStep.HOLD -> "看向画面中央，长按不松手"
        GuideStep.DIRECTION -> if (live) "向左选亮度，向右选音量"
            else "按住不放，拖向任意图标"
        GuideStep.ADJUST -> when (requireNotNull(action)) {
            WheelAction.BRIGHTNESS -> "上下拖动，调节画面亮度"
            WheelAction.VOLUME -> "上下拖动，调节播放音量"
            WheelAction.SEEK -> "左右拖动，预览播放进度"
            WheelAction.SPEED -> "左右拖动，切换临时倍速"
        }
        GuideStep.RELEASE -> when (action) {
            WheelAction.SEEK -> "左右拖动，停稳后松手跳转"
            WheelAction.SPEED -> "左右切换，松手恢复原来的倍速"
            else -> "上下拖动，松手完成调节"
        }
        GuideStep.PRACTICE -> "长按画面，再试试其他方向"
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
    Canvas(modifier) {
        val progress = pulseProgress?.value ?: return@Canvas
        drawRect(Brush.radialGradient(listOf(Color.Black.copy(alpha = .25f),Color.Black.copy(alpha = .54f)),
            radius = size.maxDimension * .6f))
        drawCircle(SakuraPink.copy(alpha = .28f),22.dp.toPx())
        drawCircle(Color.White.copy(alpha = 1f-progress),(22+22*progress).dp.toPx(),style = Stroke(2.dp.toPx()))
        drawCircle(Color.White,20.dp.toPx(),style = Stroke(2.dp.toPx()))
        drawCircle(Color.White,8.dp.toPx())
    }
}

@Composable
internal fun BoxScope.WheelGuideMenu(guide: WheelGuide, live: Boolean, resumePlayback: Boolean, finish: () -> Unit) {
    val step = guide.step
    val done = step == GuideStep.PRACTICE
    val idle = step == GuideStep.HOLD || done
    val shape = RoundedCornerShape(24.dp)
    val surface = Modifier.windowMaterial(shape)
    BoxWithConstraints(Modifier.align(if (guide.above) Alignment.TopCenter else Alignment.BottomCenter)
        .padding(horizontal = 12.dp,vertical = 20.dp).zOffset { 30.dp.toPx() }
        .widthIn(max = 460.dp).fillMaxWidth()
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
                GuideInstruction(guide,live,Modifier,centered = true)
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
