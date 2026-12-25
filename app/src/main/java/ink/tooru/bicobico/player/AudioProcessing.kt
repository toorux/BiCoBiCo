package ink.tooru.bicobico.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.*

internal enum class AudioBalance(val label: String) {
    OFF("关闭"), DYNAMIC("动态均衡"), NORMALIZE("响度归一化")
}

// The playback thread owns all envelope state. Link channels to preserve the stereo image.
internal class PcmGain(rate: Int, private val channels: Int, measuredI: Float?) {
    private val block = (rate / 50).coerceAtLeast(1)
    private val release = 1.0 - exp(-1.0 / (rate * .12))
    private val slew = 1.0 - exp(-1.0 / (rate * .012))
    private val fixed = measuredI?.let { 10.0.pow((-16.0-it)/20).coerceIn(.25,4.0) }
    private var mode = AudioBalance.OFF
    private var frames = 0
    private var energy = 0.0
    private var target = 1.0
    private var gain = 1.0
    private var limit = 1.0

    fun process(input: ByteBuffer, output: ByteBuffer, boost: Float, balance: AudioBalance) {
        if (mode != balance) {
            mode = balance
            frames = 0
            energy = 0.0
            target = if (mode == AudioBalance.NORMALIZE) fixed ?: 1.0 else 1.0
        }
        if (balance == AudioBalance.OFF && boost == 1f) {
            gain = 1.0
            limit = 1.0
            output.put(input)
            return
        }
        val adaptive = balance == AudioBalance.DYNAMIC || (balance == AudioBalance.NORMALIZE && fixed == null)
        val ceiling = if (balance == AudioBalance.OFF) 32766.0 else 27570.0
        while (input.remaining() >= channels * 2) {
            val pos = input.position()
            var peak = 0
            for (ch in 0 until channels) {
                val sample = input.getShort(pos + 2*ch).toInt()
                peak = max(peak,abs(sample))
                if (adaptive) energy += sample.toDouble()*sample
            }
            if (adaptive && ++frames == block) {
                val rms = sqrt(energy / (frames * channels)) / 32768
                frames = 0
                energy = 0.0
                // Gate silence. Without integrated metadata use slow RMS tracking.
                if (rms > .003) {
                    val desired = (.112 / rms).coerceIn(.25,4.0)
                    val weight = if (mode == AudioBalance.NORMALIZE) .008
                        else if (desired < target) .25 else .035
                    target += (desired-target)*weight
                }
            }
            gain += (boost*target-gain)*slew
            limit += (1-limit)*release
            if (peak*gain*limit > ceiling) limit = ceiling/(peak*gain)
            for (ch in 0 until channels) output.putShort((input.short*gain*limit).roundToInt().toShort())
        }
    }
}

internal class PlayerAudioProcessor(private val measuredI: Float?, val theater: Boolean = false) : BaseAudioProcessor() {
    @Volatile var cinema = Cinema()
    @Volatile var direction = CinemaDirection()
    private var encoder: CinemaEncoder? = null
    private var scratch = ByteBuffer.allocateDirect(0)
    @Volatile var boost = 1f
    @Volatile var balance = AudioBalance.OFF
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
            dsp.process(inputBuffer,output,boost,balance)
            output.flip()
            return
        }
        if (scratch.capacity() < size) scratch = ByteBuffer.allocateDirect(size).order(java.nio.ByteOrder.nativeOrder())
        scratch.clear()
        dsp.process(inputBuffer,scratch,boost,balance)
        scratch.flip()
        val output = replaceOutputBuffer(size / inputAudioFormat.bytesPerFrame * 8)
        field.encode(scratch,output,cinema,direction)
        output.flip()
    }
}
