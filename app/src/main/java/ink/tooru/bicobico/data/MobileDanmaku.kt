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
internal const val MAX_GRPC_BYTES = 16L * 1024 * 1024

// Unary DmSegMobileReq: oid (2), type (3), segment_index (4).
internal fun mobileSegmentRequest(cid: Long, segment: Long): ByteArray = grpcFrame(segmentPayload(cid,segment))

private fun grpcFrame(payload: ByteArray) = Buffer().writeByte(0).writeInt(payload.size).write(payload).readByteArray()

private fun segmentPayload(cid: Long, segment: Long): ByteArray {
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
    return message.readByteArray()
}

internal fun decodeMobileSegment(frame: Buffer, encoding: String?) = mobileReply(frame,encoding).rows

internal fun mobileReply(frame: Buffer, encoding: String?): Segment =
    segmentReply(grpcPayload(frame,encoding))

internal fun grpcPayload(frame: Buffer, encoding: String?): ByteArray {
    require(frame.size >= 5)
    val compressed = frame.readByte().toInt()
    require(frame.readInt().toLong() == frame.size && frame.size <= MAX_GRPC_BYTES)
    val bytes = when (compressed) {
        0 -> frame.readByteArray()
        1 -> {
            require(encoding.equals("gzip",ignoreCase = true))
            GzipSource(frame).buffer().use {
                require(!it.request(MAX_GRPC_BYTES + 1))
                it.readByteArray()
            }
        }
        else -> error("Invalid gRPC compression flag")
    }
    return bytes
}

private val dmClient = Bili.client.newBuilder().followRedirects(false).followSslRedirects(false)
    .callTimeout(8,java.util.concurrent.TimeUnit.SECONDS).build()

private val mobileDmClient = dmClient.newBuilder().mobileTransport().build()

// Report the actual locale independently of the configured mobile client.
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

internal fun grpcBody(plain: ByteArray): ByteArray {
    if (plain.size - 5 <= 64) return plain
    val compressed = Buffer()
    okio.GzipSink(compressed).buffer().use { it.write(plain,5,plain.size-5) }
    return Buffer().apply {
        writeByte(1).writeInt(compressed.size.toInt())
        writeAll(compressed)
    }.readByteArray()
}

internal fun mobileRequest(cid: Long, part: Long, info: DeviceInfo? = null, app: String? = null,
                           token: MobileToken? = null, buvid: String? = null, channel: String? = null,
                           appId: Int? = null): Request {
    return grpcRequest(DM_URL,segmentPayload(cid,part),
        info,app,token,buvid,channel,appId)
}

internal fun grpcRequest(url: String, payload: ByteArray, info: DeviceInfo?, app: String?,
                         token: MobileToken?, buvid: String?, channel: String?, appId: Int?): Request {
    val body = grpcBody(grpcFrame(payload))
    val client = app ?: if (token == null) ANDROID_PHONE else null
    val userAgent = if (client == "android_hd") HD_AGENT else info?.let { "BiCoBiCo/${it.version} (Android ${it.os}) grpc-okhttp" }
        ?: "BiCoBiCo/Android grpc-okhttp"
    return Request.Builder().url(url)
        .apply {
            require(info != null || token == null)
            if (client == "android_hd") header("bili-http-engine","cronet")
            if (info != null) deviceHeaders(info,client,token,buvid,channel,appId)
            if (body[0].toInt() == 1) header("grpc-encoding","gzip")
        }
        .header("User-Agent",userAgent)
        .header("te","trailers").header("grpc-accept-encoding","gzip,identity")
        .header("gzip-accept-encoding","gzip,identity")
        .header("grpc-timeout","8S").header("x-bili-locale-bin",localeMetadata())
        .header("x-bili-gaia-vtoken","").header("x-bili-aurora-zone","")
        .header("x-bili-exps-bin","")
        .post(oneShot(body.toRequestBody("application/grpc".toMediaType())))
        .build().protectMobile()
}

// google.rpc.Status.details contains Any messages wrapping Bilibili's business status.
// Keep the business reason separate from the outer transport status and numeric diagnostics.
private data class RpcStatus(val code: Int, val reason: String)
private fun rpcStatus(data: Wire, nested: Boolean): RpcStatus {
    var code = 0
    var reason = ""
    while (data.offset < data.limit) {
        when (val field = data.number().toInt()) {
            8 -> code = data.number().toInt()
            18 -> reason = data.message().text()
            26 -> {
                val any = data.message()
                if (nested) while (any.offset < any.limit) {
                    when (val tag = any.number().toInt()) {
                        18 -> rpcStatus(any.message(),false).takeIf { it.code != 0 }?.let { return it }
                        else -> any.skip(tag)
                    }
                }
            }
            else -> data.skip(field)
        }
    }
    return RpcStatus(code,reason)
}

internal fun checkGrpc(headers: Headers, trailers: Headers, service: String = "弹幕") {
    val details = trailers["grpc-status-details-bin"] ?: headers["grpc-status-details-bin"]
    val codes = headers.values("grpc-status") + trailers.values("grpc-status")
    if (details != null) {
        val detail = runCatching {
            rpcStatus(Wire(requireNotNull(details.decodeBase64()).toByteArray()),true)
        }.getOrNull()
        val code = detail?.code ?: -1
        if (code != 0 || codes.any { it != "0" }) {
            val reason = detail?.reason.orEmpty().trim().filterNot { it.isISOControl() }.take(120)
            val suffix = if (service == "私信" && reason.isNotBlank() && reason != "0") " · $reason" else ""
            throw ServiceError("${service}请求被拒绝（$code）$suffix",code)
        }
    }
    val status = codes.firstOrNull { it != "0" }
    if (status != null) {
        if (status in setOf("4","14") && codes.all { it == status }) throw IOException()
        throw ServiceError("${service}服务拒绝请求（gRPC ${status.toIntOrNull() ?: -1}）",status.toIntOrNull() ?: -1)
    }
    if (codes.isEmpty()) throw IOException("Missing gRPC status")
}

internal suspend fun WebRequests.segment(clip: Clip, part: Long, web: Boolean): Segment =
    loadSegment(clip,part,web,if (web) dmClient else mobileDmClient).also {
        android.util.Log.i("BiCoBiCo","Danmaku web=$web part=$part state=${it.state} raw=${it.raw} rows=${it.rows.size}")
    }

internal suspend fun WebRequests.loadSegment(clip: Clip, part: Long, web: Boolean, client: OkHttpClient,
                                             readTrailers: (Response) -> Headers = Response::trailers): Segment {
    checkSession()
    val config = if (web) null else dmConfig
    val app = config?.mobiApp
    val token = if (web || dmApp == null) null else lease?.acquire()?.takeIf { app == dmApp }
    checkSession()
    val sent = auth
    val request = if (web) segmentRequest(clip,part) else
        mobileRequest(clip.cid,part,deviceInfo,app,token,config?.buvid,config?.channel,config?.appId)
    dmLimits.check(request.url)
    var received: Response? = null
    return try {
        client.newCall(request).consume { response ->
            checkSession()
            val after = response.header("Retry-After")
            if (!response.isSuccessful) {
                dmLimits.record(request.url,response.code,after)
                throw ServiceError("弹幕请求失败（HTTP ${response.code}）",response.code)
            }
            if (after != null) dmLimits.record(request.url,0,after)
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
            require(!source.request(MAX_GRPC_BYTES + 6))
            val frame = Buffer().apply { writeAll(source) }
            if (!web) {
                val trailers = readTrailers(response)
                val wait = trailers["Retry-After"]
                if (wait != null) dmLimits.record(request.url,0,wait)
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
                received = response
                require(frame.size <= MAX_GRPC_BYTES)
                segmentReply(frame.readByteArray()).copy(web = true)
            }
        }
    } catch (e: ServiceError) {
        if (token != null && e.status in setOf(-101,16,401)) lease?.reject(token)
        throw e
    }.also {
        received?.let { response -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { acceptCookies(response,sent) } }
        checkSession()
    }
}
