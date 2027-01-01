package ink.tooru.bicobico.player

import kotlin.math.*

/** Work on decoded channels, before any Ambisonic encoding. */
internal class DialogueBalance(rate: Int, channels: Int, amount: Int) {
    // Match CinemaEncoder's channel layouts. Quad has no discrete center.
    private val center = channels == 3 || channels >= 5
    private val focus = min(1550,rate/4)
    private val voice = Biquad.peak(1,rate,focus,amount*(if (center) .075 else .06),.56)
    private val background = if (center) null else Biquad.peak(1,rate,focus,-amount*.06,.56)

    fun apply(frame: FloatArray) {
        if (background == null) {
            frame[2] = voice.filter(0,frame[2])
            return
        }
        val mid = voice.filter(0,(frame[0]+frame[1])*.5f)
        val side = background.filter(0,(frame[0]-frame[1])*.5f)
        frame[0] = mid+side
        frame[1] = mid-side
    }
}

/** Accentuate only the leading edge of low-frequency hits. The fast/slow
 * ratio is level independent, so louder hits retain their relative weight. */
internal class DrumAttack(rate: Int, channels: Int, amount: Int) {
    private val band = Biquad.band(channels,rate,105.0,.86)
    private val low = FloatArray(channels)
    private val strength = amount*.006f
    // Hold across successive half-cycles down to ~35 Hz. Otherwise the
    // detector treats every crest of a sustained bass note as a new hit.
    private val holdFrames = (rate*.015f).roundToInt()
    private var hold = 0
    private val fastDecay = exp(-1.0/(rate*.012)).toFloat()
    private val slowDecay = exp(-1.0/(rate*.075)).toFloat()
    private val follow = (1-exp(-1.0/(rate*.018))).toFloat()
    private val smooth = (1-exp(-1.0/(rate*.0015))).toFloat()
    private var fast = 0f
    private var slow = 0f
    private var lift = 0f

    fun apply(frame: FloatArray) {
        var peak = 0f
        for (ch in frame.indices) {
            low[ch] = band.filter(ch,frame[ch])
            peak = max(peak,abs(low[ch]))
        }
        if (peak >= fast) {
            fast = peak
            hold = holdFrames
        } else if (hold > 0) hold--
        else fast *= fastDecay
        slow = if (fast > slow) slow+(fast-slow)*follow else slow*slowDecay
        val edge = ((fast-slow)/max(64f,fast)).coerceIn(0f,1f)
        lift += (strength*edge-lift)*smooth
        for (ch in frame.indices) frame[ch] += low[ch]*lift
    }
}
