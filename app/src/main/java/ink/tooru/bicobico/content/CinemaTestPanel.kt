package ink.tooru.bicobico.content

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import ink.tooru.bicobico.player.Cinema
import kotlin.math.roundToInt

internal enum class FieldControl(
    val title: String, val hint: String,
    val value: (Cinema) -> Float,
    private val update: Cinema.(Float) -> Cinema
) {
    WIDTH("前方开角","左右前置音箱相对窗口中心的角度。",Cinema::width,{ copy(width = it) }),
    SURROUND("环绕强度","一起调节两侧和后方的环绕声。",Cinema::surround,{ copy(surround = it) }),
    REAR("后方增益","单独调整后方声音，100% 为原始增益。",Cinema::rear,{ copy(rear = it) }),
    HEIGHT("天空声道","调节上方虚拟音箱的反射声。",Cinema::height,{ copy(height = it) }),
    VOICE("人声增强","调节正前方的中置对白。",Cinema::dialogue,{ copy(dialogue = it) }),
    ROOM("房间混响","调节墙壁和天花板的反射声。",Cinema::room,{ copy(room = it) });

    fun label(mix: Cinema) = when (this) {
        WIDTH -> "±${mix.frontAngle.roundToInt()}°"
        REAR -> "${(mix.rearTrim*100).roundToInt()}%"
        else -> "${(value(mix)*100).roundToInt()}%"
    }

    fun sliderChange(opts: PlaybackOptions): (Float) -> Unit {
        val sound = opts.sound
        return { v ->
            // Merge with the latest mix and ignore releases after a mode change or disabling cinema.
            val mix = sound.cinema
            if (opts.sound === sound && mix.enabled) sound.cinema = mix.update(v)
        }
    }
}

@Composable
internal fun CinemaSliders(opts: PlaybackOptions) {
    val sound = opts.sound
    val mix = sound.cinema
    val defaults = remember(mix.enabled) { mix.defaultField() }
    for (control in FieldControl.entries) {
        val change = remember(opts,sound,control) { control.sliderChange(opts) }
        SliderSetting(control.title,control.value(mix),0f..1f,control.label(mix),nameWidth = 88.dp,hint = control.hint,
            default = control.value(defaults),defaultLabel = control.label(defaults),change = change)
    }
}

@Composable
internal fun ResetCinema(sound: ModeSound) {
    val mix = sound.cinema
    val defaults = remember(mix.enabled) { mix.defaultField() }
    var beforeReset by remember(sound) { mutableStateOf<Cinema?>(null) }
    val atDefault = mix == defaults
    LaunchedEffect(atDefault) { if (!atDefault) beforeReset = null }
    Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.End) {
        val undo = atDefault && beforeReset != null
        val action = if (!atDefault || undo) Modifier.target {
            if (undo) {
                beforeReset?.let { sound.cinema = it }
                beforeReset = null
            } else {
                beforeReset = sound.cinema
                sound.cinema = defaults
            }
        } else Modifier
        Text(if (undo) "撤销重置" else "重置声场",
            action.padding(horizontal = 8.dp,vertical = 12.dp),
            fontSize = 15.sp,color = if (atDefault && !undo) secondary else pink)
    }
}
