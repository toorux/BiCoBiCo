package ink.tooru.bicobico.data

import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal val navUrl = "https://api.bilibili.com/x/web-interface/nav".toHttpUrl()
internal val requiredLoginCookies = setOf("SESSDATA","bili_jct","DedeUserID")
internal val loginCookieNames = requiredLoginCookies + setOf("DedeUserID__ckMd5","sid")
internal fun webTarget(url: HttpUrl): Boolean {
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return false
    val path = url.encodedPath
    return when (url.host) {
        "api.bilibili.com" -> listOf("/x/","/pgc/","/ogv/").any(path::startsWith)
        "api.live.bilibili.com" -> path in setOf(LIVE_PLAY,LIVE_CHAT_INFO,LIVE_INDEX,LIVE_FOLLOW,
            RequestStage.ROOM.path,RequestStage.SEND.path)
        "api.vc.bilibili.com" -> path in setOf("/svr_sync/v1/svr_sync/fetch_session_msgs",
            "/session_svr/v1/session_svr/get_sessions","/account/v1/user/cards",
            "/session_svr/v1/session_svr/single_unread") ||
            ChatAction.entries.any { path == "/"+it.path }
        "message.bilibili.com" -> path == "/x/sys-msg/query_notify_list" || path == "/x/sys-msg/update_cursor"
        "passport.bilibili.com" -> path == "/login/exit/v2"
        else -> false
    }
}

internal fun rootCookie(name: String, value: String): Cookie = Cookie.Builder()
    .name(name).value(value).domain("bilibili.com").path("/").secure().build()

internal fun legacyCookies(value: String): List<Cookie> {
    require(value.matches(Regex("SESSDATA=[^;\\s]+(; bili_jct=[^;\\s]+)?")))
    return value.split("; ").map { rootCookie(it.substringBefore('='),it.substringAfter('=')) }
}

// Only accept a site-wide session for a site-wide login. Never widen a host/path-limited credential.
internal fun loginCookies(input: List<Cookie>, now: Long): List<Cookie> {
    val result = mergeCookies(emptyList(),input,now)
    require(result.any { it.name == "SESSDATA" })
    return result
}

internal fun mergeCookies(old: List<Cookie>, changes: List<Cookie>, now: Long): List<Cookie> {
    val next = old.toMutableList()
    for (c in changes) {
        if (c.name !in loginCookieNames || c.domain != "bilibili.com" || c.hostOnly || c.path != "/") continue
        require(c.value.none { it <= ' ' || it == ';' || it.code > 126 })
        next.removeAll { it.name == c.name }
        if (c.value.isNotEmpty() && c.expiresAt > now) next.add(c)
    }
    return next.sortedBy { when (it.name) { "SESSDATA" -> 0; "bili_jct" -> 1; else -> 2 } }
}

internal fun List<Cookie>.header(url: HttpUrl, now: Long): String? {
    if (!webTarget(url)) return null
    val values = filter { it.matches(url) && it.expiresAt > now }
    if (values.none { it.name == "SESSDATA" }) return null
    return values.joinToString("; ") { it.name + "=" + it.value }
}

internal fun csrf(auth: String) = auth.substringAfter("; bili_jct=","").substringBefore(';')

internal data class Identity(val profile: Profile, val cookies: List<Cookie>, val mobile: MobileToken?,
                             val mobileRevoked: Boolean = false) {
    val id get() = profile.id
    init {
        require(id > 0 && (mobile == null || mobile.mid == id))
        require(cookies.all { it.name != "DedeUserID" || it.value == id.toString() })
    }
    override fun toString() = "Identity(redacted)"
}

internal data class Accounts(val users: Map<Long,Identity> = emptyMap(), val activeId: Long = 0L) {
    init { require(activeId == 0L || activeId in users) }
    fun replace(identity: Identity) = copy(users = users + (identity.id to identity))
    fun login(identity: Identity) = replace(identity).copy(activeId = identity.id)
    fun remove(mid: Long) = Accounts(users - mid,if (mid == activeId) 0L else activeId)
    override fun toString() = "Accounts(redacted)"

    fun encode(): String {
        val rows = JSONArray()
        for ((_,u) in users) {
            val p = u.profile
            val jar = JSONArray()
            u.cookies.forEach { c ->
                jar.put(JSONObject().put("key",c.name).put("value",c.value).put("until",c.expiresAt))
            }
            rows.put(JSONObject().put("id",p.id).put("name",p.name).put("face",p.face)
                .put("level",p.level).put("vip",p.vip).put("coins",p.coins).put("active",p.vipActive)
                .put("jar",jar).put("mobile",u.mobile?.encode())
                .apply { if (u.mobileRevoked) put("mobileRevoked",true) })
        }
        // Keep schema 2 readable by older builds, without retaining any split bindings.
        val roles = JSONObject().put("MAIN",activeId)
        return JSONObject().put("schema",2).put("accounts",rows).put("roles",roles).toString()
    }

    companion object {
        fun decode(raw: String): Accounts {
            val root = JSONObject(raw)
            require(root.getInt("schema") == 2)
            val roles = root.getJSONObject("roles")
            val users = mutableMapOf<Long,Identity>()
            val rows = root.getJSONArray("accounts")
            for (index in 0 until rows.length()) {
                val j = rows.getJSONObject(index)
                val profile = Profile(j.getLong("id"),j.getString("name"),j.getString("face"),j.getInt("level"),
                    j.getString("vip"),j.getDouble("coins"),vipActive = j.opt("active") as? Boolean)
                val jar = j.getJSONArray("jar")
                val cookies = List(jar.length()) { i ->
                    val c = jar.getJSONObject(i)
                    Cookie.Builder().name(c.getString("key")).value(c.getString("value"))
                        .domain("bilibili.com").secure().expiresAt(c.getLong("until")).build()
                }
                require(mergeCookies(emptyList(),cookies,0L) == cookies)
                require(users.put(profile.id,Identity(profile,cookies,
                    j.optJSONObject("mobile")?.let(MobileToken::decode),j.optBoolean("mobileRevoked"))) == null)
            }
            return Accounts(users,if (roles.has("MAIN")) roles.getLong("MAIN") else 0L)
        }
    }
}

internal fun seal(key: SecretKey, value: String): ByteArray {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE,key)
    return cipher.iv + cipher.doFinal(value.encodeToByteArray())
}

internal fun unseal(key: SecretKey, bytes: ByteArray): String {
    require(bytes.size >= 28)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,bytes,0,12))
    return cipher.doFinal(bytes,12,bytes.size-12).decodeToString(throwOnInvalidSequence = true)
}
