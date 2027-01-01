package ink.tooru.bicobico.content

import org.junit.Assert.*
import org.junit.Test
import ink.tooru.bicobico.data.Bullet

class VideoTimeTest {
    @Test fun movingTimeLinkUsesThePressPositionAndPrefersExactHits() {
        val point = androidx.compose.ui.geometry.Offset(80f,30f)
        val label = androidx.compose.ui.geometry.Rect(40f,20f,82f,42f)
        assertEquals(0f,bulletHitDistance(label,point,6f),0f)
        assertEquals(9f,bulletHitDistance(label.translate(-5f,0f),point,6f),0f)
        assertTrue(bulletHitDistance(label.translate(-20f,0f),point,6f).isInfinite())
        assertTrue(bulletHitDistance(label.translate(0f,18f),point,6f).isInfinite())
    }

    @Test fun spatialPlanesAreStableAcrossSegmentsAndIncludeLocallyPostedBullets() {
        assertEquals(listOf(12,36,60),bulletDepthsDp)
        val keys = listOf(0L,1L,2L,3L,4L,5L)
        assertEquals(listOf(0,1,2,0,1,2),keys.map { bulletPlane(it,true) })
        assertEquals(keys.map { bulletPlane(it,true) },keys.map { bulletPlane((5L shl 32) + it,true) })
        assertEquals(setOf(0,1,2),(-3L..-1L).map { bulletPlane(it,true) }.toSet())
        assertTrue(keys.all { bulletPlane(it,false) == 0 })
        assertTrue(keys.all { bulletPlane(it,false,linked = true) == 0 })
        assertTrue(keys.all { bulletDepthsDp[bulletPlane(it,true,linked = true)] == bulletDepthsDp.max() })
    }

    private fun scheduler(lanes: Int = 6, travel: Int = 7500) =
        BulletScheduler(1000f,20f,lanes,travel) { 200f }

    @Test fun updateMembershipOnlyOnEntryOrFullExit() {
        val data = listOf(100L,100L,110L,500L).mapIndexed { i,t -> Bullet(t,"test",i.toLong()) }
        val schedule = scheduler(travel = 50)
        val first = schedule.advance(data,100)
        assertEquals(2,first.size)
        assertSame(first,schedule.advance(data,109))
        assertEquals(3,schedule.advance(data,110).size)
        assertEquals(1,schedule.advance(data,150).size)
        assertTrue(schedule.advance(data,160).isEmpty())
    }

    @Test fun densePlaybackDoesNotQueueBehindTheFirstTwoHundredRows() {
        val data = List(800) { Bullet(it * 25L,"same",it.toLong()) }
        val schedule = scheduler()
        val seen = mutableSetOf<Long>()
        for (now in 0L..16000L step 16) {
            for (flight in schedule.advance(data,now)) {
                if (!seen.add(flight.bullet.rowKey)) continue
                assertTrue(now - flight.bullet.ms in 0L..15L)
                assertEquals(1000f,flight.x(now,1000f,200f,7500),0f)
            }
        }
        assertTrue(seen.any { it in 201L..299L })
        assertTrue(seen.any { it >= 600L })
    }

    @Test fun largeBurstCannotBlockTheNextEntryOrReplayAfterAnArchiveUpdate() {
        val schedule = scheduler()
        val data = List(400) { Bullet(0,"burst",it.toLong()) } + Bullet(5000,"next",400)
        val initial = schedule.advance(data,0)
        assertEquals(6,initial.size)
        assertSame(initial,schedule.advance(data.toList(),300))
        val next = schedule.advance(data,5000).last()
        assertEquals("next",next.bullet.text)
        assertEquals(1000f,next.x(5000,1000f,200f,7500),0f)
        assertEquals(listOf(next),schedule.advance(data,7500))
    }

    @Test fun latePreviousSegmentCannotStealAnOccupiedLaneOrResetItsClock() {
        val schedule = scheduler()
        val current = Bullet(360050,"same",2L shl 32)
        val earlier = Bullet(359950,"same",1L shl 32)
        val running = schedule.advance(listOf(current),360100).single()
        val merged = listOf(earlier,current)
        val after = schedule.advance(merged,360400)
        assertEquals(2,after.size)
        assertSame(running,after.first())
        assertNotEquals(running.lane,after.last().lane)
        assertEquals(1000f,after.last().x(360400,1000f,200f,7500),0f)
        assertEquals(listOf(earlier),schedule.advance(merged,367600).map { it.bullet })
        assertTrue(schedule.advance(merged,367900).isEmpty())
    }

    @Test fun openingOrSeekingSkipsStaleRowsButKeepsRecentAndFutureRows() {
        val data = listOf(Bullet(10000,"stale",1),Bullet(11900,"fresh",2),Bullet(12200,"later",3))
        val schedule = scheduler()
        val fresh = schedule.advance(data,12000).single()
        assertEquals("fresh",fresh.bullet.text)
        assertEquals(11900L,fresh.bullet.ms)
        assertEquals(1000f,fresh.x(12000,1000f,200f,7500),0f)
        assertEquals(2,schedule.advance(data,12200).size)
        assertEquals("stale",scheduler().advance(data,10000).single().bullet.text)
    }

    @Test fun rejectedRowsAreNotRetriedAndLiveHistoryEvictionDoesNotRemoveFlyingText() {
        val schedule = scheduler(lanes = 1)
        val leader = Bullet(0,"first",1)
        val blocked = Bullet(1300,"blocked",2)
        val running = schedule.advance(listOf(leader),0).single()
        assertSame(running,schedule.advance(listOf(leader,blocked),1300).single())
        val future = Bullet(1600,"next",3)
        assertSame(running,schedule.advance(listOf(blocked,future),1500).single())
        assertEquals(listOf(leader,future),schedule.advance(listOf(blocked,future),1600).map { it.bullet })
    }

    @Test fun longerBulletCannotCatchUpAndDisappearMidFlight() {
        // 1s behind a short message, the long one fits at entry but catches up by 3s.
        fun lane(start: Long, leader: Float, next: Float, lanes: Int = 1): Int {
            val data = listOf(Bullet(0,"first",0),Bullet(start,"next",2))
            val schedule = BulletScheduler(1000f,20f,lanes,7500) { if (it.ms == 0L) leader else next }
            schedule.advance(data,0)
            return schedule.advance(data,start).getOrNull(1)?.lane ?: -1
        }
        assertEquals(-1,lane(1000,80f,600f))
        assertEquals(-1,lane(1000,600f,80f))
        assertEquals(0,lane(3000,80f,600f))
        assertEquals(0,lane(1000,80f,80f))
        assertEquals(1,lane(1000,80f,600f,lanes = 2))
    }

    @Test fun pollingJitterDoesNotJumpOrReverseScrolling() {
        val timer = BulletClock(0,0)
        var last = 0L
        for (t in 16L..960L step 16L) {
            val sample = when {
                t >= 720 -> 720L
                t >= 480 -> 510L
                t >= 240 -> 210L
                else -> 0L
            }
            val now = timer.advance(t,sample,1f)
            assertTrue(now - last in 14L..18L)
            last = now
        }
    }

    @Test fun lateProgressSamplesDoNotFreezeMovingBullets() {
        for (speed in listOf(1f,2f)) {
            val clock = BulletClock(0,0)
            var previous = 0L
            for (frame in 10L..1440L step 10L) {
                val poll = frame / 240 * 240
                // A stale position at every other poll, followed by a fresh one.
                val sample = if (poll % 480L == 0L) poll else poll - 160L
                val now = clock.advance(frame,(sample * speed).toLong(),speed)
                assertTrue("frame=$frame speed=$speed step=${now-previous}",
                    now - previous in (8 * speed).toLong()..(12 * speed).toLong())
                previous = now
            }
        }
    }

    @Test fun clockTracksSpeedAndStopsWhenSamplesStall() {
        val timer = BulletClock(5000,100)
        assertEquals(5960L,timer.advance(580,5000,2f))
        assertEquals(6200L,timer.advance(800,5000,2f))
        assertEquals(6200L,timer.advance(1400,5000,2f))
        assertEquals(6200L,timer.advance(1416,5100,2f))
    }
    @Test fun clockCatchesUpToARefreshWithoutAVisiblePause() {
        val timer = BulletClock(0,0)
        var previous = 0L
        for (t in 16L..240L step 16L) {
            val sample = if (t >= 96L) 120L else 0L
            val now = timer.advance(t,sample,1f)
            assertTrue(now >= previous)
            if (t >= 112L) assertTrue(now - previous >= 12L)
            previous = now
        }
    }
    @Test fun frameLoopSleepsInGapsAndRestartsOnSeek() {
        val batch = listOf(100L,100L,110L,500L).map { Bullet(it,"弹幕") }
        assertEquals(-1,firstVisibleBullet(emptyList(),100,50))
        assertEquals(-1,firstVisibleBullet(batch,99,50))
        assertEquals(0,firstVisibleBullet(batch,100,50))
        assertEquals(2,firstVisibleBullet(batch,150,50))
        assertEquals(-1,firstVisibleBullet(batch,160,50))
        assertEquals(3,firstVisibleBullet(batch,500,50))
        assertEquals(-1,firstVisibleBullet(batch,550,50))
        assertEquals(0,firstVisibleBullet(batch,120,50))
    }

    @Test fun rollingBulletsOnlyLinkCompleteVisibleTimes() {
        val prefix = "字".repeat(OVERLAY_LENGTH - 5)
        assertTrue(overlayTimes(prefix + "00:01:02",90000).isEmpty())
        assertTrue(overlayTimes(prefix + "00:012",90000).isEmpty())
        assertEquals(1000L,overlayTimes(prefix + "00：01",1000).single().millis)
        assertEquals(listOf(20000L,45000L),overlayTimes("回看00：20，00:00:45 结束 00:61 01:30",60000).map { it.millis })
        assertTrue(overlayTimes("直播 00:00",0).isEmpty())
    }
    @Test fun keepsOriginalLabelsAndPositions() {
        val text = "开头：00:00，精彩00：30！01:02：03 和 01：02：03，回看00:30。"
        val times = videoTimes(text,3723000)
        assertEquals(listOf("00:00","00：30","01:02：03","01：02：03","00:30"), times.map { text.substring(it.range) })
        assertEquals(listOf(0L,30000L,3723000L,3723000L,30000L),times.map { it.millis })
    }

    @Test fun rejectsBadFieldsWithoutExtractingShorterFragments() {
        for (text in listOf("0:01","01:1","1：02：03","001:23","12:345","12:60","60:00",
            "01:60:25","01:01:60","09:00:00:03","12：34：5","00::24","01:02.03",
            "12.34:55","a12:00","12:30b","12:34：：56","12:3:45")) {
            assertTrue(text,videoTimes(text,Long.MAX_VALUE).isEmpty())
        }
    }

    @Test fun boundsAreInclusiveAndRequireKnownDuration() {
        assertTrue(videoTimes("00:00",0).isEmpty())
        assertTrue(videoTimes("00:00",-1).isEmpty())
        assertTrue(videoTimes("01:00",59999).isEmpty())
        assertEquals(60000L,videoTimes("01:00",60000).single().millis)
        assertEquals(listOf(1000L,59000L),videoTimes("00:01 01:00 00：59",59999).map { it.millis })
    }
}
