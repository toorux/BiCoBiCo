package ink.tooru.bicobico.player

import android.content.SharedPreferences
import ink.tooru.bicobico.data.Stream
import java.io.IOException
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class ManualCdnTest {
    private val source = "upos-sz-mirrorali.bilivideo.com"
    private val path = "/upgcxcode/01/02/123/123-1-80.m4s?deadline=999&sign=A%2Fb%3D&os=upos&x=1&x=2"
    private val video = "https://$source$path"
    private val audio = video.replace("80.m4s","30280.m4s")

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
