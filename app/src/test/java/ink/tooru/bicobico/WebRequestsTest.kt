package ink.tooru.bicobico.data

import ink.tooru.bicobico.content.VideoPreview
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WebRequestsTest {
    private var time = 1_700_000_000_000L
    private val calls = CopyOnWriteArrayList<Request>()
    private val images = """{"img_url":"https://example.org/${"a".repeat(32)}.png","sub_url":"https://example.org/${"b".repeat(32)}.png"}"""
    private class Reply(val body: String, val status: Int = 200, val wait: String? = null)
    private fun ok(data: String = "{}") = Reply("""{"code":0,"data":$data}""")

    private fun session(login: String? = null, expired: suspend (WebRequests) -> Unit = {},
                        reply: (RequestStage) -> Reply? = { null }): WebRequests {
        val http = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            val request = chain.request()
            calls.add(request)
            val stage = RequestStage.entries.single { it.path == request.url.encodedPath }
            val response = reply(stage) ?: when (stage) {
                RequestStage.CONTEXT -> ok("""{"b_3":"client3","b_4":"client4"}""")
                RequestStage.NAV -> if (login == null) Reply("""{"code":-101,"data":{"wbi_img":$images}}""")
                    else ok("""{"isLogin":true,"mid":1,"wbi_img":$images}""")
                else -> ok()
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(response.status)
                .message("test").body(response.body.toResponseBody())
                .apply { response.wait?.let { header("Retry-After",it) } }.build()
        }.build()
        return WebRequests(http,login,expired = expired) { time }
    }

    @Test fun guestInitializesOnceAndSignsConcurrentRequests() = runBlocking {
        val web = session()
        List(8) { async { web.read(RequestStage.DETAIL,mapOf("bvid" to "BVtest")) } }.awaitAll()
        assertEquals(10,calls.size)
        assertNull(calls.first().header("Cookie"))
        calls.drop(1).forEach {
            assertEquals("api.bilibili.com",it.url.host)
            assertEquals("buvid3=client3; buvid4=client4",it.header("Cookie"))
            assertEquals(Bili.WEB_UA,it.header("User-Agent"))
        }
        calls.drop(2).forEach {
            assertEquals("BVtest",it.url.queryParameter("bvid"))
            assertEquals("1700000000",it.url.queryParameter("wts"))
            assertEquals(32,it.url.queryParameter("w_rid")!!.length)
        }
    }

    @Test fun verifiedLoginReusesMetadataAndGuestNeverInheritsIt() = runBlocking {
        val logged = session("SESSDATA=fake")
        assertEquals(1L,logged.verify().id)
        logged.read(RequestStage.HOME,recommendationFields(2,true))
        assertEquals(3,calls.size)
        val home = calls.last()
        assertEquals("SESSDATA=fake; buvid3=client3; buvid4=client4",home.header("Cookie"))
        assertEquals("2",home.url.queryParameter("brush"))
        assertEquals("2",home.url.queryParameter("fresh_idx"))
        assertEquals("V8",home.url.queryParameter("feed_version"))
        logged.invalidate()
        assertTrue(runCatching { logged.read(RequestStage.PLAY,emptyMap()) }.exceptionOrNull() is CancellationException)
        session().read(RequestStage.PLAY,emptyMap())
        assertFalse(calls.last().header("Cookie")!!.contains("SESSDATA"))
    }

    @Test fun lateResponseCannotPublishOrSignAfterSwitch() = runBlocking {
        lateinit var old: WebRequests
        old = session("SESSDATA=old") { if (it == RequestStage.NAV) old.invalidate(); null }
        assertTrue(runCatching { old.verify() }.exceptionOrNull() is CancellationException)
        assertNull(old.cachedQuery(emptyMap()))
        assertEquals(1L,session("SESSDATA=new").verify().id)
        assertFalse(calls.last().header("Cookie")!!.contains("old"))
    }

    @Test fun malformedLoginIsNotLogoutAndGuestCodeIsNotAcceptedForLogin() = runBlocking {
        val partial = session("fake") { if (it == RequestStage.NAV) ok() else null }
        assertTrue(runCatching { partial.verify() }.exceptionOrNull() is ServiceError)
        val expired = session("fake") { if (it == RequestStage.NAV) Reply("""{"code":-101,"data":{"wbi_img":$images}}""") else null }
        assertTrue(runCatching { expired.verify() }.exceptionOrNull() is SignedOut)
        assertNull(expired.cachedQuery(emptyMap()))
    }

    @Test fun missingKeysAreThrottledAndExpireWithoutUnsignedReplay() = runBlocking {
        var missing = true
        val web = session { if (missing && it == RequestStage.NAV) ok("""{"wbi_img":{"img_url":"${"a".repeat(64)}"}}""") else null }
        repeat(3) { assertTrue(runCatching { web.read(RequestStage.PLAY,emptyMap()) }.exceptionOrNull() is ServiceError) }
        assertEquals(2,calls.size)
        missing = false
        time += 31_000
        web.read(RequestStage.PLAY,emptyMap())
        assertEquals(4,calls.size)
        time += 6 * 3600_000L
        assertNull(web.cachedQuery(emptyMap()))
        web.read(RequestStage.DETAIL,emptyMap())
        assertEquals(7,calls.size)
    }

    @Test fun signatureRejectionInvalidatesWithoutReplaying() = runBlocking {
        var rejected = true
        val web = session { if (it == RequestStage.DETAIL && rejected) Reply("""{"code":-403}""") else null }
        val failure = runCatching { web.read(RequestStage.DETAIL,emptyMap()) }.exceptionOrNull()
        assertEquals(-403,(failure as ServiceError).status)
        assertEquals(3,calls.size)
        time += 3000
        rejected = false
        web.read(RequestStage.DETAIL,emptyMap())
        assertEquals(5,calls.size)
    }

    @Test fun restrictionsPreserveStageAndWaitWithoutFallback() = runBlocking {
        for (stage in listOf(RequestStage.CONTEXT,RequestStage.NAV,RequestStage.HOME,RequestStage.DETAIL,
                RequestStage.PLAY,RequestStage.HTML5)) {
            for (code in listOf(412,429,-412,-352)) {
                val web = session { if (it != stage) null else if (code > 0) Reply("private",code,"65")
                    else Reply("""{"code":$code,"message":"private"}""",wait = "65") }
                val target = if (stage == RequestStage.NAV || stage == RequestStage.CONTEXT) RequestStage.HOME else stage
                suspend fun restricted() {
                    val error = runCatching { web.read(target,emptyMap()) }.exceptionOrNull() as ServiceError
                    assertEquals(code,error.status)
                    assertTrue(error.message!!.contains(stage.label))
                    assertFalse(error.message!!.contains("private"))
                }
                restricted()
                val count = calls.size
                time += 64_000
                restricted()
                assertEquals(count,calls.size)
                time += 1_001
                restricted()
                assertTrue(calls.size > count)
                assertEquals(stage.path,calls.last().url.encodedPath)
            }
        }
    }

    @Test fun networkFailureAndInvalidBodyAreDistinct() = runBlocking {
        val web = session {
            when (it) {
                RequestStage.DETAIL -> throw IOException("private")
                RequestStage.PLAY -> Reply("<not-json>")
                else -> null
            }
        }
        assertTrue(runCatching { web.read(RequestStage.DETAIL,emptyMap()) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { web.read(RequestStage.PLAY,emptyMap()) }.exceptionOrNull() is ServiceError)
        assertEquals("音频媒体 · 网络失败",requestSummary(listOf(8,0,0,1)))
        assertEquals("视频媒体 · HTTP 412",requestSummary(listOf(7,412,0,2)))
    }

    @Test fun previewSurfacesOriginalLimitAndDetailsKeepRequestedPart() = runBlocking {
        val clip = Clip("","","","BVabc",cid = 9)
        val preview = VideoPreview(this,clip) { throw ServiceError("访问受限",412) }
        preview.waitForLoad()
        assertEquals(412,(runCatching { preview.await() }.exceptionOrNull() as ServiceError).status)
        val detail = ordinaryDetail(clip,JSONObject("""{"bvid":"BVabc","cid":8,"pages":[{"cid":0},{"cid":8},{"cid":9,"part":"下"}]}"""))
        assertEquals(9L,detail.clip.cid)
        assertEquals("下",detail.clip.title)
        assertEquals(2,detail.parts.size)
    }

    @Test fun recommendationRowsFilterAdsAndKeepTrackingAcrossPages() {
        val data = JSONObject("""{"track_id":"fallback","item":[{"goto":"live","bvid":"BV0"},
            {"goto":"av","bvid":"BV1","id":1},{"bvid":"BV1"},{"bvid":"BV2","track_id":"own"}]}""")
        val cards = recommendationCards(data,false)
        assertEquals(listOf("fallback","own"),cards.map { it.recommendationTrack })
        assertEquals(1L,cards.first().aid)
        assertTrue(recommendationCards(JSONObject("""{"item":[]}"""),true).isEmpty())
        assertThrows(ServiceError::class.java) { recommendationCards(JSONObject(),true) }
    }

    private suspend fun play(web: WebRequests) = Bili.vodPlayback(
        Clip("","","","BVexample",cid = 123),80,web,null,false,emptyList()
    ) { error("unexpected episode request") }

    @Test fun playbackOnlyUsesHtml5ForCompatibleResponse() = runBlocking {
        val web = session {
            when (it) {
                RequestStage.PLAY -> ok("""{"quality":80,"dash":{}}""")
                RequestStage.HTML5 -> ok("""{"quality":80,"durl":[{"url":"https://example.org/test.mp4",
                    "size":42,"backup_url":["https://example.org/backup.mp4"]}]}""")
                else -> null
            }
        }
        val track = play(web).tracks.single()
        assertEquals(listOf("https://example.org/backup.mp4"),track.videoBackup)
        val dash = calls[calls.size-2]
        assertEquals("123",dash.url.queryParameter("cid"))
        assertNotNull(dash.url.queryParameter("w_rid"))
        val fallback = calls.last()
        assertEquals("html5",fallback.url.queryParameter("platform"))
        assertNull(fallback.url.queryParameter("w_rid"))
        assertEquals(dash.header("Cookie"),fallback.header("Cookie"))
    }

    @Test fun deniedPlaybackNeverRequestsAnotherFormat() = runBlocking {
        for (failure in listOf(Reply("private",412),Reply("""{"code":-412}"""),Reply("""{"code":-352}"""),
            Reply("""{"code":-10403}"""),ok("""{"v_voucher":"private"}"""),ok("""{"is_preview":1}"""),
            ok("""{"is_drm":true}"""),ok("""{"support_formats":[{"quality":80,"need_login":1}]}"""))) {
            val web = session { if (it == RequestStage.PLAY) failure else null }
            assertTrue(runCatching { play(web) }.exceptionOrNull() is ServiceError)
            assertEquals(RequestStage.PLAY.path,calls.last().url.encodedPath)
        }
    }

    @Test fun signedDashUsesSelectedQualityWithSeparateAudioAndNoHtml5() = runBlocking {
        val web = session { if (it == RequestStage.PLAY) ok("""{"dash":{"video":[{"id":80,"codecid":7,
            "baseUrl":"https://example.org/80.m4s"}],"audio":[{"base_url":"https://example.org/audio.m4s"}]}}""") else null }
        val track = play(web).tracks.single()
        assertEquals(80,track.quality)
        assertEquals("https://example.org/audio.m4s",track.audio)
        assertEquals(RequestStage.PLAY.path,calls.last().url.encodedPath)
    }

    @Test fun restoreCooldownSurvivesNewLoginAttemptButSearchKeepsWorking() = runBlocking {
        val web = session("fake") { if (it == RequestStage.NAV) Reply("",503,"90") else null }
        val failure = runCatching { web.verify() }.exceptionOrNull() as ServiceError
        assertEquals(503,failure.status)
        val next = web.nextSession("fake2")
        assertTrue(runCatching { next.verify() }.exceptionOrNull() is ServiceError)
        assertEquals(2,calls.size)
        next.read(RequestStage.PUBLIC_SEARCH,mapOf("keyword" to "a + b"))
        assertEquals("a + b",calls.last().url.queryParameter("keyword"))
        assertFalse(calls.last().header("Cookie")!!.contains("fake;"))
    }

    @Test fun isolatedLoginErrorDoesNotExpireAccountUntilNavConfirms() = runBlocking {
        var expired = false
        var confirmed = false
        val web = session("fake",expired = { expired = true }) {
            if (it == RequestStage.PLAY || confirmed && it == RequestStage.NAV) Reply("""{"code":-101}""") else null
        }
        web.verify()
        assertTrue(runCatching { play(web) }.exceptionOrNull() is SignedOut)
        assertFalse(expired)
        web.read(RequestStage.DETAIL,emptyMap())
        assertFalse(expired)
        assertTrue(runCatching { play(web) }.exceptionOrNull() is SignedOut)
        confirmed = true
        assertTrue(runCatching { web.read(RequestStage.HOME,emptyMap()) }.exceptionOrNull() is SignedOut)
        assertTrue(expired)
    }
}
