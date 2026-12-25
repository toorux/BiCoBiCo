package ink.tooru.bicobico.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// A login-session visitor, never populated from WebRequests, Nav or a saved account.
internal class LoginGuest(http: OkHttpClient, private val now: () -> Long) : Interceptor {
    private val bootstrap = http.newBuilder().cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false).followSslRedirects(false).singleAttempt().callTimeout(3,TimeUnit.SECONDS).build()
    private val lock = Mutex()
    private val jar = mutableListOf<Cookie>()
    private val names = setOf("buvid3","buvid4","b_nut","_uuid","buvid_fp","b_lsid")
    private var initialized = false

    suspend fun prepare() = lock.withLock {
        if (initialized) return@withLock
        val request = Request.Builder().url("https://api.bilibili.com/x/frontend/finger/spi")
            .header("Referer","https://www.bilibili.com/").build()
        try {
            initialized = bootstrap.newCall(request).consume { response ->
                if (!response.isSuccessful) return@consume false
                val root = JSONObject(response.peekBody(65536).string())
                if (root.optInt("code",-1) != 0) return@consume false
                val fields = webClientCookies(root.getJSONObject("data"))
                if (fields.isEmpty()) return@consume false
                synchronized(jar) {
                    for (field in fields.split("; ") + "b_nut=${now()/1000}") {
                        jar.add(rootCookie(field.substringBefore('='),field.substringAfter('=')))
                    }
                }
                true
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Optional visitor context. Never retry a login to obtain it. */ }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        require(url.isHttps && url.port == 443 && url.host == "passport.bilibili.com")
        val value = synchronized(jar) {
            jar.removeAll { it.expiresAt <= now() }
            jar.filter { it.matches(url) }.sortedByDescending { it.path.length }
                .joinToString("; ") { it.name + "=" + it.value }
        }
        val response = chain.proceed(if (value.isEmpty()) request else
            request.newBuilder().header("Cookie",value).build())
        synchronized(jar) {
            for (c in Cookie.parseAll(url,response.headers)) {
                if (c.name !in names || c.domain !in setOf(url.host,"bilibili.com")) continue
                jar.removeAll { it.name == c.name && it.path == c.path && it.domain == c.domain }
                if (c.expiresAt > now() && c.value.isNotBlank()) jar.add(c)
            }
        }
        return response
    }
}
