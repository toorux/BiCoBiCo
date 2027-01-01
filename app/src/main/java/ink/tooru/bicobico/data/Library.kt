package ink.tooru.bicobico.data

import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrl

internal enum class Shelf(val label: String) {
    SPACE("我的动态"), MESSAGES("我的消息"), SETTINGS("设置"), PROFILE("个人主页"), BLOCKED("黑名单"), HISTORY("观看历史"), FAVORITES("我的收藏"), LATER("稍后再看"),
    SERIES("我的追番"), FOLLOWING("我的关注"), FANS("我的粉丝"), LOCAL("本机历史"), FEED("关注动态")
}
internal data class Destination(val shelf: Shelf, val id: Long = 0, val title: String = shelf.label)
internal data class Entry(val title: String, val subtitle: String, val image: String,
    val clip: Clip? = null, val destination: Destination? = null, val link: String? = null,
    val post: Post? = null, val historyKid: String? = null)
internal data class Page(val entries: List<Entry>, val next: String? = null, val notice: String? = null)

private fun JSONObject.ownerName() = optJSONObject("upper")?.str("name")
    ?: optJSONObject("owner")?.str("name") ?: str("author_name")

internal fun archive(j: JSONObject): Entry? {
    val history = j.optJSONObject("history")
    val bvid = history?.str("bvid") ?: j.str("bvid")
    val episode = history?.optLong("epid") ?: 0
    val business = history?.str("business")
    val kid = j.opt("kid")?.toString()?.toLongOrNull()?.takeIf { it > 0 }
    val room = if (business == "live") history.optLong("oid") else 0L
    // PiliPlus HistoryController._onDelete uses the top-level kid, never the cursor oid.
    val historyKid = if (kid != null && business != null && historyBusiness.matches(business)) "${business}_$kid" else null
    if (!bvid.startsWith("BV") && episode <= 0 && room <= 0) return null
    val clip = Clip(j.str("title"), j.ownerName(), j.str("cover").ifBlank { j.str("pic") }.secureUrl(),
        bvid, aid = history?.optLong("oid") ?: j.optLong("aid", j.optLong("id")),
        season = if (business == "pgc") kid ?: 0L else 0L,
        viewedAt = if (history != null) j.optLong("view_at") else 0,
        published = j.optLong("pubdate",j.optLong("pubtime")),
        explicitPart = history != null, historyMs = if (history != null && j.has("progress")) j.optLong("progress")*1000 else null,
        cid = history?.optLong("cid") ?: j.optLong("cid"), episode = episode, room = room,
        duration = j.optLong("duration"), views = j.optJSONObject("stat")?.optLong("view") ?: j.optJSONObject("cnt_info")?.optLong("play") ?: 0,
        mid = (j.optJSONObject("upper") ?: j.optJSONObject("owner"))?.optLong("mid") ?: j.optLong("author_mid"),
        danmaku = (j.optJSONObject("stat") ?: j.optJSONObject("cnt_info"))?.optLong("danmaku", -1)?.takeIf { it >= 0 })
    return Entry(clip.title, clip.author, clip.cover, clip, historyKid = historyKid)
}

// A comma separates multiple deletions on the wire. Accept only one business token.
private val historyBusiness = Regex("[a-zA-Z0-9-]+")

data class Picture(val url: String, val aspect: Float)
internal data class Post(
    val id: String, val author: String, val avatar: String, val time: String, val timestamp: Long,
    val action: String, val text: String, val pictures: List<Picture>, val video: Clip?,
    val duration: String, val article: String, val original: Post?,
    val shares: Long?, val comments: Long?, val likes: Long?,
    val mid: Long, val type: String, val opus: Boolean, val commentId: Long = 0, val commentType: Int = 0,
    val emotes: Map<String,String> = emptyMap(),
    val liked: Boolean = false
) {
    val submission get() = id.startsWith("upload:")
    fun withLike(value: Boolean): Post {
        val count = likes ?: return this
        if (liked == value) return this
        return copy(liked = value, likes = if (value) count + 1 else (count - 1).coerceAtLeast(0))
    }
    val link get() = if (submission) video?.page.orEmpty() else "https://t.bilibili.com/$id"
}

private fun livePostClip(major: JSONObject, author: String, mid: Long): Clip? {
    val content = major.optJSONObject("live_rcmd")?.opt("content")
    val payload = when (content) {
        is JSONObject -> content
        is String -> try { JSONObject(content) } catch (_: org.json.JSONException) { null }
        else -> null
    }
    val room = payload?.optJSONObject("live_play_info") ?: major.optJSONObject("live") ?: return null
    val id = room.optLong("room_id", room.optLong("roomid", room.optLong("id")))
    if (id <= 0) return null
    return Clip(room.str("title").ifBlank { "${author}的直播间" }, author,
        room.str("cover").ifBlank { room.str("keyframe") }.secureUrl(),
        room = id, mid = room.optLong("uid", mid))
}

private fun parsePost(j: JSONObject, quoted: Boolean = false): Post? {
    val id = j.str("id_str").takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } } ?: return null
    val modules = j.optJSONObject("modules") ?: return null
    val author = modules.optJSONObject("module_author") ?: return null
    val body = modules.optJSONObject("module_dynamic") ?: return null
    val major = body.optJSONObject("major")
    val by = author.str("name")
    val season = major?.optJSONObject("ugc_season")
    val isCollection = season != null || j.str("type") == "DYNAMIC_TYPE_UGC_SEASON"
    // A collection's module_author.mid can identify the collection, not a user.
    val mid = when (author.str("type")) {
        "AUTHOR_TYPE_NORMAL" -> author.optLong("mid")
        "" -> if (isCollection) 0L else author.optLong("mid") // Older feeds omit the author type.
        else -> 0L
    }
    val archive = season ?: major?.optJSONObject("archive")
    val video = archive?.let {
        val aid = it.optLong("aid")
        val bvid = it.str("bvid").takeIf { id -> id.startsWith("BV") && id.length > 2 }
            ?: (if (isCollection) aidToBvid(aid) else null) ?: return@let null
        Clip(it.str("title"), by, it.str("cover").secureUrl(), bvid, aid = aid, mid = mid)
    }
    val live = major?.let { livePostClip(it, by, mid) }
    val pgc = major?.optJSONObject("pgc")
    val episode = pgc?.takeIf { it.optLong("epid") > 0 }?.let {
        Clip(it.str("title"), by, it.str("cover").secureUrl(), episode = it.optLong("epid"))
    }
    val pictures = major?.optJSONObject("draw")?.optJSONArray("items").objects().mapNotNull {
        val url = it.str("src").secureUrl().ifBlank { return@mapNotNull null }
        Picture(url, it.optInt("width", 1).coerceAtLeast(1).toFloat() / it.optInt("height", 1).coerceAtLeast(1))
    }
    val stats = modules.optJSONObject("module_stat")
    fun metric(key: String) = stats?.optJSONObject(key)?.optLong("count", -1)?.takeIf { it >= 0 }
    val original = if (quoted) null else j.optJSONObject("orig")?.let { parsePost(it, true) }
    val caption = body.optJSONObject("desc")?.str("text").orEmpty()
        .ifBlank { major?.optJSONObject("opus")?.optJSONObject("summary")?.str("text").orEmpty() }
    val article = major?.optJSONObject("article")?.str("title")
        ?: major?.optJSONObject("opus")?.str("title").orEmpty()
    val images = pictures.ifEmpty {
        major?.optJSONObject("opus")?.optJSONArray("pics").objects().mapNotNull {
            val url = it.str("url").secureUrl().ifBlank { return@mapNotNull null }
            Picture(url, it.optInt("width", 1).coerceAtLeast(1).toFloat() / it.optInt("height", 1).coerceAtLeast(1))
        }
    }
    return Post(id, by, author.str("face").secureUrl(), author.str("pub_time"), author.optLong("pub_ts"),
        author.str("pub_action"), caption, images, video ?: episode ?: live,
        if (live != null) "直播间" else archive?.str("duration_text").orEmpty(),
        article, original, metric("forward"), metric("comment"), metric("like"),
        mid, j.str("type"), major?.has("opus") == true,
        j.optJSONObject("basic")?.optLong("comment_id_str") ?: 0,
        j.optJSONObject("basic")?.optInt("comment_type") ?: 0,
        (body.optJSONObject("desc") ?: major?.optJSONObject("opus")?.optJSONObject("summary"))
            ?.optJSONArray("rich_text_nodes").objects().mapNotNull { node ->
                val emote = node.optJSONObject("emoji") ?: return@mapNotNull null
                val name = node.str("text").ifBlank { emote.str("text") }
                val url = emote.str("icon_url").secureUrl()
                if (name.isBlank() || url.isBlank()) null else name to url
            }.toMap(), liked = stats?.optJSONObject("like")?.optBoolean("status") == true)
}

internal enum class PostFilter(val label: String) {
    ALL("全部"), VIDEO("投稿"), PICTURES("图文"), SERIES("番剧"), ARTICLE("专栏"), FORWARD("转发");

    fun accepts(post: Post) = when (this) {
        ALL -> true
        VIDEO -> post.video?.bvid?.isNotBlank() == true
        PICTURES -> post.pictures.isNotEmpty() || post.type in listOf("DYNAMIC_TYPE_DRAW", "DYNAMIC_TYPE_WORD")
        SERIES -> post.type in listOf("DYNAMIC_TYPE_PGC", "DYNAMIC_TYPE_PGC_UNION") || (post.video?.episode ?: 0) > 0
        ARTICLE -> post.type == "DYNAMIC_TYPE_ARTICLE" || post.article.isNotBlank()
        FORWARD -> post.original != null || post.type == "DYNAMIC_TYPE_FORWARD"
    }
}

internal fun dynamicDetailPath(id: String): String {
    val url = "https://api.bilibili.com/x/polymer/web-dynamic/v1/detail".toHttpUrl().newBuilder()
        .addQueryParameter("timezone_offset","-480")
        .addQueryParameter("id",id)
        .addQueryParameter("features","itemOpusStyle,opusBigCover,onlyfansVote,endFooterHidden,decorationCard," +
            "onlyfansAssetsV2,ugcDelete,onlyfansQaCard,editable,opusPrivateVisible,avatarAutoTheme,sunflowerStyle," +
            "cardsEnhance,eva3CardOpus,eva3CardVideo,eva3CardComment,eva3CardVote,eva3CardUser")
        .addQueryParameter("gaia_source","Athena")
        .addQueryParameter("web_location","333.1330")
        .addQueryParameter("x-bili-device-req-json","""{"platform":"web","device":"pc","spmid":"333.1330"}""")
        .build()
    return url.encodedPath + "?" + url.encodedQuery
}

internal suspend fun Account.fetchPost(id: String): Post? {
    val item = readWithCsrf(dynamicDetailPath(id)).getJSONObject("item")
    return parsePost(item)?.takeIf { it.id == id }
}

internal suspend fun Account.postDetail(post: Post): Post {
    if (post.submission) return post
    val full = fetchPost(post.id) ?: return post
    return full.copy(
        likes = full.likes ?: post.likes,
        liked = if (full.likes == null) post.liked else full.liked,
        text = if (full.text.length >= post.text.length) full.text else post.text,
        pictures = if (full.pictures.size >= post.pictures.size) full.pictures else post.pictures,
        video = full.video ?: post.video, original = full.original ?: post.original,
        article = full.article.ifBlank { post.article }
    )
}

internal fun dynamic(j: JSONObject): Entry? {
    val post = parsePost(j) ?: return null
    return Entry(post.video?.title ?: post.text.ifBlank { post.article.ifBlank { "查看动态" } },
        listOf(post.author, post.duration).filter { it.isNotBlank() }.joinToString(" · "),
        post.video?.cover ?: post.pictures.firstOrNull()?.url ?: post.avatar,
        clip = post.video, link = if (post.video == null) post.link else null, post = post)
}

internal fun Submission.asDynamic(avatar: String): Entry {
    val post = Post(id = "upload:${clip.bvid}",author = clip.author,avatar = avatar,time = "",
        timestamp = published,action = "投稿了视频",text = description,pictures = emptyList(),
        video = clip,duration = if (clip.duration > 0) timeLabel(clip.duration) else "",
        article = "",original = null,shares = null,comments = replies,likes = null,mid = clip.mid,
        type = "DYNAMIC_TYPE_AV",opus = false,commentId = clip.aid,commentType = 1)
    return Entry(clip.title,clip.author,clip.cover,clip,post = post)
}

internal fun mergeSpace(entries: List<Entry>): List<Entry> {
    // Prefer the server's post and its own discussion over a card from the archive list.
    val nativeVideos = entries.mapNotNull { it.post?.takeIf { p -> !p.submission }?.video?.bvid }.toSet()
    return entries.filterNot { it.post?.submission == true && it.clip?.bvid in nativeVideos }
        .distinctBy { it.post?.id }.sortedByDescending { it.post?.timestamp ?: 0L }
}

internal data class LaterFilter(val unfinished: Boolean = false, val ascending: Boolean = false) {
    fun fields(page: Int) = mapOf("pn" to page.toString(),"ps" to "20","key" to "",
        "viewed" to if (unfinished) "2" else "0","asc" to ascending.toString(),
        "need_split" to "true","web_location" to "333.881")
}

internal fun laterPage(data: JSONObject, page: Int): Page {
    if (!data.has("list") && data.optInt("count",-1) != 0) throw ServiceError("稍后再看列表缺失")
    val rows = data.optJSONArray("list").objects()
    val more = rows.isNotEmpty() && if (data.has("count")) page * 20 < data.optInt("count") else rows.size >= 20
    return Page(rows.mapNotNull(::archive),if (more) (page + 1).toString() else null)
}

internal suspend fun Account.library(target: Destination, cursor: String?, later: LaterFilter = LaterFilter()): Page {
    val me = (if (target.shelf == Shelf.HISTORY) historyUser else user) ?: if (target.shelf == Shelf.SPACE && target.id > 0) Profile(0, "", "", 0, "", 0.0) else throw SignedOut()
    val page = cursor?.toIntOrNull() ?: 1
    fun next(size: Int) = if (size >= 20) (page + 1).toString() else null
    return when (target.shelf) {
        Shelf.HISTORY -> {
            val data = get("/x/web-interface/history/cursor?type=all&ps=20" + (cursor ?: "&max=0&view_at=0"))
            val list = data.optJSONArray("list").objects()
            val token = list.lastOrNull()?.let { last ->
                val oid = last.optJSONObject("history")?.optLong("oid") ?: 0L
                "&max=$oid&view_at=${last.optLong("view_at")}"
            }
            Page(list.mapNotNull(::archive), token?.takeUnless { it == cursor })
        }
        Shelf.LATER -> laterPage(web.read(RequestStage.LATER,later.fields(page)),page)
        Shelf.FAVORITES -> if (target.id == 0L) {
            val folders = get("/x/v3/fav/folder/created/list-all?up_mid=${me.id}").optJSONArray("list").objects()
            Page(folders.map { folder ->
                val title = folder.str("title")
                Entry(title, "${folder.optInt("media_count")} 个收藏", folder.str("cover").secureUrl(),
                    destination = Destination(Shelf.FAVORITES, folder.getLong("id"), title))
            })
        } else {
            val data = get("/x/v3/fav/resource/list?media_id=${target.id}&pn=$page&ps=20&keyword=&order=mtime&type=0&tid=0&platform=web")
            val videos = data.optJSONArray("medias").objects()
            Page(videos.mapNotNull(::archive), if (data.optBoolean("has_more")) (page + 1).toString() else null)
        }
        Shelf.SERIES -> {
            val data = get("/x/space/bangumi/follow/list?type=1&vmid=${me.id}&pn=$page&ps=20")
            val series = data.optJSONArray("list").objects()
            Page(series.mapNotNull { item ->
                val title = item.str("title")
                val image = item.str("cover").secureUrl()
                val episode = item.optJSONObject("new_ep")?.optLong("id") ?: 0L
                val season = item.optLong("season_id")
                if (episode <= 0 && season <= 0) return@mapNotNull null
                Entry(title, item.str("progress").ifBlank { "查看番剧" }, image,
                    clip = Clip(title, "最新一集", image, episode = episode, season = season))
            }, next(series.size))
        }
        Shelf.FOLLOWING, Shelf.FANS, Shelf.BLOCKED -> {
            val path = when (target.shelf) {
                Shelf.FANS -> "/x/relation/fans?vmid=${me.id}&pn=$page&ps=20&order=desc&order_type=attention"
                Shelf.FOLLOWING -> "/x/relation/followings?vmid=${me.id}&pn=$page&ps=20&order=desc&order_type="
                else -> "/x/relation/blacks?pn=$page&ps=50&re_version=0&jsonp=jsonp"
            }
            val blocked = target.shelf == Shelf.BLOCKED
            val data = if (blocked) readWithCsrf(path,requireLogin = true) else get(path)
            val people = data.optJSONArray("list").objects()
            Page(people.filterNot { target.shelf == Shelf.FOLLOWING && it.optLong("mid") in unfollowed }.map { person ->
                val name = person.str("uname")
                Entry(name, person.str("sign").ifBlank { "暂无签名" },
                    person.str("face").secureUrl(), destination = Destination(Shelf.SPACE, person.getLong("mid"), name))
            }, (page+1).toString().takeIf { people.size >= (if (blocked) 50 else 20) })
        }
        Shelf.SPACE -> spaceFeed(target.id.takeIf { it > 0 } ?: me.id,cursor,target)
        Shelf.FEED -> followingPosts(target.id,cursor.orEmpty()).let { result ->
            result.copy(entries = result.entries.filterNot { it.post?.mid in unfollowed })
        }
        Shelf.LOCAL, Shelf.MESSAGES, Shelf.SETTINGS, Shelf.PROFILE -> Page(emptyList())
    }
}
