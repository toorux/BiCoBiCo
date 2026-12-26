package ink.tooru.bicobico.content

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoSpeedTest {
    @Test fun doubleClickReturnsToNormalWithoutLosingTheShortcut() {
        val video = VideoSpeed(2f) { error("Toggling should not rewrite the shortcut") }
        for (expected in listOf(2f,1f,2f)) {
            video.selected(video.toggleTarget(video.current))
            assertEquals(expected,video.current)
        }
    }

    @Test fun nextVideoStartsAtNormalAndRemembersLastManualSpeed() {
        var saved = 2f
        val first = VideoSpeed(saved) { saved = it }
        first.selected(1.5f)
        first.selected(3f)
        first.selected(1f)
        val next = VideoSpeed(saved) { saved = it }
        assertEquals(1f,next.current)
        assertEquals(3f,next.toggleTarget(next.current))
        next.selected(.75f)
        assertEquals(1f,next.toggleTarget(next.current))
        assertEquals(.75f,saved)
        next.reset()
        assertEquals(1f,next.current)
        assertEquals(2f,saved)
        assertEquals(2f,next.toggleTarget(next.current))
    }
}
