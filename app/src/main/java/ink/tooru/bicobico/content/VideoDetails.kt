package ink.tooru.bicobico.content

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import com.pico.spatial.ui.design.Icon
import ink.tooru.bicobico.R
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import ink.tooru.bicobico.data.*
import ink.tooru.bicobico.player.Playback
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

@Composable
internal fun IntroList(content: LazyListScope.() -> Unit) {
    val list = refreshList()
    val scope = rememberCoroutineScope()
    val showTop by remember(list) {
        derivedStateOf {
            list.canScrollBackward && list.layoutInfo.visibleItemsInfo.any { it.contentType == "related" }
        }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(),state = list,contentPadding = PaddingValues(bottom = 64.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),content = content)
        if (showTop) {
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 4.dp,bottom = 12.dp)
                .clip(CircleShape).windowMaterial()) {
                Tool(R.drawable.ic_back_to_top,"返回顶部",buttonSize = 44.dp,iconSize = 22.dp) {
                    scope.launch { list.animateScrollToItem(0) }
                }
            }
        }
    }
}

private val dateOnly = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

internal fun publishedAt(seconds: Long, compact: Boolean = false): String {
    if (seconds <= 0) return ""
    return Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).format(if (compact) dateOnly else dateTime)
}

@Composable
internal fun Avatar(url: String, name: String, modifier: Modifier = Modifier) {
    Box(modifier.size(40.dp).clip(CircleShape).background(primary.copy(alpha = .07f)),
        contentAlignment = Alignment.Center) {
        Text(name.take(1), color = secondary, fontSize = 16.sp)
        if (url.isNotEmpty()) ListImage(url,Modifier.fillMaxSize(),128)
    }
}

internal fun tagKeyword(tag: String) = tag.trim { it.isWhitespace() || it == '#' || it == '＃' }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VideoDetails(clip: Clip, data: VideoInfo?, actions: VideoActions, player: Playback?,
                          loadTags: Boolean = true, search: (String) -> Unit) {
    val title = data?.title.orEmpty().ifBlank { clip.title }
    val account = LocalAccount.current
    Column(Modifier.fillMaxWidth(),verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title,fontSize = 21.sp,lineHeight = 28.sp,color = primary,fontWeight = FontWeight.Bold)
        if (title != clip.title) Text(clip.title,fontSize = 17.sp,color = secondary)
    }
    val published = data?.published?.takeIf { it > 0 }?.let { publishedAt(it) }
    if (clip.author.isNotBlank() && clip.episode == 0L) {
        Row(Modifier.fillMaxWidth().padding(top = 3.dp),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).author(clip.mid)
                .semantics { if (clip.mid > 0) contentDescription = "打开 UP 主主页" },
                verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Avatar(data?.avatar.orEmpty().ifBlank { clip.face },clip.author)
                Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(clip.author,color = pink,fontSize = 17.sp,fontWeight = FontWeight.Medium,
                        maxLines = 1,overflow = TextOverflow.Ellipsis)
                    if (published != null) Text(published,color = secondary,fontSize = 14.sp)
                }
            }
            if (clip.mid > 0 && clip.mid != account.user?.id) {
                val label = when {
                    actions.following == true -> "已关注"
                    account.user == null || actions.following == false -> "+ 关注"
                    actions.followBusy -> "加载中"
                    else -> "重试"
                }
                val following = actions.following
                var confirming by remember(actions,clip.mid,following) { mutableStateOf(false) }
                Box {
                    Action(label,selected = label == "+ 关注",enabled = !actions.followBusy) {
                        when {
                            account.user == null -> actions.message = "请先在「我的」登录"
                            following == null -> actions.updateFollow(clip.mid)
                            else -> confirming = true
                        }
                    }
                    if (confirming && following != null) PanelMenu(onDismissRequest = { confirming = false }) {
                        val action = if (following) "取消关注" else "关注"
                        Column(Modifier.width(268.dp).padding(12.dp),verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("确定要$action「${clip.author}」吗？",fontSize = 17.sp,color = primary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Action("返回") { confirming = false }
                                Action("确认$action",true,!actions.followBusy,Modifier.weight(1f)) {
                                    if (confirming && actions.following == following) {
                                        confirming = false
                                        actions.updateFollow(clip.mid,toggle = true)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    } else if (published != null) Text(published,color = secondary,fontSize = 14.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp),verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (clip.season > 0 && clip.tag.isNotBlank()) Text(clip.tag,color = secondary,fontSize = 15.sp)
        if (clip.views > 0) VideoFact(R.drawable.ic_player_play,countLabel(clip.views),"播放")
        (data?.danmaku ?: clip.danmaku)?.let { VideoFact(R.drawable.ic_danmaku,countLabel(it),"弹幕") }
        if (clip.duration > 0) VideoFact(R.drawable.ic_history,timeLabel(clip.duration),"时长")
    }
    if (clip.cardId.isNotEmpty()) VideoActionBar(clip,data,actions)
    // The intro leaves composition while the user browses the queue below.
    var tags by rememberSaveable(clip.bvid,clip.cid,account.revision,loadTags) {
        mutableStateOf<ArrayList<String>?>(null)
    }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(clip.bvid, clip.cid, retry, loadTags, account.revision) {
        if (!loadTags || clip.bvid.isBlank() || tags != null) return@LaunchedEffect
        failed = false
        try { tags = ArrayList(account.videoTags(clip)) }
        catch (e: Exception) { e.readable(); failed = true }
    }
    if (clip.info.isNotBlank()) {
        var expanded by rememberSaveable(clip.key,clip.info) { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            EmoteText(clip.info,emptyMap(),15,22,lines = if (expanded) Int.MAX_VALUE else 3,
                player = player,textColor = secondary,linkTitles = clip.linkTitles,selectable = true,
                onExpand = if (expanded) null else ({ expanded = true }))
            if (expanded) Disclosure("收起简介") { expanded = false }
        }
    }
    val category = clip.tag.takeIf { clip.season == 0L }.orEmpty()
    val allTags = (data?.tags.orEmpty() + tags.orEmpty() + category)
        .map(::tagKeyword).filter { it.isNotEmpty() }.distinct()
    if (allTags.isNotEmpty()) VideoTags(allTags,search)
    if (failed && data?.tags.isNullOrEmpty()) RefreshButton("重新加载标签") { retry++ }
    if (clip.bvid.isNotBlank()) {
        val context = LocalContext.current
        Row(Modifier.heightIn(min = 32.dp).semantics { contentDescription = "复制 BV 号" }.textTarget {
            val result = try {
                requireNotNull(context.getSystemService(ClipboardManager::class.java))
                    .setPrimaryClip(ClipData.newPlainText("BV 号",clip.bvid))
                "已复制 BV 号"
            } catch (_: Exception) { "系统剪贴板不可用" }
            Toast.makeText(context,result,Toast.LENGTH_SHORT).show()
        },verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(clip.bvid,color = secondary,fontSize = 14.sp)
            Icon(painterResource(R.drawable.ic_copy),null,Modifier.size(16.dp),tint = secondary)
        }
    }
}

@Composable
private fun VideoFact(icon: Int, value: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(painterResource(icon),label,Modifier.size(17.dp),tint = secondary)
        Text(value,color = secondary,fontSize = 15.sp)
    }
}

@Composable
internal fun Disclosure(label: String, click: () -> Unit) {
    Box(Modifier.heightIn(min = 32.dp).textTarget(click),contentAlignment = Alignment.Center) {
        Text(label,color = pink,fontSize = 15.sp,maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoTags(tags: List<String>, search: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val chips: @Composable () -> Unit = {
        tags.forEach { tag ->
            val shape = RoundedCornerShape(16.dp)
            Box(Modifier.heightIn(min = 32.dp).background(primary.copy(alpha = .075f),shape)
                .target(shape) { search(tag) }.padding(horizontal = 10.dp,vertical = 4.dp),
                contentAlignment = Alignment.Center) {
                Text("#$tag",color = secondary,fontSize = 13.sp,lineHeight = 17.sp,
                    maxLines = if (expanded) Int.MAX_VALUE else 1,overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (expanded) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp),verticalArrangement = Arrangement.spacedBy(4.dp)) {
            chips()
            Disclosure("收起标签") { expanded = false }
        }
    } else {
        // Reserve the trailing action only if the measured chips actually need another line.
        Layout(content = {
            chips()
            Disclosure("展开标签") { expanded = true }
        },modifier = Modifier.fillMaxWidth()) { children, constraints ->
            val loose = constraints.copy(minWidth = 0)
            val gap = 4.dp.roundToPx()
            val button = children.last().measure(loose)
            val chips = children.dropLast(1)
            val widths = chips.map { it.maxIntrinsicWidth(Constraints.Infinity) }
            val limits = collapsedTagWidths(widths,constraints.maxWidth,gap,button.width)
            val overflow = limits.size < widths.size || limits.first() < widths.first()
            val row = limits.mapIndexed { index, width -> chips[index].measure(loose.copy(maxWidth = width)) }
            val height = maxOf(button.height,row.maxOf { it.height })
            layout(constraints.maxWidth,height) {
                var x = 0
                for (chip in row) {
                    chip.placeRelative(x,(height - chip.height)/2)
                    x += chip.width + gap
                }
                if (overflow) button.placeRelative(constraints.maxWidth - button.width,0)
            }
        }
    }
}

// Only the first chip may be shortened. Keep the search term intact in the click handler.
internal fun collapsedTagWidths(widths: List<Int>, width: Int, gap: Int, button: Int): List<Int> {
    if (widths.isEmpty() || widths.sum() + gap * (widths.size - 1) <= width) return widths
    var remaining = (width - button - gap).coerceAtLeast(0)
    return buildList {
        for (chip in widths) {
            if (isNotEmpty() && chip > remaining) break
            add(minOf(chip,remaining))
            remaining -= chip + gap
        }
    }
}
