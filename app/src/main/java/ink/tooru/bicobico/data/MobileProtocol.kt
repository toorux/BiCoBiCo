package ink.tooru.bicobico.data

import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import okhttp3.Request
import org.json.JSONObject

internal const val ANDROID_PHONE = "android"

// Keep the existing mobile feed protocol version independent of the PICO APK.
internal data class MobileProfile(val build: Int, val version: String, val appId: Int?, val channel: String?) {
    fun statistics() = appId?.let {
        JSONObject().put("appId",it).put("platform",3).put("version",version).put("abtest","").toString()
    }
}

internal fun DeviceInfo.profileFor(app: String?, appId: Int?, channel: String?) = when (app) {
    ANDROID_PHONE -> MobileProfile(8430300,"8.43.0",appId ?: 1,channel ?: "master")
    "android_hd" -> MobileProfile(HD_BUILD,HD_VERSION,appId ?: 5,channel ?: "master")
    else -> MobileProfile(build,version,appId,channel)
}

internal fun MobileClient.profile(device: DeviceInfo) = device.profileFor(mobiApp,appId,channel)

// PiliPlus http/login.dart sendSmsCode/loginBySms and common/constants.dart.
// The protocol version belongs to android_hd, independently of our APK version.
internal const val HD_BUILD = 2001100
internal const val HD_VERSION = "2.0.1"
internal const val HD_AGENT = "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android model/android_hd mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2"

// Public client header from Constants.baseHeaders. Independent of signing credentials.
internal const val BASE_CLIENT = "android64"
internal const val BASE_AGENT = "Dart/3.6 (dart:io)"

internal fun Request.Builder.baseHeaders(client: String, referer: String) =
    header("Referer",referer)
    .header("env","prod")
    .header("x-bili-aurora-zone","sh001")
    .header("app-key",client)
    .header("User-Agent",BASE_AGENT)

internal fun MobileClient.baseRequest() = Request.Builder().baseHeaders(
    if (mobiApp == "android_hd") BASE_CLIENT else mobiApp,"https://www.bilibili.com/")

// Match the layout of PiliPlus LoginUtils.generateBuvid. A stable installation
// seed lets existing accounts retain their own ID across renewals and restarts.
internal fun MobileClient.recommendationBuvid(mid: Long): String {
    require(mid > 0)
    buvid?.let { return it } // Respect a deliberately provisioned device ID.
    require(installationId.isNotBlank())
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("home-buvid-v1:$installationId:$mid".encodeToByteArray())
    val body = digest.copyOf(16).joinToString("") { "%02X".format(Locale.ROOT,it) }
    return "XY${body[2]}${body[12]}${body[22]}$body"
}

// All account headers follow the grant that supplied access_key, including retries.
internal fun Request.Builder.recommendationIdentity(token: MobileToken, config: MobileClient) {
    header("buvid",config.recommendationBuvid(token.mid))
    accountIdentity(token.mid)
}

internal fun Request.Builder.accountIdentity(id: Long) {
    require(id > 0)
    val mid = id.toString()
    val mask = "ad1va46a7lza"
    val bytes = ByteArray(mid.length) { i -> (mid[i].code xor mask[i % mask.length].code).toByte() }
    header("x-bili-mid",mid)
    header("x-bili-aurora-eid",Base64.getEncoder().withoutPadding().encodeToString(bytes))
}

internal fun loginRequest(device: DeviceInfo, config: MobileClient, mobileHeaders: Boolean = false): Request.Builder {
    val hd = config.mobiApp == "android_hd"
    if (hd && !mobileHeaders) return config.baseRequest()
    return config.baseRequest()
        .header("buvid",config.buvid ?: config.localId)
        .header("x-bili-aurora-eid","")
        .header("x-bili-trace-id",biliTraceId())
        .header("Accept-Language",Locale.getDefault().toLanguageTag())
        .apply {
            if (hd) {
                header("User-Agent",HD_AGENT)
                header("bili-http-engine","cronet")
            } else {
                header("x-bili-aurora-zone","")
                header("User-Agent","BiCoBiCo/${device.version} (Android ${device.os})")
            }
        }
}
