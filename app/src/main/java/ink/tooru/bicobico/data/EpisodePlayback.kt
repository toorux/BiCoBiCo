package ink.tooru.bicobico.data

import org.json.JSONObject

internal data class EpisodeFormats(val info: JSONObject, val progress: Long?)

private fun JSONObject.marked(key: String) = optBoolean(key) || optInt(key) == 1

internal fun checkEpisodeAccess(data: JSONObject) {
    val reason = data.optJSONObject("not_playable_reason")
    val code = reason?.optInt("code") ?: 0
    val message = reason?.str("message").orEmpty()
    val error = when {
        data.marked("is_drm") || data.optJSONObject("arc")?.marked("is_drm") == true ||
            message.contains("DRM",true) -> "该内容受 DRM 保护，当前播放器无法播放"
        data.marked("area_limit") || "地区" in message || "区域" in message -> "当前地区不可播放该内容"
        data.marked("need_login") || "登录" in message || code == -101 -> "请登录后播放该内容"
        data.marked("is_preview") || data.marked("need_pay") || data.marked("need_vip") ||
            listOf("付费","会员","购买","充电").any { it in message } -> "该内容需要付费或会员权限"
        "版权" in message -> "因版权限制，当前内容不可播放"
        code in setOf(412,429,-412,-352) -> "访问受限，请稍后重试"
        reason != null && (code != 0 || message.isNotBlank()) -> "当前内容不可播放"
        else -> return
    }
    throw ServiceError(if (code == 0) error else "$error（$code）",code)
}

internal fun episodeFormats(data: JSONObject): EpisodeFormats? {
    checkEpisodeAccess(data)
    val info = data.optJSONObject("video_info") ?: return null
    checkEpisodeAccess(info)
    val progress = data.optJSONObject("watch_progress") ?: data.optJSONObject("play_view_business_info")
        ?.optJSONObject("user_status")?.optJSONObject("watch_progress")
    val ms = progress?.optLong("current_watch_progress",progress.optLong("current_progress",-1L))
    return EpisodeFormats(info,ms?.takeIf { it > 0 })
}

internal suspend fun WebRequests.episodeFormats(clip: Clip, quality: Int): EpisodeFormats {
    val fields = mapOf("ep_id" to clip.episode.toString(),"cid" to clip.cid.toString(),
        "qn" to quality.toString(),"fnval" to "4048","fnver" to "0","fourk" to "1")
    val common = fields + playContext + buildMap {
        if (clip.season > 0) put("season_id",clip.season.toString())
        if (clip.bvid.isNotBlank()) put("bvid",clip.bvid)
    }
    val ogv = common + buildMap {
        put("biz_type","ogv")
        put("scene","normal")
        put("from_client","BROWSER")
        put("drm_tech_type","0")
        put("app_id","100")
    }
    // Only a successful, unrestricted envelope without video_info may use the old Web API.
    return episodeFormats(read(RequestStage.OGV,ogv))
        ?: episodeFormats(read(RequestStage.PGC,common))
        ?: throw ServiceError("影视播放信息缺失")
}
