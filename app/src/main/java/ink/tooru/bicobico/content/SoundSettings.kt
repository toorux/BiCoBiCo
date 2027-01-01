package ink.tooru.bicobico.content

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import ink.tooru.bicobico.player.AudioBalance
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
internal fun SoundSection(title: String, summary: String = "", content: @Composable () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(49.dp)
        .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
        .target { expanded = !expanded }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title,Modifier.weight(1f),color = primary,fontSize = 16.sp)
        if (summary.isNotEmpty()) Text(summary,color = secondary,fontSize = 14.sp)
        DropdownArrow(expanded)
    }
    if (expanded) content()
}

@Composable
internal fun ManualTuning(sound: ModeSound, hasLoudness: Boolean) {
    val tone = sound.tuning
    Group("") {
        DropdownSetting("音量均衡",sound.balance,AudioBalance.entries,{ it.label },hint = when (sound.balance) {
            AudioBalance.OFF -> "保持原有强弱和音量，只在峰值过高时限幅。"
            AudioBalance.PRESERVE -> "保持片源的强弱变化，不自动降低音量。音量过高时可能失真。"
            AudioBalance.DYNAMIC -> "减小对白与响亮片段之间的音量差。"
            AudioBalance.NORMALIZE -> if (hasLoudness) "按片源响度调整，目标 −16 LUFS。"
                else "片源未提供响度，按播放时的平均音量缓慢调整。"
        }) { sound.balance = it }
    }
    Group("") {
        TuningHeader("音色","重置调音",sound::resetTone,
            "按音频模式保存。重置会恢复原声并清除自定义均衡器，保留音量均衡选择。")
        ToneSlider("人声与背景",tone.dialogue,-100..100,when {
            tone.dialogue > 0 -> "人声 ${tone.dialogue}%"
            tone.dialogue < 0 -> "背景 ${abs(tone.dialogue)}%"
            else -> "均衡"
        },hint = "向右突出居中对白，向左突出背景。双声道按声像调整，无法完全分离人声和配乐。有中置声道时直接调整中置，单声道无效。",
            wideLabel = true,defaultLabel = "均衡") { v -> sound.edit { it.copy(dialogue = v) } }
        ToneSlider("鼓点冲击力",tone.punch,0..100,hint = "加强低频起音，保留鼓点间的强弱变化。0% 关闭。") { v ->
            sound.edit { it.copy(punch = v) }
        }
        ToneSlider("低音",tone.bass,0..100) { v -> sound.edit { it.copy(bass = v) } }
        ToneSlider("高频明亮度",tone.brightness,-50..50) { v -> sound.edit { it.copy(brightness = v) } }
    }
    Group("") {
        SoundSection("更多调音") {
            ToneSlider("厚度",tone.warmth,-50..50) { v -> sound.edit { it.copy(warmth = v) } }
            ToneSlider("人声清晰度",tone.clarity,0..100) { v -> sound.edit { it.copy(clarity = v) } }
            ToneSlider("立体声宽度",tone.width,0..150,default = SoundTuning.flat.width,
                hint = "仅对双声道生效，100% 保持原有宽度。") { v -> sound.edit { it.copy(width = v) } }
            ToneSlider("左右平衡",tone.pan,-100..100,when {
                tone.pan < 0 -> "左${abs(tone.pan)}%"
                tone.pan > 0 -> "右${tone.pan}%"
                else -> "居中"
            },defaultLabel = "居中") { v -> sound.edit { it.copy(pan = v) } }
            ToneSlider("虚拟低音",tone.virtualBass,0..100,hint = "用低频谐波增强小扬声器的低音听感。") { v -> sound.edit { it.copy(virtualBass = v) } }
            Setting("动态低音补偿",tone.dynamicBass,hint = "播放器音量较低时补充低音。") { v ->
                sound.edit { it.copy(dynamicBass = v) }
            }
        }
    }
    Group("") {
        val changed = tone.eq.count { it != 0 }
        SoundSection("十段均衡器",if (changed == 0) "平直" else "已调 $changed 段") {
            TuningHeader("频段增益","重置均衡器",{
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
                       hint: String? = null, wideLabel: Boolean = false, default: Int = 0,
                       defaultLabel: String = "$default%", change: (Int) -> Unit) {
    SliderSetting(name,value.toFloat(),range.first.toFloat()..range.last.toFloat(),label,if (hint == null) 84.dp else 104.dp,
        if (wideLabel) 78.dp else 58.dp,hint,default.toFloat(),defaultLabel) { raw ->
        val next = raw.roundToInt().coerceIn(range)
        if (next != value) change(next)
    }
}
