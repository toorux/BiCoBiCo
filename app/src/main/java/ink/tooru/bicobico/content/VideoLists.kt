package ink.tooru.bicobico.content

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import ink.tooru.bicobico.R
import ink.tooru.bicobico.data.*
import kotlinx.coroutines.launch

internal enum class PlayerList { EPISODES, QUEUE }

@Composable
private fun ListHeading(title: String, count: Int, full: Boolean, changeView: () -> Unit,
                        extra: @Composable () -> Unit = {}) {
    if (!full) PlayerPanelDivider()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),verticalAlignment = Alignment.CenterVertically) {
        if (full) BackButton(changeView)
        Section(title)
        if (count > 0) Text(count.toString(),Modifier.padding(start = 7.dp).weight(1f),
            color = secondary,fontSize = 14.sp,maxLines = 1)
        else Spacer(Modifier.weight(1f))
        extra()
        if (!full) Disclosure("查看全部",changeView)
    }
}

internal fun episodeLabel(part: Clip, number: Int): String =
    if (part.episode > 0) part.title.substringAfter(" · ").removeSuffix(part.author).trim()
        .ifBlank { "第${number}集" }
    else "P$number"

internal data class EpisodeRange(val numbers: IntRange, val indices: IntRange)

private val episodeNumber = Regex("""^第\s*(\d+)\s*[集话]""")

internal fun episodeRanges(parts: List<Clip>, descending: Boolean): List<EpisodeRange> {
    if (parts.size <= 50) return emptyList()
    // Specials can occupy a row without advancing the show's episode number.
    val labels = parts.mapIndexed { i,part ->
        if (part.episode == 0L) null else episodeNumber.find(episodeLabel(part,i+1))
            ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    }
    val numbered = labels.filterNotNull()
    val useLabels = numbered.size > parts.size / 2 && numbered.zipWithNext().all { (a,b) -> a <= b }
    val ranges = mutableListOf<EpisodeRange>()
    var start = 0
    var first = if (useLabels) numbered.first() else 1
    var last = first
    for (i in parts.indices) {
        val number = if (useLabels) labels[i] ?: last else i+1
        if ((number-1)/50 != (first-1)/50) {
            ranges.add(EpisodeRange(first..last,start until i))
            start = i
            first = number
        }
        last = number
    }
    ranges.add(EpisodeRange(first..last,start..parts.lastIndex))
    return if (descending) ranges.asReversed() else ranges
}

@Composable
private fun EpisodeMenu(name: String, label: String, wide: Boolean = false,
                        content: @Composable (dismiss: () -> Unit) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.height(40.dp).widthIn(max = if (wide) 110.dp else 78.dp)
            .semantics { contentDescription = name }
            .target(RoundedCornerShape(10.dp)) { expanded = true }.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label,Modifier.weight(1f,fill = false),fontSize = 15.sp,color = if (expanded) pink else primary,
                maxLines = 1,overflow = TextOverflow.Ellipsis)
            DropdownArrow(expanded)
        }
        if (expanded) PanelMenu(onDismissRequest = { expanded = false }) {
            content { expanded = false }
        }
    }
}

@Composable
internal fun EpisodeGroups(groups: List<Pair<String,List<Clip>>>, group: Int, select: (Int) -> Unit) {
    EpisodeMenu("选择分组",groups[group].first) { dismiss ->
        Column(Modifier.width(172.dp).heightIn(max = 248.dp).verticalScroll(rememberScrollState()).padding(4.dp)) {
            groups.forEachIndexed { index,entry ->
                Choice(entry.first,index == group,compact = true) {
                    dismiss()
                    select(index)
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(part: Clip, number: Int, selected: Boolean, full: Boolean, pick: () -> Unit) {
    val label = episodeLabel(part,number)
    val subtitle = if (part.episode > 0) part.author else part.title
    val shape = RoundedCornerShape(12.dp)
    if (full) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).choiceTarget(selected,shape,pick)
            .padding(horizontal = 10.dp,vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val hasTitle = subtitle.isNotBlank() && subtitle != label
            Text(label,if (hasTitle) Modifier.width(76.dp) else Modifier.weight(1f),
                color = if (selected) pink else if (hasTitle) secondary else primary,
                fontSize = if (hasTitle) 14.sp else 16.sp,maxLines = 2,overflow = TextOverflow.Ellipsis)
            if (hasTitle) Text(subtitle,Modifier.weight(1f),color = if (selected) pink else primary,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                fontSize = 16.sp,lineHeight = 22.sp,maxLines = 3,overflow = TextOverflow.Ellipsis)
        }
        return
    }
    val width = if (subtitle.isBlank()) Modifier.widthIn(min = 72.dp,max = 160.dp) else Modifier.width(148.dp)
    Column(width.heightIn(min = 42.dp).background(primary.copy(.045f),shape)
        .choiceTarget(selected,shape,pick).padding(10.dp,8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp,Alignment.CenterVertically)) {
        Text(label,color = if (selected) pink else primary,fontSize = 16.sp,
            maxLines = 1,overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank() && subtitle != label)
            Text(subtitle,color = secondary,fontSize = 14.sp,maxLines = 1,overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun EpisodeList(seasons: List<Clip>, seasonId: Long, selectSeason: (Long) -> Unit,
                         groups: List<Pair<String,List<Clip>>>, group: Int, selectGroup: (Int) -> Unit,
                         parts: List<Clip>, playing: Clip, panels: PlayerPanels, full: Boolean, changeView: () -> Unit,
                         loading: Boolean, error: String?, retry: () -> Unit, pick: (Clip) -> Unit) {
    val descending = panels.descending
    val count = parts.size
    val ordered = remember(parts,descending) { if (descending) parts.asReversed() else parts }
    val current = remember(ordered,playing.key) { ordered.indexOfFirst { it.key == playing.key } }
    val state = key(seasonId,group,descending,loading) { rememberLazyListState(current.coerceAtLeast(0)) }
    ListHeading("选集",count,full,changeView) {
        if (groups.size > 1) key(seasonId) {
            EpisodeGroups(groups,group) { if (!panels.locked) selectGroup(it) }
        }
        if (full && count > 50) EpisodeJumps(parts,descending,visibleIndex = {
            if (!state.canScrollForward && state.canScrollBackward) parts.lastIndex else state.firstVisibleItemIndex
        }) { state.scrollToItem(it) }
        if (count > 1) Tool(if (descending) R.drawable.ic_list_sort_up else R.drawable.ic_list_sort_down,
            if (descending) "正序" else "倒序") { panels.descending = !descending }
    }
    if (seasons.size > 1) {
        CategoryTabStrip(seasonId,Modifier.fillMaxWidth()) {
            seasons.forEach { season ->
                CategoryTab(season.season,season.title,season.season == seasonId) {
                    if (!panels.locked) selectSeason(season.season)
                }
            }
        }
    }
    if (full) PlayerPanelDivider()
    Spacer(Modifier.height(if (full) 4.dp else 8.dp))
    when {
        error != null -> Notice(error,retry)
        loading -> Text("正在加载选集…",color = secondary)
        count == 0 -> Notice("暂无选集")
        else -> {
            val rows: LazyListScope.() -> Unit = {
                itemsIndexed(ordered) { index,part ->
                    EpisodeRow(part,if (descending) count-index else index+1,index == current,full) {
                        if (!panels.locked) pick(part.copy(explicitPart = true))
                    }
                }
            }
            if (full) LazyColumn(Modifier.fillMaxSize(),state = state,
                contentPadding = PaddingValues(bottom = 14.dp),content = rows)
            else LazyRow(Modifier.fillMaxWidth(),state = state,horizontalArrangement = Arrangement.spacedBy(8.dp),
                content = rows)
        }
    }
}

@Composable
internal fun EpisodeJumps(parts: List<Clip>, descending: Boolean = false, columns: Int = 2,
                          visibleIndex: () -> Int, jump: suspend (Int) -> Unit) {
    val ranges = remember(parts,descending) { episodeRanges(parts,descending) }
    if (ranges.size < 2) return
    val scope = rememberCoroutineScope()
    val selected by remember(visibleIndex,ranges,descending) {
        derivedStateOf {
            val index = visibleIndex()
            val original = if (descending) parts.lastIndex-index else index
            ranges.indexOfFirst { original in it.indices }.coerceAtLeast(0)
        }
    }
    fun label(range: EpisodeRange) = "${range.numbers.first}–${range.numbers.last}"
    EpisodeMenu("跳转集数",label(ranges[selected]),wide = true) { dismiss ->
        val rows = if (columns > 2) 7 else 6
        val initial = with(LocalDensity.current) { 40.dp.roundToPx() * (selected / columns - (rows-1)/2).coerceAtLeast(0) }
        Column(Modifier.width(if (columns > 2) 468.dp else 262.dp).heightIn(max = (40*rows+8).dp)
            .verticalScroll(rememberScrollState(initial)).padding(4.dp)) {
            ranges.chunked(columns).forEachIndexed { row,entries ->
                Row(Modifier.fillMaxWidth()) {
                    entries.forEachIndexed { column,range ->
                        val active = row * columns + column == selected
                        Box(Modifier.weight(1f).height(40.dp).choiceTarget(active,RoundedCornerShape(10.dp)) {
                            dismiss()
                            val index = if (descending) parts.lastIndex-range.indices.last else range.indices.first
                            scope.launch { jump(index) }
                        },contentAlignment = Alignment.Center) {
                            Text(label(range),color = if (active) pink else primary,fontSize = 15.sp)
                        }
                    }
                    repeat(columns - entries.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun QueueCard(video: Clip, playing: Boolean, enabled: Boolean, pick: () -> Unit) {
    val preview = rememberPreviewFocus(video.key)
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(148.dp).previewFocus(preview,respondSelf = true)
        .then(if (enabled) Modifier.videoCardTarget(shape,pick) else Modifier),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f/9).clip(shape)) {
            VideoCover(video,preview,Modifier.fillMaxSize(),320)
            if (playing) Text("正在播放",Modifier.padding(5.dp).background(SakuraPink,shape).padding(7.dp,3.dp),
                color = androidx.compose.ui.graphics.Color.White,fontSize = 12.sp)
        }
        Text(video.title,color = if (playing) pink else primary,fontSize = 15.sp,lineHeight = 20.sp,
            maxLines = 2,overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun VideoQueue(playlist: CreatorPlaylist?, feed: WatchFeed?, clip: Clip, locked: Boolean,
                        full: Boolean, changeView: () -> Unit, open: (Clip) -> Unit) {
    val queue = feed?.queue
    val videos = remember(queue,playlist) {
        if (queue != null) listOfNotNull(queue.current) + queue.upcoming else playlist?.videos.orEmpty()
    }
    val current = remember(videos,clip.bvid) { videos.indexOfFirst { it.bvid == clip.bvid } }
    ListHeading("播放列表",videos.size,full,changeView)
    val title = feed?.channel?.label ?: playlist?.title
    if (!title.isNullOrBlank()) Text(title,Modifier.padding(bottom = 8.dp),color = secondary,
        fontSize = 15.sp,maxLines = 2,overflow = TextOverflow.Ellipsis)
    val state = rememberLazyListState(current.coerceAtLeast(0))
    val rows: LazyListScope.() -> Unit = {
        itemsIndexed(videos,key = { _,video -> video.bvid }) { index,video ->
            val enabled = !locked && index != current
            val pick: () -> Unit = { if (feed != null) feed.advance(video) else open(video) }
            if (full) {
                if (index == current) Text("正在播放",color = pink,fontSize = 14.sp,modifier = Modifier.padding(bottom = 4.dp))
                Related(video,enabled,pick)
            } else QueueCard(video,index == current,enabled,pick)
        }
        if (full && feed != null) item { FeedStatus(feed,locked) }
    }
    if (full) LazyColumn(Modifier.fillMaxSize(),state = state,verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 14.dp),content = rows)
    else {
        LazyRow(Modifier.fillMaxWidth(),state = state,horizontalArrangement = Arrangement.spacedBy(10.dp),content = rows)
        if (feed != null) FeedStatus(feed,locked)
    }
}

@Composable
private fun FeedStatus(feed: WatchFeed, locked: Boolean) {
    if (feed.loading) Text("正在补充视频…",color = secondary)
    else if (feed.notice != null || feed.queue.upcoming.isEmpty())
        Notice(feed.notice ?: "没有更多符合条件的视频",if (locked) null else feed::request)
}
