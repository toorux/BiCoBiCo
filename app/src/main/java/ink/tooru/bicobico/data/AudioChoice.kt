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
        for (item in regular) add(item.choice(if (item.optInt("id") == 30280 ||
            item.optInt("bandwidth") >= 160000) AudioQuality.HIGH else AudioQuality.NORMAL))
        for (d in dash) {
            d.optJSONObject("flac")?.optJSONObject("audio")?.let { add(it.choice(AudioQuality.HI_RES)) }
            d.optJSONObject("dolby")?.optJSONArray("audio").objects().forEach {
                add(it.choice(AudioQuality.DOLBY))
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
