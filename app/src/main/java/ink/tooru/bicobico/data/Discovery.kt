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

internal suspend fun Account.followedLive(page: Int): List<Clip> {
    if (user == null) throw ServiceError("登录后可查看正在直播的关注主播")
    val data = liveRead(LIVE_FOLLOW,"page=$page&page_size=30&ignoreRecord=1&hit_ab=true")
    return rooms(data.optJSONArray("list")).distinctBy { it.room }
}

internal fun liveQualityLabel(q: Int) = when(q) {
    80 -> "流畅"
    150 -> "高清"
    250 -> "超清"
    400 -> "蓝光"
    10000 -> "原画"
    15000 -> "蓝光 HDR"
    20000 -> "4K"
    30000 -> "杜比"
    else -> "自动"
}

internal fun checkRoom(data: JSONObject) {
    fun flag(key: String) = data.optBoolean(key) || data.optInt(key) == 1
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
    val label get() = "${format.uppercase()} · ${codec.uppercase()}"
}

internal fun Stream.liveLine(index: Int): Stream {
    val line = liveLines[index]
    return copy(url = line.url,liveIndex = index,codecId = if (line.codec == "hevc") 12 else 7,
        videoBackup = liveLines.filterIndexed { i,_ -> i != index }.map { it.url })
}

internal fun Stream.nextLiveLine(failed: Set<Int>) =
    liveLines.indices.firstOrNull { it != liveIndex && it !in failed }

private fun liveAddress(host: String, base: String, extra: String): String? {
    val origin = host.secureUrl().trimEnd('/')
    val parsed = origin.toHttpUrlOrNull() ?: return null
    if (!parsed.isHttps || parsed.port != 443 || parsed.username.isNotEmpty() || parsed.password.isNotEmpty() ||
        parsed.encodedPath != "/" || parsed.query != null || parsed.fragment != null ||
        listOf(".bilivideo.com",".bilivideo.cn",".bilibili.com",".biliapi.net").none { parsed.host.endsWith(it) })
        return null
    if (!base.startsWith('/') || base.startsWith("//") || (extra.isNotEmpty() && !extra.startsWith('?') && !extra.startsWith('&'))) return null
    val raw = origin + base + extra
    val url = raw.toHttpUrlOrNull() ?: return null
    if (url.host != parsed.host || url.fragment != null) return null
    return raw
}

internal fun liveStream(data: JSONObject, requested: Int = 0, supports: (String) -> Boolean = { true }): Stream? {
    val play = data.optJSONObject("playurl_info")?.optJSONObject("playurl") ?: return null
    val labels = play.optJSONArray("g_qn_desc").objects().associate { it.optInt("qn") to it.str("desc") }
    val choices = mutableListOf<Pair<Int,LiveLine>>()
    val options = mutableSetOf<Int>()
    fun supported(q: Int) = q > 0 && q !in setOf(15000,30000) &&
        !labels[q].orEmpty().contains(Regex("杜比|HDR|全景",RegexOption.IGNORE_CASE))
    for (stream in play.optJSONArray("stream").objects()) {
        for (format in stream.optJSONArray("format").objects()) {
            val name = format.str("format_name")
            when (stream.str("protocol_name")) {
                "http_hls" -> if (name != "ts" && name != "fmp4") continue
                "http_stream" -> if (name != "flv") continue
                else -> continue
            }
            for (codec in format.optJSONArray("codec").objects()) {
                val type = codec.str("codec_name")
                // Media3 1.6.1's FLV video reader only accepts AVC.
                if (type != "avc" && (name == "flv" || type != "hevc") || !supports(type)) continue
                val qn = codec.optInt("current_qn")
                if (!supported(qn) || codec.optBoolean("is_drm")) continue
                val lines = codec.optJSONArray("url_info").objects().mapNotNull { info ->
                    liveAddress(info.str("host"),codec.str("base_url"),info.str("extra"))?.let { LiveLine(it,name,type) }
                }
                if (lines.isEmpty()) continue
                lines.forEach { choices.add(qn to it) }
                options.add(qn)
                val accepted = codec.optJSONArray("accept_qn") ?: JSONArray()
                for (i in 0 until accepted.length()) accepted.optInt(i).takeIf(::supported)?.let(options::add)
            }
        }
    }
    val ranked = choices.sortedWith(compareBy({ it.first != requested },{ it.second.codec != "avc" },
        { listOf("ts","fmp4","flv").indexOf(it.second.format) }))
    val qn = ranked.firstOrNull()?.first ?: return null
    val lines = ranked.filter { it.first == qn }.map { it.second }.distinctBy { it.url }
    return Stream(lines.first().url,qn,options.sortedDescending(),0,liveLines = lines,
        labels = options.associateWith { labels[it].orEmpty().ifBlank { liveQualityLabel(it) } }).liveLine(0)
}

internal suspend fun Account.livePlayback(room: Long, quality: Int): Stream {
    val fields = mapOf("room_id" to room.toString(),"protocol" to "0,1","format" to "0,1,2",
        "codec" to "0,1","qn" to (if (quality in setOf(15000,30000)) 10000 else quality).toString(),"platform" to "web","ptype" to "8","web_location" to "444.8")
    val data = web.read(RequestStage.LIVE,fields)
    checkRoom(data)
    return liveStream(data,quality,::liveDecoder) ?: run {
        RequestStage.LIVE.record(200,invalid = true)
        throw ServiceError("直播间没有设备支持的线路，请稍后重试")
    }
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
        read("/pgc/season/index/result?index_type=${category.index}&type=0&sort=0&page=$page&pagesize=24&$params")
    }
    return seasonCards(data.optJSONArray("list")).map { it.copy(cinema = true) }
}
