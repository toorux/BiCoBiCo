package ink.tooru.bicobico

import ink.tooru.bicobico.player.*
import ink.tooru.bicobico.data.video
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import kotlin.math.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VideoFormatTest {
    private val halfLr = VideoFormat(Projection.HALF,Packing.LR)

    @Test fun conversionPreservesSourcePixelsInBothEyesWithinTheFrameBudget() {
        fun size(w: Int, h: Int, fps: Float) = stereoOutputSize(w,h,fps,16f/9)
        assertEquals(PanoramaSize(3840,1080),size(1920,1080,60f))
        assertEquals(PanoramaSize(2560,720),size(1280,720,30f))
        assertEquals(PanoramaSize(2160,1920),size(1080,1920,30f))
        assertEquals(PanoramaSize(7680,2160),size(3840,2160,24f))
        assertEquals(PanoramaSize(6400,1800),size(3840,2160,29.97f))
        assertEquals(PanoramaSize(5120,1440),size(3840,2160,40f))
        assertEquals(PanoramaSize(3840,1080),size(3840,2160,59.94f))
        assertEquals(PanoramaSize(3600,3200),size(2160,3840,30f))
        assertEquals(PanoramaSize(3840,1080),size(0,0,-1f))
        assertEquals(PanoramaSize(6400,1600),size(8192,4096,-1f))
        assertEquals(PanoramaSize(4800,2400),size(4096,4096,30f))
    }

    @Test fun occlusionMaskIncludesTheWholeProjectionAndFoldInEitherEye() {
        for (w in listOf(256,320,448,576,672,896)) for (step in -200..200) {
            val shift = step/10000f
            val radius = occlusionRadius(w,shift)
            assertTrue(radius >= ceil(.5f*abs(shift)*w)+1)
            assertTrue(radius >= ceil(.72f*abs(shift)*w)+1)
            assertTrue(2*radius+1 <= 29)
        }
    }

    @Test fun sphereRotationKeepsTheSameRayAtEveryPosture() {
        val ray = Vector3(.36f,.48f,-.8f)
        for (posture in ViewingPosture.entries) for (heading in listOf(-135f,0f,30f,90f)) {
            val view = ViewAngle(heading = heading).orient(posture)
            val world = view.panoramaRotation().rotateVector(ray)
            // Recover the original video ray from the rotated mesh.
            val yaw = heading*PI/180
            val pitch = view.elevation*PI/180
            val x = world.x*cos(yaw) + world.z*sin(yaw)
            val z = world.x*sin(yaw) - world.z*cos(yaw)
            assertEquals(ray.x.toDouble(),x,1e-5)
            assertEquals(ray.y.toDouble(),world.y*cos(pitch)-z*sin(pitch),1e-5)
            assertEquals(-ray.z.toDouble(),world.y*sin(pitch)+z*cos(pitch),1e-5)
        }
    }

    @Test fun panoramaUsesTheDecodedSizeIndependentlyOfTheWindowPreview() {
        for (frame in listOf(PanoramaSize(8192,4096),PanoramaSize(4096,8192),PanoramaSize(7680,3840),
                PanoramaSize(3840,1920),PanoramaSize(1920,960))) {
            assertEquals(frame,frame.bounded())
        }
        assertEquals(PanoramaSize(8192,4096),PanoramaSize(16384,8192).bounded())
        assertEquals(PanoramaSize(8192,2048),PanoramaSize(16384,4096).bounded())
        val square = PanoramaSize(8192,8192).bounded()
        assertEquals(square.width,square.height)
        assertTrue(square.width * square.height <= 8192*4096)
        assertEquals(PanoramaSize(4096,1024),vrPreviewSize(halfLr,4096))
        assertEquals(PanoramaSize(1620,810),vrPreviewSize(VideoFormat(Projection.FULL),0))
    }

    @Test fun panoramaKeepsItsOwnerAndPackingWhileTheStreamIsLoading() {
        class Player : PanoramaPlayer {
            override val angle = ViewAngle(heading = 30f)
            override val panorama: PanoramaBuffer? = null
            val formats = mutableListOf<VideoFormat?>()
            override fun setPanorama(next: VideoFormat?) { formats.add(next) }
        }
        val full = VideoFormat(Projection.FULL)
        val stage = PanoramaStage(full)
        val other = PanoramaStage(halfLr)
        val previous = Player()
        val next = Player()
        try {
            stage.select(full,enter = true)
            assertTrue(stage.open())
            stage.show()
            stage.bind(previous)
            stage.select(halfLr)
            stage.bind(null)
            assertEquals(listOf(full,halfLr,null),previous.formats)
            assertSame(stage,PanoramaStage.owner)
            assertTrue(stage.visible)
            other.select(halfLr,enter = true)
            assertFalse(other.open())
            assertFalse(other.enterRequested)
            other.clear()
            stage.select(VideoFormat())
            assertEquals(halfLr,stage.format)
            stage.bind(next)
            stage.bind(next)
            assertEquals(listOf(halfLr),next.formats)
            val replacement = Player()
            stage.bind(replacement)
            assertEquals(listOf(halfLr,null),next.formats)
            assertEquals(listOf(halfLr),replacement.formats)
            stage.clear()
            assertEquals(listOf(halfLr,null),replacement.formats)
            assertFalse(stage.visible)
            assertNull(PanoramaStage.owner)
            other.select(halfLr,enter = true)
            assertTrue(other.open())
            stage.clear()
            assertSame(other,PanoramaStage.owner)
        } finally {
            stage.clear()
            other.clear()
        }
    }

    @Test fun panoramaBackReachesOnlyTheCurrentPlayerEvenWhileLoading() {
        val stage = PanoramaStage(halfLr)
        var closed = 0
        try {
            stage.select(halfLr,enter = true)
            assertTrue(stage.open { closed++ })
            stage.show()
            stage.requestPlayerClose()
            assertEquals(1,closed)
            stage.clear()
            stage.requestPlayerClose()
            assertEquals(1,closed)
        } finally {
            stage.clear()
        }
    }

    @Test fun explicitProjectionTapIsConsumedOnceAndCanReopenTheSameFormat() {
        val auto = VideoFormat.default(true)
        val stage = PanoramaStage(auto)
        try {
            assertFalse(stage.open())
            stage.select(halfLr,enter = true)
            assertTrue(stage.enterRequested)
            assertTrue(stage.open())
            stage.show()
            val fullTb = VideoFormat(Projection.FULL,Packing.TB)
            stage.select(fullTb)
            assertTrue(stage.visible)
            assertFalse(stage.enterRequested)
            stage.clear()
            assertEquals(fullTb,stage.format)
            assertFalse(stage.open())
            stage.select(fullTb.copy(packing = Packing.MONO))
            assertFalse(stage.open())
            stage.select(auto)
            assertFalse(stage.open())
            stage.select(auto,enter = true)
            assertTrue(stage.open())
            stage.clear() // The system declined the request before showing the stage.
            assertFalse(stage.open())
            stage.select(halfLr,enter = true)
            stage.select(VideoFormat())
            assertFalse(stage.open())
            stage.select(halfLr,enter = true)
            stage.clear()
            assertFalse(stage.open())
        } finally {
            stage.clear()
        }
    }

    @Test fun layoutSwitchesStayOnTheSameVideoOutput() {
        val view = ViewAngle()
        for (projection in Projection.entries) {
            for (packing in VideoFormat(projection).layouts) {
                val format = VideoFormat(projection,packing)
                val expected = if (format.vr) VideoOutput.PROJECTION else VideoOutput.DIRECT
                assertEquals(expected,format.output(false,view))
                if (format.vr || format.split) {
                    assertEquals(VideoOutput.PROJECTION,format.output(false,view.copy(effect = false)))
                    assertEquals(VideoOutput.PROJECTION,format.output(true,view.copy(separation = .01f)))
                }
                val dimension = when (packing) {
                    Packing.MONO, Packing.YOUTUBE -> VideoDimensionMode.MONO
                    Packing.TB, Packing.HALF_TB -> VideoDimensionMode.TOP_AND_DOWN
                    else -> VideoDimensionMode.SIDE_BY_SIDE
                }
                assertEquals(dimension,format.sourceDimension)
            }
        }
        assertEquals(VideoOutput.DEPTH,VideoFormat().output(true,view))
    }

    @Test fun officialPanoramaFlagAllowsAnExplicit180TitleToOverrideTheDefaultAngle() {
        val json = JSONObject().put("bvid","BV1Nh4y1u7ye").put("title","VR180 3D")
        assertFalse(video(json)!!.panorama)
        json.put("rights",JSONObject().put("is_360",1))
        val clip = video(json)!!
        assertTrue(clip.panorama)
        assertEquals(Projection.FULL,VideoFormat.default(clip.panorama).projection)
        val hints = LayoutHints.fromTitles("",clip.title)
        assertEquals(Projection.HALF,VideoFormat.default(clip.panorama,hints.projection).projection)
        assertEquals(Projection.HALF,hints.recommended(clip.panorama))
    }

    @Test fun projectionsRestrictPackingAndCorrectFlatAspect() {
        assertEquals(4,VideoFormat().layouts.size)
        assertEquals(3,VideoFormat(Projection.HALF).layouts.size)
        assertEquals(5,VideoFormat(Projection.FULL).layouts.size)
        for (p in Projection.entries) for (packing in VideoFormat(p).layouts) {
            for (next in Projection.entries) {
                val mode = VideoFormat(p,packing).project(next)
                assertTrue(mode.packing in mode.layouts)
            }
        }
        assertEquals(1.5f,VideoFormat(packing = Packing.LR).aspect(3f))
        assertEquals(3f,VideoFormat(packing = Packing.HALF_LR).aspect(3f))
        assertFalse(VideoFormat(Projection.FULL,Packing.YOUTUBE).split)
    }

    @Test fun postureAndWindowPanningAreIndependent() {
        val original = ViewAngle(heading = 30f, zoom = 1.4f, separation = .02f)
        for (pose in ViewingPosture.entries) {
            val oriented = original.orient(pose)
            assertEquals(original.copy(elevation = pose.elevation), oriented)
            val preview = oriented.drag(Projection.FULL,.5f,.3f)
            assertEquals(30f,preview.heading)
            assertEquals(pose.elevation,preview.elevation)
        }
        assertEquals(listOf(0f,45f,90f,-90f),ViewingPosture.entries.map { it.elevation })
    }

    @Test fun dragWrapsOnlyOnFullSphere() {
        val view = ViewAngle()
        assertEquals(-40f,view.drag(Projection.FULL,4f,0f).yaw)
        assertEquals(-90f,view.drag(Projection.HALF,4f,0f).yaw)
        assertEquals(89f,view.drag(Projection.FULL,0f,2f).pitch)
    }
}
