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

    @Test fun segmentUsesSignedWebSessionOnlyAndRejectsStaleOwner() = runBlocking {
        val owner = session("fake")
        val clip = Clip("","","","BVexample",cid = 7,aid = 9)
        val request = owner.segmentRequest(clip,2)
        assertEquals("api.bilibili.com",request.url.host)
        assertEquals("/x/v2/dm/web/seg.so",request.url.encodedPath)
        assertEquals("7",request.url.queryParameter("oid"))
        assertEquals("2",request.url.queryParameter("segment_index"))
        assertEquals("9",request.url.queryParameter("pid"))
        assertNotNull(request.url.queryParameter("w_rid"))
        assertTrue(request.header("Cookie")!!.startsWith("fake;"))
        assertNull(request.header("authorization"))
        owner.invalidate()
        assertTrue(runCatching { owner.segmentRequest(clip,1) }.exceptionOrNull() is CancellationException)
    }

    @Test fun guestInitializesOnceAndSignsConcurrentRequests() = runBlocking {
        val web = session()
        List(8) { part -> async { web.read(RequestStage.DETAIL,mapOf("bvid" to "BVtest","p" to "$part")) } }.awaitAll()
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
        logged.read(RequestStage.HOME,recommendationFields(2))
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
    )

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
        assertEquals("0",dash.url.queryParameter("voice_balance"))
        assertEquals("pre-load",dash.url.queryParameter("gaia_source"))
        assertEquals("true",dash.url.queryParameter("isGaiaAvoided"))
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

    @Test fun legacyFailuresShareVerificationAndIgnoreOldOwners() = runBlocking {
        var invalidated = 0
        var reply: Reply? = null
        val owner = session("fake",expired = { invalidated++ }) { if (it == RequestStage.NAV) reply else null }
        List(6) { async { owner.verify() } }.awaitAll()
        assertEquals(1,calls.count { it.url.encodedPath == RequestStage.NAV.path })
        val stamp = owner.verificationStamp()
        List(8) { async { owner.confirmLogin(stamp) } }.awaitAll()
        owner.confirmLogin(stamp)
        assertEquals(2,calls.count { it.url.encodedPath == RequestStage.NAV.path })
        assertEquals(0,invalidated)
        reply = Reply("blocked",412,"45")
        assertEquals(412,(runCatching { owner.confirmLogin(owner.verificationStamp()) }.exceptionOrNull() as ServiceError).status)
        assertEquals(0,invalidated)
        owner.invalidate()
        assertTrue(runCatching { owner.confirmLogin(stamp) }.exceptionOrNull() is CancellationException)
        session().confirmLogin(null)
        time += 46000
        reply = Reply("""{"code":-101}""")
        val next = owner.nextSession("new")
        assertTrue(runCatching { next.confirmLogin(null) }.exceptionOrNull() is SignedOut)
        assertEquals(1,invalidated)
    }

    @Test fun playerLaterAndSuggestionsRefreshOnceAfterSixHours() = runBlocking {
        val web = session("fake") { if (it == RequestStage.PLAYER) ok("""{"last_play_cid":7,"last_play_time":1000,
            "subtitle":{"subtitles":[{"subtitle_url":"//i.example.com/sub","lan":"zh"}]},
            "view_points":[{"from":1,"content":"chapter"}]}""") else null }
        web.verify()
        time += 21600000
        val stages = listOf(RequestStage.SUGGEST,RequestStage.SEARCH,RequestStage.PLAYER,RequestStage.LATER)
        val rows = stages.map { async { web.read(it,mapOf("bvid" to "BVabc","cid" to "7")) } }.awaitAll()
        assertEquals(2,calls.count { it.url.encodedPath == RequestStage.NAV.path })
        calls.takeLast(4).forEach { assertNotNull(it.url.queryParameter("w_rid")) }
        val first = web.read(RequestStage.PLAYER,mapOf("bvid" to "BVabc","cid" to "7"))
        assertEquals(1,calls.count { it.url.encodedPath == RequestStage.PLAYER.path })
        assertEquals(1000L,playerBookmark(first)!!.ms)
        assertEquals("zh",subtitleTracks(rows[2]).single().language)
        assertEquals("chapter",parseChapters(rows[2]).single().title)
        val fields = LaterFilter(true,true).fields(2)
        assertEquals("2",fields["viewed"])
        assertEquals("2",fields["pn"])
        assertEquals("true",fields["asc"])
        val data = JSONObject("""{"count":21,"list":[{"bvid":"BVone"}]}""")
        assertEquals("2",laterPage(data,1).next)
        assertNull(laterPage(data,2).next)
    }

    @Test fun liveRoomH5UsesUnsignedRoomIdAndOptionalMetadata() = runBlocking {
        val web = session(null) { stage ->
            if (stage == RequestStage.ROOM) ok("""{"room_info":{"uid":17,"title":"live","room_id":420,
                "area_name":"music","cover":"https://i0.hdslb.com/a.jpg"},
                "anchor_info":{"base_info":{"uname":"host"}},"watched_show":{"text_large":"3 人看过"}}""") else null
        }
        val source = Clip("before","old","","",room = 42)
        val data = web.read(RequestStage.ROOM,mapOf("room_id" to "42"))
        val url = calls.last().url
        assertEquals("api.live.bilibili.com",url.host)
        assertEquals("/xlive/web-room/v1/index/getH5InfoByRoom",url.encodedPath)
        assertEquals("room_id=42",url.encodedQuery)
        val result = liveDetail(source,data) { it }
        assertEquals(420L,result.clip.room)
        assertEquals(17L,result.clip.mid)
        assertEquals("live",result.clip.title)
        assertEquals("host",result.clip.author)
        assertEquals("3 人看过",result.clip.audience)
        assertEquals(listOf("music"),result.info.tags)
        assertEquals(source,liveDetail(source,org.json.JSONObject()) { it }.clip)
    }

    @Test fun liveGatewayStatusIsNotReclassifiedAsAConnectionFailure() = runBlocking {
        for (stage in listOf(RequestStage.ROOM,RequestStage.LIVE,RequestStage.CHAT)) {
            val web = session("fake") { if (it == stage) Reply("",503) else null }
            val failure = runCatching { web.read(stage,mapOf("id" to "42")) }.exceptionOrNull()
            assertTrue(failure is ServiceError && failure.status == 503)
            assertEquals(1,calls.count { it.url.encodedPath == stage.path })
        }
    }

    @Test fun liveSendAndPlayRefreshAndKeepTextOutOfQuery() = runBlocking {
        val web = session("fake; bili_jct=test") { if (it == RequestStage.SEND) Reply("""{"code":0}""") else null }
        web.verify()
        time += 21600000
        web.read(RequestStage.LIVE,mapOf("room_id" to "42"))
        time += 21600000
        web.submit(RequestStage.SEND,mapOf("roomid" to "42","msg" to "private"))
        assertEquals(3,calls.count { it.url.encodedPath == RequestStage.NAV.path })
        calls.filter { it.url.host == "api.live.bilibili.com" }.also { assertEquals(2,it.size) }.forEach {
            assertEquals("https://live.bilibili.com/42",it.header("Referer"))
            assertNotNull(it.url.queryParameter("w_rid"))
            assertFalse(it.url.toString().contains("private"))
            assertNull(it.url.queryParameter("csrf"))
        }
        val body = okio.Buffer().also { calls.last().body!!.writeTo(it) }.readUtf8()
        assertTrue(calls.last().body!!.isOneShot())
        assertEquals("form-data",calls.last().body!!.contentType()!!.subtype)
        for ((key,value) in mapOf("csrf_token" to "test","csrf" to "test","msg" to "private","roomid" to "42")) {
            assertTrue("name=\"$key\"" in body)
            assertEquals(value,body.substringAfter("name=\"$key\"").substringAfter("\r\n\r\n").substringBefore("\r\n"))
        }
    }

    @Test fun searchRefererCarriesTheSelectedTypeAndTerm() = runBlocking {
        val web = session("fake") { null }
        web.read(RequestStage.SEARCH,mapOf("search_type" to "video","keyword" to "a b"))
        assertEquals("https://search.bilibili.com/video?keyword=a%20b",calls.last().header("Referer"))
        assertEquals("https://search.bilibili.com",calls.last().header("Origin"))
    }

    @Test fun deniedOgvStopsBeforePgcOrHtml() = runBlocking {
        val clip = Clip("","","",episode = 1,cid = 2)
        for (failure in listOf(Reply("",429),Reply("""{"code":-101}"""),Reply("""{"code":-352}"""),
            Reply("""{"code":-10403}"""),ok("""{"arc":{"is_drm":true}}"""),
            ok("""{"not_playable_reason":{"message":"地区限制","code":4}}"""),
            ok("""{"video_info":{"is_preview":1}}"""),ok("""{"video_info":{"need_pay":1}}"""))) {
            val web = session { if (it == RequestStage.OGV) failure else null }
            assertTrue(runCatching { Bili.vodPlayback(clip,80,web,null,false,emptyList()) }.isFailure)
            assertEquals(RequestStage.OGV.path,calls.last().url.encodedPath)
            assertNotNull(calls.last().url.queryParameter("w_rid"))
        }
        assertFalse(calls.any { it.url.encodedPath.startsWith("/pgc/") })
    }

    @Test fun ogvAndLegacyEnvelopesKeepProgress() = runBlocking {
        val clip = Clip("","","",episode = 1,cid = 2)
        for (legacy in listOf(false,true)) {
            val web = session {
                when (it) {
                    RequestStage.OGV -> if (legacy) ok() else ok("""{"video_info":{},"watch_progress":{"current_progress":1234}}""")
                    RequestStage.PGC -> Reply("""{"code":0,"result":{"video_info":{},"play_view_business_info":{
                        "user_status":{"watch_progress":{"current_watch_progress":1234}}}}}""")
                    else -> null
                }
            }
            assertEquals(1234L,web.episodeFormats(clip,80).progress)
            assertEquals(if (legacy) RequestStage.PGC.path else RequestStage.OGV.path,calls.last().url.encodedPath)
            assertNotNull(calls.last().url.queryParameter("w_rid"))
            assertEquals("1315873",calls.last().url.queryParameter("web_location"))
            assertEquals(if (legacy) null else "ogv",calls.last().url.queryParameter("biz_type"))
        }
    }

    @Test fun guestCursorAndVideoContextArePreserved() = runBlocking {
        val web = session()
        val offset = JSONObject().put("key","a+b").toString()
        val result = JSONObject().put("cursor",JSONObject().put("all_count",26)
            .put("pagination_reply",JSONObject().put("next_offset",offset)))
        val page = guestComments(result,1,"")
        assertTrue(page.more)
        assertEquals(26,page.total)
        assertFalse(guestComments(result,2,offset).more)
        val params = guestCommentFields(3,1,false,page.offset!!)
        assertEquals("3",params["mode"])
        assertEquals("2",guestCommentFields(3,1,true,"")["mode"])
        web.read(RequestStage.COMMENTS,params)
        assertEquals(1,calls.size)
        assertNull(calls.single().header("Cookie"))
        assertEquals(offset,JSONObject(calls.single().url.queryParameter("pagination_str")!!).getString("offset"))
        web.read(RequestStage.PREVIEW,mapOf("bvid" to "BVabc","cid" to "7"))
        assertEquals("https://www.bilibili.com/video/BVabc",calls.last().header("Referer"))
    }

    @Test fun webWritesAreOneShotAndRequireCsrf() = runBlocking {
        val invalid = session("fake")
        assertTrue(runCatching { invalid.submit(RequestStage.LIKE,videoLikeFields(1,true)) }.isFailure)
        assertTrue(calls.isEmpty())
        val web = session("fake; bili_jct=test") {
            if (it == RequestStage.COIN) throw IOException("disconnected")
            if (it == RequestStage.LIKE) Reply("",503,"0") else null
        }
        assertTrue(runCatching { web.submit(RequestStage.LIKE,videoLikeFields(1,true)) }.isFailure)
        assertTrue(runCatching { web.submit(RequestStage.COIN,coinFields(1,1,2)) }.isFailure)
        web.submit(RequestStage.FAVORITE,folderFields(1,setOf(1),setOf(2)))
        val posts = calls.filter { it.method == "POST" }
        assertEquals(3,posts.size)
        val favorite = posts.single { it.url.encodedPath == "/x/v3/fav/resource/batch-deal" }
        assertEquals("https://www.bilibili.com/video/av1",favorite.header("Referer"))
        assertEquals("resources=1%3A2&add_media_ids=2&del_media_ids=1&csrf=test",
            okio.Buffer().also { favorite.body!!.writeTo(it) }.readUtf8())
        posts.forEach {
            assertTrue(it.body!!.isOneShot())
            assertNull(it.url.query)
            val form = okio.Buffer().also { sink -> it.body!!.writeTo(sink) }.readUtf8()
            assertTrue("csrf=test" in form)
        }
    }

    @Test fun malformedOrChallengedNavigationNeverExpiresLogin() = runBlocking {
        for (reply in listOf(Reply("""{"code":-101,"data":{"isLogin":true}}"""),
            Reply("""{"code":-101,"data":{"v_voucher":"challenge"}}"""),Reply("""{"code":0,"data":{}}"""))) {
            var expired = false
            val web = session("fake",expired = { expired = true }) { if (it == RequestStage.NAV) reply else null }
            assertTrue(runCatching { web.confirmLogin(null) }.exceptionOrNull() is ServiceError)
            assertFalse(expired)
        }
    }

    @Test fun liveAndLaterLimitsDoNotReplayOrAffectOtherStages() = runBlocking {
        val web = session("fake; bili_jct=test") {
            if (it == RequestStage.LIVE || it == RequestStage.LATER) Reply("",412,"80") else null
        }
        for (stage in listOf(RequestStage.LIVE,RequestStage.LATER)) {
            repeat(2) {
                assertEquals(412,(runCatching { web.read(stage,emptyMap()) }.exceptionOrNull() as ServiceError).status)
            }
            assertEquals(1,calls.count { it.url.encodedPath == stage.path })
        }
        web.read(RequestStage.SEARCH,emptyMap())
        assertEquals(RequestStage.SEARCH.path,calls.last().url.encodedPath)
    }
}
