package ink.tooru.bicobico.content

import com.pico.spatial.ui.platform.resize.CaptionBarType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Controls only the system caption of the original Home window. */
internal class HomeCaption(
    private val scope: CoroutineScope,
    private val awaitVisible: suspend () -> Unit = {},
    private val setType: suspend (CaptionBarType) -> Boolean
) {
    private var hidden = false
    private var restoreOnTouch = false
    private var update: Job? = null

    fun hide() {
        update?.cancel()
        hidden = true
        restoreOnTouch = false
        update = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // PICO may apply this request even when its acknowledgement times out.
            setType(CaptionBarType.AutomaticHide)
        }
    }

    fun restore() {
        if (!hidden) return
        hidden = false
        update?.cancel()
        update = scope.launch {
            // Player may still own focus when Home's decor becomes visible.
            awaitVisible()
            for (attempt in 0..2) {
                if (attempt > 0) delay(450)
                val restored = setType(CaptionBarType.Default)
                ensureActive()
                if (restored) return@launch
            }
            restoreOnTouch = true
        }
    }

    fun onTouch() {
        if (!restoreOnTouch) return
        restoreOnTouch = false
        update = scope.launch {
            // Last resort if the system rejected all automatic updates.
            delay(450)
            val restored = setType(CaptionBarType.Default)
            ensureActive()
            restoreOnTouch = !restored
        }
    }

    fun dispose() {
        hidden = false
        restoreOnTouch = false
        update?.cancel()
    }
}
