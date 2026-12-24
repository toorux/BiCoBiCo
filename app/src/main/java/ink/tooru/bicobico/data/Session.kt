package ink.tooru.bicobico.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.FormBody
import okhttp3.MultipartBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val ALIAS = "bicobico.session.v1"
private const val PASSPORT = "https://passport.bilibili.com/x/passport-login/web/qrcode/"
private const val API = "https://api.bilibili.com"
private const val LIVE_MESSAGE = "https://api.live.bilibili.com/msg/send"

// OkHttp can otherwise replay a buffered POST on a 503 with Retry-After: 0.
internal fun oneShot(body: okhttp3.RequestBody) = object : okhttp3.RequestBody() {
    override fun isOneShot() = true
    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun writeTo(sink: okio.BufferedSink) = body.writeTo(sink)
}

internal fun formBody(fields: Map<String,String>) = oneShot(FormBody.Builder().apply {
    fields.forEach { (k,v) -> add(k,v) }
}.build())

private class Vault(context: Context) {
    private val file = File(context.noBackupFilesDir, "account.bin")
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
                generateKey()
            }
    }
    fun load(): String? {
        if (!file.exists()) return null
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
    }
    fun save(cookie: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        file.writeBytes(cipher.iv + cipher.doFinal(cookie.encodeToByteArray()))
    }
    fun clear() {
        if (file.exists() && !file.delete()) {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
        }
    }
}

internal fun viewingPreferences(id: Long) = if (id > 0) "local_viewing_$id" else "local_viewing"

internal class Challenge(val token: String, val gt: String, val challenge: String)
internal class Proof(val token: String, val challenge: String, val validate: String, val seccode: String)
internal class SignedOut : Exception()
internal class Scan(val url: String, val key: String)
internal enum class ScanStatus { Waiting, Confirm, Expired, Done }
internal fun scanStatus(code: Int) = when (code) {
    86101 -> ScanStatus.Waiting
    86090 -> ScanStatus.Confirm
    86038 -> ScanStatus.Expired
    0 -> ScanStatus.Done
    else -> throw ServiceError("扫码未完成，请重新获取二维码")
}

internal data class Profile(val id: Long, val name: String, val face: String, val level: Int,
    val vip: String, val coins: Double, val following: Long? = null, val fans: Long? = null,
    val posts: Long? = null, val signature: String = "", val vipActive: Boolean? = null)

internal fun profile(data: JSONObject): Profile {
    if (data.opt("isLogin") == false) throw SignedOut()
    if (!data.optBoolean("isLogin") || data.optLong("mid") <= 0) throw ServiceError("登录信息不完整，请重试")
    return Profile(data.getLong("mid"), data.str("uname"), data.str("face").secureUrl(),
        data.optJSONObject("level_info")?.optInt("current_level") ?: 0,
        data.optJSONObject("vip_label")?.str("text").orEmpty(), data.optDouble("money", 0.0),
        vipActive = when (data.optInt("vipStatus",data.optJSONObject("vip")?.optInt("status",-1) ?: -1)) {
            1 -> true
            0 -> false
            else -> null
        })
}

// This client never follows redirects or shares a cookie jar with covers, playback or the browser.
internal class Account(context: Context) {
    val dynamicPages = DynamicPages()
    private val preferences = context.applicationContext.getSharedPreferences("presentation",0)
    val livePreference get() = preferences.getString("livePreference",null)
    fun rememberLine(line: LiveLine) {
        preferences.edit().putString("livePreference",line.preference).apply()
    }
    var autoHideHome by mutableStateOf(preferences.getBoolean("autoHideHome",true))
        private set
    fun updateAutoHideHome(enabled: Boolean) {
        autoHideHome = enabled
        preferences.edit().putBoolean("autoHideHome",enabled).apply()
    }
    var autoBlurHome by mutableStateOf(preferences.getBoolean("autoBlurHome",true))
        private set
    fun updateAutoBlurHome(enabled: Boolean) {
        autoBlurHome = enabled
        preferences.edit().putBoolean("autoBlurHome",enabled).apply()
    }
    var clickableAuthors by mutableStateOf(preferences.getBoolean("clickableAuthors",true))
        private set
    fun updateClickableAuthors(enabled: Boolean) {
        clickableAuthors = enabled
        preferences.edit().putBoolean("clickableAuthors",enabled).apply()
    }
    var myPageHistory by mutableStateOf(preferences.getBoolean("myPageHistory",true))
        private set
    fun updateMyPageHistory(enabled: Boolean) {
        myPageHistory = enabled
        preferences.edit().putBoolean("myPageHistory",enabled).apply()
    }
    var showBadge by mutableStateOf(preferences.getBoolean("badge", true))
        private set
    var unreadCount by mutableIntStateOf(0)
    var inboxVersion by mutableIntStateOf(0)
    val receipts = ChatReceipts()
    fun setBadge(enabled: Boolean) {
        showBadge = enabled
        preferences.edit().putBoolean("badge",enabled).apply()
    }
    var syncProgress by mutableStateOf(preferences.getBoolean("syncProgress",true))
        private set
    var syncIssue by mutableStateOf<String?>(null)
    val progress = ProgressSync(this)
    fun enableProgress(value: Boolean) {
        syncProgress = value
        syncIssue = null
        progress.reset()
        preferences.edit().putBoolean("syncProgress",value).apply()
    }
    // In-memory projections of acknowledged server actions. They expire with this session.
    var hidden by mutableStateOf(emptySet<String>())
        private set
    fun blocked(mid: Long, value: Boolean) {
        hidden = if (value) hidden + "mid:$mid" else hidden - "mid:$mid"
    }
    var feedback by mutableStateOf(emptySet<String>())
        private set
    suspend fun dislike(clip: Clip,reason: Int) {
        submit("/x/web-interface/feedback/dislike",feedbackFields(clip,reason))
        feedback = feedback + if (reason == 4) "mid:${clip.mid}" else clip.key
    }
    fun reloadPreferences() {
        unreadCount = 0
        progress.reset()
        syncIssue = null
        hidden = emptySet()
        feedback = emptySet()
        preferences.edit().remove("hidden_${user?.id ?: 0}").apply()
    }
    private val loginLock = Mutex()
    private val vault = Vault(context.applicationContext)
    private val http = Bili.client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val writeHttp = http.newBuilder().retryOnConnectionFailure(false).build()
    private val resumeHttp = http.newBuilder().callTimeout(2100,java.util.concurrent.TimeUnit.MILLISECONDS).build()
    @Volatile internal var web: WebRequests = WebRequests(http,null,expired = { owner ->
        withContext(Dispatchers.Main.immediate) { expire(owner) }
    })
        private set
    private val debugProfile = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    @Volatile private var cookie: String? = null
    var user by mutableStateOf<Profile?>(null)
        private set
    var checking by mutableStateOf(true)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var revision by mutableIntStateOf(0)
        private set

    private suspend fun fetch(url: String, auth: String? = null, fields: Map<String, String>? = null): Pair<JSONObject,List<Cookie>> {
        val owner = web
        val stamp = owner.verificationStamp()
        val profileRequest = fields == null && url.startsWith("$API/") && isProfileEndpoint(url.toHttpUrl())
        val client = if (profileRequest) owner.clientCookies() else ""
        owner.checkSession()
        if (auth != null && auth != cookie) throw CancellationException()
        return try {
            execute(url,auth,fields,client).also { owner.checkSession() }
        } catch (e: SignedOut) {
            owner.checkSession()
            if (auth != null) {
                owner.confirmLogin(stamp)
                throw ServiceError("此操作需要登录授权（-101）",-101)
            }
            throw e
        }
    }

    private val calls = ApiCalls()
    private val cooldowns = EndpointLimits()

    private suspend fun execute(url: String, auth: String?, fields: Map<String,String>?, clientCookies: String,
                                upload: MultipartBody? = null) =
        withContext(Dispatchers.IO) {
            val chat = url.startsWith("$CHAT/") || upload != null
            val desktop = chat || "/heartbeat" in url || "/feedback/dislike" in url ||
                url.startsWith("$LIVE_API/") || "/space/wbi/" in url || url.startsWith("$API/x/polymer/web-dynamic/")
            val agent = if (desktop) Bili.WEB_UA else Bili.UA
            val request = Request.Builder().url(url).header("User-Agent", agent)
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", when {
                    chat -> "https://message.bilibili.com/"
                    url.startsWith("$LIVE_API/") -> "https://live.bilibili.com/"
                    "/feed/space?" in url ->
                        "https://space.bilibili.com/${url.toHttpUrl().queryParameter("host_mid")}/dynamic"
                    "/space/wbi/arc/search?" in url ->
                        "https://space.bilibili.com/${url.toHttpUrl().queryParameter("mid")}"
                    url.startsWith("$API/x/polymer/web-dynamic/") -> "https://t.bilibili.com/"
                    else -> "https://www.bilibili.com/"
                }).apply {
                    if (chat) header("Origin","https://message.bilibili.com")
                    if (upload != null) post(oneShot(upload))
                    if ("/feed/space?" in url || "/space/wbi/arc/search?" in url)
                        header("Origin","https://space.bilibili.com")
                    fields?.let { params -> post(formBody(params)) }
                    if (auth != null) {
                        require(url.startsWith("$API/") || url.startsWith("https://api.vc.bilibili.com/") ||
                            url.startsWith("https://message.bilibili.com/") || (fields == null && url.startsWith("$LIVE_API/")))
                    }
                    val cookies = listOfNotNull(auth,clientCookies.takeIf { it.isNotEmpty() })
                    if (cookies.isNotEmpty()) header("Cookie",cookies.joinToString("; "))
                }.build()
            val resume = "/season/user/status?" in url
            cooldowns.check(request.url)
            val session = web
            val client = if (fields != null || upload != null) writeHttp else if (resume) resumeHttp else http
            calls.execute(client,request,session,retry = LIVE_INDEX !in url,fields = fields) {
                session.checkSession()
                if (auth != null && auth != cookie) throw CancellationException()
                cooldowns.check(request.url)
            }.use { response ->
                val feed = url.startsWith("$API/x/polymer/web-dynamic/") && "/feed/" in url
                val profileSource = when {
                    feed && request.url.encodedPath.endsWith("/space") -> "space"
                    feed && request.url.queryParameter("host_mid") != null -> "author"
                    feed -> "following"
                    "/arc/search?" in url -> "uploads"
                    else -> null
                }
                // Only log coarse outcomes. Request URLs, account IDs and response bodies stay private.
                fun trace(code: Int?, data: JSONObject?) {
                    if (profileSource == null || !debugProfile) return
                    val count = if (profileSource == "uploads") data?.optJSONObject("list")?.optJSONArray("vlist")?.length()
                        else data?.optJSONArray("items")?.length()
                    android.util.Log.i("BiCoBiCo","ProfileFeed source=$profileSource signedIn=${auth != null} web=${clientCookies.isNotEmpty()} " +
                        "http=${response.code} code=$code items=$count more=${data?.optBoolean("has_more")} append=${!request.url.queryParameter("offset").isNullOrEmpty()}")
                }
                val after = response.header("Retry-After")
                if (!response.isSuccessful) {
                    trace(null,null)
                    cooldowns.record(request.url,response.code,after,feed)
                    if (request.url.encodedPath == LIVE_INDEX && response.code in setOf(502,503,504) && after == null)
                        throw IOException()
                    if (request.method == "POST" && response.code >= 500)
                        throw ServiceError("操作结果未知，请先确认状态再重试",response.code)
                    throw ServiceError("请求失败 · HTTP ${response.code}",response.code)
                }
                val root = try { JSONObject(response.body?.string() ?: throw IOException()) }
                catch (e: org.json.JSONException) {
                    if (request.method == "POST") throw ServiceError("操作结果未知，请先确认状态再重试")
                    throw e
                }
                if (request.method == "POST" && root.optInt("code",Int.MIN_VALUE) == Int.MIN_VALUE)
                    throw ServiceError("操作结果未知，请先确认状态再重试")
                val code = root.optInt("code",-1)
                trace(code,root.optJSONObject("data"))
                val challenged = root.optJSONObject("data")?.str("v_voucher")?.isNotBlank() == true
                cooldowns.record(request.url,if (challenged) -352 else code,after,feed)
                when (code) {
                    0 -> Unit
                    -101 -> throw SignedOut()
                    else -> throw ServiceError(root.str("message").take(60).ifBlank { "暂时无法加载" },code)
                }
                (root.optJSONObject("data") ?: root.optJSONObject("result") ?: JSONObject().put("items", root.optJSONArray("data"))) to Cookie.parseAll(request.url, response.headers)
            }
        }

    suspend fun begin(): Scan {
        val j = fetch(PASSPORT + "generate").first
        val url = j.getString("url").toHttpUrl()
        require(url.isHttps && (url.host == "bilibili.com" || url.host.endsWith(".bilibili.com")))
        return Scan(url.toString(), j.getString("qrcode_key"))
    }

    suspend fun poll(scan: Scan): ScanStatus {
        val owner = web
        val url = (PASSPORT + "poll").toHttpUrl().newBuilder().addQueryParameter("qrcode_key", scan.key).build()
        val (data, cookies) = fetch(url.toString())
        val status = scanStatus(data.getInt("code"))
        if (status == ScanStatus.Done) signIn(cookies,owner)
        return status
    }

    private suspend fun signIn(cookies: List<Cookie>, owner: WebRequests) {
        owner.checkSession()
        val session = cookies.lastOrNull { it.name == "SESSDATA" && it.value.isNotBlank() }
            ?: throw ServiceError("未完成验证，请重试或使用扫码登录")
        val csrf = cookies.lastOrNull { it.name == "bili_jct" }?.value
        val value = "SESSDATA=" + session.value + if (csrf.isNullOrBlank()) "" else "; bili_jct=$csrf"
        val candidate = owner.nextSession(value)
        val verified = candidate.verify()
        owner.checkSession()
        loginLock.withLock {
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) {
                    synchronized(vault) {
                        owner.checkSession()
                        vault.save(value)
                    }
                }
                synchronized(vault) {
                    owner.checkSession()
                    activate(candidate,value,verified)
                }
            }
        }
    }

    private fun activate(next: WebRequests, value: String?, verified: Profile?) {
        web.invalidate()
        dynamicPages.clear()
        receipts.clear()
        cookie = value
        user = verified
        web = next
        revision++
        problem = null
        checking = false
    }

    suspend fun challenge(): Challenge {
        val data = fetch("https://passport.bilibili.com/x/passport-login/captcha?source=main_web").first
        val gt = data.getJSONObject("geetest")
        return Challenge(data.getString("token"), gt.getString("gt"), gt.getString("challenge"))
    }

    suspend fun sms(phone: String, proof: Proof): String {
        val result = fetch("https://passport.bilibili.com/x/passport-login/web/sms/send", fields = mapOf(
            "cid" to "86", "tel" to phone, "source" to "main_web", "token" to proof.token,
            "challenge" to proof.challenge, "validate" to proof.validate, "seccode" to proof.seccode)).first
        return result.str("captcha_key").ifEmpty { throw ServiceError("短信未发送，请稍后重试") }
    }

    suspend fun login(phone: String, code: String, key: String) {
        val owner = web
        val (data, cookies) = fetch("https://passport.bilibili.com/x/passport-login/web/login/sms",
            fields = mapOf("cid" to "86", "tel" to phone, "code" to code, "captcha_key" to key,
                "source" to "main_web", "keep" to "true"))
        if (data.optInt("status") != 0) throw ServiceError("账号需要进一步验证，请使用扫码登录")
        signIn(cookies,owner)
    }

    internal suspend fun liveRead(path: String, query: String): JSONObject {
        require(path in setOf(LIVE_INDEX,LIVE_FOLLOW))
        val auth = if (user != null) cookie else null
        val data = fetch("$LIVE_API$path?$query",auth).first
        if (auth != null && auth != cookie) throw CancellationException()
        return data
    }

    suspend fun read(path: String): JSONObject {
        if (path.startsWith(RequestStage.PREVIEW.path + "?")) {
            val url = (API + path).toHttpUrl()
            return web.read(RequestStage.PREVIEW,url.queryParameterNames.associateWith { url.queryParameter(it).orEmpty() })
        }
        return if (user == null) fetch(API + path).first else get(path)
    }

    internal suspend fun profileQuery(fields: Map<String,String>) = web.signedQuery(fields)

    suspend fun videoDetail(bvid: String, aid: Long): JSONObject {
        val fields = when {
            bvid.startsWith("BV") -> mapOf("bvid" to bvid)
            aid > 0 -> mapOf("aid" to aid.toString())
            else -> throw ServiceError("缺少视频标识")
        }
        return web.read(RequestStage.DETAIL,fields)
    }

    private val chatDevice = java.util.UUID.randomUUID().toString().uppercase()

    suspend fun sendChatImage(peer: Long, bytes: ByteArray) {
        val auth = cookie ?: throw SignedOut()
        val owner = revision
        val csrf = auth.substringAfter("; bili_jct=", "")
        if (csrf.isBlank()) throw ServiceError("请重新登录后发送图片")
        val info = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,info)
        val mime = info.outMimeType ?: throw ServiceError("无法读取图片")
        val ext = mime.substringAfter('/')
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("biz","im").addFormDataPart("csrf",csrf)
            .addFormDataPart("file_up","image.$ext",bytes.toRequestBody(mime.toMediaType())).build()
        val data = execute("$API/x/dynamic/feed/draw/upload_bfs",auth,null,"",form).first
        if (owner != revision || auth != cookie) throw CancellationException()
        val url = messageImage(data.str("image_url"))
        if (url.isEmpty()) throw ServiceError("未获取到图片地址，请重试")
        val payload = JSONObject().put("url",url).put("width",data.optInt("image_width",info.outWidth))
            .put("height",data.optInt("image_height",info.outHeight)).put("imageType",ext)
            .put("original",1).put("size",data.optDouble("img_size",bytes.size/1024.0))
        changeChat(peer,ChatAction.IMAGE,content = payload.toString())
    }

    suspend fun changeChat(peer: Long, action: ChatAction, seq: Long = 0, content: String = "",
                           reportReason: Int = 0): JSONObject {
        val auth = cookie ?: throw SignedOut()
        val me = user ?: throw SignedOut()
        val csrf = auth.substringAfter("; bili_jct=", "")
        if (csrf.isBlank()) throw ServiceError("请重新登录后操作私信")
        val request = chatRequest(me.id,peer,action,seq,content,csrf,chatDevice,System.currentTimeMillis()/1000,reportReason)
        val owner = web
        val signed = owner.signedQuery(request.query ?: request.body)
        if (web !== owner || auth != cookie || me.id != user?.id) throw CancellationException()
        // Keep CSRF and message content out of URLs. Session operations use a signed form.
        val suffix = if (request.query == null) "" else "?$signed"
        val body = if (request.query != null) request.body else request.body + signed.split('&').filter {
            it.startsWith("wts=") || it.startsWith("w_rid=")
        }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val data = fetch("$CHAT/${request.path}$suffix",auth,body).first
        if (auth != cookie || me.id != user?.id) throw CancellationException()
        return data
    }

    suspend fun messageData(url: String): JSONObject {
        val auth = cookie ?: throw SignedOut()
        val data = fetch(url, auth).first
        if (auth != cookie) throw CancellationException()
        return data
    }

    suspend fun submit(path: String, fields: Map<String, String>) : JSONObject {
        val owner = web
        val auth = cookie ?: throw ServiceError("请先在「我的」登录")
        val stage = if (path == LIVE_MESSAGE) RequestStage.SEND else RequestStage.entries.find { it.write && it.path == path }
        if (stage != null) return owner.submit(stage,fields)
        val csrf = auth.substringAfter("; bili_jct=", "")
        if (csrf.isBlank()) throw ServiceError("旧登录缺少操作凭据，请在「我的」重新登录")
        val params = fields + ("csrf" to csrf)
        val data = fetch(API + path,auth,params).first
        if (web !== owner || auth != cookie) throw CancellationException()
        return data
    }

    suspend fun sendDanmaku(clip: Clip, message: String, progress: Long) {
        submit(if (clip.live) LIVE_MESSAGE else "/x/v2/dm/post",
            danmakuFields(clip,message,progress,System.currentTimeMillis()))
    }

    suspend fun restore() {
        val owner = web
        loginLock.withLock {
            owner.checkSession()
            restore(owner)
        }
    }

    private suspend fun restore(owner: WebRequests) {
        checking = true
        problem = null
        try {
            val saved = withContext(Dispatchers.IO) { synchronized(vault) { vault.load() } } ?: return
            owner.checkSession()
            val candidate = owner.nextSession(saved)
            val verified = candidate.verify()
            synchronized(vault) {
                owner.checkSession()
                activate(candidate,saved,verified)
            }
        } catch (e: SignedOut) {
            expire(owner)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (web === owner) problem = (e as? ServiceError)?.message ?: "无法恢复登录，请重试或重新扫码"
        } finally { if (web === owner) checking = false }
    }

    private fun expire(owner: WebRequests): Unit = synchronized(vault) {
        if (web === owner) {
            logout()
            problem = "登录已过期，请重新扫码"
        }
    }

    fun logout() = synchronized(vault) {
        vault.clear()
        activate(web.nextSession(null),null,null)
    }

    suspend fun get(path: String): JSONObject {
        val owner = web
        val auth = cookie ?: throw SignedOut()
        return try {
            val result = fetch(API + path, auth).first
            if (cookie != auth || web !== owner) throw CancellationException()
            result
        } catch (e: IOException) {
            throw ServiceError(when (e) {
                is java.net.SocketTimeoutException -> "请求超时，请重试"
                is java.net.UnknownHostException -> "无法连接到哔哩哔哩"
                else -> "网络连接失败 · ${e.javaClass.simpleName}"
            }, cause = e)
        } catch (e: SignedOut) {
            owner.checkSession()
            throw e
        }
    }

    suspend fun enrich() {
        val current = user ?: return
        val stats = get("/x/web-interface/nav/stat")
        if (user?.id != current.id) return
        user = current.copy(following = stats.optLong("following"), fans = stats.optLong("follower"),
            posts = stats.optLong("dynamic_count"))
        val card = get("/x/web-interface/card?mid=${current.id}").optJSONObject("card")
        if (user?.id == current.id) user = user?.copy(signature = card?.str("sign").orEmpty())
    }
}
