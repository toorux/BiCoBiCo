package ink.tooru.bicobico.data

import java.net.URLEncoder
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

internal const val LIVE_API = "https://api.live.bilibili.com"
internal const val LIVE_FOLLOW = "/xlive/web-ucenter/user/following"
internal const val LIVE_PLAY = "/xlive/web-room/v2/index/getRoomPlayInfo"
internal const val LIVE_INDEX = "/xlive/web-interface/v1/index/getList"
internal const val LIVE_HOME = "推荐"
internal const val LIVE_FOLLOWED = "我的关注"

internal fun liveGroups(data: JSONObject): Map<String,List<Clip>> {
    val groups = linkedMapOf<String,MutableList<Clip>>()
    val featured = rooms(data.optJSONArray("recommend_room_list")).toMutableList()
    for (module in data.optJSONArray("room_list").objects()) {
        val title = module.optJSONObject("module_info")?.str("title").orEmpty()
        val items = rooms(module.optJSONArray("list"))
        if (items.isEmpty()) continue
        if (title.isBlank() || title.contains("推荐")) featured.addAll(items)
        else groups.getOrPut(title) { mutableListOf() }.addAll(items)
    }
    // Interleave sections so the first screen never consists entirely of one category.
    val mixed = groups.values.flatMap { list -> list.withIndex() }.sortedBy { it.index }.map { it.value }
    return linkedMapOf(LIVE_HOME to (featured + mixed).distinctBy { it.room }) +
        groups.mapValues { (_,items) -> items.distinctBy { it.room } }
}

internal suspend fun Account.liveDirectory(): Map<String,List<Clip>> {
    val data = liveRead(LIVE_INDEX,"platform=web")
    return liveGroups(data).also {
        if (it[LIVE_HOME].isNullOrEmpty()) throw ServiceError("暂时没有可用的直播推荐")
    }
}

internal data class FollowedRooms(val items: List<Clip>,val count: Int?)

internal fun followedRooms(data: JSONObject): FollowedRooms {
    val live = data.optJSONArray("list").objects().filter { it.optInt("live_status") == 1 }
    return FollowedRooms(rooms(JSONArray(live)).distinctBy { it.room },data.str("live_count").toIntOrNull())
}

internal suspend fun Account.followedLive(page: Int): FollowedRooms {
    if (user == null) throw ServiceError("登录后可查看正在直播的关注主播")
    val data = liveRead(LIVE_FOLLOW,"page=$page&page_size=9&ignoreRecord=1&hit_ab=true")
    return followedRooms(data)
}

internal fun liveQualityLabel(q: Int) = when(q) {
    80 -> "流畅"
    150 -> "高清"
    250 -> "超清"
    400 -> "蓝光"
    10000 -> "原画"
    15000 -> "2K"
    25000 -> "4K 原画"
    20000 -> "4K"
    30000 -> "杜比"
    else -> "自动"
}

// H5 metadata is optional. The playback response separately decides live status and access.
internal fun liveDetail(source: Clip, data: JSONObject, plainText: (String) -> String): Detail {
    val room = data.optJSONObject("room_info") ?: JSONObject()
    val anchor = data.optJSONObject("anchor_info")?.optJSONObject("base_info")
    val tags = room.str("tags").split(',', '，').map { it.trim() }.filter(String::isNotEmpty).distinct()
        .ifEmpty { listOf(room.str("parent_area_name"),room.str("area_name")).filter(String::isNotBlank).distinct() }
    val clip = source.copy(
        room = room.optLong("room_id").takeIf { it > 0 } ?: source.room,
        mid = room.optLong("uid").takeIf { it > 0 } ?: source.mid,
        title = room.str("title").ifBlank { source.title },
        author = anchor?.str("uname").orEmpty().ifBlank { source.author },
        face = anchor?.str("face").orEmpty().secureUrl().ifBlank { source.face },
        cover = room.str("cover").secureUrl().ifBlank { room.str("keyframe").secureUrl() }.ifBlank { source.cover },
        info = room.str("description").takeIf(String::isNotBlank)?.let(plainText) ?: source.info,
        views = room.optLong("online",source.views),
        audience = data.optJSONObject("watched_show")?.str("text_large").orEmpty().ifBlank { source.audience },
        tag = room.str("area_name").ifBlank { source.tag }
    )
    return Detail(clip,info = VideoInfo(avatar = clip.face,tags = tags))
}

internal fun checkRoom(data: JSONObject) {
    fun flag(key: String) = data.optBoolean(key) || data.optInt(key) == 1
    if (flag("is_drm") || flag("area_limit") || flag("need_login") || flag("need_pay"))
        throw ServiceError("当前直播需要授权或受地区限制")
    if (flag("is_locked") || flag("encrypted") && !flag("pwd_verified"))
        throw ServiceError("直播间已锁定或需要验证")
    when (data.optInt("live_status",-1)) {
        1 -> Unit
        0 -> throw ServiceError("主播暂未开播")
        2 -> throw ServiceError("当前为轮播，暂不支持")
        else -> throw ServiceError("直播状态不可用")
    }
}

data class LiveLine(val url: String, val format: String, val codec: String) {
    val protocol get() = if (format == "flv") "http_stream" else "http_hls"
    val preference get() = "$protocol/$format/$codec"
    val label get() = "${format.uppercase()} · ${codec.uppercase()}"
}

internal fun Stream.liveLine(index: Int): Stream {
    val line = liveLines[index]
    return copy(url = line.url,liveIndex = index,codecId = when (line.codec) { "hevc" -> 12; "av1" -> 13; else -> 7 },
        videoBackup = liveLines.filterIndexed { i,_ -> i != index }.map { it.url })
}

internal fun Stream.nextLiveLine(failed: Set<Int>, changeFormat: Boolean = false): Int? {
    val current = liveLines.getOrNull(liveIndex) ?: return null
    return liveLines.indices.filter { it != liveIndex && it !in failed }.minByOrNull {
        val line = liveLines[it]
        when {
            changeFormat && line.format != current.format -> 0
            changeFormat && line.codec != current.codec -> 1
            changeFormat -> 2
            line.preference == current.preference -> 0
            else -> 1
        }
    }
}

private fun liveAddress(host: String, base: String, extra: String): String? {
    val origin = host.trim().secureUrl().trimEnd('/')
    if ('\\' in origin || origin.any { it.isWhitespace() }) return null
    val parsed = origin.toHttpUrlOrNull() ?: return null
    if (!parsed.isHttps || parsed.port != 443 || parsed.username.isNotEmpty() || parsed.password.isNotEmpty() ||
        parsed.encodedPath != "/" || parsed.query != null || parsed.fragment != null ||
        listOf(".bilivideo.com",".bilivideo.cn",".bilibili.com",".biliapi.net").none { parsed.host.endsWith(it) })
        return null
    // The service may split a signed query inside a parameter. Preserve the bytes exactly,
    // including an extra with no leading separator when the query already started.
    if (!base.startsWith('/') || base.startsWith("//") || '\\' in base ||
        ('?' !in base && extra.isNotEmpty() && !extra.startsWith('?'))) return null
    if (base.any { it.isWhitespace() } || extra.any { it.isWhitespace() }) return null
    val raw = origin + base + extra
    val url = raw.toHttpUrlOrNull() ?: return null
    if (url.host != parsed.host || url.fragment != null) return null
    return raw
}

internal class LiveAudit {
    var streams = 0
    var formats = 0
    var codecs = 0
    var incompatible = 0
    var qualities = 0
    var protected = 0
    var addresses = 0
    var accepted = 0
    override fun toString() = "streams=$streams badFormat=$formats badCodec=$codecs unsupported=$incompatible " +
        "badQuality=$qualities protected=$protected badAddress=$addresses accepted=$accepted"
}

internal fun liveStream(data: JSONObject, preference: String? = null,
                        audit: LiveAudit = LiveAudit(), supports: (String) -> Boolean = { true }): Stream? {
    val play = data.optJSONObject("playurl_info")?.optJSONObject("playurl") ?: return null
    val labels = play.optJSONArray("g_qn_desc").objects().associate { it.optInt("qn") to it.str("desc") }
    val choices = mutableListOf<Pair<Int,LiveLine>>()
    val options = mutableSetOf<Int>()
    for (stream in play.optJSONArray("stream").objects()) {
        audit.streams++
        for (format in stream.optJSONArray("format").objects()) {
            val name = format.str("format_name").trim().lowercase()
            val compatible = when (stream.str("protocol_name").trim().lowercase()) {
                "http_hls" -> name == "ts" || name == "fmp4"
                "http_stream" -> name == "flv"
                else -> false
            }
            if (!compatible) { audit.formats++; continue }
            for (codec in format.optJSONArray("codec").objects()) {
                if (codec.optBoolean("is_drm") || codec.optInt("is_drm") != 0) { audit.protected++; continue }
                val type = when (codec.str("codec_name").trim().lowercase()) {
                    "h264","avc1" -> "avc"
                    "h265","hvc1","hev1" -> "hevc"
                    "av01" -> "av1"
                    else -> codec.str("codec_name").trim().lowercase()
                }
                // Media3's FLV reader needs AVC. Only fragmented MP4 carries AV1 here.
                if (type != "avc" && !(type == "hevc" && name != "flv" || type == "av1" && name == "fmp4")) {
                    audit.codecs++
                    continue
                }
                if (!supports(type)) { audit.incompatible++; continue }
                val qn = codec.optInt("current_qn")
                if (qn <= 0) { audit.qualities++; continue }
                val lines = codec.optJSONArray("url_info").objects().mapNotNull { info ->
                    val url = liveAddress(info.str("host"),codec.str("base_url"),info.str("extra"))
                    if (url == null) audit.addresses++
                    url?.let { LiveLine(it,name,type) }
                }
                if (lines.isEmpty()) continue
                lines.forEach { choices.add(qn to it) }
                options.add(qn)
                val accepted = codec.optJSONArray("accept_qn") ?: JSONArray()
                for (i in 0 until accepted.length()) accepted.optInt(i).takeIf { it > 0 }?.let(options::add)
            }
        }
    }
    // Keep server order among playable lines after applying the saved protocol/format/codec.
    val ranked = choices.sortedBy { it.second.preference != preference }
    val qn = ranked.firstOrNull()?.first ?: return null
    val lines = ranked.filter { it.first == qn }.map { it.second }.distinctBy { it.url }
    audit.accepted = lines.size
    return Stream(lines.first().url,qn,options.sortedDescending(),0,liveLines = lines,
        labels = options.associateWith { labels[it].orEmpty().ifBlank { liveQualityLabel(it) } }).liveLine(0)
}

internal fun liveFields(room: Long, quality: Int, compatible: Boolean) = buildMap {
    put("room_id",room.toString())
    put("protocol","0,1")
    put("format","0,1,2")
    put("codec",if (compatible) "0" else "0,1,2")
    if (quality > 0 && !compatible) put("qn",quality.toString())
    put("platform","web")
    put("ptype","8")
    put("web_location","444.8")
    if (!compatible) {
        put("dolby","5")
        put("panorama","1")
    }
}

internal suspend fun Account.livePlayback(room: Long, quality: Int): Stream {
    val owner = web
    for (compatible in listOf(false,true)) {
        val data = owner.read(RequestStage.LIVE,liveFields(room,quality,compatible))
        checkRoom(data)
        val audit = LiveAudit()
        val result = liveStream(data,livePreference,audit,::liveDecoder)
        android.util.Log.i("BiCoBiCo","Live compatible=$compatible requested=$quality actual=${result?.quality} $audit")
        if (result != null) return result
        RequestStage.LIVE.record(200,invalid = true)
        if (audit.protected > 0) throw ServiceError("直播内容受保护")
        if (audit.streams == 0) throw ServiceError("直播间未返回媒体流，请稍后刷新")
        if (audit.incompatible + audit.codecs + audit.formats == 0) break
    }
    throw ServiceError("直播间没有设备支持的线路，请稍后重试")
}

internal enum class CinemaCategory(val label: String,val index: Int) {
    ALL("全部",102), MOVIE("电影",2), TV("电视剧",5), DOCUMENTARY("纪录片",3), SHOW("综艺",7), FOLLOW("我的追剧",-1)
}

internal data class FilterOption(val id: String,val label: String)
internal data class CinemaFilter(val field: String,val label: String,val values: List<FilterOption>)

internal fun cinemaFilters(data: JSONObject): List<CinemaFilter> = buildList {
    val order = data.optJSONArray("order").objects().map { FilterOption(it.str("field"),it.str("name")) }
    if (order.isNotEmpty()) add(CinemaFilter("order","排序",order))
    for (item in data.optJSONArray("filter").objects()) {
        val field = item.str("field")
        if (!field.matches(Regex("[a-z_]+"))) continue
        val values = item.optJSONArray("values").objects().map { FilterOption(it.str("keyword"),it.str("name")) }
            .filter { it.id.isNotEmpty() && it.label.isNotEmpty() }
        if (values.isNotEmpty()) add(CinemaFilter(field,item.str("name"),values))
    }
}

internal suspend fun Account.cinemaPage(category: CinemaCategory, filters: Map<String,String>, page: Int): List<Clip> {
    val data = if (category == CinemaCategory.FOLLOW) {
        val me = user ?: throw ServiceError("登录后可查看我的追剧")
        get("/x/space/bangumi/follow/list?type=2&vmid=${me.id}&pn=$page&ps=24")
    } else {
        val params = (mapOf("order" to "2") + filters).entries.joinToString("&") {
            it.key + "=" + URLEncoder.encode(it.value,"UTF-8")
        }
        recommendationData("/pgc/season/index/result?index_type=${category.index}&type=0&sort=0&page=$page&pagesize=24&$params")
    }
    return seasonCards(data.optJSONArray("list")).map { it.copy(cinema = true) }
}
