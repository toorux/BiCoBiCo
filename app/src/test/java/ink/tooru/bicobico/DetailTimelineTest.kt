package ink.tooru.bicobico.player

import org.junit.Assert.*
import org.junit.Test

class DetailTimelineTest {
    @Test fun keepsSavedModesAndDefault() {
        assertEquals(DepthMode.PERFORMANCE,DepthMode.restore(true,false))
        assertEquals(DepthMode.BALANCED,DepthMode.restore(false,false))
        assertEquals(DepthMode.DETAIL,DepthMode.restore(true,true))
        assertEquals(listOf("均衡","性能","精细"),DepthMode.entries.map { it.label })
        assertFalse(StereoOptions().detail)
    }

    @Test fun twoFramesAtThirtyFpsAllowHigherResolutionWithoutChangingOtherModes() {
        val b = DepthBudget()
        b.configure(30f,16f/9)
        val performance = b.current
        b.configure(30f,16f/9,true)
        assertEquals(DepthProfile(672,384),b.current)
        b.configure(24f,9f/16,true)
        assertEquals(DepthProfile(384,672),b.current)
        b.configure(60f,16f/9,true)
        assertEquals(performance,b.current)
        b.configure(30f,16f/9,true)
        repeat(30) { b.record(82) }
        assertEquals(performance,b.current)
        b.configure(30f,16f/9)
        assertEquals(performance,b.current)
        b.setPerformance(false)
        assertEquals(performance.copy(power=DepthPower.BALANCED),b.current)
    }

    @Test fun detailResetsHistoryOnAHardCutOnlyInTheNewMode() {
        fun onCut(detail: Boolean): Int {
            val estimator = DepthStabilizer(16,16)
            val out = java.nio.ByteBuffer.allocate(256)
            estimator.update(FloatArray(256) { .1f },ByteArray(256),1,out,detail)
            estimator.update(FloatArray(256) { .9f },ByteArray(256) { -1 },1,out,detail)
            return out.get(128).toInt() and 255
        }
        assertTrue(onCut(true) >= 229)
        assertTrue(onCut(false) < 100)
    }

    @Test fun respectsHeatAndFallback() {
        val b = DepthBudget()
        b.configure(30f,16f/9,true)
        b.thermal(2,0)
        assertEquals(DepthProfile(448,256,power=DepthPower.BALANCED),b.current)
        b.thermal(4,100)
        assertTrue(b.suspended)
        b.fallback()
        assertEquals(DepthProfile.cpu,b.current)
    }

    @Test fun buildsFourFrameLeadOnlyWhilePlayingAndDropsItOnSeek() {
        val clock = DetailTimeline()
        assertEquals(0L,clock.advance(0,30f,false))
        repeat(60) { clock.advance(it*10_000L,30f,true) }
        assertEquals(133333L,clock.advance(600_000,30f,true))
        assertEquals(133333L,clock.advance(600_000,30f,false))
        assertEquals(0L,clock.advance(30_000_000,30f,true))
        assertEquals(0L,clock.advance(3_000_000,30f,true))
        repeat(60) { clock.advance(3_000_000+it*10_000L,60f,true) }
        assertEquals(66666L,clock.advance(3_600_000,60f,true))
        clock.reset()
        assertEquals(0L,clock.advance(3_610_000,60f,true))
    }

    @Test fun skipsDroppedFramesAndIdentifiesPreSeekSamples() {
        val stamps = DetailStamps()
        stamps.add(1_000_000_000,0,1)
        stamps.add(1_033_000_000,33000,1)
        stamps.add(1_066_000_000,9000000,2)
        assertEquals(DetailStamps.Stamp(1_033_000_000,33000,1),stamps.take(1_033_000_000))
        assertEquals(2,stamps.take(9_000_000_000)?.epoch)
        assertNull(stamps.take(0))
    }

    @Test fun duplicateTextureCallbackDoesNotStealTheNextPresentationTime() {
        val stamps = DetailStamps()
        stamps.add(1_000_000_000,0,1)
        stamps.add(1_033_000_000,33_000,1)
        stamps.add(1_066_000_000,66_000,1)
        assertEquals(33_000L,stamps.take(1_033_000_000)?.pts)
        assertNull(stamps.take(1_033_000_000))
        assertEquals(66_000L,stamps.take(1_066_000_000)?.pts)
        // Seeking back to the same PTS is a new frame with an exact match.
        stamps.add(2_000_000_000,1_066_000,2)
        assertEquals(2,stamps.take(1_066_000_000)?.epoch)
    }

    @Test fun matchesActualPtsAcrossRingWrapAndSkipsExpiredResults() {
        val times = longArrayOf(200_000,Long.MIN_VALUE,0,66_000)
        assertEquals(DepthBracket(3,3,0f),depthBracket(66_000,times,100_000))
        assertEquals(DepthBracket(2,3,.5f),depthBracket(33_000,times,100_000))
        assertEquals(DepthBracket(3,0,.25f),depthBracket(99_500,times,110_000))
        assertEquals(DepthBracket(3,3,0f),depthBracket(99_500,times,90_000))
        assertNull(depthBracket(400_000,times,100_000))
        assertNull(depthBracket(40_000,LongArray(12){ Long.MIN_VALUE },100_000))
    }

    @Test fun aLateAnchorFadesOutAndRecoversWithoutAFlatFrameFlash() {
        val window = DetailDepthWindow()
        val times = longArrayOf(0L,Long.MIN_VALUE)
        fun at(pts: Long) = window.select(pts,times,100_000,false)
        for (t in 0L..100_000 step 20_000) at(t)
        assertEquals(1f,window.gain,0f)
        assertNotNull(at(100_001))
        assertTrue(window.gain > .99f)
        assertNotNull(at(150_000))
        assertEquals(.5f,window.gain,.001f)
        assertNull(at(210_000))
        assertEquals(0f,window.gain,0f)
        times[1] = 250_000
        at(230_000)
        assertEquals(.2f,window.gain,.001f)
        at(230_000) // repaint without advancement
        assertEquals(.2f,window.gain,.001f)
        window.reset()
        assertEquals(0f,window.gain,0f)
        window.select(250_000,times,100_000,true)
        assertEquals(1f,window.gain,0f)
    }

    @Test fun gracePeriodDoesNotPullAnOlderAnchorIntoAValidBracket() {
        val window = DetailDepthWindow()
        val times = longArrayOf(0L,170_000)
        assertEquals(DepthBracket(1,1,0f),window.select(130_000,times,100_000,false))
    }

    @Test fun intermittentLateResultsDoNotToggleStereoAtVideoCadence() {
        for (fps in listOf(29.97f,59.94f,60f)) {
            val maxAge = detailMaxAgeUs(fps)
            val window = DetailDepthWindow()
            val times = LongArray(12) { Long.MIN_VALUE }
            fun pts(frame: Int) = (frame*1_000_000.0/fps).toLong()
            var previous = 0f
            repeat(900) { frame ->
                // A burst of late results leaves just a four-frame-old anchor.
                val anchor = if (frame%90 in 40..43) frame-frame%90+39 else frame-frame%2
                times[anchor%times.size] = pts(anchor)
                window.select(pts(frame),times,maxAge,false)
                if (frame>10) {
                    assertTrue(window.gain>.99f)
                    assertTrue(kotlin.math.abs(previous-window.gain)<.01f)
                }
                previous = window.gain
            }
        }
    }
}
