package ink.tooru.bicobico.player

import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import ink.tooru.bicobico.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AudioQualityDeviceTest {
    // 320 ms of silent 48 kHz 5.1 PCM encoded with FFmpeg's eac3 encoder.
    @Test fun softwareDecodesDolbyIntoSixChannelPcm() = playDolby(AudioMode.OFF)

    @Test fun nativeDecodesDolbyWithoutApplicationDsp() = playDolby(AudioMode.NATIVE)

    private fun playDolby(mode: AudioMode) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val file = File.createTempFile("dolby", ".mp4",context.cacheDir)
        val done = CountDownLatch(1)
        val processor = PlayerAudioProcessor(null)
        val factory = PanelAudio(context,null,mode,processor,true) {}
        var player: ExoPlayer? = null
        var decoder = ""
        var error: PlaybackException? = null
        try {
            inst.context.assets.open("silent-51.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            inst.runOnMainSync {
                player = ExoPlayer.Builder(context,factory).setAudioAttributes(mode.audioAttributes,false).build().apply {
                    volume = 0f
                    addAnalyticsListener(object : AnalyticsListener {
                        override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime,
                            decoderName: String,initializedTimestampMs: Long,initializationDurationMs: Long) {
                            decoder = decoderName
                        }
                    })
                    addListener(object : Player.Listener {
                        override fun onPlayerError(e: PlaybackException) { error = e; done.countDown() }
                        override fun onPlaybackStateChanged(state: Int) {
                            if (state == Player.STATE_ENDED) done.countDown()
                        }
                    })
                    setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
                    prepare()
                    play()
                }
            }
            assertTrue("Dolby playback timed out",done.await(15,TimeUnit.SECONDS))
            error?.let { throw it }
            Log.i("AudioQualityTest","decoder=$decoder pcmChannels=${processor.decodedChannels}")
            assertTrue(decoder,decoder.contains("ffmpeg",ignoreCase = true))
            if (mode == AudioMode.NATIVE) assertEquals(-1,processor.decodedChannels)
            else assertEquals(6,processor.decodedChannels)
        } finally {
            inst.runOnMainSync { player?.release(); factory.close() }
            file.delete()
        }
    }

    @Test fun menuMatchesDeviceDecodersAndSelectedTrack() {
        val data = JSONObject("""{"dash":{"video":[{"id":80,"baseUrl":"https://example.invalid/v"}],
          "audio":[{"id":30232,"baseUrl":"https://example.invalid/normal","bandwidth":128000},
                   {"id":30280,"baseUrl":"https://example.invalid/high","bandwidth":192000}],
          "flac":{"audio":{"id":30251,"baseUrl":"https://example.invalid/flac"}},
          "dolby":{"audio":[{"id":30250,"baseUrl":"https://example.invalid/ec3"}]}}}""")
        val original = dashChoices(data,80).first()
        val (playable,unsupported) = original.audioTracks.partition(AudioChoice::devicePlayable)
        val stream = original.copy(audioTracks = playable,unsupportedAudio = unsupported.map { it.quality }.toSet())
        Log.i("AudioQualityTest","supported=${stream.audioOptions} unsupported=${stream.unsupportedAudio}")
        assertTrue(stream.audioOptions.containsAll(listOf(AudioQuality.AUTO,AudioQuality.NORMAL,AudioQuality.HIGH)))
        assertTrue(softwareDolbyAvailable)
        assertTrue(AudioQuality.DOLBY in stream.audioOptions)
        for (q in stream.audioOptions) {
            val selected = stream.selectAudio(q)
            assertEquals(q,selected.audioSelection(q))
            assertTrue(selected.audioStatus(q,false).contains("正在加载"))
            assertTrue(selected.audioStatus(q,true).contains("当前音轨"))
        }
        for (q in stream.unsupportedAudio) {
            assertFalse(q in stream.audioOptions)
            assertTrue(stream.selectAudio(q).audioStatus(q,true).contains("设备不支持"))
        }
        assertNotEquals(stream.selectAudio(AudioQuality.HIGH).audio,stream.selectAudio(AudioQuality.NORMAL).audio)
    }
}
