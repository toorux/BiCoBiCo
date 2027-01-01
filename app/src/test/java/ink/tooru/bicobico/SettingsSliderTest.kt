package ink.tooru.bicobico.content

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSliderTest {
    @Test fun snapHoldsUntilPointerLeavesWiderReleaseZone() {
        val snap = DefaultSnap(1f,400f,2f)
        assertEquals(.97f,snap.apply(.97f),0f)
        assertEquals(1f,snap.apply(.98f),0f)
        assertEquals(1f,snap.apply(1.03f),0f)
        assertEquals(1.04f,snap.apply(1.04f),0f)
        assertEquals(1.03f,snap.apply(1.03f),0f)
    }

    @Test fun shortTracksKeepAdjacentEqualizerStepsReachable() {
        val snap = DefaultSnap(0f,80f,24f)
        for (sign in listOf(-1f,1f)) {
            assertEquals(0f,snap.apply(.4f*sign),0f)
            assertEquals(sign,snap.apply(sign),0f)
        }
    }

    @Test fun snapUsesActualDefaultAndTrackLength() {
        assertEquals(100f,DefaultSnap(100f,200f,150f).apply(98f),0f)
        assertEquals(98f,DefaultSnap(100f,500f,150f).apply(98f),0f)
        assertEquals(0f,DefaultSnap(0f,150f,100f).apply(1f),0f)
        assertEquals(1f,DefaultSnap(1f,150f,.88f).apply(.99f),0f)
    }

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
