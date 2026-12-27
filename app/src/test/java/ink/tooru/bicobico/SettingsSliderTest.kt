package ink.tooru.bicobico.content

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSliderTest {
    @Test fun smallOrDiagonalMovementDoesNotAdjustValue() {
        assertEquals(SliderIntent.PENDING,sliderIntent(0f,0f,8f))
        assertEquals(SliderIntent.PENDING,sliderIntent(7f,-7f,8f))
        for (sign in listOf(-1f,1f)) {
            assertEquals(SliderIntent.SCROLL,sliderIntent(1f,8f*sign,8f))
            assertEquals(SliderIntent.SCROLL,sliderIntent(12f*sign,-8f,8f))
            assertEquals(SliderIntent.ADJUST,sliderIntent(13f*sign,8f,8f))
            assertEquals(SliderIntent.ADJUST,sliderIntent(8f*sign,0f,8f))
        }
    }
}
