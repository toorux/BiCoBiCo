package ink.tooru.bicobico

import androidx.media3.common.C
import ink.tooru.bicobico.player.AudioMode
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioModeTest {
    @Test fun onlyOrdinaryPlaybackDisablesSystemSpatialization() {
        assertEquals(C.SPATIALIZATION_BEHAVIOR_NEVER, AudioMode.OFF.audioAttributes.spatializationBehavior)
        assertEquals(C.SPATIALIZATION_BEHAVIOR_AUTO, AudioMode.AMBIENT.audioAttributes.spatializationBehavior)
        assertEquals(C.SPATIALIZATION_BEHAVIOR_AUTO, AudioMode.OBJECT.audioAttributes.spatializationBehavior)
    }

    @Test fun nativeLeavesSpatializationToSystemWithoutCinema() {
        assertEquals(C.SPATIALIZATION_BEHAVIOR_AUTO, AudioMode.NATIVE.audioAttributes.spatializationBehavior)
        assertEquals(listOf(AudioMode.AMBIENT,AudioMode.OBJECT),AudioMode.entries.filter { it.spatial })
    }

    @Test fun migrateLegacySwitch() {
        assertEquals(AudioMode.NATIVE, AudioMode.restore(null, null))
        assertEquals(AudioMode.OFF, AudioMode.restore(null, false))
        assertEquals(AudioMode.OBJECT, AudioMode.restore(null, true))
    }

    @Test fun savedModeTakesPriorityAndUnknownValuesUseNative() {
        for (mode in AudioMode.entries) {
            assertEquals(mode, AudioMode.restore(mode.name, mode != AudioMode.OBJECT))
        }
        assertEquals(AudioMode.NATIVE, AudioMode.restore("unknown", true))
    }
}
