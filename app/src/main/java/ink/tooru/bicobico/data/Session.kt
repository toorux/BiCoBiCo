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
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

private const val ALIAS = "bicobico.session.v1"
internal const val LOGIN_UNAVAILABLE = "移动客户端配置缺失或无效，无法新增登录。已有会话和访客访问仍可用。"
private const val API = "https://api.bilibili.com"
private const val DYNAMIC_THUMB = "/x/dynamic/feed/dyn/thumb"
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

internal interface AccountStore {
    fun load(): String?
    fun save(value: String)
}

private class Vault(context: Context) : AccountStore {
    private val file = android.util.AtomicFile(File(context.noBackupFilesDir, "account.bin"))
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
    override fun load(): String? = if (file.baseFile.exists()) unseal(key(),file.readFully()) else null
    override fun save(value: String) {
        val bytes = seal(key(),value)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}

internal fun viewingPreferences(id: Long) = if (id > 0) "local_viewing_$id" else "local_viewing"

internal class Challenge(val token: String, val gt: String, val challenge: String)
internal class Proof(val token: String, val challenge: String, val validate: String, val seccode: String)
internal class SignedOut : Exception()
internal class Scan(val url: String, val key: String, val mobile: Boolean = false,
                    val owner: WebRequests? = null, val deadline: Long = Long.MAX_VALUE) {
    fun secondsLeft(now: Long): Int {
        val ms = (deadline - now).coerceIn(0L,180000L)
        return ((ms + 999) / 1000).toInt()
    }

    val polling = Mutex()
    var confirmed = false
    var retryMs = 1000L
    var interrupted = false
}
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
internal class Account(
    private val preferences: android.content.SharedPreferences,
    private val vault: AccountStore,
    transport: okhttp3.OkHttpClient,
    private val device: DeviceInfo,
    config: MobileClient?,
    private val debugProfile: Boolean = false,
    private val now: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = android.os.SystemClock::elapsedRealtime
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("presentation",0),
        Vault(context.applicationContext),Bili.client,DeviceInfo.from(context.applicationContext),
        (context.applicationContext as? MobileProvider)?.mobileClient,
        context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    )
    val dynamicPages = DynamicPages()
    var followRevision by mutableIntStateOf(0)
        private set
    var unfollowed by mutableStateOf(emptySet<Long>())
        private set

    internal fun followChanged(mid: Long, following: Boolean, expected: Int) = synchronized(vault) {
        if (revision != expected) throw CancellationException()
        unfollowed = if (following) unfollowed - mid else unfollowed + mid
        dynamicPages.invalidateFeed()
        followRevision++
    }
    val livePreference get() = preferences.getString("livePreference",null)
    fun rememberLine(line: LiveLine) {
        preferences.edit().putString("livePreference",line.preference).apply()
    }
    var textHomeTabs by mutableStateOf(preferences.getBoolean("textHomeTabs",false))
        private set
    fun updateTextHomeTabs(enabled: Boolean) {
        textHomeTabs = enabled
        preferences.edit().putBoolean("textHomeTabs",enabled).apply()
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
    var refreshHomeOnStart by mutableStateOf(preferences.getBoolean("refreshHomeOnStart",false))
        private set
    fun updateRefreshHomeOnStart(enabled: Boolean) {
        refreshHomeOnStart = enabled
        preferences.edit().putBoolean("refreshHomeOnStart",enabled).apply()
    }
    var keepHomeOnRefresh by mutableStateOf(preferences.getBoolean("keepHomeOnRefresh",true))
        private set
    fun updateKeepHomeOnRefresh(enabled: Boolean) {
        keepHomeOnRefresh = enabled
        preferences.edit().putBoolean("keepHomeOnRefresh",enabled).apply()
    }
    // A restored login obeys the startup preference. An explicit change always gets a fresh first page.
    @Volatile private var changedLogin = false
    val refreshCachedHome get() = refreshHomeOnStart || changedLogin
    var showBadge by mutableStateOf(preferences.getBoolean("badge", true))
        private set
    var inboxCounts by mutableStateOf(emptyMap<Inbox,Int>())
    val noticeMarks = mutableStateMapOf<Inbox,NoticeMarks>()
    fun unreadFor(kind: Inbox) = maxOf(inboxCounts[kind] ?: 0,noticeMarks[kind]?.count ?: 0)
    val unreadCount get() = Inbox.entries.sumOf(::unreadFor)
    var inboxVersion by mutableIntStateOf(0)
    val receipts = ChatReceipts()
    fun setBadge(enabled: Boolean) {
        showBadge = enabled
        if (!enabled) {
            inboxCounts = emptyMap()
            noticeMarks.clear()
        }
        preferences.edit().putBoolean("badge",enabled).apply()
    }
    var syncProgress by mutableStateOf(preferences.getBoolean("syncProgress",true))
        private set
    var syncIssue by mutableStateOf<String?>(null)
    var historyVersion by mutableIntStateOf(0)
    val progress by lazy { ProgressSync(this) }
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
        inboxCounts = emptyMap()
        noticeMarks.clear()
        progress.reset()
        syncIssue = null
        hidden = emptySet()
        feedback = emptySet()
        preferences.edit().remove("hidden_${user?.id ?: 0}").apply()
    }
    private val loginLock = Mutex()
    private val http = transport.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).followRedirects(false).followSslRedirects(false).build()
    internal val imClient by lazy { http.newBuilder().singleAttempt().mobileTransport().callTimeout(8,java.util.concurrent.TimeUnit.SECONDS).build() }
    private val writeHttp = http.newBuilder().retryOnConnectionFailure(false).build()
    private val resumeHttp = http.newBuilder().callTimeout(2100,java.util.concurrent.TimeUnit.MILLISECONDS).build()
    private val mobile = config?.let {
        MobileApi(it,http,now,device,EndpointLimits(elapsed))
    }
    val supportsMobile get() = mobile != null
    var recommendationSource by mutableStateOf(
        RecommendationSource.entries.find { it.name == preferences.getString("recommendationSource",null) }
            ?: if (supportsMobile && preferences.getBoolean("mobileFeed",true)) RecommendationSource.PHONE
            else RecommendationSource.WEB
    )
        private set
    val mobileFeed get() = supportsMobile && recommendationSource != RecommendationSource.WEB
    fun updateRecommendationSource(source: RecommendationSource) {
        if (recommendationSource == source) return
        recommendationSource = source
        preferences.edit().putString("recommendationSource",source.name).apply()
    }
    var mobileDm by mutableStateOf(supportsMobile && preferences.getBoolean("mobileDm",true))
        private set
    fun enableMobileFeed(enabled: Boolean) {
        if (!supportsMobile) return
        updateRecommendationSource(if (enabled) RecommendationSource.PHONE else RecommendationSource.WEB)
    }
    fun enableMobileDm(enabled: Boolean) {
        val client = mobile?.config ?: return
        synchronized(vault) {
            mobileDm = enabled
            sessions.values.forEach { session ->
                session.dmConfig = client
                session.dmApp = client.mobiApp.takeIf { enabled && session.lease != null }
            }
        }
        preferences.edit().putBoolean("mobileDm",enabled).apply()
    }
    fun matches(token: MobileToken) = token.audience == mobile?.config?.audience
    private val phoneClient get() = mobile?.config?.mobiApp == ANDROID_PHONE
    val homeCacheKey get() = when {
        !mobileFeed || homeWeb.lease == null -> "homeRecommendations"
        recommendationSource == RecommendationSource.TABLET -> "homeRecommendations_tablet"
        phoneClient -> "homeRecommendations_android"
        else -> "homeRecommendations"
    }
    private val base: WebRequests = WebRequests(http,null,expired = {
        withContext(Dispatchers.IO) { expire(it) }
    },now = now)
    var accounts by mutableStateOf(Accounts())
        private set
    private var storageFailed by mutableStateOf(false)
    @Volatile private var sessions: Map<Long,WebRequests> = mapOf(0L to base.nextSession(null).apply { deviceInfo = device })
    private var activeSession = sessions.getValue(0L)
    val web get() = synchronized(vault) { activeSession }
    val videoWeb get() = web
    val homeWeb get() = web
    val historyWeb get() = web
    val videoUser get() = videoWeb.identity?.profile
    val historyId get() = accounts.activeId
    val historyUser get() = historyWeb.identity?.takeIf { it.cookies.header(navUrl,now()) != null }?.profile
    val recommendationId get() = accounts.activeId
    private val cookie get() = web.auth
    var user by mutableStateOf<Profile?>(null)
        private set
    var checking by mutableStateOf(true)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var revision by mutableIntStateOf(0)
        private set

    private suspend fun fetch(url: String, auth: String? = null, fields: Map<String, String>? = null,
                              owner: WebRequests = web): Pair<JSONObject,List<Cookie>> {
        val stamp = owner.verificationStamp()
        // Ranking must use the same web context as the navigation request that supplied its WBI keys.
        val useContext = fields == null && url.startsWith("$API/") &&
            url.toHttpUrl().let { isProfileEndpoint(it) || isRankEndpoint(it) }
        val client = if (useContext) owner.clientCookies() else ""
        owner.checkSession()
        if (auth != null && auth != owner.auth) throw CancellationException()
        return try {
            execute(url,auth,fields,client,session = owner).also { owner.checkSession() }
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
                                upload: MultipartBody? = null, session: WebRequests = web) =
        withContext(Dispatchers.IO) {
            val chat = url.startsWith("$CHAT/") || upload != null
            val thumb = url.startsWith("$API$DYNAMIC_THUMB?")
            val relation = url.startsWith("$API/x/relation/modify?")
            val deletingHistory = url == API + HISTORY_DELETE && fields != null
            val desktop = chat || thumb || relation || "/heartbeat" in url || "/feedback/dislike" in url ||
                url.startsWith("$LIVE_API/") || "/space/wbi/" in url || url.startsWith("$API/x/polymer/web-dynamic/")
            val agent = if (desktop) Bili.WEB_UA else Bili.UA
            val request = Request.Builder().url(url).header("User-Agent", agent)
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", when {
                    relation -> "https://space.bilibili.com/${fields?.get("fid")}/dynamic"
                    chat -> "https://message.bilibili.com/"
                    url.startsWith("$LIVE_API/") -> "https://live.bilibili.com/"
                    "/feed/space?" in url ->
                        "https://space.bilibili.com/${url.toHttpUrl().queryParameter("host_mid")}/dynamic"
                    "/space/wbi/arc/search?" in url ->
                        "https://space.bilibili.com/${url.toHttpUrl().queryParameter("mid")}"
                    thumb || url.startsWith("$API/x/polymer/web-dynamic/") -> "https://t.bilibili.com/"
                    else -> "https://www.bilibili.com/"
                }).apply {
                    if (chat) header("Origin","https://message.bilibili.com")
                    if (thumb) header("Origin","https://t.bilibili.com")
                    if (upload != null) post(oneShot(upload))
                    if (relation || "/feed/space?" in url || "/space/wbi/arc/search?" in url)
                        header("Origin","https://space.bilibili.com")
                    fields?.let { params ->
                        if (thumb) {
                            val json = JSONObject().put("dyn_id_str",params.getValue("dyn_id_str"))
                                .put("up",params.getValue("up").toInt())
                            post(oneShot(json.toString().toRequestBody("application/json".toMediaType())))
                        } else post(formBody(params))
                    }
                    if (auth != null) {
                        require(webTarget(url.toHttpUrl()))
                        require(url.startsWith("$API/") || url.startsWith("https://api.vc.bilibili.com/") ||
                            url.startsWith("https://message.bilibili.com/") || (fields == null && url.startsWith("$LIVE_API/")))
                    }
                    val cookies = listOfNotNull(auth,clientCookies.takeIf { it.isNotEmpty() })
                    if (!deletingHistory && cookies.isNotEmpty()) header("Cookie",cookies.joinToString("; "))
                }.build()
            val resume = "/season/user/status?" in url
            cooldowns.check(request.url)
            val client = when {
                deletingHistory -> writeHttp.historyDeleteClient(session.identity?.id ?: throw SignedOut(),auth ?: throw SignedOut())
                fields != null || upload != null -> writeHttp
                resume -> resumeHttp
                else -> http
            }
            val community = communityStage(request.url.encodedPath,fields?.get("act"))
            calls.execute(client,request,session,fields = fields) {
                session.checkSession()
                if (auth != null && auth != session.auth) throw CancellationException()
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
                    community?.record(response.code)
                    trace(null,null)
                    cooldowns.record(request.url,response.code,after,feed)
                    if (request.method == "POST" && response.code >= 500)
                        throw ServiceError("操作结果未知，请先确认状态再重试",response.code)
                    throw ServiceError("请求失败 · HTTP ${response.code}",response.code)
                }
                val root = try { JSONObject(response.body?.string() ?: throw IOException()) }
                catch (e: org.json.JSONException) {
                    community?.record(response.code,invalid = true)
                    if (request.method == "POST") throw ServiceError("操作结果未知，请先确认状态再重试")
                    throw e
                }
                if (request.method == "POST" && root.optInt("code",Int.MIN_VALUE) == Int.MIN_VALUE)
                    throw ServiceError("操作结果未知，请先确认状态再重试")
                val code = root.optInt("code",-1)
                // optInt also coerces strings and truncates fractional numbers.
                if (deletingHistory && code == 0 && (root.opt("code") as? Number)?.toDouble() != 0.0)
                    throw ServiceError("删除结果未知，请先刷新观看历史")
                trace(code,root.optJSONObject("data"))
                val challenged = root.optJSONObject("data")?.str("v_voucher")?.isNotBlank() == true
                community?.record(response.code,if (challenged) -352 else code,!root.has("code"))
                cooldowns.record(request.url,if (challenged) -352 else code,after,feed)
                if (thumb && code == 0 && (challenged || (root.opt("code") as? Number)?.toDouble() != 0.0))
                    throw ServiceError("点赞结果未知，请先刷新动态")
                if (community == RequestStage.WEB_SEND && code != 0 && code != -101) {
                    val reason = root.str("message").ifBlank { root.str("msg") }.trim().take(120)
                    val hint = reason.takeUnless { it.isBlank() || it == "0" } ?: "服务端未提供具体原因"
                    throw ServiceError("私信操作失败（$code）· $hint",code)
                }
                when (code) {
                    0 -> Unit
                    -101 -> throw SignedOut()
                    else -> throw ServiceError("请求未完成（$code）",code)
                }
                session.acceptCookies(response,auth)
                (root.optJSONObject("data") ?: root.optJSONObject("result") ?: JSONObject().put("items", root.optJSONArray("data"))) to Cookie.parseAll(request.url, response.headers)
            }
        }

    @Volatile private var currentScan: Scan? = null
    private fun loginApi() = mobile ?: throw ServiceError(LOGIN_UNAVAILABLE)

    var openProfileAfterLogin by mutableStateOf(false)
        private set
    fun profileOpened() { openProfileAfterLogin = false }

    private var scanGeneration = 0L
    suspend fun begin(): Scan {
        val generation = synchronized(vault) {
            currentScan = null
            ++scanGeneration
        }
        val owner = web
        val scan = loginApi().begin()
        val deadline = elapsed() + 180000
        currentCoroutineContext().ensureActive()
        return synchronized(vault) {
            owner.checkSession()
            if (generation != scanGeneration) throw CancellationException()
            Scan(scan.url,scan.key,scan.mobile,owner,deadline).also { currentScan = it }
        }
    }

    suspend fun poll(scan: Scan): ScanStatus {
        if (!scan.polling.tryLock()) return if (scan.confirmed) ScanStatus.Confirm else ScanStatus.Waiting
        return try {
            if (currentScan !== scan) ScanStatus.Expired else pollOnce(scan).also {
                if (it == ScanStatus.Expired || it == ScanStatus.Done) cancelScan(scan)
            }
        } catch (e: Exception) {
            cancelScan(scan)
            throw e
        } finally { scan.polling.unlock() }
    }

    fun cancelScan(scan: Scan) = synchronized(vault) {
        if (currentScan === scan) currentScan = null
    }

    private suspend fun pollOnce(scan: Scan): ScanStatus {
        val owner = requireNotNull(scan.owner)
        owner.checkSession()
        if (elapsed() >= scan.deadline) return ScanStatus.Expired
        val result = try { loginApi().poll(scan) }
        catch (e: ServiceError) {
            if (currentScan !== scan || elapsed() >= scan.deadline) return ScanStatus.Expired
            val recover = when (e) {
                is WireFailure -> (e.cause as? java.io.IOException)?.transient() == true
                is EndpointWait -> e.status == 429 || e.status in 500..599
                else -> e.recoverable && (e.status in 500..599 || e.status in 86000..86999)
            }
            if (!recover) throw e
            scan.interrupted = true
            scan.retryMs = if (e is EndpointWait) e.seconds.coerceAtMost(180)*1000
                else 1000L
            return if (scan.confirmed) ScanStatus.Confirm else ScanStatus.Waiting
        }
        if (currentScan !== scan || elapsed() >= scan.deadline) return ScanStatus.Expired
        scan.interrupted = false
        scan.retryMs = 1000
        if (result.status == ScanStatus.Confirm) scan.confirmed = true
        result.issued?.let { signIn(it.cookies,owner,it.token,scan) }
        return if (result.status == ScanStatus.Waiting && scan.confirmed) ScanStatus.Confirm else result.status
    }

    private suspend fun verifiedLogin(owner: WebRequests, input: List<Cookie>, token: MobileToken?): Identity {
        val cookies = loginCookies(input,now())
        val candidate = owner.nextSession(requireNotNull(cookies.header(navUrl,now())))
        var received = emptyList<Cookie>()
        candidate.updateCookies = { _,updates -> received = updates }
        val profile = candidate.verify()
        owner.checkSession()
        val changed = mergeCookies(cookies,received,now())
        val value = changed.header(navUrl,now()) ?: throw SignedOut()
        if (changed.first().value != cookies.first().value && owner.nextSession(value).verify().id != profile.id)
            throw SignedOut()
        if (token != null) {
            if (token.expiresAt <= now()) throw ServiceError("移动授权已过期")
            require(changed.any { it.name == "bili_jct" })
            require(changed.single { it.name == "DedeUserID" }.value == token.mid.toString())
        }
        return Identity(profile,changed,token)
    }

    private suspend fun signIn(input: List<Cookie>, owner: WebRequests, token: MobileToken,
                               scan: Scan? = null, sms: SmsTicket? = null) {
        val identity = try {
            owner.checkSession()
            verifiedLogin(owner,input,token)
        } catch (e: Exception) {
            throw AuthFailure.wrap(AuthStage.ACCOUNT_CHECK,e)
        }
        try {
            loginLock.withLock {
                withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()
                    synchronized(vault) {
                        owner.checkSession()
                        job.ensureActive()
                        if (scan != null && (scan !== currentScan || elapsed() >= scan.deadline)) throw ServiceError("二维码已过期")
                        if (sms != null && (sms !== activeSms || elapsed() >= sms.deadline))
                            throw AuthFailure.create(AuthStage.ACCOUNT_CHECK,AuthKind.STATE,
                                "短信验证码已过期，请重新获取")
                        if (storageFailed) throw AuthFailure.create(AuthStage.ACCOUNT_SAVE,AuthKind.STORAGE,
                            "请先重试恢复或清除损坏的本机存储")
                        val savedAt = now()
                        val fresh = identity.cookies.filter { it.expiresAt > savedAt }
                        if (token.expiresAt <= savedAt || !fresh.map { it.name }.containsAll(requiredLoginCookies))
                            throw ServiceError("本次登录授权已过期，请重新登录")
                        commit(accounts.login(identity.copy(cookies = fresh)),interactiveLogin = true)
                        mobile?.retireGuest()
                    }
                }
            }
        } catch (e: Exception) {
            throw AuthFailure.wrap(AuthStage.ACCOUNT_SAVE,e)
        }
    }

    // The file, active account and revision change together. Old owners never
    // resolve their UID through a new map, even if the same UID logs in again.
    private fun commit(next: Accounts, save: Boolean = true, interactiveLogin: Boolean = false,
                       restoring: Boolean = false) {
        if (save) vault.save(next.encode())
        val bindings = (next.users.keys + 0L).associateWith { id ->
            val identity = next.users[id]
            base.nextSession(identity?.cookies?.header(navUrl,now())).apply {
                this.identity = identity
                deviceInfo = device
                dmConfig = mobile?.config
                updateCookies = { sent,changes -> rotate(this,sent,changes) }
                val token = identity?.mobile
                if (token != null && mobile != null && token.audience == mobile.config.audience) {
                    lease = MobileLease(mobile.config,token,now,mobile) { value ->
                        synchronized(vault) {
                            checkSession()
                            val current = accounts.users.getValue(id)
                            // A revoked dual login must not look like a pre-upgrade Web-only login on restart.
                            val changed = accounts.replace(current.copy(mobile = value,mobileRevoked = value == null))
                            vault.save(changed.encode())
                            accounts = changed
                            this.identity = changed.users.getValue(id)
                            if (value == null) {
                                lease = null
                                dmApp = null
                                problem = "登录已失效，请重新登录"
                            }
                        }
                    }
                    if (mobileDm) dmApp = mobile.config.mobiApp
                }
            }
        }
        currentScan = null
        activeSms = null
        sessions.values.forEach { it.invalidate() }
        dynamicPages.clear()
        unfollowed = emptySet()
        receipts.clear()
        noticeMarks.clear()
        changedLogin = interactiveLogin || (!restoring && accounts.activeId != next.activeId)
        accounts = next
        sessions = bindings
        activeSession = bindings.getValue(next.activeId)
        user = next.users[next.activeId]?.takeIf { it.cookies.header(navUrl,now()) != null }?.profile
        inboxCounts = emptyMap()
        hidden = emptySet()
        feedback = emptySet()
        inboxVersion = 0
        openProfileAfterLogin = interactiveLogin
        revision++
        problem = null
        checking = false
    }

    private suspend fun rotate(owner: WebRequests, sent: String, changes: List<Cookie>) {
        val snapshot = owner.identity ?: return
        if (sent != owner.auth) return
        val proposed = mergeCookies(snapshot.cookies,changes,now())
        val header = proposed.header(navUrl,now())
        if (header != null && proposed.first().value != snapshot.cookies.first().value) {
            // A server rotation must never silently turn an assigned account into another one.
            val profile = owner.nextSession(header).verify()
            if (profile.id != snapshot.id) throw ServiceError("登录信息不匹配，请重新授权")
        }
        synchronized(vault) {
            applyCookies(owner,sent,changes)
        }
    }

    private fun applyCookies(owner: WebRequests, sent: String, changes: List<Cookie>) {
        owner.checkSession()
        val current = accounts.users.getValue(requireNotNull(owner.identity).id)
        if (sent != owner.auth) return
        val cookies = mergeCookies(current.cookies,changes,now())
        if (cookies == current.cookies) return
        val value = cookies.header(navUrl,now())
        if (value == null) {
            commit(accounts.replace(current.copy(cookies = emptyList())))
            throw SignedOut()
        }
        val updated = current.copy(cookies = cookies)
        val next = accounts.replace(updated)
        vault.save(next.encode())
        accounts = next
        owner.identity = updated
    }

    suspend fun homeCards(index: Int, more: Boolean): HomeRecommendations {
        val source = recommendationSource
        val owner = homeWeb
        val lease = owner.lease
        if (mobile != null && mobileFeed && lease != null) {
            val ownerId = owner.identity?.id ?: throw SignedOut()
            var token: MobileToken? = null
            try {
                token = lease.acquire()
                fun checkOwner() {
                    owner.checkSession()
                    if (owner.lease !== lease || token.mid != ownerId) throw CancellationException()
                }
                checkOwner()
                val cards = mobile.feed(index,token,device,more,tablet = source == RecommendationSource.TABLET,check = ::checkOwner)
                checkOwner()
                if (cards.isEmpty() && !more) throw ServiceError("暂时没有推荐内容")
                Diagnostics.record(AppEvent.HOME_MOBILE)
                return HomeRecommendations(cards,index + 1)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SignedOut) {
                token?.let { lease.reject(it) }
            } catch (e: ServiceError) {
                if (e.status == 401) token?.let { lease.reject(it) }
                if (!e.recoverable || e.status in setOf(400,403,412,429,451,-412,-403,-352))
                    throw e
            } catch (_: IOException) {
            }
            // A rejected lease is cleared in place. A replacement session must never finish this request.
            owner.checkSession()
            Diagnostics.record(AppEvent.HOME_FALLBACK)
        }
        owner.checkSession()
        if (owner.identity != null && owner.auth == null) throw SignedOut()
        val cards = recommendationCards(owner.read(RequestStage.HOME,recommendationFields(index)),more)
        owner.checkSession()
        Diagnostics.record(if (owner.identity == null) AppEvent.HOME_GUEST else AppEvent.HOME_WEB)
        return HomeRecommendations(cards,index + 1,fromWeb = true)
    }

    private val smsLock = Mutex()
    @Volatile private var activeSms: SmsTicket? = null
    @Volatile private var smsRetryAt = 0L
    fun smsSubmitWaitSeconds() = mobile?.smsWait(submit = true) ?: 0
    fun smsWaitSeconds() = maxOf(mobile?.smsWait(submit = false) ?: 0,
        ((smsRetryAt-elapsed()+999)/1000).coerceIn(0,Int.MAX_VALUE.toLong()).toInt())
    fun cancelSms() = synchronized(vault) { activeSms = null }

    fun validSms(ticket: SmsTicket) =
        ticket === activeSms && ticket.owner === web && elapsed() < ticket.deadline

    fun canSubmitSms(ticket: SmsTicket?, code: String, busy: Boolean) =
        !busy && ticket != null && !ticket.submitted && validSms(ticket) && smsSubmitWaitSeconds() == 0 &&
            validSmsCode(code)

    private fun checkSms(ticket: SmsTicket) {
        if (!validSms(ticket)) {
            synchronized(vault) { if (activeSms === ticket) activeSms = null }
            throw AuthFailure.create(AuthStage.LOGIN_RESPONSE,AuthKind.STATE,"短信验证码已过期，请重新获取")
        }
    }

    suspend fun requestSms(number: SmsNumber, verify: suspend (Challenge) -> Proof): SmsTicket {
        if (!smsLock.tryLock()) throw AuthFailure.create(
            AuthStage.SEND_SMS,AuthKind.RESTRICTED,"正在处理短信验证，请稍候"
        )
        try {
            val api = loginApi()
            val ticket = SmsTicket(number,web,Long.MAX_VALUE)
            val previous = synchronized(vault) {
                ticket.owner.checkSession()
                val old = activeSms?.takeIf {
                    it.number.cid == number.cid && it.number.phone == number.phone &&
                        !it.submitted && validSms(it)
                }
                activeSms = old
                val wait = smsWaitSeconds()
                if (wait > 0) throw AuthFailure.create(
                    AuthStage.SEND_SMS,AuthKind.RATE_LIMIT,"请 $wait 秒后再获取验证码"
                )
                activeSms = ticket
                old
            }
            try {
                val key = mobileSms(ticket,api,verify)
                currentCoroutineContext().ensureActive()
                synchronized(vault) {
                    checkSms(ticket)
                    ticket.key = key
                    ticket.deadline = elapsed()+300_000
                    smsRetryAt = elapsed()+60_000
                }
                return ticket
            } catch (e: Exception) {
                val wire = e.cause as? WireFailure
                val unsent = currentCoroutineContext().isActive && e is AuthFailure && e.stage == AuthStage.SEND_SMS &&
                    (wire?.phase == WirePhase.CONNECT || (e.cause as? EndpointWait)?.local == true)
                synchronized(vault) {
                    if (activeSms === ticket) activeSms = previous?.takeIf {
                        unsent && it.owner === web && elapsed() < it.deadline
                    }
                }
                if (e is CancellationException || e is AuthFailure) throw e
                throw AuthFailure.wrap(AuthStage.SEND_SMS,e)
            }
        } finally { smsLock.unlock() }
    }

    private suspend fun mobileSms(ticket: SmsTicket, api: MobileApi, verify: suspend (Challenge) -> Proof): String {
        var lastTimestamp = 0L
        val seen = mutableSetOf<String>()
        var proof: Proof? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            checkSms(ticket)
            lastTimestamp = maxOf(lastTimestamp+1,now())
            val sessionId = smsSessionId(api.config.buvid ?: api.config.localId,lastTimestamp)
            val reply = try {
                api.sendSms(ticket.number,sessionId,proof,device,
                    dispatch = { smsRetryAt = elapsed()+60_000 },
                    challenged = { smsRetryAt = 0L }) { checkSms(ticket) }
            } catch (e: Exception) {
                if (e is WireFailure && e.phase == WirePhase.CONNECT) smsRetryAt = 0L
                // Actual endpoint limits are tracked independently of the ambiguous-send guard.
                if (e is EndpointWait && e.status == 429) smsRetryAt = 0L
                throw AuthFailure.wrap(AuthStage.SEND_SMS,e)
            }
            reply.key?.let { return it }
            val challenge = requireNotNull(reply.challenge)
            if (seen.size >= 3 || !seen.add(challenge.challenge))
                throw AuthFailure.create(AuthStage.HUMAN_VERIFY,AuthKind.STATE,
                    "安全验证重复，请稍后重新获取")
            checkSms(ticket)
            proof = try {
                verify(challenge)
            } catch (e: Exception) {
                throw AuthFailure.wrap(AuthStage.HUMAN_VERIFY,e)
            }
            if (proof.token != challenge.token || proof.validate.isBlank() || proof.seccode.isBlank() ||
                proof.challenge.isBlank()) throw AuthFailure.create(
                AuthStage.HUMAN_VERIFY,AuthKind.INCOMPLETE,"安全验证未完成"
            )
        }
    }

    suspend fun login(ticket: SmsTicket, code: String) {
        if (!validSmsCode(code)) throw AuthFailure.create(
            AuthStage.LOGIN_REQUEST,AuthKind.INVALID_CODE,"请检查短信验证码"
        )
        if (!smsLock.tryLock()) throw AuthFailure.create(
            AuthStage.LOGIN_RESPONSE,AuthKind.RESTRICTED,"正在验证，请稍候"
        )
        try {
            checkSms(ticket)
            if (ticket.submitted) throw AuthFailure.create(
                AuthStage.LOGIN_RESPONSE,AuthKind.STATE,"本次验证码已提交，请重新获取"
            )
            val issued = loginApi().loginSms(ticket,code,device) { checkSms(ticket) }
            signIn(issued.cookies,ticket.owner,issued.token,sms = ticket)
        } catch (e: Exception) {
            throw AuthFailure.wrap(AuthStage.LOGIN_RESPONSE,e)
        } finally { smsLock.unlock() }
    }

    internal suspend fun recommendationData(path: String, owner: WebRequests = homeWeb): JSONObject {
        owner.checkSession()
        if (owner !== homeWeb) throw CancellationException()
        val data = fetch(API + path,owner.auth,owner = owner).first
        if (owner !== homeWeb) throw CancellationException()
        return data
    }

    internal suspend fun liveRead(path: String, query: String): JSONObject {
        require(path in setOf(LIVE_INDEX,LIVE_FOLLOW))
        val owner = web
        val data = fetch("$LIVE_API$path?$query",owner.auth,owner = owner).first
        owner.checkSession()
        return data
    }

    // Bind the token, cookie and session revision to the same owner before any suspension.
    internal suspend fun readWithCsrf(path: String, requireLogin: Boolean = false): JSONObject {
        val owner = web
        val auth = owner.auth
        if (requireLogin && auth == null) throw SignedOut()
        val token = auth?.let(::csrf).orEmpty()
        val url = (API + path).toHttpUrl().newBuilder().apply {
            if (token.isNotEmpty()) addQueryParameter("csrf",token)
        }.build()
        return fetch(url.toString(),auth,owner = owner).first
    }

    suspend fun likePost(id: String, liked: Boolean) {
        require(id.isNotEmpty() && id.all { it in '0'..'9' })
        val owner = web
        val auth = owner.auth ?: throw SignedOut()
        val token = csrf(auth)
        if (token.isBlank()) throw ServiceError("请重新登录后操作动态")
        val url = (API + DYNAMIC_THUMB).toHttpUrl().newBuilder().addQueryParameter("csrf",token).build()
        fetch(url.toString(),auth,mapOf("dyn_id_str" to id, "up" to if (liked) "1" else "2"),owner)
        dynamicPages.updateLike(id,liked)
    }

    suspend fun read(path: String): JSONObject {
        if (path.startsWith(RequestStage.PREVIEW.path + "?")) {
            val url = (API + path).toHttpUrl()
            return videoWeb.read(RequestStage.PREVIEW,url.queryParameterNames.associateWith { url.queryParameter(it).orEmpty() })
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
        val csrf = csrf(auth)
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
        val owner = web
        val me = user ?: throw SignedOut()
        if (owner.identity?.id != me.id) throw CancellationException()
        // PiliPlus uses SendMsg for these three operations. Choose once, before any write.
        if (owner.lease != null && !owner.mobileSendRejected &&
            action in setOf(ChatAction.SEND,ChatAction.IMAGE,ChatAction.RECALL)) {
            val payload = sendRequest(me.id,peer,action,content,now()/1000)
            try {
                return sentMessageReply(imCall(owner,ImMethod.SEND,payload))
            } catch (e: ServiceError) {
                // Never replay a write. Only a new user action in this session can use Web IM.
                if (e.status != -663 || owner.auth.isNullOrBlank() || csrf(owner.auth.orEmpty()).isBlank()) throw e
                owner.mobileSendRejected = true
                throw ServiceError("${e.message}。再次操作将使用网页接口",e.status,e)
            }
        }
        val auth = owner.auth ?: throw SignedOut()
        val csrf = csrf(auth)
        if (csrf.isBlank()) throw ServiceError("请重新登录后操作私信")
        val request = chatRequest(me.id,peer,action,seq,content,csrf,chatDevice,now()/1000,reportReason)
        val signed = when (action) {
            ChatAction.MUTE, ChatAction.UNMUTE, ChatAction.REPORT -> null
            else -> owner.signedQuery(request.query ?: request.body)
        }
        if (web !== owner || auth != cookie || me.id != user?.id) throw CancellationException()
        val ack = action == ChatAction.READ
        val suffix = if (ack || request.query != null) "?$signed" else ""
        val body = when {
            ack -> null
            signed == null || request.query != null -> request.body
            else -> request.body + signed.split('&').filter {
                it.startsWith("wts=") || it.startsWith("w_rid=")
            }.associate { it.substringBefore('=') to it.substringAfter('=') }
        }
        val data = fetch("$CHAT/${request.path}$suffix",auth,body,owner).first
        if (owner !== web || me.id != user?.id) throw CancellationException()
        return data
    }

    suspend fun messageData(url: String, owner: WebRequests = web): JSONObject {
        val auth = owner.auth ?: throw SignedOut()
        val data = fetch(url,auth,owner = owner).first
        owner.checkSession()
        return data
    }

    suspend fun submit(path: String, fields: Map<String, String>, expectedRevision: Int? = null): JSONObject {
        val owner = synchronized(vault) {
            if (expectedRevision != null && revision != expectedRevision) throw CancellationException()
            web
        }
        val auth = owner.auth ?: throw ServiceError("请先登录")
        val stage = if (path == LIVE_MESSAGE) RequestStage.SEND else RequestStage.entries.find { it.write && it.path == path }
        val lease = owner.lease
        val feedback = path == "/x/web-interface/feedback/dislike" && mobileFeed
        if (mobile != null && lease != null && (stage == RequestStage.LIKE || stage == RequestStage.COIN || feedback)) {
            val token = lease.acquire()
            fun checkOwner() {
                owner.checkSession()
                if (owner.lease !== lease || owner.identity?.id != token.mid || owner !== web)
                    throw CancellationException()
            }
            checkOwner()
            // A dispatched interaction must never be retried through a second transport.
            return try {
                mobile.interaction(path,fields,token,::checkOwner).also { checkOwner() }
            } catch (e: SignedOut) {
                lease.reject(token)
                throw e
            } catch (e: ServiceError) {
                if (e.status == 401) lease.reject(token)
                throw e
            }
        }
        if (stage != null) return owner.submit(stage,fields)
        val csrf = csrf(auth)
        if (csrf.isBlank()) throw ServiceError("旧登录缺少操作凭据，请在「我的」重新登录")
        val params = fields + ("csrf" to csrf)
        val data = fetch(API + path,auth,params,owner).first
        owner.checkSession()
        return data
    }

    suspend fun sendDanmaku(clip: Clip, message: String, progress: Long) {
        submit(if (clip.live) LIVE_MESSAGE else "/x/v2/dm/post",
            danmakuFields(clip,message,progress,now()))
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
            withContext(Dispatchers.IO) {
                val raw = synchronized(vault) { vault.load() } ?: return@withContext
                val legacy = raw.startsWith("SESSDATA=")
                var next = if (legacy) {
                    Accounts().login(verifiedLogin(owner,legacyCookies(raw),null))
                } else Accounts.decode(raw)
                var warning: String? = null
                val id = next.activeId
                val item = next.users[id]
                if (!legacy && item != null && item.cookies.isNotEmpty()) {
                    val cookie = item.cookies.header(navUrl,now())
                    try {
                        if (cookie == null) throw SignedOut()
                        val verified = verifiedLogin(owner,item.cookies,null)
                        if (verified.id != id) throw SignedOut()
                        next = next.replace(item.copy(profile = verified.profile,cookies = verified.cookies))
                    } catch (e: SignedOut) {
                        next = next.replace(item.copy(cookies = emptyList()))
                        warning = "部分账号登录已过期，请重新登录"
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { warning = "暂未能刷新账号信息，请稍后重试" }
                }
                synchronized(vault) {
                    owner.checkSession()
                    commit(next,legacy || next.encode() != raw,restoring = true)
                    storageFailed = false
                    problem = warning
                }
                // Dormant accounts renew only after an explicit switch.
                val restored = web
                restored.lease?.let { lease ->
                    try { lease.acquire() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        restored.checkSession()
                        problem = "部分账号暂不可用，请稍后重试或重新登录"
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            if (web === owner) {
                storageFailed = true
                problem = "无法恢复登录，原文件已保留。请重试或清除本机账号"
            }
        } finally { if (web === owner) checking = false }
    }

    private fun expire(owner: WebRequests, requested: Boolean = false): Unit = synchronized(vault) {
        val id = owner.identity?.id ?: return@synchronized
        if (sessions[id] === owner) {
            commit(accounts.replace(accounts.users.getValue(id).copy(cookies = emptyList())))
            problem = if (requested) "已退出登录" else "登录已过期，请重新登录"
        }
    }

    fun needsWebLogin(id: Long) = id != 0L && accounts.users[id]?.cookies?.header(navUrl,now()) == null

    fun needsLoginUpgrade(id: Long): Boolean {
        val item = accounts.users[id] ?: return false
        return supportsMobile && !checking && !storageFailed && !item.mobileRevoked &&
            (item.mobile == null || !matches(item.mobile)) && !needsWebLogin(id)
    }

    private fun loginUpgradeKey(id: Long) = if (phoneClient && accounts.users[id]?.mobile != null)
        "androidPhoneUpgradeShown_$id" else "loginUpgradeShown_$id"

    fun shouldPromptLoginUpgrade(id: Long) = id == accounts.activeId && needsLoginUpgrade(id) &&
        !preferences.getBoolean(loginUpgradeKey(id),false)

    fun markLoginUpgradeShown(id: Long) {
        if (shouldPromptLoginUpgrade(id)) preferences.edit().putBoolean(loginUpgradeKey(id),true).apply()
    }

    suspend fun switchTo(id: Long) {
        if (needsWebLogin(id)) throw SignedOut()
        if (id == accounts.activeId) return
        try {
            change { current ->
                if (needsWebLogin(id)) throw SignedOut()
                current.copy(activeId = id)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: SignedOut) { throw e }
        catch (e: Exception) {
            throw ServiceError("切换账号失败，已保留原账号，请稍后重试",cause = e,recoverable = false)
        }
    }

    suspend fun remove(id: Long) = change { it.remove(id) }
    suspend fun clearBroken() = change {
        require(storageFailed)
        Accounts()
    }

    private suspend fun change(transform: (Accounts) -> Accounts) {
        val owner = web
        loginLock.withLock {
            withContext(Dispatchers.IO) {
                synchronized(vault) {
                    owner.checkSession()
                    commit(transform(accounts))
                    storageFailed = false
                }
            }
        }
    }
    val canClear get() = storageFailed
    fun canRevoke(id: Long) = mobile?.config?.revoke != null &&
        accounts.users[id]?.mobile?.audience == mobile.config.audience

    private suspend fun requestLogout(owner: WebRequests) {
        val auth = owner.auth ?: throw SignedOut()
        val key = csrf(auth)
        if (key.isBlank()) throw ServiceError("登录已失效")
        val url = "https://passport.bilibili.com/login/exit/v2"
        val fields = mapOf("biliCSRF" to key)
        val request = Request.Builder().url(url).header("Cookie",auth).header("User-Agent",Bili.WEB_UA)
            .header("Referer","https://www.bilibili.com/").post(formBody(fields)).build()
        calls.execute(writeHttp,request,owner,fields = fields,check = owner::checkSession).use {
            if (!it.isSuccessful || runCatching { JSONObject(it.body!!.string()).getInt("code") }.getOrNull() != 0)
                throw ServiceError("退出登录失败")
        }
    }

    // PiliPlus setting/view.dart:220–282 removes only successful logouts.
    suspend fun logoutAccounts(ids: Set<Long>, localOnly: Boolean): Set<Long> {
        val targets = synchronized(vault) { ids.associateWith { sessions.getValue(it) } }
        return loginLock.withLock {
            targets.values.forEach { it.checkSession() }
            val removed = if (localOnly) targets.keys else coroutineScope {
                targets.map { (id,owner) ->
                    async {
                        try {
                            requestLogout(owner)
                            id
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    }
                }.awaitAll().filterNotNull().toSet()
            }
            if (removed.isNotEmpty()) withContext(Dispatchers.IO) {
                synchronized(vault) {
                    targets.values.forEach { it.checkSession() }
                    commit(removed.fold(accounts) { current,id -> current.remove(id) })
                }
            }
            targets.keys - removed
        }
    }

    suspend fun logout(id: Long, mobileOnly: Boolean) {
        val owner = synchronized(vault) { sessions.getValue(id) }
        loginLock.withLock {
            owner.checkSession()
            if (mobileOnly) {
                require(canRevoke(id))
                val lease = requireNotNull(owner.lease)
                val token = lease.acquire()
                requireNotNull(mobile?.config?.revoke).invoke(token)
                lease.reject(token)
            } else {
                requestLogout(owner)
                withContext(Dispatchers.IO) { expire(owner,requested = true) }
            }
        }
    }

    suspend fun get(path: String): JSONObject {
        val owner = web
        val auth = owner.auth ?: throw SignedOut()
        return try {
            val result = fetch(API + path,auth,owner = owner).first
            owner.checkSession()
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

    // User-requested Web keepalive, independent of mobile access or refresh grants.
    suspend fun verifyWeb(id: Long) {
        val owner = synchronized(vault) { sessions.getValue(id) }
        if (owner.auth == null) throw SignedOut()
        try {
            val verified = owner.verify()
            owner.checkSession()
            if (verified.id != id) throw SignedOut()
            if (owner === web) user = verified
        } catch (e: SignedOut) {
            withContext(Dispatchers.IO) { expire(owner) }
            throw e
        }
    }

    suspend fun enrich() {
        val current = user ?: return
        val owner = web
        val stats = get("/x/web-interface/nav/stat")
        if (owner !== web || user?.id != current.id) return
        user = current.copy(following = stats.optLong("following"), fans = stats.optLong("follower"),
            posts = stats.optLong("dynamic_count"))
        val card = get("/x/web-interface/card?mid=${current.id}&photo=false").optJSONObject("card")
        if (owner === web && user?.id == current.id) user = user?.copy(signature = card?.str("sign").orEmpty())
    }
}
