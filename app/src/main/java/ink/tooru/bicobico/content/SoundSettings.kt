package ink.tooru.bicobico.content

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import ink.tooru.bicobico.player.SoundTuning
import kotlin.math.abs
import kotlin.math.roundToInt

// Keep the stored EQ keyed by frequency. Use listening cues for the visible labels.
private val equalizerBands = mapOf(
    31 to ("超低音" to "电影里的低沉震动，小型扬声器上可能不明显。"),
    63 to ("低音" to "底鼓和贝斯的低沉感。"),
    125 to ("鼓点力度" to "鼓点的冲击力和低音的饱满度。"),
    250 to ("中低音" to "声音的厚度，过多时容易发闷。"),
    500 to ("人声厚度" to "人声和乐器的圆润感。"),
    1000 to ("中音" to "对白和旋律的主体。"),
    2000 to ("人声清晰" to "让说话的字音更突出。"),
    4000 to ("中高音" to "增强咬字和弦乐细节，过多时容易刺耳。"),
    8000 to ("高音" to "影响镲片的亮度和人声齿音。"),
    16000 to ("空气感" to "高音尾部的轻盈感。")
)

@Composable
internal fun ManualTuning(sound: ModeSound) {
    val tone = sound.tuning
    Group("") {
        TuningHeader("音色","重置调音",sound::resetTone,
            "调整会保存为当前音频模式的自定义预设。重置调音会恢复原声并清除自定义均衡器。")
        ToneSlider("低音",tone.bass,0..100) { v -> sound.edit { it.copy(bass = v) } }
        ToneSlider("厚度",tone.warmth,-50..50) { v -> sound.edit { it.copy(warmth = v) } }
        ToneSlider("人声清晰度",tone.clarity,0..100) { v -> sound.edit { it.copy(clarity = v) } }
        ToneSlider("高频明亮度",tone.brightness,-50..50) { v -> sound.edit { it.copy(brightness = v) } }
        ToneSlider("立体声宽度",tone.width,0..150,default = SoundTuning.flat.width,
            hint = "仅对双声道生效，100% 保持原有宽度。") { v -> sound.edit { it.copy(width = v) } }
        ToneSlider("左右平衡",tone.pan,-100..100,when {
            tone.pan < 0 -> "左${abs(tone.pan)}%"
            tone.pan > 0 -> "右${tone.pan}%"
            else -> "居中"
        },defaultLabel = "居中") { v -> sound.edit { it.copy(pan = v) } }
        ToneSlider("虚拟低音",tone.virtualBass,0..100,hint = "用低频谐波增强小扬声器的低音听感。") { v -> sound.edit { it.copy(virtualBass = v) } }
        Setting("动态低音补偿",tone.dynamicBass,hint = "播放器音量较低时补充低音，遇到强音时减弱") { v ->
            sound.edit { it.copy(dynamicBass = v) }
        }
    }
    Group("") {
        TuningHeader("十段均衡器","重置均衡器",{
            sound.edit { it.copy(eq = SoundTuning.flatEq) }
        },"从低音到高音分别调整。0 dB 保持原声，正值提升，负值减弱。")
        SoundTuning.frequencies.forEachIndexed { i,hz ->
            val (name,tip) = equalizerBands.getValue(hz)
            val frequency = if (hz < 1000) "$hz Hz" else "${hz/1000} kHz"
            ToneSlider(name,tone.eq[i],-12..12,"${signed(tone.eq[i])} dB","$frequency · $tip",defaultLabel = "0 dB") { v ->
                sound.setBand(i,v)
            }
        }
    }
}

@Composable
private fun TuningHeader(name: String, resetLabel: String, reset: () -> Unit, hint: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),verticalAlignment = Alignment.CenterVertically) {
        SettingLabel(name,hint,Modifier.weight(1f).padding(start = 4.dp))
        Text(resetLabel,Modifier.target(reset).padding(8.dp,12.dp),color = pink,fontSize = 14.sp)
    }
}

private fun signed(value: Int) = if (value > 0) "+$value" else value.toString()

@Composable
private fun ToneSlider(name: String, value: Int, range: IntRange,
                       label: String = if (range.first < 0) "${signed(value)}%" else "$value%",
                       hint: String? = null, default: Int = 0,
                       defaultLabel: String = "$default%", change: (Int) -> Unit) {
    SliderSetting(name,value.toFloat(),range.first.toFloat()..range.last.toFloat(),label,if (hint == null) 84.dp else 104.dp,
        58.dp,hint,default.toFloat(),defaultLabel) { raw ->
        val next = raw.roundToInt().coerceIn(range)
        if (next != value) change(next)
    }
}
