package ink.tooru.bicobico.content

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.MutatePriority
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal fun rightPanelTabs(live: Boolean, playlist: Boolean, feed: Boolean): List<Int> =
    if (live) listOf(1) else listOfNotNull(0.takeIf { playlist },3.takeIf { feed },1,2)

internal enum class PanelAxis { UNDECIDED, VERTICAL, HORIZONTAL }

// Decide once per press, including at the ends of a list where it may stop consuming motion.
internal fun PanelAxis.resolve(dx: Float, dy: Float, slop: Float): PanelAxis = when {
    this != PanelAxis.UNDECIDED -> this
    abs(dx) >= 1.5f * slop && abs(dx) > 2f * abs(dy) -> PanelAxis.HORIZONTAL
    abs(dy) >= slop || (abs(dx) >= slop && abs(dx) <= 2f * abs(dy)) -> PanelAxis.VERTICAL
    else -> PanelAxis.UNDECIDED
}

internal fun <T> swipeTarget(tabs: List<T>, current: T, dx: Float, threshold: Float): T? {
    val index = tabs.indexOf(current)
    if (index < 0 || abs(dx) < threshold) return null
    return tabs.getOrNull(index + if (dx < 0) 1 else -1)
}

// Pointer events supply absolute offsets so slow frames can skip intermediate moves.
private class PanelDrag(private val pager: PagerState) {
    val start = pager.currentPage
    var target = start
    val offsets = Channel<Float>(Channel.CONFLATED)

    suspend fun followHand() {
        pager.scroll(MutatePriority.UserInput) {
            val stride = pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing
            var position = (pager.currentPage - start + pager.currentPageOffsetFraction) * stride
            for (offset in offsets) position += scrollBy(offset - position)
        }
        pager.animateScrollToPage(target,animationSpec = panelSnap)
    }
}

internal fun <T : Any> Modifier.panelSwipe(tabs: List<T>, motion: PanelMotion): Modifier {
    if (tabs.size < 2) return this
    val pager = motion.pager
    return pointerInput(pager) {
        val slop = viewConfiguration.touchSlop
        val minimum = maxOf(42.dp.toPx(),slop * 2)
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val width = size.width.toFloat()
                val threshold = maxOf(minimum,width * .15f)
                var axis = PanelAxis.UNDECIDED
                var drag: PanelDrag? = null
                try {
                    while (true) {
                        // Main pass lets lists, pull-to-refresh and child controls claim the press first.
                        val change = awaitPointerEvent().changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val delta = change.position - down.position
                        if (!change.pressed) {
                            if (drag != null) {
                                change.consume()
                                val next = swipeTarget(tabs,tabs[drag.start],delta.x,threshold)
                                if (next != null) drag.target = tabs.indexOf(next)
                            }
                            break
                        }
                        axis = axis.resolve(delta.x,delta.y,slop)
                        when (axis) {
                            PanelAxis.VERTICAL -> break
                            PanelAxis.UNDECIDED -> continue
                            PanelAxis.HORIZONTAL -> change.consume()
                        }
                        if (drag == null) {
                            val active = PanelDrag(pager)
                            drag = active
                            launch { active.followHand() }
                        }
                        drag.offsets.trySend((-delta.x).coerceIn(-width,width))
                    }
                } finally {
                    drag?.offsets?.close()
                }
            }
        }
    }
}

private val panelSnap = spring<Float>(dampingRatio = .84f, stiffness = 480f)

internal fun indicatorCenter(centers: Map<Int,Float>, position: Float): Float? {
    val start = position.toInt()
    val from = centers[start] ?: return null
    val to = centers[start + 1] ?: from
    return from + (to - from) * (position - start)
}

internal class PanelMotion(val pager: PagerState) {
    val centers = mutableStateMapOf<Int,Float>()
    val position get() = (pager.currentPage + pager.currentPageOffsetFraction)
        .coerceIn(0f,(pager.pageCount - 1).toFloat())
}

internal fun Modifier.tabCenter(motion: PanelMotion, index: Int) = onPlaced {
    motion.centers[index] = it.positionInParent().x + it.size.width / 2f
}

@Composable
internal fun Modifier.tabIndicator(motion: PanelMotion): Modifier {
    val color = pink
    return drawBehind {
        val x = indicatorCenter(motion.centers,motion.position) ?: return@drawBehind
        val w = 26.dp.toPx()
        val h = 4.dp.toPx()
        drawRoundRect(color,Offset(x-w/2,size.height-h-3.dp.toPx()),Size(w,h),CornerRadius(h/2))
    }
}

@Composable
internal fun <T : Any> rememberPanelMotion(tabs: List<T>, selected: T, select: (T) -> Unit): PanelMotion = key(tabs) {
    val index = tabs.indexOf(selected).coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = index) { tabs.size }
    val onSelect by rememberUpdatedState(select)
    LaunchedEffect(pager,index) {
        // A drag may interrupt a tab click. Keep observing after the animation is cancelled.
        if (pager.currentPage != index || pager.currentPageOffsetFraction != 0f) {
            launch { pager.animateScrollToPage(index,animationSpec = panelSnap) }.join()
        }
        snapshotFlow { if (pager.isScrollInProgress) null else pager.currentPage }.collect { page ->
            if (page != null && page != index) onSelect(tabs[page])
        }
    }
    remember(pager) { PanelMotion(pager) }
}

@Composable
internal fun <T : Any> ColumnScope.PanelPager(
    tabs: List<T>, motion: PanelMotion, enabled: Boolean = true,
    content: @Composable ColumnScope.(T) -> Unit
) {
    val pager = motion.pager
    HorizontalPager(
        state = pager, modifier = Modifier.weight(1f).fillMaxWidth(),
        pageSpacing = 16.dp,
        userScrollEnabled = enabled && tabs.size > 1,
        flingBehavior = PagerDefaults.flingBehavior(
            state = pager,
            pagerSnapDistance = PagerSnapDistance.atMost(1),
            snapPositionalThreshold = .15f,
            snapAnimationSpec = panelSnap
        )
    ) { page ->
        Column(Modifier.fillMaxSize()) { content(tabs[page]) }
    }
}
