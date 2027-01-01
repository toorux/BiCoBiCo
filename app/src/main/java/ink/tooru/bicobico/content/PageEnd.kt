package ink.tooru.bicobico.content

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import kotlinx.coroutines.flow.first

// Keep the limit outside the lazy item so a loading indicator or a scroll away cannot reset it.
@Composable
internal fun rememberPageEnd(state: ScrollableState, count: Int, reset: Any? = null) =
    remember(state, count, reset) { PageEnd(state, count) }

// A growing feed can keep the footer visible. Only a new scroll, refresh or manual
// request should allow another batch, even when every page adds new cards.
@Composable
internal fun rememberFeedPageEnd(state: ScrollableState, count: Int, refreshId: Int): PageEnd {
    val limit = remember(state, refreshId) { PageLoadLimit() }
    return remember(state, count, limit) { PageEnd(state, count, limit) }
}

internal class PageLoadLimit : NestedScrollConnection {
    private var attempts by mutableIntStateOf(0)
    val exhausted get() = attempts >= 3

    fun tryAutoLoad(): Boolean {
        if (exhausted) return false
        attempts++
        return true
    }

    fun reset() { attempts = 0 }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        // Ignore layout changes, flings and gestures against an already reached edge.
        if (source == NestedScrollSource.UserInput && consumed.y < 0f) reset()
        return Offset.Zero
    }
}

internal class PageEnd(private val state: ScrollableState, count: Int,
                       private val limit: PageLoadLimit = PageLoadLimit()) {
    // A changed key prevents the previous layout's visible footer from advancing the new page.
    val key = "pagination-footer-$count"
    val scrollModifier get() = Modifier.nestedScroll(limit)

    private fun visible() = when (state) {
        is LazyListState -> state.layoutInfo.visibleItemsInfo.any { it.key == key }
        is LazyGridState -> state.layoutInfo.visibleItemsInfo.any { it.key == key }
        is LazyStaggeredGridState -> state.layoutInfo.visibleItemsInfo.any { it.key == key }
        else -> error("Unsupported paging viewport")
    }

    @Composable
    fun LoadMore(cursor: Any, label: String = "加载更多", load: () -> Unit) {
        if (limit.exhausted) {
            Action(label) {
                limit.reset()
                load()
            }
            return
        }
        val spatial = LocalSpatialContainerStateManager.current
        val currentLoad by rememberUpdatedState(load)
        LaunchedEffect(this, cursor) {
            // Lazy layouts can precompose items that have not yet entered the viewport.
            snapshotFlow {
                (spatial.isOnstage.value || spatial.isFocused.value) && visible()
            }.first { it }
            if (limit.tryAutoLoad()) currentLoad()
        }
        Notice("加载中…")
    }
}
