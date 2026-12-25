package ink.tooru.bicobico.content

import ink.tooru.bicobico.data.LIVE_FOLLOWED
import ink.tooru.bicobico.data.LIVE_HOME
import org.junit.Assert.*
import org.junit.Test

class CategoryTabsTest {
    @Test fun underlineUsesSixtyPercentOfTextWidthCenteredOnLabel() {
        val plain = requireNotNull(categoryUnderline(tabLeft = 100f, tabWidth = 80f, contentWidth = 50f, textWidth = 50f))
        assertEquals(140f, plain.centerX, 0.01f)
        assertEquals(30f, plain.width, 0.01f)
        assertEquals(0.60f, CATEGORY_UNDERLINE_RATIO, 0.001f)
    }

    @Test fun dropdownUnderlineCentersUnderTextInsteadOfArrow() {
        // Tab spans [200, 300] (center 250). Content row is 72px (50px text + 4px gap + 18px arrow),
        // centered at [214, 286], so the text spans [214, 264] with center 239 and underline width 30.
        val dropdown = requireNotNull(categoryUnderline(tabLeft = 200f, tabWidth = 100f, contentWidth = 72f, textWidth = 50f))
        assertEquals(239f, dropdown.centerX, 0.01f)
        assertEquals(30f, dropdown.width, 0.01f)
    }

    @Test fun underlineIgnoresUnmeasuredTabs() {
        assertNull(categoryUnderline(tabLeft = 0f, tabWidth = 0f, contentWidth = 40f, textWidth = 40f))
        assertNull(categoryUnderline(tabLeft = 10f, tabWidth = 60f, contentWidth = 20f, textWidth = 0f))
    }

    @Test fun liveIndicatorTracksOverflowDropdownOnlyWhenOutsidePrimaryTabs() {
        val primary = listOf(LIVE_HOME, LIVE_FOLLOWED, "网游", "手游", "单机游戏", "娱乐")
        assertEquals(LIVE_HOME, liveTabIndicatorKey(primary, LIVE_HOME, hasOverflow = true))
        assertEquals("手游", liveTabIndicatorKey(primary, "手游", hasOverflow = true))
        assertEquals(LIVE_OVERFLOW_TAB_KEY, liveTabIndicatorKey(primary, "电台", hasOverflow = true))
        assertEquals("电台", liveTabIndicatorKey(primary, "电台", hasOverflow = false))
    }
}
