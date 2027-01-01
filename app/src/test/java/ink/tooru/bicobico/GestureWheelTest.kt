package ink.tooru.bicobico.content

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.input.pointer.*
import com.pico.spatial.ui.input.pointer.InteractionModality
import com.pico.spatial.ui.platform.HandController
import java.lang.reflect.Proxy
import kotlin.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class GestureWheelTest {
    @Test fun teachingCardTracksThePanelAndFlipsAtWindowEdges() {
        val area = IntSize(900,500)
        val card = IntSize(320,110)
        fun place(rect: Rect, side: Boolean) = guideCardPosition(area,rect,card,12,side)
        assertEquals(IntOffset(562,195),place(Rect(350f,150f,550f,350f),true))
        assertEquals(IntOffset(368,0),place(Rect(700f,0f,900f,100f),true))
        assertEquals(IntOffset(290,288),place(Rect(314f,224f,586f,276f),false))
        assertEquals(IntOffset(290,278),place(Rect(314f,400f,586f,490f),false))
        assertEquals(IntOffset(0,412),guideCardPosition(IntSize(320,640),
            Rect(60f,200f,260f,400f),card,12,true))
    }

    @Test fun teachingArrowsFollowAvailableChoicesThenSwitchToTheAdjustmentAxis() {
        fun angles(action: WheelAction?, live: Boolean = false) =
            guideDirections(action,live).map { it.angle }.toSet()
        val horizontal = setOf(0f,180f)
        val vertical = setOf(90f,270f)
        assertEquals(horizontal + vertical,angles(null))
        assertEquals(horizontal,angles(null,live = true))
        assertEquals(vertical,angles(WheelAction.BRIGHTNESS))
        assertEquals(vertical,angles(WheelAction.VOLUME,live = true))
        assertEquals(horizontal,angles(WheelAction.SEEK))
        assertEquals(horizontal,angles(WheelAction.SPEED))
    }

    @Test fun teachingUsesTheEntryDeviceAndCanSwitchDuringPractice() {
        val input = GuideInput()
        input.observe(InteractionModality.Controller)
        val guide = WheelGuide(input)
        input.observe(InteractionModality.Unknown)
        input.observe(InteractionModality.Pointer)
        assertTrue(guide.hint(false).contains("扳机"))
        guide.opened()
        guide.locked(WheelAction.VOLUME)
        guide.adjusted()
        assertTrue(guide.hint(false).contains("松开扳机"))
        guide.released(false)
        for (hand in listOf(InteractionModality.GazeHand,InteractionModality.HeadHand,InteractionModality.Hand)) {
            input.observe(hand)
            assertTrue(guide.hint(false).contains("捏住"))
            input.observe(InteractionModality.Controller)
            assertTrue(guide.hint(false).contains("扳机"))
        }
        assertEquals(GuideStep.HOLD,guide.step)
    }

    @Test fun handPinchesAndFingerFallbackGetTheGuardButControllersAndMouseDoNot() {
        assertTrue(isHandPinch(InteractionModality.GazeHand,PointerType.Touch))
        assertTrue(isHandPinch(InteractionModality.HeadHand,PointerType.Unknown))
        assertTrue(isHandPinch(InteractionModality.Hand,PointerType.Touch))
        assertTrue(isHandPinch(InteractionModality.Unknown,PointerType.Touch))
        assertFalse(isHandPinch(InteractionModality.Controller,PointerType.Touch))
        assertFalse(isHandPinch(InteractionModality.Unknown,PointerType.Mouse))
        assertFalse(isHandPinch(InteractionModality.Pointer,PointerType.Mouse))
    }

    @Test fun ordinaryUpDuringMotionCannotCommitEvenAfterALongDrag() {
        val seek = PinchSeek(5f)
        assertFalse(seek.canCommit(500))
        seek.moved(10f,500)
        seek.moved(60f,1400)
        seek.moved(110f,1800)
        assertFalse(seek.canCommit(1857))
        assertFalse(seek.canCommit(1999))
        assertTrue(seek.canCommit(2000))
        seek.moved(80f,2030)
        assertFalse(seek.canCommit(2040))
    }

    @Test fun stationaryPinchToleratesJitterButSlowCumulativeMotionRestartsTheWait() {
        val seek = PinchSeek(5f)
        seek.moved(40f,400)
        seek.moved(43f,510)
        seek.moved(38f,580)
        assertTrue(seek.canCommit(600))
        seek.moved(44f,690)
        seek.moved(46f,740)
        assertFalse(seek.canCommit(800))
        assertTrue(seek.canCommit(940))
    }

    @Test fun everyNewPinchMustSettleAgainEvenIfItOnlyConfirmsThePreview() {
        val seek = PinchSeek(5f)
        seek.moved(100f,400)
        seek.resume(2000)
        assertFalse(seek.canCommit(2100))
        assertTrue(seek.canCommit(2200))
        seek.resume(3000)
        seek.moved(-70f,3140)
        assertFalse(seek.canCommit(3250))
        assertTrue(seek.canCommit(3340))
    }

    @Test fun cancelledPinchMustNotCommitTheSeekPreview() {
        val point = Offset(380f,200f)
        // Compose converts ACTION_CANCEL to an already-consumed up, also typed Release.
        fun end(cancelled: Boolean) = PointerInputChange(PointerId(7),720L,point,false,700L,point,true,cancelled)
        assertFalse(canvasReleased(PointerEventType.Release,end(true)))
        assertFalse(canvasReleased(PointerEventType.Exit,end(false)))
        assertFalse(canvasReleased(PointerEventType.Move,end(false)))
        assertTrue(canvasReleased(PointerEventType.Release,end(false)))
    }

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
            guide.opened()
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
            assertNull(guide.panelBounds)
            assertNull(guide.action)
            guide.opened()
            guide.released(false)
            assertEquals(GuideStep.PRACTICE,guide.step)
        }
    }

    @Test fun incompleteOrCancelledPracticeDoesNotCountAndLiveShowsOnlyAvailableDirections() {
        val guide = WheelGuide()
        guide.opened()
        assertTrue(guide.hint(true).contains("向左选亮度"))
        assertTrue(guide.hint(true).contains("向右选音量"))
        guide.released(true)
        assertEquals(GuideStep.HOLD,guide.step)
        guide.opened()
        guide.locked(WheelAction.VOLUME)
        guide.released(true)
        assertEquals(GuideStep.HOLD,guide.step)
        guide.opened()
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

    @Test fun glassPanelsFitTheMinimumWindowEvenWithNarrowPortraitFootage() {
        for (width in listOf(144,202,320,960)) {
            val margin = (320-width).coerceAtLeast(0)/2
            for (panel in listOf(levelMeterWidth.value.toInt(),200,272,296)) {
                for (press in listOf(0f,width/2f,width.toFloat())) {
                    val x = margin + wheelOverlayStart(press,width,200,panel)
                    assertTrue(x >= 0 && x+panel <= width+2*margin)
                    if (panel > width) assertEquals(160,x+panel/2)
                }
            }
        }
    }

    @Test fun metersUseThePlayersFullRange() {
        fun volume(value: Float) = GesturePanel.Level(WheelAction.VOLUME,value).fraction
        fun brightness(value: Float) = GesturePanel.Level(WheelAction.BRIGHTNESS,value).fraction
        assertEquals(0f,volume(0f),.001f)
        assertEquals(.5f,volume(1f),.001f)
        assertEquals(1f,volume(2f),.001f)
        assertEquals(0f,brightness(.12f),.001f)
        assertEquals(.5f,brightness(.56f),.001f)
        assertEquals(1f,brightness(1f),.001f)
    }

    @Test fun wheelSeekCanPreviewTheWholeVideoFromAnOffCenterLock() {
        val wheel = WheelPress(24f,144f,false,2f)
        wheel.hold()
        wheel.move(Offset(40f,150f))
        val duration = 7_200_000L
        val start = 2_700_000L
        fun at(x: Int): Long {
            wheel.move(Offset(x-360f,150f))
            return wheel.seekPosition(start,duration,360f,1600)
        }
        assertEquals(start,at(400))
        assertEquals(start,at(420))
        assertTrue(at(430) in start+1..start+2000)
        assertTrue(at(1000) > start+180_000L)
        assertTrue(at(200) < start-180_000L)
        assertEquals(0L,at(0))
        val positions = (0..1600 step 10).map(::at)
        assertTrue(positions.zipWithNext().all { (a,b) -> a <= b })
        assertEquals(duration,positions.last())
        assertTrue(duration - positions[159] in 1..5000L)
        assertEquals(duration,at(1900))
        assertEquals(positions[100],at(1000))
        assertEquals(start,at(400))
        assertEquals(0L,at(-100))
    }

    @Test fun wheelSeekKeepsFineControlForShortClipsAndDoesNotMoveDuringVerticalDrift() {
        val wheel = press()
        wheel.hold()
        wheel.move(Offset(0f,60f))
        fun at(x: Float,y: Float): Long {
            wheel.move(Offset(x,y))
            return wheel.seekPosition(30000L,60000L,400f,800)
        }
        assertEquals(30000L,at(9f,300f))
        val fine = at(20f,80f)
        assertTrue(fine in 30750L..30751L)
        assertEquals(fine,at(20f,270f))
        assertEquals(60000L,at(400f,270f))
        assertEquals(30000L,at(0f,60f))
        assertEquals(0L,at(-400f,270f))
    }

    @Test fun seekMeterUsesTheWheelTargetAndTheOriginalPressTime() {
        val wheel = press()
        wheel.hold()
        wheel.move(Offset(0f,60f))
        fun shift(start: Long, dx: Float): String {
            wheel.move(Offset(dx,60f))
            val target = wheel.seekPosition(start,600000L,500f,1000)
            return GesturePanel.Seek(start,target,600000L).shiftLabel
        }
        assertEquals("进度",shift(10000,0f))
        assertEquals("+08:00",shift(120000,500f))
        assertEquals("−00:10",shift(10000,-500f))
        assertEquals("+00:04",shift(596000,500f))
    }

    @Test fun onlyPhysicalControllersUseHaptics() {
        assertFalse(usesWheelHaptics(HandController.Unknown))
        assertTrue(usesWheelHaptics(HandController.Left))
        assertTrue(usesWheelHaptics(HandController.Right))
    }

    private fun press(live: Boolean = false) = WheelPress(10f,54f,live)

    @Test fun resumingAfterAnInterruptedSeekKeepsThePreviewAndDoesNotReopenTheWheel() {
        val cues = mutableListOf<WheelCue>()
        val wheel = WheelPress(10f,54f,false) { cues.add(it) }
        wheel.hold()
        wheel.move(Offset(23f,80f))
        wheel.move(Offset(244f,90f))
        val preview = wheel.seekPosition(100000,7200000,400f,1000)
        assertTrue(preview > 100000)
        wheel.resumeSeek()
        assertEquals(preview,wheel.seekPosition(preview,7200000,690f,1000))
        assertEquals(Offset.Zero,wheel.move(Offset(-8f,45f)))
        wheel.move(Offset(-45f,45f))
        assertTrue(wheel.seekPosition(preview,7200000,690f,1000) < preview)
        wheel.move(Offset(310f,30f))
        assertEquals(7200000L,wheel.seekPosition(preview,7200000,690f,1000))
        assertEquals(listOf(WheelCue.OPEN,WheelCue.LOCK),cues)
    }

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
