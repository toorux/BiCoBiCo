package ink.tooru.bicobico.data

import android.content.Context
import android.net.ConnectivityManager
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.IOException
import java.net.*
import java.util.concurrent.TimeUnit

internal enum class BackupDns(val label: String) {
    AUTO("自动"), ALI("阿里"), TENCENT("腾讯"), SYSTEM("仅系统")
}

internal data class NetworkOptions(val enabled: Boolean = true, val ipv4First: Boolean = false,
                                   val backup: BackupDns = BackupDns.AUTO)

internal object NetworkCompatibility {
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("network",Context.MODE_PRIVATE)
    @Volatile var options = NetworkOptions()
        private set
    fun start(context: Context) {
        app = context.applicationContext
        options = NetworkOptions(prefs.getBoolean("enabled",true),prefs.getBoolean("ipv4",false),
            BackupDns.entries.firstOrNull { it.name == prefs.getString("backup",null) } ?: BackupDns.AUTO)
    }
    fun save(value: NetworkOptions) {
        options = value
        prefs.edit().putBoolean("enabled",value.enabled).putBoolean("ipv4",value.ipv4First)
            .putString("backup",value.backup.name).apply()
        recovery.clear()
    }
    val recovery = NetworkRecovery({ options },{
        if (::app.isInitialized) app.getSystemService(ConnectivityManager::class.java)?.activeNetwork else null
    })
}

// Independent dispatcher and bootstrap addresses keep DoH usable during system DNS outages.
internal object PublicResolvers {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(2,TimeUnit.SECONDS).build()
    private fun resolver(host: String, vararg ips: String) = DnsOverHttps.Builder().client(client)
        .url("https://$host/dns-query".toHttpUrl()).bootstrapDnsHosts(ips.map { InetAddress.getByName(it) })
        .post(true).build()
    val ali by lazy { resolver("dns.alidns.com","223.5.5.5","223.6.6.6") }
    val tencent by lazy { DnsOverHttps.Builder().client(client)
        .url("https://doh.pub/dns-query".toHttpUrl()).post(true).build() }
    fun sources(mode: BackupDns): List<Dns> = when (mode) {
        BackupDns.AUTO -> listOf(ali,tencent)
        BackupDns.ALI -> listOf(ali)
        BackupDns.TENCENT -> listOf(tencent)
        BackupDns.SYSTEM -> emptyList()
    }
}

internal fun OkHttpClient.Builder.smartNetwork(recovery: NetworkRecovery = NetworkCompatibility.recovery) =
    dns(recovery).addInterceptor(recovery).addNetworkInterceptor { chain ->
        recovery.connected(chain.call())
        chain.proceed(chain.request())
    }

internal class NetworkRecovery(
    private val settings: () -> NetworkOptions,
    private val network: () -> Any?,
    private val system: Dns = Dns.SYSTEM,
    private val backups: (BackupDns) -> List<Dns> = PublicResolvers::sources
) : Dns, Interceptor {
    private data class Route(val network: Any, val address: InetAddress, val expires: Long)
    private val routes = LinkedHashMap<String,Route>()
    fun clear() = synchronized(routes) { routes.clear() }

    // OkHttp 4 performs lookup and network interceptors synchronously on the call thread.
    private val current = ThreadLocal<Attempt>()
    fun connected(call: Call) {
        current.get()?.takeIf { it.call === call }?.connected = true
    }
    private class Attempt(val call: Call, val host: String, val sources: Iterator<Dns>,
                          val ipv4: Boolean, var candidates: List<InetAddress>) {
        val tried = mutableSetOf<InetAddress>()
        var connected = false
        var lookups = 0
        var selected: InetAddress? = null
        fun next(): InetAddress? {
            while (candidates.isEmpty() && sources.hasNext() && !call.isCanceled()) {
                lookups++
                val answers = try { sources.next().lookup(host) } catch (_: UnknownHostException) { continue }
                val available = answers.distinct().filterNot { it in tried }
                val first = (if (ipv4) available.firstOrNull { it is Inet4Address } else null)
                    ?: available.firstOrNull() ?: continue
                val second = available.firstOrNull { it.javaClass != first.javaClass } ?: available.getOrNull(1)
                candidates = listOfNotNull(first,second)
            }
            return candidates.firstOrNull()?.also { candidates = candidates.drop(1) }
        }
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val a = current.get()
        if (a == null || a.host != hostname || a.connected) return system.lookup(hostname)
        val ip = a.selected ?: a.next() ?: throw UnknownHostException(hostname)
        a.selected = ip
        a.tried.add(ip)
        return listOf(ip)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val host = req.url.host
        val options = settings()
        if (!options.enabled || listOf("bilibili.com","biliapi.net","biliapi.com","bilivideo.com",
                "bilivideo.cn","hdslb.com","biligame.com","szbdyd.com","akamaized.net").none { host == it || host.endsWith(".$it") })
            return chain.proceed(req)
        val net = network()
        val cached = synchronized(routes) { routes[host]?.takeIf {
            it.network == net && it.expires > System.nanoTime()
        } }
        val sources = sequence {
            yield(system)
            if (options.backup != BackupDns.SYSTEM) yieldAll(backups(options.backup))
        }
        val a = Attempt(chain.call(),host,sources.iterator(),
            options.ipv4First,listOfNotNull(cached?.address))
        val previous = current.get()
        current.set(a)
        try {
            val readOnly = req.method == "GET" || req.method == "HEAD"
            val timed = if (!readOnly) chain else chain.withConnectTimeout(
                minOf(2500,chain.connectTimeoutMillis().takeIf { it > 0 } ?: 2500),TimeUnit.MILLISECONDS)
            while (true) {
                try {
                    val result = timed.proceed(req)
                    val ip = a.selected
                    if (net != null && ip != null && (a.tried.size > 1 || a.lookups > 1) &&
                        result.isSuccessful && req.url.isHttps && result.request.url.host == host) {
                        synchronized(routes) {
                            if (routes.size >= 128) routes.remove(routes.keys.first())
                            routes[host] = Route(net,ip,System.nanoTime()+TimeUnit.MINUTES.toNanos(2))
                        }
                    }
                    return result
                } catch (e: IOException) {
                    if (a.connected || a.selected == null || a.call.isCanceled() ||
                        (e !is ConnectException && e !is SocketTimeoutException && e !is NoRouteToHostException)) throw e
                    if (cached != null) synchronized(routes) { routes.remove(host,cached) }
                    if (!readOnly) throw e
                    a.selected = a.next() ?: throw e
                }
            }
        } finally {
            current.set(previous)
        }
    }
}
