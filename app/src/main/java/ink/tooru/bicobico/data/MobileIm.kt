package ink.tooru.bicobico.data

import kotlinx.coroutines.CancellationException
import okhttp3.Headers
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal enum class ImMethod(val path: String, val stage: RequestStage) {
    SESSIONS("/bilibili.app.im.v1.im/SessionMain",RequestStage.IM_SESSIONS),
    HISTORY("/bilibili.im.interface.v1.ImInterface/SyncFetchSessionMsgs",RequestStage.IM_HISTORY),
    SEND("/bilibili.im.interface.v1.ImInterface/SendMsg",RequestStage.IM_SEND)
}

// Field numbers follow PiliPlus grpc/bilibili/{app/im/v1,im/interfaces/v1,im/type}.pb.dart.
internal class ImFields {
    private val buffer = Buffer()
    private fun varint(value: Long) {
        var n = value
        while (n and -128L != 0L) {
            buffer.writeByte(n.toInt() or 128)
            n = n ushr 7
        }
        buffer.writeByte(n.toInt())
    }
    fun number(field: Int, value: Long) {
        varint(field * 8L)
        varint(value)
    }
    fun bytes(field: Int, value: ByteArray) {
        varint(field * 8L + 2)
        varint(value.size.toLong())
        buffer.write(value)
    }
    fun text(field: Int, value: String) = bytes(field,value.encodeToByteArray())
    fun message(field: Int, build: ImFields.() -> Unit) = bytes(field,imBytes(build))
    fun finish() = buffer.readByteArray()
}

internal fun imBytes(build: ImFields.() -> Unit) = ImFields().apply(build).finish()

private inline fun Wire.fields(consume: (Int) -> Boolean) {
    while (offset < limit) {
        val tag = number().toInt()
        if (!consume(tag)) skip(tag)
    }
}

internal data class ImOffset(val normal: Long?, val top: Long?)

internal fun sessionRequest(offsets: Map<Int,ImOffset>) = imBytes {
    message(2) {
        for ((key,value) in offsets) message(1) {
            number(1,key.toLong())
            message(2) {
                value.normal?.let { number(1,it) }
                value.top?.let { number(2,it) }
            }
        }
    }
}

internal fun historyRequest(peer: Long, before: Long?) = imBytes {
    number(1,peer)
    number(2,1)
    if (before != null) {
        number(3,before)
        number(4,0)
    }
    number(5,20)
    text(7,"1")
}

internal fun sendRequest(sender: Long, peer: Long, action: ChatAction, content: String, seconds: Long) = imBytes {
    require(sender > 0 && peer > 0)
    val type = when (action) {
        ChatAction.SEND -> 1L
        ChatAction.IMAGE -> 2L
        ChatAction.RECALL -> 5L
        else -> error("Not a message")
    }
    message(1) {
        number(1,sender)
        number(2,1)
        number(3,peer)
        number(5,type)
        text(6,messagePayload(action,content))
        number(8,seconds)
        number(12,0)
        number(16,1)
    }
    text(5,UUID.randomUUID().toString())
}

private val messageNumbers = mapOf(8 to "sender_uid",40 to "msg_type",56 to "msg_seqno",
    64 to "timestamp",88 to "msg_key",96 to "msg_status")
private val iconStrings = mapOf(10 to "text",18 to "url",34 to "gif_url")

internal fun historyReply(bytes: ByteArray, peer: Message, me: Profile, before: Long?): MessagePage {
    val rows = JSONArray()
    val icons = JSONArray()
    val data = JSONObject().put("messages",rows).put("e_infos",icons).put("has_more",0)
    val wire = Wire(bytes)
    wire.fields { tag ->
        when (tag) {
            10 -> {
                val row = JSONObject()
                val msg = wire.message()
                msg.fields msgField@{ field ->
                    when {
                        field == 50 -> row.put("content",msg.message().text())
                        field in messageNumbers -> row.put(messageNumbers.getValue(field),msg.number())
                        else -> return@msgField false
                    }
                    true
                }
                rows.put(row)
            }
            16 -> data.put("has_more",wire.number())
            42 -> {
                val icon = JSONObject()
                val item = wire.message()
                item.fields iconField@{ field ->
                    val key = iconStrings[field] ?: return@iconField false
                    icon.put(key,item.message().text())
                    true
                }
                icons.put(icon)
            }
            else -> return@fields false
        }
        true
    }
    // The server cursor includes draw-back controls, which are not visible rows.
    val page = chatPage(data,peer,me,before)
    val tail = rows.optJSONObject(rows.length()-1)?.optLong("msg_seqno")
    return MessagePage(page.items.filterNot { it.kind == 5 },
        tail?.takeIf { data.optInt("has_more") != 0 && it > 0 && it != before })
}

// Follow only the requested length-delimited fields. Unknown protobuf fields are skipped.
private fun Wire.child(vararg path: Int): Wire? {
    var node = this
    for (id in path) {
        while (node.offset < node.limit) {
            val tag = node.number().toInt()
            if (tag == id * 8 + 2) break
            node.skip(tag)
        }
        if (node.offset >= node.limit) return null
        node = node.message()
    }
    return node
}

private fun Wire.longField(id: Int): Long? {
    while (offset < limit) {
        val tag = number().toInt()
        if (tag == id * 8) return number()
        skip(tag)
    }
    return null
}

private fun Wire.avatarUrl(): String {
    val resource = child(3,2,5) ?: return ""
    var url = ""
    resource.fields { tag ->
        if (tag != 18 && tag != 26 && tag != 34) return@fields false
        url = resource.message().child(1,3,1)?.text().orEmpty()
        true
    }
    return messageImage(url)
}

private fun Wire.session(): Message? {
    var id = 0L
    var name = ""
    var avatar = ""
    var unread = 0
    var summary = ""
    var time = 0L
    var pinned = false
    var seq = 0L
    var muted = false
    fields { tag ->
        when (tag) {
            10 -> id = message().child(1)?.longField(1) ?: 0L
            18 -> {
                val info = message()
                info.fields infoField@{ field ->
                    when (field) {
                        10 -> name = info.message().text()
                        26 -> {
                            // Avatar rendering metadata is optional and can vary by client.
                            val image = info.message()
                            avatar = try { image.avatarUrl() } catch (_: IllegalArgumentException) { "" }
                        }
                        else -> return@infoField false
                    }
                    true
                }
            }
            26 -> unread = message().longField(2)?.toInt() ?: 0
            34 -> summary = message().child(1)?.text().orEmpty()
            40 -> time = number()/1000000
            48 -> pinned = number() != 0L
            56 -> seq = number()
            64 -> muted = number() != 0L
            else -> return@fields false
        }
        true
    }
    if (id <= 0) return null // Only a private session has a peer UID.
    return Message(name,id,avatar,summary,time,conversation = id,unread = unread,seq = seq,
        pinned = pinned,muted = muted)
}

internal fun sessionReply(bytes: ByteArray, previous: InboxCursor?): InboxPage {
    val offsets = mutableMapOf<Int,ImOffset>()
    var more = false
    val rows = mutableListOf<Message>()
    val wire = Wire(bytes)
    wire.fields { tag ->
        when (tag) {
            10 -> {
                val page = wire.message()
                page.fields pageField@{ field ->
                    when (field) {
                        10 -> {
                            val entry = page.message()
                            var key = 0
                            var normal: Long? = null
                            var top: Long? = null
                            entry.fields entryField@{ part ->
                                when (part) {
                                    8 -> key = entry.number().toInt()
                                    18 -> {
                                        val value = entry.message()
                                        value.fields valueField@{ id ->
                                            when (id) {
                                                8 -> normal = value.number()
                                                16 -> top = value.number()
                                                else -> return@valueField false
                                            }
                                            true
                                        }
                                    }
                                    else -> return@entryField false
                                }
                                true
                            }
                            offsets[key] = ImOffset(normal,top)
                        }
                        16 -> more = page.number() != 0L
                        else -> return@pageField false
                    }
                    true
                }
            }
            42 -> wire.message().session()?.let(rows::add)
            else -> return@fields false
        }
        true
    }
    val next = if (more && offsets.isNotEmpty() && offsets != previous?.offsets)
        InboxCursor(null,offsets = offsets) else null
    return InboxPage(rows,next)
}

internal fun sentMessageReply(bytes: ByteArray): JSONObject {
    val result = JSONObject()
    val wire = Wire(bytes)
    wire.fields { tag ->
        when (tag) {
            8 -> result.put("msg_key",wire.number().toString())
            26 -> result.put("msg_content",wire.message().text())
            48 -> result.put("msg_seqno",wire.number())
            else -> return@fields false
        }
        true
    }
    return result
}

internal suspend fun Account.imCall(owner: WebRequests, method: ImMethod, payload: ByteArray,
                                    trailers: (okhttp3.Response) -> Headers = okhttp3.Response::trailers): ByteArray {
    val lease = owner.lease ?: throw SignedOut()
    val token = lease.acquire()
    fun check() {
        owner.checkSession()
        if (web !== owner || owner.lease !== lease || owner.identity?.id != token.mid) throw CancellationException()
    }
    check()
    val config = requireNotNull(owner.dmConfig)
    val request = grpcRequest("https://app.bilibili.com"+method.path,payload,owner.deviceInfo,
        config.mobiApp,token,config.buvid ?: config.localId,config.channel,config.appId)
    var httpCode = 0
    var grpcStatus = -1
    var businessCode = 0
    fun verify(headers: Headers, end: Headers) {
        grpcStatus = (end["grpc-status"] ?: headers["grpc-status"])?.toIntOrNull() ?: -1
        try { checkGrpc(headers,end,"私信") }
        catch (e: ServiceError) {
            if (end["grpc-status-details-bin"] != null || headers["grpc-status-details-bin"] != null)
                businessCode = e.status
            throw e
        }
    }
    return try {
        imClient.newCall(request).consume { response ->
            httpCode = response.code
            check()
            if (!response.isSuccessful) throw ServiceError("私信请求失败（HTTP ${response.code}）",response.code)
            if (response.header("grpc-status-details-bin") != null || response.headers.values("grpc-status").any { it != "0" })
                verify(response.headers,Headers.Builder().build())
            val source = requireNotNull(response.body).source()
            require(!source.request(MAX_GRPC_BYTES + 6))
            val frame = Buffer().apply { writeAll(source) }
            verify(response.headers,trailers(response))
            grpcPayload(frame,response.header("grpc-encoding"))
        }.also { check(); method.stage.record(httpCode) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ServiceError) {
        check()
        method.stage.record(httpCode,e.status)
        if (e.status in setOf(-101,16,401)) lease.reject(token)
        throw e
    } catch (e: Exception) {
        check()
        method.stage.record(httpCode,invalid = httpCode > 0)
        throw e
    } finally {
        if (httpCode > 0) Diagnostics.measure(Metric.GRPC,method.stage.id,httpCode.toLong(),grpcStatus.toLong(),businessCode.toLong())
    }
}
