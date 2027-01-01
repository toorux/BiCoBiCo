package ink.tooru.bicobico.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

enum class SeriesSort(val label: String, val type: Int, val order: Int) {
    HOT("人气榜", 1, 2), NEW("最近更新", 1, 0), SCORE("高分榜", 1, 4), DOMESTIC("国创", 4, 2), FREE("免费",1,2)
}

internal fun seasonCards(items: JSONArray?) = items.objects().mapNotNull { item ->
    val season = item.optLong("season_id")
    if (season <= 0 || item.str("title").isBlank()) return@mapNotNull null
    val label = item.str("progress").ifBlank { item.str("index_show") }
        .ifBlank { item.optJSONObject("new_ep")?.str("index_show").orEmpty() }
        .ifBlank { item.str("subTitle") }
    val score = item.str("score").toDoubleOrNull()?.takeIf { it > 0 }?.let { "${it} 分" }
    Clip(item.str("title"),label,item.str("cover").secureUrl(),season = season,
        tag = item.str("order").ifBlank { score.orEmpty() },badge = item.str("badge"),
        cinema = item.optInt("season_type") in setOf(2,3,5,7))
}.distinctBy { it.season }

internal data class CreatorCard(val name: String, val avatar: String, val signature: String, val fans: Long,
    val videos: Long, val following: Boolean,val follows: Long = 0,val likes: Long = 0,val level: Int = 0,
    val banner: String = "",val verified: String = "")

internal suspend fun Account.creator(mid: Long): CreatorCard {
    val data = read("/x/web-interface/card?mid=$mid&photo=true")
    val c = data.getJSONObject("card")
    return CreatorCard(c.str("name"), c.str("face").secureUrl(), c.str("sign"),
        c.optLong("fans"), data.optLong("archive_count"), data.optBoolean("following"),c.optLong("attention"),
        data.optLong("like_num"),c.optJSONObject("level_info")?.optInt("current_level") ?: 0,
        data.optJSONObject("space")?.str("l_img")?.secureUrl().orEmpty(),
        c.optJSONObject("Official")?.str("title").orEmpty())
}

internal fun guestCommentFields(oid: Long,type: Int,newest: Boolean,offset: String) = mapOf(
    "oid" to oid.toString(),"type" to type.toString(),"mode" to if (newest) "2" else "3",
    "pagination_str" to JSONObject().put("offset",offset).toString())

internal fun guestComments(data: JSONObject,page: Int,offset: String): CommentPage {
    val result = commentPage(data,page)
    val cursor = data.optJSONObject("cursor") ?: return result.copy(more = false)
    val next = cursor.optJSONObject("pagination_reply")?.str("next_offset")
        ?.takeIf { it.isNotBlank() && it != offset && !cursor.optBoolean("is_end") && cursor.optInt("is_end") == 0 }
    return result.copy(total = cursor.optInt("all_count",-1).takeIf { it >= 0 } ?: result.total,
        more = next != null,offset = next)
}

internal suspend fun Account.threadData(oid: Long, root: Long, page: Int, type: Int) =
    readWithCsrf("/x/v2/reply/reply?oid=$oid&root=$root&pn=$page&type=$type&sort=1")

internal suspend fun Account.comments(oid: Long, page: Int, newest: Boolean, root: Long, type: Int,
                                      offset: String = ""): CommentPage {
    val reader = historyWeb
    if (root == 0L && reader.auth == null) {
        val data = reader.read(RequestStage.COMMENTS,guestCommentFields(oid,type,newest,offset))
        return guestComments(data,page,offset)
    }
    if (root != 0L) {
        return commentPage(threadData(oid,root,page,type),page,thread = true)
    }
    val sort = if (newest) 0 else 1
    return commentPage(read("/x/v2/reply?oid=$oid&type=$type&sort=$sort&pn=$page&ps=20"),page,thread = false)
}

internal fun likeFields(oid: Long, type: Int, rpid: Long, like: Boolean): Map<String,String> {
    require(oid > 0 && type > 0 && rpid > 0)
    return mapOf("oid" to oid.toString(), "type" to type.toString(), "rpid" to rpid.toString(),
        "action" to if (like) "1" else "0")
}

internal fun commentFields(aid: Long, message: String, root: Long, parent: Long, type: Int = 1): Map<String,String> {
    require(aid > 0 && message.isNotBlank() && message.length <= 1000 && (parent == 0L) == (root == 0L))
    return buildMap {
        put("type",type.toString())
        put("oid",aid.toString())
        if (root != 0L) put("root",root.toString())
        if (parent != 0L) put("parent",parent.toString())
        put("message",message.trim())
    }
}

internal suspend fun Account.relation(mid: Long, act: Int) {
    val expected = revision
    require(mid > 0 && mid != user?.id && act in setOf(1, 2, 5, 6))
    val url = "https://api.bilibili.com/x/relation/modify".toHttpUrl().newBuilder()
        .addQueryParameter("statistics","""{"appId":100,"platform":5}""")
        .addQueryParameter("x-bili-device-req-json","""{"platform":"web","device":"pc","spmid":"333.1387"}""")
        .build()
    val context = JSONObject().put("entity","user").put("entity_id",mid).put("fp",Bili.WEB_UA)
    submit(url.encodedPath + "?" + url.encodedQuery, mapOf("fid" to mid.toString(), "act" to act.toString(),
        "re_src" to "11","gaia_source" to "web_main","spmid" to "333.1387","extend_content" to context.toString()),expected)
    if (act == 1 || act == 2) followChanged(mid,act == 1,expected)
    if (act == 5 || act == 6) blocked(mid,act == 5)
}

internal suspend fun Account.later(aid: Long, remove: Boolean) {
    require(aid > 0)
    if (remove) submit("/x/v2/history/toview/v2/dels", mapOf("resources" to aid.toString()))
    else submit("/x/v2/history/toview/add", mapOf("aid" to aid.toString()))
}

internal enum class Inbox(val label: String, val path: String) {
    REPLY("回复我的","reply"), AT("@我","at"), LIKE("收到的赞","like"), SYSTEM("系统通知","sys_msg"), PRIVATE("私信","private")
}
internal suspend fun Account.unreadByInbox(): Map<Inbox,Int> {
    val j = get("/x/msgfeed/unread?build=0&mobi_app=web&web_location=333.1365")
    val privateCount = try {
        val d = messageData("https://api.vc.bilibili.com/session_svr/v1/session_svr/single_unread" +
            "?build=0&mobi_app=web&unread_type=0&web_location=333.1365")
        listOf("follow_unread","unfollow_unread","biz_msg_follow_unread","biz_msg_unfollow_unread",
            "unfollow_push_msg","custom_unread").sumOf { d.optInt(it).coerceAtLeast(0) }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
      catch (_: Exception) { inboxCounts[Inbox.PRIVATE] ?: 0 }
    return Inbox.entries.associateWith { kind ->
        if (kind == Inbox.PRIVATE) privateCount else j.optInt(kind.path).coerceAtLeast(0)
    }
}

internal fun feedbackFields(clip: Clip,reason: Int): Map<String,String> {
    require(reason in setOf(1,4) && clip.aid > 0 && clip.mid > 0 && clip.recommendationTrack != null)
    return mapOf("app_id" to "100","platform" to "5","from_spmid" to "","spmid" to "333.1007.0.0",
        "goto" to "av","id" to clip.aid.toString(),"mid" to clip.mid.toString(),
        "track_id" to clip.recommendationTrack,"feedback_page" to "1","reason_id" to reason.toString())
}

// PiliPlus RcmdController.onRefresh starts a new list at zero. Cached cursors only extend an existing list.
internal fun homeRequestIndex(page: Int, nextIndex: Int) = if (page == 1) 0 else nextIndex

internal fun recommendationFields(index: Int) = mapOf(
    "version" to "1", "feed_version" to "V8", "homepage_ver" to "1", "ps" to "20",
    "fresh_idx" to index.toString(), "brush" to index.toString(),
    "fresh_type" to "4"
)

internal suspend fun Account.recommendations(index: Int, more: Boolean) =
    homeCards(index,more).cards

internal fun recommendationCards(data: JSONObject, more: Boolean): List<Clip> {
    val items = data.optJSONArray("item") ?: throw ServiceError("推荐数据缺失")
    val cards = items.objects().mapNotNull { item ->
        video(item)?.copy(recommendationTrack = item.str("track_id").ifBlank { data.str("track_id") })
    }.distinctBy { it.bvid }
    if (cards.isEmpty() && !more) throw ServiceError("暂时没有推荐内容，请重试")
    return cards
}

// A Web fallback may omit the cid carried by the mobile card for the same video.
internal fun Channel.cardIndex() = PageIndex<Clip,String> { if (this == Channel.HOME) it.bvid else it.key }

internal fun mergePage(channel: Channel, page: Int, previous: List<Clip>, incoming: List<Clip>,
                       index: PageIndex<Clip,String> = channel.cardIndex()): List<Clip> = when {
    page > 1 -> index.append(previous,incoming)
    channel == Channel.HOME -> (incoming.asSequence() + previous.asSequence()).distinctBy { it.bvid }.take(200).toList()
    else -> incoming.distinctBy { it.key }
}

internal suspend fun Account.contributions(mid: Long,page: Int,order: String): List<Clip> =
    submissions(mid,page,order).map { it.clip }

internal data class Submission(val clip: Clip, val published: Long, val description: String, val replies: Long?)

internal suspend fun Account.submissions(mid: Long,page: Int,order: String): List<Submission> {
    val params = mapOf("mid" to mid.toString(),"pn" to page.toString(),"ps" to "30","order" to order,
        "tid" to "0","platform" to "web","web_location" to "333.1387","order_avoided" to "true")
    val owner = homeWeb
    val query = owner.signedQuery(params)
    val data = recommendationData("/x/space/wbi/arc/search?$query",owner)
    return data.optJSONObject("list")?.optJSONArray("vlist").objects().mapNotNull { v ->
        val bv = v.str("bvid").takeIf { it.startsWith("BV") } ?: return@mapNotNull null
        val clip = Clip(v.str("title"),v.str("author"),v.str("pic").secureUrl(),bv,aid = v.optLong("aid"),mid = mid,
            views = v.optLong("play"),danmaku = v.optLong("video_review"),published = v.optLong("created"),
            duration = v.str("length").split(':').fold(0L) { sum,n -> sum*60+(n.toLongOrNull() ?: 0L) })
        Submission(clip,clip.published,v.str("description"),v.optLong("comment",-1).takeIf { it >= 0 })
    }
}
