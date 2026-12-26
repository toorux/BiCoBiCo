package ink.tooru.bicobico

import ink.tooru.bicobico.player.*
import ink.tooru.bicobico.player.CinemaSpeaker.*
import java.nio.ByteBuffer
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class SpeakerPlotTest {
    @Test fun resetRestoresAllCinemaSettingsWithoutEnablingOrDisablingCinema() {
        for (enabled in listOf(false,true)) {
            val tuned = Cinema(enabled = enabled,width = 0f,surround = 1f,dialogue = .8f,
                room = .85f,bass = true,compensate = false,rear = .1f,height = .9f,contrast = false)
            val defaults = tuned.defaultField()
            assertEquals(Cinema(enabled = enabled),defaults)
            assertEquals(defaults,defaults.defaultField())
        }
    }

    @Test fun labelsClearTheWindowAndEachOtherInBothPlayerPanels() {
        for (width in listOf(224f,248f,272f,304f,340f,420f)) {
            val plot = SpeakerPlot(width)
            for (sky in listOf(false,true)) {
                val layer = CinemaSpeaker.entries.filter { it.high == sky }
                assertEquals(if (sky) 4 else 8,layer.size)
                for (speaker in layer) {
                    val label = plot.label(speaker)
                    assertTrue(label.x in 28f..width-28f)
                    assertTrue(label.y in 42f..plot.height-20f)
                    for (step in 0..20) {
                        val marker = plot.point(speaker,Cinema(width = step/20f))
                        // The visible 54 x 32 pill must clear the four-dp marker.
                        val dx = max(0f,abs(marker.x-label.x)-27f)
                        val dy = max(0f,abs(marker.y-label.y)-16f)
                        assertTrue("$width $speaker $step",hypot(dx,dy) >= 5f)
                    }
                    for (other in layer.filter { it != speaker }) {
                        val b = plot.label(other)
                        assertTrue(abs(label.x-b.x) >= 56 || abs(label.y-b.y) >= 40)
                    }
                }
            }
        }
    }

    @Test fun plottedAnglesMatchHorizontalAudioVectorsEvenAtZeroWidth() {
        for (width in listOf(272f,304f,360f)) {
            val plot = SpeakerPlot(width)
            for (step in 0..20) {
                val mix = Cinema(width = step/20f)
                for (speaker in CinemaSpeaker.entries) {
                    val marker = plot.point(speaker,mix)
                    val left = plot.cx-marker.x
                    val forward = plot.cy-marker.y
                    assertEquals(plot.radius,hypot(left,forward),.001f)
                    val field = ByteBuffer.allocate(8)
                    CinemaEncoder(48000,1).probe(field,mix,CinemaDirection(),speaker,floatArrayOf(8000f),0,1)
                    val x = field.getShort(6).toFloat()
                    val y = field.getShort(2).toFloat()
                    assertEquals(y/hypot(x,y),left/plot.radius,.001f)
                    assertEquals(x/hypot(x,y),forward/plot.radius,.001f)
                }
            }
        }
    }
}
