package ink.tooru.bicobico.data

import ink.tooru.bicobico.content.BulletArchive
import ink.tooru.bicobico.content.Viewport
import ink.tooru.bicobico.content.fillsViewport
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.Headers.Companion.headersOf
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class RecoveryTest {
    @Test fun gatewayResponsesArePassedThroughOnce() = runBlocking {
        for (status in listOf(403,412,429,502,503,504)) {
            val count = AtomicInteger()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                count.incrementAndGet()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(status).message("fixture").body("".toResponseBody()).build()
            }.build()
            val request = Request.Builder().url("https://example.invalid/test").build()
            ApiCalls().execute(client,request).use { assertEquals(status,it.code) }
            assertEquals(1,count.get())
        }
    }

    @Test fun viewportUsesActualHeightAndOffsets() {
        assertFalse(fillsViewport(900,0,510,false))
        assertTrue(fillsViewport(500,0,510,false))
        assertTrue(fillsViewport(530,-20,510,false))
        assertTrue(fillsViewport(900,0,510,true))
        assertFalse(fillsViewport(0,0,0,false))
    }

    @Test fun readerFillsMeasuredViewportAndBrowsesIndependently() = runBlocking {
        val reader = BulletArchive(wait = {})
        reader.current = 5
        val blank = Viewport(false,null,null,false,false)
        val calls = mutableListOf<Pair<Long,Boolean>>()
        suspend fun get(view: Viewport) {
            val part = requireNotNull(reader.next(10,view))
            reader.load(part) { web ->
                calls.add(part to web)
                Segment(if (part < 7) emptyList() else listOf(Bullet((part-1)*360000,"same")),web = web)
            }
        }
        get(blank)
        get(blank)
        get(blank)
        assertEquals(listOf(5L,6L,6L,7L),calls.map { it.first })
        assertEquals(1,calls.count { it.second })
        // A tall viewport is still underfilled, even if the first rows have been measured.
        get(Viewport(false,7,7,false,false))
        assertEquals(8L,calls.last().first)
        assertNull(reader.next(10,Viewport(true,7,8,false,false)))
        reader.browsing = true
        get(Viewport(true,7,8,false,true))
        assertEquals(9L,calls.last().first)
        assertEquals(5L,reader.current)
        get(Viewport(true,7,8,true,false))
        assertEquals(4L,calls.last().first)
        get(Viewport(true,8,9,false,true))
        assertEquals(3L,reader.next(10,Viewport(false,7,10,true,true)) ?: -1L)
    }

    @Test fun boundedFailuresDoNotLockAnotherSegment() = runBlocking {
        val archive = BulletArchive(wait = {})
        val view = Viewport(false,null,null,false,false)
        var attempts = 0
        repeat(2) {
            val part = requireNotNull(archive.next(30,view))
            runCatching { archive.load(part) { attempts++; throw IOException() } }
        }
        assertEquals(4,attempts)
        assertNull(archive.next(30,view))
        archive.current = 6
        archive.load(6) { Segment(listOf(Bullet(1800000,"six"))) }
        assertTrue(archive.ready)
        archive.retryMissing()
        archive.load(1) { Segment(emptyList(),raw = 8) }
        assertTrue(archive.filtered)
        assertFalse(archive.canCheck)
    }

    @Test fun duplicateConsumersAndManualCheckKeepLocalAndIdenticalRows() = runBlocking {
        val archive = BulletArchive(wait = {})
        val ready = CompletableDeferred<Unit>()
        var calls = 0
        val jobs = List(6) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                archive.load(1) { calls++; ready.await(); Segment(emptyList()) }
            }
        }
        ready.complete(Unit)
        jobs.joinAll()
        assertEquals(1,calls)
        archive.add(Bullet(30,"local"))
        assertTrue(archive.canCheck)
        archive.load(1,true) { assertTrue(it); Segment(List(2) { Bullet(20,"repeat") },web = true) }
        assertEquals(3,archive.items.map { it.rowKey }.distinct().size)
        assertEquals("local",archive.items.last().text)
        archive.load(1) { error("cached") }
    }

    @Test fun webPreferenceResetsWithNetworkAndClosedStopsAllCalls() = runBlocking {
        var network = 1
        val archive = BulletArchive(network = { network },wait = {})
        archive.load(1) { if (!it) throw IOException(); Segment(listOf(Bullet(0,"a")),web = true) }
        archive.load(2) { assertTrue(it); Segment(emptyList(),web = true) }
        network++
        runCatching { archive.load(3) { assertFalse(it); Segment(emptyList(),state = 1) } }
        assertEquals("UP 主已关闭弹幕",archive.stopped)
        archive.load(4) { error("closed") }
        assertFalse(archive.hasSegment(3))
    }

    @Test fun stateColorAndGradientHaveDifferentWireLevels() {
        val elem = byteArrayOf(40,127,58,1,65,0xc0.toByte(),1,0xe1.toByte(),0xd4.toByte(),3)
        val reply = segmentReply(byteArrayOf(42,2,8,1,10,elem.size.toByte()) + elem + byteArrayOf(16,1))
        assertEquals(1,reply.state)
        assertEquals(BulletInk(127,true),reply.rows.single().ink)
        val filtered = segmentReply(byteArrayOf(10,5,24,9,58,1,65))
        assertEquals(1,filtered.raw)
        assertTrue(filtered.rows.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { segmentReply(byteArrayOf(0,0)) }
        assertEquals(BulletInk(),bulletInk(-1,123))
        assertEquals(BulletInk(),bulletInk(16777216,"invalid"))
    }

    @Test fun liveExtraOverridesLegacyAndFollowsHistoryIntoOverlay() {
        val first = JSONArray().put(3,123).put(15,JSONObject().put("extra",
            """{"color":456,"colorful":60001,"id_str":"a"}"""))
        val json = JSONObject().put("cmd","DANMU_MSG").put("info",JSONArray().put(first).put("test"))
        val item = requireNotNull(liveMessage(json))
        assertEquals(BulletInk(456,true),item.ink)
        assertEquals(item.ink,mergeChat(emptyList(),listOf(item),100).single().ink)
        first.put(15,JSONObject())
        assertEquals(123,liveMessage(json)?.ink?.rgb)
        assertEquals(item.ink,historicalChat(JSONObject("""{"text":"test","color":"456","colorful":60001}"""))?.ink)
    }

    @Test fun mobileVisitorNeverInheritsWebIdentityAndStatusIsMandatory() {
        val request = mobileRequest(2,3)
        assertNotNull(request.header("x-bili-locale-bin"))
        assertNull(request.header("Cookie"))
        assertNull(request.header("authorization"))
        assertTrue(request.body!!.isOneShot())
        val ok = headersOf("grpc-status","0")
        checkGrpc(headersOf(),ok)
        assertThrows(IOException::class.java) { checkGrpc(headersOf(),headersOf()) }
        assertThrows(ServiceError::class.java) { checkGrpc(ok,headersOf("grpc-status","8")) }
        assertThrows(ServiceError::class.java) { checkGrpc(headersOf("grpc-status","7"),ok) }
        assertThrows(ServiceError::class.java) { checkGrpc(ok,headersOf("grpc-status-details-bin","CAc=")) }
        assertThrows(IOException::class.java) { checkGrpc(headersOf("grpc-status","14"),headersOf()) }
    }

    @Test fun signedLiveAddressMaySplitInsideTheQuery() {
        fun parse(base: String, extra: String): Stream? {
            val input = JSONObject("""{"playurl_info":{"playurl":{"stream":[{"protocol_name":"http_hls",
                "format":[{"format_name":"ts","codec":[{"codec_name":"avc","current_qn":80,
                "base_url":"$base","url_info":[{"host":"https://a.bilivideo.com","extra":"$extra"}]}]}]}]}}}""")
            return liveStream(input)
        }
        assertEquals("https://a.bilivideo.com/a?key=a%2Bb&x=1",parse("/a?key=","a%2Bb&x=1")?.url)
        assertEquals("https://a.bilivideo.com/a?x=1",parse("/a?","x=1")?.url)
        assertNull(parse("/a","invalid"))
        assertNull(parse("//untrusted.invalid/?","x=1"))
        assertNull(parse("/a?","x=1#fragment"))
    }

    @Test fun liveNetworkRecoveryKeepsTheCurrentMediaAndExcludesDeniedAndCodecFailures() {
        for (code in listOf(2000,2001,2002)) {
            assertEquals(3000L,liveReconnectDelay(code,null,false,false))
            assertNull(liveReconnectDelay(code,null,true,false))
            assertNull(liveReconnectDelay(code,null,false,true))
        }
        for (code in listOf(2003,2004,2005,2006,2007,2008,3001,4003))
            assertNull(liveReconnectDelay(code,null,false,false))
    }

    @Test fun liveRoutePreferenceActualQualityAndSwitchReason() {
        val input = JSONObject("""{"playurl_info":{"playurl":{"stream":[
            {"protocol_name":"http_hls","format":[{"format_name":"TS","codec":[
            {"codec_name":"H264","current_qn":400,"base_url":"/x","url_info":[
            {"host":"//a.bilivideo.com"},{"host":"//b.bilivideo.com"},{"host":"//untrusted.invalid"}]}]},
            {"format_name":"fmp4","codec":[{"codec_name":"av01","current_qn":400,
            "base_url":"/v","url_info":[{"host":"//a.bilivideo.com"}]}]}]},
            {"protocol_name":"http_stream","format":[{"format_name":"flv","codec":[
            {"codec_name":"avc","current_qn":400,"base_url":"/f","url_info":[{"host":"//a.bilivideo.com"}]}]}]}
        ]}}}""")
        val audit = LiveAudit()
        val stream = requireNotNull(liveStream(input,audit = audit))
        assertEquals(400,stream.quality)
        assertEquals(1,audit.addresses)
        assertEquals(4,audit.accepted)
        assertEquals(1,stream.nextLiveLine(emptySet()))
        assertEquals(2,stream.nextLiveLine(emptySet(),true))
        assertEquals(3,stream.nextLiveLine(setOf(1,2),true))
        assertNull(stream.nextLiveLine(setOf(1,2,3)))
        val preferred = requireNotNull(liveStream(input,"http_stream/flv/avc") { it == "avc" })
        assertEquals("flv",preferred.liveLines.first().format)
        assertEquals(3,preferred.liveLines.size)
        assertEquals("0,1,2",liveFields(1,0,false)["codec"])
        assertNull(liveFields(1,0,false)["qn"])
    }

    @Test fun noReplayOnCooldownAndAmbiguousWrites() = runBlocking {
        val calls = ApiCalls()
        val count = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            count.incrementAndGet()
            if (chain.request().method == "POST") throw IOException()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(503).message("wait").header("Retry-After","60").body("".toResponseBody()).build()
        }.build()
        val request = Request.Builder().url("https://example.invalid/test").build()
        calls.execute(client,request).use { assertEquals(503,it.code) }
        val post = request.newBuilder().post(formBody(mapOf("a" to "b"))).build()
        val error = runCatching { calls.execute(client,post) }.exceptionOrNull()
        assertTrue(error is ServiceError && error.message.orEmpty().contains("先确认"))
        assertEquals(2,count.get())
    }

    @Test fun sharedReadSurvivesOneWaiterAndBoundsRetries() = runBlocking {
        val calls = ApiCalls()
        val count = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            if (count.incrementAndGet() == 1) throw IOException()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("ok").body("payload".toResponseBody()).build()
        }.build()
        val request = Request.Builder().url("https://example.invalid/test").build()
        val jobs = List(4) { async(start = CoroutineStart.UNDISPATCHED) {
            calls.execute(client,request).use { it.body!!.string() }
        } }
        jobs.first().cancelAndJoin()
        assertEquals(List(3) { "payload" },jobs.drop(1).awaitAll())
        assertEquals(2,count.get())
    }
}
