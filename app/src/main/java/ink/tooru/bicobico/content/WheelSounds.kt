package ink.tooru.bicobico.content

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.pico.spatial.ui.platform.LocalAudioEffectPlayer
import com.pico.spatial.ui.platform.SpatialSoundEffect

// Use the headset's own effects on the media output so they remain audible during playback.
private class WheelSounds(private val context: Context) {
    private var pool: SoundPool? = null
    private val samples = mutableMapOf<WheelCue, Int>()
    private val ready = mutableSetOf<Int>()

    fun load() {
        val player = SoundPool.Builder().setMaxStreams(3).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ).build()
        pool = player
        player.setOnLoadCompleteListener { source, id, status ->
            if (source === pool && status == 0) ready.add(id)
            Log.i("WheelSound","sample=$id status=$status")
        }
        for (cue in WheelCue.entries) {
            val name = when (cue) {
                WheelCue.OPEN -> "Fx_Op_LongPress"
                WheelCue.LOCK -> "Fx_State_Selected"
                WheelCue.STEP -> "Fx_Op_DragScale"
            }
            samples[cue] = player.load("/product/media/audio/ui/$name.wav",1)
        }
    }

    fun play(cue: WheelCue): Boolean {
        if (Settings.System.getInt(context.contentResolver,Settings.System.SOUND_EFFECTS_ENABLED,1) == 0) return true
        val id = samples[cue] ?: return false
        if (id !in ready) return false
        val gain = if (cue == WheelCue.STEP) .75f else 1f
        val stream = pool?.play(id,gain,gain,1,0,1f) ?: 0
        Log.i("WheelSound","cue=$cue stream=$stream")
        return stream != 0
    }

    fun release() {
        pool?.release()
        pool = null
        ready.clear()
    }
}

@Composable
internal fun rememberWheelSound(enabled: Boolean): (WheelCue) -> Unit {
    val context = LocalContext.current.applicationContext
    val system = LocalAudioEffectPlayer.current
    val sounds = remember(context,enabled) { if (enabled) WheelSounds(context) else null }
    DisposableEffect(sounds) {
        sounds?.load()
        onDispose { sounds?.release() }
    }
    return remember(sounds,system) {
        { cue: WheelCue ->
            if (sounds != null && !sounds.play(cue)) {
                Log.i("WheelSound","Using system fallback for $cue")
                system.playSystem(when (cue) {
                    WheelCue.OPEN -> SpatialSoundEffect.OpLongPress
                    WheelCue.LOCK -> SpatialSoundEffect.StateSelected
                    WheelCue.STEP -> SpatialSoundEffect.OpDragScale
                })
            }
        }
    }
}
