package ink.tooru.bicobico.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import okhttp3.Request
import okio.Buffer

internal class DeviceInfo(val build: Int, val version: String, val brand: String, val model: String,
                          val os: String, val network: () -> Int) {
    companion object {
        fun from(context: Context): DeviceInfo {
            val pkg = context.packageManager.getPackageInfo(context.packageName,0)
            return DeviceInfo(pkg.longVersionCode.toInt(),pkg.versionName.orEmpty(),Build.BRAND,
                Build.MODEL,Build.VERSION.RELEASE) {
                runCatching {
                    val cm = context.getSystemService(ConnectivityManager::class.java)
                    val network = cm.activeNetwork
                    val cap = cm.getNetworkCapabilities(network)
                    when {
                        network == null -> 3
                        cap == null -> 0
                        cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 1
                        cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 2
                        cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 5
                        else -> 4
                    }
                }.getOrDefault(0)
            }
        }
    }
}

private fun Buffer.uint(n: Int) {
    var v = n
    while (v >= 128) {
        writeByte(v or 128)
        v = v ushr 7
    }
    writeByte(v)
}

private fun Buffer.field(index: Int, value: String?) {
    if (value.isNullOrBlank()) return
    val data = value.encodeToByteArray()
    uint(index*8+2)
    uint(data.size)
    write(data)
}

private fun metadata(block: Buffer.() -> Unit) = Buffer().apply(block).readByteString().base64()

internal fun biliTraceId() =
    java.util.UUID.randomUUID().toString().replace("-","").let { "$it:${it.take(16)}:0:0" }

internal fun Request.Builder.deviceHeaders(info: DeviceInfo, app: String?, token: MobileToken?,
                                           buvid: String? = null, channel: String? = null,
                                           appId: Int? = null) {
    if (token != null) {
        require(app != null && token.audience.endsWith("/$app"))
        header("authorization","identify_v1 ${token.access}")
    }
    val hd = app == "android_hd"
    val build = if (hd) HD_BUILD else info.build
    val source = channel ?: if (hd) "master" else null
    header("x-bili-trace-id",biliTraceId())
    if (!buvid.isNullOrBlank()) header("buvid",buvid)
    header("x-bili-fawkes-req-bin",metadata {
        field(1,app)
        field(2,"prod")
        field(3,java.util.UUID.randomUUID().toString().replace("-","").take(16))
    })
    header("x-bili-device-bin",metadata {
        (appId ?: if (hd) 5 else null)?.takeIf { it > 0 }?.let { uint(8); uint(it) }
        uint(16); uint(build)
        field(3,buvid)
        field(4,app)
        field(5,"android")
        field(6,"android")
        field(7,source)
        field(8,info.brand)
        field(9,info.model)
        field(10,info.os)
        field(13,if (hd) HD_VERSION else info.version)
    })
    header("x-bili-network-bin",metadata { uint(8); uint(info.network()) })
    header("x-bili-metadata-bin",metadata {
        field(1,token?.access)
        field(2,app)
        field(3,"android")
        uint(32); uint(build)
        field(5,source)
        field(6,buvid)
        field(7,"android")
    })
}
