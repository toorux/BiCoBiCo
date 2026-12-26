package ink.tooru.bicobico.content

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import com.pico.spatial.ui.platform.HandController
import java.lang.reflect.Proxy
import kotlin.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class GestureWheelTest {
    @Test fun practiceCapturesThePinchBeforeTheVideoSurfaceWhileNormalPlaybackWaitsForLinks() {
        for (practice in listOf(true,false)) {
            val point = Offset(437f,745f)
            val down = PointerInputChange(PointerId(0),100L,point,true,90L,point,false,false)
            val scopeType = AwaitPointerEventScope::class.java
            val scope = Proxy.newProxyInstance(scopeType.classLoader,arrayOf(scopeType)) { _,method,args ->
                assertEquals("awaitPointerEvent",method.name)
                assertEquals(if (practice) PointerEventPass.Initial else PointerEventPass.Main,args[0])
                PointerEvent(listOf(down))
            } as AwaitPointerEventScope
            val receive: suspend AwaitPointerEventScope.() -> PointerInputChange = { awaitCanvasDown(practice) }
            var result: Result<PointerInputChange>? = null
            receive.startCoroutine(scope,Continuation(EmptyCoroutineContext) { result = it })
            assertSame(down,requireNotNull(result).getOrThrow())
        }
    }

    @Test fun guideFollowsTheLockedActionAndWaitsForAdjustmentAndRelease() {
        for (action in WheelAction.entries) {
            val guide = WheelGuide()
            assertEquals(GuideStep.HOLD,guide.step)
            guide.opened(true)
            assertTrue(guide.above)
            assertEquals(GuideStep.DIRECTION,guide.step)
            guide.locked(action)
            assertEquals(GuideStep.ADJUST,guide.step)
            val axis = when (action) {
                WheelAction.BRIGHTNESS, WheelAction.VOLUME -> "上下"
                WheelAction.SPEED, WheelAction.SEEK -> "左右"
            }
            assertTrue(guide.hint(false).contains(axis))
            assertTrue(guide.hint(false).contains(action.label))
            guide.adjusted()
            assertEquals(GuideStep.RELEASE,guide.step)
            guide.released(true)
            assertEquals(GuideStep.PRACTICE,guide.step)
            assertFalse(guide.above)
            assertNull(guide.action)
            guide.opened(false)
            guide.released(false)
            assertEquals(GuideStep.PRACTICE,guide.step)
        }
    }

    @Test fun incompleteOrCancelledPracticeDoesNotCountAndLiveShowsOnlyAvailableDirections() {
        val guide = WheelGuide()
        guide.opened(false)
        assertTrue(guide.hint(true).contains("向左选亮度"))
        assertTrue(guide.hint(true).contains("向右选音量"))
        guide.released(true)
        assertEquals(GuideStep.HOLD,guide.step)
        guide.opened(false)
        guide.locked(WheelAction.VOLUME)
        guide.released(true)
        assertEquals(GuideStep.HOLD,guide.step)
        guide.opened(false)
        guide.locked(WheelAction.VOLUME)
        guide.adjusted()
        guide.released(false)
        assertEquals(GuideStep.HOLD,guide.step)
    }

    @Test fun speedStripKeepsTheDisplayedWheelCenterEvenNearTopAndBottom() {
        for (press in listOf(8f,235f,591f)) {
            val wheelCenter = wheelOverlayStart(press,600,200,200) + 100
            val stripCenter = wheelOverlayStart(press,600,200,52) + 26
            assertEquals(wheelCenter,stripCenter)
        }
        assertEquals(235-136,wheelOverlayStart(235f,800,200,272))
        assertEquals(0,wheelOverlayStart(10f,800,200,272))
        assertEquals(800-272,wheelOverlayStart(790f,800,200,272))
    }

    @Test fun onlyPhysicalControllersUseHaptics() {
        assertFalse(usesWheelHaptics(HandController.Unknown))
        assertTrue(usesWheelHaptics(HandController.Left))
        assertTrue(usesWheelHaptics(HandController.Right))
    }

    private fun press(live: Boolean = false) = WheelPress(10f,54f,live)

    @Test fun earlySwipeCancelsEvenAfterReturningToCenter() {
        val p = press()
        p.move(Offset(0f,11f))
        p.move(Offset.Zero)
        p.hold()
        p.move(Offset(100f,0f))
        assertTrue(p.cancelled)
        assertFalse(p.open)
        assertNull(p.action)
    }

    @Test fun lockAtConfiguredRadiusAndStartAdjustmentFromZero() {
        for (distance in WheelDistance.entries) {
            val r = distance.dp.toFloat()
            val p = WheelPress(10f,r,false)
            p.move(Offset(2f,2f))
            p.hold()
            assertTrue(p.open)
            p.move(Offset(r-1,0f))
            assertNull(p.action)
            assertEquals(Offset.Zero,p.move(Offset(r,0f)))
            assertEquals(Offset(0f,-110f),p.move(Offset(0f,-120f)))
            assertEquals(WheelAction.VOLUME,p.action)
        }
    }

    @Test fun directionStaysLockedAcrossTheSecondAxis() {
        for ((delta,action) in listOf(Offset(-65f,3f) to WheelAction.BRIGHTNESS,
            Offset(0f,65f) to WheelAction.SEEK,Offset(8f,-75f) to WheelAction.SPEED)) {
            val p = press()
            p.hold()
            p.move(delta)
            p.move(Offset(200f,0f))
            assertEquals(action,p.action)
        }
    }

    @Test fun liveRejectsSpeedAndSeekButStillAllowsLevels() {
        val p = press(true)
        p.hold()
        p.move(Offset(0f,-100f))
        p.move(Offset(0f,100f))
        assertNull(p.action)
        p.move(Offset(-60f,0f))
        assertEquals(WheelAction.BRIGHTNESS,p.action)
    }

    @Test fun speedStartsAtDoubleWithTwoLeftStops() {
        val original = 1.5f
        assertEquals(listOf(.5f,original,original,2f,2f,3f,2f),
            listOf(-84f,-83f,-32f,-31f,31f,32f,0f).map { speedStop(it).speed ?: original })
    }

    @Test fun centerAndSecondStageFilterDriftAtDeviceDensity() {
        val cues = mutableListOf<WheelCue>()
        val p = WheelPress(24f,72f,false,2f) { cues.add(it) }
        p.hold()
        p.hold()
        assertEquals(Offset.Zero,p.move(Offset(22f,-5f)))
        assertNull(p.action)
        assertEquals(Offset.Zero,p.move(Offset(0f,72f)))
        assertEquals(Offset.Zero,p.move(Offset(-19f,100f)))
        assertEquals(Offset(10f,0f),p.move(Offset(30f,130f)))
        assertEquals(Offset(10f,0f),p.move(Offset(28f,150f)))
        assertEquals(Offset.Zero,p.move(Offset(1f,100f)))
        assertEquals(listOf(WheelCue.OPEN,WheelCue.LOCK),cues)
    }

    @Test fun speedFeedbackOnlyWhenCrossingABandIncludingReturnToDouble() {
        val cues = mutableListOf<WheelCue>()
        val p = WheelPress(12f,54f,false) { cues.add(it) }
        p.hold()
        p.move(Offset(0f,-60f))
        val stops = listOf(0,-32,-31,-33,-84,-82,-85,-76,-24,32,30,24).map { p.selectSpeed(it.toFloat()) }
        assertEquals(listOf("2×","原速","原速","原速","0.5×","0.5×","0.5×","原速","2×","3×","3×","2×"),
            stops.map { it.label })
        assertEquals(listOf(WheelCue.OPEN,WheelCue.LOCK) + List(6) { WheelCue.STEP },cues)
    }
}
