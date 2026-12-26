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

    private fun compare(speaker: CinemaSpeaker, freq: Int, gaze: CinemaPoint = forward,
                        settings: Cinema = Cinema()): Double {
        val src = tone(freq,48000)
        val out = ByteBuffer.allocate(src.size*8)
        CinemaEncoder(48000,1).probe(out,settings,CinemaDirection(gaze = gaze),
            speaker,src,0,src.size,compare = true)
        return rms(out)
    }

    @Test fun threeDirectionsDifferInSpectrumOnBothSides() {
        for ((front,side,rear) in listOf(listOf(FL,SL,BL),listOf(FR,SR,BR))) {
            val a = compare(front,4200)
            val b = compare(side,4200)
            val c = compare(rear,4200)
            assertTrue(a > b && b > 1.6*c)
            assertTrue(compare(rear,8100) > compare(side,8100)*1.5)
            assertTrue(compare(front,8100) > compare(side,8100)*1.3)
            assertTrue(compare(rear,4200,away) > c*1.8)
            assertEquals(compare(front,250),compare(rear,250),8.0)
            println("$front $side $rear 4.2 kHz RMS $a $b $c")
        }
    }

    @Test fun comparisonIgnoresTrimsAndRoomAndCanBypassContrast() {
        val off = Cinema(contrast = false,rear = 1f,room = 1f,surround = 0f)
        for (s in CinemaSpeaker.entries) assertEquals(compare(FL,4200,settings = off),
            compare(s,4200,settings = off),.01)
        assertEquals(compare(BL,4200),compare(BL,4200,settings = Cinema(rear = 0f,room = 1f)),.01)
        assertEquals(compare(BL,4200),compare(BR,4200),.01)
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
                val voice = lift(1000)
                assertEquals(7.0,bass,.35)
                assertEquals(0.0,voice,.15)
                if (ch == 3) println("$rate Hz LFE gain at 60 Hz $bass dB, 1 kHz $voice dB")
            }
        }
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
