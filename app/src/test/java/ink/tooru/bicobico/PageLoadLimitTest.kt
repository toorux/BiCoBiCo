package ink.tooru.bicobico.content

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.*
import org.junit.Test

class PageLoadLimitTest {
    @Test fun repeatedFooterVisibilityStopsAfterThreeLoads() {
        val limit = PageLoadLimit()
        assertEquals(3, (1..48).count { limit.tryAutoLoad() })
        assertTrue(limit.exhausted)
        limit.reset()
        assertEquals(3, (1..48).count { limit.tryAutoLoad() })
    }

    @Test fun onlyConsumedUserScrollTowardMoreItemsRestartsLoading() {
        val limit = PageLoadLimit()
        repeat(3) { assertTrue(limit.tryAutoLoad()) }
        val forward = Offset(0f, -20f)
        limit.onPostScroll(forward, Offset.Zero, NestedScrollSource.SideEffect)
        limit.onPostScroll(Offset.Zero, forward, NestedScrollSource.UserInput)
        limit.onPostScroll(Offset(20f, 0f), Offset.Zero, NestedScrollSource.UserInput)
        limit.onPostScroll(Offset(0f, 20f), Offset.Zero, NestedScrollSource.UserInput)
        assertFalse(limit.tryAutoLoad())
        assertEquals(Offset.Zero, limit.onPostScroll(forward, Offset.Zero, NestedScrollSource.UserInput))
        assertEquals(3, (1..48).count { limit.tryAutoLoad() })
    }
}
