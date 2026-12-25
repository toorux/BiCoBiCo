package ink.tooru.bicobico.data

import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.util.zip.DeflaterOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiscoveryTest {
    @Test fun liveFollowUsesReportedCountAndOnlyOnlineRooms() {
        val page = followedRooms(JSONObject("""{"live_count":12,"list":[{"roomid":1,"live_status":1},
            {"roomid":2,"live_status":0},{"roomid":3},{"roomid":1,"live_status":1}]}"""))
        assertEquals(12,page.count)
        assertEquals(listOf(1L),page.items.map { it.room })
        assertNull(followedRooms(JSONObject()).count)
    }

    @Test fun roomDirectoryDeduplicatesAndSkipsOffline() {
        val groups = liveGroups(JSONObject("""{"recommend_room_list":[{"roomid":1,"title":"A"}],
            "room_list":[{"module_info":{"title":"推荐直播"},"list":[{"roomid":1}]},
            {"module_info":{"title":"音乐"},"list":[{"room_id":3,"room_cover":"//image",
            "area_name":"唱歌","mid":8,"uname":"演唱者","watched_show":{"text_small":"3万"}},
            {"roomid":4,"live_status":0},{"roomid":3},{"roomid":2,"is_ad":1}]}]}"""))
        assertEquals(listOf(1L,3L),groups.getValue(LIVE_HOME).map { it.room })
        val clip = groups.getValue("音乐").single()
        assertEquals(8L,clip.mid)
        assertEquals("唱歌",clip.tag)
        assertEquals("3万",clip.audience)
        assertEquals("https://image",clip.cover)
    }

    @Test fun hlsUsesActualQualityAndKeepsOnlyAvailableTracks() {
        val input = JSONObject("""{"playurl_info":{"playurl":{"g_qn_desc":[{"qn":400,"desc":"蓝光"},
            {"qn":20000,"desc":"4K"}],"stream":[{"protocol_name":"http_hls","format":[
            {"format_name":"ts","codec":[{"codec_name":"avc","current_qn":400,"accept_qn":[80,400,400],
            "base_url":"/stream.m3u8","url_info":[{"host":"//first.bilivideo.com","extra":"?a=1"},{"host":"https://next.bilivideo.com"}]}]}]}]}}}""")
        val stream = liveStream(input)!!
        assertEquals(400,stream.quality)
        assertEquals(listOf(400,80),stream.options)
        assertEquals("流畅",stream.labels[80])
        assertEquals("https://first.bilivideo.com/stream.m3u8?a=1",stream.url)
        assertEquals(listOf("https://next.bilivideo.com/stream.m3u8"),stream.videoBackup)
        assertNull(liveStream(JSONObject()))
    }

    @Test fun cinemaKeepsCategoryAndDynamicFilterValues() {
        val filters = cinemaFilters(JSONObject("""{"order":[{"name":"最近更新","field":"0"}],
            "filter":[{"field":"release_date","name":"年份","values":[{"keyword":"[2020,2021)","name":"2020"}]}]}"""))
        assertEquals(listOf("order","release_date"),filters.map { it.field })
        assertEquals("[2020,2021)",filters.last().values.single().id)
        val film = seasonCards(JSONArray("""[{"title":"电影","season_id":1,"season_type":2,"badge":"会员","score":9.2}]""")).single()
        assertTrue(readRecent(recentJson(listOf(film))).single().cinema)
        assertEquals("9.2 分",film.tag)
        assertEquals("会员",film.badge)
    }

    @Test fun livePacketHandlesBatchesAndDoesNotRepeatPreviousMessages() {
        val one = chatPacket(5,"""{"cmd":"DANMU_MSG","info":[[0,1,2,3,100],"你好",[4,"甲"]]}""".encodeToByteArray(),0)
        val two = chatPacket(5,"""{"cmd":"DANMU_MSG:4","info":[[0,1,2,3,101],"再见",[4,"甲"]]}""".encodeToByteArray(),0)
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out).use { it.write(one + two) }
        val chats = mutableListOf<Comment>()
        readChatPackets(chatPacket(2,byteArrayOf()) + chatPacket(5,out.toByteArray(),2)) { _, json ->
            liveMessage(json)?.let(chats::add)
        }
        assertEquals(listOf("你好","再见"),chats.map { it.message })
        assertEquals(4L,chats.first().mid)
        val old = mergeChat(emptyList(),chats,3000)
        assertSame(old,mergeChat(old,chats,8000))
        assertTrue(old.last().arrival > old.first().arrival)
        readChatPackets(one.copyOf(18)) { _,_ -> fail("Truncated packet") }
    }

    @Test fun heartbeatResponseIsNotMistakenForChat() {
        val ops = mutableListOf<Int>()
        readChatPackets(chatPacket(3,byteArrayOf(0,0,0,1)) + chatPacket(8,"""{"code":0}""".encodeToByteArray())) { op,_ ->
            ops.add(op)
        }
        assertEquals(listOf(3,8),ops)
    }

    @Test fun modernLiveSenderAndHistoryShareIdentity() {
        val user = JSONObject("""{"uid":8,"base":{"name":"作者","face":"//photo"}}""")
        val context = JSONObject().put("user",user).put("extra",JSONObject().put("id_str","123").toString())
        val info = JSONArray().put(JSONArray().put(15,context)).put("测试")
        val chat = liveMessage(JSONObject().put("cmd","DANMU_MSG").put("info",info))!!
        val history = historicalChat(JSONObject().put("text","测试").put("id_str","123").put("user",user))!!
        assertEquals("作者",chat.author)
        assertEquals("https://photo",chat.avatar)
        assertEquals(1,mergeChat(emptyList(),listOf(chat,history),5000).size)
        assertNull(liveMessage(JSONObject().put("cmd","ROOM_CHANGE")))
    }

    @Test fun liveRanksCompatibleTracksAndRetainsSignedLines() {
        val data = JSONObject("""{"playurl_info":{"playurl":{"stream":[
            {"protocol_name":"http_stream","format":[{"format_name":"flv","codec":[
            {"codec_name":"hevc","current_qn":400,"base_url":"/bad","url_info":[{"host":"//a.bilivideo.com"}]},
            {"codec_name":"avc","current_qn":400,"base_url":"/ok.flv","url_info":[{"host":"//b.bilivideo.com"},
            {"host":"//b.bilivideo.com.invalid"},{"host":"//127.0.0.1"}]}]}]},
            {"protocol_name":"http_hls","format":[{"format_name":"fmp4","codec":[
            {"codec_name":"avc","current_qn":400,"accept_qn":[15000,30000,80],"base_url":"/a",
            "url_info":[{"host":"//a.bilivideo.com","extra":"?a=one%2Btwo&b=x%3D"}]}]}]}
        ]}}}""")
        val first = liveStream(data)!!
        assertEquals("flv",first.liveLines.first().format)
        val hls = liveStream(data,"http_hls/fmp4/avc")!!
        assertEquals(listOf(30000,15000,400,80),hls.options)
        assertEquals("2K",hls.labels[15000])
        assertEquals("4K 原画",liveQualityLabel(25000))
        for (qn in listOf(15000,25000,30000)) {
            assertEquals(qn.toString(),liveFields(1,qn,false)["qn"])
            val actual = JSONObject(data.toString().replace("\"current_qn\":400","\"current_qn\":$qn"))
            assertEquals(qn,liveStream(actual)!!.quality)
        }
        assertEquals("https://a.bilivideo.com/a?a=one%2Btwo&b=x%3D",hls.url)
        assertEquals(2,hls.liveLines.size)
        val flv = hls.liveLine(hls.nextLiveLine(emptySet())!!)
        assertEquals("https://b.bilivideo.com/ok.flv",flv.url)
        assertNull(flv.nextLiveLine(setOf(0)))
        assertEquals(hls.url,flv.liveLine(0).url)
        assertNull(liveStream(data) { false })
    }

    @Test fun closedRoomsAndChatRefusalStopRetries() {
        for (state in listOf(0,2,-1)) assertTrue(runCatching { checkRoom(JSONObject().put("live_status",state)) }.isFailure)
        checkRoom(JSONObject().put("live_status",1))
        runBlocking {
            for (failure in listOf(ServiceError("拒绝",412),SignedOut(),java.util.concurrent.CancellationException())) {
                val attempts = mutableListOf<String>()
                val result = runCatching {
                    chatServers(listOf("a","b")) { host,_ -> flow { attempts += host; throw failure } }.toList()
                }
                assertSame(failure,result.exceptionOrNull())
                assertEquals(listOf("a"),attempts)
            }
        }
    }

    @Test fun chatUsesEachServerOnceUntilOpen() = runBlocking {
        val attempts = mutableListOf<String>()
        val result = runCatching {
            chatServers(listOf("a","b","c")) { host,opened -> flow {
                attempts += host
                if (host == "b") opened()
                throw java.io.IOException(host)
            } }.toList()
        }
        assertEquals("b",result.exceptionOrNull()?.message)
        assertEquals(listOf("a","b"),attempts)
        attempts.clear()
        val exhausted = runCatching {
            chatServers(listOf("a","b","c")) { host,_ -> flow {
                attempts += host
                throw java.io.IOException(host)
            } }.toList()
        }
        assertEquals("c",exhausted.exceptionOrNull()?.message)
        assertEquals(listOf("a","b","c"),attempts)
    }

    @Test fun chatNegotiatesBrotliAndReadsBatchedMessages() {
        val join = chatJoin(11,22,"test")
        assertEquals(3,join.getInt("protover"))
        assertEquals(11L,join.getLong("uid"))
        assertEquals(22L,join.getLong("roomid"))
        assertEquals(2,java.nio.ByteBuffer.wrap(chatPacket(2,byteArrayOf(),sequence = 2)).getInt(12))
        // Node zlib.brotliCompressSync on two v0 DANMU_MSG frames, first then second.
        val batch = java.util.Base64.getDecoder().decode("G34AYESROTvyE7p6aIkVoIIjxj9vQoAZySmpKXhqACFUAIACQPjx+D7RYRbX1bSthpIa75/Ll848rxrBFbXZ1rjnuv4BRJ5rBw==")
        val messages = mutableListOf<String>()
        readChatPackets(chatPacket(5,batch,3)) { _, json -> messages += requireNotNull(liveMessage(json)).message }
        assertEquals(listOf("first","second"),messages)
    }
}
