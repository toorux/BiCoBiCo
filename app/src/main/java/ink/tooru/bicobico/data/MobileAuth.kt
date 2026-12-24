package ink.tooru.bicobico.data

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher

// The provider owns signing. Only the approved public identity and callback reach the API.
internal interface MobileProvider {
    val mobileClient: MobileClient?
}

internal class MobileClient(
    val appKey: String, val mobiApp: String, val localId: String,
    val sign: suspend (canonicalQuery: String) -> String,
    val renew: (suspend (MobileToken) -> MobileToken)? = null,
    val revoke: (suspend (MobileToken) -> Unit)? = null,
    val buvid: String? = null, val channel: String? = null, val appId: Int? = null,
    // Only the signed feed query uses this value. Headers and token ownership use mobiApp.
    val feedMobiApp: String = mobiApp
) {
    init { require(appKey.isNotBlank() && mobiApp.isNotBlank() && localId.isNotBlank()) }
    val audience = "$appKey/$mobiApp"
}

private fun String.credential(): String {
    require(length in 1..4096 && all { it.code in 33..126 } && this != "null")
    return this
}
internal class MobileToken(val mid: Long, val audience: String, val access: String, val refresh: String,
                           val expiresAt: Long, val refreshPending: Boolean = false) {
    init {
        require(mid > 0 && audience.isNotBlank() && expiresAt > 0)
        access.credential()
        refresh.credential()
    }
    fun encode() = JSONObject().put("mid",mid).put("client",audience).put("access",access)
        .put("refresh",refresh).put("until",expiresAt).put("refreshPending",refreshPending)
    companion object {
        fun decode(j: JSONObject) = MobileToken(j.getLong("mid"),j.getString("client"),
            j.getString("access"),j.getString("refresh"),j.getLong("until"),j.optBoolean("refreshPending"))
    }
}

internal class MobileLease(private val config: MobileClient, initial: MobileToken,
                           private val now: () -> Long, private val api: MobileApi? = null,
                           private val persist: (MobileToken?) -> Unit) {
    private val lock = Mutex()
    @Volatile private var current: MobileToken? = initial
    private var retryAt = 0L
    private var failures = 0
    private var denied: Int? = null
    private var unsaved: MobileToken? = null
    init { require(initial.audience == config.audience) }

    suspend fun acquire(): MobileToken = lock.withLock {
        unsaved?.let { next ->
            persist(next)
            current = next
            unsaved = null
        }
        val old = current ?: throw SignedOut()
        if (old.refreshPending) throw ServiceError("移动续期结果不明，请重新登录",-101)
        val time = now()
        if (old.expiresAt - time > 60_000) return old
        val renew = config.renew ?: api?.let { it::refresh }
        if (time < retryAt) denied?.let { throw ServiceError("移动续期受限，请稍后重试",it) }
        if (renew == null || time < retryAt) {
            if (time < old.expiresAt) return old
            if (renew == null) clear()
            throw ServiceError(if (renew == null) "移动授权已过期，请重新登录" else "移动续期稍后重试",-101)
        }
        try {
            if (config.renew == null) {
                currentCoroutineContext().ensureActive()
                // A crash, cancellation or lost response must not cause a second exchange on restart.
                val pending = MobileToken(old.mid,old.audience,old.access,old.refresh,old.expiresAt,true)
                persist(pending)
                current = pending
            }
            val next = renew(old)
            require(next.mid == old.mid && next.audience == old.audience && next.expiresAt > now() + 60_000)
            unsaved = next
            persist(next)
            current = next
            unsaved = null
            failures = 0
            denied = null
            next
        } catch (e: CancellationException) { throw e }
        catch (e: SignedOut) { clear(); throw e }
        catch (e: Exception) {
            if (current?.refreshPending == true) {
                if (unsaved != null) throw ServiceError("移动凭据暂时无法保存，请稍后重试")
                if (e !is ServiceError || e.status !in setOf(429,-412,412,-352))
                    throw ServiceError("移动续期结果不明，请重新登录",-101)
                // The issuer explicitly rejected the request before rotation.
                persist(old)
                current = old
            }
            retryAt = now() + (5000L shl failures.coerceAtMost(6))
            failures++
            denied = (e as? ServiceError)?.status
            if (e is ServiceError) throw ServiceError("移动续期受限，请稍后重试",e.status)
            if (old.expiresAt > now()) old else throw ServiceError("移动续期失败，请稍后重试",-101)
        }
    }
    private fun clear() {
        unsaved = null
        persist(null)
        current = null
    }
    suspend fun reject(token: MobileToken) = lock.withLock { if (current === token) clear() }
}

internal class Issued(val cookies: List<Cookie>, val token: MobileToken)
internal class Poll(val status: ScanStatus, val issued: Issued? = null)

internal fun qrAddress(raw: String): String {
    val url = raw.toHttpUrl()
    require(url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        (url.host == "bilibili.com" || url.host.endsWith(".bilibili.com")))
    return url.toString()
}

private fun encodePart(s: String) = URLEncoder.encode(s,"UTF-8").replace("+","%20")
    .replace("%21","!").replace("%27","'").replace("%28","(").replace("%29",")").replace("%7E","~")

// OkHttp Request.toString includes headers and query strings. Keep these off the
// queued request and attach them only inside the dedicated, no-redirect client.
private class MobileWire(val url: HttpUrl, val headers: Headers) {
    override fun toString() = "redacted"
}

internal fun Request.protectMobile(): Request {
    require(url.isHttps && url.port == 443 && url.host in setOf("app.bilibili.com","passport.bilibili.com"))
    require(header("Cookie") == null && url.username.isEmpty() && url.password.isEmpty())
    return newBuilder().url(url.newBuilder().query(null).build())
        .removeHeader("authorization").removeHeader("x-bili-metadata-bin").removeHeader("buvid")
        .tag(MobileWire::class.java,MobileWire(url,headers)).build()
}

internal fun Request.mobileWire(): Request {
    val wire = requireNotNull(tag(MobileWire::class.java))
    require(url == wire.url.newBuilder().query(null).build())
    return newBuilder().url(wire.url).headers(wire.headers).tag(MobileWire::class.java,null).build()
}

internal fun OkHttpClient.Builder.mobileTransport() = apply {
    followRedirects(false)
    followSslRedirects(false)
    cookieJar(CookieJar.NO_COOKIES)
    interceptors().add(0,Interceptor { chain -> chain.proceed(chain.request().mobileWire()) })
}

internal class MobileApi(val config: MobileClient, http: OkHttpClient, private val now: () -> Long) {
    private val client = http.newBuilder().singleAttempt().mobileTransport().callTimeout(10,TimeUnit.SECONDS).build()
    private val limits = EndpointLimits()
    private val calls = ApiCalls()
    private val qr = "https://passport.bilibili.com/x/passport-tv-login/qrcode/"
    private val passport = "https://passport.bilibili.com/x/passport-login/"

    private enum class Transport { FEED_GET, QR_POST, FORM_POST }

    private suspend fun exchange(endpoint: String, fields: Map<String,String>, transport: Transport,
                                 check: () -> Unit = {}, device: DeviceInfo? = null): JSONObject {
        val params = fields + mapOf("appkey" to config.appKey,"ts" to (now()/1000).toString())
        val query = params.toSortedMap().entries.joinToString("&") { encodePart(it.key)+"="+encodePart(it.value) }
        val signature = config.sign(query)
        require(signature.matches(Regex("[a-fA-F0-9]{32}")))
        val builder = device?.let { loginRequest(it,config) } ?: Request.Builder().header("User-Agent","BiCoBiCo/Android")
        when (transport) {
            // Phone, verification proof and SMS code must stay out of the URL.
            Transport.FORM_POST -> builder.url(endpoint).post(formBody(params + ("sign" to signature)))
            Transport.QR_POST -> builder.url("$endpoint?$query&sign=$signature").post(formBody(emptyMap()))
            Transport.FEED_GET -> builder.header("app-key",config.mobiApp).url("$endpoint?$query&sign=$signature")
        }
        return execute(builder,check)
    }

    private suspend fun execute(builder: Request.Builder, check: () -> Unit = {}): JSONObject {
        val request = builder.build()
        val base = request.url.newBuilder().query(null).build()
        limits.check(base)
        return calls.execute(client,request.protectMobile(),owner = request,retry = false,check = check).use { response ->
            check()
            val after = response.header("Retry-After")
            if (!response.isSuccessful || after != null) {
                limits.record(base,response.code,after)
                throw ServiceError("移动请求失败（HTTP ${response.code}）",response.code)
            }
            val root = try { JSONObject(response.body!!.string()) }
                catch (_: Exception) { throw ServiceError("移动响应无效") }
            val code = if (root.optJSONObject("data")?.str("v_voucher")?.isNotBlank() == true) -352
                else root.optInt("code",Int.MIN_VALUE)
            limits.record(base,code,null)
            if (code == -101) throw SignedOut()
            if (code == -105 && base.toString() == passport+"sms/send") return@use root
            if (code != 0 && !(base.toString() == qr+"poll" && code in setOf(86038,86039,86090)))
                throw ServiceError("移动请求未获批准（$code）",code)
            root
        }
    }

    suspend fun begin(): Scan {
        val data = exchange(qr+"auth_code",mapOf("local_id" to config.localId,"platform" to "android",
            "mobi_app" to config.mobiApp),Transport.QR_POST).getJSONObject("data")
        return Scan(qrAddress(data.getString("url")),data.getString("auth_code").credential(),true)
    }

    suspend fun poll(scan: Scan): Poll {
        require(scan.mobile)
        val root = exchange(qr+"poll",mapOf("auth_code" to scan.key,"local_id" to config.localId),Transport.QR_POST)
        return when (root.getInt("code")) {
            86038 -> Poll(ScanStatus.Expired)
            86039 -> Poll(ScanStatus.Waiting)
            86090 -> Poll(ScanStatus.Confirm)
            0 -> Poll(ScanStatus.Done,issued(root.getJSONObject("data")))
            else -> throw ServiceError("请重新扫码")
        }
    }

    private fun readToken(data: JSONObject): MobileToken {
        val info = data.optJSONObject("token_info") ?: data
        val mid = info.getLong("mid")
        require(data.optLong("mid",mid) == mid)
        val lifetime = info.getLong("expires_in")
        require(lifetime in 1..(Long.MAX_VALUE-now())/1000)
        return MobileToken(mid,config.audience,info.getString("access_token"),
            info.getString("refresh_token"),now()+lifetime*1000)
    }

    private fun issued(data: JSONObject): Issued {
        val token = readToken(data)
        val mid = token.mid
        val list = data.getJSONObject("cookie_info").getJSONArray("cookies")
        val cookies = loginCookies(List(list.length()) {
            val item = list.getJSONObject(it)
            rootCookie(item.getString("name"),item.getString("value"))
        },now())
        require(cookies.single { it.name == "DedeUserID" }.value == mid.toString())
        return Issued(cookies,token)
    }

    private suspend fun smsChallenge(url: String, device: DeviceInfo, check: () -> Unit): Challenge {
        val uri = url.toHttpUrlOrNull()
        if (url.isNotBlank() && (uri == null || !uri.isHttps || uri.port != 443 ||
                uri.username.isNotEmpty() || uri.password.isNotEmpty() ||
                !(uri.host == "bilibili.com" || uri.host.endsWith(".bilibili.com"))))
            throw ServiceError("安全验证地址无效")
        // Only parse the registration. Never navigate to a response-provided URL.
        val keys = listOf("recaptcha_token","gee_gt","gee_challenge")
        val args = keys.map { uri?.queryParameter(it).orEmpty() }
        if (args.all { it.isNotBlank() }) return Challenge(args[0].credential(),args[1].credential(),args[2].credential())
        val data = execute(loginRequest(device,config).url("https://passport.bilibili.com/x/safecenter/captcha/pre")
            .post(formBody(emptyMap())),check).getJSONObject("data")
        return Challenge(data.str("recaptcha_token").credential(),data.str("gee_gt").credential(),
            data.str("gee_challenge").credential())
    }

    suspend fun sendSms(number: SmsNumber, sessionId: String, proof: Proof?, device: DeviceInfo,
                        check: () -> Unit): SmsReply {
        val fields = smsFields(number,device,config,false).toMutableMap()
        fields["login_session_id"] = sessionId
        if (proof != null) fields.putAll(mapOf("recaptcha_token" to proof.token,
            "gee_challenge" to proof.challenge,"gee_validate" to proof.validate,"gee_seccode" to proof.seccode))
        val root = exchange(passport+"sms/send",fields,Transport.FORM_POST,check,device)
        val data = root.optJSONObject("data")
        val key = data?.str("captcha_key").orEmpty()
        val url = data?.str("recaptcha_url").orEmpty()
        val code = root.getInt("code")
        if (key.isNotBlank() && code == 0 && url.isBlank()) return SmsReply(key = key.credential())
        if (key.isNotBlank() || (code != -105 && url.isBlank()))
            throw ServiceError("短信发送结果不明，请先查看手机，稍后再试")
        return SmsReply(challenge = smsChallenge(url,device,check))
    }

    suspend fun loginSms(ticket: SmsTicket, code: String, device: DeviceInfo, check: () -> Unit): Issued {
        val pem = publicKey(device,check)
        val dt = withContext(Dispatchers.Default) {
            require(pem.startsWith("-----BEGIN PUBLIC KEY-----") && pem.endsWith("-----END PUBLIC KEY-----"))
            val der = Base64.getDecoder().decode(pem.removePrefix("-----BEGIN PUBLIC KEY-----")
                .trimEnd().removeSuffix("-----END PUBLIC KEY-----").filterNot { it.isWhitespace() })
            val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der))
            require((publicKey as RSAPublicKey).modulus.bitLength() >= 2048)
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.ENCRYPT_MODE,publicKey)
            val nonce = smsNonce()
            encodePart(Base64.getEncoder().encodeToString(cipher.doFinal(nonce)))
        }
        val fields = smsFields(ticket.number,device,config,true) +
            mapOf("code" to code,"captcha_key" to ticket.key,"dt" to dt)
        check()
        ticket.submitted = true
        val data = exchange(passport+"login/sms",fields,Transport.FORM_POST,check,device).getJSONObject("data")
        if (data.optInt("status",0) != 0 || data.str("recaptcha_url").isNotBlank())
            throw ServiceError("账号需要进一步验证，请使用扫码登录")
        return issued(data)
    }

    private suspend fun publicKey(device: DeviceInfo, check: () -> Unit): String {
        suspend fun load() = execute(loginRequest(device,config).url(passport+"web/key"),check)
            .getJSONObject("data").str("key").trim()
        return try { load() } catch (e: ServiceError) {
            if (e.status !in setOf(502,503,504) && (e.cause as? java.io.IOException)?.transient() != true) throw e
            delay(350)
            check()
            load()
        }
    }

    suspend fun refresh(old: MobileToken): MobileToken {
        require(old.audience == config.audience)
        val fields = mapOf("access_key" to old.access,"access_token" to old.access,
            "refresh_token" to old.refresh,"mobi_app" to config.mobiApp,"platform" to "android")
        val root = exchange(passport+"oauth2/refresh_token",fields,Transport.FORM_POST)
        val data = root.getJSONObject("data")
        require(data.optInt("status",0) == 0 && data.str("recaptcha_url").isBlank())
        return readToken(data).also { next ->
            require(next.mid == old.mid)
            val cookies = data.optJSONObject("cookie_info")?.optJSONArray("cookies")
            if (cookies != null) for (i in 0 until cookies.length()) {
                val cookie = cookies.getJSONObject(i)
                if (cookie.str("name") == "DedeUserID") require(cookie.str("value") == old.mid.toString())
            }
        }
    }

    suspend fun feed(index: Int, token: MobileToken, build: Int, check: () -> Unit = {}): List<Clip> {
        require(token.audience == config.audience && token.expiresAt > now())
        val fields = buildMap {
            put("idx",index.toString())
            put("mobi_app",config.feedMobiApp)
            put("build",build.toString())
            put("platform","android")
            put("https_url_req","1")
            put("pull",(index == 0).toString())
            put("access_key",token.access)
        }
        val items = exchange("https://app.bilibili.com/x/v2/feed/index",fields,Transport.FEED_GET,check)
            .getJSONObject("data").getJSONArray("items")
        return items.objects().filter { it.str("goto") == "av" && !it.has("ad_info") }.mapNotNull {
            val args = it.optJSONObject("args")
            video(it)?.copy(cover = it.str("cover").secureUrl(),aid = it.optLong("param"),
                author = args?.str("up_name").orEmpty(),mid = args?.optLong("up_id") ?: 0)
        }.distinctBy { it.key }
    }
}
