package ink.tooru.bicobico.data

import java.io.InputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Calendar
import java.util.Locale

internal data class DialPrefix(val cid: String, val name: String) {
    fun number(input: String): SmsNumber? =
        smsDigits(input).takeIf { it.isNotEmpty() }?.let { SmsNumber(cid,it) }
}

internal fun smsDigits(input: String) = input.filter { it in '0'..'9' }
internal fun validSmsCode(code: String) = code.isNotEmpty() && code.all { it in '0'..'9' }

internal class SmsNumber(val cid: String, val phone: String)

// Public country list snapshot. No network request or user data is needed to choose a region.
internal fun dialPrefixes(open: () -> InputStream): List<DialPrefix> {
    val fallback = listOf(DialPrefix("86","中国大陆"),DialPrefix("81","日本"),
        DialPrefix("852","中国香港特别行政区"),DialPrefix("853","中国澳门特别行政区"),
        DialPrefix("886","中国台湾"),DialPrefix("1","美国"))
    val rows = try {
        open().bufferedReader().useLines { lines ->
            lines.mapNotNull { line ->
                val cid = line.substringBefore(' ')
                val name = line.substringAfter(' ',"").trim()
                if (cid.matches(Regex("[1-9][0-9]{0,3}")) && name.isNotEmpty()) DialPrefix(cid,name) else null
            }.distinct().toList()
        }
    } catch (_: IOException) { return fallback }
    return (rows + fallback).distinct()
}

internal class SmsTicket(val number: SmsNumber, val owner: WebRequests, var deadline: Long) {
    var key = ""
    var submitted = false
}

// Cooldowns have different scopes. A short key wait may end before the send cooldown.
internal fun smsWaitHint(stage: AuthStage?, send: Int, submit: Int, hasTicket: Boolean): String? = when {
    submit > 0 && stage == AuthStage.PUBLIC_KEY -> "获取短信登录公钥受限，验证码未提交。请 $submit 秒后重试"
    submit > 0 -> "登录暂时受限，请 $submit 秒后再试"
    stage == null -> null
    hasTicket -> "可继续登录"
    send == 0 -> "可重新获取验证码"
    stage == AuthStage.HUMAN_VERIFY -> "安全验证注册受限，请 $send 秒后重试"
    else -> "请 $send 秒后重新获取验证码"
}

internal class SmsReply(val key: String? = null, val challenge: Challenge? = null)

private val random = SecureRandom()
internal fun smsNonce(): ByteArray {
    val alphabet = "0123456789abcdefghijklmnopqrstuvwxyz"
    return ByteArray(16) { alphabet[random.nextInt(alphabet.length)].code.toByte() }
}

internal fun smsSessionId(localId: String, timestamp: Long): String =
    MessageDigest.getInstance("MD5").digest((localId+timestamp).encodeToByteArray())
        .joinToString("") { "%02x".format(it) }

// Ephemeral login identifier, generated locally. Never read a hardware serial or another app's ID.
private val deviceId by lazy {
    val time = Calendar.getInstance()
    val year = time.get(Calendar.YEAR)
    val bytes = ByteArray(31).also(random::nextBytes)
    listOf(year/100,year%100,time.get(Calendar.MONTH)+1,time.get(Calendar.DAY_OF_MONTH),
        time.get(Calendar.HOUR_OF_DAY),time.get(Calendar.MINUTE),time.get(Calendar.SECOND))
        .forEachIndexed { i,v -> bytes[16+i] = ((v/10 shl 4) or (v%10)).toByte() }
    bytes.joinToString("") { "%02x".format(it) } + "%02x".format(bytes.sum() and 255)
}

// PiliPlus http/login.dart sendSmsCode/loginBySms and common/constants.dart.
// The protocol version belongs to android_hd, independently of our APK version.
private const val HD_SMS_BUILD = "2001100"
private const val HD_SMS_VERSION = "2.0.1"
private const val HD_SMS_AGENT = "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android model/android_hd mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2"

internal fun smsFields(number: SmsNumber, device: DeviceInfo, config: MobileClient, login: Boolean) = buildMap {
    val locale = Locale.getDefault().toLanguageTag().replace('-','_')
    put("cid",number.cid)
    put("tel",number.phone)
    put("local_id",config.buvid ?: config.localId)
    put("buvid",config.buvid ?: config.localId)
    put("channel",config.channel ?: "master")
    val hd = config.mobiApp == "android_hd"
    (config.appId ?: if (hd) 5 else null)?.let {
        put("statistics",org.json.JSONObject().put("appId",it).put("platform",3)
            .put("version",if (hd) HD_SMS_VERSION else device.version).put("abtest","").toString())
    }
    put("mobi_app",config.mobiApp)
    put("platform","android")
    put("build",if (hd) HD_SMS_BUILD else device.build.toString())
    put("c_locale",locale)
    put("s_locale",locale)
    put("disable_rcmd","0")
    if (login) {
        put("device","phone") // Protocol value. The hardware model goes in device_name.
        put("from_pv","main.my-information.my-login.0.click")
        put("from_url",encodePart("bilibili://user_center/mine"))
        put("device_id",deviceId)
        put("bili_local_id",deviceId)
        put("device_name",device.model)
        put("device_platform","android")
    }
}

internal fun loginRequest(device: DeviceInfo, config: MobileClient, sms: Boolean = false) = okhttp3.Request.Builder()
    .header("buvid",config.buvid ?: config.localId)
    .header("Referer","https://www.bilibili.com/")
    .header("env","prod")
    .header("x-bili-aurora-eid","")
    .header("x-bili-aurora-zone","")
    .header("app-key",config.mobiApp)
    .header("User-Agent","BiCoBiCo/${device.version} (Android ${device.os})")
    .header("x-bili-trace-id",biliTraceId())
    .header("Accept-Language",Locale.getDefault().toLanguageTag())
    .apply {
        if (sms && config.mobiApp == "android_hd") {
            header("User-Agent",HD_SMS_AGENT)
            header("bili-http-engine","cronet")
        }
    }
