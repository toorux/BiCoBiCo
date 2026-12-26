package ink.tooru.bicobico.data

import ink.tooru.bicobico.platform.ProbeResult
import ink.tooru.bicobico.player.playbackClient
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.io.IOException
import java.net.*
import kotlin.concurrent.thread
import okhttp3.*
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test

class NetworkRecoveryTest {
    private val local = InetAddress.getByName("127.0.0.1")
    private val bad = InetAddress.getByName("127.0.0.2")
    private var queries = 0
    private fun dns(vararg ips: InetAddress) = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (ips.isEmpty()) throw UnknownHostException(hostname)
            return ips.toList()
        }
    }

    private fun request(system: Dns, post: Boolean = false, options: NetworkOptions = NetworkOptions(),
                        status: Int = 200): Int {
        val recovery = NetworkRecovery({ options },{ 1 },system) {
            listOf(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    queries++
                    return listOf(local)
                }
            })
        }
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).singleAttempt().smartNetwork(recovery).build()
        return ServerSocket(0,1,local).use { server ->
            thread(isDaemon = true) {
                try {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        while (!reader.readLine().isNullOrEmpty()) Unit
                        socket.getOutputStream().write("HTTP/1.1 $status Test\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                } catch (_: SocketException) { /* no connection expected for a blocked retry */ }
            }
            val req = Request.Builder().url("http://api.bilibili.com:${server.localPort}/")
            if (post) req.post("".toRequestBody())
            try { client.newCall(req.build()).execute().use { it.code } } catch (_: IOException) { -1 }
        }
    }

    @Test fun alternateSystemAddressBeforePublicDns() {
        assertEquals(200,request(dns(bad,local)))
        assertEquals(0,queries)
    }
    @Test fun mediaFallbackPreservesSignedRangeAndPlaybackTimeouts() {
        val recovery = NetworkRecovery({ NetworkOptions() },{ 1 },dns(bad)) { listOf(dns(local)) }
        val client = playbackClient(true,recovery).newBuilder().proxy(Proxy.NO_PROXY).build()
        assertEquals(3500,client.readTimeoutMillis)
        assertEquals(8000,playbackClient(false,recovery).readTimeoutMillis)
        assertEquals(0,client.callTimeoutMillis)
        assertFalse(client.retryOnConnectionFailure)
        assertFalse(client.followSslRedirects)
        val headers = CompletableFuture<List<String>>()
        ServerSocket(0,1,local).use { server ->
            thread(isDaemon = true) {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    headers.complete(generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList())
                    socket.getOutputStream().write(("HTTP/1.1 206 Partial Content\r\nContent-Length: 3\r\n" +
                        "Content-Range: bytes 12-14/20\r\nConnection: close\r\n\r\nabc").toByteArray())
                }
            }
            val request = Request.Builder().url("http://upos-sz-mirrorcos.bilivideo.com:${server.localPort}/track.m4s?sign=a%2Fb")
                .header("Range","bytes=12-14").header("Referer","https://www.bilibili.com/").build()
            client.newCall(request).execute().use {
                assertEquals(206,it.code)
                assertEquals("abc",it.body!!.string())
            }
            val lines = headers.get(2,TimeUnit.SECONDS)
            assertEquals("GET /track.m4s?sign=a%2Fb HTTP/1.1",lines.first())
            assertTrue("Range: bytes=12-14" in lines)
            assertTrue("Referer: https://www.bilibili.com/" in lines)
            assertTrue("Host: upos-sz-mirrorcos.bilivideo.com:${server.localPort}" in lines)
            assertFalse(lines.any { it.startsWith("Cookie:",ignoreCase = true) })
        }
    }
    @Test fun publicFallbackAfterDnsOrConnectFailure() {
        assertEquals(200,request(dns()))
        assertEquals(200,request(dns(bad)))
        assertEquals(2,queries)
    }
    @Test fun noReplayOnWritesOrHttpErrors() {
        assertEquals(-1,request(dns(bad),post = true))
        assertEquals(429,request(dns(local),status = 429))
        assertEquals(-1,request(dns(),options = NetworkOptions(enabled = false)))
        assertEquals(0,queries)
    }
    @Test fun probeRequiresBusinessSuccessAndReadsOldRows() {
        val old = MutableList(75) { -1L }
        old[1] = 0
        old[10] = -2
        val parsed = DiagnosticRow.parse("1 PROBE "+old.joinToString(" "))!!
        assertEquals(81,parsed.values.size)
        assertFalse(ProbeResult(parsed).details.any { it.first.contains("DNS · HTTPS") })
        fun report(code: Long) = ProbeResult(parsed.copy(values = old + listOf(200L,code,80L,-2L,-1L,-1L)))
        assertTrue(report(0).advice.contains("阿里"))
        assertFalse(report(-412).advice.contains("阿里"))
    }
}
