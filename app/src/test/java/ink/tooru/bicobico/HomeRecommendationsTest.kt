package ink.tooru.bicobico

import ink.tooru.bicobico.data.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class HomeRecommendationsTest {
    @Test fun retainedBoundaryUsesVideoIdAndReplacementPaginatesFromTheNewList() {
        val previous = listOf(card(1),card(2))
        val repeated = card(1).copy(cid = 0)
        val incoming = listOf(card(3),repeated,card(3))
        assertEquals(RefreshedHome(listOf(card(3),repeated,card(2)),1),refreshHomeCards(previous,incoming,true))
        assertEquals(0,refreshHomeCards(previous,listOf(repeated),true).boundary)
        assertEquals(0,refreshHomeCards(emptyList(),incoming,true).boundary)
        val replacement = refreshHomeCards(previous,incoming,false)
        assertEquals(RefreshedHome(listOf(card(3),repeated),0),replacement)
        assertEquals(replacement.cards + card(4),mergePage(Channel.HOME,2,replacement.cards,listOf(card(1),card(4))))
    }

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

    @Test fun manualRefreshLoadsExactlyTwoPagesTogetherAndMergesInPageOrder() = runBlocking {
        val requests = mutableListOf<Pair<Int,Boolean>>()
        val secondReady = CompletableDeferred<Unit>()
        val result = withTimeout(3000L) {
            fillHomeRefresh(listOf(card(1)),setOf(card(2).key),setOf(card(5).key)) { index,more ->
                requests.add(index to more)
                when (index) {
                    0 -> {
                        secondReady.await()
                        HomeRecommendations((1..4).map(::card),1,true)
                    }
                    1 -> {
                        secondReady.complete(Unit)
                        HomeRecommendations(listOf(card(4).copy(cid = 0),card(5),card(6)),2)
                    }
                    else -> error("Unexpected third page")
                }
            }
        }
        assertEquals(listOf(0 to false,1 to true),requests.sortedBy { it.first })
        assertEquals(listOf(3,4,6,1,2,5).map(::card),result.cards)
        assertEquals(2,homeRequestIndex(2,result.nextIndex))
        assertTrue(result.fromWeb)
    }

    @Test fun unusableSecondPageKeepsFirstAndItsPaginationIndex() = runBlocking {
        val first = HomeRecommendations(listOf(card(1)),1)
        for (failure in listOf("network","service","empty","stale")) {
            val result = fillHomeRefresh(emptyList(),emptySet(),emptySet()) { index,_ ->
                if (index == 0) first else when (failure) {
                    "network" -> throw IOException()
                    "service" -> throw ServiceError("busy",429)
                    "empty" -> HomeRecommendations(emptyList(),2)
                    else -> HomeRecommendations(listOf(card(2)),1)
                }
            }
            assertEquals(failure,first,result)
        }
    }

    @Test fun firstPageFailureCancelsPendingSecondPage() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val failure = ServiceError("busy",429)
        try {
            withTimeout(3000L) {
                fillHomeRefresh(emptyList(),emptySet(),emptySet()) { index,_ ->
                    if (index == 0) {
                        started.await()
                        throw failure
                    }
                    started.complete(Unit)
                    try { awaitCancellation() } finally { stopped.complete(Unit) }
                }
            }
            fail("Expected the refresh failure")
        } catch (e: ServiceError) {
            assertSame(failure,e)
        }
        assertTrue(stopped.isCompleted)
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
