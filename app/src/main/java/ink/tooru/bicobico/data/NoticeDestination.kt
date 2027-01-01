package ink.tooru.bicobico.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

data class NoticeThread(val type: Int, val oid: Long, val root: Long, val anchor: Long)
internal data class NoticeDestination(val thread: NoticeThread?, val clip: Clip?, val dynamicId: Long?)

private fun String?.positive() = this?.toLongOrNull()?.takeIf { it > 0 }

// Parse only known internal routes. Never follow arbitrary URLs from a notification.
private fun noticeUrl(raw: String): HttpUrl? {
    val url = raw.trim()
    if (url.startsWith("bilibili://")) {
        return ("https://" + url.removePrefix("bilibili://")).toHttpUrlOrNull()
            ?.takeIf { it.host in setOf("comment","video","following","opus","bangumi","live","article","read","pgc") }
    }
    return url.secureUrl().toHttpUrlOrNull()?.takeIf {
        it.host in setOf("www.bilibili.com","m.bilibili.com","t.bilibili.com","live.bilibili.com","bilibili.com")
    }
}

internal fun noticeDestination(item: JSONObject, kind: Inbox): NoticeDestination? {
    if (kind !in setOf(Inbox.REPLY,Inbox.AT,Inbox.LIKE)) return null
    fun id(name: String) = item.str(name).positive()
    val native = noticeUrl(item.str("native_uri"))
    val web = noticeUrl(item.str("uri"))
    val detail = native?.takeIf { it.host == "comment" && it.pathSegments.first() in setOf("detail","msg_fold") }
    val parts = detail?.pathSegments.orEmpty()
    val links = listOfNotNull(native,detail?.queryParameter("enterUri")?.let(::noticeUrl),web)
    fun param(key: String) = links.firstNotNullOfOrNull { it.queryParameter(key).positive() }
    val subject = parts.getOrNull(2).positive() ?: id("subject_id")
    val business = parts.getOrNull(1)?.toIntOrNull() ?: item.optInt("business_id")
    val category = item.str("type")
    var dynamic: Long? = null
    var aid: Long? = null
    var bv: String? = null
    var episode: Long? = null
    var season: Long? = null
    var room: Long? = null
    val bvPattern = Regex("BV[0-9a-zA-Z]{10}")
    for (link in links) {
        if (dynamic != null || aid != null || bv != null || episode != null || room != null || season != null) break
        val path = link.pathSegments.filter(String::isNotEmpty)
        val host = link.host
        val route = if (host.endsWith("bilibili.com")) path.firstOrNull() else host
        val value = path.lastOrNull().orEmpty()
        when {
            host == "t.bilibili.com" || route in setOf("following","opus") -> dynamic = value.positive()
            host == "live.bilibili.com" || route == "live" -> room = value.positive()
            route == "video" -> {
                bv = value.takeIf(bvPattern::matches)
                aid = value.removePrefix("av").positive()
            }
            route == "bangumi" || route == "pgc" -> when {
                value.startsWith("ss") || "season" in path -> season = value.removePrefix("ss").positive()
                else -> episode = value.removePrefix("ep").positive()
            }
        }
    }
    if (dynamic == null && aid == null && bv == null && episode == null && season == null && room == null) {
        when {
            business == 17 -> dynamic = subject
            category in setOf("dynamic","opus") -> dynamic = id("dynamic_id")
                ?: subject?.takeUnless { business == 11 || business == 16 } ?: id("item_id")
            else -> {
                bv = item.str("bvid").takeIf(bvPattern::matches)
                aid = id("aid") ?: when {
                    category in setOf("video","archive") -> subject ?: id("item_id")
                    business == 1 -> subject
                    else -> null
                }
            }
        }
    }
    val type = when {
        detail != null -> business
        aid != null || bv != null -> 1
        business > 0 -> business
        dynamic != null -> 17
        else -> 1
    }
    val oid = parts.getOrNull(2).positive() ?: when (type) {
        1 -> aid ?: bv?.let(::bvidToAid) ?: subject
        17 -> dynamic ?: subject
        else -> subject
    }
    val fragment = web?.fragment?.takeIf { it.startsWith("reply") }?.removePrefix("reply").positive()
    val source = when {
        kind == Inbox.REPLY && category !in setOf("danmu","danmaku") -> id("source_id")
        category in setOf("reply","comment") -> id("item_id") ?: id("source_id")
        else -> null
    }
    val root = parts.getOrNull(3).positive() ?: param("comment_root_id") ?: id("root_id")
        ?: param("rpid") ?: fragment ?: source
    val anchor = param("anchor") ?: param("comment_secondary_id") ?: fragment ?: source
    val thread = if (type > 0 && oid != null && root != null) NoticeThread(type,oid,root,anchor ?: root) else null
    val bvid = bv ?: aid?.let(::aidToBvid)
    val page = param("p")?.takeIf { it <= Int.MAX_VALUE }?.toInt()
    val cid = param("cid") ?: 0
    val clip = if (bvid != null || episode != null || season != null || room != null)
        Clip(item.str("title").ifBlank { item.str("name") },"",messageImage(item.str("image")),bvid.orEmpty(),
            aid = aid ?: bv?.let(::bvidToAid) ?: 0,cid = cid,
            episode = episode ?: 0,season = season ?: 0,room = room ?: 0,
            linkedPage = page,explicitPart = page != null || cid > 0 || episode != null,noticeThread = thread)
    else null
    return if (thread == null && clip == null && dynamic == null) null else NoticeDestination(thread,clip,dynamic)
}
