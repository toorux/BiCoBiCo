package ink.tooru.bicobico.player

import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import com.pico.spatial.audio.SpatialAudioTrackExtension
import com.pico.spatial.core.ecs.Entity
import kotlinx.coroutines.delay
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

private const val RATE = 48000
private const val CHUNK = RATE / 50
private const val FRAME_BYTES = 8

// Identical broadband bursts at every position. The quiet tail separates adjacent directions.
internal fun cinemaNoise(): FloatArray {
    val random = Random(71)
    val end = RATE*3/4
    var low = 0f
    return FloatArray(RATE) { i ->
        val white = random.nextFloat()*2f-1f
        low += .18f*(white-low)
        val fade = minOf(i,end-i).coerceIn(0,CHUNK).toFloat()/CHUNK
        (low*.65f+white*.35f)*fade*6200f
    }
}

internal fun buildCinemaProbe(extension: SpatialAudioTrackExtension): AudioTrack {
    val builder = AudioTrack.Builder().setAudioFormat(AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
        .setChannelMask(AudioFormat.CHANNEL_OUT_QUAD).build())
        .setBufferSizeInBytes(maxOf(CHUNK*FRAME_BYTES*4,
            AudioTrack.getMinBufferSize(RATE,AudioFormat.CHANNEL_OUT_QUAD,AudioFormat.ENCODING_PCM_16BIT)))
    extension.spatialAudioTrackExtensionConfig(SpatialAudioTrackExtension.SpatialAudioMode.AMBIENT,true,builder)
    return builder.build()
}

// PICO entity operations stay on main. Never block on the audio device or queue a full tour.
internal class ProbeFailure(val reason: String) : IllegalStateException(reason)

internal suspend fun playCinemaProbe(panel: Entity, processor: PlayerAudioProcessor, compare: Boolean,
    speakers: List<CinemaSpeaker>, highlight: (CinemaSpeaker) -> Unit, volume: () -> Float?) {
    val extension = SpatialAudioTrackExtension()
    val track = buildCinemaProbe(extension)
    try {
        if (track.state != AudioTrack.STATE_INITIALIZED || track.channelCount != 4)
            throw ProbeFailure("无法创建四声道测试音轨")
        extension.attachToEntityWithAudioTrack(panel,track)
        streamCinemaProbe(track,processor,speakers,highlight,compare,volume)
    } finally {
        try { extension.release() } finally { track.release() }
    }
}

// Feed until AudioTrack applies backpressure. On B3110 the start threshold can be
// 3844 frames, four frames beyond the old four-chunk software queue.
internal suspend fun streamCinemaProbe(track: AudioTrack, processor: PlayerAudioProcessor,
    speakers: List<CinemaSpeaker>, highlight: (CinemaSpeaker) -> Unit, compare: Boolean = false,
    volume: () -> Float?) {
    val noise = cinemaNoise()
    val encoder = CinemaEncoder(RATE,1)
    val bytes = ByteBuffer.allocateDirect(CHUNK*FRAME_BYTES).order(ByteOrder.nativeOrder())
    bytes.limit(0)
    val total = speakers.size*RATE
    var generated = 0
    var last = -1
    var progress = SystemClock.elapsedRealtime()
    var gain = volume() ?: return
    track.setVolume(gain)
    track.play()
    while (true) {
        val next = volume() ?: return
        if (next != gain) {
            track.setVolume(next)
            gain = next
        }
        val head = track.playbackHeadPosition
        // The last 250 ms are silent. Allow a partial hardware period at drain.
        if (head >= total-CHUNK) return
        if (head != last) {
            if (last < 0 || head/RATE != last/RATE) highlight(speakers[head/RATE])
            last = head
            progress = SystemClock.elapsedRealtime()
        }
        if (SystemClock.elapsedRealtime()-progress >= 2000) {
            android.util.Log.w("Cinema","Stalled at $head, generated=$generated, threshold=${track.startThresholdInFrames}")
            throw ProbeFailure(if (head == 0) "测试音轨启动超时，请重新试听" else "测试音播放中断，请重试")
        }
        // Bound work per UI turn, never the number of frames allowed ahead of the play head.
        for (attempt in 0 until 6) {
            if (!bytes.hasRemaining()) {
                if (generated >= total) break
                bytes.clear()
                encoder.probe(bytes,processor.cinema,processor.direction,speakers[generated/RATE],
                    noise,generated%RATE,CHUNK,compare)
                bytes.flip()
                generated += CHUNK
            }
            val written = track.write(bytes,bytes.remaining(),AudioTrack.WRITE_NON_BLOCKING)
            if (written < 0) throw ProbeFailure("测试音轨写入失败（$written）")
            if (written == 0) break
        }
        delay(10)
    }
}
