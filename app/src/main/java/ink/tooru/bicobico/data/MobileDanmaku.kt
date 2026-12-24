package ink.tooru.bicobico.data

import okio.ByteString.Companion.decodeBase64
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.GzipSource
import okio.buffer
import java.io.IOException

private const val DM_URL = "https://app.bilibili.com/bilibili.community.service.dm.v1.DM/DmSegMobile"
private const val MAX_DM_BYTES = 16L * 1024 * 1024

// Unary DmSegMobileReq: oid (2), type (3), segment_index (4).
internal fun mobileSegmentRequest(cid: Long, segment: Long): ByteArray {
    require(cid > 0 && segment > 0)
    fun Buffer.varint(value: Long) {
        var n = value
        while (n >= 128) {
            writeByte(n.toInt() or 128)
            n = n ushr 7
        }
        writeByte(n.toInt())
    }
    val message = Buffer().apply {
        writeByte(16).varint(cid)
        writeByte(24).writeByte(1)
        writeByte(32).varint(segment)
    }
    return Buffer().apply {
        writeByte(0).writeInt(message.size.toInt())
        writeAll(message)
    }.readByteArray()
}

internal fun decodeMobileSegment(frame: Buffer, encoding: String?) = mobileReply(frame,encoding).rows

internal fun mobileReply(frame: Buffer, encoding: String?): Segment {
    require(frame.size >= 5)
    val compressed = frame.readByte().toInt()
    require(frame.readInt().toLong() == frame.size && frame.size <= MAX_DM_BYTES)
    val bytes = when (compressed) {
        0 -> frame.readByteArray()
        1 -> {
            require(encoding.equals("gzip",ignoreCase = true))
            GzipSource(frame).buffer().use {
                require(!it.request(MAX_DM_BYTES + 1))
                it.readByteArray()
            }
        }
        else -> error("Invalid gRPC compression flag")
    }
    return segmentReply(bytes)
}

private val dmClient = Bili.client.newBuilder().followRedirects(false).followSslRedirects(false)
    .callTimeout(8,java.util.concurrent.TimeUnit.SECONDS).build()

// Only metadata the client actually has. No Android HD identity or invented device id.
private fun localeMetadata(): String {
    val locale = java.util.Locale.getDefault()
    fun Buffer.field(tag: Int, bytes: ByteArray) {
        if (bytes.size in 1..127) writeByte(tag).writeByte(bytes.size).write(bytes)
    }
    val ids = Buffer().apply {
        field(10,locale.language.encodeToByteArray())
        field(18,locale.script.encodeToByteArray())
        field(26,locale.country.encodeToByteArray())
    }.readByteArray()
    return Buffer().apply {
        field(10,ids)
        field(18,ids)
        field(34,java.util.TimeZone.getDefault().id.encodeToByteArray())
    }.readByteString().base64()
}

internal fun mobileRequest(cid: Long, part: Long) = Request.Builder().url(DM_URL)
    .header("User-Agent","BiCoBiCo/Android grpc-okhttp")
    .header("te","trailers").header("grpc-accept-encoding","gzip,identity")
    .header("grpc-timeout","8S").header("x-bili-locale-bin",localeMetadata())
    .post(oneShot(mobileSegmentRequest(cid,part).toRequestBody("application/grpc".toMediaType())))
    .build()

// google.rpc.Status.details contains Any messages wrapping Bilibili's business status.
// Only expose numeric codes. Unknown details must never enable a fallback.
private fun statusCode(data: Wire, nested: Boolean): Int {
    var code = 0
    while (data.offset < data.limit) {
        when (val field = data.number().toInt()) {
            8 -> code = data.number().toInt()
            26 -> {
                val any = data.message()
                if (nested) while (any.offset < any.limit) {
                    when (val tag = any.number().toInt()) {
                        18 -> statusCode(any.message(),false).takeIf { it != 0 }?.let { return it }
                        else -> any.skip(tag)
                    }
                }
            }
            else -> data.skip(field)
        }
    }
    return code
}

internal fun checkGrpc(headers: Headers, trailers: Headers) {
    val details = trailers["grpc-status-details-bin"] ?: headers["grpc-status-details-bin"]
    val codes = headers.values("grpc-status") + trailers.values("grpc-status")
    if (details != null) {
        val code = runCatching {
            statusCode(Wire(requireNotNull(details.decodeBase64()).toByteArray()),true)
        }.getOrNull()
        if (code != 0 || codes.any { it != "0" })
            throw ServiceError("弹幕请求被拒绝（${code ?: -1}）",code ?: -1)
    }
    val status = codes.firstOrNull { it != "0" }
    if (status != null) {
        if (status in setOf("4","14") && codes.all { it == status }) throw IOException()
        throw ServiceError("弹幕服务拒绝请求（gRPC ${status.toIntOrNull() ?: -1}）",status.toIntOrNull() ?: -1)
    }
    if (codes.isEmpty()) throw IOException("Missing gRPC status")
}

internal suspend fun WebRequests.segment(clip: Clip, part: Long, web: Boolean): Segment {
    checkSession()
    val request = if (web) segmentRequest(clip,part) else mobileRequest(clip.cid,part)
    dmLimits.check(request.url)
    return dmClient.newCall(request).consume { response ->
        checkSession()
        val after = response.header("Retry-After")
        if (!response.isSuccessful || after != null) {
            dmLimits.record(request.url,response.code,after)
            if (after == null && response.code in setOf(502,503,504)) throw IOException()
            throw ServiceError("弹幕请求失败（HTTP ${response.code}）",response.code)
        }
        fun status(trailers: Headers) {
            try { checkGrpc(response.headers,trailers) }
            catch (e: ServiceError) {
                dmLimits.record(request.url,if (e.status == 8) 429 else e.status,null)
                throw e
            }
        }
        // A truncated error body must not hide a denial already present in the headers.
        if (!web && (response.header("grpc-status-details-bin") != null ||
                response.headers.values("grpc-status").any { it !in setOf("0","4","14") }))
            status(Headers.Builder().build())
        val source = requireNotNull(response.body).source()
        require(!source.request(MAX_DM_BYTES + 6))
        val frame = Buffer().apply { writeAll(source) }
        if (!web) {
            val trailers = response.trailers()
            val wait = trailers["Retry-After"]
            if (wait != null) dmLimits.record(request.url,429,wait)
            status(trailers)
            require(response.header("Content-Type").orEmpty().startsWith("application/grpc",true))
            mobileReply(frame,response.header("grpc-encoding"))
        } else {
            if (response.header("Content-Type").orEmpty().contains("json",true) ||
                frame.size > 0 && frame[0].toInt() == 123) {
                val code = runCatching { org.json.JSONObject(frame.readUtf8()).optInt("code",-1) }.getOrDefault(-1)
                dmLimits.record(request.url,code,after)
                throw ServiceError("网页弹幕请求失败（$code）",code)
            }
            require(frame.size <= MAX_DM_BYTES)
            segmentReply(frame.readByteArray()).copy(web = true)
        }
    }.also {
        checkSession()
        android.util.Log.i("BiCoBiCo","Danmaku web=$web part=$part state=${it.state} raw=${it.raw} rows=${it.rows.size}")
    }
}
