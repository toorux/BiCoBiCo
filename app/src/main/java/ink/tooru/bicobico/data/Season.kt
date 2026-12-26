package ink.tooru.bicobico.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import kotlin.math.roundToInt

internal suspend fun Account.seasonInfo(source: Clip): JSONObject {
    require(source.season > 0 || source.episode > 0)
    val selector = if (source.episode > 0) "ep_id=${source.episode}" else "season_id=${source.season}"
    return read("/pgc/view/web/season?$selector")
}

internal fun JSONObject.episodeGroups() = buildList {
    val (extras, main) = optJSONArray("episodes").objects().partition {
        it.str("badge") in setOf("预告","预告片","花絮") || it.str("title").endsWith("预告")
    }
    if (main.isNotEmpty()) add("正片" to main)
    if (extras.isNotEmpty()) add("预告与花絮" to extras)
    for (section in optJSONArray("section").objects()) {
        add(section.str("title").ifBlank { "花絮" } to section.optJSONArray("episodes").objects())
    }
}

internal fun JSONObject.seasonStyles(): List<String> {
    val styles = optJSONArray("styles") ?: return emptyList()
    return (0 until styles.length()).mapNotNull {
        when (val value = styles.opt(it)) {
            is JSONObject -> value.str("name")
            is String -> value
            else -> null
        }?.takeIf(String::isNotBlank)
    }
}

internal data class SeasonRating(val score: Double, val count: Long) {
    val stars get() = (score / 2).roundToInt().coerceIn(1,5)
}

internal data class SeasonInfo(
    val id: Long, val media: Long, val title: String, val cover: String, val backdrop: String,
    val summary: String, val metadata: String, val rating: SeasonRating?, val actors: String, val staff: String,
    val seasons: List<Pair<Long,String>>, val groups: List<Pair<String,List<Clip>>>,
    val year: Int?, val type: Int
)

internal fun JSONObject.seasonEntries(): List<Clip> {
    val current = optLong("season_id")
    val entries = optJSONArray("seasons").objects().mapIndexedNotNull { index, item ->
        val id = item.optLong("season_id")
        if (id <= 0) return@mapIndexedNotNull null
        val type = item.optInt("season_type",optInt("type"))
        Clip(item.str("season_title").ifBlank { item.str("title").ifBlank { "第${index+1}部" } },
            item.optJSONObject("new_ep")?.str("index_show").orEmpty(),item.str("cover").secureUrl(),
            season = id,seasonType = type,cinema = type in setOf(2,3,5,7))
    }.distinctBy { it.season }
    if (current <= 0 || entries.any { it.season == current }) return entries
    return listOf(Clip(str("season_title").ifBlank { str("title") },"",str("cover").secureUrl(),
        season = current,seasonType = optInt("type"),cinema = optInt("type") in setOf(2,3,5,7))) + entries
}

// Keep the playback sequence within the selected group. Extras remain browseable
// without becoming the next episode after the last main feature.
internal fun seasonDetail(j: JSONObject, source: Clip): Detail {
    val season = j.optLong("season_id").takeIf { it > 0 } ?: source.season
    val type = j.optInt("type")
    val title = j.str("title").ifBlank { source.title }
    val summary = j.str("evaluate")
    val groups = j.episodeGroups().mapNotNull { (name,entries) ->
        val episodes = entries.filter { it.optLong("id") > 0 && it.optLong("cid") > 0 }.distinctBy { it.optLong("id") }
        if (episodes.isEmpty()) null else name to episodes
    }
    val index = groups.indexOfFirst { (_,episodes) ->
        source.episode == 0L || episodes.any { it.optLong("id") == source.episode }
    }
    if (index < 0) throw ServiceError("该内容尚未上线或暂不可播放")
    val playable = groups.map { (name,entries) ->
        name to entries.map { ep ->
            val label = ep.str("show_title").ifBlank {
                val number = ep.str("title")
                if (number.toIntOrNull() != null) "第${number}集" else number.ifBlank { name }
            }
            source.copy(season = season,seasonType = type,cinema = source.cinema || type in setOf(2,3,5,7),
                title = "$title · $label",bvid = ep.str("bvid"),episode = ep.optLong("id"),aid = ep.optLong("aid"),
                cid = ep.optLong("cid"),info = summary,author = ep.str("long_title"),duration = ep.optLong("duration") / 1000,
                cover = ep.str("cover").secureUrl(),
                historyMs = source.historyMs.takeIf { source.episode == ep.optLong("id") },
                localHistory = source.localHistory && source.episode == ep.optLong("id"),
                viewedAt = if (source.episode == ep.optLong("id")) source.viewedAt else 0L,
                videoAspect = ep.videoAspect() ?: source.videoAspect.takeIf { source.episode == ep.optLong("id") })
        }
    }
    val parts = playable[index].second
    return Detail(parts.first { source.episode == 0L || it.episode == source.episode },parts,
        VideoInfo(tags = j.seasonStyles()),
        episodeMarks = groups[index].second.associate { it.optLong("id") to seasonMarks(it) },
        seasons = j.seasonEntries(),episodeGroups = playable)
}

internal fun parseSeason(j: JSONObject, source: Clip): SeasonInfo = with(j) {
    val id = optLong("season_id").takeIf { it > 0 } ?: source.season
    val title = str("title").ifBlank { source.title }
    val groups = episodeGroups().mapNotNull { (name, items) ->
        val clips = items.mapNotNull episode@{ ep ->
            val episode = ep.optLong("id")
            if (episode <= 0) return@episode null
            val label = ep.str("title")
            val short = ep.str("show_title").removeSuffix(ep.str("long_title")).trim().ifBlank {
                if (label.toIntOrNull() != null) "第${label}集" else label.ifBlank { name }
            }
            Clip(short,ep.str("long_title"),ep.str("cover").secureUrl(),ep.str("bvid"),
                aid = ep.optLong("aid"),cid = ep.optLong("cid"),episode = episode,season = id,
                seasonType = optInt("type"),cinema = source.cinema || optInt("type") in setOf(2,3,5,7),
                duration = ep.optLong("duration") / 1000,badge = ep.str("badge"),videoAspect = ep.videoAspect(),
                historyMs = source.historyMs.takeIf { episode == source.episode },
                localHistory = source.localHistory && episode == source.episode,viewedAt = source.viewedAt)
        }.distinctBy { it.episode }
        if (clips.isEmpty()) null else name to clips
    }
    val seasons = optJSONArray("seasons").objects()
    val here = seasons.find { it.optLong("season_id") == id }
    val cover = str("cover").secureUrl().ifBlank { source.cover }
    val backdrop = listOf(str("bkg_cover"),here?.str("horizontal_cover_169").orEmpty(),
        here?.str("horizontal_cover_1610").orEmpty(),groups.firstOrNull()?.second?.firstOrNull()?.cover.orEmpty(),cover)
        .firstOrNull { it.isNotBlank() }.orEmpty().secureUrl()
    val meta = listOfNotNull(optJSONObject("publish")?.str("pub_time")?.take(4),
        optJSONArray("areas").objects().joinToString(" / ") { it.str("name") },
        seasonStyles().joinToString(" · "),optJSONObject("new_ep")?.str("index_show"),
        optJSONObject("stat")?.optLong("views")?.takeIf { it > 0 }?.let { countLabel(it) + "播放" })
    val rating = optJSONObject("rating")?.let { value ->
        val score = value.optDouble("score",0.0)
        if (score > 0 && score <= 10) SeasonRating(score,value.optLong("count")) else null
    }
    SeasonInfo(id,optLong("media_id"),title,cover,backdrop,str("evaluate"),
        meta.filter(String::isNotBlank).joinToString("    "),rating,str("actors"),str("staff"),
        seasonEntries().map { it.season to it.title },groups,
        optJSONObject("publish")?.str("pub_time")?.take(4)?.toIntOrNull(),optInt("type"))
}

internal data class Review(val id: Long,val name: String,val avatar: String,val title: String,
                           val body: String,val stars: Int,val time: String)
internal data class ReviewPage(val rows: List<Review>,val next: String?)

internal fun reviewPath(media: Long, long: Boolean, latest: Boolean, cursor: String?): String {
    require(media > 0)
    val kind = if (long) "long" else "short"
    val url = "https://api.bilibili.com/pgc/review/$kind/list".toHttpUrl().newBuilder()
        .addQueryParameter("media_id",media.toString()).addQueryParameter("ps","20")
        .addQueryParameter("sort",if (latest) "1" else "0")
        .apply { if (cursor != null) addQueryParameter("cursor",cursor) }
        .addQueryParameter("web_location","666.19").build()
    return url.encodedPath + "?" + url.encodedQuery
}

internal fun parseReviews(data: JSONObject): ReviewPage {
    val rows = data.optJSONArray("list").objects().map { row ->
        val author = row.optJSONObject("author")
        Review(row.optLong("review_id"),author?.str("uname").orEmpty(),author?.str("avatar").orEmpty().secureUrl(),
            row.str("title"),row.str("content"),(row.optInt("score") / 2).coerceIn(0,5),row.str("push_time_str"))
    }
    return ReviewPage(rows,data.str("next").takeIf { rows.isNotEmpty() && it.isNotBlank() && it != "0" })
}
