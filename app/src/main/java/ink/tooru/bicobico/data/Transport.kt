package ink.tooru.bicobico.data

import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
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
internal class WireProgress : EventListener() {
    @Volatile var phase = WirePhase.UNKNOWN
    override fun dnsStart(call: Call, domainName: String) { phase = WirePhase.CONNECT }
    override fun connectStart(call: Call, inetSocketAddress: java.net.InetSocketAddress, proxy: java.net.Proxy) {
        phase = WirePhase.CONNECT
    }
    override fun requestHeadersStart(call: Call) { phase = WirePhase.SEND }
    override fun requestBodyEnd(call: Call, byteCount: Long) { phase = WirePhase.RECEIVE }
    override fun responseHeadersStart(call: Call) { phase = WirePhase.RECEIVE }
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
                    retry: Boolean = true, fields: Map<String,String>? = null, check: () -> Unit = {}): Response {
        val write = request.method != "GET"
        suspend fun attempt(): Packet {
            check()
            return client.newCall(request).consume { response ->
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
            try { return attempt().copy() }
            catch (e: IOException) {
                val phase = request.tag(WireProgress::class.java)?.phase ?: WirePhase.UNKNOWN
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
