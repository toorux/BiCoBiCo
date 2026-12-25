package ink.tooru.bicobico.data

import android.text.Html
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Public, read-only guest endpoints. No shared credentials or parsing proxy. */
object Bili {
    private const val API = "https://api.bilibili.com"
    private const val LIVE = "https://api.live.bilibili.com"
    const val UA = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    // DASH playback uses the desktop web endpoint and matching media request profile.
    const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    val client = OkHttpClient.Builder().singleAttempt().addInterceptor(RequestMetrics).callTimeout(16, TimeUnit.SECONDS).build()

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", if (url.startsWith(LIVE)) WEB_UA else UA)
        .header("Referer", if (url.startsWith(LIVE)) "https://live.bilibili.com/" + url.substringAfter("gethistory?roomid=","") else "https://www.bilibili.com/").build()

    private val publicLimits = EndpointLimits()

    internal val assets = client.newBuilder().addInterceptor(AssetRetry).build()
    private val calls = ApiCalls()

    private suspend fun get(path: String): JSONObject {
        val request = request(if (path.startsWith("/")) API + path else path)
        publicLimits.check(request.url)
        return calls.execute(client,request,retry = "/webMain/getList" !in path) { publicLimits.check(request.url) }.use { response ->
            val after = response.header("Retry-After")
            if (!response.isSuccessful) {
                publicLimits.record(request.url,response.code,after)
                throw ServiceError("服务暂不可用 · HTTP ${response.code}",response.code)
            }
            val json = JSONObject(response.body?.string() ?: throw IOException())
            val code = json.optInt("code",-1)
            publicLimits.record(request.url,if (json.optJSONObject("data")?.str("v_voucher")?.isNotBlank() == true) -352 else code,after)
            if (code == -101) throw SignedOut()
            if (code != 0) throw ServiceError("请求失败（$code）",code)
            json
        }
    }

    private suspend fun liveRooms() = rooms(get("$LIVE/xlive/web-interface/v1/webMain/getList?platform=web")
        .getJSONObject("data").optJSONArray("recommend_room_list"))

    internal suspend fun schedule() = withContext(Dispatchers.IO) {
        seriesCalendar(get("/pgc/web/timeline?types=1,4&before=3&after=3").optJSONArray("result"))
    }

    internal suspend fun catalog(account: Account, channel: Channel, page: Int = 1, category: SeriesSort = SeriesSort.HOT): List<Clip> = withContext(Dispatchers.IO) {
        when (channel) {
            Channel.HOME -> error("Use Account.recommendations after restoring the session")
            Channel.HOT -> account.recommendationData("/x/web-interface/popular?ps=20&pn=$page")
                .optJSONArray("list").objects().mapNotNull(::video)
            Channel.LIVE -> liveRooms()
            Channel.SERIES -> {
                val filter = if (category == SeriesSort.FREE) "&season_status=1" else ""
                val path = "/pgc/season/index/result?season_type=${category.type}&type=1&order=${category.order}" +
                    "&sort=0&page=$page&pagesize=20$filter"
                seasonCards(account.recommendationData(path).optJSONArray("list"))
            }
            else -> emptyList()
        }.distinctBy { it.key }
    }

    internal suspend fun details(source: Clip, account: Account): Detail = withContext(Dispatchers.IO) {
        when {
            source.live -> {
                val j = account.web.read(RequestStage.ROOM,mapOf("room_id" to source.room.toString()))
                checkRoom(j)
                Detail(source.copy(room = j.optLong("room_id",source.room),mid = j.optLong("uid",source.mid),
                    title = j.str("title").ifBlank { source.title },views = j.optLong("online",source.views),
                    cover = j.str("user_cover").secureUrl().ifBlank { j.str("keyframe").secureUrl() }.ifBlank { source.cover },
                    info = Html.fromHtml(j.str("description"), Html.FROM_HTML_MODE_COMPACT)
                    .toString().trim(), tag = j.str("area_name")),
                    info = VideoInfo(avatar = source.face,tags = j.str("tags").split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }.distinct()))
            }
            source.episode > 0 || source.season > 0 -> {
                val selector = if (source.episode > 0) "ep_id=${source.episode}" else "season_id=${source.season}"
                val j = get("/pgc/view/web/season?$selector").getJSONObject("result")
                val episodes = j.optJSONArray("episodes").objects().filter { it.optLong("id") > 0 && it.optLong("cid") > 0 }
                val regular = episodes.filterNot { it.str("badge") in setOf("预告","花絮","预告片") }
                val parts = (if (source.episode == 0L) regular.ifEmpty { episodes } else episodes).map { ep ->
                    source.copy(season = j.optLong("season_id"),seasonType = j.optInt("type"),cinema = source.cinema || j.optInt("type") in setOf(2,3,5,7), title = j.str("title") + " · " + ep.str("show_title").ifBlank { "第${ep.str("title")}集" },
                        bvid = ep.str("bvid"), episode = ep.optLong("id"), aid = ep.optLong("aid"),
                        cid = ep.optLong("cid"), info = j.str("evaluate"), author = ep.str("long_title"), duration = ep.optLong("duration") / 1000,
                        cover = ep.str("cover").secureUrl(),
                        videoAspect = ep.videoAspect() ?: source.videoAspect.takeIf { source.episode == ep.optLong("id") })
                }
                Detail(parts.firstOrNull { source.episode == 0L || it.episode == source.episode }
                    ?: throw ServiceError("该内容尚未上线或暂不可播放"), parts,
                    VideoInfo(tags = j.optJSONArray("styles").objects().map { it.str("name") }.filter { it.isNotBlank() }),
                    episodeMarks = episodes.associate { it.optLong("id") to seasonMarks(it) })
            }
            else -> {
                ordinaryDetail(source,account.videoDetail(source.bvid,source.aid))
            }
        }
    }

    internal suspend fun related(account: Account, clip: Clip) = withContext(Dispatchers.IO) {
        when {
            clip.live -> liveRooms().filter { it.room != clip.room }
            clip.season > 0 -> {
                val response = get("/pgc/season/web/related/recommend?season_id=${clip.season}")
                val cards = response.optJSONObject("result") ?: response.optJSONObject("data")
                seasonCards(cards?.optJSONArray("season")).filterNot { it.season == clip.season }
            }
            else -> {
                val cards = account.recommendationData("/x/web-interface/archive/related?bvid=${clip.bvid}").optJSONArray("items")
                cards.objects().mapNotNull(::video).ifEmpty {
                    get("/x/web-interface/view/detail?bvid=${clip.bvid}").optJSONObject("data")
                        ?.optJSONArray("Related").objects().mapNotNull(::video)
                }.filterNot { it.bvid == clip.bvid }.distinctBy { it.key }
            }
        }
    }

    internal data class Sources(val tracks: List<Stream>, val reason: QualityReason? = null, val resumeMs: Long? = null)

    internal suspend fun playback(c: Clip, quality: Int, account: Account, progressive: Boolean = false,
                                  previousMarks: List<VideoMark> = emptyList()): Sources = withContext(Dispatchers.IO) {
        if (c.live) return@withContext Sources(listOf(account.livePlayback(c.room,quality)))
        vodPlayback(c,quality,account.videoWeb,account.videoUser,progressive,previousMarks)
    }

    internal suspend fun vodPlayback(c: Clip, quality: Int, owner: WebRequests, user: Profile?,
                                     progressive: Boolean, previousMarks: List<VideoMark>): Sources {
        var marks = previousMarks
        var resume: Long? = null
        var reason: QualityReason? = null
        var firstNetworkFailure: IOException? = null
        suspend fun formats(q: Int): JSONObject? {
            try {
                owner.checkSession()
                return if (c.episode == 0L) owner.videoFormats(c,q)
                else owner.episodeFormats(c,q).also { if (resume == null) resume = it.progress }.info
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
              catch (e: SignedOut) { throw e }
              catch (e: Exception) {
                reason = if (e is IOException || e.cause is IOException) QualityReason.NETWORK else QualityReason.API
                qualityEvent(q,null,null,requireNotNull(reason),user,(e as? ServiceError)?.status ?: 0)
                if (e !is IOException) throw e
                if (firstNetworkFailure == null) firstNetworkFailure = e
                return null
            }
        }
        if (!progressive) {
            val first = formats(quality)
            if (first == null && reason == QualityReason.NETWORK) throw firstNetworkFailure ?: IOException("播放地址请求失败")
            if (first != null && !first.usableFormats())
                throw ServiceError("当前内容需要会员权限或受版权保护")
            if (first != null && first.usableFormats()) {
                if (c.episode > 0) {
                    marks = streamMarks(first)
                    if (first.optJSONObject("dash")?.optJSONArray("video").objects().none { it.optInt("id") == quality })
                        first.restriction(quality,user)?.let { throw ServiceError(it.label) }
                }
                val missing = first.missingQuality(quality,user)
                val extra = missing?.let { formats(it) }?.takeIf { it.usableFormats() }
                if (missing != null && extra == null && reason == QualityReason.NETWORK)
                    throw firstNetworkFailure ?: IOException("画质地址请求失败")
                var rejected = false
                val choices = dashChoices(first,quality,extra) { track ->
                    deviceSupports(track).also { if (!it && track.optInt("id") == quality) rejected = true }
                }.map { it.copy(marks = marks) }
                if (choices.firstOrNull()?.quality == quality) return Sources(choices,resumeMs = resume)
                reason = if (rejected) QualityReason.DEVICE else first.restriction(quality,user)
                    ?: reason ?: QualityReason.MISSING
                qualityEvent(quality,null,choices.firstOrNull(),requireNotNull(reason),user)
                if (choices.isNotEmpty()) return Sources(choices,reason,resume)
                if (c.episode == 0L && (reason == QualityReason.LOGIN || reason == QualityReason.VIP))
                    throw ServiceError(requireNotNull(reason).label)
            } else if (reason == null) {
                reason = if (first == null) QualityReason.API else QualityReason.RESTRICTED
                qualityEvent(quality,null,null,requireNotNull(reason),user)
            }
        }
        owner.checkSession()
        return Sources(listOf(progressiveStream(c,quality,owner,marks)),reason,resume)
    }

    private suspend fun progressiveStream(c: Clip, quality: Int, owner: WebRequests, marks: List<VideoMark>): Stream {
        val body = if (c.episode == 0L) {
            owner.read(RequestStage.HTML5,mapOf("bvid" to c.bvid,"cid" to c.cid.toString(),
                "qn" to quality.toString(),"fnval" to "0","platform" to "html5"))
        } else owner.read(RequestStage.PGC_HTML,mapOf("ep_id" to c.episode.toString(),
            "cid" to c.cid.toString(),"qn" to quality.toString(),"fnval" to "1","platform" to "html5"))
            .also { checkEpisodeAccess(it) }
        if (body.optInt("is_preview") == 1 || body.optBoolean("is_preview") || body.optBoolean("is_drm") || body.optInt("is_drm") == 1)
            throw ServiceError("当前内容需要会员权限或受版权保护")
        val result = stream(body, false).copy(marks = (marks + streamMarks(body)).distinctBy { it.kind })
        val urls = streamCandidates(body)
        if (c.episode == 0L && result.length > 0) return result.copy(videoBackup = urls.drop(1))
        val check = client.newBuilder().callTimeout(5,TimeUnit.SECONDS).build()
        for (url in urls.take(4)) {
            val probe = request(url).newBuilder().header("Range", "bytes=0-0")
                .tag(RequestStage::class.java,RequestStage.VIDEO).build()
            try {
                val size = check.newCall(probe).consume { response ->
                    if (response.code in setOf(401,403,412,429,451) || !response.isSuccessful && response.header("Retry-After") != null)
                        throw ServiceError("媒体访问受限 · HTTP ${response.code}",response.code)
                    if (response.isSuccessful) {
                        val length = response.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                        if (response.code == 206) length ?: result.length else 0L
                    } else null
                }
                if (size != null) return result.copy(url = url,
                    videoBackup = if (c.episode == 0L) urls - url else emptyList(),length = size)
            } catch (_: IOException) { }
        }
        if (c.episode > 0) throw ServiceError("暂时无法连接片源，请换一集或重试")
        return result.copy(videoBackup = urls.drop(1))
    }

    suspend fun liveChat(room: Long) = withContext(Dispatchers.IO) {
        get("$LIVE/xlive/web-room/v1/dM/gethistory?roomid=$room").getJSONObject("data")
            .optJSONArray("room").objects().mapNotNull(::historicalChat)
    }

}

internal fun ordinaryDetail(source: Clip, j: JSONObject): Detail {
    val base = video(j) ?: throw ServiceError("视频已失效")
    val parts = j.optJSONArray("pages").objects().filter { it.optLong("cid") > 0 }.map { ep ->
        base.copy(title = ep.str("part"), cid = ep.optLong("cid"), duration = ep.optLong("duration"),
            videoAspect = ep.videoAspect() ?: base.videoAspect.takeIf { ep.optLong("cid") == base.cid })
    }
    val selected = parts.find { it.cid == source.cid }
    val cid = base.cid.takeIf { it > 0 } ?: parts.firstOrNull()?.cid ?: throw ServiceError("视频缺少分 P 信息")
    val main = base.copy(cid = cid,videoAspect = parts.firstOrNull { it.cid == cid }?.videoAspect ?: base.videoAspect)
    return Detail(if (parts.size > 1 && selected != null) selected else main, parts, videoInfo(j),creatorPlaylist(j,base))
}

internal suspend fun Account.details(source: Clip) = Bili.details(source,this)


internal suspend fun Account.videoTags(clip: Clip) = tagNames(web.read(RequestStage.TAGS,buildMap {
    put("bvid",clip.bvid)
    if (clip.cid > 0) put("cid",clip.cid.toString())
}).optJSONArray("items"))
