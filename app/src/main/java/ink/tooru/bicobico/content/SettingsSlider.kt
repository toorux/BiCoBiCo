package ink.tooru.bicobico.content

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.tooltip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.platform.SpatialBuild
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.spatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.tween as hoverTween
import kotlin.math.abs

internal enum class SliderIntent { PENDING, SCROLL, ADJUST }

// Measure in dp along the usable track. Cap the release zone so adjacent EQ steps stay reachable.
internal class DefaultSnap(private val default: Float, trackDp: Float, span: Float) {
    private val radius = span * (5f / trackDp.coerceAtLeast(1f)).coerceAtMost(.02f)
    private var held = false

    fun apply(raw: Float): Float {
        held = abs(raw - default) <= radius * (if (held) 1.5f else 1f)
        return if (held) default else raw
    }
}

@Composable
internal fun SliderReading(name: String, label: String, value: Float, default: Float, defaultLabel: String,
                           modifier: Modifier, centered: Boolean = false, reset: (Float) -> Unit) {
    val hint = "恢复默认值 $defaultLabel"
    val target = if (value == default) Modifier else Modifier.tooltip(text = hint)
        .semantics { contentDescription = "$name，$label，$hint" }.target { reset(default) }
    Box(modifier.height(38.dp).then(target),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterEnd) {
        Text(label,fontSize = if (centered) 14.sp else 13.sp,color = if (centered) primary else secondary,
            textAlign = if (centered) TextAlign.Center else TextAlign.End,maxLines = 1)
    }
}

// Decide once, using displacement from the original pinch, not individual noisy samples.
internal fun sliderIntent(dx: Float, dy: Float, slop: Float): SliderIntent = when {
    maxOf(abs(dx),abs(dy)) < slop -> SliderIntent.PENDING
    abs(dx) > 1.5f*abs(dy) -> SliderIntent.ADJUST
    else -> SliderIntent.SCROLL
}

@Composable
internal fun SettingsSlider(name: String, value: Float, range: ClosedFloatingPointRange<Float>,
                            label: String, modifier: Modifier, default: Float, change: (Float) -> Unit) {
    val latestValue by rememberUpdatedState(value)
    val latestChange by rememberUpdatedState(change)
    val thumbArea = 32.dp
    val span = range.endInclusive - range.start
    val home = (default-range.start)/span
    val spatial = remember { SpatialBuild.isSpatialPlatform() }
    val group = remember { SpatialHoverEffectGroup.obtain() }
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val fraction by animateFloatAsState(((value-range.start)/span).coerceIn(0f,1f),
        tween(if (!dragging && value == default) 150 else 0),label = "恢复默认值")
    val expanded = hovered || dragging
    val scale by animateFloatAsState(if (expanded) 1.5f else 1f,tween(130),label = "滑块放大")
    // Gaze is composited by PICO even when it sends no pointer events to Compose.
    val trigger = if (spatial) Modifier
        .spatialHoverEffectGroup(group.behavior(SpatialHoverEffectGroup.Behavior.Trigger))
        .spatialHoverEffect { _ -> alpha(1f) } else Modifier
    val thumb = if (spatial && !expanded) Modifier
        .spatialHoverEffectGroup(group.behavior(SpatialHoverEffectGroup.Behavior.Responder))
        .spatialHoverEffect { ctx ->
            val zoom = if (ctx.isActive) 1.5f else 1f
            animation(hoverTween(durationMillis = 130)) {
                scale(zoom,zoom,origin = TransformOrigin.Center)
            }
        } else Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
    val colors = PicoTheme.colorScheme
    Box(modifier.drawBehind {
        val radius = (thumbArea.toPx()/2).coerceAtMost(size.width/4)
        val centerX = timelineThumbCenter(fraction,size.width,radius)
        val half = 4.dp.toPx()
        val start = Offset(radius-half,center.y-half)
        drawRoundRect(colors.fillTertiary,start,Size(size.width-2*start.x,2*half),CornerRadius(half))
        drawRoundRect(colors.fillSecondary,start,Size(centerX-radius+2*half,2*half),CornerRadius(half))
        val x = timelineThumbCenter(home,size.width,radius)
        drawLine(colors.labelPrimaryLight,Offset(x,center.y-half),Offset(x,center.y+half),2.dp.toPx())
    },contentAlignment = BiasAlignment(2*fraction-1,0f)) {
        // The fixed area keeps the thumb centered at both ends while it grows.
        Box(Modifier.size(thumbArea),contentAlignment = Alignment.Center) {
            Spacer(Modifier.size(18.dp).then(thumb).shadow(2.dp,CircleShape)
                .background(colors.labelPrimaryLight,CircleShape))
        }
        Spacer(Modifier.matchParentSize().then(trigger).hoverable(interactions).semantics {
            contentDescription = name
            stateDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(value,range)
            setProgress { requested ->
                val next = requested.coerceIn(range)
                if (next == latestValue) false else {
                    latestChange(next)
                    true
                }
            }
        }.pointerInput(name,range,default) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val initial = (latestValue-range.start)/span
                val width = size.width.toFloat()
                val radius = (thumbArea.toPx()/2).coerceAtMost(width/4)
                val snap = DefaultSnap(default,(width-2*radius)/density,span)
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val point = event.changes.singleOrNull() ?: break
                        if (point.id != down.id || point.isConsumed) break
                        if (!dragging) {
                            if (!point.pressed) break
                            val delta = point.position-down.position
                            when (sliderIntent(delta.x,delta.y,slop)) {
                                SliderIntent.PENDING -> continue
                                SliderIntent.SCROLL -> break
                                SliderIntent.ADJUST -> dragging = true
                            }
                        }
                        point.consume()
                        val next = timelineRatio(point.position.x,down.position.x,initial,width,radius)
                        latestChange(snap.apply(range.start+span*next))
                        if (!point.pressed) break
                    }
                } finally {
                    dragging = false
                }
            }
        })
    }
}
