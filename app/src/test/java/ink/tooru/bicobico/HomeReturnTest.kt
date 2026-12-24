package ink.tooru.bicobico.content

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import org.junit.Assert.*
import org.junit.Test

class HomeReturnTest {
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

    @Test fun returnButtonClosesOnlyAfterHomeIsVisible() = runBlocking {
        val navigation = HomeNavigation()
        navigation.returnHome = { false }
        assertFalse(navigation.returnBeforeClose())
        navigation.returnHome = { true }
        val result = async(start = CoroutineStart.UNDISPATCHED) { navigation.returnBeforeClose() }
        assertFalse(result.isCompleted)
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { navigation.homeResumed = true }
        assertTrue(result.await())
    }
}
