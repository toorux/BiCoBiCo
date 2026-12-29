package ink.tooru.bicobico.data

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException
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
    val qrLocalId: String = "0",
    val installationId: String = localId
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
        if (time < retryAt) denied?.let {
            throw ServiceError("移动续期受限，请稍后重试",it,
                recoverable = it !in setOf(400,403,412,429,451,-412,-403,-352))
        }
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
            if (e is ServiceError) throw ServiceError(
                "移动续期受限，请稍后重试",e.status,recoverable = e.recoverable
            )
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

internal fun encodePart(s: String) = URLEncoder.encode(s,"UTF-8").replace("+","%20")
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
        .removeHeader("x-bili-mid").removeHeader("x-bili-aurora-eid")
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

internal class MobileApi(val config: MobileClient, http: OkHttpClient, private val now: () -> Long,
                         private val loginDevice: DeviceInfo?, private val limits: EndpointLimits) {
    constructor(config: MobileClient, http: OkHttpClient, now: () -> Long) :
        this(config,http,now,null,EndpointLimits())
    private val client = http.newBuilder().singleAttempt().mobileTransport().callTimeout(10,TimeUnit.SECONDS).build()
    private val visitorHttp = http
    @Volatile private var guest = LoginGuest(visitorHttp,now)
    fun retireGuest() { guest = LoginGuest(visitorHttp,now) }
    private val loginClient = client.newBuilder().apply {
        interceptors().add(1,Interceptor { chain ->
            requireNotNull(chain.request().tag(LoginGuest::class.java)).intercept(chain)
        })
        eventListenerFactory { call ->
            val original = client.eventListenerFactory.create(call)
            call.request().tag(WireProgress::class.java)?.listen(original) ?: original
        }
    }.build()
    private val calls = ApiCalls()
    internal var retryWait: suspend (Long) -> Unit = { delay(it) }
    private val qr = "https://passport.bilibili.com/x/passport-tv-login/qrcode/"
    private val passport = "https://passport.bilibili.com/x/passport-login/"
    private val registration = "https://passport.bilibili.com/x/safecenter/captcha/pre"
    private val submitEndpoints = listOf(passport+"login/sms",passport+"web/key").map { it.toHttpUrl() }
    private val sendEndpoints = listOf((passport+"sms/send").toHttpUrl(),registration.toHttpUrl())
    fun smsWait(submit: Boolean): Int = (if (submit) submitEndpoints else sendEndpoints)
        .maxOf(limits::remaining).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()


    private enum class Transport { FEED_GET, QR_POST, FORM_POST }
    private fun Throwable.transientRead() =
        (this as? IOException)?.transient() == true ||
            (cause as? IOException)?.transient() == true

    private suspend fun exchange(endpoint: String, fields: Map<String,String>, transport: Transport,
                                 check: () -> Unit = {}, device: DeviceInfo? = null,
                                 dispatch: () -> Unit = {},
                                 initializeVisitor: Boolean = false,
                                 configure: Request.Builder.() -> Unit = {}): JSONObject {
        val visitor = guest
        val params = fields + mapOf("appkey" to config.appKey,"ts" to (now()/1000).toString())
        val query = params.toSortedMap().entries.joinToString("&") { encodePart(it.key)+"="+encodePart(it.value) }
        val signature = config.sign(query)
        require(signature.matches(Regex("[a-fA-F0-9]{32}")))
        val context = device ?: loginDevice.takeIf { transport == Transport.QR_POST || config.mobiApp == ANDROID_PHONE }
        val mobileHeaders = endpoint == passport+"sms/send" || endpoint == passport+"login/sms" ||
            endpoint == "https://app.bilibili.com/x/v2/feed/index"
        val builder = context?.let { loginRequest(it,config,mobileHeaders) }
            ?: config.baseRequest()
        builder.configure()
        when (transport) {
            // Phone, verification proof and SMS code must stay out of the URL.
            Transport.FORM_POST -> builder.url(endpoint).post(formBody(params + ("sign" to signature)))
            Transport.QR_POST -> builder.url("$endpoint?$query&sign=$signature").post(formBody(emptyMap()))
            Transport.FEED_GET -> builder.url("$endpoint?$query&sign=$signature")
        }
        return execute(builder,check,dispatch,initializeVisitor,visitor)
    }

    private suspend fun execute(builder: Request.Builder, check: () -> Unit = {}, dispatch: () -> Unit = {},
                                initializeVisitor: Boolean = false, sessionGuest: LoginGuest = guest): JSONObject {
        val request = builder.build()
        val base = request.url.newBuilder().query(null).build()
        limits.check(base)
        val login = base.toString().let {
            it.startsWith(qr) || it == passport+"sms/send" || it == passport+"login/sms" ||
                it == passport+"web/key" || it == registration
        }
        // Bind before suspending. A retired visitor can only receive its own late responses.
        val visitor = if (login) sessionGuest else null
        if (initializeVisitor) visitor?.prepare()
        val wire = request.protectMobile().newBuilder().tag(LoginGuest::class.java,visitor).build()
        return calls.execute(if (login) loginClient else client,wire,owner = request,retry = false,trackWire = login,check = {
            check()
            if (login && visitor !== guest) throw CancellationException()
            dispatch()
        }).use { response ->
            check()
            val after = response.header("Retry-After")
            if (!response.isSuccessful) {
                limits.record(base,response.code,after)
                val restricted = response.code in setOf(400,403,412,429,451)
                throw ServiceError("移动请求失败（HTTP ${response.code}）",response.code,
                    recoverable = !restricted && after == null)
            }
            limits.record(base,0,after)
            val root = try { JSONObject(response.body!!.string()) }
                catch (_: Exception) { throw ServiceError("移动响应无效") }
            val code = if (root.optJSONObject("data")?.str("v_voucher")?.isNotBlank() == true) -352
                else root.optInt("code",Int.MIN_VALUE)
            limits.record(base,code,if (code in setOf(429,412,-412,-352)) after else null)
            if (base.toString() == passport+"login/sms" && code != Int.MIN_VALUE && root.optInt("code",0) == code)
                return@use root
            if (code == -101) throw SignedOut()
            if (code == -105 && base.toString() == passport+"sms/send") return@use root
            if (code != 0 && !(base.toString() == qr+"poll" && code in setOf(86038,86039,86090)))
                throw ServiceError("移动请求未获批准（$code）",code,
                    recoverable = code !in setOf(-412,-403,-352,403,412,429))
            root
        }
    }

    suspend fun begin(): Scan {
        val data = exchange(qr+"auth_code",mapOf("local_id" to config.qrLocalId,"platform" to "android",
            "mobi_app" to config.mobiApp),Transport.QR_POST,initializeVisitor = true).getJSONObject("data")
        return Scan(qrAddress(data.getString("url")),data.getString("auth_code").credential(),true)
    }

    suspend fun poll(scan: Scan): Poll {
        require(scan.mobile)
        val root = exchange(qr+"poll",mapOf("auth_code" to scan.key,"local_id" to config.qrLocalId),Transport.QR_POST)
        return when (root.getInt("code")) {
            86038 -> Poll(ScanStatus.Expired)
            86039 -> Poll(ScanStatus.Waiting)
            86090 -> Poll(ScanStatus.Confirm)
            0 -> try { Poll(ScanStatus.Done,issued(root.getJSONObject("data"))) }
                catch (e: Exception) {
                    if (e is ServiceError && e.status == -105) throw e
                    throw AuthFailure.create(AuthStage.LOGIN_RESPONSE,AuthKind.INCOMPLETE,
                        "扫码授权不完整，请重新获取二维码",cause = e)
                }
            else -> throw ServiceError("请重新扫码")
        }
    }

    private fun readToken(data: JSONObject): MobileToken {
        val info = if (data.has("token_info")) data.getJSONObject("token_info") else data
        val mid = info.getLong("mid")
        require(!data.has("mid") || data.getLong("mid") == mid)
        val lifetime = info.getLong("expires_in")
        val receivedAt = now()
        require(lifetime in 1..(Long.MAX_VALUE-receivedAt)/1000)
        return MobileToken(mid,config.audience,info.get("access_token") as String,
            info.get("refresh_token") as String,receivedAt+lifetime*1000)
    }

    private fun requiresVerification(data: JSONObject) =
        (data.has("status") && data.optInt("status",-1) != 0) ||
            data.str("recaptcha_url").isNotBlank() || data.str("url").isNotBlank()

    private fun issued(data: JSONObject): Issued {
        if (requiresVerification(data)) throw ServiceError("账号需要进一步验证，请完成验证后重新登录",-105)
        val token = readToken(data)
        val mid = token.mid
        val list = data.getJSONObject("cookie_info").getJSONArray("cookies")
        val jar = (0 until list.length()).mapNotNull {
            val item = list.getJSONObject(it)
            val name = item.get("name") as String
            if (name !in loginCookieNames) return@mapNotNull null
            if (item.has("domain")) require(item.getString("domain").removePrefix(".") == "bilibili.com")
            if (item.has("path")) require(item.getString("path") == "/")
            val value = item.get("value") as String
            if (name in requiredLoginCookies) value.credential()
            if (item.has("expires")) {
                val seconds = item.getLong("expires")
                if (seconds <= now()/1000 && name !in requiredLoginCookies) return@mapNotNull null
                require(seconds in 1..Long.MAX_VALUE/1000 && seconds*1000 > now())
                Cookie.Builder().name(name).value(value).domain("bilibili.com")
                    .path("/").secure().expiresAt(seconds*1000).build()
            } else rootCookie(name,value)
        }
        require(jar.distinctBy { it.name }.size == jar.size)
        val cookies = loginCookies(jar,now())
        require(cookies.any { it.name == "bili_jct" })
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
        val data = execute(loginRequest(device,config).url(registration)
            .post(formBody(emptyMap())),check).getJSONObject("data")
        return Challenge(data.str("recaptcha_token").credential(),data.str("gee_gt").credential(),
            data.str("gee_challenge").credential())
    }

    suspend fun sendSms(number: SmsNumber, sessionId: String, proof: Proof?, device: DeviceInfo,
                        dispatch: () -> Unit = {}, challenged: () -> Unit = {},
                        check: () -> Unit): SmsReply {
        val fields = smsFields(number,device,config,false).toMutableMap()
        fields["login_session_id"] = sessionId
        if (proof != null) fields.putAll(mapOf("recaptcha_token" to proof.token,
            "gee_challenge" to proof.challenge,"gee_validate" to proof.validate,"gee_seccode" to proof.seccode))
        val root = exchange(passport+"sms/send",fields,Transport.FORM_POST,check,device,dispatch,initializeVisitor = proof == null)
        val data = root.optJSONObject("data")
        val key = data?.str("captcha_key").orEmpty()
        val url = data?.str("recaptcha_url").orEmpty()
        val code = root.getInt("code")
        if (key.isNotBlank() && code == 0 && url.isBlank()) return SmsReply(key = key.credential())
        if (key.isNotBlank() || (code != -105 && url.isBlank()))
            throw ServiceError("短信发送结果不明，请先查看手机，稍后再试")
        challenged()
        val challenge = try {
            smsChallenge(url,device,check)
        } catch (e: Exception) {
            throw AuthFailure.wrap(AuthStage.HUMAN_VERIFY,e)
        }
        return SmsReply(challenge = challenge)
    }

    suspend fun loginSms(ticket: SmsTicket, code: String, device: DeviceInfo, check: () -> Unit): Issued {
        val endpoint = (passport+"login/sms").toHttpUrl()
        limits.check(endpoint)
        val publicKey = smsNonceKey(device,check)
        val dt = try {
            withContext(Dispatchers.Default) {
                val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
                cipher.init(Cipher.ENCRYPT_MODE,publicKey)
                val nonce = smsNonce()
                encodePart(Base64.getEncoder().encodeToString(cipher.doFinal(nonce)))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            throw AuthFailure.create(AuthStage.LOGIN_REQUEST,AuthKind.REQUEST,
                "生成短信登录请求失败，验证码未提交。请使用扫码登录",cause = e)
        }
        val fields = smsFields(ticket.number,device,config,true) +
            mapOf("code" to code,"captcha_key" to ticket.key,"dt" to dt)
        try {
            check()
        } catch (e: Exception) {
            throw AuthFailure.wrap(AuthStage.LOGIN_RESPONSE,e)
        }
        val root = try {
            exchange(passport+"login/sms",fields,Transport.FORM_POST,check,device,
                dispatch = { ticket.submitted = true })
        } catch (e: Exception) {
            if (e is WireFailure && e.phase == WirePhase.CONNECT) ticket.submitted = false
            throw AuthFailure.wrap(AuthStage.LOGIN_RESPONSE,e)
        }
        val status = root.getInt("code")
        if (status != 0) {
            // A definite business rejection permits a manual retry with the same captcha_key.
            ticket.submitted = false
            val reason = root.str("message").takeIf { text ->
                text.isNotBlank() && text != "0" && listOf("tel","captcha_key","code","dt").none { field ->
                    fields[field]?.takeIf { it.isNotEmpty() }?.let { text.contains(it) } == true
                }
            }
                ?: if (status == 1006) null else "短信登录失败（错误码 $status）"
            throw AuthFailure.wrap(AuthStage.LOGIN_RESPONSE,ServiceError("",status),reason)
        }
        val data = root.optJSONObject("data") ?: throw AuthFailure.create(
            AuthStage.LOGIN_RESPONSE,AuthKind.RESPONSE,
            "短信登录返回不完整，请使用扫码登录"
        )
        return try {
            issued(data)
        } catch (e: Exception) {
            if (e is ServiceError && e.status == -105) throw AuthFailure.wrap(AuthStage.LOGIN_RESPONSE,e)
            throw AuthFailure.create(AuthStage.LOGIN_RESPONSE,AuthKind.INCOMPLETE,
                "短信登录返回的账号授权不完整，请使用扫码登录",cause = e)
        }
    }

    private suspend fun smsNonceKey(device: DeviceInfo, check: () -> Unit): RSAPublicKey = try {
        parseSmsPublicKey(loadPublicKey(device,check))
    } catch (e: Exception) {
        throw AuthFailure.wrap(AuthStage.PUBLIC_KEY,e)
    }

    private suspend fun loadPublicKey(device: DeviceInfo, check: () -> Unit): String {
        var attempt = 0
        while (true) {
            check()
            try {
                return execute(loginRequest(device,config).url(passport+"web/key"),check)
                    .getJSONObject("data").str("key").trim()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!e.transientRead() || attempt >= readRetryDelays.size) throw e
                retryWait(readRetryDelays[attempt++])
            }
        }
    }

    suspend fun refresh(old: MobileToken): MobileToken {
        require(old.audience == config.audience)
        val fields = mapOf("access_key" to old.access,"access_token" to old.access,
            "refresh_token" to old.refresh,"mobi_app" to config.mobiApp,"platform" to "android")
        val root = exchange(passport+"oauth2/refresh_token",fields,Transport.FORM_POST)
        val data = root.getJSONObject("data")
        require(!requiresVerification(data))
        return readToken(data).also { next ->
            require(next.mid == old.mid)
            val cookies = data.optJSONObject("cookie_info")?.optJSONArray("cookies")
            if (cookies != null) for (i in 0 until cookies.length()) {
                val cookie = cookies.getJSONObject(i)
                if (cookie.str("name") == "DedeUserID") require(cookie.str("value") == old.mid.toString())
            }
        }
    }

    private fun networkName(network: Int) = when (network) {
        1 -> "wifi"
        2 -> "cellular"
        3 -> "none"
        5 -> "ethernet"
        else -> "other"
    }

    suspend fun interaction(path: String, fields: Map<String,String>, token: MobileToken,
                            check: () -> Unit): JSONObject {
        require(token.audience == config.audience && token.expiresAt > now())
        val (url,params) = when (path) {
            RequestStage.LIKE.path -> "https://app.bilibili.com/x/v2/view/like" to
                mapOf("aid" to fields.getValue("aid"),"like" to when (fields.getValue("like")) {
                    "1" -> "0"
                    "2" -> "1"
                    else -> error("invalid like action")
                })
            RequestStage.COIN.path -> "https://app.bilibili.com/x/v2/view/coin/add" to
                listOf("aid","multiply","select_like").associateWith(fields::getValue)
            "/x/web-interface/feedback/dislike" -> "https://app.bilibili.com/x/feed/dislike" to
                (listOf("goto","id","reason_id").associateWith(fields::getValue) +
                    mapOf("build" to (loginDevice?.let { config.profile(it).build.toString() } ?: "1"),
                        "mobi_app" to config.mobiApp))
            else -> error("unknown interaction")
        }
        val transport = if (path == "/x/web-interface/feedback/dislike") Transport.FEED_GET else Transport.FORM_POST
        val root = exchange(url,params + ("access_key" to token.access),transport,check) {
            if (transport == Transport.FEED_GET) recommendationIdentity(token,config)
        }
        return root.optJSONObject("data") ?: JSONObject()
    }

    suspend fun feed(index: Int, token: MobileToken, device: DeviceInfo, more: Boolean,
                     tablet: Boolean = false,
                     check: () -> Unit = {}): List<Clip> {
        require(token.audience == config.audience && token.expiresAt > now())
        // The feed form factor is independent of the client that owns and renews the grant.
        val app = if (tablet) "android_hd" else config.mobiApp
        val profile = if (tablet) device.profileFor(app,null,config.channel) else config.profile(device)
        val locale = java.util.Locale.getDefault().toLanguageTag().replace('-','_')
        val fields = buildMap {
            put("idx",index.toString())
            put("mobi_app",app)
            put("build",profile.build.toString())
            put("c_locale",locale)
            profile.channel?.let { put("channel",it) }
            put("column",if (tablet) "4" else "2")
            put("device",if (tablet) "pad" else "phone")
            put("device_name",device.model)
            put("device_type","0")
            put("disable_rcmd","0")
            put("flush","8")
            put("fnval","976")
            put("fnver","0")
            put("force_host","2")
            put("fourk","1")
            put("guidance","1")
            put("platform","android")
            put("network",networkName(device.network()))
            put("player_net","1")
            put("https_url_req","1")
            put("pull",(index == 0).toString())
            put("qn","32")
            put("recsys_mode","0")
            put("s_locale",locale)
            put("splash_id","")
            put("voice_balance","0")
            put("access_key",token.access)
            profile.statistics()?.let { put("statistics",it) }
        }
        var attempt = 0
        while (true) {
            check()
            try {
                val data = exchange(
                    "https://app.bilibili.com/x/v2/feed/index",fields,Transport.FEED_GET,check,device
                ) {
                    if (tablet) {
                        baseHeaders(BASE_CLIENT,"https://www.bilibili.com/")
                        header("User-Agent",HD_AGENT)
                        header("bili-http-engine","cronet")
                    }
                    recommendationIdentity(token,config)
                }.optJSONObject("data") ?: throw ServiceError("移动推荐数据缺失")
                val cards = mobileRecommendationCards(data,more)
                check()
                return cards
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!e.transientRead() || attempt >= readRetryDelays.size) throw e
                retryWait(readRetryDelays[attempt++])
            }
        }
    }
}

// The endpoint has returned both PEM-wrapped and bare Base64 SubjectPublicKeyInfo. Both
// forms are used only for the disposable 16-byte dt nonce at the SMS endpoint.
internal fun parseSmsPublicKey(raw: String): RSAPublicKey {
    val text = raw.trim()
    if (text.length !in 64..8192) throw SmsKeyException(AuthKind.KEY_FORMAT)
    val body = if (text.startsWith("-----BEGIN PUBLIC KEY-----")) {
        if (!text.endsWith("-----END PUBLIC KEY-----"))
            throw SmsKeyException(AuthKind.KEY_FORMAT)
        text.removePrefix("-----BEGIN PUBLIC KEY-----")
            .removeSuffix("-----END PUBLIC KEY-----")
    } else {
        if ("-----BEGIN" in text || "-----END" in text)
            throw SmsKeyException(AuthKind.KEY_FORMAT)
        text
    }
    val encoded = body.filterNot { it.isWhitespace() }
    if (encoded.isEmpty()) throw SmsKeyException(AuthKind.KEY_FORMAT)
    val der = try {
        Base64.getDecoder().decode(encoded)
    } catch (e: IllegalArgumentException) {
        throw SmsKeyException(AuthKind.KEY_FORMAT,cause = e)
    }
    val key = try {
        KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der))
    } catch (e: Exception) {
        throw SmsKeyException(AuthKind.KEY_FORMAT,cause = e)
    }
    if (key !is RSAPublicKey) throw SmsKeyException(AuthKind.KEY_FORMAT)
    val bits = key.modulus.bitLength()
    if (bits != 1024 && bits < 2048) throw SmsKeyException(AuthKind.KEY_STRENGTH,bits)
    return key
}
