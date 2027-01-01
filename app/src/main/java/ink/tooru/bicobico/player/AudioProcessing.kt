package ink.tooru.bicobico.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.*

internal enum class AudioBalance(val label: String) {
    OFF("关闭"), DYNAMIC("动态均衡"), NORMALIZE("响度归一化"), PRESERVE("保留动态");

    val adjustsLevel get() = this == DYNAMIC || this == NORMALIZE
}

// The playback thread owns all envelope state. Link channels to preserve the stereo image.
internal class PcmGain(private val rate: Int, private val channels: Int, measuredI: Float?) {
    private val block = (rate / 50).coerceAtLeast(1)
    private val slew = 1.0 - exp(-1.0 / (rate * .012))
    private val fixed = measuredI?.let { 10.0.pow((-16.0-it)/20).coerceIn(.25,4.0) }
    private val sound = SoundProcessor(rate,channels)
    private val frame = FloatArray(channels)
    private var detector: Biquad? = null
    // Same decoded channel order as CinemaEncoder. Exclude LFE only from the level measurement.
    private val lfe = if (channels >= 6) 3 else -1
    private var mode = AudioBalance.PRESERVE
    private var frames = 0
    private var energy = 0.0
    private var target = 1.0
    private var gain = 1.0

    fun process(input: ByteBuffer, output: ByteBuffer, volume: Float, balance: AudioBalance,
                tuning: SoundTuning = SoundTuning.flat) {
        // Media3 applies attenuation up to unity. Only excess gain belongs in PCM.
        val boost = volume.coerceAtLeast(1f)
        sound.configure(tuning)
        if (mode != balance) {
            mode = balance
            detector = if (mode == AudioBalance.DYNAMIC)
                Biquad.shelf(rate,channels,hz = 130,db = -12.0) else null
            frames = 0
            energy = 0.0
            target = if (mode == AudioBalance.NORMALIZE) fixed ?: 1.0 else 1.0
        }
        if (!balance.adjustsLevel && boost == 1f && tuning == SoundTuning.flat) {
            gain = 1.0
            output.put(input)
            return
        }
        val sidechain = detector
        val slowRms = mode == AudioBalance.NORMALIZE && fixed == null
        val measuredChannels = if (sidechain != null) min(2,channels) else channels
        val ceiling = if (balance.adjustsLevel) 27570.0 else 32766.0
        while (input.remaining() >= channels * 2) {
            for (ch in frame.indices) {
                val sample = input.short.toFloat()
                frame[ch] = sample
                // Measure before EQ so bass and warmth boosts don't turn down the whole mix.
                if (sidechain != null && ch != lfe) {
                    val weighted = sidechain.filter(ch,sample).toDouble()
                    energy += weighted*weighted
                } else if (slowRms) energy += sample.toDouble()*sample
            }
            sound.process(frame,volume)
            if ((sidechain != null || slowRms) && ++frames == block) {
                val rms = sqrt(energy / (frames * measuredChannels)) / 32768
                frames = 0
                energy = 0.0
                // Gate silence. Without integrated metadata use slow RMS tracking.
                if (rms > .003) {
                    // Correct 30% of the level error in dB, bounded to about -3 / +6 dB.
                    val desired = if (slowRms) (.112 / rms).coerceIn(.25,4.0)
                        else (.112 / rms).pow(.30).coerceIn(.708,2.0)
                    val weight = if (slowRms) .008 else if (desired < target) .22 else .05
                    target += (desired-target)*weight
                }
            }
            gain += (boost*target-gain)*slew
            // Bound only this frame at PCM conversion. Never carry a peak's
            // attenuation into the next frame or change the channel ratios.
            val peak = frame.maxOf { abs(it) }
            val frameGain = if (peak*gain > ceiling) ceiling/peak else gain
            for (sample in frame) output.putShort((sample*frameGain).roundToInt().toShort())
        }
    }
}

internal class PlayerAudioProcessor(private val measuredI: Float?, val theater: Boolean = false) : BaseAudioProcessor() {
    @Volatile var cinema = Cinema()
    @Volatile var direction = CinemaDirection()
    private var encoder: CinemaEncoder? = null
    private var scratch = ByteBuffer.allocateDirect(0)
    @Volatile var volume = 1f
    @Volatile var tuning = SoundTuning.flat
    @Volatile var balance = AudioBalance.PRESERVE
    internal val decodedChannels get() = inputAudioFormat.channelCount
    private lateinit var dsp: PcmGain

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        when {
            inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..8 ->
                if (theater) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
                else AudioProcessor.AudioFormat.NOT_SET
            theater -> AudioProcessor.AudioFormat(inputAudioFormat.sampleRate,4,C.ENCODING_PCM_16BIT)
            else -> inputAudioFormat
        }

    override fun onFlush() {
        if (inputAudioFormat == AudioProcessor.AudioFormat.NOT_SET) return
        dsp = PcmGain(inputAudioFormat.sampleRate,inputAudioFormat.channelCount,measuredI)
        encoder = if (theater) CinemaEncoder(inputAudioFormat.sampleRate,inputAudioFormat.channelCount) else null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // Media3 may pass the shared EMPTY_BUFFER while draining the pipeline.
        if (!inputBuffer.hasRemaining()) return
        val size = inputBuffer.remaining()
        val field = encoder
        if (field == null) {
            val output = replaceOutputBuffer(size)
            dsp.process(inputBuffer,output,volume,balance,tuning)
            output.flip()
            return
        }
        if (scratch.capacity() < size) scratch = ByteBuffer.allocateDirect(size).order(java.nio.ByteOrder.nativeOrder())
        scratch.clear()
        dsp.process(inputBuffer,scratch,volume,balance,tuning)
        scratch.flip()
        val output = replaceOutputBuffer(size / inputAudioFormat.bytesPerFrame * 8)
        field.encode(scratch,output,cinema,direction)
        output.flip()
    }
}
