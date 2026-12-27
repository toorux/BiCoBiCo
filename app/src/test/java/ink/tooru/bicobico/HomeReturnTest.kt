package ink.tooru.bicobico.content

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import org.junit.Assert.*
import org.junit.Test

class HomeReturnTest {
    @Test fun replacementCannotInheritResumeFromHiddenHome() {
        val navigation = HomeNavigation()
        navigation.attachHome(HomeWindow({ false }, { false })) {}
        navigation.homeResumed = true
        navigation.attachHome(HomeWindow({ false }, { false })) {}
        assertFalse(navigation.homeResumed)
    }

    @Test fun acceptedOpenWithoutReplacementRevealsOriginalHome() {
        val navigation = HomeNavigation()
        var shown = 0
        var restored = 0
        val home = HomeWindow({ false }, { shown++; true },
            restoreContainer = { restored++; true }, hideTask = { { true } })
        navigation.attachHome(home) {}
        home.hide(42)
        navigation.markHomeHidden()
        val check = navigation.watchHomeReturn(home)
        assertTrue(home.restore()) // openWindowContainer returned normally, but no new Home arrived.
        assertEquals(0, shown)
        check()
        assertEquals(1, shown)
        assertEquals(1, restored)
        assertFalse(navigation.homeHidden)
        assertFalse(home.hiddenByPlayerNow)
    }

    @Test fun returnCheckTargetsOnlyTheCurrentHomeAndNeverInterruptsNewPlayback() {
        val navigation = HomeNavigation()
        val old = HomeWindow({ false }, { error("retired Home") })
        navigation.attachHome(old) {}
        val check = navigation.watchHomeReturn(old)
        var restores = 0
        var onstage = false
        val replacement = HomeWindow({ false }, { error("already visible") },
            restoreContainer = { restores++; true }, isOnstage = { onstage })
        navigation.attachHome(replacement) {}
        navigation.homeResumed = true
        check()
        assertEquals(1, restores)
        onstage = true
        navigation.watchHomeReturn(old).invoke()
        assertEquals(1, restores)
        val stale = navigation.watchHomeReturn(old)
        navigation.markHomeHidden()
        onstage = false
        stale()
        assertTrue(navigation.homeHidden)
        assertEquals(1, restores)
    }

    @Test fun pausedReplacementIsRaisedWhenContainerRestoreFails() {
        val navigation = HomeNavigation()
        val original = HomeWindow({ false }, { error("retired Home") })
        navigation.attachHome(original) {}
        navigation.homeResumed = true
        val check = navigation.watchHomeReturn(original)
        var raised = 0
        navigation.attachHome(HomeWindow({ false }, { false },
            restoreContainer = { false }, bringToFront = { raised++ })) {}
        check()
        assertEquals(1, raised)
    }

    @Test fun dockResumeClearsFailedTaskRestoreAndAllowsNextHide() {
        var hides = 0
        val home = HomeWindow({ error("decor") },{ error("decor") },hideTask = {
            hides++
            val blocked = { false }
            blocked
        })
        home.hide(42)
        assertFalse(home.restore())
        assertTrue(home.taskHidden)
        home.onTaskResumed()
        assertFalse(home.hiddenByPlayerNow)
        assertFalse(home.restore())
        home.hide(44)
        assertEquals(2,hides)
    }

    @Test fun requestedReturnStaysRetryableUntilHomeResumes() {
        var requests = 0
        val home = HomeWindow({ false },{ false },hideTask = { { requests++; true } })
        home.hide(42)
        assertTrue(home.requestReturn())
        assertTrue(home.taskHidden)
        assertTrue(home.requestReturn())
        home.onTaskResumed()
        assertFalse(home.restore())
        assertEquals(2,requests)
    }

    @Test fun normalResumeDoesNotUndoPanoramaDecorHide() {
        val home = HomeWindow({ true },{ true })
        home.hide()
        home.onTaskResumed()
        assertTrue(home.hiddenByPlayerNow)
        assertTrue(home.restore())
    }

    @Test fun playerBackDoesNotReopenHomeWhenAutoHideIsOff() = runBlocking {
        val navigation = HomeNavigation()
        navigation.returnHome = { error("Home should be left alone") }
        assertTrue(navigation.returnBeforeClose(autoHideHome = false))
    }

    @Test fun returnButtonClosesOnlyAfterHomeIsVisible() = runBlocking {
        val navigation = HomeNavigation()
        navigation.returnHome = { false }
        assertFalse(navigation.returnBeforeClose(autoHideHome = true))
        navigation.returnHome = { true }
        val result = async(start = CoroutineStart.UNDISPATCHED) { navigation.returnBeforeClose(autoHideHome = true) }
        assertFalse(result.isCompleted)
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { navigation.homeResumed = true }
        assertTrue(result.await())
    }

    @Test fun freshHomeReplacementRetiresPreviousHomeAndClearsHiddenState() {
        val navigation = HomeNavigation()
        var closedFirst = 0
        val first = HomeWindow({ false }, { false }, hideTask = { { true } })
        navigation.attachHome(first) { closedFirst++ }
        first.hide(42)
        assertTrue(first.hiddenByPlayerNow)
        assertTrue(first.taskHidden)

        val second = HomeWindow({ false }, { false }, hideTask = { { true } })
        navigation.attachHome(second) { error("active Home must not be closed") }
        assertEquals(0, closedFirst)

        navigation.retirePreviousHomes()
        assertEquals(1, closedFirst)
        assertFalse(first.hiddenByPlayerNow)
        assertFalse(first.taskHidden)
        assertSame(second, navigation.homeWindow)
        assertEquals("home-1", navigation.nextHomeTag())
        assertEquals("home-2", navigation.nextHomeTag())

        // Disposing the retired Home must not clear the newly active Home.
        navigation.detachHome(first)
        assertSame(second, navigation.homeWindow)
    }

    @Test fun homeStatePersistsAcrossReplacementAndResetsOnAccountRevision() {
        val navigation = HomeNavigation()
        val first = navigation.homeState(1)
        first.selectedChannel = ink.tooru.bicobico.data.Channel.LIVE
        first.recommendationTab = ink.tooru.bicobico.data.Channel.HOT
        first.initialized = true

        val reused = navigation.homeState(1)
        assertSame(first, reused)
        assertEquals(ink.tooru.bicobico.data.Channel.LIVE, reused.selectedChannel)
        assertEquals(ink.tooru.bicobico.data.Channel.HOT, reused.recommendationTab)
        assertTrue(reused.initialized)

        val switched = navigation.homeState(2)
        assertNotSame(first, switched)
        assertEquals(ink.tooru.bicobico.data.Channel.HOME, switched.selectedChannel)
        assertFalse(switched.initialized)
    }
}
