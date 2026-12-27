package ink.tooru.bicobico.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import ink.tooru.bicobico.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AudioQualityDeviceTest {
    // 320 ms of silent 48 kHz 5.1 PCM encoded with FFmpeg's eac3 encoder.
    @Test fun softwareDecodesDolbyIntoSixChannelPcm() = playDolby(AudioMode.OFF)

    @Test fun nativeKeepsSixDolbyChannelsForVolumeAndBalance() = playDolby(AudioMode.NATIVE)

    @Test fun nonCinemaGainAndBalanceCanBeBypassedDuringPlayback() {
        val processor = PlayerAudioProcessor(-22f)
        val format = AudioProcessor.AudioFormat(48000,2,C.ENCODING_PCM_16BIT)
        assertEquals(format,processor.configure(format))
        processor.flush()
        fun process(samples: ShortArray, boost: Float, balance: AudioBalance): ShortArray {
            processor.volume = boost
            processor.balance = balance
            val input = ByteBuffer.allocateDirect(samples.size*2).order(ByteOrder.nativeOrder())
            input.asShortBuffer().put(samples)
            processor.queueInput(input)
            val output = processor.output
            assertEquals(samples.size*2,output.remaining())
            return ShortArray(samples.size) { output.short }
        }
        val original = shortArrayOf(-32768,32767,1234,-4321,0,-1)
        val quiet = ShortArray(96000) { 1000 }
        assertArrayEquals(original,process(original,1f,AudioBalance.OFF))
        assertEquals(2000,process(quiet,2f,AudioBalance.OFF).last().toInt())
        assertTrue(process(quiet,1f,AudioBalance.DYNAMIC).last() > 1200)
        assertEquals(1995.0,process(quiet,1f,AudioBalance.NORMALIZE).last().toDouble(),1.0)
        processor.tuning = SoundTuning(pan = 100)
        val right = process(quiet,1f,AudioBalance.OFF)
        assertEquals(0,right[right.size-2].toInt())
        assertEquals(1000,right.last().toInt())
        processor.tuning = SoundTuning.flat
        assertArrayEquals(original,process(original,1f,AudioBalance.OFF))
    }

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
            assertEquals(6,processor.decodedChannels)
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
