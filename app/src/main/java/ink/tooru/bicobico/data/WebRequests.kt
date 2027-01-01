package ink.tooru.bicobico.data

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject

internal enum class RequestStage(val id: Long, val label: String, val path: String = "") {
    CONTEXT(1,"网页上下文","/x/frontend/finger/spi"),
    NAV(2,"登录与签名","/x/web-interface/nav"),
    HOME(3,"首页推荐","/x/web-interface/wbi/index/top/feed/rcmd"),
    DETAIL(4,"视频详情","/x/web-interface/wbi/view"),
    PLAY(5,"播放地址","/x/player/wbi/playurl"),
    HTML5(6,"兼容播放地址","/x/player/playurl"),
    VIDEO(7,"视频媒体"), AUDIO(8,"音频媒体"),
    SEARCH(9,"搜索","/x/web-interface/wbi/search/type"),
    PUBLIC_SEARCH(10,"普通搜索","/x/web-interface/search/type"),
    SUGGEST(11,"搜索联想","/x/web-interface/suggest"),
    PLAYER(12,"字幕与进度","/x/player/wbi/v2"),
    LATER(13,"稍后再看","/x/v2/history/toview/web"),
    ROOM(14,"直播房间","/xlive/web-room/v1/index/getH5InfoByRoom"),
    LIVE(15,"直播取流",LIVE_PLAY),
    CHAT(16,"弹幕凭据",LIVE_CHAT_INFO),
    SEND(17,"发送直播弹幕","/msg/send"),
    LIVE_MEDIA(18,"直播媒体"), FRAME(19,"直播首帧"), SOCKET(20,"弹幕连接"),
    OGV(21,"影视取流","/ogv/player/playview"),
    TAGS(22,"视频标签","/x/web-interface/view/detail/tag"),
    PREVIEW(23,"视频预览","/x/player/videoshot"),
    COMMENTS(24,"游客评论","/x/v2/reply/main"),
    PGC(25,"影视兼容取流","/pgc/player/web/v2/playurl"),
    PGC_HTML(26,"影视兼容媒体","/pgc/player/web/playurl/html5"),
    LIKE(27,"点赞","/x/web-interface/archive/like"),
    COIN(28,"投币","/x/web-interface/coin/add"),
    FAVORITE(29,"收藏","/x/v3/fav/resource/batch-deal"),
    FOLLOW(30,"关注"), UNFOLLOW(31,"取消关注"), CREATOR(32,"用户资料"),
    FEED(33,"关注动态"), SPACE(34,"主页动态"), FOLLOWING(35,"关注列表"),
    WEB_SESSIONS(36,"网页私信列表"), WEB_HISTORY(37,"网页私信记录"),
    IM_SESSIONS(38,"移动私信列表"), IM_HISTORY(39,"移动私信记录"), IM_SEND(40,"移动私信发送"),
    WEB_SEND(41,"网页私信发送与撤回");

    val write get() = this == LIKE || this == COIN || this == FAVORITE || this == SEND

    fun record(http: Int, code: Int = 0, invalid: Boolean = false) {
        val outcome = when {
            invalid -> 4L
            http <= 0 -> 1L
            http !in 200..299 -> 2L
            code != 0 -> 3L
            else -> 0L
        }
        Diagnostics.measure(Metric.REQUEST,id,http.coerceAtLeast(0).toLong(),code.toLong(),outcome)
    }
}

internal fun communityStage(path: String, act: String?) = when (path) {
    "/x/relation/modify" -> when (act) {
        "1" -> RequestStage.FOLLOW
        "2" -> RequestStage.UNFOLLOW
        else -> null
    }
    "/x/web-interface/card" -> RequestStage.CREATOR
    "/x/polymer/web-dynamic/v1/feed/all" -> RequestStage.FEED
    "/x/polymer/web-dynamic/v1/feed/space" -> RequestStage.SPACE
    "/x/relation/followings" -> RequestStage.FOLLOWING
    "/session_svr/v1/session_svr/get_sessions" -> RequestStage.WEB_SESSIONS
    "/svr_sync/v1/svr_sync/fetch_session_msgs" -> RequestStage.WEB_HISTORY
    "/web_im/v1/web_im/send_msg" -> RequestStage.WEB_SEND
    else -> null
}

internal fun requestSummary(values: List<Long>): String {
    val stage = RequestStage.entries.find { it.id == values[0] }?.label ?: "其他"
    val outcome = when (values[3]) {
        0L -> "成功"
        1L -> "网络失败"
        2L -> "HTTP ${values[1]}"
        3L -> "业务码 ${values[2]}"
        else -> "数据异常"
    }
    return "$stage · $outcome"
}

internal class WebWait(val until: Long, val code: Int) {
    fun error(stage: RequestStage, now: Long): ServiceError {
        val seconds = (until - now - 1) / 1000 + 1
        val reason = when (code) {
            -352 -> "需要验证"
            429 -> "请求过于频繁"
            else -> "访问受限"
        }
        return ServiceError("${stage.label}$reason（$code），请 $seconds 秒后重试",code)
    }
}

// Public and legacy endpoints have no fixed stage. Never retain query parameters.
internal class EndpointWait(val seconds: Long, code: Int, val local: Boolean) :
    ServiceError("请求受限（$code），请 $seconds 秒后重试",code,recoverable = false)

internal class EndpointLimits(private val elapsed: () -> Long = { System.nanoTime()/1_000_000 }) {
    private val waits = mutableMapOf<String,WebWait>()

    @Synchronized fun remaining(url: okhttp3.HttpUrl): Long {
        val key = url.host + url.encodedPath
        val wait = waits[key] ?: return 0
        val now = elapsed()
        if (wait.until <= now) { waits.remove(key); return 0 }
        return (wait.until-now-1)/1000+1
    }

    @Synchronized fun check(url: okhttp3.HttpUrl) {
        val seconds = remaining(url)
        if (seconds > 0) throw EndpointWait(seconds,waits.getValue(url.host + url.encodedPath).code,true)
    }

    @Synchronized fun record(url: okhttp3.HttpUrl, status: Int, after: String?, feed: Boolean = false) {
        if (status == 0 && after == null) return
        val time = System.currentTimeMillis()
        val limit = feedLimit(status,after,time)
        if (feed && limit != null) throw limit
        if (limit != null && !limit.serverDelay)
            throw ServiceError("请求受限（$status）",status,recoverable = false)
        val delay = limit?.waitMs ?: retryDelay(after,time) ?: return
        val start = elapsed()
        val until = start + delay.coerceAtMost(Long.MAX_VALUE-start)
        val key = url.host + url.encodedPath
        if ((waits[key]?.until ?: 0) < until) waits[key] = WebWait(until,if (status == 0) 429 else status)
        // A successful response may set a cooldown for future calls.
        if (status != 0) throw EndpointWait(remaining(url).coerceAtLeast(1),status,false)
    }
}

// One instance per login or guest session. Old responses can only update their own instance.
internal class WebRequests(
    private val http: OkHttpClient,
    auth: String?,
    private val waits: MutableMap<RequestStage,WebWait> = mutableMapOf(),
    private val expired: suspend (WebRequests) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis
) {
    @Volatile var identity: Identity? = null
    private val initialAuth = auth
    val auth: String?
        get() {
            val user = identity ?: return initialAuth
            return user.cookies.header(navUrl,now())
        }
    @Volatile var lease: MobileLease? = null
    @Volatile var mobileSendRejected = false
    @Volatile var dmApp: String? = null
    @Volatile var dmConfig: MobileClient? = null
    var deviceInfo: DeviceInfo? = null
    var updateCookies: (suspend (String,List<okhttp3.Cookie>) -> Unit)? = null

    suspend fun acceptCookies(response: okhttp3.Response, sent: String?) {
        checkSession()
        if (sent == null || !response.isSuccessful || !webTarget(response.request.url)) return
        val changes = okhttp3.Cookie.parseAll(response.request.url,response.headers)
        if (changes.isNotEmpty()) updateCookies?.invoke(sent,changes)
    }

    private val calls = ApiCalls()
    internal val dmLimits = EndpointLimits()

    internal suspend fun segmentRequest(clip: Clip, part: Long): Request {
        require(clip.cid > 0 && part > 0)
        if (identity != null && auth == null) throw SignedOut()
        val client = clientCookies()
        val query = signedQuery(buildMap {
            put("type","1")
            put("oid",clip.cid.toString())
            put("segment_index",part.toString())
            if (clip.aid > 0) put("pid",clip.aid.toString())
        })
        val cookies = listOfNotNull(auth,client.takeIf { it.isNotBlank() })
        val page = clip.bvid.takeIf { it.matches(Regex("BV[a-zA-Z0-9]+")) }?.let { "video/$it" }.orEmpty()
        return Request.Builder().url("https://api.bilibili.com/x/v2/dm/web/seg.so?$query")
            .header("User-Agent",Bili.WEB_UA).header("Referer","https://www.bilibili.com/$page")
            .header("Origin","https://www.bilibili.com").header("Accept","application/octet-stream, */*")
            .apply { if (cookies.isNotEmpty()) header("Cookie",cookies.joinToString("; ")) }.build()
    }
    private val writeHttp = http.newBuilder().retryOnConnectionFailure(false)
        .followRedirects(false).followSslRedirects(false).build()
    private val contextHttp = http.newBuilder().callTimeout(2100,java.util.concurrent.TimeUnit.MILLISECONDS).build()
    private val contextLock = Mutex()
    private val navLock = Mutex()
    private val playerLock = Mutex()
    private class PlayerData(val fields: Map<String,String>, val data: JSONObject, val until: Long)
    @Volatile private var lastPlayer: PlayerData? = null
    fun clearPlayerCache() { lastPlayer = null }
    private var context = ""
    private var contextUntil = 0L
    private class Images(val data: JSONObject, val until: Long)
    @Volatile private var images: Images? = null
    private var verifiedProfile: Profile? = null
    private var verifiedAt = 0L
    private var navRetry = 0L
    private var navFailure: Exception? = null

    @Volatile private var active = true
    fun invalidate() {
        active = false
        images = null
    }

    // Share only server cooldowns across login attempts, never credentials or image keys.
    fun nextSession(cookie: String?) = WebRequests(http,cookie,waits,expired,now)

    fun checkSession() {
        if (!active) throw CancellationException()
    }

    private fun checkWait(stage: RequestStage) {
        val time = now()
        synchronized(waits) { waits[stage] }?.takeIf { it.until > time }?.let { throw it.error(stage,time) }
    }

    private suspend fun request(stage: RequestStage, query: String = "", client: String = "",
                                body: Map<String,String>? = null, page: String? = null): JSONObject {
        checkSession()
        checkWait(stage)
        val result = withContext(Dispatchers.IO) {
            val suffix = if (query.isEmpty()) "" else "?$query"
            val sent = auth.takeUnless { stage == RequestStage.CONTEXT }
            if (identity != null && sent == null && stage != RequestStage.CONTEXT) throw SignedOut()
            if (body != null && sent != null && csrf(sent) != body["csrf"]) throw ServiceError("操作凭据已更新，请重试")
            val cookies = listOfNotNull(sent,client.takeIf { it.isNotEmpty() })
            val live = stage in setOf(RequestStage.ROOM,RequestStage.LIVE,RequestStage.CHAT,RequestStage.SEND)
            val origin = when {
                live -> "https://live.bilibili.com"
                stage in setOf(RequestStage.SUGGEST,RequestStage.SEARCH,RequestStage.PUBLIC_SEARCH) -> "https://search.bilibili.com"
                else -> "https://www.bilibili.com"
            }
            val base = if (live) LIVE_API else "https://api.bilibili.com"
            val request = Request.Builder().url("$base${stage.path}$suffix")
                .header("User-Agent",Bili.WEB_UA).header("Referer",page ?: "$origin/")
                .header("Origin",origin).header("Accept","application/json, text/plain, */*")
                .apply {
                    if (stage == RequestStage.SEND && body != null) {
                        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
                        body.forEach { (name,value) -> form.addFormDataPart(name,value) }
                        post(oneShot(form.build()))
                    } else if (body != null) post(formBody(body))
                }
                .apply { if (cookies.isNotEmpty()) header("Cookie",cookies.joinToString("; ")) }.build()
            checkSession()
            require(webTarget(request.url))
            try {
                calls.execute(when {
                    body != null -> writeHttp
                    stage == RequestStage.CONTEXT || stage == RequestStage.PLAYER -> contextHttp
                    else -> http
                },request,fields = body) {
                    checkSession()
                    if (sent != null && sent != auth) throw CancellationException()
                    checkWait(stage)
                }.use { response ->
                    checkSession()
                    val status = response.code
                    val root = if (response.isSuccessful) try {
                        JSONObject(response.body?.string().orEmpty())
                    } catch (_: JSONException) { null } else null
                    checkSession()
                    val code = root?.optInt("code",Int.MIN_VALUE)
                    val invalid = response.isSuccessful && (code == null || code == Int.MIN_VALUE ||
                        stage == RequestStage.NAV && code == -101 && root.optJSONObject("data")?.optBoolean("isLogin") == true)
                    val data = root?.optJSONObject("data") ?: when (stage) {
                        RequestStage.PGC, RequestStage.PGC_HTML -> root?.optJSONObject("result")
                        RequestStage.TAGS -> root?.optJSONArray("data")?.let { JSONObject().put("items",it) }
                        RequestStage.SEND,RequestStage.LIKE,RequestStage.COIN,RequestStage.FAVORITE -> JSONObject()
                        else -> null
                    }
                    val guestNav = stage == RequestStage.NAV && auth == null && code == -101
                    val invalidImages = stage == RequestStage.NAV && (guestNav || code == 0) &&
                        data?.optJSONObject("wbi_img")?.let(::validImages) != true
                    val verification = (code == 0 || code == -101) && data?.str("v_voucher")?.isNotBlank() == true
                    stage.record(status,if (invalid || guestNav) 0 else code ?: 0,
                        invalid || code == 0 && data == null || invalidImages || verification)
                    if (invalid && body != null) throw ServiceError("操作结果未知，请先确认状态再重试")
                    if (invalid) throw ServiceError("${stage.label}响应异常")
                    val failure = if (verification) -352 else code ?: status
                    val time = now()
                    val retryAfter = response.header("Retry-After")
                    val limit = feedLimit(failure,retryAfter,time)
                    if (limit != null && !limit.serverDelay)
                        throw ServiceError("${stage.label}访问受限（$failure）",failure,recoverable = false)
                    val delay = limit?.waitMs
                        ?: if (failure != 0) retryDelay(retryAfter,time) else null
                    if (delay != null) {
                        val wait = WebWait(time + delay.coerceAtMost(Long.MAX_VALUE-time),failure)
                        synchronized(waits) {
                            checkSession()
                            if ((waits[stage]?.until ?: 0) < wait.until) waits[stage] = wait
                        }
                        if (body != null && status >= 500)
                            throw ServiceError("操作结果未知，请先确认状态，稍后再试",status)
                        throw wait.error(stage,time)
                    }
                    if (body != null && status >= 500) throw ServiceError("操作结果未知，请先确认状态再重试",status)
                    if (!response.isSuccessful) throw ServiceError("${stage.label}失败 · HTTP $status",status)
                    if (code == -101 && !guestNav) throw SignedOut()
                    if (code != 0 && !guestNav) {
                        val message = when (failure) {
                            -10403, 6002003 -> "没有播放权限，请检查会员、版权和地区限制"
                            -403 -> "请求未获授权"
                            -111 -> "操作凭据无效，请重新登录"
                            87008 -> "当前视频需要专属观看权限"
                            -404 -> "内容不存在"
                            else -> "请求被拒绝"
                        }
                        throw ServiceError("${stage.label} · $message（$code）",failure)
                    }
                    if (stage == RequestStage.NAV && identity != null && data?.optLong("mid") != identity?.id)
                        throw SignedOut()
                    acceptCookies(response,sent)
                    data ?: throw ServiceError("${stage.label}数据缺失")
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                checkSession()
                stage.record(0)
                throw e
            }
        }
        checkSession()
        return result
    }

    suspend fun clientCookies(): String = contextLock.withLock {
        checkSession()
        checkWait(RequestStage.CONTEXT)
        if (now() >= contextUntil) {
            context = try { webClientCookies(request(RequestStage.CONTEXT)) }
            catch (_: IOException) { "" }
            catch (_: SignedOut) { "" }
            catch (e: ServiceError) {
                checkWait(RequestStage.CONTEXT)
                ""
            }
            contextUntil = now() + if (context.isEmpty()) 60_000 else 6 * 3600_000L
        }
        context
    }

    private suspend fun navigation(): Profile? {
        val data = request(RequestStage.NAV,client = clientCookies())
        checkSession()
        val verified = if (auth != null) profile(data) else null
        verifiedProfile = verified
        verifiedAt = now()
        val keys = data.optJSONObject("wbi_img")?.takeIf { validImages(it) }
        images = keys?.let { Images(it,now() + 6 * 3600_000L) }
        if (keys == null) {
            navFailure = ServiceError("签名信息缺失，请稍后重试")
            navRetry = now() + 30_000
        }
        return verified
    }

    suspend fun verify(): Profile = navLock.withLock {
        checkSession()
        checkWait(RequestStage.NAV)
        verifiedProfile?.takeIf { canSign && now()-verifiedAt in 0..1500 }?.let { return@withLock it }
        navigation() ?: throw SignedOut()
    }

    val canSign get() = active && (images?.until ?: 0) > now()

    fun cachedQuery(fields: Map<String,String>): String? =
        images?.takeIf { active && it.until > now() }?.let { videoQuery(fields,it.data,now()/1000) }

    suspend fun ensureImages() = navLock.withLock {
        checkSession()
        if (canSign) return@withLock
        checkWait(RequestStage.NAV)
        if (now() < navRetry) throw requireNotNull(navFailure)
        try {
            try {
                navigation()
            } catch (e: SignedOut) {
                if (auth != null) expired(this)
                throw e
            }
            if (images == null) throw requireNotNull(navFailure)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            navFailure = e
            navRetry = now() + when {
                e is IOException -> 5_000
                e is ServiceError && e.status != 0 -> 1_500
                else -> 30_000
            }
            throw e
        }
    }

    suspend fun signedQuery(fields: Map<String,String>): String {
        ensureImages()
        checkSession()
        return cachedQuery(fields) ?: throw ServiceError("签名信息缺失，请稍后重试")
    }

    // A late -101 cannot invalidate a newer verification, even for the same account.
    fun verificationStamp(): Any? = images
    suspend fun confirmLogin(stamp: Any?) {
        if (auth == null) return
        navLock.withLock {
            checkSession()
            if (images !== stamp) return@withLock
            images = null
        }
        ensureImages()
    }

    suspend fun submit(stage: RequestStage, fields: Map<String,String>): JSONObject {
        require(stage.write)
        val csrf = csrf(auth ?: throw SignedOut())
        if (csrf.isBlank()) throw ServiceError("旧登录缺少操作凭据，请重新登录")
        val body = fields + ("csrf" to csrf)
        return if (stage == RequestStage.SEND)
            dispatch(stage,mapOf("web_location" to "444.8"),body + ("csrf_token" to csrf))
        else dispatch(stage,emptyMap(),body)
    }

    suspend fun read(stage: RequestStage, fields: Map<String,String>): JSONObject {
        require(!stage.write)
        if (stage != RequestStage.PLAYER) return dispatch(stage,fields,null)
        // Progress, chapters and subtitles can all open for the same part at once.
        return playerLock.withLock {
            checkSession()
            lastPlayer?.takeIf { it.fields == fields && it.until > now() }?.let { return@withLock it.data }
            dispatch(stage,fields,null).also { lastPlayer = PlayerData(fields.toMap(),it,now()+3000) }
        }
    }

    private suspend fun dispatch(stage: RequestStage, fields: Map<String,String>, body: Map<String,String>?): JSONObject {
        if ((body != null || stage == RequestStage.LATER) && auth == null) throw SignedOut()
        require(stage.path.isNotEmpty() && stage != RequestStage.CONTEXT && stage != RequestStage.NAV)
        checkSession()
        checkWait(stage)
        if (stage == RequestStage.COMMENTS && auth != null) throw CancellationException()
        val client = if (stage == RequestStage.COMMENTS) "" else clientCookies()
        val unsigned = stage.write && stage != RequestStage.SEND || stage in setOf(RequestStage.HTML5,RequestStage.PUBLIC_SEARCH,RequestStage.ROOM,
            RequestStage.TAGS,RequestStage.PREVIEW,RequestStage.COMMENTS,RequestStage.PGC_HTML)
        if (!unsigned) ensureImages()
        val used = images
        val query = if (unsigned) fields.entries.joinToString("&") {
            it.key + "=" + java.net.URLEncoder.encode(it.value,"UTF-8")
        } else cachedQuery(fields) ?: throw ServiceError("签名信息缺失，请稍后重试")
        val page = when (stage) {
            RequestStage.SEARCH -> fields["search_type"]?.let { type ->
                fields["keyword"]?.let { "https://search.bilibili.com/$type?keyword=" + encodePart(it) }
            }
            RequestStage.ROOM,RequestStage.LIVE,RequestStage.CHAT,RequestStage.SEND ->
                (fields["room_id"] ?: fields["id"] ?: body?.get("roomid"))?.toLongOrNull()?.let { "https://live.bilibili.com/$it" }
            RequestStage.PLAYER,RequestStage.PREVIEW,RequestStage.TAGS -> fields["bvid"]
                ?.takeIf { it.matches(Regex("BV[a-zA-Z0-9]+")) }?.let { "https://www.bilibili.com/video/$it" }
                ?: fields["aid"]?.toLongOrNull()?.let { "https://www.bilibili.com/video/av$it" }
            RequestStage.LIKE,RequestStage.COIN,RequestStage.FAVORITE ->
                (body?.get("aid") ?: body?.get("resources")?.substringBefore(':'))?.toLongOrNull()?.let { "https://www.bilibili.com/video/av$it" }
            else -> null
        }
        return try { request(stage,query,client,body,page) }
        catch (e: SignedOut) {
            // Only nav can confirm expiry. A content endpoint may require login for this resource.
            if (auth != null && used != null) navLock.withLock {
                if (images === used) images = null
            }
            throw e
        }
        catch (e: ServiceError) {
            // A rejected signature may be stale. Refresh on the next action, never replay this request.
            if (!unsigned && e.status == -403 && used != null) navLock.withLock {
                if (images === used) {
                    images = null
                    navFailure = e
                    navRetry = now() + 3000
                }
            }
            throw e
        }
    }
}

internal suspend fun WebRequests.videoFormats(clip: Clip, quality: Int): JSONObject =
    read(RequestStage.PLAY,mapOf("bvid" to clip.bvid,"cid" to clip.cid.toString(),"qn" to quality.toString(),
        "fnval" to "4048","fourk" to "1","fnver" to "0") + playContext)

internal val playContext = mapOf("web_location" to "1315873","voice_balance" to "0",
    "gaia_source" to "pre-load","isGaiaAvoided" to "true")
