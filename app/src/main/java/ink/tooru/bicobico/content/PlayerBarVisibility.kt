package ink.tooru.bicobico.content

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

// Only the auto-hide mode owns a timer. A second press cancels the pending
// single tap before the video recognizer decides between double tap and drag.
internal class PlayerBarVisibility {
    var visible by mutableStateOf(true)
        private set
    private var pendingTap by mutableStateOf(false)
    private var holds by mutableIntStateOf(0)
    private var revision by mutableIntStateOf(0)

    fun activity() {
        pendingTap = false
        revision++
    }

    fun hold() {
        holds++
        activity()
    }

    fun release() {
        holds--
        revision++
    }

    fun canvasTap() { pendingTap = true }

    fun toggle() {
        activity()
        visible = !visible
    }

    val timeoutMillis: Long? get() = when {
        holds > 0 -> null
        pendingTap -> DOUBLE_TAP_MS
        visible -> 3000L
        else -> null
    }

    fun timeout() {
        if (holds > 0) return
        if (pendingTap) toggle() else visible = false
    }

    @Composable
    fun Timer() {
        val wait = timeoutMillis ?: return
        val start = revision
        LaunchedEffect(this,start,wait) {
            delay(wait)
            if (start == revision) timeout()
        }
    }
}

// Observe presses without consuming the child's click, seek or long press.
internal fun Modifier.observeBarActivity(bar: PlayerBarVisibility?): Modifier {
    if (bar == null) return this
    return pointerInput(bar) {
        var held = false
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Scroll) bar.activity()
                    if (event.changes.none { it.pressed || it.previousPressed }) continue
                    val pressed = event.changes.any { it.pressed }
                    if (pressed == held) continue
                    held = pressed
                    if (held) bar.hold() else bar.release()
                }
            }
        } finally {
            if (held) bar.release()
        }
    }
}
