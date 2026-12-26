package ink.tooru.bicobico.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.InflaterInputStream
import org.brotli.dec.BrotliInputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject

internal const val LIVE_CHAT_INFO = "/xlive/web-room/v1/index/getDanmuInfo"
private const val MAX_PACKET = 2 * 1024 * 1024
private val socketClient = OkHttpClient.Builder().singleAttempt().smartNetwork().followRedirects(false).followSslRedirects(false)
    .build()

internal fun historicalChat(row: JSONObject): Comment? {
    val text = row.str("text").takeIf { it.isNotBlank() } ?: return null
    val user = row.optJSONObject("user")
    val base = user?.optJSONObject("base")
    val name = base?.str("name").orEmpty().ifBlank { row.str("nickname") }
    val mid = user?.optLong("uid") ?: row.optLong("uid")
    val key = row.str("id_str").ifBlank { "${row.str("timeline")}:$mid:$name:$text" }
    val sticker = row.optJSONObject("emoticon")?.str("url").orEmpty().secureUrl()
    return Comment(name,text,mid = mid,avatar = base?.str("face").orEmpty().secureUrl(),chatKey = key,
        ink = bulletInk(row.opt("color"),row.opt("colorful")),
        liveStickerUrl = sticker, emotes = liveEmotes(text,sticker,row) + messageEmotes(row))
}

// The video overlay still needs the full-message mapping for standalone stickers.
private fun liveEmotes(text: String, sticker: String, extra: JSONObject?) = buildMap {
    val icons = extra?.optJSONObject("emots")
    icons?.keys()?.forEach { key ->
        val url = icons.optJSONObject(key)?.str("url").orEmpty().secureUrl()
        if (key.isNotBlank() && url.isNotBlank() && key in text) put(key,url)
    }
    if (sticker.isNotEmpty()) put(text,sticker)
}

internal fun liveMessage(json: JSONObject): Comment? {
    if (json.str("cmd").substringBefore(':') != "DANMU_MSG") return null
    val info = json.optJSONArray("info") ?: return null
    val meta = info.optJSONArray(0)
    val sender = info.optJSONArray(2)
    val details = meta?.optJSONObject(15)
    val user = details?.optJSONObject("user")
    val base = user?.optJSONObject("base")
    val name = base?.str("name").orEmpty().ifBlank { sender?.optString(1).orEmpty() }
    val mid = user?.optLong("uid") ?: sender?.optLong(0) ?: 0L
    val text = info.optString(1).takeIf { it.isNotBlank() } ?: return null
    val extra = details?.str("extra")?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
    val id = extra?.str("id_str").orEmpty().ifBlank { "${meta?.optLong(4)}:$mid:$name:$text" }
    val sticker = meta?.optJSONObject(13)?.str("url").orEmpty().secureUrl()
    return Comment(name,text,mid = mid,avatar = base?.str("face").orEmpty().secureUrl(),chatKey = id,
        liveStickerUrl = sticker, emotes = liveEmotes(text,sticker,extra),
        ink = bulletInk(extra?.opt("color"),extra?.opt("colorful")).let {
            it.copy(rgb = it.rgb ?: bulletInk(meta?.opt(3),null).rgb)
        })
}

internal fun mergeChat(old: List<Comment>, incoming: List<Comment>, now: Long): List<Comment> {
    val seen = old.mapTo(hashSetOf()) { it.chatKey }
    val added = incoming.filter { seen.add(it.chatKey) }.takeLast(120)
    if (added.isEmpty()) return old
    val spacing = minOf(350L, 1800L / added.size)
    val start = maxOf(now,(old.lastOrNull()?.arrival ?: 0L) + 1)
    val sequence = old.lastOrNull()?.chatSequence ?: 0L
    return (old + added.mapIndexed { index, c -> c.copy(arrival = start + index * spacing,chatSequence = sequence + index + 1) }).takeLast(200)
}

internal fun chatPacket(op: Int, body: ByteArray, version: Int = 1, sequence: Int = 1): ByteArray =
    ByteBuffer.allocate(16 + body.size).apply {
        putInt(capacity()); putShort(16); putShort(version.toShort()); putInt(op); putInt(sequence); put(body)
    }.array()

internal fun chatJoin(uid: Long, room: Long, token: String) =
    JSONObject().put("roomid",room).put("uid",uid).put("protover",3)
        .put("platform","web").put("type",2).put("key",token)

// Both zlib and Brotli batches contain independently framed inner messages.
internal fun readChatPackets(bytes: ByteArray, nested: Boolean = false, emit: (Int,JSONObject) -> Unit) {
    val buffer = ByteBuffer.wrap(bytes)
    while (buffer.remaining() >= 16) {
        val start = buffer.position()
        val length = buffer.int
        val header = buffer.short.toInt()
        val version = buffer.short.toInt()
        val op = buffer.int
        if (header !in 16..length || length > MAX_PACKET || length > bytes.size - start) return
        buffer.position(start + length)
        if (op == 3) {
            emit(op,JSONObject())
            continue
        }
        if (op != 5 && op != 8) continue
        val data = bytes.copyOfRange(start + header,start + length)
        if ((version == 2 || version == 3) && !nested) {
            val output = ByteArrayOutputStream()
            val input = if (version == 3) BrotliInputStream(data.inputStream()) else InflaterInputStream(data.inputStream())
            input.use { zip ->
                val block = ByteArray(8192)
                while (true) {
                    val n = zip.read(block)
                    if (n < 0) break
                    if (output.size() + n > MAX_PACKET) return
                    output.write(block,0,n)
                }
            }
            readChatPackets(output.toByteArray(),true,emit)
        } else if (version == 0 || version == 1) {
            val json = runCatching { JSONObject(data.decodeToString()) }.getOrNull() ?: continue
            emit(op,json)
        }
    }
}

internal data class ChatEvent(val messages: List<Comment> = emptyList())

// Advance only when opening a socket fails. Once open, the stream owns its terminal state.
internal fun chatServers(hosts: List<String>, connect: (String, () -> Unit) -> Flow<ChatEvent>) = flow {
    for ((index,host) in hosts.withIndex()) {
        val opened = java.util.concurrent.atomic.AtomicBoolean()
        var advance = false
        emitAll(connect(host) { opened.set(true) }.catch { failure ->
            if (opened.get() || index == hosts.lastIndex || failure !is IOException || !failure.transient()) throw failure
            advance = true
        })
        if (!advance) break
    }
}

internal fun Account.liveMessages(room: Long) = flow {
    val owner = web
    val uid = user?.id ?: 0L
    val info = owner.read(RequestStage.CHAT,mapOf("id" to room.toString(),"web_location" to "444.8"))
    owner.checkSession()
    val endpoints = info.optJSONArray("host_list").objects()
    val hosts = endpoints.filter {
        it.str("host").matches(Regex("[A-Za-z0-9.-]+[.]chat[.]bilibili[.]com")) && it.optInt("wss_port") in 1..65535
    }
    if (hosts.isEmpty() || info.str("token").isBlank()) throw ServiceError("直播弹幕凭据或地址缺失")
    val join = chatJoin(uid,room,info.str("token"))
    val servers = hosts.map { it.str("host") + ":" + it.optInt("wss_port") }.distinct()
    emitAll(chatServers(servers) { host, opened -> chatSocket(owner,host,join,opened) })
}

private fun Account.chatSocket(owner: WebRequests, host: String, join: JSONObject, opened: () -> Unit) = callbackFlow {
    owner.checkSession()
    val request = Request.Builder().url("wss://$host/sub").header("User-Agent",Bili.WEB_UA)
        .header("Origin","https://live.bilibili.com").build()
    val connected = kotlinx.coroutines.CompletableDeferred<Unit>()
    val lastResponse = java.util.concurrent.atomic.AtomicLong(System.nanoTime())
    var received = false
    val socket = socketClient.newWebSocket(request,object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (web !== owner) { close(kotlinx.coroutines.CancellationException()); return }
            opened()
            webSocket.send(chatPacket(7,join.toString().encodeToByteArray()).toByteString())
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (web !== owner) { close(kotlinx.coroutines.CancellationException()); return }
            val messages = mutableListOf<Comment>()
            try {
                readChatPackets(bytes.toByteArray()) { op, json ->
                    lastResponse.set(System.nanoTime())
                    if (op == 8) {
                        if (json.optInt("code",-1) == 0) {
                            RequestStage.SOCKET.record(200)
                            connected.complete(Unit)
                            trySend(ChatEvent())
                            android.util.Log.i("LiveChat","Authenticated protover=3")
                        } else close(ServiceError("直播弹幕连接未获授权"))
                    } else if (op == 5) liveMessage(json)?.let(messages::add)
                }
                if (messages.isNotEmpty()) {
                    if (!received) android.util.Log.i("LiveChat","First live message batch count="+messages.size)
                    received = true
                    trySend(ChatEvent(messages))
                }
            } catch (_: IOException) { close(IOException()) }
        }
        override fun onFailure(webSocket: WebSocket,t: Throwable,response: Response?) {
            val status = response?.code
            val refused = status != null &&
                (status !in setOf(502,503,504) || response.header("Retry-After") != null)
            close(if (refused) ServiceError("直播弹幕连接失败 · HTTP $status",requireNotNull(status))
                else t as? IOException ?: IOException())
        }
        override fun onClosing(webSocket: WebSocket,code: Int,reason: String) {
            close(if (code == 1008 || code in 4000..4999) ServiceError("直播弹幕连接被拒绝") else IOException())
        }
    })
    val heartbeat = launch {
        if (kotlinx.coroutines.withTimeoutOrNull(12000) { connected.await() } == null) {
            close(IOException())
            return@launch
        }
        var sequence = 1
        while (true) {
            delay(30000)
            if (System.nanoTime() - lastResponse.get() > 75000000000L ||
                !socket.send(chatPacket(2,byteArrayOf(),sequence = sequence++).toByteString())) {
                close(IOException())
                break
            }
        }
    }
    awaitClose { heartbeat.cancel(); socket.cancel() }
}
