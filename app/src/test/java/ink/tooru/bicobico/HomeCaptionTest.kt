package ink.tooru.bicobico

import com.pico.spatial.ui.platform.resize.CaptionBarType
import ink.tooru.bicobico.content.HomeCaption
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeCaptionTest {
    @Test fun touchesDoNothingUntilHomeHasBeenHidden() = runBlocking {
        val caption = HomeCaption(this) { error("Unexpected caption change") }
        caption.restore()
        caption.onTouch()
    }

    @Test fun closingRestoresOnceWithoutTouchEvenIfHideTimedOut() = runBlocking {
        val types = mutableListOf<CaptionBarType>()
        coroutineScope {
            val caption = HomeCaption(this) { types.add(it); it == CaptionBarType.Default }
            caption.hide()
            assertEquals(listOf(CaptionBarType.AutomaticHide),types)
            caption.restore()
            caption.restore()
        }
        assertEquals(listOf(CaptionBarType.AutomaticHide,CaptionBarType.Default),types)
    }

    @Test fun retriesAfterHomeIsVisibleWithoutTouch() = runBlocking {
        var visible = false
        var attempts = 0
        coroutineScope {
            val caption = HomeCaption(this, awaitVisible = { visible = true }) { type ->
                if (type == CaptionBarType.AutomaticHide) true else {
                    check(visible)
                    ++attempts == 2
                }
            }
            caption.hide()
            caption.restore()
        }
        assertEquals(2, attempts)
    }

    @Test fun reopeningAndDisposalCancelPendingRestores() = runBlocking {
        val types = mutableListOf<CaptionBarType>()
        coroutineScope {
            val caption = HomeCaption(this) { types.add(it) }
            repeat(2) {
                caption.hide()
                caption.restore()
            }
            caption.dispose()
        }
        assertEquals(List(2) { CaptionBarType.AutomaticHide },types)
    }
}
