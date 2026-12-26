package ink.tooru.bicobico.data

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

class MobileRecommendationsTest {
    private val device = DeviceInfo(23,"1.3.2","PICO","B3110","15") { 1 }

    private fun sign(query: String): String {
        val digest = MessageDigest.getInstance("MD5")
        digest.update(query.encodeToByteArray())
        return digest.digest("fixture-secret".encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun response(request: Request, code: Int, body: String, retryAfter: String? = null) =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .header("Content-Type","application/json")
            .apply { retryAfter?.let { header("Retry-After",it) } }
            .body(body.toResponseBody()).build()

    private fun api(http: OkHttpClient, clock: () -> Long = { 1700000000000L }) =
        MobileApi(MobileClient(
            appKey = "fixture-key",
            mobiApp = "android",
            localId = "fixture-local",
            sign = { query -> sign(query) }
        ),http,clock)

    private fun token(clock: Long = 1700000000000L) =
        MobileToken(7,"fixture-key/android","fixture-access","fixture-refresh",clock + 3_600_000)

    @Test fun recommendationIdentityIsOnlyVisibleOnTheDedicatedTransport() {
        val grant = MobileToken(1234567890123L,"fixture-key/android_hd","access","refresh",1000)
        val client = MobileClient("fixture-key","android_hd","fixture-local",sign = { sign(it) })
        val queued = Request.Builder().url("https://app.bilibili.com/x/v2/feed/index")
            .apply { recommendationIdentity(grant,client) }.build().protectMobile()
        assertNull(queued.header("buvid"))
        assertNull(queued.header("x-bili-mid"))
        assertNull(queued.header("x-bili-aurora-eid"))
        val wire = queued.mobileWire()
        assertEquals(listOf(client.recommendationBuvid(grant.mid)),wire.headers.values("buvid"))
        assertFalse(queued.toString().contains(wire.header("buvid")!!))
        assertEquals("1234567890123",wire.header("x-bili-mid"))
        assertEquals("UFYCQlQCAVkOXEtTUg",wire.header("x-bili-aurora-eid"))
    }

    @Test fun recommendationDeviceIsStablePerInstallationAndAccount() {
        fun client(seed: String) = AssetMobileProvider(installationId = { seed }) {
            "APP_KEY=fixture-key\nAPP_SECRET=fixture-secret\nLOCAL_ID=fixed-login-id".byteInputStream()
        }.mobileClient!!
        val first = client("install-a")
        val id = first.recommendationBuvid(1234567890123L)
        assertTrue(id.matches(Regex("XY[0-9A-F]{35}")))
        assertEquals(id.substring(2,5),"${id[7]}${id[17]}${id[27]}")
        assertEquals(id,client("install-a").recommendationBuvid(1234567890123L))
        assertNotEquals(id,client("install-b").recommendationBuvid(1234567890123L))
        assertNotEquals(id,first.recommendationBuvid(1234567890124L))
        assertEquals("fixed-login-id",first.localId)
        assertThrows(IllegalArgumentException::class.java) { first.recommendationBuvid(0) }
    }

    @Test fun parsesUpstreamMobileCardsWithFullMetadataAndIsolatesBadCards() {
        val data = JSONObject("""
        {
          "track_id":"home-track",
          "items":[
            {
              "card_goto":"av","title":"upstream","cover":"http://i0.hdslb.com/cover.jpg",
              "param":"2","player_args":{"aid":2,"cid":300,"duration":125},
              "cover_left_text_1":"1.2万播放","cover_left_text_2":"345弹幕",
              "args":{"up_name":"fixture-up","up_id":77,"tname":"fixture-tag"},
              "can_play":1,"ad_info":null,"track_id":"card-track",
              "dimension":{"width":1920,"height":1080,"rotate":0}
            },
            {
              "card_goto":"av","title":"duplicate","param":"2",
              "player_args":{"aid":2,"cid":301,"duration":1},"can_play":1
            },
            {"card_goto":"ad_av","title":"ad","bvid":"BV1ad0000000","can_play":1},
            {"card_goto":"ad_web_s","title":"ad","bvid":"BV1ad0000001","can_play":1},
            {
              "card_goto":"av","title":"ad-info","bvid":"BV1ad0000002",
              "can_play":1,"ad_info":{"creative_id":9}
            },
            {"card_goto":"av","title":"blocked","bvid":"BV1blocked00","can_play":0},
            {"card_goto":"bangumi","title":"pgc","bvid":"BV1pgc000000","can_play":1},
            {"card_goto":"av","title":"broken","player_args":"bad","param":"not-a-number"},
            {
              "goto":"av","bvid":"BVlegacy","title":"legacy",
              "pic":"//i0.hdslb.com/legacy.jpg","param":"88","cid":9,"duration":22,
              "args":{"up_name":"legacy-up","up_id":88,"tname":"legacy-tag"},
              "stat":{"view":9,"danmaku":4},"can_play":1
            }
          ]
        }
        """)
        val cards = mobileRecommendationCards(data,false)
        assertEquals(2,cards.size)
        val first = cards.first()
        assertEquals("BV1xx411c7mD",first.bvid)
        assertEquals(2L,first.aid)
        assertEquals(300L,first.cid)
        assertEquals(125L,first.duration)
        assertEquals("upstream",first.title)
        assertEquals("fixture-up",first.author)
        assertEquals("https://i0.hdslb.com/cover.jpg",first.cover)
        assertEquals(12_000L,first.views)
        assertEquals(345L,first.danmaku)
        assertEquals(77L,first.mid)
        assertEquals("fixture-tag",first.tag)
        assertEquals("card-track",first.recommendationTrack)
        assertEquals(1920f / 1080f,first.videoAspect!!,0.0001f)
        val legacy = cards.last()
        assertEquals("BVlegacy",legacy.bvid)
        assertEquals(88L,legacy.aid)
        assertEquals(9L,legacy.cid)
        assertEquals(22L,legacy.duration)
        assertEquals("legacy-up",legacy.author)
        assertEquals("https://i0.hdslb.com/legacy.jpg",legacy.cover)
        assertEquals(9L,legacy.views)
        assertEquals(4L,legacy.danmaku)
        assertEquals("home-track",legacy.recommendationTrack)
    }

    @Test fun playableVideoTargetsKeepServerOrderWithoutTreatingNonVideoIdsAsUploads() {
        val data = JSONObject("""{"items":[
          {"card_goto":"av","param":"2","title":"first"},
          {"card_goto":"variant","goto":"av","can_play":1,"param":"99","player_args":{"aid":3,"cid":43}},
          {"card_goto":"variant","uri":"bilibili://video/4?from=home","can_play":"1","player_args":{"aid":4,"cid":44}},
          {"card_goto":"av","param":"2","title":"duplicate"},
          {"card_goto":"ad_video","goto":"av","can_play":1,"player_args":{"aid":5,"cid":45}},
          {"card_goto":"live","param":"6","can_play":1},
          {"card_goto":"bangumi","param":"7","can_play":1,"player_args":{"aid":7,"cid":47}},
          {"card_goto":"web","param":"8","can_play":1},
          {"card_goto":"variant","goto":"av","param":"9","can_play":1},
          {"card_goto":"variant","goto":"av","can_play":0,"player_args":{"aid":10,"cid":50}},
          {"card_goto":"variant","goto":"av","can_play":1,"bvid":"BVwrong","player_args":{"aid":11,"cid":51}},
          {"card_goto":"av","param":"12"}
        ]}""")
        val cards = mobileRecommendationCards(data,false)
        assertEquals(listOf(2L,3L,4L,12L),cards.map { it.aid })
        assertEquals("first",cards.first().title)
    }

    @Test fun emptyFirstPageRequiresFallbackButEmptyLaterPageIsRealPaginationEnd() {
        assertThrows(ServiceError::class.java) {
            mobileRecommendationCards(JSONObject("""{"items":[]}"""),false)
        }
        assertThrows(ServiceError::class.java) {
            mobileRecommendationCards(JSONObject("""{"items":{}}"""),false)
        }
        assertThrows(ServiceError::class.java) {
            mobileRecommendationCards(JSONObject("{}"),false)
        }
        assertTrue(mobileRecommendationCards(JSONObject("""{"items":[]}"""),true).isEmpty())
        assertThrows(ServiceError::class.java) {
            mobileRecommendationCards(JSONObject("""{"items":{}}"""),true)
        }
    }

    @Test fun cacheDetailAndContinuousQueueRetainPlaybackIdentity() {
        val bvid = requireNotNull(aidToBvid(2))
        val data = JSONObject("""
        {"track_id":"page-track","items":[{
          "card_goto":"av","title":"cached","cover":"https://i0.hdslb.com/c.jpg",
          "player_args":{"aid":2,"cid":300,"duration":125},"param":"2",
          "args":{"up_name":"up","up_id":7},"cover_left_text_1":"12","cover_left_text_2":"3",
          "can_play":1,"ad_info":null
        }]}
        """)
        val card = mobileRecommendationCards(data,false).single()
        assertEquals("page-track",card.recommendationTrack)
        val decoded = requireNotNull(HomeRecommendations.decode(
            HomeRecommendations(listOf(card),2).encode()
        ))
        val cached = decoded.cards.single()
        assertEquals(bvid,cached.bvid)
        assertEquals(2L,cached.aid)
        assertEquals(300L,cached.cid)
        assertEquals(125L,cached.duration)
        assertEquals(12L,cached.views)
        assertEquals(3L,cached.danmaku)
        assertEquals("page-track",cached.recommendationTrack)
        assertEquals(2,decoded.nextIndex)

        val detail = ordinaryDetail(cached,JSONObject("""
        {
          "bvid":"$bvid","aid":2,"cid":999,"title":"base","pic":"https://i0.hdslb.com/c.jpg",
          "owner":{"name":"up","mid":7},
          "pages":[
            {"cid":300,"page":1,"part":"wanted part","duration":125},
            {"cid":301,"page":2,"part":"other part","duration":90}
          ]
        }
        """))
        assertEquals(300L,detail.clip.cid)
        assertEquals("wanted part",detail.clip.title)
        assertEquals(125L,detail.clip.duration)

        val queue = WatchQueue(WatchFilter()).append(listOf(card)).append(listOf(card)).start().next()
        assertEquals(bvid,queue.history.single().bvid)
        assertTrue(queue.upcoming.isEmpty())
        assertEquals(300L,queue.current!!.cid)
    }

    @Test fun transientFailuresRetryWithFreshTimestampAndSignature() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        val signed = CopyOnWriteArrayList<String>()
        var clock = 1700000000000L
        var attempt = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            attempt++
            when (attempt) {
                1 -> throw IOException("fixture disconnect")
                2 -> throw java.net.ConnectException("fixture connection failed")
                else -> response(request,200,ok("""{"items":[{
                    "card_goto":"av","title":"retried","cover":"https://i0.hdslb.com/r.jpg",
                    "player_args":{"aid":2,"cid":300,"duration":60},"param":"2",
                    "args":{"up_name":"up","up_id":7},"can_play":1,"ad_info":null
                }]}"""))
            }
        }.build()
        val api = MobileApi(MobileClient(
            "fixture-key","android","fixture-local",
            sign = { query -> signed += query; sign(query) }
        ),http) { clock }
        val waits = mutableListOf<Long>()
        api.retryWait = {
            waits += it
            clock += 1000
        }
        val cards = api.feed(0,token(clock),device,false)
        assertEquals("retried",cards.single().title)
        assertEquals(listOf(500L,1000L),waits)
        assertEquals(3,requests.size)
        assertEquals(3,signed.size)
        assertEquals(3,requests.map { it.url.queryParameter("ts") }.toSet().size)
        requests.forEachIndexed { index, request ->
            assertEquals(listOf(api.config.recommendationBuvid(7)),request.headers.values("buvid"))
            assertEquals("7",request.header("x-bili-mid"))
            assertEquals("Vg",request.header("x-bili-aurora-eid"))
            val query = request.url.encodedQuery!!.substringBefore("&sign=")
            assertEquals(signed[index],query)
            assertEquals(sign(query),request.url.queryParameter("sign"))
            assertEquals((1700000000L + index).toString(),request.url.queryParameter("ts"))
        }
    }

    @Test fun httpResponsesAreNotRetried() = runBlocking {
        for (status in listOf(502,503,504,400,403,412,429)) {
            val requests = CopyOnWriteArrayList<Request>()
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                requests += chain.request()
                response(chain.request(),status,"")
            }.build()
            val api = api(http)
            val waits = mutableListOf<Long>()
            api.retryWait = { waits += it }
            val failure = runCatching { api.feed(0,token(),device,false) }.exceptionOrNull()
            assertTrue(failure is ServiceError && failure.status == status)
            assertEquals(1,requests.size)
            assertTrue(waits.isEmpty())
            assertEquals(status >= 500,(failure as ServiceError).recoverable)
        }
    }

    @Test fun retryAfterStopsWithoutFallingBackOrReplaying() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            response(chain.request(),503,"",retryAfter = "7")
        }.build()
        val api = api(http)
        val waits = mutableListOf<Long>()
        api.retryWait = { waits += it }
        val failure = runCatching { api.feed(0,token(),device,false) }.exceptionOrNull()
        assertTrue(failure is ServiceError && !failure.recoverable && failure.status == 503)
        assertEquals(1,requests.size)
        assertTrue(waits.isEmpty())
    }

    @Test fun cancellationWhileWaitingStopsTheRetryLoop() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            throw IOException("fixture disconnect")
        }.build()
        val api = api(http)
        val waiting = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        api.retryWait = {
            waiting.complete(Unit)
            never.await()
        }
        val job = async { api.feed(0,token(),device,false) }
        waiting.await()
        job.cancelAndJoin()
        assertEquals(1,requests.size)
    }

    private fun ok(data: String) = """{"code":0,"data":$data}"""
}
