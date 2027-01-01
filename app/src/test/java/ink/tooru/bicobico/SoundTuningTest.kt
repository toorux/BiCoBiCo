package ink.tooru.bicobico.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class SoundTuningTest {
    private val rate = 48000

    private fun PcmGain.render(samples: ShortArray, tone: SoundTuning, volume: Float = 1f,
                               balance: AudioBalance = AudioBalance.OFF): ShortArray {
        fun buffer() = ByteBuffer.allocate(samples.size*2).order(ByteOrder.nativeOrder())
        val input = buffer()
        input.asShortBuffer().put(samples)
        val output = buffer()
        process(input,output,volume,balance,tone)
        assertFalse(input.hasRemaining())
        assertEquals(samples.size*2,output.position())
        output.flip()
        return ShortArray(samples.size) { output.short }
    }

    private fun signal(hz: Int, tone: SoundTuning, amplitude: Int = 2000, volume: Float = 1f): ShortArray {
        val samples = ShortArray(rate) { (amplitude*sin(2*PI*hz*it/rate)).roundToInt().toShort() }
        return PcmGain(rate,1,null).render(samples,tone,volume)
    }

    // Ignore filter start-up. Measure the last half second, including an integer
    // number of half cycles even for odd-numbered EQ centers.
    private fun rms(samples: ShortArray): Double {
        var sum = 0.0
        for (i in rate/2 until rate) sum += samples[i].toDouble()*samples[i]
        return sqrt(2*sum/rate)
    }

    @Test fun preserveKeepsTheLevelStepAndQuietTailAfterBoostedBass() {
        // 20 dB step at 125 Hz. Leave room for the full EQ boost.
        val input = ShortArray(rate*3) { i ->
            val amplitude = if (i in rate until 2*rate) 6000 else 600
            (amplitude*sin(2*PI*125*i/rate)).roundToInt().toShort()
        }
        val boosted = SoundTuning(eq = SoundTuning.frequencies.map { if (it == 125) 6 else 0 })
        for (tone in listOf(boosted,SoundPreset.WARM.tuning,SoundTuning(bass = 90,warmth = 45))) {
            for (volume in listOf(.5f,1f)) {
                val dsp = PcmGain(rate,1,-28f)
                val split = rate+183
                val output = dsp.render(input.copyOfRange(0,split),tone,volume,AudioBalance.PRESERVE) +
                    dsp.render(input.copyOfRange(split,input.size),tone,volume,AudioBalance.PRESERVE)
                fun level(start: Int): Double {
                    var power = 0.0
                    for (i in start until start+rate/25) power += output[i].toDouble()*output[i]
                    return 10*log10(power)
                }
                val quiet = level(rate/2)
                assertEquals(20.0,level(rate+rate/2)-quiet,.08)
                assertEquals(0.0,level(2*rate+rate/25)-quiet,.08)
                assertTrue(output.maxOf { abs(it.toInt()) } < 32766)
            }
        }
    }

    @Test fun preserveAppliesEqWithoutAttenuatingOtherBandsAndReturnsFlatPcmUnchanged() {
        val tone = SoundTuning(eq = SoundTuning.frequencies.map { if (it == 125) 6 else 0 })
        fun gain(hz: Int): Double {
            val input = signal(hz,SoundTuning.flat)
            val output = PcmGain(rate,1,null).render(input,tone,balance = AudioBalance.PRESERVE)
            return 20*log10(rms(output)/rms(input))
        }
        assertEquals(6.0,gain(125),.12)
        assertEquals(0.0,gain(4000),.12)
        val dsp = PcmGain(rate,2,null)
        val full = shortArrayOf(Short.MIN_VALUE,Short.MAX_VALUE,1234,-1234)
        dsp.render(full,tone,2f,AudioBalance.DYNAMIC)
        assertArrayEquals(full,dsp.render(full,SoundTuning.flat,1f,AudioBalance.PRESERVE))
    }

    @Test fun strongBassKeepsTheBackgroundSteadyAcrossPresetsAndBufferBoundaries() {
        // The last 50 ms of the burst and the reference contain whole cycles of both tones.
        val input = ShortArray(3*rate*2) { i ->
            val t = i/2
            val bass = if (t in 2*rate until 2*rate+rate*3/10) 16384*sin(2*PI*80*t/rate) else 0.0
            (3277*sin(2*PI*1000*t/rate)+bass).roundToInt().toShort()
        }
        fun carrier(samples: ShortArray, end: Int): Double {
            var x = 0.0
            var y = 0.0
            for (i in end-rate/20 until end) {
                val phase = 2*PI*1000*i/rate
                x += samples[2*i]*cos(phase)
                y += samples[2*i]*sin(phase)
            }
            return hypot(x,y)
        }
        for (preset in listOf(SoundPreset.ORIGINAL,SoundPreset.WARM)) {
            val dsp = PcmGain(rate,2,null)
            val split = 2*(2*rate+137)
            fun render(a: Int, b: Int) = dsp.render(input.copyOfRange(a,b),preset.tuning,balance = AudioBalance.DYNAMIC)
            val output = render(0,split) + render(split,input.size)
            assertArrayEquals(PcmGain(rate,2,null).render(input,preset.tuning,balance = AudioBalance.DYNAMIC),output)
            val before = carrier(output,2*rate)
            for (end in listOf(2*rate+rate*3/10,2*rate+rate*7/20,rate*3)) {
                val delta = 20*log10(carrier(output,end)/before)
                assertTrue("$preset at $end frames, change $delta dB",delta in -3.0..0.5)
            }
        }
    }

    @Test fun lfeDoesNotDriveLevelTrackingButStillFitsPcmRange() {
        for (channels in 6..8) {
            fun play(bass: Int): ShortArray {
                val input = ShortArray(rate*channels) { i ->
                    val t = i/channels
                    when (i%channels) {
                        2 -> (3000*sin(2*PI*1000*t/rate)).roundToInt().toShort()
                        3 -> (bass*sin(2*PI*60*t/rate)).roundToInt().toShort()
                        else -> 0
                    }
                }
                return PcmGain(rate,channels,null).render(input,SoundTuning.flat,balance = AudioBalance.DYNAMIC)
            }
            val dry = play(0)
            val wet = play(12000)
            for (i in 2 until wet.size step channels) assertEquals(dry[i],wet[i])
            val loud = play(32767)
            assertEquals(27570,loud.maxOf { abs(it.toInt()) })
        }
    }

    @Test fun warmPresetFavorsBassAndBodyOverSubBassAndKeepsTheMidrangeClear() {
        fun gain(hz: Int) = 20*log10(rms(signal(hz,SoundPreset.WARM.tuning))/rms(signal(hz,SoundTuning.flat)))
        val mid = gain(1000)
        assertTrue(abs(mid) < .7)
        assertTrue(gain(125) - mid in 2.5..4.5)
        assertTrue(gain(235) - mid in 2.7..4.0)
        assertTrue(gain(31) < gain(125)-1.5)
    }

    @Test fun eachEqualizerBandReachesItsSelectedGainAndCut() {
        for ((i,hz) in SoundTuning.frequencies.withIndex()) {
            val base = rms(signal(hz,SoundTuning.flat))
            for (db in listOf(-6,6)) {
                val tone = SoundTuning(eq = List(10) { if (it == i) db else 0 })
                val gain = 20*log10(rms(signal(hz,tone))/base)
                assertEquals("$hz Hz",db.toDouble(),gain,.22)
            }
        }
    }

    @Test fun controlsShapeTheIntendedFrequencyRanges() {
        fun ratio(hz: Int, tone: SoundTuning) = rms(signal(hz,tone))/rms(signal(hz,SoundTuning.flat))
        assertTrue(ratio(60,SoundTuning(bass = 90)) > 1.7)
        assertTrue(ratio(235,SoundTuning(warmth = -50)) < .65)
        assertTrue(ratio(235,SoundTuning(warmth = 50)) > 1.6)
        assertTrue(ratio(2550,SoundTuning(clarity = 100)) > 1.7)
        assertTrue(ratio(12000,SoundTuning(brightness = 50)) > 1.6)
        assertTrue(ratio(12000,SoundTuning(brightness = -50)) < .65)
        assertEquals(1.0,ratio(2000,SoundTuning(bass = 100)),.01)
    }

    @Test fun virtualBassGeneratesSecondHarmonicAndDynamicBassRelaxesAtUnity() {
        fun harmonic(samples: ShortArray): Double {
            var x = 0.0
            var y = 0.0
            for (i in rate/2 until rate) {
                val phase = 2*PI*160*i/rate
                x += samples[i]*cos(phase)
                y += samples[i]*sin(phase)
            }
            return hypot(x,y)*4/rate
        }
        val plain = signal(80,SoundTuning.flat)
        assertTrue(harmonic(plain) < 1)
        assertTrue(harmonic(signal(80,SoundTuning(virtualBass = 100))) > 500)
        val dynamic = SoundTuning(dynamicBass = true)
        assertTrue(rms(signal(80,dynamic,volume = .3f)) > rms(plain)*1.4)
        assertArrayEquals(plain,signal(80,dynamic))
        val quiet = rms(signal(80,dynamic,amplitude = 1000,volume = .3f))
        val loud = rms(signal(80,dynamic,amplitude = 10000,volume = .3f))
        assertEquals(10.0,loud/quiet,.01)
    }

    @Test fun widthIsStereoOnlyAndPanLeavesCenterAndLfeAlone() {
        fun tail(tone: SoundTuning, vararg frame: Int): List<Int> {
            val input = ShortArray(1200*frame.size) { frame[it%frame.size].toShort() }
            return PcmGain(rate,frame.size,null).render(input,tone).takeLast(frame.size).map { it.toInt() }
        }
        assertEquals(listOf(200,200),tail(SoundTuning(width = 0),700,-300))
        assertEquals(listOf(950,-550),tail(SoundTuning(width = 150),700,-300))
        assertEquals(listOf(0,2,3,4,0,6),tail(SoundTuning(width = 0,pan = 100),1,2,3,4,5,6))
        assertEquals(listOf(1,0,3,4,5,0,7,0),tail(SoundTuning(pan = -100),1,2,3,4,5,6,7,8))
    }

    @Test fun pcmBoundsAndImmediateBypassHoldAcrossFormats() {
        val tone = SoundTuning(100,50,100,50,150,0,100,true,List(10) { 12 })
        for (sampleRate in listOf(8000,44100,48000,96000)) for (channels in 1..8) {
            val dsp = PcmGain(sampleRate,channels,null)
            val silence = ShortArray(2048*channels)
            assertArrayEquals(silence,dsp.render(silence,tone,2f))
            val raw = ShortArray(4096*channels) { if ((it/channels)%39 < 22) Short.MAX_VALUE else Short.MIN_VALUE }
            val processed = dsp.render(raw,tone,2f,AudioBalance.DYNAMIC)
            assertTrue(processed.all { abs(it.toInt()) <= 27570 })
            assertTrue(processed.any { abs(it.toInt()) > 20000 })
            assertArrayEquals(raw,dsp.render(raw,SoundPreset.ORIGINAL.tuning,.6f))
        }
    }
}
