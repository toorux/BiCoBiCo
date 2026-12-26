package ink.tooru.bicobico.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class RankZoneTest {
    @Test fun rankingContextIsLimitedToTheThreeWebEndpoints() {
        val paths = RankZone.entries.map { it.path }.toSet()
        assertEquals(3, paths.size)
        for (path in paths) {
            assertTrue(isRankEndpoint("https://api.bilibili.com$path?day=3".toHttpUrl()))
            for (origin in listOf("http://api.bilibili.com", "https://api.bilibili.com:444", "https://example.org"))
                assertFalse(isRankEndpoint("$origin$path".toHttpUrl()))
            assertFalse(isRankEndpoint("https://api.bilibili.com$path/other".toHttpUrl()))
        }
        assertFalse(isRankEndpoint("https://api.bilibili.com/x/web-interface/popular".toHttpUrl()))
    }

    @Test fun zonesHaveDistinctRequestsAndStartAtAll() {
        assertEquals(RankZone.ALL, RankZone.entries.first())
        assertEquals(21, RankZone.entries.map { it.path to it.fields }.distinct().size)
        assertEquals(mapOf("rid" to "0", "type" to "all"), RankZone.ALL.fields)
        assertEquals("/x/web-interface/ranking/v2", RankZone.GAME.path)
        assertEquals("1008", RankZone.GAME.fields["rid"])
        assertEquals("/pgc/web/rank/list", RankZone.ANIME.path)
        assertEquals("/pgc/season/rank/web/list", RankZone.DOMESTIC.path)
        assertEquals(mapOf("season_type" to "4", "day" to "3"), RankZone.DOMESTIC.fields)
    }

    @Test fun seasonTypeComesFromZoneWhenMissingInResponse() {
        val list = JSONArray("""[{"season_id":12,"title":"剧集","new_ep":{"index_show":"更新至第 3 集"}}]""")
        val tv = RankZone.TV.cards(list).single()
        assertEquals(12L, tv.season)
        assertEquals(5, tv.seasonType)
        assertEquals("更新至第 3 集", tv.author)
        assertTrue(tv.cinema)
        assertFalse(RankZone.DOMESTIC.cards(list).single().cinema)
    }

    @Test fun videosKeepRankingOrder() {
        val list = JSONArray("""[{"bvid":"BV2"},{"bvid":"BV1"}]""")
        assertEquals(listOf("BV2","BV1"), RankZone.MUSIC.cards(list).map { it.bvid })
    }
}
