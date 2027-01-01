package ink.tooru.bicobico.content

import android.content.SharedPreferences
import androidx.compose.runtime.*
import ink.tooru.bicobico.player.AudioBalance
import ink.tooru.bicobico.player.AudioMode
import ink.tooru.bicobico.player.Cinema
import ink.tooru.bicobico.player.SoundPreset
import ink.tooru.bicobico.player.SoundTuning

private val defaultPreset = SoundPreset.ORIGINAL
private val defaultBalance = AudioBalance.PRESERVE

/** One set per output mode. Old shared balance and cinema values seed all modes. */
internal class ModeSound(private val mode: AudioMode, prefs: SharedPreferences) {
    private val prefix = "sound.${mode.name}."
    private val balanceName = prefs.getString(prefix+"balance",prefs.getString("audioBalance",null))
    var cinema by mutableStateOf(readCinema(prefs))
    var preset by mutableStateOf(SoundPreset.entries.firstOrNull {
        it.name == prefs.getString(prefix+"preset",null)
    } ?: defaultPreset)
        private set
    private var custom by mutableStateOf(readCustom(prefs))
    val tuning get() = if (preset == SoundPreset.CUSTOM) custom ?: SoundTuning.flat else preset.tuning
    var balance by mutableStateOf(AudioBalance.entries.firstOrNull { it.name == balanceName } ?: defaultBalance)
    val needsProcessing get() = balance.adjustsLevel || tuning != SoundTuning.flat

    fun select(next: SoundPreset) {
        if (next == SoundPreset.CUSTOM && custom == null) custom = tuning
        preset = next
    }

    fun edit(change: (SoundTuning) -> SoundTuning) {
        custom = change(tuning)
        preset = SoundPreset.CUSTOM
    }

    fun setBand(index: Int, gain: Int) = edit { tone ->
        tone.copy(eq = tone.eq.toMutableList().apply { set(index,gain) })
    }

    fun resetTone() = clearCustomTone(SoundPreset.ORIGINAL)

    private fun clearCustomTone(target: SoundPreset) {
        preset = target
        custom = null
    }

    fun reset() {
        clearCustomTone(defaultPreset)
        balance = defaultBalance
        cinema = Cinema()
    }

    private fun readCustom(prefs: SharedPreferences): SoundTuning? {
        if (!prefs.getBoolean(prefix+"custom",false)) return null
        fun value(key: String, range: IntRange, initial: Int = 0) =
            prefs.getInt(prefix+key,initial).coerceIn(range)
        return SoundTuning(
            bass = value("bass",0..100), warmth = value("warmth",-50..50),
            clarity = value("clarity",0..100), brightness = value("brightness",-50..50),
            width = value("width",0..150,100), pan = value("pan",-100..100),
            virtualBass = value("virtualBass",0..100),
            dynamicBass = prefs.getBoolean(prefix+"dynamicBass",false),
            eq = SoundTuning.frequencies.map { value("eq.$it",-12..12) },
            dialogue = value("dialogue",-100..100), punch = value("punch",0..100)
        )
    }

    private fun readCinema(prefs: SharedPreferences): Cinema {
        fun flag(key: String, fallback: Boolean) = prefs.getBoolean(prefix+key,prefs.getBoolean(key,fallback))
        fun level(key: String, fallback: Float) = prefs.getFloat(prefix+key,prefs.getFloat(key,fallback))
            .takeIf { it in 0f..1f } ?: fallback
        return Cinema().run { copy(
            enabled = flag("cinemaEnabled",enabled), width = level("cinemaWidth",width),
            surround = level("cinemaSurround",surround), dialogue = level("cinemaDialogue",dialogue),
            room = level("cinemaRoom",room), rear = level("cinemaRear",rear),
            height = level("cinemaHeight",height), bass = flag("cinemaBass",bass),
            contrast = flag("cinemaContrast",contrast), compensate = flag("cinemaCompensate",compensate)
        ) }
    }

    fun save(editor: SharedPreferences.Editor) = with(editor) {
        putString(prefix+"balance",balance.name)
        remove(prefix+"protectDynamics")
        putString(prefix+"preset",preset.name)
        putBoolean(prefix+"custom",custom != null)
        remove(prefix+"night")
        custom?.let { t ->
            putInt(prefix+"bass",t.bass)
            putInt(prefix+"warmth",t.warmth)
            putInt(prefix+"clarity",t.clarity)
            putInt(prefix+"brightness",t.brightness)
            putInt(prefix+"width",t.width)
            putInt(prefix+"pan",t.pan)
            putInt(prefix+"virtualBass",t.virtualBass)
            putBoolean(prefix+"dynamicBass",t.dynamicBass)
            putInt(prefix+"dialogue",t.dialogue)
            putInt(prefix+"punch",t.punch)
            SoundTuning.frequencies.forEachIndexed { i,hz -> putInt(prefix+"eq.$hz",t.eq[i]) }
        }
        if (mode.spatial) {
            putBoolean(prefix+"cinemaEnabled",cinema.enabled)
            putFloat(prefix+"cinemaWidth",cinema.width)
            putFloat(prefix+"cinemaSurround",cinema.surround)
            putFloat(prefix+"cinemaDialogue",cinema.dialogue)
            putFloat(prefix+"cinemaRoom",cinema.room)
            putBoolean(prefix+"cinemaBass",cinema.bass)
            putFloat(prefix+"cinemaRear",cinema.rear)
            putFloat(prefix+"cinemaHeight",cinema.height)
            putBoolean(prefix+"cinemaContrast",cinema.contrast)
            putBoolean(prefix+"cinemaCompensate",cinema.compensate)
        }
    }
}
