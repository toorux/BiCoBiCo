package ink.tooru.bicobico.content

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.core.platform.SpatialBuild
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.spatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.tween as hoverTween
import kotlinx.coroutines.delay

// One owner across the home window, side panels and gallery. A late exit from
// the previous item must never cancel the item that just received the pointer.
internal class PreviewFocus {
    val spatial by lazy { SpatialBuild.isSpatialPlatform() }
    val group by lazy { SpatialHoverEffectGroup.obtain() }
    private companion object {
        var owner: PreviewFocus? = null
    }

    var active by mutableStateOf(false)
        private set
    var generation by mutableIntStateOf(0)
        private set
    private var location: IntOffset? = null
    private var hovering = false
    var moved = false
        private set

    fun hover(entered: Boolean) {
        hovering = entered
        if (entered) claim() else release()
    }

    fun focus(focused: Boolean) {
        if (!hovering) {
            if (focused) claim() else release()
        }
    }

    private fun claim() {
        if (owner === this) return
        owner?.release()
        owner = this
        generation++
        moved = false
        active = true
    }

    fun release() {
        if (owner === this) owner = null
        active = false
        hovering = false
        location = null
    }

    fun placed(at: IntOffset) {
        if (location != null && location != at) scrolling()
        location = at
    }

    fun scrolling() {
        if (!active) return
        moved = true
        generation++
    }

    suspend fun awaitDwell(start: Int): Boolean {
        delay(1000)
        return active && generation == start
    }

    @Composable
    fun visible(): Boolean {
        if (!active) return false
        val window = LocalSpatialContainerStateManager.current
        return window.isFocused.value || (window.isOnstage.value && window.isSighted.value)
    }
}

@Composable
internal fun rememberPreviewFocus(key: Any): PreviewFocus {
    val focus = remember(key) { PreviewFocus() }
    DisposableEffect(focus) { onDispose { focus.release() } }
    return focus
}

// Observe input before a nested clickable consumes it. Spatial hover effects
// remain compositor-only, with no network or animation work in their DSL.
@Composable
internal fun Modifier.previewFocus(focus: PreviewFocus, respondSelf: Boolean = false): Modifier {
    val behavior = if (respondSelf) SpatialHoverEffectGroup.Behavior.TriggerAndResponder
        else SpatialHoverEffectGroup.Behavior.Trigger
    val trigger = if (focus.spatial)
        spatialHoverEffectGroup(focus.group.behavior(behavior)) else this
    val input = trigger.onFocusChanged { focus.focus(it.isFocused || it.hasFocus) }.pointerInput(focus) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                when (event.type) {
                    PointerEventType.Enter -> focus.hover(true)
                    PointerEventType.Move -> if (event.changes.none { it.pressed }) focus.hover(true)
                    PointerEventType.Scroll -> focus.scrolling()
                    PointerEventType.Exit, PointerEventType.Press -> focus.hover(false)
                }
            }
        }
    }
    return if (!focus.active) input else input.onGloballyPositioned {
        focus.placed(it.positionInWindow().round())
    }
}

// Whole-card compositor scale shared identically by eye gaze and pointer hover,
// without any translucent white overlay.
internal fun Modifier.videoCardScale(
    focus: PreviewFocus,
    scale: Float = 1.05f,
    enabled: Boolean = true
): Modifier {
    if (!enabled) return this
    val responder = if (focus.spatial)
        spatialHoverEffectGroup(focus.group.behavior(SpatialHoverEffectGroup.Behavior.Responder))
    else this
    return responder.spatialHoverEffect { state ->
        val active = focus.active || state.isActive
        animation(hoverTween(durationMillis = if (active) 150 else 110)) {
            scale(if (active) scale else 1f)
        }
    }
}

// Keep secondary controls inside a scaled card (author link, more menu) independent
// so hovering the video scales the whole card without highlighting those buttons.
internal fun Modifier.videoCardStandalone(focus: PreviewFocus): Modifier =
    if (focus.spatial) spatialHoverEffectGroup(focus.group.behavior(SpatialHoverEffectGroup.Behavior.Standalone)) else this

// Trigger the card's SpatialHoverEffectGroup without painting the default white wash.
@Composable
internal fun Modifier.videoCardTarget(
    shape: Shape = RoundedCornerShape(13.dp),
    click: () -> Unit
): Modifier {
    val interactions = remember { MutableInteractionSource() }
    return clip(shape)
        .spatialHoverEffect { _ -> alpha(1f) }
        .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = click)
}

// Single-container cards where the clickable surface itself is the entire card.
@Composable
internal fun Modifier.videoCardScaleTarget(
    focus: PreviewFocus,
    shape: Shape = RoundedCornerShape(14.dp),
    scale: Float = 1.05f,
    click: () -> Unit
): Modifier {
    val interactions = remember { MutableInteractionSource() }
    return spatialHoverEffect { state ->
        val active = focus.active || state.isActive
        animation(hoverTween(durationMillis = if (active) 150 else 110)) {
            scale(if (active) scale else 1f)
        }
    }
        .clip(shape)
        .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = click)
}
