package ink.tooru.bicobico.data

import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import javax.net.ssl.SSLException

// A waiter leaving must not cancel a read which is still visible in another panel.
internal class Flights<K,V> {
    private class Entry<V>(val result: Deferred<V>, var users: Int = 0)
    private val active = mutableMapOf<K,Entry<V>>()

    suspend fun run(key: K, block: suspend () -> V): V {
        currentCoroutineContext().ensureActive()
        val entry = synchronized(active) {
            active.getOrPut(key) {
                Entry(CoroutineScope(Dispatchers.IO).async(start = CoroutineStart.LAZY) { block() })
            }.also { it.users++ }
        }
        return try { entry.result.await() } finally {
            synchronized(active) {
                if (--entry.users == 0) {
                    active.remove(key)
                    entry.result.cancel()
                }
            }
        }
    }
}

internal fun IOException.transient() = this !is SSLException && this !is java.net.ProtocolException

internal suspend fun <T> Call.consume(parse: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWith(Result.failure(e))
            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching { response.use(parse) })
            }
        })
    }

// OkHttp can replay a 503 with Retry-After: 0 even when connection recovery is disabled.
internal fun OkHttpClient.Builder.singleAttempt() = retryOnConnectionFailure(false)
    .addNetworkInterceptor { chain ->
        val response = chain.proceed(chain.request())
        if (response.code == 503 && response.header("Retry-After") == "0")
            response.newBuilder().header("Retry-After","1").build() else response
    }

private class Packet(val response: Response, val bytes: ByteArray) {
    fun copy() = response.newBuilder().body(bytes.toResponseBody(response.body?.contentType())).build()
}

internal enum class WirePhase { CONNECT, SEND, RECEIVE, UNKNOWN }
internal class WireFailure(val phase: WirePhase, cause: IOException) :
    ServiceError("操作结果未知，请先确认状态再重试",cause = cause)

// Application interceptors can fail without emitting OkHttp events. Treat that as ambiguous.
internal class WireProgress {
    @Volatile var phase = WirePhase.UNKNOWN
        private set

    // A later route failure must never make an earlier write safe to replay.
    @Synchronized private fun advance(next: WirePhase) {
        if (phase == WirePhase.UNKNOWN || next != WirePhase.CONNECT) phase = next
    }

    // OkHttp 4 has a single listener per Call. Preserve the caller's complete event stream.
    fun listen(original: EventListener) = object : EventListener() {
        override fun callStart(call: Call) =
            original.callStart(call)
        override fun proxySelectStart(call: Call, url: HttpUrl) =
            original.proxySelectStart(call,url)
        override fun proxySelectEnd(call: Call, url: HttpUrl, proxies: List<Proxy>) =
            original.proxySelectEnd(call,url,proxies)
        override fun dnsStart(call: Call, domainName: String) {
            advance(WirePhase.CONNECT)
            original.dnsStart(call,domainName)
        }
        override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) =
            original.dnsEnd(call,domainName,inetAddressList)
        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            advance(WirePhase.CONNECT)
            original.connectStart(call,inetSocketAddress,proxy)
        }
        override fun secureConnectStart(call: Call) =
            original.secureConnectStart(call)
        override fun secureConnectEnd(call: Call, handshake: Handshake?) =
            original.secureConnectEnd(call,handshake)
        override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) =
            original.connectEnd(call,inetSocketAddress,proxy,protocol)
        override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?, ioe: IOException) =
            original.connectFailed(call,inetSocketAddress,proxy,protocol,ioe)
        override fun connectionAcquired(call: Call, connection: Connection) =
            original.connectionAcquired(call,connection)
        override fun connectionReleased(call: Call, connection: Connection) =
            original.connectionReleased(call,connection)
        override fun requestHeadersStart(call: Call) {
            advance(WirePhase.SEND)
            original.requestHeadersStart(call)
        }
        override fun requestHeadersEnd(call: Call, request: Request) =
            original.requestHeadersEnd(call,request)
        override fun requestBodyStart(call: Call) =
            original.requestBodyStart(call)
        override fun requestBodyEnd(call: Call, byteCount: Long) {
            advance(WirePhase.RECEIVE)
            original.requestBodyEnd(call,byteCount)
        }
        override fun requestFailed(call: Call, ioe: IOException) =
            original.requestFailed(call,ioe)
        override fun responseHeadersStart(call: Call) {
            advance(WirePhase.RECEIVE)
            original.responseHeadersStart(call)
        }
        override fun responseHeadersEnd(call: Call, response: Response) =
            original.responseHeadersEnd(call,response)
        override fun responseBodyStart(call: Call) =
            original.responseBodyStart(call)
        override fun responseBodyEnd(call: Call, byteCount: Long) =
            original.responseBodyEnd(call,byteCount)
        override fun responseFailed(call: Call, ioe: IOException) =
            original.responseFailed(call,ioe)
        override fun callEnd(call: Call) =
            original.callEnd(call)
        override fun callFailed(call: Call, ioe: IOException) =
            original.callFailed(call,ioe)
        override fun canceled(call: Call) =
            original.canceled(call)
        override fun satisfactionFailure(call: Call, response: Response) =
            original.satisfactionFailure(call,response)
        override fun cacheHit(call: Call, response: Response) =
            original.cacheHit(call,response)
        override fun cacheMiss(call: Call) =
            original.cacheMiss(call)
        override fun cacheConditionalHit(call: Call, cachedResponse: Response) =
            original.cacheConditionalHit(call,cachedResponse)
    }
}

// One budget per logical read, including a disconnect while reading the body.
// No cookies, signed queries or response bodies survive the last waiter.
internal class ApiCalls {
    private class Key(val owner: Any, val url: HttpUrl, val headers: Headers) {
        override fun equals(other: Any?) = other is Key && owner === other.owner &&
            url == other.url && headers == other.headers
        override fun hashCode() = 31 * url.hashCode() + headers.hashCode()
    }
    private val reads = Flights<Key,Packet>()
    private val pending = mutableSetOf<Pair<Key,Map<String,String>?>>()

    suspend fun execute(client: OkHttpClient, request: Request, owner: Any = client,
                    retry: Boolean = true, fields: Map<String,String>? = null,
                    trackWire: Boolean = false, check: () -> Unit = {}): Response {
        val write = request.method != "GET"
        suspend fun attempt(progress: WireProgress? = null): Packet {
            check()
            val outgoing = if (progress == null) request else request.newBuilder()
                .tag(WireProgress::class.java,progress).build()
            return client.newCall(outgoing).consume { response ->
                val body = requireNotNull(response.body)
                if (response.isSuccessful && body.source().request(16L * 1024 * 1024 + 1))
                    throw ServiceError("响应过大")
                Packet(response,if (response.isSuccessful) body.bytes() else byteArrayOf())
            }
        }
        if (write || request.url.host == "passport.bilibili.com") {
            // Never share a write result with a second action, or re-send an ambiguous write.
            val key = Key(owner,request.url,request.headers) to fields?.toMap()
            if (!synchronized(pending) { pending.add(key) }) throw ServiceError("相同操作正在处理，请稍候")
            val progress = if (trackWire) WireProgress() else null
            try { return attempt(progress).copy() }
            catch (e: IOException) {
                val phase = progress?.phase ?: WirePhase.UNKNOWN
                throw WireFailure(phase,e)
            } finally { synchronized(pending) { pending.remove(key) } }
        }
        return reads.run(Key(owner,request.url,request.headers)) {
            val first = try { attempt() } catch (e: IOException) {
                if (!retry || !e.transient()) throw e
                null
            }
            if (first != null && (!retry || first.response.code !in setOf(502,503,504) ||
                    first.response.header("Retry-After") != null)) return@run first
            delay(kotlin.random.Random.nextLong(280,480))
            attempt()
        }.copy()
    }
}

// Streaming assets are decoded by Coil/MediaPlayer. Never replay a partially consumed stream.
internal object AssetRetry : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method != "GET") return chain.proceed(request)
        val first = try { chain.proceed(request) } catch (e: IOException) {
            if (!e.transient() || chain.call().isCanceled()) throw e
            null
        }
        if (first != null) {
            if (first.code !in setOf(502,503,504) || first.header("Retry-After") != null) return first
            first.close()
        }
        try { Thread.sleep(kotlin.random.Random.nextLong(250,450)) }
        catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw IOException() }
        if (chain.call().isCanceled()) throw IOException()
        return chain.proceed(request)
    }
}
