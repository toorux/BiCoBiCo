package ink.tooru.bicobico.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue

/** Only the interaction that interrupted playback may release it. Manual controls take precedence. */
internal class InputPause {
    private var owner by mutableStateOf<Any?>(null,referentialEqualityPolicy())
    val active get() = owner != null
    fun owns(token: Any) = owner === token

    fun acquire(field: Any, wouldPlay: Boolean): Boolean {
        val first = !active
        if (first && !wouldPlay) return false
        owner = field
        return first
    }

    fun release(field: Any): Boolean {
        if (owner !== field) return false
        owner = null
        return true
    }

    fun cancel() { owner = null }
}
