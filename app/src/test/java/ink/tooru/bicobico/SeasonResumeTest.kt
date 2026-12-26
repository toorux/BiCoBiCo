package ink.tooru.bicobico.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SeasonResumeTest {
    private val source = Clip("系列","","",season = 12)
    private val json = JSONObject("""{
        "season_id":12,"type":1,"episodes":[
          {"id":1,"cid":101,"title":"1"},
          {"id":2,"cid":102,"title":"2"},
          {"id":3,"cid":0,"title":"3"},
          {"id":4,"cid":104,"title":"4"}],
        "section":[{"title":"OVA","episodes":[{"id":5,"cid":105,"title":"1"}]}]
    }""")
    private val season = parseSeason(json,source)
    private val local = season.episodeById(2)!!.copy(historyMs = 35000,viewedAt = 18,localHistory = true)

    @Test fun seriesCardUsesMostRecentPlayableEpisodeAndKeepsPosition() {
        assertNull(season.resumeEpisode(source,null))
        assertNull(season.episodeById(3))
        assertEquals(local,season.resumeEpisode(source.copy(episode = 1),local))
        val remote = season.episodeById(5)!!.copy(viewedAt = 19,historyMs = 10000)
        assertEquals(remote,season.resumeEpisode(source,latestEpisode(local,remote)))
        assertEquals(local,latestEpisode(local,remote.copy(viewedAt = 15)))
        assertEquals(local,latestEpisode(local,null))
        assertEquals(remote,latestEpisode(null,remote))
    }

    @Test fun manualSelectionAndEpisodeLinksKeepTheirTarget() {
        assertEquals(1L,season.resumeEpisode(source.copy(episode = 1,explicitPart = true),local)?.episode)
        assertEquals(5L,season.resumeEpisode(source.copy(season = 0,episode = 5),local)?.episode)
    }

    @Test fun finishedEpisodeAdvancesOnlyWithinItsGroup() {
        val next = season.resumeEpisode(source,local.copy(historyMs = -1))!!
        assertEquals(4L,next.episode)
        assertEquals(4L,season.resumeEpisode(source,next.copy(historyMs = -1))?.episode)
    }

    @Test fun movieResumesAndOtherPartsDoNotInheritPosition() {
        val movie = parseSeason(json.put("type",2),source)
        val watched = movie.episodeById(2)!!.copy(historyMs = 75000,localHistory = true)
        assertEquals(watched,movie.resumeEpisode(source,watched))
        val detail = seasonDetail(json,watched)
        assertEquals(75000L,detail.clip.historyMs)
        assertTrue(detail.parts.filter { it.episode != 2L }.all { it.historyMs == null && !it.localHistory })
    }
}
