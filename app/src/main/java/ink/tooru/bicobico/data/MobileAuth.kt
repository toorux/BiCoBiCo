package ink.tooru.bicobico.data

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.SecureRandom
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
    val revoke: (suspend (MobileToken) -> Unit)? = null
) {
    init { require(appKey.isNotBlank() && mobiApp.isNotBlank() && localId.isNotBlank()) }
    val audience = "$appKey/$mobiApp"
}

private fun String.credential(): String {
    require(length in 1..4096 && all { it.code in 33..126 } && this != "null")
    return this
}
internal class MobileToken(val mid: Long, val audience: String, val access: String, val refresh: String,
                           val expiresAt: Long) {
    init {
        require(mid > 0 && audience.isNotBlank() && expiresAt > 0)
        access.credential()
        refresh.credential()
    }
    fun encode() = JSONObject().put("mid",mid).put("client",audience).put("access",access)
        .put("refresh",refresh).put("until",expiresAt)
    companion object {
        fun decode(j: JSONObject) = MobileToken(j.getLong("mid"),j.getString("client"),
            j.getString("access"),j.getString("refresh"),j.getLong("until"))
    }
}

internal class MobileLease(private val config: MobileClient, initial: MobileToken,
                           private val now: () -> Long, private val persist: (MobileToken?) -> Unit) {
    private val lock = Mutex()
    @Volatile private var current: MobileToken? = initial
    private var retryAt = 0L
    private var failures = 0
    private var denied: Int? = null
    init { require(initial.audience == config.audience) }

    suspend fun acquire(): MobileToken = lock.withLock {
        val old = current ?: throw SignedOut()
        val time = now()
        if (old.expiresAt - time > 60_000) return old
        val renew = config.renew
        if (time < retryAt) denied?.let { throw ServiceError("移动续期受限，请稍后重试",it) }
        if (renew == null || time < retryAt) {
            if (time < old.expiresAt) return old
            if (renew == null) clear()
            throw ServiceError(if (renew == null) "移动授权已过期，请重新扫码" else "移动续期稍后重试",-101)
        }
        try {
            val next = renew(old)
            require(next.mid == old.mid && next.audience == old.audience && next.expiresAt > now() + 60_000)
            currentCoroutineContext().ensureActive()
            persist(next)
            current = next
            failures = 0
            denied = null
            next
        } catch (e: CancellationException) { throw e }
        catch (e: SignedOut) { clear(); throw e }
        catch (e: Exception) {
            retryAt = now() + (5000L shl failures.coerceAtMost(6))
            failures++
            denied = (e as? ServiceError)?.status
            if (e is ServiceError) throw ServiceError("移动续期受限，请稍后重试",e.status)
            if (old.expiresAt > now()) old else throw ServiceError("移动续期失败，请稍后重试",-101)
        }
    }
    private fun clear() {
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
        .removeHeader("authorization").removeHeader("x-bili-metadata-bin")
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

    private enum class Transport { GET, QR_POST, FORM_POST }

    private suspend fun exchange(endpoint: String, fields: Map<String,String>, transport: Transport,
                                 check: () -> Unit = {}): JSONObject {
        val params = fields + mapOf("appkey" to config.appKey,"ts" to (now()/1000).toString())
        val query = params.toSortedMap().entries.joinToString("&") { encodePart(it.key)+"="+encodePart(it.value) }
        val signature = config.sign(query)
        require(signature.matches(Regex("[a-fA-F0-9]{32}")))
        val builder = Request.Builder()
        when (transport) {
            // Phone, verification proof and SMS code must stay out of the URL.
            Transport.FORM_POST -> builder.url(endpoint).post(formBody(params + ("sign" to signature)))
            Transport.QR_POST -> builder.url("$endpoint?$query&sign=$signature").post(formBody(emptyMap()))
            Transport.GET -> builder.url("$endpoint?$query&sign=$signature")
        }
        return execute(builder,check)
    }

    private suspend fun execute(builder: Request.Builder, check: () -> Unit = {}): JSONObject {
        val request = builder.header("User-Agent","BiCoBiCo/Android").build()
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

    private fun issued(data: JSONObject): Issued {
        val info = data.optJSONObject("token_info") ?: data
        val mid = info.getLong("mid")
        require(data.optLong("mid",mid) == mid)
        val lifetime = info.getLong("expires_in")
        require(lifetime in 1..(Long.MAX_VALUE-now())/1000)
        val token = MobileToken(mid,config.audience,info.getString("access_token"),
            info.getString("refresh_token"),now()+lifetime*1000)
        val list = data.getJSONObject("cookie_info").getJSONArray("cookies")
        val cookies = loginCookies(List(list.length()) {
            val item = list.getJSONObject(it)
            rootCookie(item.getString("name"),item.getString("value"))
        },now())
        require(cookies.single { it.name == "DedeUserID" }.value == mid.toString())
        return Issued(cookies,token)
    }

    suspend fun smsChallenge(): Challenge {
        val data = execute(Request.Builder().url("https://passport.bilibili.com/x/safecenter/captcha/pre")
            .post(formBody(emptyMap()))).getJSONObject("data")
        return Challenge(data.str("recaptcha_token").credential(),data.str("gee_gt").credential(),
            data.str("gee_challenge").credential())
    }

    private fun smsFields(phone: String, device: DeviceInfo) = mapOf(
        "cid" to "86","tel" to phone,"local_id" to config.localId,"mobi_app" to config.mobiApp,
        "platform" to "android","build" to device.build.toString())

    suspend fun sendSms(phone: String, proof: Proof, device: DeviceInfo, check: () -> Unit): String {
        val fields = smsFields(phone,device) + mapOf("recaptcha_token" to proof.token,
            "gee_challenge" to proof.challenge,"gee_validate" to proof.validate,"gee_seccode" to proof.seccode,
            "login_session_id" to java.util.UUID.randomUUID().toString().replace("-",""))
        val data = exchange(passport+"sms/send",fields,Transport.FORM_POST,check).getJSONObject("data")
        if (data.str("recaptcha_url").isNotBlank() || data.str("captcha_key").isBlank())
            throw ServiceError("未取得短信凭证，请重新进行安全验证")
        return data.str("captcha_key").credential()
    }

    suspend fun loginSms(phone: String, code: String, key: String, device: DeviceInfo, check: () -> Unit): Issued {
        val pem = execute(Request.Builder().url(passport+"web/key"),check).getJSONObject("data").str("key")
        val dt = withContext(Dispatchers.Default) {
            val der = Base64.getDecoder().decode(pem.removePrefix("-----BEGIN PUBLIC KEY-----")
                .trimEnd().removeSuffix("-----END PUBLIC KEY-----").filterNot { it.isWhitespace() })
            val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der))
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.ENCRYPT_MODE,publicKey)
            val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
            encodePart(Base64.getEncoder().encodeToString(cipher.doFinal(nonce)))
        }
        val fields = smsFields(phone,device) + mapOf("code" to code,"captcha_key" to key,"dt" to dt,
            "device_name" to device.model,"device_platform" to "android")
        val data = exchange(passport+"login/sms",fields,Transport.FORM_POST,check).getJSONObject("data")
        if (data.optInt("status",0) != 0 || data.str("recaptcha_url").isNotBlank())
            throw ServiceError("账号需要进一步验证，请使用扫码登录")
        return issued(data)
    }

    suspend fun feed(index: Int, token: MobileToken, build: Int, check: () -> Unit = {}): List<Clip> {
        require(token.audience == config.audience && token.expiresAt > now())
        val fields = buildMap {
            put("idx",index.toString())
            put("mobi_app",config.mobiApp)
            put("build",build.toString())
            put("platform","android")
            put("https_url_req","1")
            put("pull",(index == 0).toString())
            put("access_key",token.access)
        }
        val items = exchange("https://app.bilibili.com/x/v2/feed/index",fields,Transport.GET,check)
            .getJSONObject("data").getJSONArray("items")
        return items.objects().filter { it.str("goto") == "av" && !it.has("ad_info") }.mapNotNull {
            val args = it.optJSONObject("args")
            video(it)?.copy(cover = it.str("cover").secureUrl(),aid = it.optLong("param"),
                author = args?.str("up_name").orEmpty(),mid = args?.optLong("up_id") ?: 0)
        }.distinctBy { it.key }
    }
}
