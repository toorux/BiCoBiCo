package ink.tooru.bicobico

import ink.tooru.bicobico.player.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class CinemaTest {
    @Test fun resetRestoresAllCinemaSettingsWithoutEnablingOrDisablingCinema() {
        for (enabled in listOf(false,true)) {
            val tuned = Cinema(enabled = enabled,width = 0f,surround = 1f,dialogue = .8f,
                room = .85f,bass = true,compensate = false,rear = .1f,height = .9f,contrast = false)
            val defaults = tuned.defaultField()
            assertEquals(Cinema(enabled = enabled),defaults)
            assertEquals(defaults,defaults.defaultField())
        }
    }

    private fun render(samples: IntArray, frames: Int = 1, direction: CinemaDirection = CinemaDirection(),
                       settings: Cinema = Cinema()): ShortArray {
        val input = ByteBuffer.allocate(frames*samples.size*2).order(ByteOrder.nativeOrder())
        repeat(frames) { for (s in samples) input.putShort(s.toShort()) }
        input.flip()
        val out = ByteBuffer.allocate(frames*8).order(ByteOrder.nativeOrder())
        CinemaEncoder(48000,samples.size).encode(input,out,settings,direction)
        assertEquals(0,input.remaining())
        assertEquals(frames*8,out.position())
        out.flip()
        return ShortArray(frames*4) { out.short }
    }

    @Test fun stereoAndCenterFaceForward() {
        val left = render(intArrayOf(12000,0))
        val right = render(intArrayOf(0,12000))
        assertTrue(left[1] > 0 && left[3] > 0)
        assertEquals(-left[1].toInt(),right[1].toInt())
        val center = render(intArrayOf(12000,12000))
        assertEquals(0,center[1].toInt())
        assertEquals(0,center[2].toInt())
        assertTrue(center[3] > 0)
        assertTrue(render(intArrayOf(12000,12000),settings = Cinema(dialogue = 0f))[3] < center[3])
    }

    @Test fun screenMovesLeftAndUpWithoutDistanceAttenuation() {
        val near = render(intArrayOf(12000),direction = CinemaDirection.screen(1f,-1f,1f))
        val far = render(intArrayOf(12000),direction = CinemaDirection.screen(4f,-4f,4f))
        assertTrue(near[1] > 0 && near[2] > 0 && near[3] > 0)
        assertArrayEquals(near,far)
        val other = render(intArrayOf(12000),direction = CinemaDirection.screen(-1f,-1f,1f))
        assertEquals(-near[1].toInt(),other[1].toInt())
        assertEquals(near[0],other[0])
        assertEquals(near[2],other[2])
        assertEquals(CinemaDirection(),CinemaDirection.screen(Float.NaN,0f,0f))
    }

    @Test fun bothModesMatchAtOriginForAnyWindowDirectionAndDistance() {
        for (p in listOf(CinemaPoint(0f,0f,1f),CinemaPoint(2f,-1f,4f),CinemaPoint(-1f,.2f,1f))) {
            val head = CinemaDirection.from(p)
            val room = CinemaDirection.from(p,p.copy())
            for (signal in listOf(intArrayOf(9000,3000),intArrayOf(0,0,11000,0,4500,0,2300,0)))
                assertArrayEquals(render(signal,4800,head),render(signal,4800,room))
        }
    }

    @Test fun movingRightKeepsWindowInFrontButChangesSurroundParallax() {
        val head = CinemaPoint(.5f,0f,2f)
        val mobile = CinemaDirection.from(head)
        val fixed = CinemaDirection.from(head,CinemaPoint(0f,0f,2f))
        val dialogue = intArrayOf(0,0,10000,0,0,0)
        assertArrayEquals(render(dialogue,direction = mobile),render(dialogue,direction = fixed))
        val rear = intArrayOf(0,0,0,0,10000,10000)
        assertTrue(render(rear,direction = mobile)[1] < 0)
        assertTrue(render(rear,direction = fixed)[1] > 0)
        val larger = CinemaDirection.from(CinemaPoint(.5f,0f,5f),CinemaPoint(0f,0f,5f))
        assertTrue(render(rear,direction = larger)[1] < render(rear,direction = fixed)[1])
    }

    @Test fun roomGrowsWithWindowWithoutDelayingDirectSound() {
        fun impulse(distance: Float): Int {
            val input = ByteBuffer.allocate(4800*4)
            input.putShort(0,12000)
            input.putShort(2,12000)
            val out = ByteBuffer.allocate(4800*8)
            CinemaEncoder(48000,2).encode(input,out,Cinema(room = 1f,surround = 0f),
                CinemaDirection.screen(0f,0f,distance))
            assertTrue(out.getShort(0)>0)
            return (1 until 4800).first { out.getShort(it*8).toInt() != 0 }
        }
        assertTrue(impulse(5f) > impulse(1f))
    }

    @Test fun preserveSurroundPositionsAndOmniLfe() {
        val leftBack = render(intArrayOf(0,0,0,0,10000,0))
        assertTrue(leftBack[1] > 0 && leftBack[3] < 0)
        val rightSide = render(intArrayOf(0,0,0,0,0,0,0,10000))
        assertTrue(rightSide[1] < 0 && rightSide[3].toInt() == 0)
        val sub = render(intArrayOf(0,0,0,10000,0,0))
        assertTrue(sub[0] > 0 && sub.drop(1).all { it.toInt() == 0 })
    }

    @Test fun surroundIsDelayedAndSilenceIsQuiet() {
        assertTrue(render(IntArray(2),4800).all { it.toInt() == 0 })
        val stereo = intArrayOf(8000,-8000)
        val dry = render(stereo,2000,settings = Cinema(room = 0f,surround = 0f))
        val wet = render(stereo,2000,settings = Cinema(room = 0f,surround = 1f))
        assertArrayEquals(dry.copyOf(600*4),wet.copyOf(600*4))
        assertTrue(wet[700*4+3] < dry[700*4+3])
    }

    @Test fun turningDoesNotMuteTheOmniChannel() {
        val encoder = CinemaEncoder(48000,2)
        for (yaw in listOf(0f,3.14f,-1.57f)) {
            val input = ByteBuffer.allocate(8192)
            repeat(4096) { input.putShort(1234) }
            input.flip()
            val out = ByteBuffer.allocate(16384)
            encoder.encode(input,out,Cinema(room = 0f),CinemaDirection(yaw))
            out.flip()
            val initial = out.getShort(0)
            for (frame in 1 until 2048) assertEquals(initial,out.getShort(frame*8))
        }
    }

    @Test fun rearCenterSteersOnlySharedEnergyWithoutIncreasingOmni() {
        val left = render(intArrayOf(0,0,0,0,8000,0))
        val right = render(intArrayOf(0,0,0,0,0,8000))
        val both = render(intArrayOf(0,0,0,0,8000,8000))
        assertEquals(-left[1].toInt(),right[1].toInt())
        assertEquals(-.819f,left[3].toFloat()/left[0],.002f)
        assertEquals(0,both[1].toInt())
        assertTrue(abs(left[0]+right[0]-both[0]) <= 1)
        assertTrue(both[3] < left[3]+right[3])
        val opposite = render(intArrayOf(0,0,0,0,8000,-8000))
        assertEquals(0,opposite[0].toInt())
        assertTrue(opposite[1] > 0)
    }

    @Test fun rearTrimIsIndependentOfDialogueAndSides() {
        val low = Cinema(rear = 0f)
        val high = Cinema(rear = 1f)
        for (index in listOf(2,6,7)) {
            val channel = IntArray(8).also { it[index] = 8000 }
            assertArrayEquals(render(channel,settings = low),render(channel,settings = high))
        }
        val back = intArrayOf(0,0,0,0,8000,0)
        assertTrue(render(back,settings = high)[0] > render(back,settings = low)[0])
    }

    @Test fun surroundsFeedDelayedSideAndHeightButNotDryCenter() {
        fun response(ch: Int, height: Float): ByteBuffer {
            val input = ByteBuffer.allocate(4800*12)
            input.putShort(ch*2,12000)
            val out = ByteBuffer.allocate(4800*8)
            CinemaEncoder(48000,6).encode(input,out,Cinema(room = 0f,height = height),CinemaDirection())
            return out
        }
        val dry = response(4,0f)
        val wet = response(4,1f)
        val voice = response(2,1f)
        assertTrue((1 until 4800).any { dry.getShort(it*8+2)>0 })
        assertTrue((0 until 4800).all { dry.getShort(it*8+4).toInt()==0 })
        assertTrue((1 until 4800).any { wet.getShort(it*8+4)>0 && wet.getShort(it*8+6)<0 })
        assertTrue((1 until 4800).any { wet.getShort(it*8+4)>0 && wet.getShort(it*8+6)>0 })
        assertTrue((1 until 4800).all { voice.getShort(it*8).toInt()==0 })
    }

    @Test fun rearTrimScalesTheMovieBedWithoutChangingCenterOrFront() {
        val back = intArrayOf(0,0,0,0,4000,0)
        val center = intArrayOf(0,0,4000,0,0,0)
        val front = intArrayOf(4000,0,0,0,0,0)
        for (mix in listOf(Cinema(rear = 0f),Cinema(),Cinema(rear = 1f))) {
            val movie = render(back,settings = mix)
            assertEquals(4000f*mix.bedGain*mix.rearTrim*.87f,movie[0].toFloat(),1f)
            assertArrayEquals(render(center),render(center,settings = mix))
            assertArrayEquals(render(front),render(front,settings = mix))
        }
        assertEquals(1.35f,Cinema().rearTrim,.001f)
        assertEquals(2.125f,Cinema(rear = .65f).rearTrim,.001f)
    }

    @Test fun peaksStayBoundedAcrossLayouts() {
        for (n in 1..8) for (extreme in listOf(-32768,32767)) {
            val out = render(IntArray(n) { extreme },4800,settings = Cinema(
                dialogue = 1f,room = 1f,bass = true,surround = 1f,rear = 1f,height = 1f))
            assertTrue(out.all { abs(it.toInt()) <= 30000 })
            assertTrue(out[0]*extreme > 0)
        }
    }
}
