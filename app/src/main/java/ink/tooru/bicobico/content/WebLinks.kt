package ink.tooru.bicobico.content

import ink.tooru.bicobico.data.Clip
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

internal sealed interface BiliDestination {
    data class Creator(val mid: Long) : BiliDestination
    data class Video(val clip: Clip) : BiliDestination
}

internal suspend fun biliDestination(url: String, redirect: suspend (HttpUrl) -> String? = ::shortLinkLocation): BiliDestination? {
    var target = url.toHttpUrlOrNull() ?: return null
    repeat(4) {
        if (target.username.isNotEmpty() || target.password.isNotEmpty() ||
            target.port != HttpUrl.defaultPort(target.scheme)) return null
        if (target.host in setOf("b23.tv","bili2233.cn")) {
            val secure = target.newBuilder().scheme("https").port(443).build()
            target = redirect(secure)?.let { secure.resolve(it) } ?: return null
            return@repeat
        }
        val path = target.pathSegments
        val first = path.first()
        val id = path.getOrNull(1).orEmpty()
        fun String.number() = toLongOrNull()?.takeIf { it > 0 }
        fun creator(value: String) = value.number()?.let { BiliDestination.Creator(it) }
        val clip = Clip("","","")
        when (target.host) {
            "space.bilibili.com" -> return creator(first)
            "live.bilibili.com" -> return first.number()?.let { BiliDestination.Video(clip.copy(room = it)) }
            "www.bilibili.com","bilibili.com","m.bilibili.com" -> Unit
            else -> return null
        }
        if (first == "space") return creator(id)
        if (first == "bangumi" && id == "play") {
            val key = path.getOrNull(2) ?: return null
            val value = key.drop(2).number() ?: return null
            return BiliDestination.Video(when (key.take(2)) {
                "ep" -> clip.copy(episode = value,explicitPart = true)
                "ss" -> clip.copy(season = value)
                else -> return null
            })
        }
        if (first != "video") return null
        val page = target.queryParameter("p")?.toIntOrNull()?.takeIf { it > 0 }
        val video = clip.copy(linkedPage = page,explicitPart = page != null)
        return BiliDestination.Video(when {
            id.matches(Regex("BV[0-9A-Za-z]{10}")) -> video.copy(bvid = id)
            id.startsWith("av",true) -> video.copy(aid = id.drop(2).number() ?: return null)
            else -> return null
        })
    }
    return null
}

internal data class WebLink(val range: IntRange, val original: String, val url: String) {
    suspend fun follow(visit: (Long) -> Unit, play: (Clip) -> Unit, showMenu: () -> Unit,
                       redirect: suspend (HttpUrl) -> String? = ::shortLinkLocation) {
        when (val target = biliDestination(url,redirect)) {
            is BiliDestination.Creator -> visit(target.mid)
            is BiliDestination.Video -> play(target.clip)
            null -> showMenu()
        }
    }

    fun suppliedTitle(titles: Map<String,String>?) = titles?.get(original) ?: titles?.get(url)
    fun label(title: String?) = title?.trim()?.takeIf { it.isNotEmpty() } ?: original
}

internal suspend fun commentCardText(body: String, titles: Map<String,String>,
                                     onLink: (IntRange) -> Unit = {},
                                     lookup: suspend (String) -> String? = ::pageTitle): String = coroutineScope {
    val links = webLinks(body)
    if (links.isEmpty()) return@coroutineScope body
    val previews = links.filter { it.suppliedTitle(titles).isNullOrBlank() }
        .map { it.url }.distinct().associateWith { async { lookup(it) } }
    buildString {
        var start = 0
        for (link in links) {
            append(body, start, link.range.first)
            val title = link.suppliedTitle(titles)
            val offset = length
            append(link.label(if (title.isNullOrBlank()) previews.getValue(link.url).await() else title))
            onLink(offset until length)
            start = link.range.last + 1
        }
        append(body, start, body.length)
    }
}

private val webAddress = Regex(
    """(?<![a-z0-9_@./-])(?:https?://)?(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,63}(?![a-z0-9_@-])(?::\d+)?(?:[/?#][^\s\p{Z}<>\[\]"“”‘’，。！？；：、（）【】《》]*)?""",
    RegexOption.IGNORE_CASE
)

internal fun webLinks(body: String): List<WebLink> = webAddress.findAll(body).mapNotNull { match ->
    var label = match.value.trimEnd('.', ',', ';', '!', '?', ':', '\'')
    if (label.endsWith(')')) {
        val extra = label.count { it == ')' } - label.count { it == '(' }
        label = label.dropLast(extra.coerceIn(0, label.takeLastWhile { it == ')' }.length))
    }
    val url = if (label.startsWith("http://",true) || label.startsWith("https://",true)) label else "https://$label"
    if (url.toHttpUrlOrNull() == null) return@mapNotNull null
    WebLink(match.range.first until match.range.first + label.length, label, url)
}.toList()
