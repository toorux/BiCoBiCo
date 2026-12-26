package ink.tooru.bicobico.content

import ink.tooru.bicobico.data.Clip
import ink.tooru.bicobico.data.seasonDetail
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VideoListsTest {
    @Test fun longFirstTagKeepsTheSpaceLeftByTheButton() {
        assertEquals(listOf(244),collapsedTagWidths(listOf(310,40),328,4,80))
        assertEquals(listOf(244),collapsedTagWidths(listOf(500),328,4,80))
        assertEquals(listOf(200),collapsedTagWidths(listOf(200,150),328,4,80))
        assertEquals(listOf(270,54),collapsedTagWidths(listOf(270,54),328,4,80))
        assertEquals(listOf(100,140),collapsedTagWidths(listOf(100,140,100),328,4,80))
    }

    @Test fun seasonAndExtrasStaySeparateFromPlaybackOrder() {
        val json = JSONObject("""{
            "title":"系列","season_id":1,"type":1,
            "seasons":[{"season_id":1,"season_title":"第一部"},{"season_id":2,"season_title":"第二部"},
                {"season_id":3,"season_title":"OVA"}],
            "episodes":[{"id":1,"cid":11,"title":"1"},{"id":2,"cid":12,"title":"2","long_title":"下篇"}],
            "section":[{"title":"OVA","episodes":[{"id":5,"cid":15,"title":"1"}]},
                       {"title":"未上线","episodes":[{"id":6,"cid":0}]}]}""")
        val source = Clip("","","",season = 1)
        val detail = seasonDetail(json,source)
        assertEquals(listOf("第一部","第二部","OVA"),detail.seasons.map { it.title })
        assertEquals(listOf("正片","OVA"),detail.episodeGroups.map { it.first })
        assertEquals(listOf(1L,2L),detail.parts.map { it.episode })
        assertEquals("第2集",episodeLabel(detail.parts.last(),2))
        val special = seasonDetail(json,source.copy(episode = 5))
        assertEquals(5L,special.parts.single().episode)
        assertEquals(5L,special.clip.episode)
        assertEquals("P20",episodeLabel(source.copy(season = 0),20))
    }

    @Test fun longSeriesJumpRangesKeepThePartialLastPage() {
        val parts = List(1203) { Clip("","","") }
        assertTrue(episodeRanges(parts.take(50),false).isEmpty())
        val ranges = episodeRanges(parts,false)
        assertEquals(25,ranges.size)
        assertEquals(1201..1203,ranges.last().numbers)
        assertEquals(parts.indices.toList(),ranges.flatMap { it.indices.toList() })
        assertEquals(ranges.reversed(),episodeRanges(parts,true))
    }

    @Test fun jumpUsesEpisodeNumberAfterInsertedSpecials() {
        val parts = (1..1284).map { Clip("系列 · 第${it}话","","",episode = it.toLong()) }.toMutableList()
        repeat(3) { parts.add(200,Clip("系列 · 特别篇","","",episode = 2000L+it)) }
        val last = episodeRanges(parts,false).last()
        assertEquals(1251..1284,last.numbers)
        assertEquals(1253..1286,last.indices)
        assertEquals(last,episodeRanges(parts,true).first())
        assertEquals("第1251话",episodeLabel(parts[last.indices.first],1254))
    }
}
