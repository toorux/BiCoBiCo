package ink.tooru.bicobico

import ink.tooru.bicobico.content.PlayerAction.*
import ink.tooru.bicobico.content.ShortcutGrid
import ink.tooru.bicobico.content.ShortcutMode
import ink.tooru.bicobico.content.ShortcutOrder
import org.junit.Assert.*
import org.junit.Test

class PlayerShortcutsTest {
    private val video = ShortcutMode(live = false,panorama = false)
    private val empty = ShortcutOrder(emptyList(),emptyList())
    private val modes = listOf(video,ShortcutMode(true,false),ShortcutMode(false,true),ShortcutMode(true,true))

    @Test fun defaultLayoutDropsPairsTogetherAndKeepsSingleVideoSkips() {
        fun at(width: Int, nav: Boolean = true) = video.layout(width,video.defaults,true,nav,false)
        assertEquals(listOf(HOME,QUALITY,STEREO),at(360).left)
        assertEquals(listOf(SPEED,DANMAKU,SETTINGS),at(360).right)
        assertEquals(listOf(HOME,VOLUME,QUALITY,STEREO),at(480).left)
        assertEquals(listOf(SPEED,DANMAKU,SETTINGS),at(480).right)
        assertEquals(listOf(HOME,VOLUME,QUALITY,STEREO,PREVIOUS),at(544).left)
        assertEquals(listOf(NEXT,SPEED,DANMAKU,SETTINGS),at(544).right)
        assertEquals(listOf(HOME,VOLUME,QUALITY,STEREO,PREVIOUS,BACK),at(920).left)
        assertEquals(video.defaults.right + SETTINGS,at(920).right)
        assertEquals(listOf(HOME,VOLUME,QUALITY,STEREO,BACK),at(544,false).left)
        assertEquals(listOf(FORWARD,SPEED,DANMAKU,SETTINGS),at(544,false).right)
        assertEquals(4,modes.map { it.key }.distinct().size)
    }

    @Test fun userCanMoveOrClearAllEditableShortcuts() {
        for (mode in modes) {
            assertEquals(mode.defaults,mode.decode(null))
            assertEquals(mode.defaults,mode.decode(mode.defaults.encode()))
            assertEquals(empty,mode.decode(empty.encode()))
            for (action in mode.actions) {
                val left = empty.move(action,true,0)
                val right = left.move(action,false,0)
                assertEquals(ShortcutOrder(listOf(action),emptyList()),mode.decode(left.encode()))
                assertEquals(ShortcutOrder(emptyList(),listOf(action)),mode.decode(right.encode()))
                assertEquals(empty,right.remove(action))
                assertTrue(action in mode.layout(360,left,true,true,false).left)
                assertTrue(action in mode.layout(360,right,true,true,false).right)
                assertTrue(action in mode.layout(360,empty,true,true,false).overflow)
            }
        }
    }

    @Test fun reorderingSurvivesOverflowAndTransientMissingActions() {
        val order = video.decode("SUBTITLES,PREVIOUS,FORMAT,VOLUME,HOME|STEREO,FOCUS,QUALITY,BACK")
            .move(VOLUME,true,0).move(FOCUS,false,3)
        assertEquals(listOf(VOLUME,SUBTITLES,PREVIOUS,FORMAT,HOME),order.left)
        assertEquals(listOf(QUALITY,BACK,FOCUS),order.right)
        val narrow = video.layout(320,order,false,false,false)
        assertEquals(listOf(VOLUME,SUBTITLES,STEREO),narrow.left)
        assertEquals(listOf(QUALITY,BACK,SETTINGS),narrow.right)
        assertTrue(FOCUS in narrow.overflow)
        assertFalse(PREVIOUS in narrow.overflow || HOME in narrow.overflow)
        val wide = video.layout(1200,video.decode(order.encode()),true,true,false)
        assertEquals(order.left + STEREO,wide.left)
        assertEquals(order.right + SETTINGS,wide.right)
    }

    @Test fun oldPlacementsCannotMoveOrDuplicateFixedButtons() {
        for (mode in modes.filterNot { it.panorama }) {
            val order = mode.decode("SETTINGS,QUALITY,VOLUME|STEREO,SETTINGS,DANMAKU")
            assertEquals("QUALITY,VOLUME|DANMAKU",order.encode())
            val custom = mode.layout(640,order,true,true,false)
            assertEquals(listOf(QUALITY,STEREO,VOLUME),custom.left)
            assertEquals(listOf(DANMAKU,SETTINGS),custom.right)
            val cleared = mode.layout(320,empty,true,true,true)
            assertEquals(listOf(STEREO),cleared.left)
            assertEquals(listOf(FOCUS,SETTINGS,MORE),cleared.right)
            assertFalse(STEREO in mode.actions || SETTINGS in mode.actions)
        }
    }

    @Test fun oldAndCorruptPreferencesCannotDuplicateActionsOrAddInvalidOnes() {
        assertEquals(video.defaults,video.decode("invalid"))
        assertEquals(ShortcutOrder(listOf(QUALITY),listOf(SPEED)),
            video.decode("QUALITY,QUALITY,FUTURE,RECONNECT|QUALITY,SPEED,EXIT,MORE,PACKING"))
        assertEquals(empty,ShortcutMode(true,false).decode("SPEED,PREVIOUS,SUBTITLES|NEXT,BACK,FORWARD"))
    }

    @Test fun editingOneSideDoesNotChangeTheOtherSide() {
        val before = video.layout(360,video.defaults,true,true,false)
        val left = video.layout(360,video.defaults.move(FORMAT,true,0),true,true,false)
        val right = video.layout(360,video.defaults.move(SUBTITLES,false,0),true,true,false)
        assertEquals(before.right,left.right)
        assertEquals(before.left,right.left)
        assertEquals(FORMAT,left.left.first())
        assertEquals(SUBTITLES,right.right.first())
    }

    @Test fun overflowRowsSplitTheRightPanelOnlyWhenNeeded() {
        for (count in 0..video.actions.size) {
            val grid = ShortcutGrid(video.actions.take(count))
            assertEquals(video.actions.take(count),grid.rows.flatten())
            assertEquals(when (count) { 0 -> 0; in 1..7 -> 56; else -> 104 },grid.height)
            assertTrue(grid.rows.all { it.size in 1..7 })
            if (grid.rows.size == 2) assertTrue(grid.rows.first().size - grid.rows.last().size in 0..1)
        }
        val full = video.layout(920,video.defaults,true,true,false)
        val compact = video.layout(320,video.defaults,true,true,false)
        assertEquals(56,full.sidePanelHeight)
        assertEquals(104,compact.sidePanelHeight)
        assertEquals(292,full.commentHeight(360,false))
        assertEquals(244,compact.commentHeight(360,false))
        assertEquals(360,compact.commentHeight(360,true))
        val fits = video.decode("HOME,VOLUME,QUALITY,FORMAT,BACK|FORWARD,SPEED,DANMAKU,SUBTITLES,FOCUS")
        val noExtras = video.layout(920,fits,true,false,false)
        assertEquals(0,noExtras.sidePanelHeight)
        assertEquals(360,noExtras.commentHeight(360,false))
    }

    @Test fun focusKeepsSidePanelActionsInMoreEvenOnWideWindows() {
        val single = video.layout(920,video.defaults,true,false,true)
        assertEquals(listOf(SUBTITLES,FORMAT),single.overflow)
        assertEquals(listOf(FORWARD,SPEED,DANMAKU,FOCUS,SETTINGS,MORE),single.right)
        assertEquals(listOf(HOME,VOLUME,QUALITY,STEREO,BACK),single.left)
        val crowded = video.layout(920,video.defaults,true,true,true)
        assertEquals(listOf(SPEED,SUBTITLES,FORMAT),crowded.overflow)
        assertEquals(listOf(FOCUS,SETTINGS,MORE),crowded.right.takeLast(3))
        assertEquals(0,crowded.sidePanelHeight)
        assertEquals(360,crowded.commentHeight(360,false))
        val live = ShortcutMode(true,false)
        val stream = live.layout(920,live.defaults,true,false,true)
        assertTrue(stream.hasMore)
        assertEquals(listOf(FORMAT),stream.overflow)
    }

    @Test fun focusRespectsCustomOrderAndKeepsRemovedShortcutsInMore() {
        val custom = video.defaults.move(VOLUME,true,0).remove(SPEED)
        val focused = video.layout(920,custom,true,false,true)
        assertEquals(listOf(SPEED,SUBTITLES,FORMAT),focused.overflow)
        assertEquals(listOf(FORWARD,DANMAKU,FOCUS,SETTINGS,MORE),focused.right)
        val normal = video.layout(920,custom,true,false,false)
        assertEquals(listOf(SPEED,SUBTITLES,FOCUS,FORMAT),normal.overflow)
        assertEquals(listOf(VOLUME,HOME,QUALITY,STEREO,BACK),normal.left)
        assertEquals(normal.left,focused.left)
    }

    @Test fun customizeIsLastInBothPanelsAndCountsTowardsWrapping() {
        val normal = video.layout(920,video.defaults,true,false,false)
        assertEquals(listOf(SUBTITLES,FOCUS,FORMAT,CUSTOMIZE),normal.grid.rows.single())
        val focused = video.layout(920,video.defaults,true,false,true)
        assertEquals(listOf(SUBTITLES,FORMAT,CUSTOMIZE),focused.grid.rows.single())
        val seven = video.layout(920,video.decode("HOME,VOLUME,QUALITY|SPEED,DANMAKU"),true,true,false)
        assertEquals(7,seven.overflow.size)
        assertEquals(listOf(4,4),seven.grid.rows.map { it.size })
        assertEquals(CUSTOMIZE,seven.grid.rows.last().last())
        assertEquals(104,seven.sidePanelHeight)
        assertEquals(empty,video.decode("CUSTOMIZE|CUSTOMIZE"))
    }

    @Test fun moreKeepsCustomizeWithoutHidingAnyExplicitShortcut() {
        val live = ShortcutMode(true,false)
        for (custom in listOf(live.decode("HOME,VOLUME,QUALITY,FORMAT|RECONNECT,DANMAKU"),
                live.decode("HOME,VOLUME,QUALITY,RECONNECT|DANMAKU,FORMAT"))) {
            val focused = live.layout(920,custom,true,false,true)
            assertTrue(focused.overflow.isEmpty())
            assertEquals(listOf(CUSTOMIZE),focused.grid.rows.single())
            assertEquals(listOf(FOCUS,SETTINGS,MORE),focused.right.takeLast(3))
            assertTrue(FORMAT in focused.left || FORMAT in focused.right)
            val normal = live.layout(920,custom,true,false,false)
            assertTrue(FORMAT in normal.left || FORMAT in normal.right)
            assertFalse(normal.hasMore)
        }
    }

    @Test fun everyAvailableActionIsReachableExactlyOnceAndFitsBesideCenteredPlay() {
        for (mode in modes) for (focused in listOf(false,true)) {
            val orders = listOf(mode.defaults,empty,ShortcutOrder(mode.actions,emptyList()),
                ShortcutOrder(emptyList(),mode.actions.reversed()))
            for (order in orders) for (width in listOf(320,349,350,360,431,432,480,543,544,599,600,640,920,2700))
            for (home in listOf(false,true)) for (nav in listOf(false,true)) {
                val bar = mode.layout(width,order,home,nav,focused)
                val all = bar.left + bar.right + bar.overflow
                assertEquals(all.size,all.distinct().size)
                val available = mode.actions.filterNot { (!home && it == HOME) || (!nav && it in listOf(PREVIOUS,NEXT)) }
                val more = focused && !mode.panorama
                val fixed = if (mode.panorama) listOf(EXIT) else listOfNotNull(STEREO,SETTINGS,MORE.takeIf { more })
                assertEquals((available + fixed).toSet(),all.toSet())
                assertEquals(more,bar.hasMore)
                val editor = !mode.panorama && (focused || bar.overflow.isNotEmpty())
                assertEquals(if (editor) bar.overflow + CUSTOMIZE else bar.overflow,bar.grid.rows.flatten())
                assertEquals(!focused && !mode.panorama && bar.overflow.isNotEmpty(),bar.sidePanelHeight > 0)
                if (mode.panorama) assertTrue(EXIT in bar.right)
                else {
                    assertTrue(bar.width <= width)
                    assertTrue(STEREO in bar.left)
                    if (more) assertEquals(listOf(SETTINGS,MORE),bar.right.takeLast(2))
                    else assertEquals(SETTINGS,bar.right.last())
                    if (order == mode.defaults || QUALITY in bar.left) {
                        assertTrue(bar.left.zipWithNext().contains(QUALITY to STEREO))
                    }
                    if (order == mode.defaults) {
                        assertEquals(PREVIOUS in bar.left,NEXT in bar.right)
                        assertEquals(BACK in bar.left,FORWARD in bar.right)
                    }
                    if (focused) assertTrue(FOCUS in bar.right)
                }
                val padding = if (bar.width < 350) 8 else 12
                assertTrue(46 + 2 * (padding + 43 * maxOf(bar.left.size,bar.right.size)) <= bar.width)
                assertTrue(bar.left.size + bar.right.size + 1 <= 13)
            }
        }
    }
}
