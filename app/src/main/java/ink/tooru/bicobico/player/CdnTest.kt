package ink.tooru.bicobico.player

import ink.tooru.bicobico.data.Bili
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

// Keep both actions when a signed backup is also the preferred provider URL.
internal class CdnTarget(val url: String?, val lines: List<Int>)

internal fun cdnTargets(urls: List<String>, ordinary: Boolean): List<CdnTarget> {
    val grouped = linkedMapOf<String,List<Int>>()
    val unsupported = mutableListOf<CdnTarget>()
    fun add(url: String?, line: Int) {
        if (url == null || !testableUrl(url)) unsupported.add(CdnTarget(null,listOf(line)))
        else grouped[url] = grouped[url].orEmpty() + line
    }
    urls.forEachIndexed { index,url -> add(url,if (index == 0) CDN_ORIGINAL else index) }
    if (ordinary) Mirror.entries.forEach { add(it.mediaUrl(urls),it.id) }
    return grouped.map { CdnTarget(it.key,it.value) } + unsupported
}

private fun testableUrl(raw: String): Boolean {
    val url = raw.toHttpUrlOrNull() ?: return false
    return url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
        (url.host.endsWith(".bilivideo.com") || url.host.endsWith(".bilivideo.cn") ||
            url.host.endsWith(".akamaized.net") || url.host.endsWith(".szbdyd.com"))
}

internal data class CdnSample(val status: Long, val firstByteMs: Long = -1, val bps: Long = -1) {
    val success get() = (status == 200L || status == 206L) && firstByteMs >= 0 && bps > 0
    val metrics get() = String.format(Locale.ROOT,"首字节 %d ms · %.2f MB/s",firstByteMs,bps/8e6)
}

internal fun fastest(samples: Map<Int,CdnSample>) =
    samples.filterValues { it.success }.maxByOrNull { it.value.bps }?.key

internal suspend fun measureLines(targets: List<CdnTarget>, sample: suspend (String) -> CdnSample,
                                  progress: (Int,CdnSample?) -> Unit) {
    for ((index,target) in targets.withIndex()) {
        val url = target.url ?: continue
        currentCoroutineContext().ensureActive()
        progress(index,null)
        val result = sample(url)
        currentCoroutineContext().ensureActive()
        progress(index,result)
    }
}

// Dedicated, anonymous client. Never forward a signed request across a redirect.
private val testClient by lazy {
    OkHttpClient.Builder().connectTimeout(2500,TimeUnit.MILLISECONDS).readTimeout(2500,TimeUnit.MILLISECONDS)
        .callTimeout(4,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()
}

internal const val CDN_LIMIT = 1024 * 1024

internal suspend fun testCdn(url: String, limit: Int = CDN_LIMIT): CdnSample {
    require(limit in 1..CDN_LIMIT)
    if (!testableUrl(url)) return CdnSample(-7)
    val request = Request.Builder().url(url).header("User-Agent",Bili.WEB_UA)
        .header("Origin","https://www.bilibili.com").header("Referer","https://www.bilibili.com/")
        .header("Accept-Encoding","identity").header("Range","bytes=0-${limit-1}").build()
    return suspendCancellableCoroutine { cont ->
        val call = testClient.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        val start = cdnNow()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = cont.resume(CdnSample(mediaFailure(e)))
            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { readSample(it,limit,start) }
                } catch (e: IOException) { CdnSample(mediaFailure(e)) }
                cont.resume(result)
            }
        })
    }
}

internal fun readSample(response: Response, limit: Int, start: Long, now: () -> Long = ::cdnNow): CdnSample {
    val status = response.code.toLong()
    if (status != 200L && status != 206L) return CdnSample(status)
    val body = response.body ?: return CdnSample(-6)
    if (body.contentType()?.type == "text" || body.contentType()?.subtype == "json") return CdnSample(-6)
    // A complete short track can legitimately be smaller than the requested range.
    val range = response.header("Content-Range")
    val length = if (status == 206L) range?.substringAfter('/')?.toLongOrNull() else body.contentLength()
    val expected = minOf(limit.toLong(),length?.takeIf { it >= 0 } ?: limit.toLong()).toInt()
    if (expected == 0 || status == 206L && range != "bytes 0-${expected-1}/${length ?: "*"}")
        return CdnSample(-6)
    val input = body.byteStream()
    if (input.read() == -1) return CdnSample(-6)
    val first = now()-start
    val buffer = ByteArray(16384)
    var remaining = expected-1
    while (remaining > 0) {
        val count = input.read(buffer,0,minOf(remaining,buffer.size))
        if (count <= 0) return CdnSample(-6)
        remaining -= count
    }
    return CdnSample(status,first,expected*8000L/(now()-start).coerceAtLeast(1))
}
