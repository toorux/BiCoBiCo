package ink.tooru.bicobico

import android.content.SharedPreferences
import androidx.media3.common.C
import ink.tooru.bicobico.data.*
import ink.tooru.bicobico.player.*
import ink.tooru.bicobico.player.Packing.*
import ink.tooru.bicobico.player.Projection.*
import java.lang.reflect.Proxy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VideoLayoutsTest {
    private val unknown = LayoutHints.fromTitles("","")

    @Test fun showroomClipNeedsOneTapDespiteMissingOfficialFlag() {
        val source = JSONObject().put("bvid","BV1aW1DzZE6U").put("cid",44046090823L)
            .put("title","深圳车展-逛BYD~DeoVR 沉浸式VR视频 8K高清视频 180分频 VR眼镜视频 3D视频")
            .put("rights",JSONObject().put("is_360",0))
            .put("options",JSONObject().put("is_360",false))
            .put("dimension",JSONObject().put("width",8192).put("height",4096))
        val clip = video(source)!!
        val hints = LayoutHints.fromTitles("",clip.title)
        val suggestion = LayoutSuggestion(hints,clip.videoAspect)
        val layouts = VideoLayouts(preferences(),clip.key)
        val stage = PanoramaStage(VideoFormat.default(clip.panorama,hints.projection))
        try {
            assertFalse(stage.format.vr)
            assertFalse(stage.open())
            assertEquals(HALF,hints.recommended(clip.panorama))
            assertEquals(MONO,suggestion.packingFor(FULL))
            stage.select(layouts.resolve(HALF,suggestion),enter = true)
            assertTrue(stage.open())
            stage.show()
            assertEquals(VideoFormat(HALF,LR),stage.format)
            assertFalse(layouts.isManual(HALF))
            stage.clear()
            assertFalse(stage.open())
        } finally { stage.clear() }
    }

    @Test fun officialFlagsSupportBooleanAndNumericPlayerAndArchiveForms() {
        for (value in listOf(1,true,"1","true")) {
            val flag = JSONObject().put("is_360",value)
            for (data in listOf(flag,JSONObject().put("rights",flag),JSONObject().put("options",flag))) {
                assertTrue(data.markedPanorama())
                assertEquals(FULL,unknown.recommended(data.markedPanorama()))
            }
        }
        assertNull(unknown.recommended(false))
        assertFalse(JSONObject().put("is_360",false).put("rights",JSONObject().put("is_360",0)).markedPanorama())
        val pages = JSONArray().put(JSONObject().put("cid",11L).put("options",JSONObject().put("is_360",true)))
            .put(JSONObject().put("cid",22L))
        val json = JSONObject().put("bvid","BV1nU4y1D7TR").put("cid",11L).put("pages",pages)
        val detail = ordinaryDetail(video(json)!!,json)
        assertTrue(detail.clip.panorama)
        assertTrue(detail.parts[0].panorama)
        assertFalse(detail.parts[1].panorama)
    }

    @Test fun projectionDeterminesHowToInterpretTheSameFrame() {
        for ((raw,half,full) in listOf(Triple(.5f,TB,MONO),Triple(1f,MONO,TB),
                Triple(2f,LR,MONO),Triple(4f,MONO,LR),Triple(1.78f,LR,MONO))) {
            val suggestion = LayoutSuggestion(unknown,raw)
            assertEquals(half,suggestion.packingFor(HALF))
            assertEquals(full,suggestion.packingFor(FULL))
            assertEquals(MONO,suggestion.packingFor(FLAT))
        }
        assertEquals(MONO,LayoutSuggestion(unknown,null).packingFor(HALF))
        assertEquals(MONO,LayoutSuggestion(unknown,Float.NaN).packingFor(FULL))
    }

    @Test fun explicitTrackThenPartThenTitleTakePrecedenceOverAspect() {
        val hints = LayoutHints.fromTitles("VR180 · 上下 3D","360° 3D 左右")
        assertEquals(HALF,hints.projection)
        val suggestion = LayoutSuggestion(hints,2f)
        assertEquals(TB,suggestion.packingFor(HALF))
        assertEquals(LR,suggestion.copy(track = trackPacking(C.STEREO_MODE_LEFT_RIGHT)).packingFor(HALF))
        assertEquals(MONO,suggestion.copy(track = trackPacking(C.STEREO_MODE_MONO)).packingFor(HALF))
        assertEquals(TB,trackPacking(C.STEREO_MODE_TOP_BOTTOM))
        assertNull(trackPacking(-1))
        assertNull(trackPacking(C.STEREO_MODE_STEREO_MESH))
        assertEquals(TB,suggestion.copy(track = trackPacking(-1)).packingFor(HALF))
        assertEquals(MONO,suggestion.copy(track = LR).packingFor(FLAT))
    }

    @Test fun layoutWordsAndAngleTagsAvoidUnrelatedNumbersAndDirections() {
        for (title in listOf("VR180 左右分屏","VR180_3D_SBS","180° side-by-side","左右 3D 180度","VR180【左右】")) {
            val hint = LayoutHints.fromTitles("",title)
            assertEquals(HALF,hint.projection)
            assertEquals(LR,hint.packing)
        }
        for (title in listOf("360 VR 上下分屏","VR360_TB","360° top-bottom","3D上下 360度","VR 360 上下")) {
            val hint = LayoutHints.fromTitles("",title)
            assertEquals(FULL,hint.projection)
            assertEquals(TB,hint.packing)
        }
        assertEquals(MONO,LayoutSuggestion(LayoutHints.fromTitles("2D","VR180 SBS"),2f).packingFor(HALF))
        assertEquals(unknown,LayoutHints.fromTitles("1080P 360P 上下班","左右为难 1800 米"))
        assertNull(LayoutHints.fromTitles("VR180 + VR360","").projection)
    }

    @Test fun manualCorrectionsPersistPerViewerPartAndAngleUntilCleared() {
        val prefs = preferences()
        val key = "BV1aW1DzZE6U:44046090823"
        val suggestion = LayoutSuggestion(unknown,2f,LR)
        val layouts = VideoLayouts(prefs,key)
        layouts.choose(HALF,TB)
        layouts.choose(FULL,YOUTUBE_LR)
        layouts.choose(FLAT,HALF_TB)
        val reopened = VideoLayouts(prefs,key)
        assertEquals(TB,reopened.resolve(HALF,suggestion).packing)
        assertEquals(YOUTUBE_LR,reopened.resolve(FULL,suggestion).packing)
        assertEquals(HALF_TB,reopened.resolve(FLAT,suggestion).packing)
        assertEquals(LR,VideoLayouts(prefs,"BV1aW1DzZE6U:99").resolve(HALF,suggestion).packing)
        assertEquals(LR,VideoLayouts(preferences(),key).resolve(HALF,suggestion).packing)
        reopened.choose(HALF,YOUTUBE)
        assertEquals(TB,reopened.resolve(HALF,suggestion).packing)
        reopened.choose(HALF,null)
        assertFalse(reopened.isManual(HALF))
        val restored = VideoLayouts(prefs,key)
        assertEquals(LR,restored.resolve(HALF,suggestion).packing)
        assertEquals(YOUTUBE_LR,restored.resolve(FULL,suggestion).packing)
    }

    private fun preferences(): SharedPreferences {
        val values = mutableMapOf<String,String>()
        val loader = javaClass.classLoader
        val editor = Proxy.newProxyInstance(loader,arrayOf(SharedPreferences.Editor::class.java)) { proxy,method,args ->
            when (method.name) {
                "putString" -> values[args[0] as String] = args[1] as String
                "remove" -> values.remove(args[0] as String)
                "apply" -> return@newProxyInstance null
                else -> error(method.name)
            }
            proxy
        }
        return Proxy.newProxyInstance(loader,arrayOf(SharedPreferences::class.java)) { _,method,args ->
            when (method.name) {
                "edit" -> editor
                "getString" -> values[args[0] as String] ?: args[1]
                else -> error(method.name)
            }
        } as SharedPreferences
    }
}
