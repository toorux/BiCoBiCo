package ink.tooru.bicobico.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.GzipSource
import okio.buffer
import okio.source
import org.brotli.dec.BrotliInputStream

internal const val HISTORY_DELETE = "/x/v2/history/delete"

// The device shelf stores playback IDs, not Bilibili's deletion key. Recover the
// original business/kid from the current account, including beyond the first page.
internal suspend fun Account.findHistoryEntry(target: Clip, expectedRevision: Int): Entry =
    withTimeoutOrNull(12_000L) {
        var cursor: String? = null
        val seen = mutableSetOf<String?>()
        while (seen.add(cursor)) {
            if (revision != expectedRevision) throw CancellationException()
            val page = library(Destination(Shelf.HISTORY),cursor)
            page.entries.firstOrNull { it.clip?.sameHistoryRecord(target) == true }?.let {
                return@withTimeoutOrNull it
            }
            cursor = page.next ?: break
        }
        throw ServiceError("未在 B 站找到对应记录，本机进度已保留。请刷新观看历史后重试。")
    } ?: throw ServiceError("查询 B 站观看历史超时，本机进度已保留。请稍后重试。")

// PiliPlus UserHttp.delHistory uses the history account's Web cookies and LoginAccount.headers.
// Keep the identity out of queued requests and off other endpoints, including mobile requests.
internal fun OkHttpClient.historyDeleteClient(mid: Long, cookie: String) = newBuilder().apply {
    followRedirects(false)
    followSslRedirects(false)
    interceptors().add(0,Interceptor { chain ->
        val request = chain.request()
        require(request.method == "POST" && request.url.toString() == "https://api.bilibili.com$HISTORY_DELETE")
        val outgoing = request.newBuilder().removeHeader("Accept")
            .baseHeaders(BASE_CLIENT,"https://www.bilibili.com")
            .header("Accept-Encoding","br,gzip")
            .header("Cookie",cookie)
            .apply { accountIdentity(mid) }.build()
        val response = chain.proceed(outgoing)
        val body = response.body ?: return@Interceptor response
        // Explicit Accept-Encoding disables OkHttp's transparent gzip handling.
        // Stream decompressed bytes through the normal API response size limit.
        val decoded = when (response.header("Content-Encoding")?.lowercase()) {
            "br" -> BrotliInputStream(body.byteStream()).source()
            "gzip" -> GzipSource(body.source())
            else -> return@Interceptor response
        }
        response.newBuilder().removeHeader("Content-Encoding").removeHeader("Content-Length")
            .body(decoded.buffer().asResponseBody(body.contentType())).build()
    })
}.build()
