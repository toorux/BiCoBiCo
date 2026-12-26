package ink.tooru.bicobico.content

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.tween as hoverTween
import ink.tooru.bicobico.data.*
import kotlinx.coroutines.launch

internal const val CATEGORY_UNDERLINE_RATIO = 0.60f
internal const val LIVE_OVERFLOW_TAB_KEY = "__live_all_categories__"

private val categoryUnderlineSpring = spring<Float>(dampingRatio = 0.84f, stiffness = 480f)

private fun DrawScope.drawTabUnderline(color: Color, centerX: Float, width: Float, bottom: Float = size.height) {
    val h = 3.5.dp.toPx()
    drawRoundRect(color, Offset(centerX - width / 2f, bottom - h - 2.dp.toPx()),
        Size(width, h), CornerRadius(h / 2f, h / 2f))
}

@Composable
internal fun RankSidebar(current: RankZone, select: (RankZone) -> Unit, icon: @Composable (RankZone) -> Unit) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (current.ordinal - 2).coerceAtLeast(0))
    val indicator = pink
    val row by animateFloatAsState(current.ordinal.toFloat(), categoryUnderlineSpring, label = "rankUnderline")
    var label by remember { mutableStateOf<CategoryUnderline?>(null) }
    LazyColumn(Modifier.padding(start = 32.dp).width(88.dp).fillMaxHeight().clipToBounds().drawBehind {
        // Animate in list coordinates so scrolling never animates the indicator away from its label.
        val layout = state.layoutInfo
        val first = layout.visibleItemsInfo.firstOrNull() ?: return@drawBehind
        val top = first.offset - layout.viewportStartOffset +
            (row - first.index) * (first.size + layout.mainAxisItemSpacing)
        label?.let { drawTabUnderline(indicator, it.centerX, it.width, top + first.size - 2.dp.toPx()) }
    }, state = state, contentPadding = PaddingValues(top = 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(RankZone.entries, key = { it.name }) { zone ->
            RankTab(zone.label, zone == current, onLabel = { label = it },
                onClick = { select(zone) }) { icon(zone) }
        }
    }
}

@Composable
private fun RankTab(label: String, selected: Boolean, onLabel: (CategoryUnderline) -> Unit,
                    onClick: () -> Unit, icon: @Composable () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val tint by animateColorAsState(when {
        selected -> pink
        hovered || focused -> primary
        else -> secondary
    }, tween(160), label = "rankTabColor")
    Row(Modifier.fillMaxWidth().height(LocalHomeScale.current.control(48.dp))
        .semantics { this.selected = selected }
        .spatialHoverEffect { context ->
            animation(hoverTween(durationMillis = if (context.isActive) 140 else 100)) {
                scale(if (context.isActive) 1.06f else 1f)
            }
        }
        .clickable(interactionSource = interactions, indication = null, role = Role.Tab, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        icon()
        Text(label, color = tint, fontSize = 17.sp, maxLines = 1,
            modifier = Modifier.onPlaced {
                val width = it.size.width.toFloat()
                if (selected) onLabel(CategoryUnderline(it.positionInParent().x + width / 2f,
                    width * CATEGORY_UNDERLINE_RATIO))
            },
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}

internal data class CategoryUnderline(val centerX: Float, val width: Float)

internal fun categoryUnderline(
    tabLeft: Float,
    tabWidth: Float,
    contentWidth: Float,
    textWidth: Float,
    ratio: Float = CATEGORY_UNDERLINE_RATIO
): CategoryUnderline? {
    if (tabWidth <= 0f || textWidth <= 0f) return null
    val tabCenter = tabLeft + tabWidth / 2f
    val textCenter = tabCenter - (contentWidth - textWidth).coerceAtLeast(0f) / 2f
    return CategoryUnderline(centerX = textCenter, width = textWidth * ratio)
}

internal fun liveTabIndicatorKey(primaryTabs: List<String>, current: String, hasOverflow: Boolean): String =
    if (hasOverflow && current !in primaryTabs) LIVE_OVERFLOW_TAB_KEY else current

internal class CategoryTabStripScope<T : Any>(
    private val targets: MutableMap<T, CategoryUnderline>
) {
    internal fun update(key: T, target: CategoryUnderline?) {
        if (target != null) targets[key] = target
    }

    internal fun remove(key: T) {
        targets.remove(key)
    }
}

@Composable
internal fun <T : Any> CategoryTabStrip(
    selectedKey: T,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    content: @Composable CategoryTabStripScope<T>.() -> Unit
) {
    val scroll = rememberScrollState()
    val targets = remember { mutableStateMapOf<T, CategoryUnderline>() }
    val scope = remember(targets) { CategoryTabStripScope(targets) }
    val target = targets[selectedKey]
    val centerX = remember { Animatable(0f) }
    val width = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }

    LaunchedEffect(target) {
        val next = target ?: return@LaunchedEffect
        if (!placed) {
            centerX.snapTo(next.centerX)
            width.snapTo(next.width)
            placed = true
        } else {
            launch { centerX.animateTo(next.centerX, categoryUnderlineSpring) }
            launch { width.animateTo(next.width, categoryUnderlineSpring) }
        }
    }

    if (scrollable) {
        LaunchedEffect(selectedKey, scroll.viewportSize, scroll.maxValue) {
            val currentTarget = targets[selectedKey] ?: return@LaunchedEffect
            if (scroll.viewportSize > 0 && scroll.maxValue > 0) {
                val desired = (currentTarget.centerX.toInt() - scroll.viewportSize / 2)
                    .coerceIn(0, scroll.maxValue)
                scroll.animateScrollTo(desired, tween(220))
            }
        }
    }

    val indicatorColor = pink
    Row(
        modifier
            .height(LocalHomeScale.current.control(44.dp))
            .then(if (scrollable) Modifier.horizontalScroll(scroll) else Modifier)
            .drawBehind {
                if (!placed || width.value <= 0f) return@drawBehind
                drawTabUnderline(indicatorColor, centerX.value, width.value)
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        scope.content()
    }
}

@Composable
internal fun <T : Any> CategoryTabStripScope<T>.CategoryTab(
    key: T,
    label: String,
    selected: Boolean,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val emphasized = hovered || focused
    var tabLeft by remember { mutableFloatStateOf(0f) }
    var tabWidth by remember { mutableFloatStateOf(0f) }
    var contentWidth by remember { mutableFloatStateOf(0f) }
    var textWidth by remember { mutableFloatStateOf(0f) }

    DisposableEffect(key) {
        onDispose { remove(key) }
    }

    fun publish() {
        val total = if (trailing == null) textWidth else contentWidth
        update(key, categoryUnderline(tabLeft, tabWidth, total, textWidth))
    }

    val textColor by animateColorAsState(
        targetValue = when {
            selected -> pink
            emphasized -> primary
            else -> secondary
        },
        animationSpec = tween(160),
        label = "categoryTabColor"
    )

    Box(
        Modifier
            .onPlaced {
                tabLeft = it.positionInParent().x
                tabWidth = it.size.width.toFloat()
                publish()
            }
            .height(LocalHomeScale.current.control(44.dp))
            .widthIn(min = 48.dp)
            .semantics { this.selected = selected }
            .spatialHoverEffect { context ->
                animation(hoverTween(durationMillis = if (context.isActive) 140 else 100)) {
                    scale(if (context.isActive) 1.06f else 1f)
                }
            }
            .clickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        if (trailing == null) {
            Text(
                label,
                modifier = Modifier.onPlaced {
                    textWidth = it.size.width.toFloat()
                    publish()
                },
                fontSize = 17.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            Row(
                Modifier.onPlaced {
                    contentWidth = it.size.width.toFloat()
                    publish()
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    label,
                    modifier = Modifier.onPlaced {
                        textWidth = it.size.width.toFloat()
                        publish()
                    },
                    fontSize = 17.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                trailing()
            }
        }
    }
}

@Composable
private fun <T : Any> CategoryTabStripScope<T>.CategoryDropdownTab(
    key: T,
    label: String,
    selected: Boolean,
    values: List<FilterOption>,
    currentId: String,
    select: (String) -> Unit
) {
    var opened by remember { mutableStateOf(false) }
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val emphasized = hovered || focused || opened
    var tabLeft by remember { mutableFloatStateOf(0f) }
    var tabWidth by remember { mutableFloatStateOf(0f) }
    var contentWidth by remember { mutableFloatStateOf(0f) }
    var textWidth by remember { mutableFloatStateOf(0f) }

    DisposableEffect(key) {
        onDispose { remove(key) }
    }

    fun publish() {
        update(key, categoryUnderline(tabLeft, tabWidth, contentWidth, textWidth))
    }

    val tint by animateColorAsState(
        targetValue = when {
            selected -> pink
            emphasized -> primary
            else -> secondary
        },
        animationSpec = tween(160),
        label = "categoryDropdownTint"
    )

    Box(
        Modifier
            .onPlaced {
                tabLeft = it.positionInParent().x
                tabWidth = it.size.width.toFloat()
                publish()
            }
            .height(LocalHomeScale.current.control(44.dp))
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .semantics { this.selected = selected }
                .spatialHoverEffect { context ->
                    animation(hoverTween(durationMillis = if (context.isActive) 140 else 100)) {
                        scale(if (context.isActive) 1.06f else 1f)
                    }
                }
                .clickable(
                    interactionSource = interactions,
                    indication = null,
                    role = Role.DropdownList,
                    onClick = { opened = true }
                )
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                Modifier.onPlaced {
                    contentWidth = it.size.width.toFloat()
                    publish()
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    label,
                    modifier = Modifier.onPlaced {
                        textWidth = it.size.width.toFloat()
                        publish()
                    },
                    fontSize = 17.sp,
                    fontWeight = if (selected || opened) FontWeight.Bold else FontWeight.Medium,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                DropdownArrow(opened, tint)
            }
        }
        if (opened) Menu(modifier = Modifier.menuSurface(), onDismissRequest = { opened = false }) {
            Column(Modifier.width(204.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                values.forEach { option ->
                    Choice(option.label, option.id == currentId) { opened = false; select(option.id) }
                }
            }
        }
    }
}

@Composable
internal fun RecommendationTabs(current: Channel, modifier: Modifier, select: (Channel) -> Unit) {
    CategoryTabStrip(current, modifier) {
        listOf(Channel.HOME, Channel.HOT, Channel.RANK).forEach { tab ->
            CategoryTab(tab, tab.label, current == tab) { select(tab) }
        }
    }
}

@Composable
internal fun SeriesTabs(current: SeriesSort, modifier: Modifier, select: (SeriesSort) -> Unit) {
    CategoryTabStrip(current, modifier) {
        SeriesSort.entries.forEach { sort ->
            CategoryTab(sort, sort.label, current == sort) {
                if (current != sort) select(sort)
            }
        }
    }
}

@Composable
internal fun CinemaTabs(current: CinemaCategory, modifier: Modifier, select: (CinemaCategory) -> Unit) {
    CategoryTabStrip(current, modifier) {
        CinemaCategory.entries.forEach { category ->
            CategoryTab(category, category.label, current == category) {
                if (current != category) select(category)
            }
        }
    }
}

@Composable
internal fun LiveTabs(groups: Set<String>, current: String, modifier: Modifier, select: (String) -> Unit) {
    val categories = groups.filter { it != LIVE_HOME && it != LIVE_FOLLOWED }
    val primaryTabs = listOf(LIVE_HOME, LIVE_FOLLOWED) + categories.take(4)
    val hasOverflow = categories.size > 4
    val overflowSelected = hasOverflow && current !in primaryTabs
    val selectedKey = liveTabIndicatorKey(primaryTabs, current, hasOverflow)
    CategoryTabStrip(selectedKey, modifier) {
        primaryTabs.forEach { name ->
            CategoryTab(name, name, current == name) {
                if (current != name) select(name)
            }
        }
        if (hasOverflow) {
            Spacer(
                Modifier
                    .padding(horizontal = 4.dp)
                    .width(1.dp)
                    .height(16.dp)
                    .background(primary.copy(alpha = 0.16f), CircleShape)
            )
            CategoryDropdownTab(
                key = LIVE_OVERFLOW_TAB_KEY,
                label = if (current in primaryTabs) "全部分区" else current,
                selected = overflowSelected,
                values = categories.map { FilterOption(it, it) },
                currentId = current
            ) { if (it != current) select(it) }
        }
    }
}

@Composable
internal fun LiveFollowing(clips: List<Clip>,open: (Clip) -> Unit) {
    if (clips.isEmpty()) return
    LazyRow(Modifier.fillMaxWidth().padding(bottom = 6.dp),verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("关注开播",color = secondary,fontSize = 16.sp) }
        items(clips,key = { it.room }) { clip ->
            Row(Modifier.background(primary.copy(.06f),CircleShape).target(CircleShape) { open(clip) }
                .padding(6.dp,5.dp,14.dp,5.dp),verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FocusImage(clip.face,null,Modifier.size(36.dp).clip(CircleShape),contentScale = ContentScale.Crop)
                Text(clip.author,Modifier.widthIn(max = 122.dp),maxLines = 1,overflow = TextOverflow.Ellipsis,
                    color = primary,fontSize = 15.sp)
            }
        }
    }
}

@Composable
internal fun CinemaFilters(account: Account,category: CinemaCategory,selected: Map<String,String>,
                           refresh: Int, apply: (Map<String,String>) -> Unit) {
    var filters by remember(account,category) { mutableStateOf<List<CinemaFilter>>(emptyList()) }
    LaunchedEffect(account,category,refresh) {
        if (filters.isEmpty()) try {
            filters = cinemaFilters(account.read("/pgc/season/index/condition?index_type=${category.index}&type=0"))
        } catch (e: Exception) { e.readable() }
    }
    val fallback = CinemaFilter("order","排序",listOf(FilterOption("2","最多播放"),FilterOption("0","最近更新"),
        FilterOption("4","最高评分")))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),verticalAlignment = Alignment.CenterVertically) {
        filters.ifEmpty { listOf(fallback) }.forEach { filter ->
            val default = if (filter.field == "order") "2" else "-1"
            val id = selected[filter.field] ?: default
            val label = filter.values.firstOrNull { it.id == id }?.label ?: filter.label
            key(category,filter.field) {
                DiscoveryMenu(label,id != default,filter.values,id) { value ->
                    if (id != value) apply(if (value == default) selected - filter.field else selected + (filter.field to value))
                }
            }
        }
        if (selected.isNotEmpty()) Action("重置") { apply(emptyMap()) }
    }
}

@Composable
private fun DiscoveryMenu(label: String, active: Boolean, values: List<FilterOption>, id: String, select: (String) -> Unit) {
    var opened by remember { mutableStateOf(false) }
    Box {
        Action(label,active || opened,trailingIcon = {
            DropdownArrow(opened,if (active || opened) pink else primary)
        }) { opened = true }
        if (opened) Menu(modifier = Modifier.menuSurface(), onDismissRequest = { opened = false }) {
            Column(Modifier.width(204.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                values.forEach { option ->
                    Choice(option.label,option.id == id) { opened = false; select(option.id) }
                }
            }
        }
    }
}
