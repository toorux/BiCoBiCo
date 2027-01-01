package ink.tooru.bicobico.player

import kotlin.math.*

// Slider units are percent, except for the graphic EQ (dB).
internal data class SoundTuning(
    val bass: Int = 0, val warmth: Int = 0, val clarity: Int = 0, val brightness: Int = 0,
    val width: Int = 100, val pan: Int = 0, val virtualBass: Int = 0,
    val dynamicBass: Boolean = false,
    val eq: List<Int> = flatEq,
    val dialogue: Int = 0, val punch: Int = 0
) {
    companion object {
        val frequencies = listOf(31,63,125,250,500,1000,2000,4000,8000,16000)
        val flatEq = List(frequencies.size) { 0 }
        val flat = SoundTuning()
    }
}

internal enum class SoundPreset(val label: String, val hint: String, val tuning: SoundTuning = SoundTuning.flat) {
    ORIGINAL("原声","不加调音效果，音量均衡单独设置"),
    REFERENCE("原版听感","实验预设，突出居中对白和鼓点起音。配合保留动态试听。",SoundTuning(
        bass=15,warmth=10,clarity=25,dialogue=20,punch=15
    )),
    WARM("醇厚","加厚中低频，保留对白细节",SoundTuning(
        bass=39,warmth=32,clarity=10,virtualBass=18,dynamicBass=true,
        // Leave more headroom for the upper bass on small speakers.
        eq=SoundTuning.frequencies.map { when (it) { 31 -> -2; 125 -> 1; else -> 0 } }
    )),
    CLEAR("通透","减少低中频堆积，提亮高频",SoundTuning(warmth=-14,clarity=32,brightness=22)),
    CINEMA("影院","加强低频冲击力，拉开左右声像",SoundTuning(bass=50,clarity=16,width=122,virtualBass=30)),
    ANIME("动漫","突出对白，减少背景声的遮盖",SoundTuning(warmth=-9,clarity=52,brightness=8,width=108)),
    MUSIC("音乐","轻微提升两端频段，保留动态",SoundTuning(bass=18,brightness=9,width=106)),
    CUSTOM("自定义","保留此模式上次手动调节的参数")
}

/** Filter state belongs to one playback stream. All channels stay in their decoded order. */
internal class SoundProcessor(private val rate: Int, private val channels: Int) {
    private val ramp = (rate*.012f).roundToInt().coerceAtLeast(1)
    private val previousFrame = FloatArray(channels)
    private var current: Filters? = null
    private var previous: Filters? = null
    private var remaining = 0

    fun configure(tuning: SoundTuning) {
        if (tuning == SoundTuning.flat) {
            current = null
            previous = null
            remaining = 0
        } else if (current?.settings != tuning) {
            previous = current
            current = Filters(tuning,rate,channels)
            remaining = ramp
        }
    }

    fun process(frame: FloatArray, volume: Float) {
        val active = current ?: return
        if (remaining > 0) {
            frame.copyInto(previousFrame)
            previous?.apply(previousFrame,volume)
        }
        active.apply(frame,volume)
        if (remaining > 0) {
            val oldWeight = remaining.toFloat()/ramp
            for (i in frame.indices) frame[i] += (previousFrame[i]-frame[i])*oldWeight
            if (--remaining == 0) previous = null
        }
    }

    private class Filters(val settings: SoundTuning, rate: Int, channels: Int) {
        private val dialogue = if (channels > 1 && settings.dialogue != 0)
            DialogueBalance(rate,channels,settings.dialogue) else null
        private val drums = if (settings.punch > 0) DrumAttack(rate,channels,settings.punch) else null
        private val filters = buildList {
            if (settings.bass != 0) add(Biquad.shelf(rate,channels,110,settings.bass*.065))
            if (settings.warmth != 0) add(Biquad.peak(channels,rate,235,settings.warmth*.10,.85))
            if (settings.clarity != 0 && rate > 6000) add(Biquad.peak(channels,rate,2550,settings.clarity*.055,.93))
            if (settings.brightness != 0 && rate > 14000)
                add(Biquad.shelf(rate,channels,6200,settings.brightness*.11,high=true))
            for ((index,hz) in SoundTuning.frequencies.withIndex()) {
                val db = settings.eq[index]
                if (db != 0 && hz < rate*.48) add(Biquad.peak(channels,rate,hz,db.toDouble(),1.4))
            }
        }.toTypedArray()
        private val bassBand = if (settings.virtualBass > 0 || settings.dynamicBass)
            Biquad.band(channels,rate,79.0,.95) else null
        private val harmonics = if (settings.virtualBass > 0) Biquad.band(channels,rate,170.0,.85) else null
        private val attack = (1-exp(-1.0/(rate*.003))).toFloat()
        private val left = 1f-max(0,settings.pan)*.01f
        private val right = 1f+min(0,settings.pan)*.01f
        private var bassLift = 0f

        fun apply(samples: FloatArray, volume: Float) {
            dialogue?.apply(samples)
            if (samples.size == 2 && settings.width != 100) {
                val mid = (samples[0]+samples[1])*.5f
                val side = (samples[0]-samples[1])*(settings.width*.005f)
                samples[0] = mid+side
                samples[1] = mid-side
            }
            // Bass compensation follows the player volume only.
            if (settings.dynamicBass) {
                val target = (1f-volume).coerceIn(0f,1f)
                bassLift += (target-bassLift)*attack
            }
            for (i in samples.indices) {
                var x = samples[i]
                if (bassBand != null) {
                    val low = bassBand.filter(i,x)
                    x += low*bassLift
                    // Full-wave rectification doubles the fundamental. Band-pass the
                    // result to remove DC and keep higher harmonics out of speech.
                    if (harmonics != null) x += harmonics.filter(i,abs(low))*settings.virtualBass*.012f
                }
                for (filter in filters) x = filter.filter(i,x)
                samples[i] = x
            }
            drums?.apply(samples)
            if (settings.pan != 0 && samples.size >= 2) {
                panPair(samples,0)
                // Keep center, LFE and rear center centered.
                when (samples.size) {
                    4 -> panPair(samples,2)
                    5 -> panPair(samples,3)
                    6,7 -> panPair(samples,4)
                    8 -> { panPair(samples,4); panPair(samples,6) }
                }
            }
        }

        private fun panPair(samples: FloatArray, start: Int) {
            samples[start] *= left
            samples[start+1] *= right
        }
    }
}
