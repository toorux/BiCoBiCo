package ink.tooru.bicobico.data

import android.content.SharedPreferences
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.json.JSONObject
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.spec.SecretKeySpec

class AccountIntegrationTest {
    private var clock = 1700000000000L
    private val device = DeviceInfo(23,"1.3.2","test","headset","15") { 1 }
    private val flags = mutableMapOf<String,Boolean>()
    private val strings = mutableMapOf<String,String>()
    private val editor = Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences.Editor::class.java)) {
        self,method,args -> when (method.name) {
            "putBoolean" -> { flags[args!![0] as String] = args[1] as Boolean; self }
            "putString" -> { strings[args!![0] as String] = args[1] as String; self }
            "apply" -> null
            else -> error(method.name)
        }
    }
    private val prefs = Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences::class.java)) {
        _,method,args -> when (method.name) {
            "getBoolean" -> flags[args!![0] as String] ?: args[1]
            "getString" -> strings[args!![0] as String] ?: args[1]
            "edit" -> editor
            else -> error(method.name)
        }
    } as SharedPreferences
    private val key = SecretKeySpec(ByteArray(16) { it.toByte() },"AES")
    private var disk: ByteArray? = null
    private var full = false
    private val store = object : AccountStore {
        override fun load() = disk?.let { unseal(key,it) }
        override fun save(value: String) {
            if (full) throw IOException()
            disk = seal(key,value)
        }
    }
    private var mid = 11L
    private var nav: Long? = null
    private var cookieMid: Long? = null
    private var code = 0
    private var missing = false
    private var logoutCode = 0
    private var navCookie: String? = null
    private var responseCookie: String? = null
    private var onSend: (() -> String)? = null
    private var onRefresh: (() -> String)? = null
    private var changeGrant: ((org.json.JSONObject) -> Unit)? = null
    private var beginReply: String? = null
    private var keyFailures = 0
    private var invalidKey = false
    private var bareSmsKey = false
    private var serverSmsKey = false
    private var lostLogin = false
    private val refreshPath = "/x/passport-login/oauth2/refresh_token"
    private val sendPath = "/x/passport-login/sms/send"
    private val sentReply = """{"code":0,"data":{"recaptcha_url":"","captcha_key":"test-sms-ticket"}}"""
    private fun challengeReply(id: Int) = """{"code":-105,"data":{"recaptcha_url":"https://passport.bilibili.com/verify?recaptcha_token=fixture-$id&gee_gt=example-gt&gee_challenge=challenge-$id"}}"""
    private fun rotated(id: Long = 11) = ok("""{"token_info":{"mid":$id,"expires_in":7200,
        "access_token":"rotated-$id","refresh_token":"next-$id"}}""")
    private var navDelay = 0L
    private val smsKeys by lazy {
        java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    }
    private val smsPublicKey by lazy { java.util.Base64.getEncoder().encodeToString(smsKeys.public.encoded) }
    private val serverSmsKeys by lazy {
        java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
    }
    private val serverSmsPublicKey by lazy {
        java.util.Base64.getEncoder().encodeToString(serverSmsKeys.public.encoded)
    }
    private var block: (() -> Unit)? = null
    private var beforeFeed: (() -> Unit)? = null
    private var feedReply: ((Request, Int) -> String)? = null
    private var feedCalls = 0
    private val requests = CopyOnWriteArrayList<Request>()
    private val images = """{"img_url":"https://example.org/${"a".repeat(32)}.png","sub_url":"https://example.org/${"b".repeat(32)}.png"}"""
    private fun ok(data: String) = """{"code":0,"data":$data}"""
    private var beforeRequest: (Request) -> Unit = {}
    private var decorate: Response.Builder.(String) -> Unit = {}
    private var beforeCall: (Call) -> Unit = {}
    private val startedCalls = CopyOnWriteArrayList<Call>()
    private val transport = OkHttpClient.Builder().eventListenerFactory {
        object : EventListener() {
            override fun callStart(call: Call) { startedCalls.add(call) }
        }
    }.addInterceptor { chain ->
        val req = chain.request()
        requests.add(req)
        beforeCall(chain.call())
        beforeRequest(req)
        val path = req.url.encodedPath
        val id = nav ?: req.header("Cookie")?.substringAfter("SESSDATA=test")?.substringBefore(';')?.toLongOrNull() ?: mid
        val body = when (path) {
            "/x/web-interface/archive/related" -> ok("""[{"bvid":"BVrelated","title":"related","aid":1,"cid":2}]""")
            "/x/sys-msg/query_notify_list" -> if (req.url.queryParameter("cursor") == null)
                ok("""[{"id":9,"cursor":31,"title":"first"},{"id":8,"cursor":27,"title":"last"}]""")
                else ok("""[{"id":7,"cursor":19,"title":"older"}]""")
            "/x/web-interface/history/cursor" -> if (req.url.queryParameter("max") == "0")
                ok("""{"list":[{"kid":987,"history":{"oid":123,"business":"archive","cid":456,"bvid":"BVtest"},"view_at":456}]}""")
                else ok("""{"list":[]}""")
            "/x/msgfeed/unread" -> ok("""{"reply":1,"at":2,"like":3,"sys_msg":4}""")
            "/session_svr/v1/session_svr/single_unread" -> ok("""{"follow_unread":1,"unfollow_unread":2,
                "biz_msg_follow_unread":3,"biz_msg_unfollow_unread":4,"unfollow_push_msg":5,"custom_unread":6,
                "dustbin_unread":100}""")
            "/x/safecenter/captcha/pre" -> ok("""{"recaptcha_token":"test-pre","gee_gt":"test-gt-id","gee_challenge":"test-challenge"}""")
            "/x/passport-login/captcha" -> ok("""{"token":"test-web","geetest":{"gt":"test-gt-id","challenge":"test-challenge"}}""")
            "/x/passport-login/web/sms/send" -> ok("""{"captcha_key":"test-web-ticket"}""")
            sendPath -> onSend?.invoke() ?: sentReply
            refreshPath -> onRefresh?.invoke() ?: rotated()
            "/x/passport-login/web/key" -> {
                if (keyFailures-- > 0) throw IOException()
                if (invalidKey) ok("""{"key":"malformed"}""") else if (bareSmsKey)
                    ok("""{"key":"$smsPublicKey"}""") else
                ok("""{"key":"-----BEGIN PUBLIC KEY-----\n${
                    if (serverSmsKey) serverSmsPublicKey else smsPublicKey
                }\n-----END PUBLIC KEY-----"}""")
            }
            "/x/passport-login/login/sms" -> if (lostLogin) throw IOException() else if (code != 0) """{"code":$code}""" else ok("""
                {"token_info":{"mid":$mid,"expires_in":3600,"access_token":"test-access-$mid"
                ${if (missing) "" else ",\"refresh_token\":\"test-next\""}},
                "cookie_info":{"cookies":[{"name":"DedeUserID","value":"${cookieMid ?: mid}"},
                {"name":"SESSDATA","value":"test$mid"},{"name":"bili_jct","value":"test-csrf-$mid"}]}}
            """)
            "/x/passport-tv-login/qrcode/auth_code" -> beginReply ?:
                ok("""{"url":"https://passport.bilibili.com/test","auth_code":"test-ticket"}""")
            "/x/passport-tv-login/qrcode/poll" -> if (code != 0) """{"code":$code}""" else ok("""
                {"mid":$mid,"expires_in":3600,"access_token":"test-access-$mid",
                ${if (missing) "" else "\"refresh_token\":\"test-next\","}
                "cookie_info":{"cookies":[{"name":"DedeUserID","value":"${cookieMid ?: mid}"},
                {"name":"SESSDATA","value":"test$mid"},{"name":"bili_jct","value":"test-csrf-$mid"}]}}
            """)
            "/x/passport-login/web/qrcode/generate" -> ok("""{"url":"https://passport.bilibili.com/example","qrcode_key":"web-test"}""")
            "/x/passport-login/web/qrcode/poll" -> ok("""{"code":0}""")
            "/x/passport-login/web/login/sms" -> ok("""{"status":0}""")
            RequestStage.CONTEXT.path -> ok("""{"b_3":"test","b_4":"test"}""")
            RequestStage.NAV.path -> {
                clock += navDelay
                ok("""{"isLogin":true,"mid":$id,"uname":"user$id","wbi_img":$images}""")
            }
            RequestStage.HOME.path -> ok("""{"item":[{"bvid":"BVweb","title":"web"}]}""")
            "/login/exit/v2" -> """{"code":$logoutCode}"""
            "/x/v2/feed/index" -> {
                feedCalls++
                beforeFeed?.invoke()
                feedReply?.invoke(req,feedCalls)
                    ?: ok("""{"items":[{"goto":"av","bvid":"BVtest","title":"test","param":"5"}]}""")
            }
            "/x/test" -> { block?.invoke(); ok("{}") }
            else -> ok("{}")
        }
        val reply = if (changeGrant != null && (path.endsWith("/login/sms") || path.endsWith("/qrcode/poll")))
            org.json.JSONObject(body).apply { changeGrant!!(getJSONObject("data")) }.toString()
        else body
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("local")
            .body(reply.toResponseBody()).apply {
                decorate(path)
                if (path == "/x/passport-login/web/qrcode/poll" || path == "/x/passport-login/web/login/sms")
                    addHeader("Set-Cookie","SESSDATA=test$mid; Domain=bilibili.com; Path=/; Secure")
                if (path == RequestStage.NAV.path) navCookie?.let { addHeader("Set-Cookie",it) }
                if (path == "/x/test") responseCookie?.let { addHeader("Set-Cookie",it) }
            }.build()
    }.build()
    private val credentials = "APP_KEY=local\nAPP_SECRET=synthetic-only\n"
    private val identity = "MOBI_APP=test-app\nLOCAL_ID=test-id\n"
    private fun provider(contents: String?): MobileProvider = AssetMobileProvider { path ->
        assertEquals("mobile-auth.properties",path)
        contents?.byteInputStream() ?: throw IOException()
    }
    private val authorized = provider(credentials + identity)
    private val config = requireNotNull(authorized.mobileClient)
    private fun account(client: MobileClient? = config) =
        Account(prefs,store,transport,device,client,now = { clock },elapsed = { clock })
    private suspend fun Account.loginDual() = assertEquals(ScanStatus.Done,poll(begin()))

    @Test fun systemArrayUsesFirstCursorForReadAndLastForPagination() = runBlocking {
        val a = account()
        a.loginDual()
        val first = a.inbox(Inbox.SYSTEM)
        assertEquals(listOf("9","8"),first.items.map { it.key })
        assertEquals(InboxCursor(27),first.next)
        assertEquals("7",a.inbox(Inbox.SYSTEM,first.next).items.single().key)
        val ack = requests.single { it.url.encodedPath == "/x/sys-msg/update_cursor" }
        assertEquals("GET",ack.method)
        assertEquals("31",ack.url.queryParameter("cursor"))
        assertEquals(csrf(ack.header("Cookie")!!),ack.url.queryParameter("csrf"))
        assertEquals("27",requests.last().url.queryParameter("cursor"))
    }

    @Test fun chatOperationsSendOnlyTheFieldsForThatEndpoint() = runBlocking {
        val a = account()
        a.loginDual()
        a.changeChat(42,ChatAction.READ,seq = 123)
        val ack = requests.last()
        assertEquals("GET",ack.method)
        assertEquals("123",ack.url.queryParameter("ack_seqno"))
        assertNotNull(ack.url.queryParameter("w_rid"))
        assertNull(ack.body)
        for (action in listOf(ChatAction.MUTE,ChatAction.UNMUTE,ChatAction.REPORT,ChatAction.PIN)) {
            a.changeChat(42,action,content = "123",reportReason = 4)
            val req = requests.last()
            assertEquals("POST",req.method)
            assertNull(req.url.query)
            val body = okio.Buffer().also { req.body!!.writeTo(it) }.readUtf8()
            assertEquals(action == ChatAction.PIN,"w_rid=" in body)
            assertEquals(action != ChatAction.REPORT,"csrf_token=" in body)
            assertTrue("csrf=" in body)
        }
    }

    @Test fun publicAndSignedReadsKeepRequestContextSeparate() = runBlocking {
        val a = account()
        a.comments(91,1,false,42,1)
        val guest = requests.last()
        assertEquals("/x/v2/reply/reply",guest.url.encodedPath)
        assertNull(guest.url.queryParameter("csrf"))
        assertNull(guest.header("Cookie"))
        assertNull(guest.url.queryParameter("ps"))
        a.loginDual()
        a.comments(91,2,false,42,1)
        val signed = requests.last()
        assertEquals("42",signed.url.queryParameter("root"))
        assertEquals("2",signed.url.queryParameter("pn"))
        assertEquals(csrf(signed.header("Cookie")!!),signed.url.queryParameter("csrf"))
        a.library(Destination(Shelf.BLOCKED),null)
        val blocked = requests.last()
        assertEquals("50",blocked.url.queryParameter("ps"))
        assertEquals("jsonp",blocked.url.queryParameter("jsonp"))
        assertEquals(csrf(blocked.header("Cookie")!!),blocked.url.queryParameter("csrf"))
        a.library(Destination(Shelf.FAVORITES,77),"3")
        assertEquals("media_id=77&pn=3&ps=20&keyword=&order=mtime&type=0&tid=0&platform=web",requests.last().url.query)
        a.readWithCsrf(dynamicDetailPath("123"))
        val detail = requests.last()
        assertEquals("123",detail.url.queryParameter("id"))
        assertEquals("Athena",detail.url.queryParameter("gaia_source"))
        assertEquals("333.1330",detail.url.queryParameter("web_location"))
        assertTrue("opusBigCover" in detail.url.queryParameter("features")!!)
        assertEquals(csrf(detail.header("Cookie")!!),detail.url.queryParameter("csrf"))
    }

    @Test fun dynamicThumbSendsExplicitJsonActionsWithTheSessionCookie() = runBlocking {
        val a = account()
        val id = "10000000000000000001"
        assertTrue(runCatching { a.likePost(id,true) }.exceptionOrNull() is SignedOut)
        a.loginDual()
        for (up in listOf(1,2)) {
            a.likePost(id,up == 1)
            val request = requests.last()
            assertEquals("POST",request.method)
            assertEquals("/x/dynamic/feed/dyn/thumb",request.url.encodedPath)
            assertEquals(csrf(request.header("Cookie")!!),request.url.queryParameter("csrf"))
            val body = requireNotNull(request.body)
            assertTrue(body.isOneShot())
            assertEquals("json",body.contentType()?.subtype)
            val json = JSONObject(Buffer().also { body.writeTo(it) }.readUtf8())
            assertEquals(id,json.get("dyn_id_str"))
            assertEquals(up,json.get("up"))
        }
        assertEquals(2,requests.count { it.url.encodedPath == "/x/dynamic/feed/dyn/thumb" })
    }

    @Test fun onlyConfirmedLikesChangeCachedDynamicPages() = runBlocking {
        val a = account()
        a.loginDual()
        val target = Destination(Shelf.FEED)
        val entry = requireNotNull(dynamic(JSONObject("""{"id_str":"123","modules":{
            "module_author":{},"module_dynamic":{"desc":{"text":"动态"}},
            "module_stat":{"like":{"count":8,"status":false}}}}""")))
        a.dynamicPages.load(target,null,false) { Page(listOf(entry)) }
        fun cached() = requireNotNull(a.dynamicPages.cached(target)?.entries?.single()?.post)
        a.likePost("123",true)
        assertTrue(cached().liked)
        assertEquals(9L,cached().likes)
        decorate = { path ->
            if (path == "/x/dynamic/feed/dyn/thumb") body("""{"code":-111}""".toResponseBody())
        }
        assertTrue(runCatching { a.likePost("123",false) }.exceptionOrNull() is ServiceError)
        assertTrue(cached().liked)
        assertEquals(9L,cached().likes)
    }

    @Test fun deletingHistoryUsesOneAuthenticatedPostEvenWithProgressSyncOff() = runBlocking {
        val a = account()
        a.loginDual()
        a.enableProgress(false)
        val viewing = viewingTestPreferences()
        val row = a.library(Destination(Shelf.HISTORY),null).entries.single()
        val clip = row.clip!!.copy(historyMs=38000,viewedAt=500)
        viewing.recordViewing(clip)
        val merged = mergeViewingHistory(listOf(row),viewing.localViewingHistory()).single()
        val version = a.historyVersion
        a.progress.deleteHistory(merged,viewing,a.revision)
        val req = requests.single { it.url.encodedPath == "/x/v2/history/delete" }
        assertEquals("POST",req.method)
        assertEquals("api.bilibili.com",req.url.host)
        assertNull(req.url.query)
        assertEquals("https://www.bilibili.com",req.header("Referer"))
        assertEquals("Dart/3.6 (dart:io)",req.header("User-Agent"))
        assertEquals("br,gzip",req.header("Accept-Encoding"))
        assertEquals("prod",req.header("env"))
        assertEquals(BASE_CLIENT,req.header("app-key"))
        assertEquals("sh001",req.header("x-bili-aurora-zone"))
        assertEquals("11",req.header("x-bili-mid"))
        assertEquals("UFU",req.header("x-bili-aurora-eid"))
        assertEquals(a.historyWeb.auth,req.header("Cookie"))
        assertNull(req.header("Authorization"))
        assertNull(req.header("buvid"))
        assertEquals("application/x-www-form-urlencoded",req.body!!.contentType().toString())
        assertTrue(req.body!!.isOneShot())
        val body = Buffer().also { req.body!!.writeTo(it) }.readUtf8().split('&')
        assertEquals(listOf("kid=archive_987","jsonp=jsonp","csrf=" + csrf(req.header("Cookie")!!)),body)
        val queued = startedCalls.single { it.request().url.encodedPath == "/x/v2/history/delete" }.request()
        assertNull(queued.header("Cookie"))
        assertNull(queued.header("x-bili-mid"))
        assertNull(queued.header("x-bili-aurora-eid"))
        assertTrue(viewing.localViewingHistory().isEmpty())
        assertEquals(version+1,a.historyVersion)
    }

    @Test fun deviceShelfLooksUpServerKidAndDeletesAllPartsEvenWithProgressSyncOff() = runBlocking {
        val a = account()
        a.loginDual()
        a.enableProgress(false)
        val viewing = viewingTestPreferences()
        val clip = Clip("视频","","","BVtest",aid=123,cid=789,historyMs=23000)
        viewing.recordViewing(clip.copy(cid=456))
        viewing.recordViewing(clip)
        val local = viewing.localViewingHistory().first()
        val row = Entry(local.title,"","",local)
        val version = a.historyVersion
        beforeRequest = { request ->
            if (request.url.encodedPath == HISTORY_DELETE) {
                assertEquals(2,viewing.localViewingHistory().size)
                assertEquals(version,a.historyVersion)
            }
        }
        a.progress.deleteHistory(row,viewing,a.revision)
        val lookup = requests.single { it.url.encodedPath == "/x/web-interface/history/cursor" }
        val post = requests.single { it.url.encodedPath == HISTORY_DELETE }
        assertEquals(a.historyWeb.auth,lookup.header("Cookie"))
        assertEquals(lookup.header("Cookie"),post.header("Cookie"))
        assertEquals("POST",post.method)
        assertEquals("kid=archive_987&jsonp=jsonp&csrf=" + csrf(post.header("Cookie")!!),
            Buffer().also { post.body!!.writeTo(it) }.readUtf8())
        assertTrue(viewing.localViewingHistory().isEmpty())
        assertEquals(version+1,a.historyVersion)
        assertTrue(requests.none { it.url.encodedPath.endsWith("/heartbeat") })
    }

    @Test fun deviceHistoryFindsOtherEpisodeOnNextCloudPageAndKeepsLocalDataOnRejection() = runBlocking {
        val a = account()
        a.loginDual()
        val viewing = viewingTestPreferences()
        val clip = Clip("剧集","","",aid=12,cid=34,season=56,episode=78,historyMs=21000)
        viewing.recordViewing(clip.copy(episode=79,cid=35))
        viewing.recordViewing(clip)
        val row = mergeViewingHistory(emptyList(),viewing.localViewingHistory()).first()
        var reject = true
        decorate = { path ->
            if (path == "/x/web-interface/history/cursor" && requests.last().url.queryParameter("max") == "123")
                body(ok("""{"list":[{"kid":56,"history":{"business":"pgc","epid":80,"oid":888,"cid":99}}]}""").toResponseBody())
            if (path == HISTORY_DELETE && reject) body("""{"code":-111}""".toResponseBody())
        }
        val failure = runCatching { a.progress.deleteHistory(row,viewing,a.revision) }.exceptionOrNull()
        assertEquals(-111,(failure as ServiceError).status)
        assertEquals(2,viewing.localViewingHistory().size)
        assertEquals(21000L,viewing.getLong(clip.key,0))
        val post = requests.single { it.url.encodedPath == HISTORY_DELETE }
        assertTrue("kid=pgc_56" in Buffer().also { post.body!!.writeTo(it) }.readUtf8().split('&'))
        reject = false
        a.progress.deleteHistory(row,viewing,a.revision)
        assertEquals(2,requests.count { it.url.encodedPath == HISTORY_DELETE })
        assertTrue(viewing.localViewingHistory().isEmpty())
    }

    @Test fun switchingAccountsDuringHistoryLookupCannotDeleteCloudOrDeviceData() = runBlocking {
        val a = account()
        a.loginDual()
        val viewing = viewingTestPreferences()
        viewing.recordViewing(Clip("视频","","","BVtest",aid=123,cid=456,historyMs=23000))
        val local = viewing.localViewingHistory().single()
        val row = Entry(local.title,"","",local)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        beforeRequest = {
            if (it.url.encodedPath == "/x/web-interface/history/cursor") {
                started.countDown()
                release.await(5,TimeUnit.SECONDS)
            }
        }
        val revision = a.revision
        val deletion = async(Dispatchers.IO) { runCatching { a.progress.deleteHistory(row,viewing,revision) } }
        assertTrue(started.await(5,TimeUnit.SECONDS))
        try { a.switchTo(0) } finally { release.countDown() }
        assertTrue(deletion.await().exceptionOrNull() is CancellationException)
        assertEquals(local,viewing.localViewingHistory().single())
        assertTrue(requests.none { it.url.encodedPath == HISTORY_DELETE })
    }

    @Test fun onlyGuestHistoryCanBeDeletedWithoutBilibili() = runBlocking {
        val a = account()
        val viewing = viewingTestPreferences()
        val clip = Clip("视频","","","BVtest",aid=123,cid=789,historyMs=23000)
        viewing.recordViewing(clip.copy(cid=456))
        viewing.recordViewing(clip)
        val row = Entry(clip.title,"","",viewing.localViewingHistory().first())
        assertTrue(runCatching { a.progress.deleteHistory(row.copy(historyKid="archive_987"),viewing,a.revision) }
            .exceptionOrNull() is SignedOut)
        a.progress.deleteHistory(row,viewing,a.revision)
        assertEquals(456L,viewing.localViewingHistory().single().cid)
        assertTrue(requests.isEmpty())
    }

    @Test fun rejectedStaleOrUnmatchedHistoryDeleteLeavesProgressIntact() = runBlocking {
        val a = account()
        a.loginDual()
        val viewing = viewingTestPreferences()
        val clip = Clip("剧集","","",aid=12,cid=34,season=56,episode=78,historyMs=21000)
        val row = Entry(clip.title,"","",clip,historyKid="pgc_56")
        viewing.recordViewing(clip)
        val version = a.historyVersion
        decorate = { path ->
            if (path == "/x/v2/history/delete") body("""{"code":-111}""".toResponseBody())
        }
        val failed = runCatching { a.progress.deleteHistory(row,viewing,a.revision) }.exceptionOrNull()
        assertEquals(-111,(failed as ServiceError).status)
        val local = row.copy(clip=viewing.localViewingHistory().single(),historyKid=null)
        val missing = runCatching { a.progress.deleteHistory(local,viewing,a.revision) }
        assertTrue(missing.exceptionOrNull() is ServiceError)
        assertEquals(2,requests.count { it.url.encodedPath == "/x/web-interface/history/cursor" })
        val stale = runCatching { a.progress.deleteHistory(row,viewing,a.revision-1) }.exceptionOrNull()
        assertTrue(stale is CancellationException)
        assertEquals(21000L,viewing.localViewingHistory().single().historyMs)
        assertEquals(version,a.historyVersion)
        val req = requests.single { it.url.encodedPath == "/x/v2/history/delete" }
        assertTrue("kid=pgc_56" in Buffer().also { req.body!!.writeTo(it) }.readUtf8().split('&'))
    }

    @Test fun historyDeletionRequiresNumericSuccessAndDecodesPiliPlusEncodings() = runBlocking {
        val a = account()
        a.loginDual()
        val viewing = viewingTestPreferences()
        val row = archive(JSONObject("""{"kid":7,"history":{"business":"live","oid":7}}"""))!!
        viewing.recordViewing(row.clip!!)
        for (response in listOf("""{"code":"0"}""","""{"code":0.1}""","{}")) {
            decorate = { path -> if (path == HISTORY_DELETE) body(response.toResponseBody()) }
            assertTrue(runCatching { a.progress.deleteHistory(row,viewing,a.revision) }.isFailure)
            assertEquals(7L,viewing.localViewingHistory().single().room)
        }
        // Node zlib.brotliCompressSync on {"code":0}.
        val brotli = java.util.Base64.getDecoder().decode("iwSAeyJjb2RlIjowfQM=")
        val gzip = java.io.ByteArrayOutputStream().apply {
            java.util.zip.GZIPOutputStream(this).use { it.write("""{"code":0}""".toByteArray()) }
        }.toByteArray()
        for ((type,bytes) in mapOf("br" to brotli,"gzip" to gzip)) {
            viewing.recordViewing(row.clip)
            decorate = { path ->
                if (path == HISTORY_DELETE) header("Content-Encoding",type)
                    .body(bytes.toResponseBody())
            }
            a.progress.deleteHistory(row,viewing,a.revision)
            assertTrue(viewing.localViewingHistory().isEmpty())
        }
        assertEquals(5,requests.count { it.url.encodedPath == HISTORY_DELETE })
    }

    @Test fun historyAndRelationsUseControllerParameters() = runBlocking {
        val a = account()
        a.loginDual()
        val history = Destination(Shelf.HISTORY)
        val page = a.library(history,null)
        assertEquals("&max=123&view_at=456",page.next)
        assertNull(a.library(history,page.next).next)
        val historyUrls = requests.filter { it.url.encodedPath.endsWith("/history/cursor") }.map { it.url.query }
        assertEquals(listOf("type=all&ps=20&max=0&view_at=0","type=all&ps=20&max=123&view_at=456"),historyUrls)
        a.library(Destination(Shelf.FANS),"2")
        assertEquals("/x/relation/fans",requests.last().url.encodedPath)
        assertEquals("vmid=11&pn=2&ps=20&order=desc&order_type=attention",requests.last().url.query)
        a.library(Destination(Shelf.FOLLOWING),null)
        assertEquals("vmid=11&pn=1&ps=20&order=desc&order_type=",requests.last().url.query)
        a.relation(42,1)
        val req = requests.last()
        assertEquals("POST",req.method)
        assertEquals("https://space.bilibili.com/42/dynamic",req.header("Referer"))
        assertEquals("https://space.bilibili.com",req.header("Origin"))
        assertEquals("333.1387",JSONObject(req.url.queryParameter("x-bili-device-req-json")!!).getString("spmid"))
        assertEquals(100,JSONObject(req.url.queryParameter("statistics")!!).getInt("appId"))
    }

    @Test fun unreadCountsIncludePrivateMessagesOnTheExactAuthorizedRoute() = runBlocking {
        val a = account()
        a.loginDual()
        val counts = a.unreadByInbox()
        assertEquals(mapOf(Inbox.REPLY to 1,Inbox.AT to 2,Inbox.LIKE to 3,
            Inbox.SYSTEM to 4,Inbox.PRIVATE to 21),counts)
        assertEquals(31,counts.values.sum())
        a.inboxCounts = counts
        val reply = Message("发送者",1,"","回复",1,key = "42")
        val marks = NoticeMarks().page(listOf(reply),counts[Inbox.REPLY],false)
        a.noticeMarks[Inbox.REPLY] = marks
        assertEquals(31,a.unreadCount)
        a.inboxCounts = counts + (Inbox.REPLY to 0)
        assertEquals(31,a.unreadCount)
        a.noticeMarks[Inbox.REPLY] = marks.open(reply.noticeKey)
        assertEquals(30,a.unreadCount)
        a.setBadge(false)
        assertEquals(0,a.unreadCount)
        assertTrue(a.noticeMarks.isEmpty())
        val req = requests.single { it.url.encodedPath.endsWith("/single_unread") }
        assertEquals("GET",req.method)
        assertEquals("api.vc.bilibili.com",req.url.host)
        assertEquals("0",req.url.queryParameter("unread_type"))
        assertEquals("333.1365",req.url.queryParameter("web_location"))
        assertEquals("https://message.bilibili.com",req.header("Origin"))
        assertTrue(req.header("Cookie").orEmpty().contains("SESSDATA=test11"))
        assertFalse(webTarget(req.url.newBuilder().addPathSegment("other").build()))
        assertFalse(webTarget(req.url.newBuilder().host("example.invalid").build()))
    }

    @Test fun incompleteAssetBlocksBothNewLoginsWithoutNetwork() = runBlocking {
        for (contents in listOf(null,"","APP_KEY=\nAPP_SECRET=\n",identity + "APP_KEY=local",
            identity + "APP_SECRET=synthetic-only",identity + "APP_KEY=local\nAPP_SECRET= \t",
            "APP_KEY=  \nAPP_SECRET=fixture\nMOBI_APP=android_hd",
            credentials + identity + "bad=\\uxxxx")) {
            disk = null
            requests.clear()
            val a = account(provider(contents).mobileClient)
            assertFalse(a.supportsMobile)
            assertTrue(runCatching { a.begin() }.exceptionOrNull()?.message == LOGIN_UNAVAILABLE)
            assertTrue(runCatching { a.sendTestSms() }.exceptionOrNull()?.message == LOGIN_UNAVAILABLE)
            assertTrue(requests.isEmpty())
        }
    }

    @Test fun configuredScanFailsInsteadOfSilentlyBecomingWebOnly() = runBlocking {
        beginReply = """{"code":-403,"message":"denied"}"""
        val a = account()
        val failure = runCatching { a.begin() }.exceptionOrNull()
        assertTrue(failure is ServiceError && failure.status == -403)
        assertTrue(requests.any { it.url.encodedPath.endsWith("/auth_code") })
        assertTrue(requests.none { it.url.encodedPath.endsWith("/qrcode/generate") })
        assertNull(a.user)
    }

    @Test fun freshLoginUsesMobileRecommendationAndAssignedDmWithoutExtraSetup() = runBlocking {
        val a = account()
        assertNull(a.videoWeb.dmApp)
        a.loginDual()
        assertTrue(a.mobileFeed && a.mobileDm)
        assertEquals("test-app",a.videoWeb.dmApp)
        assertEquals("BVtest",a.recommendations(0,false).single().bvid)
        assertEquals("/x/v2/feed/index",requests.last().url.encodedPath)
        assertNull(requests.last().header("Cookie"))
        assertNotNull(requests.last().url.queryParameter("access_key"))
        a.switchTo(0)
        assertNull(a.videoWeb.dmApp)
        assertNull(a.videoWeb.lease)
        assertNull(a.homeWeb.lease)
    }

    @Test fun qrGrantRespectsExplicitlyDisabledFeedAndIdentifiedDm() = runBlocking {
        flags["mobileFeed"] = false
        flags["mobileDm"] = false
        val qr = requireNotNull(provider(credentials + identity).mobileClient)
        val a = account(qr)
        a.loginDual()
        assertFalse(a.mobileFeed)
        assertFalse(a.mobileDm)
        assertEquals("BVweb",a.recommendations(0,false).single().bvid)
        assertTrue(requests.last().header("Cookie")!!.contains("test11"))
        assertNull(requests.last().url.queryParameter("access_key"))
        assertNull(a.videoWeb.dmApp)
        assertNull(qr.renew)
        assertFalse(a.canRevoke(11))
    }

    @Test fun recommendationSourcePersistsAndOnlyChangesTheFeedProtocol() = runBlocking {
        val client = provider(credentials).mobileClient
        val a = account(client)
        assertTrue(a.keepHomeOnRefresh)
        assertEquals(RecommendationSource.PHONE,a.recommendationSource)
        a.loginDual()
        val owner = a.web
        val phoneKey = a.homeCacheKey
        a.updateKeepHomeOnRefresh(false)
        a.updateRecommendationSource(RecommendationSource.TABLET)
        assertSame(owner,a.web)
        assertFalse(a.homeCards(0,false).fromWeb)
        val tablet = requests.last()
        assertEquals("pad",tablet.url.queryParameter("device"))
        assertEquals("android_hd",tablet.url.queryParameter("mobi_app"))
        assertEquals(HD_BUILD.toString(),tablet.url.queryParameter("build"))
        assertEquals(5,JSONObject(tablet.url.queryParameter("statistics")!!).getInt("appId"))
        assertEquals("11",tablet.header("x-bili-mid"))
        assertEquals(HD_AGENT,tablet.header("User-Agent"))
        val tabletKey = a.homeCacheKey
        val restored = account(client)
        restored.restore()
        assertEquals(RecommendationSource.TABLET,restored.recommendationSource)
        assertFalse(restored.keepHomeOnRefresh)
        assertFalse(restored.homeCards(1,true).fromWeb)
        assertEquals("1",requests.last().url.queryParameter("idx"))
        assertEquals("pad",requests.last().url.queryParameter("device"))
        restored.updateRecommendationSource(RecommendationSource.WEB)
        assertTrue(restored.homeCards(0,false).fromWeb)
        assertEquals(3,setOf(phoneKey,tabletKey,restored.homeCacheKey).size)
        restored.updateRecommendationSource(RecommendationSource.PHONE)
        assertFalse(restored.homeCards(0,false).fromWeb)
        assertEquals("phone",requests.last().url.queryParameter("device"))
    }

    @Test fun mobileSettingsPersistIndependentlyWithoutReplacingSessions() = runBlocking {
        flags["mobileFeed"] = false
        flags["mobileDm"] = false
        val a = account()
        a.loginDual()
        val owner = a.videoWeb
        a.enableMobileDm(true)
        assertSame(owner,a.videoWeb)
        assertEquals("test-app",owner.dmApp)
        assertEquals("BVweb",a.recommendations(0,false).single().bvid)
        val restored = account()
        restored.restore()
        assertTrue(restored.mobileDm)
        assertFalse(restored.mobileFeed)
        assertEquals("test-app",restored.videoWeb.dmApp)
        restored.enableMobileFeed(true)
        restored.enableMobileDm(false)
        assertNull(restored.videoWeb.dmApp)
        assertEquals("BVtest",restored.recommendations(0,false).single().bvid)
        val again = account()
        again.restore()
        assertFalse(again.mobileDm)
        assertTrue(again.mobileFeed)
        again.enableMobileFeed(false)
        assertEquals("BVweb",again.recommendations(0,false).single().bvid)
        assertFalse(account().mobileFeed)
        val web = account(null)
        web.enableMobileDm(true)
        web.enableMobileFeed(true)
        assertFalse(web.mobileDm || web.mobileFeed)
    }

    @Test fun grpcSuccessAndUnauthenticatedTrailerAreBoundToTheLease() = runBlocking {
        val a = account()
        a.loginDual()
        val owner = a.web
        val reply = imBytes { number(1,456); number(6,42) }
        decorate = { path -> if (path == ImMethod.SEND.path) {
            header("Content-Type","application/grpc")
            body(Buffer().writeByte(0).writeInt(reply.size).write(reply).readByteArray().toResponseBody())
        } }
        suspend fun fetch(status: String) = a.imCall(owner,ImMethod.SEND,
            sendRequest(11,42,ChatAction.SEND,"test",12345)) { Headers.Builder().add("grpc-status",status).build() }
        assertEquals("456",sentMessageReply(fetch("0")).getString("msg_key"))
        assertNotNull(owner.lease)
        assertEquals(16,(runCatching { fetch("16") }.exceptionOrNull() as ServiceError).status)
        assertNull(a.web.lease)
        assertEquals(11L,a.user?.id)
    }

    @Test fun gatewayStatusDoesNotSwitchDanmakuTransport() = runBlocking {
        val a = account()
        val clip = Clip("","","","BVtest",cid = 300,aid = 15)
        for (status in listOf(502,503,504)) {
            val archive = ink.tooru.bicobico.content.BulletArchive(wait = { error("unexpected retry") })
            val seen = mutableListOf<Boolean>()
            val client = OkHttpClient.Builder().mobileTransport().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2)
                    .code(status).message("gateway").body("".toResponseBody()).build()
            }.build()
            val failure = runCatching {
                archive.load(1) { web ->
                    seen += web
                    a.videoWeb.loadSegment(clip,1,web,client)
                }
            }.exceptionOrNull()
            assertEquals(status,(failure as ServiceError).status)
            assertEquals(listOf(false),seen)
            assertNull(archive.stopped)
            assertTrue(archive.failed)
        }
    }

    @Test fun logoutRemovesOnlySuccessfulAccountsAndLocalExitMakesNoRequest() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22
        a.loginDual()
        a.switchTo(11)
        val start = requests.size
        beforeRequest = { req ->
            if (req.url.encodedPath == "/login/exit/v2" && req.header("Cookie")!!.contains("test22"))
                throw java.io.IOException("offline")
        }
        assertEquals(setOf(22L),a.logoutAccounts(setOf(11L,22L),false))
        val exits = requests.drop(start).filter { it.url.encodedPath == "/login/exit/v2" }
        assertEquals(2,exits.size)
        for (id in listOf(11L,22L)) {
            val request = exits.single { it.header("Cookie")!!.contains("test$id") }
            assertEquals("POST",request.method)
            assertEquals("biliCSRF=test-csrf-$id",Buffer().also { request.body!!.writeTo(it) }.readUtf8())
        }
        assertEquals(setOf(22L),a.accounts.users.keys)
        assertNull(a.homeWeb.lease)
        assertNotNull(a.accounts.users[22L])
        assertNull(a.web.lease)
        beforeRequest = {}
        logoutCode = -1
        assertEquals(setOf(22L),a.logoutAccounts(setOf(22L),false))
        assertNull(a.homeWeb.lease)
        assertNotNull(a.accounts.users[22L])
        val count = requests.size
        assertTrue(a.logoutAccounts(setOf(22L),true).isEmpty())
        assertEquals(count,requests.size)
        assertTrue(a.accounts.users.isEmpty())
        assertNull(a.homeWeb.lease)
        val restored = account()
        restored.restore()
        assertTrue(restored.accounts.users.isEmpty())
    }

    private fun saveLegacyBindings(main: Long?, other: Long) {
        val json = JSONObject(requireNotNull(store.load()))
        val roles = JSONObject().put("VIDEO",other).put("HISTORY",other).put("HOME",other)
        if (main != null) roles.put("MAIN",main)
        store.save(json.put("roles",roles).toString())
    }

    @Test fun loginUpgradeIsShownOncePerActiveWebOnlyAccountUntilSuccessfulLogin() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22L
        a.loginDual()
        val old = JSONObject(store.load()!!)
        val users = old.getJSONArray("accounts")
        for (i in 0 until users.length()) users.getJSONObject(i).remove("mobile")
        store.save(old.toString())

        val restored = account()
        restored.restore()
        assertTrue(restored.shouldPromptLoginUpgrade(22))
        assertFalse(restored.shouldPromptLoginUpgrade(11))
        restored.markLoginUpgradeShown(22)
        assertFalse(restored.shouldPromptLoginUpgrade(22))
        assertTrue(restored.needsLoginUpgrade(22))
        restored.switchTo(0)
        assertFalse(restored.shouldPromptLoginUpgrade(0))
        restored.switchTo(11)
        assertTrue(restored.shouldPromptLoginUpgrade(11))
        restored.switchTo(22)

        val again = account()
        again.restore()
        assertFalse(again.shouldPromptLoginUpgrade(22))
        val owner = again.web
        again.cancelScan(again.begin())
        assertSame(owner,again.web)
        assertTrue(again.needsLoginUpgrade(22))
        again.loginDual()
        assertFalse(again.needsLoginUpgrade(22))
        assertTrue(again.needsLoginUpgrade(11))
    }

    @Test fun loginUpgradeRequiresAnAvailableLoginMethodAndValidWebSession() = runBlocking {
        store.save("SESSDATA=test11")
        val offline = account(null)
        offline.restore()
        assertNotNull(offline.user)
        assertFalse(offline.needsLoginUpgrade(11))
        val restored = account()
        restored.restore()
        assertTrue(restored.shouldPromptLoginUpgrade(11))
        nav = 22L
        val expired = account()
        expired.restore()
        assertTrue(expired.needsWebLogin(11))
        assertFalse(expired.needsLoginUpgrade(11))
    }

    @Test fun legacyVideoBindingCannotSupplyCredentialsForAnonymousOrUnsetMain() = runBlocking {
        val a = account()
        a.loginDual()
        for (main in listOf(0L,null)) {
            saveLegacyBindings(main,11)
            val before = requests.size
            val restored = account()
            restored.restore()
            assertEquals(before,requests.size)
            assertEquals(0L,restored.accounts.activeId)
            assertNull(restored.user)
            assertNull(restored.videoWeb.dmApp)
            assertNull(restored.videoWeb.lease)
            assertNull(restored.videoWeb.auth)
            assertEquals(setOf(11L),restored.accounts.users.keys)
            assertEquals(setOf("MAIN"),JSONObject(store.load()!!).getJSONObject("roles").keys().asSequence().toSet())
        }
    }

    @Test fun homeTabsDefaultToIconsAndRememberBothStyles() {
        val initial = account()
        assertFalse(initial.textHomeTabs)
        initial.updateTextHomeTabs(true)
        assertTrue(initial.textHomeTabs)

        val restored = account()
        assertTrue(restored.textHomeTabs)
        restored.updateTextHomeTabs(false)
        assertFalse(restored.textHomeTabs)
        assertFalse(account().textHomeTabs)
    }

    @Test fun switchingRefreshesCachedRecommendationsWithoutChangingStartupPreference() = runBlocking {
        val a = account()
        assertFalse(a.refreshCachedHome)
        a.loginDual()
        assertTrue(a.refreshCachedHome)
        mid = 22
        a.loginDual()
        val restored = account()
        restored.restore()
        assertFalse(restored.refreshCachedHome)
        restored.switchTo(11)
        assertTrue(restored.refreshCachedHome)
        assertFalse(restored.refreshHomeOnStart)
        restored.switchTo(22)
        assertTrue(restored.refreshCachedHome)
        val cold = account()
        cold.restore()
        assertFalse(cold.refreshCachedHome)
        cold.updateRefreshHomeOnStart(true)
        val next = account()
        next.restore()
        assertTrue(next.refreshCachedHome)
    }

    @Test fun legacyBindingsCannotMixMobileFeedDanmakuAndPlaybackHistory() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22
        a.loginDual()
        saveLegacyBindings(22,11)
        val b = account()
        b.restore()
        val seen = mutableListOf<Request>()
        val grpc = OkHttpClient.Builder().mobileTransport().addInterceptor { chain ->
            seen.add(chain.request())
            Response.Builder().request(chain.request()).code(200).message("fixture").protocol(Protocol.HTTP_2)
                .header("Content-Type","application/grpc").body(ByteArray(5).toResponseBody()).build()
        }.build()
        val clip = Clip("","","","BVtest",cid = 3,aid = 17)
        feedReply = { request, _ ->
            val id = b.accounts.users.values.single { it.mobile?.access == request.url.queryParameter("access_key") }.id
            ok("""{"items":[{"goto":"av","bvid":"BV$id","title":"feed$id","param":"$id"}]}""")
        }
        for (id in listOf(22L,11L,22L)) {
            b.switchTo(id)
            val current = b.accounts.users.getValue(id)
            assertEquals("BV$id",b.recommendations(0,false).single().bvid)
            b.videoWeb.loadSegment(clip,1,false,grpc) { Headers.Builder().add("grpc-status","0").build() }
            assertTrue(seen.last().header("authorization") == "identify_v1 " + current.mobile!!.access)
            b.videoWeb.videoFormats(clip,80)
            assertTrue(requests.last().header("Cookie")!!.contains("SESSDATA=test$id"))
            b.submit("/x/click-interface/web/heartbeat",heartbeat(clip,12),b.revision)
            assertTrue(requests.last().header("Cookie")!!.contains("SESSDATA=test$id"))
            assertEquals(id,b.historyId)
            assertEquals(id,b.recommendationId)
        }
    }

    @Test fun switchingChangesAllRequestsOnceAndRetainsSavedAccounts() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22
        a.loginDual()
        val before = a.revision
        a.switchTo(22)
        assertEquals(before,a.revision)
        a.switchTo(11)
        assertEquals(before+1,a.revision)
        assertEquals(11L,a.user!!.id)
        assertEquals(11L,a.videoWeb.lease!!.acquire().mid)
        assertSame(a.web,a.homeWeb)
        assertSame(a.web,a.historyWeb)
        assertSame(a.web,a.videoWeb)
        a.switchTo(0)
        assertNull(a.web.auth)
        assertNull(a.videoWeb.lease)
        assertEquals(2,a.accounts.users.size)
    }

    @Test fun removingActiveAccountDoesNotSilentlyActivateAnotherLogin() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22
        a.loginDual()
        a.remove(22)
        val b = account()
        b.restore()
        assertEquals(setOf(11L),b.accounts.users.keys)
        assertNull(b.user)
        assertNull(b.videoWeb.lease)
        assertEquals(0L,b.recommendationId)
        b.switchTo(11)
        assertEquals(11L,b.videoWeb.lease!!.acquire().mid)
    }

    @Test fun unfollowHidesStaleFeedOnlyAfterServerSuccessAndRefollowRestoresIt() = runBlocking {
        val a = account()
        a.loginDual()
        val feed = Destination(Shelf.FEED)
        decorate = { path ->
            if (path == "/x/polymer/web-dynamic/v1/feed/all") body("""{"code":0,"data":{"items":[
                {"id_str":"987","modules":{"module_author":{"mid":42,"type":"AUTHOR_TYPE_NORMAL"},
                "module_dynamic":{"desc":{"text":"test"}}}}]}}""".toResponseBody())
            if (path == "/x/relation/modify") body("""{"code":-400}""".toResponseBody())
        }
        val before = a.library(feed,null)
        assertEquals(1,before.entries.size)
        a.dynamicPages.load(feed,null,false) { before }
        assertTrue(runCatching { a.relation(42,2) }.exceptionOrNull() is ServiceError)
        assertSame(before,a.dynamicPages.cached(feed))
        assertTrue(a.unfollowed.isEmpty())
        val failed = decorate
        decorate = { path -> if (path != "/x/relation/modify") failed(path) }
        a.relation(42,2)
        assertNull(a.dynamicPages.cached(feed))
        assertTrue(a.library(feed,null).entries.isEmpty())
        assertTrue(a.hidden.isEmpty())
        a.relation(42,1)
        assertEquals(1,a.library(feed,null).entries.size)
        a.relation(42,2)
        a.switchTo(0)
        assertTrue(a.unfollowed.isEmpty())
    }

    @Test fun privateChatReadsStayOnWebEvenWithMobileLogin() = runBlocking {
        val a = account()
        a.loginDual()
        assertNotNull(a.web.lease)
        val start = requests.size
        decorate = { path ->
            when {
                path.endsWith("/get_sessions") -> body("""{"code":0,"data":{"session_list":[
                    {"talker_id":42,"session_type":1,"session_ts":8000000}],"has_more":1}}""".toResponseBody())
                path.endsWith("/fetch_session_msgs") -> body("""{"code":0,"data":{
                    "messages":[{"sender_uid":42,"msg_type":1,"msg_seqno":17,"content":{"content":"hello"}}],
                    "has_more":1}}""".toResponseBody())
            }
        }
        val inbox = a.inbox(Inbox.PRIVATE)
        val peer = inbox.items.single()
        assertEquals(42L,peer.conversation)
        a.inbox(Inbox.PRIVATE,inbox.next)
        val sessions = requests.last { it.url.encodedPath.endsWith("/get_sessions") }
        assertEquals("8000000",sessions.url.queryParameter("end_ts"))
        val page = a.conversation(peer,null)
        assertEquals("hello",page.items.single().text)
        a.conversation(peer,page.next)
        assertEquals("17",requests.last().url.queryParameter("end_seqno"))
        assertEquals("42",requests.last().url.queryParameter("talker_id"))
        val sent = requests.drop(start)
        assertFalse(sent.any { it.url.encodedPath.startsWith("/bilibili.") })
        sent.filter { it.url.host == "api.vc.bilibili.com" }.forEach {
            assertNotNull(it.header("Cookie"))
            assertNull(it.header("authorization"))
        }
    }

    @Test fun rejectedMobileSendUsesWebOnlyOnNextExplicitSend() = runBlocking {
        val a = account()
        a.loginDual()
        val detail = imBytes {
            number(1,2)
            message(3) { message(2) { number(1,-663L) } }
        }
        decorate = { path -> when {
            path == ImMethod.SEND.path -> {
                header("grpc-status","2")
                header("grpc-status-details-bin",java.util.Base64.getEncoder().encodeToString(detail))
            }
            path.endsWith("/send_msg") -> body("""{"code":0,"data":{"msg_key":"123"}}""".toResponseBody())
        } }
        val start = requests.size
        val error = runCatching { a.changeChat(42,ChatAction.SEND,content = "test") }.exceptionOrNull()
        assertEquals(-663,(error as ServiceError).status)
        assertEquals(listOf(ImMethod.SEND.path),requests.drop(start).filter { it.method == "POST" }.map { it.url.encodedPath })
        assertNotNull(a.web.lease)
        assertEquals("123",a.changeChat(42,ChatAction.SEND,content = "test").getString("msg_key"))
        assertEquals("/web_im/v1/web_im/send_msg",requests.last().url.encodedPath)
        assertEquals(2,requests.drop(start).count { it.method == "POST" })
    }

    @Test fun mobileChatWritesUseMainAccountSendMsgOnceAndNeverReplayOnWeb() = runBlocking {
        val a = account()
        a.loginDual()
        val main = a.web.lease!!.acquire()
        decorate = { path -> if (path == ImMethod.SEND.path) code(503) }
        val start = requests.size
        for (action in listOf(ChatAction.SEND,ChatAction.IMAGE,ChatAction.RECALL)) {
            val error = runCatching { a.changeChat(42,action,content = "123") }.exceptionOrNull()
            assertEquals(503,(error as ServiceError).status)
        }
        val writes = requests.drop(start)
        assertEquals(3,writes.size)
        writes.forEach {
            assertEquals("https://app.bilibili.com/bilibili.im.interface.v1.ImInterface/SendMsg",it.url.toString())
            assertEquals(config.localId,it.header("buvid"))
            for (header in listOf("x-bili-device-bin","x-bili-metadata-bin")) {
                val binary = java.util.Base64.getDecoder().decode(it.header(header))
                assertTrue(binary.decodeToString().contains(config.localId))
            }
            assertEquals("POST",it.method)
            assertEquals("application/grpc",it.body!!.contentType().toString())
            assertTrue(it.header("authorization") == "identify_v1 ${main.access}")
            assertNull(it.header("Cookie"))
            assertTrue(it.body!!.isOneShot())
        }
    }

    @Test fun webOnlyChatWritesKeepServerReasonAndNeverReplay() = runBlocking {
        val a = account()
        a.loginDual()
        a.web.lease = null
        decorate = { path -> if (path.endsWith("/send_msg"))
            body("""{"code":2,"message":"测试返回原因"}""".toResponseBody()) }
        val start = requests.size
        for (action in listOf(ChatAction.SEND,ChatAction.IMAGE,ChatAction.RECALL)) {
            val error = runCatching { a.changeChat(42,action,content = "123") }.exceptionOrNull() as ServiceError
            assertEquals(2,error.status)
            assertTrue(error.message.orEmpty().contains("测试返回原因"))
            val req = requests.last()
            assertEquals("/web_im/v1/web_im/send_msg",req.url.encodedPath)
            assertEquals("POST",req.method)
            assertNotNull(req.url.queryParameter("w_rid"))
        }
        assertEquals(3,requests.drop(start).count { it.method == "POST" })
    }

    @Test fun webSendFailureNeverReplaysThroughMobile() = runBlocking {
        val a = account()
        a.loginDual()
        a.web.lease = null
        decorate = { path -> if (path.endsWith("/send_msg")) code(503) }
        val start = requests.size
        val failure = runCatching { a.changeChat(42,ChatAction.SEND,content = "test") }.exceptionOrNull()
        assertEquals(503,(failure as ServiceError).status)
        assertEquals(listOf("/web_im/v1/web_im/send_msg"),requests.drop(start).filter { it.method == "POST" }.map { it.url.encodedPath })
    }

    @Test fun mobileInteractionsAreSignedOnceByTheAssignedOwner() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22
        a.loginDual()
        a.switchTo(22)
        a.enableMobileFeed(true)
        val main = a.web.lease!!.acquire()
        val home = a.homeWeb.lease!!.acquire()
        val start = requests.size
        for (like in listOf(true,false)) {
            a.submit(RequestStage.LIKE.path,videoLikeFields(91,like))
            val req = requests.last()
            assertEquals("/x/v2/view/like",req.url.encodedPath)
            assertEquals(if (like) "0" else "1",req.fields()["like"])
        }
        a.submit(RequestStage.COIN.path,coinFields(91,2,2))
        assertEquals("/x/v2/view/coin/add",requests.last().url.encodedPath)
        assertEquals("2",requests.last().fields()["multiply"])
        assertEquals("0",requests.last().fields()["select_like"])
        assertEquals(3,requests.size-start)
        requests.drop(start).forEach {
            assertEquals("app.bilibili.com",it.url.host)
            assertEquals("POST",it.method)
            assertNull(it.url.query)
            assertNull(it.header("Cookie"))
            val fields = it.fields()
            assertEquals("91",fields["aid"])
            assertTrue(fields["access_key"] == main.access)
            assertFalse(fields.containsKey("csrf"))
            assertTrue(fields.keys.containsAll(listOf("sign","ts","appkey")))
        }
        a.submit("/x/web-interface/feedback/dislike",mapOf("goto" to "av","id" to "91","reason_id" to "1"))
        val feedback = requests.last()
        assertEquals("/x/feed/dislike",feedback.url.encodedPath)
        assertEquals("22",feedback.header("x-bili-mid"))
        assertEquals("U1Y",feedback.header("x-bili-aurora-eid"))
        assertEquals("GET",feedback.method)
        assertTrue(feedback.url.queryParameter("access_key") == home.access)
        assertNull(feedback.header("Cookie"))
        assertEquals(config.mobiApp,feedback.url.queryParameter("mobi_app"))
        assertEquals(config.mobiApp,feedback.header("app-key"))
        assertNotNull(feedback.url.queryParameter("sign"))
        decorate = { if (it.endsWith("/coin/add")) code(503) }
        val before = requests.size
        val failure = runCatching { a.submit(RequestStage.COIN.path,coinFields(91,1,1)) }.exceptionOrNull()
        assertTrue(failure is ServiceError && failure.status == 503)
        assertEquals(1,requests.size-before)
        assertEquals("/x/v2/view/coin/add",requests.last().url.encodedPath)
    }

    @Test fun catalogAndRelatedRespectTheSelectedRecommendationAccount() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22
        a.loginDual()
        a.switchTo(22)
        for (id in listOf(11L,0L)) {
            a.switchTo(id)
            val start = requests.size
            Bili.catalog(a,Channel.HOT)
            Bili.catalog(a,Channel.SERIES)
            a.cinemaPage(CinemaCategory.ALL,emptyMap(),1)
            Bili.related(a,Clip("","","","BVexample"))
            a.submissions(11,1,"pubdate")
            val reads = requests.drop(start).filter { it.url.encodedPath in setOf(
                "/x/web-interface/popular","/pgc/season/index/result",
                "/x/web-interface/archive/related","/x/space/wbi/arc/search") }
            assertEquals(5,reads.size)
            reads.forEach {
                val cookies = it.header("Cookie").orEmpty()
                assertFalse("SESSDATA=test22" in cookies)
                if (id == 0L) assertFalse("SESSDATA" in cookies)
                else assertTrue("SESSDATA=test11" in cookies)
            }
        }
    }

    @Test fun feedUsesAssignedAccountAndAnonymousNeverBorrowsToken() = runBlocking {
        val a = account()
        a.enableMobileFeed(true)
        a.loginDual()
        mid = 22
        a.loginDual()
        a.switchTo(22)
        assertSame(a.web,a.homeWeb)
        assertEquals(22L,a.recommendationId)
        val active = a.web.lease!!.acquire()
        assertEquals("BVtest",a.recommendations(0,false).single().bvid)
        assertEquals(active.access,requests.last().url.queryParameter("access_key"))
        assertEquals("22",requests.last().header("x-bili-mid"))
        assertEquals("U1Y",requests.last().header("x-bili-aurora-eid"))
        a.switchTo(11)
        val page = a.homeCards(0,false)
        assertFalse(page.fromWeb)
        assertEquals("BVtest",page.cards.single().bvid)
        assertEquals("11",requests.last().header("x-bili-mid"))
        assertEquals("UFU",requests.last().header("x-bili-aurora-eid"))
        assertTrue(requests.last().url.queryParameter("access_key") == "test-access-11")
        assertNull(requests.last().header("Cookie"))
        assertEquals(11L,a.videoWeb.lease!!.acquire().mid)
        a.switchTo(0)
        assertEquals(0L,a.recommendationId)
        assertEquals("BVweb",a.recommendations(0,false).single().bvid)
        assertNull(requests.last().header("x-bili-mid"))
        assertNull(requests.last().header("x-bili-aurora-eid"))
        assertNull(requests.last().url.queryParameter("access_key"))
        assertFalse(requests.last().header("Cookie").orEmpty().contains("SESSDATA"))
    }

    @Test fun recommendationBuvidFollowsSwitchFeedbackPaginationAndRestoredGrant() = runBlocking {
        fun client() = requireNotNull(AssetMobileProvider(installationId = { "stable-install" }) {
            credentials.byteInputStream()
        }.mobileClient)
        suspend fun Account.feedId(index: Int = 0): String {
            assertFalse(homeCards(index,index > 0).fromWeb)
            val request = requests.last()
            assertEquals(recommendationId.toString(),request.header("x-bili-mid"))
            assertNull(request.url.queryParameter("buvid"))
            return request.headers.values("buvid").single()
        }
        val a = account(client())
        a.loginDual()
        val first = a.feedId()
        assertNotEquals("stable-install",first)
        assertEquals(first,a.feedId(1))
        mid = 22
        a.loginDual()
        a.switchTo(22)
        val second = a.feedId()
        assertNotEquals(first,second)
        a.submit("/x/web-interface/feedback/dislike",mapOf("goto" to "av","id" to "91","reason_id" to "1"))
        assertEquals(listOf(second),requests.last().headers.values("buvid"))
        val restored = account(client())
        restored.restore()
        assertEquals(second,restored.feedId())
        restored.switchTo(11)
        assertEquals(first,restored.feedId())
        restored.switchTo(0)
        assertTrue(restored.homeCards(0,false).fromWeb)
        assertNull(requests.last().header("buvid"))
    }

    @Test fun mobileFeedUsesConfiguredContextWithoutFixedFingerprints() = runBlocking {
        val provided = provider(credentials + identity +
            "BUVID=fixture-buvid\nCHANNEL=fixture-channel\nAPP_ID=42")
        val a = account(provided.mobileClient)
        a.loginDual()
        a.enableMobileFeed(true)
        a.recommendations(0,false)
        val feed = requests.last()
        assertEquals("fixture-buvid",feed.header("buvid"))
        assertEquals("test-app",feed.header("app-key"))
        assertEquals("test-app",feed.url.queryParameter("mobi_app"))
        assertEquals("fixture-channel",feed.url.queryParameter("channel"))
        val statistics = JSONObject(feed.url.queryParameter("statistics")!!)
        assertEquals(42,statistics.getInt("appId"))
        assertEquals(3,statistics.getInt("platform"))
        assertEquals("1.3.2",statistics.getString("version"))
        assertEquals("",statistics.getString("abtest"))
        for (name in listOf("fp_local","fp_remote","session_id","bili-http-engine"))
            assertNull("must not synthesize $name",feed.header(name))
        assertNull(feed.header("Cookie"))
        assertNull(feed.header("authorization"))
    }

    @Test fun emptyOrMalformedMobileFeedFallsBackToSameRecommendationWebAccount() = runBlocking {
        val replies = listOf(
            ok("""{"items":[]}"""),
            ok("""{"items":{}}"""),
            """{"code":0,"data":"""
        )
        for (reply in replies) {
            disk = null
            requests.clear()
            feedCalls = 0
            feedReply = { _, _ -> reply }
            val a = account()
            a.loginDual()
            a.enableMobileFeed(true)
            val result = a.homeCards(0,false)
            assertTrue(result.fromWeb)
            assertEquals("BVweb",result.cards.single().bvid)
            assertEquals(result,HomeRecommendations.decode(result.encode()))
            assertEquals(1,feedCalls)
            val web = requests.last()
            assertEquals(RequestStage.HOME.path,web.url.encodedPath)
            assertNull(web.header("x-bili-mid"))
            assertNull(web.header("x-bili-aurora-eid"))
            assertTrue(web.header("Cookie")!!.contains("test11"))
            assertNull(web.url.queryParameter("access_key"))
        }
    }

    @Test fun restrictedMobileFeedDoesNotFallBackToBypassServerLimit() = runBlocking {
        feedReply = { _, _ -> """{"code":-412,"message":"limited"}""" }
        val a = account()
        a.loginDual()
        a.enableMobileFeed(true)
        val failure = runCatching { a.recommendations(0,false) }.exceptionOrNull()
        assertTrue(failure is ServiceError && failure.status == -412 && !failure.recoverable)
        assertEquals(1,feedCalls)
        assertTrue(requests.none { it.url.encodedPath == RequestStage.HOME.path })
    }

    @Test fun rateLimitedMobileRenewalDoesNotFallBackToBypassLimit() = runBlocking {
        onRefresh = { """{"code":429,"message":"limited"}""" }
        val a = account()
        a.loginDual()
        a.enableMobileFeed(true)
        clock += 3_600_001
        val failure = runCatching { a.recommendations(0,false) }.exceptionOrNull()
        assertTrue(failure is ServiceError && failure.status == 429 && !failure.recoverable)
        assertEquals(1,requests.count { it.url.encodedPath == refreshPath })
        assertTrue(requests.none { it.url.encodedPath == "/x/v2/feed/index" ||
            it.url.encodedPath == RequestStage.HOME.path })
        assertNotNull(a.homeWeb.lease)
        assertFalse(Accounts.decode(store.load()!!).users.getValue(11).mobile!!.refreshPending)
    }

    @Test fun invalidMobileTokenClearsOnlyMobileAndFallsBackToSameWebAccount() = runBlocking {
        feedReply = { _, _ -> """{"code":-101,"message":"invalid token"}""" }
        val a = account()
        a.loginDual()
        a.enableMobileFeed(true)
        assertEquals("BVweb",a.recommendations(0,false).single().bvid)
        val saved = Accounts.decode(store.load()!!).users.getValue(11)
        assertNull(saved.mobile)
        assertNotNull(saved.cookies.header(navUrl,clock))
        assertNull(a.homeWeb.lease)
        assertEquals(1,feedCalls)
        val web = requests.last()
        assertEquals(RequestStage.HOME.path,web.url.encodedPath)
        assertTrue(web.header("Cookie")!!.contains("test11"))
        assertNull(web.url.queryParameter("access_key"))
        assertFalse(a.needsLoginUpgrade(11))
        val restored = account()
        restored.restore()
        assertFalse(restored.needsLoginUpgrade(11))
    }

    @Test fun unavailableWebSessionNeverBorrowsAnotherAccountAfterMobileFeedFailure() = runBlocking {
        feedReply = { _, _ -> ok("""{"items":[]}""") }
        val a = account()
        a.loginDual()
        a.logout(11,false)
        a.enableMobileFeed(true)
        assertTrue(runCatching { a.recommendations(0,false) }.exceptionOrNull() is SignedOut)
        assertEquals(1,feedCalls)
        assertTrue(requests.none { it.url.encodedPath == RequestStage.HOME.path })
    }

    @Test fun mobileFeedPagesCacheAndContinuousQueueReachRealEnd() = runBlocking {
        fun page(index: Int) = ok("""{"track_id":"track-$index","items":[{
            "card_goto":"av","title":"page-$index","cover":"https://i0.hdslb.com/test$index.jpg",
            "player_args":{"aid":${index + 2},"cid":${300 + index},"duration":${125 - index}},
            "param":"${index + 2}","args":{"up_name":"up-$index","up_id":${70 + index}},
            "cover_left_text_1":"1.2万","cover_left_text_2":"345","can_play":1,"ad_info":null
        }]}""")
        feedReply = { request, _ ->
            when (request.url.queryParameter("idx")) {
                "0" -> page(0)
                "1" -> page(1)
                else -> ok("""{"items":[]}""")
            }
        }
        val a = account()
        a.loginDual()
        a.enableMobileFeed(true)
        val first = a.recommendations(0,false)
        val second = a.recommendations(1,true)
        val end = a.recommendations(2,true)
        assertEquals(1,first.size)
        assertEquals("page-1",second.single().title)
        assertTrue(end.isEmpty())
        val feeds = requests.filter { it.url.encodedPath == "/x/v2/feed/index" }
        assertEquals(listOf("0","1","2"),feeds.map { it.url.queryParameter("idx") })
        assertEquals(listOf("true","false","false"),feeds.map { it.url.queryParameter("pull") })
        val cached = HomeRecommendations(first + second,3).encode()
        val restored = requireNotNull(HomeRecommendations.decode(cached))
        assertEquals((first + second),restored.cards)
        assertEquals(3,restored.nextIndex)
        val queued = WatchQueue(WatchFilter()).append(first + second).append(first).start().next()
        assertEquals(first.single().bvid,queued.history.first().bvid)
        assertEquals(second.single().bvid,queued.current!!.bvid)
        assertTrue(queued.upcoming.isEmpty())
    }

    @Test fun concurrentMobileFeedsStayOnAssignedMobileIdentity() = runBlocking {
        feedReply = { request, _ ->
            val index = request.url.queryParameter("idx")!!.toInt()
            ok("""{"items":[{"card_goto":"av","title":"page-$index","cover":"https://i0.hdslb.com/t.jpg",
                "player_args":{"aid":${index + 2},"cid":${300 + index},"duration":90},
                "param":"${index + 2}","args":{"up_name":"up","up_id":7},"can_play":1}]}""")
        }
        val a = account()
        a.loginDual()
        a.enableMobileFeed(true)
        val pages = listOf(0,1).map { index ->
            async(Dispatchers.IO) { a.recommendations(index,index > 0) }
        }.awaitAll()
        assertTrue(pages.all { it.size == 1 })
        val feeds = requests.filter { it.url.encodedPath == "/x/v2/feed/index" }
        assertEquals(2,feeds.size)
        assertTrue(feeds.all { it.url.queryParameter("access_key") == "test-access-11" })
        assertTrue(feeds.all { it.header("Cookie") == null && it.header("authorization") == null })
        assertTrue(requests.none { it.url.encodedPath == RequestStage.HOME.path })
    }

    @Test fun homeSwitchCancelsInflightMobileFeedWithoutWebFallback() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        beforeFeed = {
            started.countDown()
            release.await(5,TimeUnit.SECONDS)
        }
        val a = account()
        a.loginDual()
        a.enableMobileFeed(true)
        val read = async(Dispatchers.IO) { runCatching { a.recommendations(0,false) } }
        assertTrue(started.await(5,TimeUnit.SECONDS))
        try { a.switchTo(0) } finally { release.countDown() }
        assertTrue(read.await().exceptionOrNull() is CancellationException)
        assertTrue(beforeFeed != null)
        assertTrue(requests.none { it.url.encodedPath == RequestStage.HOME.path })
    }

    @Test fun scanLocalIdDefaultsToZeroAndExplicitOverrideKeepsSmsIdentity() = runBlocking {
        val implicitQr = account(provider(credentials + "BUVID=fixture-buvid\n").mobileClient)
        implicitQr.loginDual()
        val implicitQrRequest = requests.first { it.url.encodedPath.endsWith("/auth_code") }.url
        val implicitPoll = requests.first { it.url.encodedPath.endsWith("/poll") }.url
        assertEquals("0",implicitQrRequest.queryParameter("local_id"))
        assertEquals("0",implicitPoll.queryParameter("local_id"))
        val implicitTicket = implicitQr.sendTestSms()
        val implicitSend = requests.single { it.url.encodedPath == sendPath }.fields()
        assertEquals("fixture-buvid",implicitSend["local_id"])
        assertEquals(smsSessionId("fixture-buvid",clock),implicitSend["login_session_id"])
        implicitQr.login(implicitTicket,"123456")
        assertEquals("fixture-buvid",requests.single {
            it.url.encodedPath == "/x/passport-login/login/sms"
        }.fields()["local_id"])

        disk = null
        requests.clear()
        val explicitQr = account(provider(credentials +
            "LOCAL_ID=qr-explicit\nBUVID=fixture-buvid\n").mobileClient)
        explicitQr.loginDual()
        assertEquals("qr-explicit",requests.first {
            it.url.encodedPath.endsWith("/auth_code")
        }.url.queryParameter("local_id"))
        assertEquals("qr-explicit",requests.first {
            it.url.encodedPath.endsWith("/poll")
        }.url.queryParameter("local_id"))
        val explicitTicket = explicitQr.sendTestSms()
        val explicitSend = requests.single { it.url.encodedPath == sendPath }.fields()
        assertEquals("fixture-buvid",explicitSend["local_id"])
        assertEquals(smsSessionId("fixture-buvid",clock),explicitSend["login_session_id"])
        explicitQr.login(explicitTicket,"123456")
    }

    @Test fun qrThroughNavAndEncryptedRestart() = runBlocking {
        val a = account()
        a.enableMobileFeed(true)
        assertTrue(a.supportsMobile)
        assertSame(config,authorized.mobileClient)
        val scan = a.begin()
        assertTrue(scan.mobile)
        code = 86039
        assertEquals(ScanStatus.Waiting,a.poll(scan))
        code = 86090
        assertEquals(ScanStatus.Confirm,a.poll(scan))
        code = 0
        assertEquals(ScanStatus.Done,a.poll(scan))
        assertEquals(11L,a.user!!.id)
        val qr = requests.filter { it.url.encodedPath.contains("/qrcode/") }
        assertEquals(4,qr.size)
        assertTrue(qr.all { it.header("Cookie")!!.contains("buvid3=test") && it.body!!.isOneShot() && it.url.queryParameter("sign") != null })
        // Independent vectors for the fixture's timestamp, sorted fields and synthetic key pair.
        assertTrue(qr.first().url.queryParameter("sign") == "5110a18489c967de78f83cfd26a4faaa")
        assertTrue(qr[1].url.queryParameter("sign") == "c70a71bb1ec14193dc8cb036b3acaaea")
        assertFalse(disk!!.decodeToString().contains("test-access"))
        val restored = account()
        restored.restore()
        assertEquals(11L,restored.videoWeb.lease!!.acquire().mid)
        assertEquals(11L,restored.historyId)
        assertEquals("BVtest",restored.recommendations(0,false).single().bvid)
        val rest = requests.last()
        assertEquals(config.sign(rest.url.encodedQuery!!.substringBefore("&sign=")),
            rest.url.queryParameter("sign"))
        assertFalse(listOf(authorized,config,config.sign,requests,store.load()).joinToString().contains("synthetic-only"))
        assertTrue(requests.none { "synthetic-only" in it.url.toString() || "synthetic-only" in it.headers.toString() })
        assertNull(rest.header("Cookie"))
        assertNull(rest.header("authorization"))
        assertEquals("test-access-11",rest.url.queryParameter("access_key"))
        assertFalse(listOf(scan,a.accounts,a.accounts.users[11],a.videoWeb.lease!!.acquire()).joinToString().contains("test-"))
    }

    private fun proof(challenge: Challenge) = Proof(challenge.token,challenge.challenge,"test-validate","test-proof")
    private val testNumber = SmsNumber("81","9000000000")
    private suspend fun Account.sendTestSms() = requestSms(testNumber,::proof)
    private fun Request.fields(): Map<String,String> {
        assertTrue(body!!.isOneShot())
        val text = Buffer().also { body!!.writeTo(it) }.readUtf8()
        return text.split('&').associate {
            it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='),"UTF-8")
        }
    }

    @Test fun smsRotatesSessionAfterEachChallengeAndSendsOnce() = runBlocking {
        var calls = 0
        onSend = { if (++calls <= 2) challengeReply(calls) else sentReply }
        keyFailures = 1
        val a = account()
        var verified = 0
        val ticket = a.requestSms(testNumber) {
            verified++
            assertTrue(it.challenge == "challenge-$verified")
            clock += 180_000
            proof(it)
        }
        val send = requests.filter { it.url.encodedPath == sendPath }
        assertEquals(2,verified)
        assertEquals(3,send.size)
        assertEquals(60,a.smsWaitSeconds())
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        assertEquals(3,calls)
        val fields = send.map { it.fields() }
        assertTrue(fields.first()["recaptcha_token"] == null)
        assertTrue(fields.last()["recaptcha_token"] == "fixture-2")
        assertTrue(fields.last()["gee_validate"] == "test-validate")
        assertEquals((0..2).map { smsSessionId(config.localId,clock-360_000+it*180_000) },
            fields.map { it["login_session_id"] })
        a.login(ticket,"123456")
        assertEquals(2,requests.count { it.url.encodedPath.endsWith("/web/key") })
        assertEquals(1,requests.count { it.url.encodedPath.endsWith("/login/sms") })
        assertEquals(3,calls)
    }

    @Test fun smsFallbackRegistrationAndCancellationDoNotReplay() = runBlocking {
        var calls = 0
        onSend = { calls++; """{"code":-105,"data":{}}""" }
        val a = account()
        var verified = 0
        assertTrue(runCatching {
            a.requestSms(testNumber) { verified++; proof(it) }
        }.isFailure)
        assertEquals(1,verified)
        assertEquals(2,calls)
        assertTrue(requests.any { it.url.encodedPath.endsWith("/captcha/pre") })
        onSend = { calls++; challengeReply(3) }
        assertTrue(runCatching { a.requestSms(testNumber) { throw CancellationException() } }.isFailure)
        assertEquals(3,calls)
        assertTrue(runCatching { a.requestSms(testNumber) { clock += 300_001; proof(it) } }.isFailure)
        assertEquals(5,calls) // The slow proof was sent once, then the repeated challenge stopped.
        assertNull(disk)
    }

    @Test fun smsConcurrentSendAndLateProofAfterNumberChangeAreRejected() = runBlocking {
        val a = account()
        onSend = { challengeReply(1) }
        val waiting = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val attempt = async {
            runCatching { a.requestSms(testNumber) { waiting.complete(Unit); resume.await(); proof(it) } }
        }
        waiting.await()
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        a.cancelSms()
        resume.complete(Unit)
        assertTrue(attempt.await().isFailure)
        assertEquals(1,requests.count { it.url.encodedPath == sendPath })
        onSend = null
        val old = a.sendTestSms()
        a.cancelSms()
        clock += 60_000
        val mainland = SmsNumber("86","13"+"0".repeat(9))
        val current = a.requestSms(mainland,::proof)
        assertTrue(runCatching { a.login(old,"123456") }.isFailure)
        a.login(current,"123456")
        assertTrue(requests.filter { it.url.encodedPath.endsWith("/login/sms") }.single().fields()["cid"] == "86")
    }

    @Test fun smsLostResponseAndAmbiguousTicketStopEvenAfterReopening() = runBlocking {
        val a = account()
        onSend = { throw IOException() }
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        a.cancelSms()
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        assertEquals(1,requests.count { it.url.encodedPath == sendPath })
        clock += 60_000
        onSend = { ok("""{"captcha_key":"test-sms-ticket","recaptcha_url":"https://passport.bilibili.com/test"}""") }
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        assertEquals(2,requests.count { it.url.encodedPath == sendPath })
        assertEquals(60,a.smsWaitSeconds())
    }

    @Test fun malformedKeyAndLostSmsLoginResponseNeverReplayTheCode() = runBlocking {
        val a = account()
        invalidKey = true
        val ticket = a.sendTestSms()
        val bad = runCatching { a.login(ticket,"123456") }.exceptionOrNull()
        assertTrue(bad is AuthFailure && bad.stage == AuthStage.PUBLIC_KEY &&
            bad.kind == AuthKind.KEY_FORMAT)
        assertEquals(1,requests.count { it.url.encodedPath == sendPath })
        assertTrue(requests.none { it.url.encodedPath.endsWith("/login/sms") })
        invalidKey = false
        assertFalse(ticket.submitted)
        assertTrue(requests.none { it.url.encodedPath.endsWith("/login/sms") })
        lostLogin = true
        repeat(2) { assertTrue(runCatching { a.login(ticket,"123456") }.isFailure) }
        assertEquals(1,requests.count { it.url.encodedPath.endsWith("/login/sms") })
        assertEquals(1,requests.count { it.url.encodedPath == sendPath })
        assertNull(disk)
    }

    @Test fun smsServerPemFromEmptySessionRestoresAndUsesMobileFeed() = runBlocking {
        assertEquals(162,serverSmsKeys.public.encoded.size)
        serverSmsKey = true
        val a = account()
        a.enableMobileFeed(true)
        val ticket = a.sendTestSms()
        assertEquals(listOf(RequestStage.CONTEXT.path,sendPath),requests.map { it.url.encodedPath })
        a.login(ticket,"123456")
        val login = requests.single { it.url.encodedPath.endsWith("/login/sms") }
        val dt = java.util.Base64.getDecoder().decode(java.net.URLDecoder.decode(login.fields().getValue("dt"),"UTF-8"))
        assertEquals(128,dt.size)
        val nonce = javax.crypto.Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(javax.crypto.Cipher.DECRYPT_MODE,serverSmsKeys.private)
            doFinal(dt).decodeToString()
        }
        assertTrue(nonce.matches(Regex("[0-9a-z]{16}")))
        val restored = account()
        restored.restore()
        assertNotNull(restored.web.auth)
        assertEquals(11L,restored.videoWeb.lease!!.acquire().mid)
        restored.recommendations(0,false)
        assertNotNull(requests.last().url.queryParameter("access_key"))
    }

    @Test fun hdSmsUsesProtocolVersionAcrossSendAndLogin() = runBlocking {
        val hd = provider(credentials + "LOCAL_ID=test-id\nMOBI_APP=android_hd").mobileClient!!
        val a = account(hd)
        a.login(a.sendTestSms(),"123456")
        for (path in listOf("/sms/send","/login/sms")) {
            val req = requests.single { it.url.encodedPath.endsWith(path) }
            assertEquals(BASE_CLIENT,req.header("app-key"))
            assertEquals("cronet",req.header("bili-http-engine"))
            val agent = req.header("User-Agent")!!
            assertTrue(agent.contains("BiliDroid/2.0.1"))
            assertTrue(agent.contains("build/2001100"))
            val fields = req.fields()
            assertEquals("2001100",fields["build"])
            assertEquals("android_hd",fields["mobi_app"])
            val stats = JSONObject(fields.getValue("statistics"))
            assertEquals(5,stats.getInt("appId"))
            assertEquals(3,stats.getInt("platform"))
            assertEquals("2.0.1",stats.getString("version"))
            assertEquals("",stats.getString("abtest"))
        }
    }

    @Test fun smsContextAndEncodedSignatureUseOwnedFields() = runBlocking {
        val provided = provider(credentials + identity + "BUVID=fixture-local\nCHANNEL=fixture-channel\nAPP_ID=42")
        val a = account(provided.mobileClient)
        val ticket = a.sendTestSms()
        a.login(ticket,"123456")
        val login = requests.single { it.url.encodedPath.endsWith("/login/sms") }
        val fields = login.fields()
        assertEquals("prod",login.header("env"))
        assertEquals("phone",fields["device"])
        assertEquals(3,JSONObject(fields.getValue("statistics")).get("platform"))
        assertEquals("bilibili%3A%2F%2Fuser_center%2Fmine",fields["from_url"])
        assertTrue(login.header("app-key") == config.mobiApp)
        assertTrue(login.header("buvid") == "fixture-local")
        assertTrue(fields["buvid"] == fields["local_id"] && fields["channel"] == "fixture-channel")
        assertTrue(fields["device_id"] == fields["bili_local_id"] && fields.getValue("device_id").length == 64)
        assertTrue(fields["device_name"] == device.model && fields["build"] == device.build.toString())
        assertTrue(fields["c_locale"] == fields["s_locale"] && !fields["c_locale"].isNullOrBlank())
        assertTrue(fields.getValue("statistics").contains(device.version))
        val query = (fields - "sign").toSortedMap().entries.joinToString("&") {
            it.key + "=" + java.net.URLEncoder.encode(it.value,"UTF-8").replace("+","%20")
        }
        assertTrue(query.contains("%253D"))
        assertTrue(config.sign(query) == fields["sign"])
        assertEquals("26e102f9366344357052360cf3c3fcbc",smsSessionId("test-id",1700000000000))
        assertTrue(smsNonce().decodeToString().matches(Regex("[0-9a-z]{16}")))
    }

    @Test fun mobileAppDefaultsOnlyWhenMissingOrBlankAndLocalIdIsGeneratedOnce() {
        var generated = 0
        val provider = AssetMobileProvider(installationId = { generated++; "local-install" }) {
            credentials.byteInputStream()
        }
        assertTrue(provider.mobileClient!!.localId == "local-install")
        assertNull(provider.mobileClient!!.buvid)
        assertEquals("android",provider.mobileClient!!.mobiApp)
        assertEquals(1,generated)
        for (extra in listOf("MOBI_APP=","MOBI_APP= \t ","MOBI_APP=\\u3000","LOCAL_ID=test-id")) {
            assertEquals("android",provider(credentials + extra).mobileClient!!.mobiApp)
        }
        val custom = provider(credentials + "MOBI_APP=  custom.app-2_x  \nLOCAL_ID=test-id").mobileClient!!
        assertEquals("custom.app-2_x",custom.mobiApp)
        assertEquals("test-id",custom.localId)
    }

    @Test fun invalidMobileAppNeverFallsBackToAnotherIdentity() = runBlocking {
        for (invalid in listOf("bad/app","a b","a\\tb","a\\u0000b","中文","x&y","?","#","a:b")) {
            disk = null
            requests.clear()
            val a = account(provider(credentials + "MOBI_APP=" + invalid).mobileClient)
            assertFalse(a.supportsMobile)
            assertTrue(runCatching { a.begin() }.exceptionOrNull()?.message == LOGIN_UNAVAILABLE)
            assertTrue(runCatching { a.sendTestSms() }.exceptionOrNull()?.message == LOGIN_UNAVAILABLE)
            assertTrue(requests.isEmpty())
        }
    }

    @Test fun defaultAndOverrideReachSignedRequestsAndGrpc() = runBlocking {
        for ((extra,app,feedApp,qrLocalId) in listOf(
            listOf("","android","android","0"),
            listOf(identity,"test-app","test-app","test-id")
        )) {
            disk = null
            requests.clear()
            val client = requireNotNull(provider(credentials + extra).mobileClient)
            val a = account(client)
            assertTrue(a.supportsMobile)
            a.loginDual()
            val qr = requests.first { it.url.encodedPath.endsWith("/auth_code") }.url
            assertEquals(app,qr.queryParameter("mobi_app"))
            assertEquals(qrLocalId,qr.queryParameter("local_id"))
            val poll = requests.first { it.url.encodedPath.endsWith("/poll") }.url
            assertEquals(qrLocalId,poll.queryParameter("local_id"))
            assertNull(poll.queryParameter("mobi_app"))
            var attempts = 0
            onSend = { if (attempts++ == 0) challengeReply(1) else sentReply }
            a.login(a.sendTestSms(),"123456")
            val sms = requests.filter { it.url.encodedPath.startsWith("/x/passport-login/") }
            assertEquals(4,sms.size)
            val expectedHeader = if (app == "android_hd") BASE_CLIENT else app
            assertTrue(sms.all { it.header("app-key") == expectedHeader })
            if (app == "android_hd") {
                val key = sms.single { it.url.encodedPath.endsWith("/web/key") }
                assertEquals("Dart/3.6 (dart:io)",key.header("User-Agent"))
                assertNull(key.header("buvid"))
                assertNull(key.header("bili-http-engine"))
                assertEquals("sh001",key.header("x-bili-aurora-zone"))
            }
            for (request in sms.filter { it.method == "POST" }) {
                val fields = request.fields()
                assertEquals(app,fields["mobi_app"])
                assertEquals(client.buvid ?: client.localId,fields["local_id"])
                assertFalse(fields["sign"].isNullOrBlank())
            }
            a.enableMobileDm(true)
            a.enableMobileFeed(true)
            assertEquals("BVtest",a.recommendations(0,false).single().bvid)
            val feed = requests.last()
            assertEquals("https://app.bilibili.com/x/v2/feed/index",feed.url.newBuilder().query(null).build().toString())
            assertEquals(listOf(feedApp),feed.url.queryParameterValues("mobi_app"))
            assertTrue(feed.url.queryParameter("appkey") == client.appKey)
            assertEquals(expectedHeader,feed.header("app-key"))
            assertNull(feed.header("Cookie"))
            assertEquals("0",feed.url.queryParameter("idx"))
            assertEquals(if (feedApp == "android") "8430300" else device.build.toString(),feed.url.queryParameter("build"))
            if (feedApp == "android") {
                assertTrue(requests.filter { it.url.host == "passport.bilibili.com" }.all { it.header("app-key") == "android" })
                for (request in sms.filter { it.method == "POST" }) {
                    val fields = request.fields()
                    assertEquals(feed.url.queryParameter("build"),fields["build"])
                    assertEquals(feed.url.queryParameter("statistics"),fields["statistics"])
                }
                val stats = JSONObject(feed.url.queryParameter("statistics")!!)
                assertEquals(1,stats.getInt("appId"))
                assertEquals("8.43.0",stats.getString("version"))
                assertEquals("master",feed.url.queryParameter("channel"))
                for (name in listOf("fp_local","fp_remote","session_id")) assertNull(feed.header(name))
            }
            assertEquals("2",feed.url.queryParameter("column"))
            assertEquals("phone",feed.url.queryParameter("device"))
            assertEquals(device.model,feed.url.queryParameter("device_name"))
            assertEquals("0",feed.url.queryParameter("device_type"))
            assertEquals("0",feed.url.queryParameter("disable_rcmd"))
            assertEquals("8",feed.url.queryParameter("flush"))
            assertEquals("976",feed.url.queryParameter("fnval"))
            assertEquals("0",feed.url.queryParameter("fnver"))
            assertEquals("2",feed.url.queryParameter("force_host"))
            assertEquals("1",feed.url.queryParameter("fourk"))
            assertEquals("1",feed.url.queryParameter("guidance"))
            assertEquals("1",feed.url.queryParameter("https_url_req"))
            assertEquals("wifi",feed.url.queryParameter("network"))
            assertEquals("1",feed.url.queryParameter("player_net"))
            assertEquals("true",feed.url.queryParameter("pull"))
            assertEquals("32",feed.url.queryParameter("qn"))
            assertEquals("0",feed.url.queryParameter("recsys_mode"))
            assertEquals("",feed.url.queryParameter("splash_id"))
            assertEquals("0",feed.url.queryParameter("voice_balance"))
            assertEquals(feed.url.queryParameter("c_locale"),feed.url.queryParameter("s_locale"))
            assertFalse(feed.url.queryParameter("c_locale").isNullOrBlank())
            assertEquals("prod",feed.header("env"))
            assertEquals(listOf("11"),feed.headers.values("x-bili-mid"))
            assertEquals(listOf("UFU"),feed.headers.values("x-bili-aurora-eid"))
            assertTrue(requests.filter { it.url.host == "passport.bilibili.com" }.all {
                it.header("x-bili-mid") == null && it.header("x-bili-aurora-eid").isNullOrEmpty()
            })
            assertEquals(if (app == "android_hd") "sh001" else "",feed.header("x-bili-aurora-zone"))
            assertTrue(feed.header("x-bili-trace-id")!!.matches(
                Regex("[0-9a-f]{32}:[0-9a-f]{16}:0:0")))
            assertTrue(feed.header("User-Agent")!!.contains(if (app == "android_hd") "BiliDroid/2.0.1" else "1.3.2"))
            assertFalse(feed.header("Accept-Language").isNullOrBlank())
            for (url in listOf(qr,poll,feed.url)) {
                assertTrue(client.sign(url.encodedQuery!!.substringBefore("&sign=")) == url.queryParameter("sign"))
            }
            val video = a.videoWeb
            val token = video.lease!!.acquire()
            assertTrue(a.matches(token))
            assertTrue(token.audience == client.appKey + "/" + app)
            val dm = mobileRequest(300,5,device,video.dmApp,token).mobileWire()
            for (name in listOf("x-bili-device-bin","x-bili-metadata-bin")) {
                val metadata = java.util.Base64.getDecoder().decode(dm.header(name)).decodeToString()
                assertTrue(app in metadata)
                if (app != "android_hd") assertFalse("android_hd" in metadata)
            }
        }
    }

    @Test fun blankAndExplicitFeedSettingsKeepTheSameSigningClientOnRestart() = runBlocking {
        val original = account(provider(credentials).mobileClient)
        original.loginDual()
        original.enableMobileFeed(true)
        for (setting in listOf(""," \t","android")) {
            val client = requireNotNull(provider(credentials + "MOBI_APP=" + setting).mobileClient)
            val restored = account(client)
            restored.restore()
            assertEquals("BVtest",restored.recommendations(2,true).single().bvid)
            val request = requests.last()
            assertEquals("android",request.header("app-key"))
            assertEquals("android",request.url.queryParameter("mobi_app"))
            val query = request.url.encodedQuery!!.substringBefore("&sign=")
            assertEquals(client.sign(query),request.url.queryParameter("sign"))
        }
        assertEquals(1,requests.count { it.url.encodedPath.endsWith("/auth_code") })
        assertTrue(requests.none { it.url.encodedPath == refreshPath })
    }

    @Test fun oldHdLoginRequiresNewPhoneGrantWithoutLosingWebOrOtherAccounts() = runBlocking {
        val hd = account(provider(credentials+"MOBI_APP=android_hd").mobileClient)
        hd.loginDual()
        mid = 22
        hd.loginDual()
        val phone = account(provider(credentials).mobileClient)
        prefs.edit().putBoolean("loginUpgradeShown_22",true).apply()
        phone.restore()
        assertEquals(22L,phone.user!!.id)
        assertNull(phone.homeWeb.lease)
        assertTrue(phone.shouldPromptLoginUpgrade(22))
        phone.markLoginUpgradeShown(22)
        assertFalse(phone.shouldPromptLoginUpgrade(22))
        assertEquals(hd.homeCacheKey,phone.homeCacheKey)
        assertTrue(requests.none { it.url.encodedPath == refreshPath })
        phone.loginDual()
        assertFalse(phone.needsLoginUpgrade(22))
        assertNotEquals(hd.homeCacheKey,phone.homeCacheKey)
        assertTrue(phone.refreshCachedHome)
        assertFalse(phone.homeCards(0,false).fromWeb)
        assertEquals("android",requests.last().url.queryParameter("mobi_app"))
        assertEquals("22",requests.last().header("x-bili-mid"))
        phone.switchTo(11)
        assertEquals(11L,phone.user!!.id)
        assertTrue(phone.shouldPromptLoginUpgrade(11))
        assertNull(phone.homeWeb.lease)
        phone.switchTo(22)
        assertEquals(22L,phone.homeWeb.lease!!.acquire().mid)
    }

    @Test fun restartRenewsOnlyTheMatchingMobileAppAndPreservesWeb() = runBlocking {
        val a = account(provider(credentials).mobileClient)
        a.loginDual()
        a.enableMobileDm(true)
        a.enableMobileFeed(true)
        clock += 3540000
        val other = account(provider(credentials + identity).mobileClient)
        other.restore()
        assertNotNull(other.web.auth)
        assertNull(other.videoWeb.lease)
        assertNull(other.videoWeb.dmApp)
        assertFalse(other.matches(other.accounts.users.getValue(11).mobile!!))
        assertTrue(other.shouldPromptLoginUpgrade(11))
        assertEquals("BVweb",other.recommendations(0,false).single().bvid)
        assertTrue(requests.none { it.url.encodedPath == refreshPath })
        val restored = account(provider(credentials + "MOBI_APP=android").mobileClient)
        restored.restore()
        assertEquals("android",restored.videoWeb.dmApp)
        val renewal = requests.single { it.url.encodedPath == refreshPath }
        assertEquals("android",renewal.fields()["mobi_app"])
        assertEquals("android",renewal.header("app-key"))
        assertTrue(restored.videoWeb.lease!!.acquire().access == "rotated-11")
    }

    @Test fun dialPrefixesPreserveSharedCodesValidateNumbersAndFallBack() {
        val all = dialPrefixes { java.io.File("src/main/assets/dial-prefixes.txt").inputStream() }
        assertEquals(215,all.size)
        assertEquals(2,all.count { it.cid == "1" })
        val jp = all.single { it.name == "日本" }
        assertEquals("81",jp.cid)
        assertEquals("090"+"0".repeat(8),jp.number("090-"+"0000-"+"0000")!!.phone)
        assertNull(jp.number("abc"))
        assertEquals("090",jp.number("090")!!.phone)
        assertNull(jp.number(""))
        assertNotNull(all.first().number("13"+"0".repeat(9)))
        assertEquals("11"+"0".repeat(9),all.first().number("11"+"0".repeat(9))!!.phone)
        assertTrue(dialPrefixes { throw IOException() }.contains(jp))
        assertEquals("86",dialPrefixes { "invalid".byteInputStream() }.first().cid)
    }

    @Test fun smsFormPreservesDigitsWithoutLocalLengthOrPrefixRules() = runBlocking {
        val a = account()
        val number = DialPrefix("81","日本").number("090-0000-0000")!!
        val ticket = a.requestSms(number,::proof)
        assertFalse(a.canSubmitSms(ticket,"",false))
        assertFalse(a.canSubmitSms(ticket,"1a",false))
        assertTrue(a.canSubmitSms(ticket,"123",false))
        val digits = smsDigits("01 234-56789")
        assertEquals("0123456789",digits)
        assertTrue(a.canSubmitSms(ticket,digits,false))
        a.login(ticket,digits)
        val forms = requests.filter { it.url.encodedPath in listOf(sendPath,"/x/passport-login/login/sms") }
        assertEquals(2,forms.size)
        for (form in forms) {
            val body = Buffer().also { form.body!!.writeTo(it) }.readUtf8().split('&')
            assertTrue("cid=81" in body)
            assertTrue("tel=09000000000" in body)
            if (form.url.encodedPath != sendPath) assertTrue("code=$digits" in body)
        }
    }

    @Test fun smsSendsOnceAndRestoresBothCredentials() = runBlocking {
        bareSmsKey = true
        val a = account()
        val ticket = a.sendTestSms()
        a.login(ticket,"123456")
        val passport = requests.filter { it.url.host == "passport.bilibili.com" }
        assertEquals(listOf(sendPath,"/x/passport-login/web/key",
            "/x/passport-login/login/sms"),passport.map { it.url.encodedPath })
        assertTrue(passport.all { it.url.query == null && it.header("Cookie")!!.contains("buvid4=test") &&
            it.header("authorization") == null })
        fun body(request: Request): String {
            assertTrue(request.body!!.isOneShot())
            return Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        }
        val send = body(passport[0])
        val login = body(passport[2])
        assertFalse("recaptcha_token" in send || "gee_validate" in send)
        assertTrue("captcha_key=test-sms-ticket" in login && "code=123456" in login && "dt=" in login)
        assertTrue(listOf(send,login).all { "tel="+testNumber.phone in it && "cid=81" in it && "sign=" in it && "synthetic-only" !in it })
        val dtField = login.split('&').single { it.startsWith("dt=") }.substringAfter('=')
        val dt = java.util.Base64.getDecoder().decode(
            java.net.URLDecoder.decode(java.net.URLDecoder.decode(dtField,"UTF-8"),"UTF-8")
        )
        val nonce = javax.crypto.Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(javax.crypto.Cipher.DECRYPT_MODE,smsKeys.private)
            doFinal(dt).decodeToString()
        }
        assertTrue(nonce.matches(Regex("[0-9a-z]{16}")))
        val text = listOf(ticket,requests,store.load()).joinToString()
        assertTrue(listOf("123456",testNumber.phone,"test-proof","test-sms-ticket","synthetic-only").none { it in text })
        val restored = account()
        restored.restore()
        assertEquals(11L,restored.user!!.id)
        assertNotNull(restored.web.auth)
        assertEquals(11L,restored.videoWeb.lease!!.acquire().mid)
    }

    @Test fun smsPublicKeyKeepsPemCompatibilityAndRejectsWeakKeys() {
        val pem = "-----BEGIN PUBLIC KEY-----\r\n${smsPublicKey.chunked(64).joinToString("\r\n")}\r\n-----END PUBLIC KEY-----"
        assertEquals(2048,parseSmsPublicKey(pem).modulus.bitLength())
        val weak = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(512) }
            .generateKeyPair().public.encoded
        assertTrue(runCatching {
            parseSmsPublicKey(java.util.Base64.getEncoder().encodeToString(weak))
        }.isFailure)
        assertTrue(runCatching {
            parseSmsPublicKey("-----BEGIN PUBLIC KEY-----\nnot-base64\n-----END PUBLIC KEY-----")
        }.isFailure)
    }

    @Test fun navRemovingCsrfCannotCommitPartialLogin() = runBlocking {
        val a = account()
        navCookie = "bili_jct=; Max-Age=0; Domain=bilibili.com; Path=/; Secure"
        assertTrue(runCatching { a.loginDual() }.isFailure)
        assertNull(disk)
        assertNull(a.user)
    }

    @Test fun bothLoginsRejectPartialOrChallengedGrantsEvenForExistingUid() = runBlocking {
        val a = account()
        a.loginDual()
        val original = disk
        val owner = a.web
        val mutations = listOf<(org.json.JSONObject) -> Unit>(
            { (it.optJSONObject("token_info") ?: it).put("access_token","") },
            { (it.optJSONObject("token_info") ?: it).put("refresh_token","") },
            { it.getJSONObject("cookie_info").getJSONArray("cookies").put(JSONObject().put("name","SESSDATA").put("value","other")) },
            { it.getJSONObject("cookie_info").getJSONArray("cookies").getJSONObject(1).put("domain","invalid.example") },
            { it.getJSONObject("cookie_info").getJSONArray("cookies").getJSONObject(0).put("value","22") },
            { (it.optJSONObject("token_info") ?: it).remove("access_token") },
            { (it.optJSONObject("token_info") ?: it).remove("refresh_token") },
            { (it.optJSONObject("token_info") ?: it).put("expires_in",0) },
            { it.remove("cookie_info") },
            { it.getJSONObject("cookie_info").getJSONArray("cookies").getJSONObject(2).put("value","") },
            { it.getJSONObject("cookie_info").getJSONArray("cookies").getJSONObject(1).put("expires",1) },
            { it.put("status",2).put("url","https://passport.bilibili.com/verify") }
        )
        for (mutate in mutations) {
            changeGrant = mutate
            assertTrue(runCatching { a.loginDual() }.isFailure)
            val ticket = a.sendTestSms()
            assertTrue(runCatching { a.login(ticket,"123456") }.isFailure)
            assertTrue(ticket.submitted)
            assertSame(original,disk)
            assertSame(owner,a.web)
            clock += 60_000
        }
    }

    @Test fun rejectedOrIncompleteSmsNeverResendsOrReplacesOwner() = runBlocking {
        val a = account()
        a.loginDual()
        val original = disk
        val ticket = a.sendTestSms()
        mid = 22
        code = 1006
        assertTrue(runCatching { a.login(ticket,"123456") }.isFailure)
        code = 0
        missing = true
        assertTrue(runCatching { a.login(ticket,"654321") }.isFailure)
        missing = false
        nav = 11
        clock += 60_000
        val next = a.sendTestSms()
        assertTrue(runCatching { a.login(next,"123456") }.isFailure)
        assertEquals(3,requests.count { it.url.encodedPath == "/x/passport-login/login/sms" })
        assertSame(original,disk)
        assertEquals(11L,a.user!!.id)
        assertEquals(2,requests.count { it.url.encodedPath.endsWith("/sms/send") })
        assertTrue(requests.none { it.url.encodedPath.endsWith("/web/login/sms") })
        val count = requests.size
        clock += 300000
        assertTrue(runCatching { a.login(next,"123456") }.isFailure)
        assertEquals(count,requests.size)
    }

    @Test fun additionalChallengeStopsAndChangedAccountInvalidatesSms() = runBlocking {
        val a = account()
        onSend = { ok("""{"recaptcha_url":"https://example.invalid/"}""") }
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        assertEquals(1,requests.count { it.url.encodedPath.endsWith("/sms/send") })
        onSend = null
        clock += 60_000
        val ticket = a.sendTestSms()
        a.loginDual()
        val count = requests.size
        assertTrue(runCatching { a.login(ticket,"123456") }.isFailure)
        assertEquals(count,requests.size)
    }

    @Test fun smsExpiryDuringWebVerificationPreventsPublishingBothCredentials() = runBlocking {
        val a = account()
        val ticket = a.sendTestSms()
        clock += 299_000
        navDelay = 1_000
        val failure = runCatching { a.login(ticket,"123456") }.exceptionOrNull()
        assertTrue(failure is ServiceError && failure.message!!.contains("过期"))
        assertNull(disk)
        assertNull(a.user)
        assertNull(a.web.lease)
    }

    @Test fun missingConfigPreservesMigratedWebAccountAndAtomicWrites() = runBlocking {
        store.save("SESSDATA=test11; bili_jct=test")
        val original = disk
        full = true
        val a = account(null)
        a.restore()
        assertTrue(a.canClear)
        assertSame(original,disk)
        assertNull(a.user)
        full = false
        a.restore()
        assertEquals(11L,a.user!!.id)
        assertEquals(1,Accounts.decode(store.load()!!).users.size)
        assertFalse(a.supportsMobile)
        assertTrue(runCatching { a.begin() }.isFailure)
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        assertEquals(11L,a.user!!.id)
        assertEquals(1,a.accounts.users.size)
        assertNull(a.videoWeb.lease)
        val corrupt = disk!!.also { it[15] = (it[15].toInt() xor 1).toByte() }
        val b = account()
        b.restore()
        assertTrue(b.canClear)
        assertNull(b.user)
        assertSame(corrupt,disk)
        assertTrue(runCatching { b.loginDual() }.isFailure)
        assertSame(corrupt,disk)
        b.clearBroken()
        assertTrue(Accounts.decode(store.load()!!).users.isEmpty())
    }

    @Test fun incompleteStaleExpiredOrMismatchedNeverReplacesOwner() = runBlocking {
        val a = account()
        a.loginDual()
        val original = disk
        val first = a.web
        mid = 22
        cookieMid = 11
        assertTrue(runCatching { a.loginDual() }.isFailure)
        cookieMid = null
        nav = 11
        assertTrue(runCatching { a.loginDual() }.isFailure)
        nav = null
        missing = true
        assertTrue(runCatching { a.loginDual() }.isFailure)
        missing = false
        code = 86038
        assertEquals(ScanStatus.Expired,a.poll(a.begin()))
        code = 0
        val cancelled = a.begin()
        a.cancelScan(cancelled)
        assertEquals(ScanStatus.Expired,a.poll(cancelled))
        val late = a.begin()
        clock += 180001
        assertEquals(ScanStatus.Expired,a.poll(late))
        full = true
        assertTrue(runCatching { a.loginDual() }.isFailure)
        full = false
        assertSame(original,disk)
        assertSame(first,a.web)
        val old = a.begin()
        a.loginDual()
        assertEquals(ScanStatus.Expired,a.poll(old))
        assertEquals(22L,a.user!!.id)
        a.switchTo(11)
        assertEquals(11L,a.user!!.id)
        a.switchTo(22)
        assertEquals(22L,a.user!!.id)
    }

    @Test fun seasonRepliesAndReviewsFollowActiveLogin() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22
        a.loginDual()
        a.switchTo(22)
        a.seasonInfo(Clip("","","",season = 33))
        assertEquals("33",requests.last().url.queryParameter("season_id"))
        assertTrue(requests.last().header("Cookie")!!.contains("test22"))
        a.comments(91,1,false,0,1)
        assertEquals("/x/v2/reply",requests.last().url.encodedPath)
        assertTrue(requests.last().header("Cookie")!!.contains("test22"))
        a.comments(91,1,false,42,1)
        assertEquals("test-csrf-22",requests.last().url.queryParameter("csrf"))
        a.read(reviewPath(88,true,false,null))
        assertTrue(requests.last().header("Cookie")!!.contains("test22"))
        a.switchTo(0)
        a.comments(91,1,true,0,1)
        assertEquals("/x/v2/reply/main",requests.last().url.encodedPath)
        assertEquals("2",requests.last().url.queryParameter("mode"))
        assertTrue(requests.last().header("Cookie").isNullOrEmpty())
    }

    @Test fun staleHeartbeatCannotFollowSwitchOrBorrowLegacyLoginAsGuest() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22
        a.loginDual()
        val revision22 = a.revision
        a.switchTo(11)
        val start = requests.size
        val path = "/x/click-interface/web/heartbeat"
        assertTrue(runCatching { a.submit(path,emptyMap(),revision22) }.exceptionOrNull() is CancellationException)
        assertEquals(start,requests.size)
        a.submit(path,emptyMap(),a.revision)
        assertTrue(requests.last().header("Cookie")!!.contains("test11"))
        a.switchTo(0)
        assertEquals(0L,a.historyId)
        assertEquals(0L,a.recommendationId)
        assertNull(a.homeWeb.auth)
        assertNull(a.historyWeb.auth)
        val before = requests.size
        assertTrue(runCatching { a.submit(path,emptyMap(),a.revision) }.isFailure)
        assertEquals(before,requests.size)
    }

    @Test fun restoreDropsSplitBindingsAndInactiveLogoutKeepsCurrentUser() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22
        a.loginDual()
        a.switchTo(22)
        saveLegacyBindings(22,11)
        val b = account()
        b.restore()
        assertEquals(22L,b.user!!.id)
        assertSame(b.web,b.homeWeb)
        assertSame(b.web,b.historyWeb)
        assertSame(b.videoWeb,b.historyWeb)
        assertEquals(setOf("MAIN"),JSONObject(store.load()!!).getJSONObject("roles").keys().asSequence().toSet())
        assertEquals(22L,b.historyId)
        assertEquals(22L,b.recommendationId)
        b.submit("/x/click-interface/web/heartbeat",mapOf("test" to "1"))
        assertTrue(requests.last().header("Cookie")!!.contains("test22"))
        val posted = Buffer().also { requests.last().body!!.writeTo(it) }.readUtf8()
        assertTrue(posted.contains("csrf=test-csrf-22"))
        b.get("/x/web-interface/history/cursor?ps=20")
        assertTrue(requests.last().header("Cookie")!!.contains("test22"))
        b.videoWeb.videoFormats(Clip("","","","BVtest",cid = 3),80)
        assertTrue(requests.last().header("Cookie")!!.contains("test22"))
        b.web.read(RequestStage.CHAT,mapOf("id" to "3"))
        assertTrue(requests.last().header("Cookie")!!.contains("test22"))
        logoutCode = -1
        assertTrue(runCatching { b.logout(11,false) }.isFailure)
        assertNotNull(b.historyWeb.auth)
        logoutCode = 0
        b.logout(11,false)
        assertNotNull(b.historyWeb.auth)
        assertNotNull(b.videoWeb.lease)
        assertEquals(22L,b.user!!.id)
        b.submit("/x/click-interface/web/heartbeat",emptyMap())
        assertTrue(requests.last().header("Cookie")!!.contains("test22"))
        val count = requests.size
        b.remove(11)
        assertEquals(count,requests.size)
        assertEquals(22L,b.historyId)
        assertEquals(22L,b.videoWeb.lease!!.acquire().mid)
        assertEquals(22L,b.user!!.id)
    }

    @Test fun cookieRotationIgnoresLateResponseAfterReauthorization() = runBlocking {
        val a = account()
        a.loginDual()
        responseCookie = "bili_jct=rotated; Domain=bilibili.com; Path=/; Secure"
        a.get("/x/test")
        assertEquals("rotated",csrf(a.web.auth!!))
        val saved = Accounts.decode(store.load()!!)
        assertEquals("rotated",csrf(saved.users.getValue(11).cookies.header(navUrl,clock)!!))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        block = { started.countDown(); release.await(5,TimeUnit.SECONDS) }
        val old = a.web
        val read = async(Dispatchers.IO) { runCatching { a.get("/x/test") } }
        assertTrue(started.await(5,TimeUnit.SECONDS))
        try { a.loginDual() } finally { release.countDown() }
        assertTrue(read.await().exceptionOrNull() is CancellationException)
        assertNotSame(old,a.web)
        assertEquals("test-csrf-11",csrf(a.web.auth!!))
        assertEquals(1,a.accounts.users.size)
    }

    @Test fun allowedDestinationsOnlyAndNoRedirectOrReplay() = runBlocking {
        val cookies = legacyCookies("SESSDATA=test")
        for (url in listOf("https://api.bilibili.com.invalid/", "http://api.bilibili.com/",
            "https://api.bilibili.com:8443/","https://i0.hdslb.com/test","https://app.bilibili.com/",
            "https://passport.bilibili.com/x/passport-login/web/qrcode/poll","https://example.org/")) {
            assertNull(cookies.header(url.toHttpUrl(),clock))
        }
        assertTrue(runCatching { qrAddress("https://bilibili.com@invalid.test/") }.isFailure)
        val hostOnly = Cookie.parse(navUrl,"SESSDATA=bad; Path=/")!!
        assertEquals(cookies,mergeCookies(cookies,listOf(hostOnly),clock))
        val remove = Cookie.parse(navUrl,"SESSDATA=; Max-Age=0; Domain=bilibili.com; Path=/")!!
        assertNull(mergeCookies(cookies,listOf(remove),clock).header(navUrl,clock))
        val paths = mutableListOf<String>()
        val fake = OkHttpClient.Builder().addInterceptor {
            paths.add(it.request().url.encodedPath)
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(307).message("redirect")
                .header("Location","https://example.org/").body("".toResponseBody()).build()
        }.build()
        assertTrue(runCatching { MobileApi(config,fake) { clock }.begin() }.isFailure)
        assertEquals(listOf(RequestStage.CONTEXT.path,"/x/passport-tv-login/qrcode/auth_code"),paths)
    }
    @Test fun successfulDmWithServerWaitIsConsumedBeforeBlockingTheNextSegment() = runBlocking {
        for (trailer in listOf(false,true)) {
            val a = account()
            val clip = Clip("","","","BVtest",cid = 300,aid = 15)
            var calls = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                calls++
                Response.Builder().request(chain.request()).code(200).message("OK").protocol(Protocol.HTTP_2)
                    .header("Content-Type","application/grpc")
                    .apply { if (!trailer) header("Retry-After","30") }
                    .body(ByteArray(5).toResponseBody()).build()
            }.build()
            suspend fun segment(part: Long) = a.videoWeb.loadSegment(clip,part,false,client) {
                Headers.Builder().add("grpc-status","0").apply { if (trailer) add("Retry-After","30") }.build()
            }
            assertEquals(0,segment(1).raw)
            assertTrue(runCatching { segment(2) }.exceptionOrNull() is EndpointWait)
            assertEquals(1,calls)
        }
    }

    @Test fun sameCidRealRequestBuildersAndFakeWireResponses() = runBlocking {
        val a = account()
        val clip = Clip("","","","BVtest",cid = 300,aid = 15)
        val seen = mutableListOf<Request>()
        var status = "0"
        val service = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            val request = chain.request()
            seen.add(request)
            val web = request.url.host == "api.bilibili.com"
            val row = byteArrayOf(10,3,58,1,65)
            val bytes = when {
                web -> row+row
                request.header("authorization") != null -> Buffer().writeByte(0).writeInt(row.size).write(row).readByteArray()
                else -> ByteArray(5)
            }
            Response.Builder().request(request).code(200).message("fixture").protocol(Protocol.HTTP_2)
                .header("Content-Type",if (web) "application/octet-stream" else "application/grpc")
                .body(bytes.toResponseBody()).build()
        }.build()
        val grpc = service.newBuilder().mobileTransport().build()
        suspend fun fetch() = a.videoWeb.loadSegment(clip,5,false,grpc) { Headers.Builder().add("grpc-status",status).build() }
        val guest = fetch()
        a.loginDual()
        val authorized = fetch()
        val web = a.videoWeb.loadSegment(clip,5,true,service)
        val values = listOf(guest,authorized,web)
        assertEquals(listOf(0,1,2),values.map { it.raw })
        assertEquals(listOf(0,1,2),values.map { it.rows.size })
        assertNull(seen[0].header("authorization"))
        assertTrue(seen[1].header("authorization") == "identify_v1 test-access-11")
        val metadata = java.util.Base64.getDecoder().decode(seen[1].header("x-bili-metadata-bin")).decodeToString()
        assertTrue("test-access-11" in metadata && "test-app" in metadata)
        assertFalse("synthetic-only" in metadata)
        seen.take(2).forEach {
            assertNull(it.header("Cookie"))
            assertArrayEquals(mobileSegmentRequest(300,5),it.segmentPayload())
        }
        assertNotNull(seen[2].header("Cookie"))
        assertNull(seen[2].header("authorization"))
        assertEquals("300",seen[2].url.queryParameter("oid"))
        assertEquals("5",seen[2].url.queryParameter("segment_index"))
        a.enableMobileDm(false)
        assertEquals(0,fetch().raw)
        assertNull(seen.last().header("authorization"))
        assertNotNull(a.videoWeb.lease)
        a.enableMobileDm(true)
        status = "16"
        assertTrue(runCatching { fetch() }.exceptionOrNull() is ServiceError)
        assertEquals(5,seen.size)
        assertNull(a.videoWeb.lease)
        assertNotNull(a.web.auth)
        assertNull(Accounts.decode(store.load()!!).users[11]!!.mobile)
    }

    @Test fun webKeepaliveAndSessionReplacementCannotChangeUid() = runBlocking {
        val a = account()
        a.loginDual()
        a.verifyWeb(11)
        val previous = disk
        responseCookie = "SESSDATA=test22; Domain=bilibili.com; Path=/; Secure"
        assertTrue(runCatching { a.get("/x/test") }.isFailure)
        assertSame(previous,disk)
        assertEquals(11L,a.user!!.id)
        val count = requests.size
        for (url in listOf("https://message.bilibili.com/static/avatar.png",
            "https://api.bilibili.com/images/cover.jpg","https://api.vc.bilibili.com/other",
            "https://example.org/","https://api.bilibili.com.invalid/x/test"))
            assertTrue(runCatching { a.messageData(url) }.isFailure)
        assertEquals(count,requests.size)
    }

    @Test fun productionRefreshRotatesOnceForConcurrentReadersAndRestores() = runBlocking {
        val a = account()
        a.loginDual()
        a.enableMobileFeed(true)
        clock += 3600001
        val tokens = List(12) { async(Dispatchers.Default) { a.videoWeb.lease!!.acquire() } }.awaitAll()
        assertTrue(tokens.all { it === tokens.first() && it.access == "rotated-11" })
        val refresh = requests.single { it.url.encodedPath == refreshPath }
        assertNull(refresh.url.query)
        assertNull(refresh.header("Cookie"))
        val fields = refresh.fields()
        assertEquals("test-app",fields["mobi_app"])
        assertTrue(fields["access_key"] == "test-access-11" && fields["refresh_token"] == "test-next")
        assertTrue(fields["sign"]?.length == 32)
        val b = account()
        b.restore()
        b.recommendations(0,false)
        assertTrue(requests.last().url.queryParameter("access_key") == "rotated-11")
        assertEquals("11",requests.last().header("x-bili-mid"))
        assertEquals("UFU",requests.last().header("x-bili-aurora-eid"))
        assertEquals(1,requests.count { it.url.encodedPath == refreshPath })
        assertNotNull(b.web.auth)
    }

    @Test fun productionRefreshOnRestartAndDenialKeepsWeb() = runBlocking {
        val a = account()
        a.loginDual()
        clock += 3540000
        val b = account()
        b.restore()
        assertEquals(1,requests.count { it.url.encodedPath == refreshPath })
        assertTrue(b.accounts.users.getValue(11).mobile!!.refresh == "next-11")
        clock += 7200000
        onRefresh = { """{"code":-101}""" }
        assertTrue(runCatching { b.videoWeb.lease!!.acquire() }.isFailure)
        assertNull(b.videoWeb.lease)
        assertNotNull(b.web.auth)
        assertNotNull(b.problem)
        assertNull(Accounts.decode(store.load()!!).users.getValue(11).mobile)
    }

    @Test fun rotationAfterAccountSwitchCannotOverwriteCurrentState() = runBlocking {
        val a = account()
        a.loginDual()
        clock += 3600001
        val pending = CountDownLatch(1)
        val release = CountDownLatch(1)
        onRefresh = {
            pending.countDown()
            release.await(5,TimeUnit.SECONDS)
            rotated()
        }
        val old = a.web.lease!!
        val refresh = async(Dispatchers.IO) { runCatching { old.acquire() } }
        assertTrue(pending.await(5,TimeUnit.SECONDS))
        try { a.switchTo(0) } finally { release.countDown() }
        assertTrue(refresh.await().exceptionOrNull() is CancellationException)
        assertNull(a.user)
        assertNull(a.web.lease)
        assertTrue(Accounts.decode(store.load()!!).users.getValue(11).mobile!!.refreshPending)
        assertEquals(1,requests.count { it.url.encodedPath == refreshPath })
    }

    @Test fun productionRefreshUnknownOutcomeNeverReplaysAfterRestart() = runBlocking {
        for (reply in listOf<() -> String>({ throw IOException() },{ rotated(22) },{ ok("{}") })) {
            disk = null
            requests.clear()
            val a = account()
            a.loginDual()
            clock += 3600001
            onRefresh = reply
            repeat(2) { assertTrue(runCatching { a.videoWeb.lease!!.acquire() }.isFailure) }
            val restored = account()
            restored.restore()
            assertTrue(restored.accounts.users.getValue(11).mobile!!.refreshPending)
            assertEquals(1,requests.count { it.url.encodedPath == refreshPath })
            assertNotNull(restored.web.auth)
        }
    }

    @Test fun productionRefreshBackoffAndAtomicWriteFailure() = runBlocking {
        val a = account()
        a.loginDual()
        clock += 3600001
        val lease = a.web.lease!!
        onRefresh = { """{"code":429}""" }
        repeat(3) { assertTrue(runCatching { lease.acquire() }.isFailure) }
        assertEquals(1,requests.count { it.url.encodedPath == refreshPath })
        assertFalse(a.accounts.users.getValue(11).mobile!!.refreshPending)
        val b = account()
        clock += 60000
        onRefresh = { full = true; rotated() }
        b.restore()
        assertTrue(Accounts.decode(store.load()!!).users.getValue(11).mobile!!.refreshPending)
        full = false
        assertTrue(b.web.lease!!.acquire().access == "rotated-11")
        assertFalse(Accounts.decode(store.load()!!).users.getValue(11).mobile!!.refreshPending)
        assertEquals(2,requests.count { it.url.encodedPath == refreshPath })
    }

    @Test fun matchedRenewalSurvivesRestartAndMobileRevocationIsSeparate() = runBlocking {
        var revoked = false
        val provider = MobileClient("local","test-app","test-id",config.sign,
            renew = { MobileToken(it.mid,it.audience,"renewed","next",clock+1000000) },
            revoke = { revoked = it.access == "renewed" })
        val a = account(provider)
        a.loginDual()
        clock += 3600001
        assertEquals("renewed",a.videoWeb.lease!!.acquire().access)
        val restored = account(provider)
        restored.restore()
        assertEquals("next",restored.videoWeb.lease!!.acquire().refresh)
        restored.logout(11,true)
        assertTrue(revoked)
        assertNull(restored.videoWeb.lease)
        assertNotNull(restored.web.auth)
        assertNull(Accounts.decode(store.load()!!).users.getValue(11).mobile)
    }

    @Test fun switchStopsStaleHeartbeatAndRefreshResult() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val provider = MobileClient("local","test-app","test-id",config.sign,renew = {
            started.complete(Unit)
            resume.await()
            MobileToken(it.mid,it.audience,"late","next",clock+1000000)
        })
        val a = account(provider)
        a.loginDual()
        val previous = a.revision
        clock += 3600001
        val lease = a.videoWeb.lease!!
        val task = async { runCatching { lease.acquire() } }
        started.await()
        a.switchTo(0)
        val committed = disk
        val count = requests.size
        resume.complete(Unit)
        assertTrue(task.await().exceptionOrNull() is CancellationException)
        assertTrue(runCatching {
            a.submit("/x/click-interface/web/heartbeat",emptyMap(),previous)
        }.exceptionOrNull() is CancellationException)
        assertSame(committed,disk)
        assertEquals(count,requests.size)
        assertNull(a.user)
        assertNull(a.historyUser)
        assertNull(a.videoWeb.lease)
        assertEquals(0L,a.accounts.activeId)
    }

    @Test fun reauthorizationUsesCurrentMatchingClientAndMismatchedBuildNeverUsesIt() = runBlocking {
        val a = account()
        a.loginDual()
        val old = a.web
        val reauth = a.begin()
        assertTrue(reauth.mobile)
        assertEquals(ScanStatus.Done,a.poll(reauth))
        assertNotSame(old,a.web)
        assertEquals(11L,a.videoWeb.lease!!.acquire().mid)
        val other = account(MobileClient("other","test-app","local",config.sign))
        other.restore()
        assertNull(other.videoWeb.lease)
        assertNotNull(other.videoWeb.auth)
        assertFalse(other.canRevoke(11))
        assertFalse(other.matches(other.accounts.users.getValue(11).mobile!!))
    }

    @Test fun connectionSendAndResponseFailuresNeverReplayOrLeak() = runBlocking {
        for (phase in listOf(WirePhase.CONNECT,WirePhase.SEND,WirePhase.RECEIVE)) {
            for (sending in listOf(true,false)) {
                requests.clear()
                val a = account()
                val path = if (sending) sendPath else "/x/passport-login/login/sms"
                beforeCall = { call ->
                    if (call.request().url.encodedPath == path) {
                        val listener = call.request().tag(WireProgress::class.java)!!.listen(EventListener.NONE)
                        listener.dnsStart(call,"passport.bilibili.com")
                        if (phase != WirePhase.CONNECT) listener.requestHeadersStart(call)
                        if (phase == WirePhase.RECEIVE) listener.requestBodyEnd(call,123)
                        listener.connectStart(call,java.net.InetSocketAddress.createUnresolved("fixture",443),java.net.Proxy.NO_PROXY)
                        if (phase == WirePhase.CONNECT) throw java.net.ConnectException("private")
                        throw java.net.SocketTimeoutException("private")
                    }
                }
                val ticket = if (sending) null else a.sendTestSms()
                val error = runCatching {
                    if (ticket == null) a.sendTestSms() else a.login(ticket,"123456")
                }.exceptionOrNull() as AuthFailure
                assertFalse(error.message!!.contains("private"))
                assertTrue(error.cause!!.cause is IOException)
                assertTrue(error.message!!.contains(when (phase) {
                    WirePhase.CONNECT -> "连接失败"
                    WirePhase.SEND -> "发送超时"
                    else -> "等待响应超时"
                }))
                if (phase != WirePhase.CONNECT) assertTrue(error.message!!.contains(if (sending) "先查看短信" else "结果不明"))
                if (ticket != null) assertEquals(phase == WirePhase.CONNECT,a.canSubmitSms(ticket,"123456",false))
                else assertEquals(if (phase == WirePhase.CONNECT) 0 else 60,a.smsWaitSeconds())
                assertEquals(1,requests.count { it.url.encodedPath == path })
            }
        }
    }

    @Test fun keyFailuresHaveSeparateCallsAndNeverClaimSubmission() = runBlocking {
        val a = account()
        val ticket = a.sendTestSms()
        beforeCall = { call ->
            if (call.request().url.encodedPath.endsWith("/web/key")) {
                val progress = call.request().tag(WireProgress::class.java)!!
                assertEquals(WirePhase.UNKNOWN,progress.phase)
                progress.listen(EventListener.NONE).dnsStart(call,"passport.bilibili.com")
                throw java.net.ConnectException("private")
            }
        }
        val error = runCatching { a.login(ticket,"123456") }.exceptionOrNull() as AuthFailure
        assertEquals(AuthStage.PUBLIC_KEY,error.stage)
        assertTrue(error.message!!.contains("公钥连接失败"))
        assertTrue(error.message!!.contains("验证码未提交"))
        assertTrue(a.canSubmitSms(ticket,"123456",false))
        val calls = startedCalls.filter { it.request().url.host == "passport.bilibili.com" }
        assertEquals(4,calls.size)
        assertEquals(1,calls.count { it.request().url.encodedPath.endsWith("/sms/send") })
        assertEquals(3,calls.count { it.request().url.encodedPath.endsWith("/web/key") })
        assertEquals(4,calls.map { it.request().tag(WireProgress::class.java)!! }.distinct().size)
        assertFalse(requests.any { it.url.encodedPath.endsWith("/login/sms") })
    }

    @Test fun settingsKeepPreviousBindingOnSaveFailureOrExpiredWebLogin() = runBlocking {
        val a = account()
        a.loginDual()
        mid = 22
        changeGrant = { it.getJSONObject("cookie_info").getJSONArray("cookies").getJSONObject(1)
            .put("expires",clock/1000+1) }
        a.loginDual()
        a.switchTo(11)
        val original = disk
        full = true
        val failure = runCatching { a.switchTo(22) }.exceptionOrNull()
        assertTrue(failure is ServiceError && failure.message!!.contains("切换账号失败"))
        assertSame(original,disk)
        assertEquals(11L,a.user!!.id)
        full = false
        clock += 1000
        assertTrue(a.needsWebLogin(22))
        assertTrue(runCatching { a.switchTo(22) }.exceptionOrNull() is SignedOut)
        assertSame(original,disk)
        changeGrant = null
        a.loginDual()
        assertFalse(a.needsWebLogin(22))
        a.switchTo(22)
        a.logout(22,false)
        assertTrue(a.needsWebLogin(22))
        assertTrue(runCatching { a.switchTo(22) }.exceptionOrNull() is SignedOut)
        a.loginDual()
        assertEquals(22L,a.user!!.id)
    }

    @Test fun expiryBeforeAndDuringKeyReadDisablesLogin() = runBlocking {
        for (during in listOf(false,true)) {
            requests.clear()
            val a = account()
            val ticket = a.sendTestSms()
            clock += 299999
            assertTrue(a.canSubmitSms(ticket,"123456",false))
            assertFalse(a.canSubmitSms(ticket,"123456",true))
            if (!during) clock++
            beforeRequest = { if (it.url.encodedPath.endsWith("/web/key")) clock++ }
            val error = runCatching { a.login(ticket,"123456") }.exceptionOrNull() as AuthFailure
            assertTrue(error.message!!.contains("重新获取"))
            assertFalse(a.canSubmitSms(ticket,"123456",false))
            assertEquals(if (during) 1 else 0,requests.count { it.url.encodedPath.endsWith("/web/key") })
            assertTrue(requests.none { it.url.encodedPath.endsWith("/login/sms") })
            assertEquals(0,a.smsWaitSeconds())
        }
    }

    @Test fun localLimitPreservesNewTicketWithoutKeyReadOrPost() = runBlocking {
        val a = account()
        decorate = { if (it.endsWith("/login/sms")) code(429).header("Retry-After","180") }
        val first = a.sendTestSms()
        assertTrue(runCatching { a.login(first,"123456") }.isFailure)
        assertTrue(first.submitted)
        clock += 61000
        decorate = {}
        val count = requests.size
        assertEquals(119,a.smsSubmitWaitSeconds())
        assertEquals(0,a.smsWaitSeconds())
        val ticket = a.sendTestSms()
        assertEquals(listOf(sendPath),requests.drop(count).map { it.url.encodedPath })
        assertTrue(runCatching { a.login(ticket,"123456") }.isFailure)
        assertEquals(count+1,requests.size)
        clock += 119000
        assertEquals(0,a.smsSubmitWaitSeconds())
        assertTrue(a.canSubmitSms(ticket,"123456",false))
        a.login(ticket,"123456")
        assertEquals(2,requests.count { it.url.encodedPath.endsWith("/login/sms") })
    }

    @Test fun qrRefreshRestartsTheCountdownAndRetiresTheOldCode() = runBlocking {
        val a = account()
        val old = a.begin()
        assertEquals(180,old.secondsLeft(clock))
        clock += 1001
        assertEquals(179,old.secondsLeft(clock))
        val fresh = a.begin()
        assertEquals(180,fresh.secondsLeft(clock))
        val start = requests.size
        assertEquals(ScanStatus.Expired,a.poll(old))
        assertEquals(start,requests.size)
        assertNull(a.user)
        code = 86038
        assertEquals(ScanStatus.Expired,a.poll(fresh))
        assertTrue(fresh.secondsLeft(clock) > 0)
        val retired = requests.size
        assertEquals(ScanStatus.Expired,a.poll(fresh))
        assertEquals(retired,requests.size)
        val next = a.begin()
        clock = next.deadline - 1
        assertEquals(1,next.secondsLeft(clock))
        clock++
        assertEquals(0,next.secondsLeft(clock))
        val before = requests.size
        assertEquals(ScanStatus.Expired,a.poll(next))
        assertEquals(before,requests.size)
        assertNull(a.user)
    }

    @Test fun qrRecoversWithoutLosingConfirmationOrReplayingFinalGrant() = runBlocking {
        val a = account()
        val scan = a.begin()
        val end = scan.deadline
        code = 86039
        assertEquals(ScanStatus.Waiting,a.poll(scan))
        beforeRequest = { throw java.net.SocketTimeoutException() }
        assertEquals(ScanStatus.Waiting,a.poll(scan))
        assertEquals(1000L,scan.retryMs)
        assertEquals(end,scan.deadline)
        beforeRequest = {}
        code = 86090
        assertEquals(ScanStatus.Confirm,a.poll(scan))
        decorate = { code(503).header("Retry-After","12") }
        assertEquals(ScanStatus.Confirm,a.poll(scan))
        assertEquals(12000L,scan.retryMs)
        val count = requests.size
        assertEquals(ScanStatus.Confirm,a.poll(scan))
        assertEquals(count,requests.size)
        clock += 12000
        decorate = {}
        code = 86099
        assertEquals(ScanStatus.Confirm,a.poll(scan))
        assertEquals(end,scan.deadline)
        code = 0
        assertEquals(ScanStatus.Done,a.poll(scan))
        val late = a.begin()
        beforeRequest = { a.cancelScan(late) }
        assertEquals(ScanStatus.Expired,a.poll(late))
        beforeRequest = {}
        val terminal = a.begin()
        missing = true
        assertTrue(runCatching { a.poll(terminal) }.isFailure)
        assertEquals(ScanStatus.Expired,a.poll(terminal))
        assertEquals(1,requests.count { it.url.encodedPath == RequestStage.NAV.path })
    }

    @Test fun sliderProofSurvivesCloseAndContinuesTheOriginalSendOnce() = runBlocking {
        val a = account()
        var sends = 0
        onSend = { if (++sends == 1) challengeReply(1) else ok("""{"captcha_key":"ticket"}""") }
        val ticket = a.requestSms(testNumber) { challenge ->
            val verification = ink.tooru.bicobico.platform.Verification()
            val value = "v".repeat(513)
            verification.receive(challenge.token,JSONObject().put("type","success")
                .put("geetest_challenge","updated-challenge").put("geetest_validate",value)
                .put("geetest_seccode","test|jordan").toString())
            verification.receive(challenge.token,"""{"type":"close"}""")
            verification.await().also {
                assertEquals(value,it.validate)
                assertEquals("updated-challenge",it.challenge)
                assertEquals("test|jordan",it.seccode)
            }
        }
        assertEquals(2,sends)
        assertTrue(a.validSms(ticket))
        val fields = requests.last { it.url.encodedPath == sendPath }.fields()
        assertEquals("updated-challenge",fields["gee_challenge"])
        assertEquals("test|jordan",fields["gee_seccode"])
    }

    @Test fun invalidSliderResultAndExplicitCloseAreDifferent() = runBlocking {
        for ((message,kind) in listOf("""{"type":"success"}""" to AuthKind.INCOMPLETE,
            """{"type":"close"}""" to AuthKind.STATE, """{"type":"error"}""" to AuthKind.SERVICE)) {
            val verification = ink.tooru.bicobico.platform.Verification()
            verification.receive("fixture",message)
            verification.close()
            val error = runCatching { verification.await() }.exceptionOrNull() as AuthFailure
            assertEquals(kind,error.kind)
        }
    }

    @Test fun verificationFailureCloseAndTimeoutDoNotSendAgain() = runBlocking {
        val a = account()
        onSend = { """{"code":-105,"data":{}}""" }
        beforeRequest = { if (it.url.encodedPath.endsWith("/pre")) throw IOException() }
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        assertEquals(0,a.smsWaitSeconds())
        beforeRequest = {}
        onSend = { challengeReply(1) }
        for ((index,kind) in listOf(AuthKind.SERVICE,AuthKind.STATE,AuthKind.TIMEOUT).withIndex()) {
            val error = runCatching {
                a.requestSms(testNumber) {
                    val verification = ink.tooru.bicobico.platform.Verification()
                    if (index == 0) verification.failed()
                    if (index == 1) verification.close()
                    verification.await(10)
                }
            }.exceptionOrNull() as AuthFailure
            assertEquals(kind,error.kind)
            assertEquals(0,a.smsWaitSeconds())
            assertEquals(index+2,requests.count { it.url.encodedPath == sendPath })
        }
    }

    @Test fun challengeRegistrationRateLimitSurvivesReopening() = runBlocking {
        val a = account()
        onSend = { """{"code":-105,"data":{}}""" }
        decorate = { if (it.endsWith("/captcha/pre")) code(429).header("Retry-After","135") }
        val failure = runCatching { a.sendTestSms() }.exceptionOrNull() as AuthFailure
        assertEquals(AuthStage.HUMAN_VERIFY,failure.stage)
        assertEquals(AuthKind.RATE_LIMIT,failure.kind)
        a.cancelSms()
        assertTrue(failure.message!!.contains("验证") && failure.message!!.contains("135 秒"))
        assertFalse(failure.message!!.contains("过期"))
        assertEquals(135,a.smsWaitSeconds())
        assertEquals("安全验证注册受限，请 135 秒后重试",
            smsWaitHint(failure.stage,a.smsWaitSeconds(),a.smsSubmitWaitSeconds(),false))
        clock += 134999
        assertEquals("安全验证注册受限，请 1 秒后重试",
            smsWaitHint(failure.stage,a.smsWaitSeconds(),a.smsSubmitWaitSeconds(),false))
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        assertEquals(1,requests.count { it.url.encodedPath == sendPath })
        clock++
        onSend = { sentReply }
        a.sendTestSms()
        assertEquals(60,a.smsWaitSeconds())
    }

    @Test fun retryWidgetKeepsChallengeAndOnlySubmitsCompletedProof() = runBlocking {
        val a = account()
        var calls = 0
        var opened = 0
        onSend = { if (++calls == 1) challengeReply(1) else sentReply }
        a.requestSms(testNumber) { challenge ->
            ink.tooru.bicobico.platform.verifyWithRetry(open = {
                assertEquals(1,calls)
                if (opened++ == 0) throw AuthFailure.create(AuthStage.HUMAN_VERIFY,AuthKind.SERVICE,"fixture")
                proof(challenge)
            },retry = { true })
        }
        assertEquals(2,opened)
        assertEquals(2,calls)
        val sends = requests.filter { it.url.encodedPath == sendPath }.map { it.fields() }
        assertNotEquals(sends[0]["login_session_id"],sends[1]["login_session_id"])
    }

    @Test fun visitorContextIsScopedAndCannotAcquireAccountCookies() = runBlocking {
        val a = account()
        a.loginDual()
        decorate = { if (it == sendPath) {
            addHeader("Set-Cookie","b_lsid=visitor; Path=/x/passport-login/web; Secure")
            addHeader("Set-Cookie","SESSDATA=poison; Path=/; Secure")
            addHeader("Set-Cookie","buvid_fp=wrong; Domain=example.org; Path=/")
        } }
        a.login(a.sendTestSms(),"123456")
        val login = requests.filter { it.url.host == "passport.bilibili.com" }
        assertEquals(5,login.size)
        for (r in login) {
            assertEquals("https://www.bilibili.com/",r.header("Referer"))
            assertEquals(config.mobiApp,r.header("app-key"))
            val cookie = r.header("Cookie")!!
            assertTrue(cookie.contains("b_nut=1700000000"))
            assertEquals(r.url.encodedPath.endsWith("/web/key"),cookie.contains("visitor"))
            assertFalse(cookie.contains("SESSDATA") || cookie.contains("wrong"))
        }
        // Each completed login retires its visitor. Each Nav has a separate context.
        val contexts = requests.filter { it.url.encodedPath == RequestStage.CONTEXT.path }
        assertEquals(4,contexts.size)
        assertTrue(contexts.all { it.header("Cookie") == null })
    }

    @Test fun irrelevantExpiredDuplicatesDoNotPoisonEitherGrant() = runBlocking {
        changeGrant = { grant ->
            for (name in listOf("sid","DedeUserID__ckMd5")) grant.getJSONObject("cookie_info")
                .getJSONArray("cookies").put(JSONObject().put("name",name).put("value","expired").put("expires",1))
            repeat(2) { grant.getJSONObject("cookie_info").getJSONArray("cookies")
                .put(JSONObject().put("name","unused").put("expires",1)) }
        }
        val a = account()
        a.loginDual()
        a.login(a.sendTestSms(),"123456")
        assertEquals(3,a.accounts.users.getValue(11).cookies.size)
    }

    @Test fun explicitLoginActivatesNewAccountAndRestoreKeepsAnonymousSelection() = runBlocking {
        val a = account()
        a.loginDual()
        a.profileOpened()
        mid = 22
        a.loginDual()
        assertTrue(a.openProfileAfterLogin)
        assertEquals(22L,a.accounts.activeId)
        assertEquals(22L,a.user!!.id)
        a.profileOpened()
        a.switchTo(0)
        saveLegacyBindings(0,22)
        val b = account()
        b.restore()
        assertFalse(b.openProfileAfterLogin)
        assertNull(b.user)
        assertEquals(0L,b.accounts.activeId)
        assertNull(b.homeWeb.auth)
        assertEquals(0L,b.historyId)
        assertNull(b.historyWeb.auth)
        assertNull(b.historyUser)
        assertNull(b.videoWeb.lease)
        b.loginDual()
        assertTrue(b.openProfileAfterLogin)
        assertEquals(22L,b.accounts.activeId)
        b.profileOpened()
        mid = 33
        b.login(b.sendTestSms(),"123456")
        assertTrue(b.openProfileAfterLogin)
        assertEquals(33L,b.user!!.id)
        assertEquals(setOf(11L,22L,33L),b.accounts.users.keys)
        assertEquals(33L,b.accounts.activeId)
        val restored = account()
        restored.restore()
        assertEquals(33L,restored.user!!.id)
        assertFalse(restored.openProfileAfterLogin)
        restored.switchTo(33)
        assertEquals(33L,restored.user!!.id)
        assertEquals(33L,restored.videoWeb.lease!!.acquire().mid)
    }

    @Test fun failedAccountSaveDoesNotSwitchOrOpenProfile() = runBlocking {
        val a = account()
        a.loginDual()
        a.profileOpened()
        mid = 22
        full = true
        assertTrue(runCatching { a.loginDual() }.isFailure)
        assertFalse(a.openProfileAfterLogin)
        assertEquals(11L,a.user!!.id)
        assertEquals(setOf(11L),a.accounts.users.keys)
    }

    @Test fun unsentResendPreservesOnlyTheSameLiveNumber() = runBlocking {
        val a = account()
        val ticket = a.sendTestSms()
        clock += 61000
        beforeCall = { call ->
            if (call.request().url.encodedPath == sendPath) {
                call.request().tag(WireProgress::class.java)!!.listen(EventListener.NONE)
                    .dnsStart(call,"passport.bilibili.com")
                throw java.net.ConnectException()
            }
        }
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        assertTrue(a.canSubmitSms(ticket,"123456",false))
        assertTrue(runCatching { a.requestSms(SmsNumber("86","13000000000"),::proof) }.isFailure)
        assertFalse(a.validSms(ticket))
        beforeCall = {}
        val second = a.sendTestSms()
        clock += 61000
        onSend = { throw IOException() }
        assertTrue(runCatching { a.sendTestSms() }.isFailure)
        assertFalse(a.validSms(second))
        assertEquals(5,requests.count { it.url.encodedPath == sendPath })
    }

    @Test fun keyWaitKeepsTicketAndBlocksLoginOnly() = runBlocking {
        val a = account()
        val ticket = a.sendTestSms()
        decorate = { if (it.endsWith("/web/key")) code(503).header("Retry-After","180") }
        assertTrue(runCatching { a.login(ticket,"123456") }.isFailure)
        val count = requests.size
        clock += 61000
        assertTrue(a.validSms(ticket))
        assertFalse(a.canSubmitSms(ticket,"123456",false))
        assertEquals(119,a.smsSubmitWaitSeconds())
        assertEquals(0,a.smsWaitSeconds())
        val failure = runCatching { a.login(ticket,"123456") }.exceptionOrNull()
        assertTrue(failure!!.message!!.contains("119 秒"))
        assertEquals(count,requests.size)
        decorate = {}
        clock += 119000
        assertTrue(a.canSubmitSms(ticket,"123456",false))
        a.login(ticket,"123456")
        assertEquals(1,requests.count { it.url.encodedPath.endsWith("/login/sms") })
    }

    @Test fun successWithRetryAfterIsConsumedOnceAndGatesFutureRequests() = runBlocking {
        val a = account()
        decorate = { when {
            it == sendPath -> header("Retry-After","95")
            it.endsWith("/login/sms") -> header("Retry-After","10")
        } }
        val ticket = a.sendTestSms()
        assertEquals(95,a.smsWaitSeconds())
        a.login(ticket,"123456")
        assertEquals(11L,a.user!!.id)
        assertTrue(runCatching { a.login(ticket,"123456") }.isFailure)
        assertEquals(1,requests.count { it.url.encodedPath.endsWith("/login/sms") })
        assertEquals(95,a.smsWaitSeconds())
    }

    @Test fun rateHeadersDoNotTurnErrorsIntoSuccessfulGrants() = runBlocking {
        for (http in listOf(200,429,503)) {
            val a = account()
            val ticket = a.sendTestSms()
            code = if (http == 200) 429 else 0
            decorate = { if (it.endsWith("/login/sms")) code(http).header("Retry-After","135") }
            val failure = runCatching { a.login(ticket,"123456") }.exceptionOrNull() as AuthFailure
            assertEquals(if (http == 200) 429 else http,failure.status)
            assertEquals(135,a.smsSubmitWaitSeconds())
            assertEquals(60,a.smsWaitSeconds())
            assertNull(disk)
        }
    }

    @Test fun guestBootstrapRecoversOnTheNextIndependentAttempt() = runBlocking {
        val a = account()
        decorate = { if (it == RequestStage.CONTEXT.path) code(503) }
        val first = a.begin()
        code = 86039
        a.poll(first)
        assertEquals(1,requests.count { it.url.encodedPath == RequestStage.CONTEXT.path })
        decorate = {}
        a.begin()
        assertEquals(2,requests.count { it.url.encodedPath == RequestStage.CONTEXT.path })
        assertTrue(requests.last().header("Cookie").orEmpty().contains("buvid3"))
    }

    @Test fun savedLoginRetiresVisitorEvenWhenAnOldReplyArrivesLate() = runBlocking {
        val a = account()
        val old = a.begin()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        beforeRequest = {
            if (it.url.encodedPath.endsWith("/poll")) {
                started.countDown()
                release.await(10,TimeUnit.SECONDS)
            }
        }
        decorate = { if (it.endsWith("/poll") || it.endsWith("/login/sms"))
            addHeader("Set-Cookie","b_lsid=previous; Path=/; Secure") }
        val late = async(Dispatchers.IO) { runCatching { a.poll(old) } }
        assertTrue(started.await(5,TimeUnit.SECONDS))
        try { a.login(a.sendTestSms(),"123456") } finally { release.countDown() }
        late.await()
        assertEquals(11L,a.user!!.id)
        mid = 22
        beforeRequest = {}
        decorate = {}
        val next = a.begin()
        assertFalse(requests.last().header("Cookie").orEmpty().contains("previous"))
        assertEquals(ScanStatus.Done,a.poll(next))
        assertEquals(setOf(11L,22L),a.accounts.users.keys)
        assertEquals(22L,a.user!!.id)
    }

    @Test fun qrDeadlineStartsAtIssueAndFirstLoginOpensProfileOnce() = runBlocking {
        val a = account()
        beforeRequest = { if (it.url.encodedPath.endsWith("/auth_code")) clock += 9000 }
        val scan = a.begin()
        assertEquals(clock+180000,scan.deadline)
        clock += 179999
        assertEquals(ScanStatus.Done,a.poll(scan))
        assertTrue(a.openProfileAfterLogin)
        assertEquals(11L,a.user!!.id)
        a.profileOpened()
        assertFalse(a.openProfileAfterLogin)
        a.switchTo(0)
        assertFalse(a.openProfileAfterLogin)
        assertNull(a.user)
    }

    @Test fun lateUnsentResendCannotUndoCancellationOrAccountSwitch() = runBlocking {
        for (switch in listOf(false,true)) {
            val a = account()
            beforeCall = {}
            if (switch) a.loginDual() // Actually change from a signed-in account to guest.
            val ticket = a.sendTestSms()
            clock += 61000
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            beforeCall = { call ->
                if (call.request().url.encodedPath == sendPath) {
                    call.request().tag(WireProgress::class.java)!!.listen(EventListener.NONE)
                        .dnsStart(call,"passport.bilibili.com")
                    started.countDown()
                    release.await(10,TimeUnit.SECONDS)
                    throw java.net.ConnectException()
                }
            }
            val resend = async(Dispatchers.IO) { runCatching { a.sendTestSms() } }
            assertTrue(started.await(5,TimeUnit.SECONDS))
            try {
                assertTrue(runCatching { a.sendTestSms() }.isFailure)
                if (switch) a.switchTo(0) else a.cancelSms()
            } finally { release.countDown() }
            assertTrue(resend.await().isFailure)
            assertFalse(a.validSms(ticket))
        }
    }

    @Test fun rejectedSmsShowsServerReasonAndAllowsManualCorrectionWithoutResending() = runBlocking {
        val a = account()
        val ticket = a.sendTestSms()
        decorate = { if (it.endsWith("/login/sms"))
            body("""{"code":-400,"message":"请求参数错误"}""".toResponseBody()) }
        val failure = runCatching { a.login(ticket,"123") }.exceptionOrNull() as AuthFailure
        assertEquals(-400,failure.status)
        assertEquals("请求参数错误",failure.message)
        assertFalse(ticket.submitted)
        assertTrue(a.validSms(ticket))
        assertTrue(a.canSubmitSms(ticket,"654321",false))
        assertEquals(60,a.smsWaitSeconds())
        assertEquals(1,requests.count { it.url.encodedPath.endsWith("/login/sms") })
        assertNull(disk)
        decorate = {}
        a.login(ticket,"654321")
        assertEquals(11L,a.user!!.id)
        assertEquals(2,requests.count { it.url.encodedPath.endsWith("/login/sms") })
        assertEquals(1,requests.count { it.url.encodedPath.endsWith("/sms/send") })
    }

    @Test fun correctableLoginWithWaitRetainsTicketWithoutPrematurePost() = runBlocking {
        val a = account()
        val ticket = a.sendTestSms()
        code = 1006
        decorate = { if (it.endsWith("/login/sms")) header("Retry-After","10") }
        val error = runCatching { a.login(ticket,"123456") }.exceptionOrNull() as AuthFailure
        assertEquals(AuthKind.INVALID_CODE,error.kind)
        assertTrue(a.validSms(ticket))
        assertFalse(a.canSubmitSms(ticket,"654321",false))
        assertEquals(10,a.smsSubmitWaitSeconds())
        assertEquals(60,a.smsWaitSeconds())
        val initial = requests.size
        assertTrue(runCatching { a.login(ticket,"654321") }.isFailure)
        assertEquals(initial,requests.size)
        clock += 10000
        assertTrue(a.canSubmitSms(ticket,"654321",false))
        assertEquals(50,a.smsWaitSeconds())
        assertNull(smsWaitHint(null,a.smsWaitSeconds(),a.smsSubmitWaitSeconds(),true))
        code = 0
        decorate = {}
        a.login(ticket,"654321")
        assertEquals(2,requests.count { it.url.encodedPath.endsWith("/login/sms") })
    }

    @Test fun optionalCookiesExpiringDuringNavAreDiscardedButCoreExpiryFails() = runBlocking {
        navDelay = 1500
        val a = account()
        changeGrant = { grant -> grant.getJSONObject("cookie_info").getJSONArray("cookies").put(
            JSONObject().put("name","sid").put("value","stale").put("expires",clock/1000+1)) }
        a.loginDual()
        val saved = disk
        assertFalse(Accounts.decode(store.load()!!).users.getValue(11).cookies.any { it.name == "sid" })
        for (i in 0..2) {
            changeGrant = { grant -> grant.getJSONObject("cookie_info").getJSONArray("cookies")
                .getJSONObject(i).put("expires",clock/1000+1) }
            assertTrue(runCatching { a.loginDual() }.isFailure)
            assertSame(saved,disk)
        }
    }
}
