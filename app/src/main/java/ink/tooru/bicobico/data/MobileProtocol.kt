package ink.tooru.bicobico.data

import java.util.Base64
import java.util.Locale
import okhttp3.Request

// PiliPlus http/login.dart sendSmsCode/loginBySms and common/constants.dart.
// The protocol version belongs to android_hd, independently of our APK version.
internal const val HD_BUILD = 2001100
internal const val HD_VERSION = "2.0.1"
internal const val HD_AGENT = "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android model/android_hd mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2"

// Public client header from Constants.baseHeaders. Independent of signing credentials.
internal const val BASE_CLIENT = "android64"
internal const val BASE_AGENT = "Dart/3.6 (dart:io)"

internal fun baseRequest() = Request.Builder()
    .header("Referer","https://www.bilibili.com/")
    .header("env","prod")
    .header("x-bili-aurora-zone","sh001")
    .header("app-key",BASE_CLIENT)
    .header("User-Agent",BASE_AGENT)

// PiliPlus LoginAccount.headers and IdUtils.genAuroraEid. Both headers must
// describe the same grant as the signed access_key, including on retries.
internal fun Request.Builder.recommendationIdentity(token: MobileToken) {
    val mid = token.mid.toString()
    val mask = "ad1va46a7lza"
    val bytes = ByteArray(mid.length) { i -> (mid[i].code xor mask[i % mask.length].code).toByte() }
    header("x-bili-mid",mid)
    header("x-bili-aurora-eid",Base64.getEncoder().withoutPadding().encodeToString(bytes))
}

internal fun loginRequest(device: DeviceInfo, config: MobileClient, mobileHeaders: Boolean = false): Request.Builder {
    val hd = config.mobiApp == "android_hd"
    if (hd && !mobileHeaders) return baseRequest()
    return baseRequest()
        .header("buvid",config.buvid ?: config.localId)
        .header("x-bili-aurora-eid","")
        .header("x-bili-trace-id",biliTraceId())
        .header("Accept-Language",Locale.getDefault().toLanguageTag())
        .apply {
            if (hd) {
                header("User-Agent",HD_AGENT)
                header("bili-http-engine","cronet")
            } else {
                header("app-key",config.mobiApp)
                header("x-bili-aurora-zone","")
                header("User-Agent","BiCoBiCo/${device.version} (Android ${device.os})")
            }
        }
}
