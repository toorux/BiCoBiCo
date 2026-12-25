package ink.tooru.bicobico.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SeasonTest {
    @Test fun playlistKeepsSeasonIdentitySeparateFromEpisodes() {
        val entries = JSONObject("""{"season_id":1,"type":1,"season_title":"第一季",
            "seasons":[{"season_id":2,"season_title":"第二季","new_ep":{"index_show":"全12话"}},
                       {"season_id":2},{"season_id":3,"season_title":"OVA"},{"season_id":0}]}""").seasonEntries()
        assertEquals(listOf("第一季","第二季","OVA"),entries.map { it.title })
        assertEquals(listOf(1L,2L,3L),entries.map { it.season })
        assertEquals("全12话",entries[1].author)
        assertTrue(entries.all { it.episode == 0L && it.cid == 0L })
    }

    @Test fun trailersDoNotInterruptMainEpisodes() {
        val groups = JSONObject("""{"episodes":[{"id":1},{"id":99,"badge":"预告"},{"id":2}]}""").episodeGroups()
        assertEquals(listOf(1,2),groups.first().second.map { it.getInt("id") })
        assertEquals(99,groups.last().second.single().getInt("id"))
    }

    @Test fun separatesVersionsExtrasAndRelatedSeasons() {
        val season = parseSeason(JSONObject("""{
            "title":"片名","type":2,"season_id":10,"media_id":15,"evaluate":"简介",
            "styles":["剧情",{"name":"喜剧"}],"actors":"甲、乙","staff":"导演：甲",
            "seasons":[{"season_id":10,"season_title":"第一部"},{"season_id":11,"season_title":"OVA"}],
            "episodes":[{"id":1,"aid":12,"cid":21,"title":"普通话","cover":"//i.example/1"},
                         {"id":2,"aid":13,"cid":22,"title":"四川话"}],
            "section":[{"title":"花絮","episodes":[{"id":3,"aid":14,"cid":23,
                "title":"1","show_title":"片段1 幕后","long_title":"幕后"}]}]
        }"""),Clip("","",""))
        assertEquals(15L,season.media)
        assertEquals("https://i.example/1",season.backdrop)
        assertEquals("剧情 · 喜剧",season.metadata)
        assertEquals(11L to "OVA",season.seasons.last())
        assertEquals(listOf(12L,13L),season.groups.first().second.map { it.aid })
        val extra = season.groups.last().second.single()
        assertEquals("片段1",extra.title)
        assertEquals("幕后",extra.author)
        assertEquals(14L,extra.aid)
        assertTrue(extra.cinema)
    }

    @Test fun unreleasedSeasonStillHasDetails() {
        val season = parseSeason(JSONObject("""{"evaluate":"预告","season_id":5}"""),Clip("新番","",""))
        assertTrue(season.groups.isEmpty())
        assertEquals("新番",season.title)
        assertEquals("预告",season.summary)
        assertNull(season.rating)
    }

    @Test fun seasonStarsRoundToNearestAndKeepOriginalScore() {
        for ((score,stars) in listOf(2.0 to 1,4.0 to 2,6.0 to 3,8.1 to 4,8.9 to 4,9.0 to 5,9.7 to 5)) {
            val json = JSONObject("""{"rating":{"score":$score,"count":42}}""")
            val rating = requireNotNull(parseSeason(json,Clip("","","")).rating)
            assertEquals(stars,rating.stars)
            assertEquals(score,rating.score,0.0)
            assertEquals(42L,rating.count)
        }
        assertNull(parseSeason(JSONObject("""{"rating":{"score":0}}"""),Clip("","","")).rating)
    }

    @Test fun reviewsUseMediaIdAndOpaqueCursor() {
        val cursor = "a+b&sort=0#1"
        val url = ("https://api.bilibili.com" + reviewPath(5,false,true,cursor)).toHttpUrl()
        assertEquals("/pgc/review/short/list",url.encodedPath)
        assertEquals(cursor,url.queryParameter("cursor"))
        assertEquals("5",url.queryParameter("media_id"))
        assertEquals("666.19",url.queryParameter("web_location"))
        assertEquals("20",url.queryParameter("ps"))
        assertEquals(listOf("1"),url.queryParameterValues("sort"))
        assertFalse(reviewPath(5,true,false,null).contains("cursor"))
        val page = parseReviews(JSONObject("""{"list":[{"review_id":23,"author":{"uname":"甲"},
            "score":8,"content":"短评"}],"next":"abc"}"""))
        assertEquals("abc",page.next)
        assertEquals(4,page.rows.single().stars)
        assertEquals("甲",page.rows.single().name)
        assertNull(parseReviews(JSONObject("""{"list":[],"next":"abc"}""")).next)
    }
}
