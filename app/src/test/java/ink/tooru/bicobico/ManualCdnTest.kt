package ink.tooru.bicobico.player

import android.content.SharedPreferences
import ink.tooru.bicobico.data.Stream
import kotlinx.coroutines.*
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class ManualCdnTest {
    private val source = "upos-sz-mirrorali.bilivideo.com"
    private val path = "/upgcxcode/01/02/123/123-1-80.m4s?deadline=999&sign=A%2Fb%3D&os=upos&x=1&x=2"
    private val video = "https://$source$path"
    private val audio = video.replace("80.m4s","30280.m4s")

    @Test fun allChoicesUseSameRawVideoTargetsAndSelectWhatWasMeasured() {
        val backup = "https://b.bilivideo.com/video"
        val urls = listOf(video,backup)
        val targets = cdnTargets(urls,true)
        val choices = listOf(CDN_ORIGINAL,1) + Mirror.entries.map { it.id }
        assertEquals(choices,targets.flatMap { it.lines })
        assertEquals(5,targets.map { it.url }.distinct().size)
        for (selected in choices + CDN_AUTO) {
            val track = CdnTrack(mediaCandidates(urls,selected),TrackRoutes(),false,0,selected,0,CdnHistory()) { _,_,_,_,_ -> }
            if (selected != CDN_AUTO) {
                val measured = targets.single { selected in it.lines }
                assertEquals(measured.url,track.urls[track.order().first()])
            }
            assertEquals(choices,cdnTargets(urls,true).flatMap { it.lines })
        }
        assertEquals(listOf(CDN_ORIGINAL,1),cdnTargets(urls,false).flatMap { it.lines })
    }

    @Test fun serviceMirrorAliasesAndDuplicateUrlsShareOneRequest() = runBlocking {
        for (mirror in Mirror.entries) {
            val provided = video.replace(source,mirror.host).replace("999","888")
            val targets = cdnTargets(listOf(video,provided,provided),true)
            assertEquals(4,targets.size)
            assertEquals(listOf(1,2,mirror.id),targets.single { it.url == provided }.lines)
            assertEquals("备用 1 · ${mirror.label}",cdnLabel(1,cdnHost(provided)))
            assertEquals("主线 · ${mirror.label}",cdnLabel(0,cdnHost(provided)))
            val calls = mutableListOf<String>()
            measureLines(targets,{ calls.add(it); CdnSample(206,1,100) }) { _,_ -> }
            assertEquals(4,calls.distinct().size)
            assertEquals(1,calls.count { it == provided })
            assertEquals(listOf(CDN_ORIGINAL,mirror.id),cdnTargets(listOf(provided),true).first().lines)
        }
    }

    @Test fun incompatibleDoesNotMeasureOriginalAsMirror() = runBlocking {
        val raw = video.replace("os=upos","os=mcdn")
        val targets = cdnTargets(listOf(raw),true)
        val calls = mutableListOf<String>()
        measureLines(targets,{ calls.add(it); CdnSample(206,4,50) }) { _,_ -> }
        assertEquals(listOf(raw),calls)
        assertEquals(Mirror.entries.map { it.id },targets.filter { it.url == null }.flatMap { it.lines })
        for (urls in listOf(emptyList(),listOf(""),listOf("https://$source.evil.test$path"),
                listOf("https://user@$source$path"),listOf("invalid"))) {
            val unavailable = cdnTargets(urls,true)
            assertTrue(unavailable.all { it.url == null })
            measureLines(unavailable,{ error("unexpected sample") }) { _,_ -> }
        }
    }

    @Test fun cancelledReadCannotPublishOrProceedToNextLine() = runBlocking {
        val calls = mutableListOf<String>()
        val results = mutableListOf<CdnSample>()
        val job = launch {
            measureLines(cdnTargets(listOf(video),true),{
                calls.add(it)
                currentCoroutineContext().cancel()
                CdnSample(206,10,123)
            }) { _,result -> if (result != null) results.add(result) }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf(video),calls)
        assertTrue(results.isEmpty())
    }

    @Test fun rateIncludesStartupAndOnlyCompleteSuccessCanWin() {
        fun response(code: Int, bytes: Int) = Response.Builder().request(Request.Builder().url(video).build())
            .protocol(Protocol.HTTP_1_1).code(code).message("test").header("Content-Range","bytes 0-9999/99999")
            .body(ByteArray(bytes).toResponseBody()).build()
        val times = listOf(110L,140L).iterator()
        val good = response(206,10000).use { readSample(it,10000,100) { times.next() } }
        assertEquals(CdnSample(206,10,2000000),good)
        assertEquals("首字节 10 ms · 0.25 MB/s",good.metrics)
        val bad = listOf(response(206,1).use { readSample(it,10000,100) },
            response(403,10000).use { readSample(it,10000,100) },CdnSample(-4,1,99999999),
            CdnSample(206,1,0),CdnSample(200,-1,99999999))
        val samples = bad.indices.associateWith { bad[it] }
        assertNull(fastest(samples))
        assertEquals(10,fastest(samples + (10 to good) + (11 to CdnSample(200,1,500))))
        assertEquals(1024*1024,CDN_LIMIT)
    }

    @Test fun completeShortTracksUseRealLengthButTruncatedRangesFail() {
        fun sample(range: String?, bytes: Int): CdnSample {
            val response = Response.Builder().request(Request.Builder().url(video).build())
                .protocol(Protocol.HTTP_1_1).code(if (range == null) 200 else 206).message("test")
                .apply { if (range != null) header("Content-Range",range) }
                .body(ByteArray(bytes).toResponseBody()).build()
            return response.use { readSample(it,CDN_LIMIT,0) { 100 } }
        }
        assertEquals(CdnSample(206,100,800000),sample("bytes 0-9999/10000",10000))
        assertEquals(CdnSample(200,100,800000),sample(null,10000))
        assertFalse(sample("bytes 0-9999/10000",9999).success)
        assertFalse(sample("bytes 0-9999/20000",10000).success)
        assertFalse(sample("bytes 1-10000/10001",10000).success)
        assertFalse(sample(null,0).success)
    }

    @Test fun preferServiceSignedVariantsAndKeepIndependentFallbacks() {
        for (provider in Mirror.entries) {
            val provided = video.replace(source,provider.host).replace("999","888")
            assertEquals(listOf(provided,video),mediaCandidates(listOf(video,provided),provider.id))
            assertEquals(listOf(audio.replace(source,provider.host),audio),mediaCandidates(listOf(audio),provider.id))
            val mp4 = video.replace(".m4s",".mp4")
            assertEquals(mp4.replace(source,provider.host),mediaCandidates(listOf(mp4),provider.id).first())
        }
        val urls = listOf(video,audio)
        for (line in listOf(CDN_AUTO,CDN_ORIGINAL,1,-66)) assertSame(urls,mediaCandidates(urls,line))
    }

    @Test fun unsupportedAndCredentialBearingUrlsNeverChangeHost() {
        for (url in listOf("http://$source$path","https://$source:443$path","https://user@$source$path",
                "https://$source.evil.test$path","https://example.org@$source$path","https://127.0.0.1$path",
                "https://api.bilibili.com$path","https://upos-hz-mirrorakam.akamaized.net$path",
                "https://x.mcdn.bilivideo.com$path",video.replace("os=upos","os=mcdn"),
                video.replace("/01/","/../"),video.replace("upgcxcode","live"),video.replace("m4s","m3u8"),
                video.substringBefore('?'),"$video#part","$video&SESSDATA=test","$video&access_key=test",
                "$video&%63ookie=x","$video&hdnts=abc","$video%zz","invalid")) {
            assertEquals(listOf(url),mediaCandidates(listOf(url),Mirror.COS.id))
        }
    }

    @Test fun incompatibleProgressiveSourceKeepsOriginalPlayerAndAudioIsIndependent() {
        val stream = Stream("https://example.org/test.mp4",80,listOf(80),12)
        assertEquals(CDN_AUTO,stream.effectiveLine(Mirror.COS.id))
        assertEquals(Mirror.COS.id,stream.copy(audio = audio).effectiveLine(Mirror.COS.id))
        assertEquals(Mirror.COS.id,stream.copy(videoBackup = listOf(video)).effectiveLine(Mirror.COS.id))
        assertEquals(CDN_ORIGINAL,stream.effectiveLine(CDN_ORIGINAL))
    }

    @Test fun failedManualOpenFallsBackOnSameTrackAndRemembersWinner() {
        val urls = mediaCandidates(listOf(video,"https://backup.example/track"),Mirror.COS_OV.id)
        val attempts = mutableListOf<Int>()
        val routes = TrackRoutes()
        repeat(2) {
            routes.open(urls.size,5000) { index ->
                attempts.add(index)
                if (index == 0) throw IOException()
                assertEquals(video,urls[index])
                AutoCloseable {}
            }.close()
        }
        assertEquals(listOf(0,1,1),attempts)
    }

    @Test fun preferenceRestoresAutoAndDoesNotLeakToEpisodesOrPersistIndices() {
        val values = mutableMapOf<String,Any>()
        val loader = javaClass.classLoader
        val editor = Proxy.newProxyInstance(loader,arrayOf(SharedPreferences.Editor::class.java)) { self,method,args ->
            if (method.name.startsWith("put")) values[args[0] as String] = args[1]
            self
        }
        fun prefs() = Proxy.newProxyInstance(loader,arrayOf(SharedPreferences::class.java)) { _,method,args ->
            if (method.name == "edit") editor else values[args[0]] ?: args[1]
        } as SharedPreferences
        assertEquals(CDN_AUTO,prefs().mediaLine(true))
        prefs().saveLine(false,CDN_ORIGINAL)
        assertEquals(CDN_ORIGINAL,prefs().mediaLine(true))
        prefs().saveLine(true,Mirror.COS_OV.id)
        assertEquals(Mirror.COS_OV.id,prefs().mediaLine(true))
        assertEquals(CDN_ORIGINAL,prefs().mediaLine(false))
        prefs().saveLine(true,CDN_AUTO)
        assertEquals(CDN_AUTO,prefs().mediaLine(true))
        prefs().saveLine(true,1)
        assertEquals(CDN_AUTO,prefs().mediaLine(true))
        assertFalse(values.values.any { it is String })
    }
}
