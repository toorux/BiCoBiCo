package ink.tooru.bicobico.data

import android.content.SharedPreferences
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy

internal fun viewingTestPreferences(): SharedPreferences {
    val values = mutableMapOf<String,Any?>()
    val loader = ViewingHistoryTest::class.java.classLoader
    val editor = Proxy.newProxyInstance(loader,arrayOf(SharedPreferences.Editor::class.java)) { self,method,args ->
        when (method.name) {
            "putLong","putString" -> { values[args!![0] as String] = args[1]; self }
            "remove" -> { values.remove(args!![0]); self }
            "apply" -> null
            else -> error(method.name)
        }
    }
    return Proxy.newProxyInstance(loader,arrayOf(SharedPreferences::class.java)) { _,method,args ->
        when (method.name) {
            "getLong","getString" -> values[args!![0]] ?: args[1]
            "contains" -> args!![0] in values
            "edit" -> editor
            else -> error(method.name)
        }
    } as SharedPreferences
}

class ViewingHistoryTest {
    @Test fun anonymousPlaybackNeverWritesEvenWhenForcedOrRebuilt() {
        val unexpected: (Long) -> Unit = { fail("Anonymous checkpoint escaped") }
        repeat(2) {
            val clock = ProgressClock(anonymous = true)
            clock.update(true,false,2000,2000,false,unexpected,unexpected)
            clock.update(true,false,78000,8000,true,unexpected,unexpected)
            clock.update(false,false,79000,9000,true,unexpected,unexpected)
            clock.update(false,true,80000,10000,true,unexpected,unexpected)
        }
        val writes = mutableListOf<Long>()
        ProgressClock().update(true,false,2000,2000,false,{ writes.add(it) },{ writes.add(it) })
        assertEquals(listOf(2000L,2L),writes)
    }

    @Test fun feedRequiresActualPlayTimeAcrossPauseAndSeek() {
        val time = FeedWatchTime()
        val clock = ProgressClock()
        val saved = mutableListOf<Long>()
        val sent = mutableListOf<Long>()
        fun checkpoint(now: Long, playing: Boolean, position: Long) {
            clock.update(playing,false,position,now,!playing,{ saved.add(it) },{ sent.add(it) },
                enabled = time.allows(5,playing,now))
        }
        checkpoint(0,true,62000)
        checkpoint(2000,false,99000)
        checkpoint(30000,true,99000)
        checkpoint(32999,true,101999)
        assertTrue(saved.isEmpty() && sent.isEmpty())
        checkpoint(33000,false,102000)
        assertEquals(listOf(102000L),saved)
        assertEquals(listOf(102L),sent)
    }

    @Test fun feedSuppressionCoversEndAndCloseForBothHistoryDestinations() {
        for (minimum in listOf(-1,5)) {
            val time = FeedWatchTime()
            val clock = ProgressClock()
            val failWrite: (Long) -> Unit = { fail("Unexpected history write") }
            clock.update(true,false,1000,0,false,failWrite,failWrite,time.allows(minimum,true,0))
            val end = if (minimum < 0) 60000L else 4999L
            clock.update(false,true,end,end,true,failWrite,failWrite,time.allows(minimum,false,end))
        }
        assertTrue(FeedWatchTime().allows(0,true,0))
    }

    private val video = Clip("测试","作者","","BVabc",aid=12,cid=34,duration=130,
        historyMs=61500,viewedAt=100)
    private fun cloud(clip: Clip) = Entry(clip.title,clip.author,clip.cover,clip)
    private fun merged(remote: List<Clip>,local: List<Clip>) =
        mergeViewingHistory(remote.map(::cloud),local).map { requireNotNull(it.clip) }

    @Test fun serverDeletionUsesSeasonKidNotEpisodeOrUploadId() {
        val ep = archive(JSONObject("""{"kid":88,"history":{"business":"pgc","oid":12,"epid":7,"cid":34}}"""))!!
        assertEquals("pgc_88",ep.historyKid)
        assertEquals(12L,ep.clip!!.aid)
        val local = ep.clip.copy(season=0,viewedAt=101,historyMs=42000)
        val merged = mergeViewingHistory(listOf(ep),listOf(local)).single()
        assertEquals("pgc_88",merged.historyKid)
        assertTrue(merged.clip!!.localHistory)
        val room = archive(JSONObject("""{"kid":19,"history":{"business":"live","oid":19}}"""))!!
        assertEquals("live_19",room.historyKid)
        assertFalse(room.clip!!.sameHistoryRecord(video.copy(aid=19)))
        assertNull(archive(JSONObject("""{"history":{"business":"archive","oid":12,"bvid":"BVabc"}}"""))!!.historyKid)
        assertNull(archive(JSONObject("""{"kid":12,"history":{"business":"archive_1,live","bvid":"BVabc"}}"""))!!.historyKid)
    }

    @Test fun cloudDeletionRemovesAllPartsAndResetsHeadButKeepsOtherRecords() {
        val prefs = viewingTestPreferences()
        val part = video.copy(cid=42)
        val other = video.copy(bvid="BVother",aid=13)
        listOf(other,part,video).forEach(prefs::recordViewing)
        prefs.removeViewing(video,localOnly=false)
        assertEquals(listOf(other.key),prefs.localViewingHistory().map { it.key })
        for (key in listOf(video.key,part.key,"viewedAt:" + part.key,video.progressGroup,"historyHead"))
            assertFalse(key,prefs.contains(key))
        assertEquals(other.cid,prefs.getLong(other.progressGroup,0))
        prefs.recordViewing(video)
        assertEquals(video.key,prefs.localViewingHistory().first().key)
    }

    @Test fun localDeletionOnlyClearsSelectedPartAndCloudDeletionMatchesWholeSeason() {
        val prefs = viewingTestPreferences()
        val a = video.copy(episode=7,season=88)
        val b = video.copy(episode=8,season=88,cid=65)
        val c = video.copy(episode=9,season=99,cid=66)
        listOf(c,a,b).forEach(prefs::recordViewing)
        prefs.removeViewing(a,localOnly=true)
        assertEquals(listOf(b.key,c.key),prefs.localViewingHistory().map { it.key })
        assertEquals(b.cid,prefs.getLong(b.progressGroup,0))
        prefs.recordViewing(a)
        prefs.removeViewing(b,localOnly=false)
        assertEquals(listOf(c.key),prefs.localViewingHistory().map { it.key })
        assertFalse(prefs.contains(a.progressGroup))
        assertTrue(prefs.contains(c.progressGroup))
    }

    @Test fun datedRecordsSurviveRestartAndCloudCanLag() {
        val ep = video.copy(episode=7,season=88,seasonType=4,historyMs = -1)
        assertEquals(listOf(video,ep),readRecent(recentJson(listOf(video,ep))))
        val result = merged(emptyList(),listOf(video))
        assertTrue(result.single().explicitPart)
        assertTrue(result.single().localHistory)
        assertEquals(61L,result.single().reportSeconds)
        assertEquals(-1L,ep.reportSeconds)
    }

    @Test fun cloudPaginationAndLocalRewindsUseLatestViewNotLargestPosition() {
        val part = video.copy(cid=45,viewedAt=104,historyMs=2000)
        val another = video.copy(bvid="BVdef",viewedAt=103)
        val stale = video.copy(viewedAt=80,historyMs=91000)
        val rows = merged(listOf(video,another,stale),listOf(part,video))
        assertEquals(listOf(45L,34L),rows.map { it.cid })
        assertEquals(2000L,rows.first().historyMs)
        assertEquals(another,rows.last())
        val newer = video.copy(viewedAt=105)
        assertEquals(newer,merged(listOf(newer),listOf(part)).single())
    }

    @Test fun matchesWholeSecondBackendProgressAndCompletedViews() {
        val row = archive(JSONObject("""{"title":"云端","view_at":100,"progress":61,
            "history":{"bvid":"BVabc","cid":34,"oid":12,"business":"archive"}}"""))!!.clip!!
        assertEquals(100L,row.viewedAt)
        assertEquals(row,merged(listOf(row),listOf(video)).single())
        assertFalse(merged(listOf(row.copy(historyMs=-1000)),listOf(video.copy(historyMs=-1))).single().localHistory)
    }

    @Test fun sameProgressWithDifferentViewTimesKeepsCloudCardAndLatestOrder() {
        val remote = video.copy(title="云端",viewedAt=80,historyMs=61000)
        val local = video.copy(localHistory=true)
        val another = video.copy(bvid="BVother",viewedAt=95)
        val row = merged(listOf(another,remote),listOf(local,video.copy(cid=35,viewedAt=90))).first()
        assertEquals(remote.copy(viewedAt=100),row)
        assertFalse(row.localHistory)
        assertFalse(merged(listOf(remote.copy(historyMs=-1000)),listOf(local.copy(historyMs=-1))).single().localHistory)
        assertTrue(merged(listOf(remote),listOf(local.copy(historyMs=3000))).single().localHistory)
        assertTrue(merged(listOf(remote),listOf(local.copy(cid=35))).single().localHistory)
    }

    @Test fun partialHistoryDefersUnseenPagesWithoutHidingRecentLocalProgress() {
        val local = (0L until 50).map { video.copy(bvid="BV$it",viewedAt=1000-10*it,localHistory=true) }
        val remote = local.map { cloud(it.copy(viewedAt=it.viewedAt-1,historyMs=61000,localHistory=false)) }
        assertTrue(mergeViewingHistory(emptyList(),local,hasMore=true).isEmpty())
        val newItem = video.copy(viewedAt=1010)
        val tie = video.copy(bvid="BVtie",viewedAt=809)
        val first = mergeViewingHistory(remote.take(20),listOf(newItem,tie)+local,hasMore=true)
        assertEquals(21,first.size)
        assertTrue(first.first().clip!!.localHistory)
        assertTrue(first.drop(1).none { it.clip!!.localHistory })
        val all = mergeViewingHistory(remote,local+tie,hasMore=false)
        assertEquals(51,all.size)
        assertEquals(tie.bvid,all.single { it.clip!!.localHistory }.clip!!.bvid)
        assertEquals(50,mergeViewingHistory(emptyList(),local).size)
    }

    @Test fun undatedLegacyItemsAreVisibleWithoutReplacingNewerCloudEntries() {
        val legacy = readRecent("""[{"title":"旧记录","bvid":"BVabc","cid":34}]""").single()
        assertEquals(video,merged(listOf(video),listOf(legacy)).single())
        val row = merged(emptyList(),listOf(legacy)).single()
        assertEquals(legacy.title,row.title)
        assertNull(row.historyMs)
    }

    @Test fun differentEpisodesAndLiveRoomsKeepSeparateHistoryEntries() {
        val episodes = listOf(video.copy(episode=1),video.copy(episode=2))
        val room = video.copy(room=42)
        val rows = merged(listOf(room.copy(viewedAt=99)),episodes + room)
        assertEquals(3,rows.size)
        assertEquals(room.room,rows.single { it.live }.room)
        assertEquals(setOf(1L,2L),rows.filterNot { it.live }.map { it.episode }.toSet())
    }

    @Test fun closingAPausedVideoDoesNotMakeItsOldPositionNewer() {
        val clock = ProgressClock()
        val local = mutableListOf<Long>()
        clock.update(true,false,1234,1000,false,{ local.add(it) },{})
        clock.update(false,false,3100,3000,true,{ local.add(it) },{})
        clock.update(false,false,3100,90000,true,{ local.add(it) },{})
        assertEquals(listOf(1234L,3100L),local)
    }

    @Test fun shortGlanceDoesNotSendZeroAndCompletionStillReports() {
        val sent = mutableListOf<Long>()
        val clock = ProgressClock()
        clock.update(true,false,300,300,false,{},{ sent.add(it) })
        clock.update(false,false,400,400,true,{},{ sent.add(it) })
        assertTrue(sent.isEmpty())
        clock.update(false,true,800,800,true,{},{ sent.add(it) })
        assertEquals(listOf(-1L),sent)
    }

    @Test fun shortPlaybackReportsFreshPositionsAndFailuresKeepLocalProgress() {
        val sent = mutableListOf<Long>()
        val clock = ProgressClock()
        for (i in 0L..3L) clock.update(true,false,i*1000,i*1000,false,{},{ sent.add(it) })
        assertEquals(listOf(1L),sent)
        clock.update(false,false,3100,3100,true,{},{ sent.add(it) })
        assertEquals(listOf(1L,3L),sent)
        assertTrue(progressFailure(IOException()).contains("本机"))
        assertEquals("拒绝",progressFailure(ServiceError("拒绝")))
        assertTrue(progressFailure(SignedOut()).contains("登录"))
        assertTrue(formBody(mapOf("progress" to "3")).isOneShot())
    }
}
