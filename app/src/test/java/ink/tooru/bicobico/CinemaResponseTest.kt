package ink.tooru.bicobico

import ink.tooru.bicobico.player.*
import ink.tooru.bicobico.player.CinemaSpeaker.*
import java.nio.ByteBuffer
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class CinemaResponseTest {
    private val forward = CinemaPoint(0f,0f,-1f)
    private val away = CinemaPoint(0f,0f,1f)

    private fun tone(hz: Int, rate: Int) = FloatArray(rate/5) {
        1800f*sin(2*PI*it*hz/rate).toFloat()
    }

    private fun rms(buffer: ByteBuffer, component: Int = 0): Double {
        val frames = buffer.position()/8
        var power = 0.0
        for (i in frames/2 until frames) {
            val value = buffer.getShort(i*8+component*2).toDouble()
            power += value*value
        }
        return sqrt(power/(frames-frames/2))
    }

    private fun spectrum(speaker: CinemaSpeaker, freq: Int, gaze: CinemaPoint = forward,
                        settings: Cinema = Cinema()): Double {
        // Drive one discrete movie channel, excluding reflections from the measurement.
        val dry = settings.copy(room = 0f,height = 0f)
        val channels = if (speaker == BC) 7 else 8
        val index = when (speaker) {
            FL -> 0; FR -> 1; C -> 2; BL -> 4; BR -> 5; SL,BC -> 6; SR -> 7
            else -> error("Height channels contain only reflections")
        }
        val trim = when (speaker) {
            BL,BR,BC -> dry.bedGain*dry.rearTrim
            SL,SR -> dry.bedGain
            C -> dry.centerGain*.8f
            FL,FR -> .5f // The movie encoder sends half of each main channel to the field.
            else -> error("Not a discrete channel")
        }
        val src = tone(freq,48000)
        val input = ByteBuffer.allocate(src.size*channels*2)
        for (i in src.indices) input.putShort((i*channels+index)*2,src[i].roundToInt().toShort())
        val out = ByteBuffer.allocate(src.size*8)
        CinemaEncoder(48000,channels).encode(input,out,dry,CinemaDirection(gaze = gaze))
        return rms(out)/trim
    }

    @Test fun threeDirectionsDifferInSpectrumOnBothSides() {
        for ((front,side,rear) in listOf(listOf(FL,SL,BL),listOf(FR,SR,BR))) {
            val a = spectrum(front,4200)
            val b = spectrum(side,4200)
            val c = spectrum(rear,4200)
            assertTrue(a > b && b > c)
            assertTrue(spectrum(rear,8100) > spectrum(side,8100))
            assertTrue(spectrum(front,8100) > spectrum(side,8100))
            for (speaker in listOf(front,side,rear,BC,C)) for (hz in listOf(250,1000,4200,8100)) {
                val turn = 20*log10(spectrum(speaker,hz,away)/spectrum(speaker,hz))
                assertTrue("$speaker $hz Hz changed by $turn dB",abs(turn) < 1.6)
            }
            assertEquals(spectrum(front,250),spectrum(rear,250),8.0)
            println("$front $side $rear 4.2 kHz RMS $a $b $c")
        }
    }

    @Test fun drySpectrumCanBypassContrastForEveryDiscreteDirection() {
        val off = Cinema(contrast = false,rear = 1f,room = 1f,surround = 0f)
        for (s in CinemaSpeaker.entries.filterNot { it.high }) assertEquals(spectrum(FL,4200,settings = off),
            spectrum(s,4200,settings = off),1.0)
        assertEquals(spectrum(BL,4200),spectrum(BL,4200,settings = Cinema(rear = 0f,room = 1f)),1.0)
        assertEquals(spectrum(BL,4200),spectrum(BR,4200),.01)
    }

    @Test fun lowShelfCoversFrontSurroundAndLfeWithoutLiftingSpeechBand() {
        for (rate in listOf(44100,48000,96000)) {
            for (ch in listOf(0,2,3,4)) {
                fun lift(hz: Int): Double {
                    val src = tone(hz,rate)
                    val input = ByteBuffer.allocate(src.size*12)
                    for (i in src.indices) input.putShort(i*12+2*ch,src[i].toInt().toShort())
                    fun render(on: Boolean): Double {
                        val out = ByteBuffer.allocate(src.size*8)
                        CinemaEncoder(rate,6).encode(input.duplicate(),out,Cinema(room = 0f,height = 0f,bass = on),
                            CinemaDirection(gaze = forward))
                        return rms(out)
                    }
                    return 20*log10(render(true)/render(false))
                }
                val bass = lift(60)
                assertTrue(lift(200) in 3.0..4.5)
                val voice = lift(1000)
                assertEquals(7.0,bass,.35)
                assertEquals(0.0,voice,.15)
                if (ch == 3) println("$rate Hz LFE gain at 60 Hz $bass dB, 1 kHz $voice dB")
            }
        }
    }

    @Test fun sharedStereoHasDiffuseRearReturnsAndKeepsDirectVoiceCentered() {
        fun impulse(mix: Cinema): ByteBuffer {
            val input = ByteBuffer.allocate(4800*4)
            input.putShort(0,10000)
            input.putShort(2,10000)
            val out = ByteBuffer.allocate(4800*8)
            CinemaEncoder(48000,2).encode(input,out,mix,CinemaDirection())
            return out
        }
        val wet = impulse(Cinema())
        val previous = impulse(Cinema(width = .7f,surround = .4f,room = .15f,rear = .65f,height = .4f))
        val dry = impulse(Cinema(room = 0f))
        val wallOnly = impulse(Cinema(surround = 0f))
        assertEquals(10000.0,wet.getShort(0).toDouble(),5.0)
        assertEquals(dry.getLong(0),wet.getLong(0))
        assertTrue((1 until 4800).all { dry.getLong(it*8) == 0L })
        val rear = (1 until 4800).filter { wet.getShort(it*8)*wet.getShort(it*8+6) < 0 }
        assertTrue(rear.first() in 700..1100)
        fun rearPeak(buffer: ByteBuffer) = (1 until 4800)
            .filter { buffer.getShort(it*8)*buffer.getShort(it*8+6) < 0 }
            .maxOf { abs(buffer.getShort(it*8).toInt()) }
        assertEquals(previous.getShort(0),wet.getShort(0))
        assertTrue(rearPeak(previous) in 650..1800)
        assertTrue(rearPeak(wet) in 150..350)
        assertTrue(rear.any { wet.getShort(it*8+2) > 50 })
        assertTrue(rear.any { wet.getShort(it*8+2) < -50 })
        assertTrue(rear.any { wet.getLong(it*8) != wallOnly.getLong(it*8) })
    }

    @Test fun subwooferUsesSpareHeadroomWithoutDuckingCenter() {
        fun render(center: Int, sub: Int): ByteBuffer {
            val input = ByteBuffer.allocate(12)
            input.putShort(4,center.toShort())
            input.putShort(6,sub.toShort())
            val out = ByteBuffer.allocate(8)
            CinemaEncoder(48000,6).encode(input,out,Cinema(),CinemaDirection())
            return out
        }
        assertEquals(5916,render(0,10000).getShort(0).toInt())
        for (sign in listOf(1,-1)) {
            val peak = render(sign*24000,sign*31000)
            assertEquals(sign*30000,peak.getShort(0).toInt())
            assertEquals(render(sign*24000,0).getShort(6),peak.getShort(6))
        }
    }

    @Test fun loudCinemaFrameDoesNotReduceTheNextSubwooferSample() {
        fun nextFrame(peak: Int): Long {
            val input = ByteBuffer.allocate(24)
            repeat(6) { input.putShort(it*2,peak.toShort()) }
            input.putShort(18,10000)
            val out = ByteBuffer.allocate(16)
            val cinema = Cinema(contrast = false,bass = false,room = 0f)
            CinemaEncoder(48000,6).encode(input,out,cinema,CinemaDirection())
            assertEquals(5916,out.getShort(8).toInt())
            return out.getLong(8)
        }
        assertEquals(nextFrame(0),nextFrame(32767))
    }

    @Test fun loudBassBoostPreservesSimultaneousSpeechBand() {
        val bass = CinemaBass(48000)
        val field = FloatArray(4)
        var before = 0.0
        var after = 0.0
        repeat(24000) { i ->
            field[0] = 26500f*sin(2*PI*i*60/48000).toFloat()
            field[1] = 3000f*sin(2*PI*i*3000/48000).toFloat()
            before += field[1]*field[1]
            bass.process(field,true,30000f)
            assertTrue(abs(field[0]) <= 30000.1f)
            after += field[1]*field[1]
        }
        assertEquals(0.0,10*log10(after/before),.1)
    }

    @Test fun turningAndChangingBassUnderLoadStayWithinHeadroom() {
        val encoder = CinemaEncoder(48000,8)
        val input = ByteBuffer.allocate(16000)
        repeat(8000) { input.putShort(if (it % 32 < 16) 32767 else -32768) }
        val out = ByteBuffer.allocate(8000)
        for (i in 0..7) {
            val on = i%2 == 0
            input.rewind()
            out.clear()
            encoder.encode(input,out,Cinema(bass = on,room = 1f,surround = 1f,rear = 1f,height = 1f),
                CinemaDirection(gaze = if (on) forward else away))
            out.flip()
            while (out.hasRemaining()) assertTrue(abs(out.short.toInt()) <= 30000)
        }
    }
}
