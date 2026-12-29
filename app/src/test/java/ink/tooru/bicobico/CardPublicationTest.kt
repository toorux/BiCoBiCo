package ink.tooru.bicobico.data

import ink.tooru.bicobico.content.cardPublication
import ink.tooru.bicobico.domain.model.SearchKind
import java.time.ZoneId
import java.time.ZonedDateTime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CardPublicationTest {
    private val zone = ZoneId.of("Asia/Hong_Kong")
    private val now = ZonedDateTime.of(2026,12,29,10,0,0,0,zone).toEpochSecond()

    @Test fun relativeLabelsChangeAtTheNextWholeUnit() {
        fun check(age: Long, label: String, remaining: Long) {
            val result = requireNotNull(cardPublication(now-age,now,zone))
            assertEquals(label,result.label)
            assertEquals(now+remaining,result.nextChange)
        }
        check(0,"刚刚",60)
        check(59,"刚刚",1)
        check(60,"1分钟前",60)
        check(3599,"59分钟前",1)
        check(3600,"1小时前",3600)
        check(86399,"23小时前",1)
        check(86400,"1天前",86400)
        check(7*86400L-1,"6天前",1)
    }

    @Test fun olderDatesUseTheDeviceYearAndRecentDatesStayRelativeAcrossNewYear() {
        val january = ZonedDateTime.of(2027,1,1,0,0,0,0,zone).toEpochSecond()
        val published = now-7*86400
        val sameYear = requireNotNull(cardPublication(published,now,zone))
        assertEquals("12-22",sameYear.label)
        assertEquals(january,sameYear.nextChange)
        val previousYear = requireNotNull(cardPublication(published,january,zone))
        assertEquals("2026-12-22",previousYear.label)
        assertNull(previousYear.nextChange)
        assertEquals("1小时前",cardPublication(january-3600,january,zone)?.label)
    }

    @Test fun missingOrInvalidPublicationDoesNotUseViewingOrFavoriteTime() {
        listOf(-1L,0L,now+1,Long.MAX_VALUE).forEach { assertNull(cardPublication(it,now,zone)) }
        val history = JSONObject("""{"history":{"bvid":"BV1"},"view_at":123,"fav_time":456}""")
        assertEquals(0L,archive(history)?.clip?.published)
        assertEquals(0L,readRecent("""[{"bvid":"BV1","view_at":123}]""").single().published)
    }

    @Test fun feedSearchAndLibraryKeepPublicationThroughBothCaches() {
        val item = """{"title":"标题","bvid":"BV123","pubdate":$now}"""
        val clip = recommendationCards(JSONObject("""{"item":[$item]}"""),false).single()
        assertEquals(now,clip.published)
        assertEquals(now,mobileRecommendationCards(JSONObject("""{"items":[$item]}"""),false).single().published)
        assertEquals(now,searchResults(JSONObject("""{"result":[$item]}"""),SearchKind.VIDEO,1).entries.single().clip?.published)
        assertEquals(now,archive(JSONObject("""{"bvid":"BV123","pubtime":$now,"fav_time":456}"""))?.clip?.published)
        assertEquals(now,readRecent(recentJson(listOf(clip))).single().published)
        val snapshot = HomeRecommendations(listOf(clip),2).encode()
        assertEquals(now,HomeRecommendations.decode(snapshot)?.cards?.single()?.published)
    }
}
