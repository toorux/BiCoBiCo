package ink.tooru.bicobico.player

import android.media.AudioFormat
import android.media.AudioTrack
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.test.platform.app.InstrumentationRegistry
import com.pico.spatial.audio.SpatialAudioTrackExtension
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CinemaDeviceTest {
    private fun releaseTrack(extension: SpatialAudioTrackExtension, track: AudioTrack) {
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { extension.release() }
        } finally {
            track.release()
        }
    }

    @Test fun calibrationTrackPlaysAllDirectionsMuted() {
        val extension = SpatialAudioTrackExtension()
        val track = buildCinemaProbe(extension)
        try {
            assertEquals(4,track.channelCount)
            assertEquals(AudioTrack.SUCCESS,track.setVolume(0f))
            val noise = cinemaNoise()
            assertTrue(noise.any { it > 0f })
            assertTrue(noise.takeLast(4800).all { it == 0f })
            val heard = mutableListOf<CinemaSpeaker>()
            kotlinx.coroutines.runBlocking {
                streamCinemaProbe(track,PlayerAudioProcessor(null,true),CinemaSpeaker.entries,{ heard.add(it) }) { 0f }
            }
            assertEquals(CinemaSpeaker.entries,heard)
            assertTrue(track.playbackHeadPosition >= 48000*12-960)
        } finally {
            releaseTrack(extension,track)
        }
    }

    @Test fun fourChannelTrackAcceptsProcessedPcmAndFlushDropsRoomTail() {
        val dsp = PlayerAudioProcessor(null,true)
        val format = AudioProcessor.AudioFormat(48000,2,C.ENCODING_PCM_16BIT)
        assertEquals(4,dsp.configure(format).channelCount)
        dsp.flush()
        val input = ByteBuffer.allocateDirect(4096).order(ByteOrder.nativeOrder())
        input.putShort(0,12000)
        dsp.queueInput(input)
        val field = dsp.output
        assertEquals(8192,field.remaining())
        assertTrue(field.getShort(2) > 0)
        dsp.flush()
        input.putShort(0,0)
        input.rewind()
        dsp.queueInput(input)
        val silent = dsp.output
        for (i in 0 until silent.remaining()) assertEquals(0,silent.get(i).toInt())

        val extension = SpatialAudioTrackExtension()
        val builder = AudioTrack.Builder().setAudioFormat(AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48000)
            .setChannelMask(AudioFormat.CHANNEL_OUT_QUAD).build())
        extension.spatialAudioTrackExtensionConfig(
            SpatialAudioTrackExtension.SpatialAudioMode.AMBIENT,true,builder)
        val track = builder.build()
        try {
            assertEquals(AudioTrack.STATE_INITIALIZED,track.state)
            assertEquals(4,track.channelCount)
            track.play()
            assertEquals(8192,track.write(silent,8192,AudioTrack.WRITE_BLOCKING))
        } finally {
            releaseTrack(extension,track)
        }
    }
}
