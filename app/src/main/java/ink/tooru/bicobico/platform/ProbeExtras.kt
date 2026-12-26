package ink.tooru.bicobico.platform

import android.content.Context
import java.net.Inet4Address
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import ink.tooru.bicobico.data.streamCandidates
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

@Suppress("DEPRECATION")
internal fun Context.wifiSample(caps: NetworkCapabilities?): List<Long> {
    val info = runCatching {
        caps?.transportInfo as? WifiInfo ?: applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo
    }.getOrNull()
    return listOf(info?.rssi?.takeIf { it in -126..-2 }?.toLong() ?: -1L,
        info?.frequency?.takeIf { it > 0 }?.toLong() ?: -1L,
        info?.linkSpeed?.takeIf { it > 0 }?.toLong() ?: -1L)
}

internal data class PublicCheck(val counts: List<Long>, val https: List<Long>)

internal fun publicCheck(client: OkHttpClient, system: List<InetAddress>, dns: Dns): PublicCheck {
    val start = System.nanoTime()
    val ips = try { dns.lookup(HOST).distinct() } catch (e: IOException) {
        val error = failure(e)
        return PublicCheck(listOf(-1L,-1L,error,-1L,-1L,error),listOf(error,-1L,-1L))
    }
    val ms = elapsed(start)
    val (v4,v6) = ips.partition { it is Inet4Address }
    fun counts(list: List<InetAddress>) = listOf(list.size.toLong(),list.count { it in system }.toLong(),ms)
    return PublicCheck(counts(v4)+counts(v6),familyHttps(client,v4+v6))
}

internal fun familyHttps(client: OkHttpClient, addresses: List<InetAddress>): List<Long> {
    if (addresses.isEmpty()) return listOf(-1,-1,-1)
    val direct = client.newBuilder().connectionPool(ConnectionPool()).proxy(Proxy.NO_PROXY)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (hostname != HOST) throw UnknownHostException()
                return addresses
            }
        }).build()
    return try {
        val result = checkApi(direct)
        listOf(result.http,result.code,result.ms)
    } finally { direct.connectionPool.evictAll() }
}

internal fun videoUrl(value: String): HttpUrl? = value.toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
        (it.host.endsWith(".bilivideo.com") || it.host.endsWith(".bilivideo.cn"))
}

private fun videoRoutes(client: OkHttpClient, id: String): List<HttpUrl> {
    val url = "https://$HOST/x/player/playurl?$id&qn=32&fnval=0&platform=html5"
    return client.newCall(request(url)).execute().use {
        if (!it.isSuccessful) return emptyList()
        val data = JSONObject(it.peekBody(262144).string()).optJSONObject("data") ?: return emptyList()
        val urls = streamCandidates(data)
        val main = videoUrl(urls.firstOrNull() ?: return emptyList()) ?: return emptyList()
        listOf(main)+urls.drop(1).mapNotNull(::videoUrl).filter { u -> u.host != main.host }
    }
}

private fun segment(client: OkHttpClient, url: HttpUrl, start: Int, size: Int, loading: () -> Unit): Long {
    val end = start+size-1
    val req = request(url.toString()).newBuilder().header("Range","bytes=$start-$end")
        .header("Accept-Encoding","identity").build()
    return try {
        client.newCall(req).execute().use {
            if (it.code != 206) return it.code.toLong()
            if (it.header("Content-Range")?.startsWith("bytes $start-$end/") != true) return -6
            val input = it.body?.byteStream() ?: return -6
            val buffer = ByteArray(32768)
            var left = size
            loading()
            while (left > 0) {
                val n = input.read(buffer,0,minOf(buffer.size,left))
                if (n <= 0) return -6
                left -= n
            }
            206L
        }
    } catch (e: IOException) { failure(e) }
}

internal fun medianMs(values: List<Long>): Long {
    val sorted = values.filter { it >= 0 }.sorted()
    return if (sorted.isEmpty()) -1 else (sorted[(sorted.size-1)/2]+sorted[sorted.size/2])/2
}

internal suspend fun videoTest(client: OkHttpClient, id: String?, target: InetAddress?) = coroutineScope {
    val routes = try { if (id == null) emptyList() else videoRoutes(client,id) }
        catch (_: IOException) { emptyList() } catch (_: org.json.JSONException) { emptyList() }
    suspend fun sample(url: HttpUrl?): Long {
        ensureActive()
        return if (url == null) -1L else segment(client,url,0,65536) {}
    }
    if (routes.isEmpty()) return@coroutineScope List(8) { -1L }
    val idle = mutableListOf<Long>()
    if (target != null) for (attempt in 1..5) {
        ensureActive()
        val ms = tcp(target)
        if (ms < 0) break
        idle.add(ms)
    }
    val loaded = mutableListOf<Long>()
    val size = 1024*1024
    var bytes = 0
    var status = -1L
    var duration = 0L
    for (i in 0..1) {
        ensureActive()
        val active = java.util.concurrent.atomic.AtomicBoolean(true)
        val started = System.nanoTime()
        var sampler: Job? = null
        try {
            status = segment(client,routes.first(),bytes,size) {
                if (target != null && loaded.size < 10) sampler = launch(Dispatchers.IO) {
                    while (isActive && active.get()) {
                        val ms = tcp(target)
                        if (!active.get() || ms < 0) break
                        loaded.add(ms)
                        if (loaded.size >= 10) break
                        delay(30)
                    }
                }
            }
        } finally { active.set(false) }
        duration += elapsed(started)
        sampler?.join()
        if (status != 206L) break
        bytes += size
    }

    ensureActive()
    val backup = sample(routes.getOrNull(1))
    listOf(status,bytes.toLong(),duration,backup,medianMs(idle),idle.size.toLong(),medianMs(loaded),loaded.size.toLong())
}
