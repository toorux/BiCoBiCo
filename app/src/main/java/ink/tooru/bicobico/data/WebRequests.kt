package ink.tooru.bicobico.data

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
    PUBLIC_SEARCH(10,"普通搜索","/x/web-interface/search/type");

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
        val reason = if (code == -352) "需要验证" else "访问受限"
        return ServiceError("${stage.label}$reason（$code），请 $seconds 秒后重试",code)
    }
}

// One instance per login or guest session. Old responses can only update their own instance.
internal class WebRequests(
    private val http: OkHttpClient,
    private val auth: String?,
    private val waits: MutableMap<RequestStage,WebWait> = mutableMapOf(),
    private val expired: suspend (WebRequests) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis
) {
    private val contextHttp = http.newBuilder().callTimeout(2100,java.util.concurrent.TimeUnit.MILLISECONDS).build()
    private val contextLock = Mutex()
    private val navLock = Mutex()
    private var context = ""
    private var contextUntil = 0L
    private class Images(val data: JSONObject, val until: Long)
    @Volatile private var images: Images? = null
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

    private suspend fun request(stage: RequestStage, query: String = "", client: String = ""): JSONObject {
        checkSession()
        checkWait(stage)
        val result = withContext(Dispatchers.IO) {
            val suffix = if (query.isEmpty()) "" else "?$query"
            val cookies = listOfNotNull(auth.takeUnless { stage == RequestStage.CONTEXT },client.takeIf { it.isNotEmpty() })
            val origin = if (stage == RequestStage.SEARCH || stage == RequestStage.PUBLIC_SEARCH) "https://search.bilibili.com" else "https://www.bilibili.com"
            val request = Request.Builder().url("https://api.bilibili.com${stage.path}$suffix")
                .header("User-Agent",Bili.WEB_UA).header("Referer","$origin/")
                .header("Origin",origin).header("Accept","application/json, text/plain, */*")
                .apply { if (cookies.isNotEmpty()) header("Cookie",cookies.joinToString("; ")) }.build()
            checkSession()
            try {
                (if (stage == RequestStage.CONTEXT) contextHttp else http).newCall(request).execute().use { response ->
                    checkSession()
                    val status = response.code
                    val root = if (response.isSuccessful) try {
                        JSONObject(response.body?.string().orEmpty())
                    } catch (_: JSONException) { null } else null
                    checkSession()
                    val code = root?.optInt("code",Int.MIN_VALUE)
                    val invalid = response.isSuccessful && (code == null || code == Int.MIN_VALUE)
                    val data = root?.optJSONObject("data")
                    val guestNav = stage == RequestStage.NAV && auth == null && code == -101
                    val invalidImages = stage == RequestStage.NAV && (guestNav || code == 0) &&
                        data?.optJSONObject("wbi_img")?.let(::validImages) != true
                    val verification = code == 0 && data?.str("v_voucher")?.isNotBlank() == true
                    stage.record(status,if (invalid || guestNav) 0 else code ?: 0,
                        invalid || code == 0 && data == null || invalidImages || verification)
                    if (verification) throw ServiceError("${stage.label}需要验证，请在 B 站完成验证后重试")
                    if (invalid) throw ServiceError("${stage.label}响应异常")
                    val failure = code ?: status
                    val time = now()
                    val retryAfter = response.header("Retry-After")
                    val delay = feedLimit(failure,retryAfter,time)?.waitMs
                        ?: if (!response.isSuccessful) retryDelay(retryAfter,time) else null
                    if (delay != null) {
                        val wait = WebWait(time + delay.coerceAtMost(Long.MAX_VALUE-time),failure)
                        synchronized(waits) {
                            checkSession()
                            if ((waits[stage]?.until ?: 0) < wait.until) waits[stage] = wait
                        }
                        throw wait.error(stage,time)
                    }
                    if (!response.isSuccessful) throw ServiceError("${stage.label}失败 · HTTP $status",status)
                    if (code == -101 && !guestNav) throw SignedOut()
                    if (code != 0 && !guestNav) {
                        val message = root?.str("message").orEmpty().take(60).ifBlank { "请求失败" }
                        throw ServiceError("${stage.label} · $message（$code）",failure)
                    }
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
        val keys = data.optJSONObject("wbi_img")?.takeIf { validImages(it) }
        images = keys?.let { Images(it,now() + 6 * 3600_000L) }
        if (keys == null) {
            navFailure = ServiceError("签名信息缺失，请稍后重试")
            navRetry = now() + 30_000
        }
        return verified
    }

    suspend fun verify(): Profile = navLock.withLock {
        checkWait(RequestStage.NAV)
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

    suspend fun read(stage: RequestStage, fields: Map<String,String>): JSONObject {
        require(stage.path.isNotEmpty() && stage != RequestStage.CONTEXT && stage != RequestStage.NAV)
        checkSession()
        checkWait(stage)
        val client = clientCookies()
        val unsigned = stage == RequestStage.HTML5 || stage == RequestStage.PUBLIC_SEARCH
        if (!unsigned) ensureImages()
        val used = images
        val query = if (unsigned) fields.entries.joinToString("&") {
            it.key + "=" + java.net.URLEncoder.encode(it.value,"UTF-8")
        } else cachedQuery(fields) ?: throw ServiceError("签名信息缺失，请稍后重试")
        return try { request(stage,query,client) }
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
        "fnval" to "4048","fourk" to "1","fnver" to "0","web_location" to "1315873"))
