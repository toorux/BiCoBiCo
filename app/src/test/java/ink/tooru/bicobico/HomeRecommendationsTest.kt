package ink.tooru.bicobico

import ink.tooru.bicobico.data.*
import org.junit.Assert.*
import org.junit.Test

class HomeRecommendationsTest {
    @Test fun refreshResetsBothFeedProtocolsButPaginationKeepsCachedCursor() {
        assertEquals(0,homeRequestIndex(1,0))
        assertEquals(0,homeRequestIndex(1,8))
        assertEquals("0",recommendationFields(homeRequestIndex(1,8))["brush"])
        assertEquals(8,homeRequestIndex(2,8))
        assertEquals(1,homeRequestIndex(2,homeRequestIndex(1,8)+1))
    }

    private fun card(i: Int) = Clip("标题$i","作者","封面","BV$i",aid = i.toLong(),
        cid = 30L + i, duration = 100, views = 300, mid = 2, info = "简介", tag = "科技",
        danmaku = 5, recommendationTrack = "track$i", videoAspect = 16f/9,
        linkTitles = mapOf("https://example.org" to "链接"))

    @Test fun twoScreensIncludePartialRowsAndAdaptToWidth() {
        assertEquals(20,twoScreenCount(1036,510,250,220,12))
        assertEquals(25,twoScreenCount(1296,510,250,220,12))
        assertEquals(0,twoScreenCount(0,0,0,0,12))
    }

    @Test fun restartPreservesCardsAndContinuesWithoutRepeats() {
        val saved = HomeRecommendations(listOf(card(3),card(1),card(2).copy(videoAspect = null,
            recommendationTrack = null)),2)
        val restored = requireNotNull(HomeRecommendations.decode(saved.encode()))
        assertEquals(saved,restored)
        assertEquals("2",recommendationFields(restored.nextIndex)["fresh_idx"])
        assertEquals(saved.cards + card(4),mergePage(Channel.HOME,2,restored.cards,listOf(card(1),card(4))))
        assertEquals(listOf(card(4)) + saved.cards,mergePage(Channel.HOME,1,restored.cards,listOf(card(4))))
    }

    @Test fun homeRefreshPrependsNewCardsAndDeduplicatesAcrossMobileAndWeb() {
        val web = card(1).copy(cid = 0)
        val mobile = card(1)
        val previous = listOf(web,card(2))
        val incoming = listOf(card(3),mobile)
        val merged = mergePage(Channel.HOME,1,previous,incoming)
        assertEquals(listOf(card(3),mobile,card(2)),merged)
        assertEquals(merged + card(4),mergePage(Channel.HOME,2,merged,listOf(web,card(4))))
        val raw = HomeRecommendations(listOf(mobile,web,card(2)),2).encode()
        assertEquals(listOf(mobile,card(2)),HomeRecommendations.decode(raw)!!.cards)
        assertEquals(listOf(web,mobile),mergePage(Channel.SERIES,2,listOf(web),listOf(mobile)))
    }

    @Test fun missingOrCorruptSnapshotsFallBackToNetwork() {
        for (raw in listOf(null,"","{","{}","""{"next":1,"cards":[]}""",HomeRecommendations(listOf(card(1)),0).encode())) {
            assertNull(HomeRecommendations.decode(raw))
        }
        assertNotEquals(viewingPreferences(1),viewingPreferences(2))
        assertNotEquals(viewingPreferences(0),viewingPreferences(1))
    }
}
