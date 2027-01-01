package ink.tooru.bicobico.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class AudioDynamicsTest {
    private val rate = 48000
    private fun wave(hz: Int, t: Int) = sin(2*PI*hz*t/rate)

    private fun PcmGain.render(input: ShortArray, tone: SoundTuning, volume: Float = 1f,
                               balance: AudioBalance = AudioBalance.OFF): ShortArray {
        fun buffer() = ByteBuffer.allocate(2*input.size).order(ByteOrder.nativeOrder())
        val source = buffer()
        source.asShortBuffer().put(input)
        val out = buffer()
        process(source,out,volume,balance,tone)
        assertEquals(0,source.remaining())
        assertEquals(out.capacity(),out.position())
        out.flip()
        return ShortArray(input.size) { out.short }
    }

    @Test fun increasingDrumsKeepTheirStepsAndDoNotDuckTheVoiceAt149Percent() {
        // Six 100 ms pulses, 3 dB apart, over two steady center tones.
        val tone = SoundTuning(bass=39,warmth=23,clarity=100,eq=listOf(-2,3,2,1,3,-3,-4,0,0,2))
        val input = ShortArray(8*rate) { i ->
            val t = i/2
            val hit = t/(rate/2)-1
            val j = t%(rate/2)
            val drum = if (hit in 0..5 && j < rate/10) {
                val env = min(1.0,min(j,rate/10-j)/(rate*.008))
                10.0.pow((-18+3*hit)/20.0)*env*wave(125,j)
            } else 0.0
            ((drum+.05*wave(1000,t)+.03*wave(2000,t))*32767).roundToInt().toShort()
        }
        fun level(output: ShortArray,hz: Int,hit: Int): Double {
            val start = (hit+1)*rate/2+rate/25
            var x = 0.0
            var y = 0.0
            for (t in start until start+rate/25) {
                x += output[2*t]*wave(hz,t)
                y += output[2*t]*cos(2*PI*hz*t/rate)
            }
            return 20*log10(hypot(x,y))
        }
        val direct = PcmGain(rate,2,null).render(input,tone,1.49f)
        assertArrayEquals(direct,PcmGain(rate,2,null).render(input,tone,1.49f,AudioBalance.PRESERVE))
        assertTrue(direct.maxOf { abs(it.toInt()) } <= 32766)
        // Stay within PCM range after the combined volume and EQ boost.
        val safe = ShortArray(input.size) { (input[it]/3).toShort() }
        val result = PcmGain(rate,2,null).render(safe,tone,1.49f,AudioBalance.PRESERVE)
        for (hit in 1..5) {
            assertEquals(3.0,level(result,125,hit)-level(result,125,hit-1),.05)
            assertEquals(0.0,level(result,1000,hit)-level(result,1000,0),.05)
        }
    }

    @Test fun noExtraVolumePenaltyForWidthPunchOrPlayerBoost() {
        val input = ShortArray(rate*2) { (1000*wave(3000,it/2)).roundToInt().toShort() }
        val tone = SoundTuning(width=140,punch=85,virtualBass=25)
        fun rms(samples: ShortArray) = sqrt((rate until rate*2).sumOf { samples[it].toDouble()*samples[it] }/rate)
        for (mode in listOf(AudioBalance.OFF,AudioBalance.PRESERVE,AudioBalance.DYNAMIC,AudioBalance.NORMALIZE)) {
            val base = PcmGain(rate,2,-16f).render(input,SoundTuning.flat,1f,mode)
            val tuned = PcmGain(rate,2,-16f).render(input,tone,1.49f,mode)
            assertEquals(mode.name,1.49,rms(tuned)/rms(base),.01)
        }
    }

    @Test fun dynamicBalanceDoesNotTurnDownDialogueToReserveBassHeadroom() {
        val input = ShortArray(rate*2) { (2000*wave(1000,it/2)).roundToInt().toShort() }
        for (volume in listOf(.5f,1f,1.49f)) {
            val bass = SoundTuning(bass=70,virtualBass=18,dynamicBass=true)
            val flat = PcmGain(rate,2,null).render(input,SoundTuning.flat,volume,AudioBalance.DYNAMIC)
            val tuned = PcmGain(rate,2,null).render(input,bass,volume,AudioBalance.DYNAMIC)
            fun power(x: ShortArray) = (rate until rate*2).sumOf { x[it].toDouble()*x[it] }
            assertEquals(0.0,10*log10(power(tuned)/power(flat)),.15)
        }
    }

    @Test fun speechAdjustmentFavorsTheCenterAndLeavesBassAndMonoIntact() {
        fun change(hz: Int, side: Boolean, amount: Int): Double {
            val input = ShortArray(rate) { i ->
                (2000*wave(hz,i/2)*(if (side && i%2==1) -1 else 1)).roundToInt().toShort()
            }
            val output = PcmGain(rate,2,null).render(input,SoundTuning(dialogue=amount))
            fun energy(samples: ShortArray) = (rate/2 until rate).sumOf { samples[it].toDouble()*samples[it] }
            return 10*log10(energy(output)/energy(input))
        }
        assertEquals(3.0,change(1550,false,50),.05)
        assertEquals(-3.0,change(1550,true,50),.05)
        assertEquals(-3.0,change(1550,false,-50),.05)
        assertEquals(3.0,change(1550,true,-50),.05)
        assertEquals(0.0,change(80,false,100),.1)
        val mono = ShortArray(rate) { (12000*wave(1200,it)).toInt().toShort() }
        assertArrayEquals(mono,PcmGain(rate,1,null).render(mono,SoundTuning(dialogue=100)))
    }

    @Test fun discreteCenterDoesNotRemixTheLfeOrSurrounds() {
        for (channels in listOf(3,5,6,7,8)) {
            val input = ShortArray(4800*channels) { (3000*wave(1550,it/channels)).roundToInt().toShort() }
            val out = PcmGain(rate,channels,null).render(input,SoundTuning(dialogue=80))
            for (i in out.indices) if (i%channels != 2) assertEquals(input[i],out[i])
            assertTrue(out.maxOf { it.toInt() } > 5700)
        }
    }

    @Test fun drumLiftIsBriefAndIndependentOfBufferSize() {
        val tone = SoundTuning(punch=100)
        val input = ShortArray(rate) { if (it < 2400) 0 else (6000*wave(105,it-2400)).roundToInt().toShort() }
        val dsp = PcmGain(rate,1,null)
        val wet = dsp.render(input.copyOfRange(0,2603),tone) +
            dsp.render(input.copyOfRange(2603,input.size),tone)
        assertArrayEquals(PcmGain(rate,1,null).render(input,tone),wet)
        fun gain(range: IntRange): Double {
            fun energy(samples: ShortArray) = range.sumOf { samples[it].toDouble()*samples[it] }
            return 10*log10(energy(wet)/energy(input))
        }
        assertTrue(gain(2600..3200) > 1.5)
        assertEquals(0.0,gain(24000..44000),.15)
    }

    @Test fun overloadOnlyAffectsTheCurrentFrameAndPreservesChannelRatios() {
        for (balance in listOf(AudioBalance.PRESERVE,AudioBalance.OFF)) {
            val dsp = PcmGain(rate,2,null)
            dsp.render(ShortArray(rate) { 1000 },SoundTuning.flat,2f,balance)
            val input = shortArrayOf(-32768,16384,1000,500)
            assertArrayEquals(shortArrayOf(-32766,16383,2000,1000),
                dsp.render(input,SoundTuning.flat,2f,balance))
        }
    }

    @Test fun preserveBoostRemainsMonotonicAndFlatBypassIsImmediate() {
        val dsp = PcmGain(rate,2,null)
        val quiet = ShortArray(48000) { 1000 }
        val levels = listOf(1f,1.49f,2f).map { dsp.render(quiet,SoundTuning.flat,it,AudioBalance.PRESERVE).last() }
        assertTrue(levels.zipWithNext().all { (a,b) -> a < b })
        val raw = shortArrayOf(-32768,32767,-1234,42)
        dsp.render(quiet,SoundPreset.REFERENCE.tuning,2f)
        assertArrayEquals(raw,dsp.render(raw,SoundTuning.flat))
    }
}
