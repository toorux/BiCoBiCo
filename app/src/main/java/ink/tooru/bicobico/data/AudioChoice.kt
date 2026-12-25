package ink.tooru.bicobico.data

import org.json.JSONObject

enum class AudioQuality(val label: String) {
    AUTO("自动"), NORMAL("普通"), HIGH("高品质"), HI_RES("Hi-Res"), DOLBY("杜比")
}

data class AudioChoice(val quality: AudioQuality, val url: String,
    val backups: List<String>, val bitrate: Int)

internal fun List<JSONObject>.audioChoices(): List<AudioChoice> {
    val dash = mapNotNull { it.optJSONObject("dash") }
    val regular = dash.flatMap { it.optJSONArray("audio").objects() }
        .filter { it.mediaUrl().isNotEmpty() }.sortedByDescending { it.optInt("bandwidth") }
    fun JSONObject.choice(q: AudioQuality) = AudioChoice(q,mediaUrl(),backups(),optInt("bandwidth",-1))
    return buildList {
        for (item in regular) {
            val codec = item.optString("codecs").lowercase()
            val id = item.optInt("id")
            add(item.choice(when {
                codec.startsWith("flac") || id == 30251 -> AudioQuality.HI_RES
                codec.startsWith("ec-3") || codec.startsWith("eac3") || id == 30250 -> AudioQuality.DOLBY
                id == 30280 -> AudioQuality.HIGH
                id == 30216 || id == 30232 -> AudioQuality.NORMAL
                item.optInt("bandwidth") >= 160000 -> AudioQuality.HIGH
                else -> AudioQuality.NORMAL
            }))
        }
        for (d in dash) {
            for ((key,quality) in listOf("flac" to AudioQuality.HI_RES,"dolby" to AudioQuality.DOLBY)) {
                val section = d.optJSONObject(key) ?: continue
                section.optJSONObject("audio")?.let { add(it.choice(quality)) }
                section.optJSONArray("audio").objects().forEach { add(it.choice(quality)) }
            }
        }
    }.filter { it.url.isNotEmpty() }.distinctBy { it.url }
}

internal fun Stream.selectAudio(preference: AudioQuality, standardOnly: Boolean = false): Stream {
    val regular = audioTracks.filter { it.quality == AudioQuality.NORMAL || it.quality == AudioQuality.HIGH }
    val target = if (preference == AudioQuality.AUTO) AudioQuality.HI_RES else preference
    val selected = (if (standardOnly) null else audioTracks.firstOrNull { it.quality == target })
        ?: regular.firstOrNull() ?: audioTracks.firstOrNull() ?: return this
    return copy(audio = selected.url,audioBackup = selected.backups,audioBitrate = selected.bitrate)
}

internal val Stream.playingAudio get() = audioTracks.firstOrNull { it.url == audio }?.quality

// The preference survives across videos. Only present tracks playable on this device for this stream.
internal val Stream.audioOptions: List<AudioQuality>
    get() = AudioQuality.entries.filter { q -> q == AudioQuality.AUTO || audioTracks.any { it.quality == q } }

internal fun Stream.audioSelection(preferred: AudioQuality): AudioQuality =
    if (preferred == playingAudio) preferred else AudioQuality.AUTO

internal fun Stream.audioLabel(quality: AudioQuality): String {
    val bitrate = audioTracks.firstOrNull { it.quality == quality }?.bitrate ?: -1
    return if (bitrate >= 1000) "${quality.label} · ${bitrate/1000} kbps" else quality.label
}

internal fun Stream.audioStatus(preferred: AudioQuality, ready: Boolean): String {
    val current = playingAudio ?: return "当前片源为合并音轨，不能单独切换"
    val label = audioLabel(current)
    if (!ready) return "正在加载音轨 · $label"
    val reason = when {
        preferred == AudioQuality.AUTO || preferred == current -> ""
        preferred in unsupportedAudio -> "设备不支持${preferred.label}解码，"
        preferred !in audioOptions -> "片源未提供${preferred.label}，"
        else -> "已回退，"
    }
    return "${reason}当前音轨 · $label"
}
