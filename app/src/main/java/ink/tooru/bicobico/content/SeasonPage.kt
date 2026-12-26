package ink.tooru.bicobico.content

import android.content.SharedPreferences
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.pico.spatial.ui.design.Icon
import ink.tooru.bicobico.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import com.pico.spatial.ui.design.windows.popup.HorizontalPlacement
import com.pico.spatial.core.platform.SpatialBuild
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.spatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.tween as hoverTween
import com.pico.spatial.ui.foundation.tooltip
import com.pico.spatial.ui.foundation.layout.zOffset
import ink.tooru.bicobico.data.*

@Composable
private fun RatingStars(stars: Int, onDark: Boolean) {
    val tint = when (stars) {
        1 -> if (onDark) Color(0xFFFF8C91) else Color(0xFFB32136)
        2 -> if (onDark) Color(0xFFFFB181) else Color(0xFFAC460B)
        3 -> if (onDark) Color(0xFF8DCAFF) else Color(0xFF1666A6)
        4 -> if (onDark) Color(0xFF68DEBA) else Color(0xFF08765A)
        5 -> if (onDark) Color(0xFFFFD467) else Color(0xFFA56A00)
        else -> return
    }
    Text("★".repeat(stars),color = tint,fontSize = 18.sp,maxLines = 1)
}

private enum class SeasonTab(val label: String) {
    Episodes("选集"), Info("详情"), Comments("评论"), Short("短评"), LongForm("长评")
}

@Composable
internal fun SeasonPage(account: Account, source: Clip, prefs: SharedPreferences, historyVersion: Int,
                        open: (Clip) -> Unit, back: () -> Unit) {
    var request by remember(source) { mutableStateOf(source) }
    var retry by remember { mutableIntStateOf(0) }
    key(request,retry) {
        var info by remember { mutableStateOf<SeasonInfo?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) {
            try {
                info = parseSeason(account.seasonInfo(request),request)
            } catch (e: Exception) { error = e.readable() }
        }
        val data = info
        if (data == null) {
            Box(Modifier.fillMaxSize().padding(24.dp)) {
                BackButton(back)
                Box(Modifier.align(Alignment.Center)) {
                    if (error == null) Notice("正在加载详情…") else Notice(error.orEmpty()) { retry++ }
                }
            }
        } else SeasonContent(account,data,request,prefs,historyVersion,request != source,open,back) { id ->
            request = Clip(data.title,"","",season = id,cinema = source.cinema)
        }
    }
}

// Touch and hand drags go to VerticalPager. Compose scroll containers skip mouse drags.
@Composable
private fun Modifier.seasonCoverInput(open: () -> Unit): Modifier {
    val onOpen by rememberUpdatedState(open)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Scroll) continue
                event.changes.forEach { change ->
                    val wheel = change.scrollDelta
                    if (!change.isConsumed && wheel.y > kotlin.math.abs(wheel.x)) {
                        change.consume()
                        onOpen()
                    }
                }
            }
        }
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.type != PointerType.Mouse) return@awaitEachGesture
            var dragging = false
            while (true) {
                val change = awaitPointerEvent().changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed) break
                val delta = change.position - down.position
                if (!dragging) {
                    if (!change.pressed) break
                    if (delta.getDistance() <= viewConfiguration.touchSlop) continue
                    if (-delta.y <= kotlin.math.abs(delta.x)) break
                    dragging = true
                }
                change.consume()
                if (!change.pressed) {
                    if (-delta.y >= 42.dp.toPx()) onOpen()
                    break
                }
            }
        }
    }
}

@Composable
private fun HeroPlayButton(enabled: Boolean, click: () -> Unit,
                       content: @Composable BoxScope.(highlight: Modifier) -> Unit) {
    val group = remember { SpatialHoverEffectGroup.obtain() }
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val spatial = remember { SpatialBuild.isSpatialPlatform() }
    // Gaze is resolved by the spatial compositor, independently of pointer hover.
    val highlight = when {
        !enabled -> Modifier.graphicsLayer { alpha = 0f }
        hovered || focused -> Modifier
        spatial -> Modifier.spatialHoverEffectGroup(group.behavior(SpatialHoverEffectGroup.Behavior.Responder))
            .spatialHoverEffect { hover -> alpha(if (hover.isActive) 1f else 0f) }
        else -> Modifier.graphicsLayer { alpha = 0f }
    }
    val target = if (enabled) Modifier
        .spatialHoverEffectGroup(group.behavior(SpatialHoverEffectGroup.Behavior.Trigger))
        .spatialHoverEffect()
        .clickable(interactionSource = source, indication = LocalIndication.current, role = Role.Button, onClick = click)
    else Modifier
    Box(Modifier.widthIn(max = 355.dp).clip(CircleShape).then(target)
        .background(Color.White.copy(if (enabled) 1f else .65f),CircleShape),contentAlignment = Alignment.Center) {
        content(highlight)
    }
}

@Composable
private fun SeasonHero(data: SeasonInfo, clip: Clip?, opening: String?, action: String, reading: Boolean, back: () -> Unit,
                       play: () -> Unit, onScrollDown: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    val first = data.groups.firstOrNull()?.second?.firstOrNull()
    val artwork = clip?.cover?.takeIf { clip.episode != first?.episode && it.isNotBlank() } ?: data.backdrop
    // Sibling offsets are relative to the window. Keep the image and both gradients at zero.
    val foreground = Modifier.zOffset { 40.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxSize().seasonCoverInput(onScrollDown).background(Color(0xFF101115))) {
        val inset = maxWidth * .052f
        val titleSize = (maxHeight.value * .072f).coerceIn(42f,72f)
        if (artwork.isNotBlank()) {
            var image by remember(artwork) { mutableStateOf(artwork) }
            FocusImage(image,null,Modifier.fillMaxSize(),contentScale = ContentScale.Crop,
                animate = false,onError = { image = data.cover })
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to Color.Black.copy(.64f),.42f to Color.Black.copy(.29f),.8f to Color.Transparent
        )).background(Brush.verticalGradient(
            .12f to Color.Transparent,.53f to Color.Black.copy(.14f),
            .83f to Color.Black.copy(.72f),1f to Color.Black.copy(.91f)
        )))
        val backSource = remember { MutableInteractionSource() }
        val backHovered by backSource.collectIsHoveredAsState()
        val backFocused by backSource.collectIsFocusedAsState()
        val backActive = backHovered || backFocused
        val backTint = if (primary.red < .5f) Color.White.copy(.86f) else Color.Black.copy(.52f)
        Box(Modifier.padding(52.dp).then(foreground).size(38.dp).clip(CircleShape)
            .tooltip(text = "返回",direction = LocalToolTipDirection.current)
            .spatialHoverEffect { hover ->
                val active = hover.isActive || backActive
                animation(hoverTween(durationMillis = if (active) 140 else 100)) {
                    scale(if (active) 1.16f else 1f)
                }
            }
            .drawBehind { drawCircle(backTint) }
            .clickable(interactionSource = backSource,indication = null,role = Role.Button,onClick = back),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_arrow_left),"返回",Modifier.size(20.dp),tint = primary)
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = inset,end = inset,bottom = maxHeight * .055f)) {
            val season = data.seasons.firstOrNull { it.first == data.id }?.second
            if (data.seasons.size > 1 && !season.isNullOrBlank() && !data.title.contains(season)) {
                Text(season,foreground,color = Color.White.copy(.9f),fontWeight = FontWeight.Medium,fontSize = 20.sp)
                Spacer(Modifier.height(6.dp))
            }
            Text(data.title,foreground.fillMaxWidth(.78f),color = Color.White,fontSize = titleSize.sp,
                fontWeight = FontWeight.Bold,lineHeight = (titleSize * 1.16f).sp,maxLines = 2,overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(14.dp))
            Row(foreground,verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                data.rating?.let { rating ->
                    Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RatingStars(rating.stars,onDark = true)
                        Text(rating.score.toString(),color = Color.White,fontSize = 18.sp,fontWeight = FontWeight.Bold)
                        if (rating.count > 0) Text("${countLabel(rating.count)}人评分",color = Color.White.copy(.88f),fontSize = 18.sp)
                    }
                }
                Text(data.metadata,color = Color.White.copy(.88f),fontSize = 18.sp,maxLines = 1,overflow = TextOverflow.Ellipsis)
            }
            if (data.summary.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(remember(data.summary) { data.summary.replace(Regex("\\s+")," ") },
                    foreground.fillMaxWidth(.56f),color = Color.White.copy(.93f),fontSize = 20.sp,
                    lineHeight = 30.sp,maxLines = 2,overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(28.dp))
            Row(foreground.horizontalScroll(rememberScrollState()),verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (clip != null) {
                    val enabled = clip.cid > 0 && opening == null && !reading
                    HeroPlayButton(enabled,play) { highlight ->
                        Row(Modifier.padding(30.dp,16.dp),verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(painterResource(R.drawable.ic_player_play),null,Modifier.size(22.dp),tint = Color.Black)
                            val label = when {
                                clip.cid <= 0 -> "暂不可播放"
                                opening == clip.key -> "加载中…"
                                reading -> "读取进度…"
                                else -> action + "  " + clip.title
                            }
                            Box {
                                Text(label,color = Color.Black,fontSize = 21.sp,fontWeight = FontWeight.Bold,
                                    maxLines = 1,overflow = TextOverflow.Ellipsis)
                                if (enabled) Text(label,highlight.clearAndSetSemantics {}.background(Color.White),
                                    color = SakuraPink,fontSize = 21.sp,fontWeight = FontWeight.Bold,
                                    maxLines = 1,overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                actions()
            }
        }
    }
}

@Composable
private fun SeasonContent(account: Account, data: SeasonInfo, source: Clip, prefs: SharedPreferences,
                          historyVersion: Int, showEpisodes: Boolean, open: (Clip) -> Unit,
                          back: () -> Unit, switch: (Long) -> Unit) {
    val pager = rememberPagerState(initialPage = if (showEpisodes) 1 else 0) { 2 }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(SeasonTab.Episodes) }
    fun returnToCover() {
        scope.launch {
            pager.animateScrollToPage(0)
            tab = SeasonTab.Episodes
        }
    }
    val local = remember(prefs,historyVersion) { data.localEpisode(prefs) }
    val sync = data.id > 0 && account.syncProgress && account.historyUser != null && !source.explicitPart
    var cloud by remember(sync,prefs) { mutableStateOf<Clip?>(null) }
    var loading by remember(sync,prefs) { mutableStateOf(sync) }
    LaunchedEffect(sync,prefs) {
        if (sync) try {
            cloud = account.cloudEpisode(data,local)
        } catch (e: Exception) { e.readable() }
        finally { loading = false }
    }
    val initialLocal = remember(sync,prefs) { local }
    val history = if (local != initialLocal) local else latestEpisode(local,cloud)
    val resume = remember(history) { data.resumeEpisode(source,history) }
    var selectedGroup by remember(local?.episode) { mutableStateOf<Int?>(null) }
    val group = selectedGroup ?: remember(resume?.episode) {
        data.groups.indexOfFirst { (_,items) -> items.any { it.episode == resume?.episode } }.coerceAtLeast(0)
    }
    val clips = data.groups.getOrNull(group)?.second.orEmpty()
    var picked by remember(group,local?.episode) { mutableStateOf<Clip?>(null) }
    val clip = picked ?: resume?.takeIf { selectedGroup == null || clips.any { ep -> ep.episode == it.episode } }
        ?: clips.find { it.cid > 0 && it.badge !in setOf("预告","预告片","花絮") } ?: clips.firstOrNull()
    val reading = loading && picked == null && selectedGroup == null
    val action = when {
        clip == null || history == null || clip.episode != resume?.episode -> "播放"
        history.episode != clip.episode && (history.historyMs ?: 0L) >= 0 -> "播放"
        history.episode == clip.episode && (history.historyMs ?: 0L) < 0 -> "重新播放"
        else -> "继续播放"
    }
    val replies = remember(clip?.aid) { Replies() }
    val thread = replies.thread
    val opening = LocalOpening.current.value
    val tabs = SeasonTab.entries.filter { data.media > 0 || it !in listOf(SeasonTab.Short,SeasonTab.LongForm) }
    val movie = data.groups.firstOrNull()?.second?.firstOrNull()?.seasonType == 2
    fun label(item: SeasonTab) = if (item == SeasonTab.Episodes && movie) "版本与花絮" else item.label
    fun select(item: SeasonTab) {
        tab = item
        replies.thread = null
        if (pager.settledPage == 0) scope.launch { pager.animateScrollToPage(1) }
    }
    val play = {
        if (clip != null && clip.cid > 0 && opening == null && !reading) {
            val target = history?.takeIf { it.episode == clip.episode } ?: clip
            open(target.copy(title = data.title + " · " + clip.title,explicitPart = true))
        }
    }
    VerticalPager(
        state = pager, modifier = Modifier.fillMaxSize(),
        userScrollEnabled = pager.settledPage == 0,
        flingBehavior = PagerDefaults.flingBehavior(state = pager,snapPositionalThreshold = .12f)
    ) { page ->
        if (page == 0) {
            SeasonHero(data,clip,opening,action,reading,back,play,onScrollDown = {
                if (!pager.isScrollInProgress) select(SeasonTab.Episodes)
            }) {
                tabs.forEach { item ->
                    Text(label(item),Modifier.target(CircleShape) { select(item) }.background(Color.White.copy(.14f))
                        .padding(horizontal = 26.dp,vertical = 13.dp),color = Color.White,
                        fontSize = 19.sp,fontWeight = FontWeight.Medium)
                }
            }
            return@VerticalPager
        }
        Row(Modifier.fillMaxSize()) {
            val grid = key(group,reading) {
                rememberLazyGridState(clips.indexOfFirst { it.episode == clip?.episode }.coerceAtLeast(0))
            }
            SeasonPoster(data,clip,opening,action,reading,play) {
                if (thread != null) replies.thread = null else returnToCover()
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 32.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CategoryTabStrip(tab, Modifier.weight(1f)) {
                        tabs.forEach { item ->
                            CategoryTab(item, label(item), item == tab) { select(item) }
                        }
                    }
                    if (tab == SeasonTab.Comments && thread != null) Action("返回评论") { replies.thread = null }
                    if (tab == SeasonTab.Episodes && clips.isNotEmpty()) {
                        Text("${clips.size} 项",color = secondary,fontSize = 16.sp)
                        val position = rememberMenuPositionProvider(horizontalPlacement = HorizontalPlacement.alignEnd())
                        CompositionLocalProvider(LocalPlayerMenuPosition provides position) {
                            if (data.groups.size > 1) EpisodeGroups(data.groups,group) { selectedGroup = it }
                            if (clips.size > 50) key(grid) {
                                EpisodeJumps(clips,columns = if (clips.size <= 100) 2 else 4,visibleIndex = {
                                    // A range can begin in the middle of a grid row.
                                    val visible = grid.layoutInfo.visibleItemsInfo
                                    if (!grid.canScrollForward && grid.canScrollBackward) clips.lastIndex
                                    else visible.lastOrNull { it.row == visible.first().row }?.index ?: grid.firstVisibleItemIndex
                                }) { grid.scrollToItem(it) }
                            }
                        }
                    }
                }
                Spacer(Modifier.fillMaxWidth().height(1.dp).background(primary.copy(.11f)))
                Spacer(Modifier.height(16.dp))
                if (tab == SeasonTab.Episodes && data.seasons.size > 1) {
                    CategoryTabStrip(data.id,Modifier.fillMaxWidth()) {
                        data.seasons.forEach { (id,name) ->
                            CategoryTab(id,name,id == data.id) { if (id != data.id) switch(id) }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                        SeasonTab.Episodes -> if (clips.isEmpty()) Notice("暂无可播放内容") else {
                            LazyVerticalGrid(GridCells.Adaptive(232.dp),horizontalArrangement = Arrangement.spacedBy(18.dp),
                                state = grid,
                                verticalArrangement = Arrangement.spacedBy(22.dp),contentPadding = PaddingValues(bottom = 28.dp)) {
                                items(clips,key = { it.episode }) { ep ->
                                    SeasonEpisode(ep,ep.episode == clip?.episode) {
                                        selectedGroup = group
                                        picked = ep
                                        returnToCover()
                                    }
                                }
                            }
                        }
                        SeasonTab.Info -> SeasonCredits(data)
                        SeasonTab.Comments -> if (clip == null || clip.aid <= 0) Notice("该集暂无评论区")
                            else key(clip.aid,thread?.id) {
                                ReplyList(clip.aid,if (thread == null) replies else replies.repliesFor(thread),thread,clip = clip)
                            }
                        SeasonTab.Short,SeasonTab.LongForm -> key(tab) { SeasonReviews(account,data.media,tab == SeasonTab.LongForm) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeasonPoster(data: SeasonInfo, clip: Clip?, opening: String?, action: String, reading: Boolean,
                         play: () -> Unit, back: () -> Unit) {
    Box(Modifier.fillMaxWidth(.295f).fillMaxHeight().background(Color(0xFF101115))) {
        ListImage(data.cover.ifBlank { data.backdrop },Modifier.fillMaxSize(),960)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(.22f),.28f to Color.Transparent,.52f to Color.Black.copy(.24f),
            .78f to Color.Black.copy(.84f),1f to Color.Black.copy(.96f))))
        Box(Modifier.padding(22.dp).background(if (primary.red < .5f) Color.White.copy(.9f)
            else Color.Black.copy(.56f),CircleShape)) { BackButton(back) }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(28.dp)) {
            data.rating?.let {
                Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RatingStars(it.stars,true)
                    Text(it.score.toString(),fontSize = 18.sp,color = Color.White,fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(10.dp))
            }
            Text(data.title,color = Color.White,fontSize = 32.sp,lineHeight = 40.sp,fontWeight = FontWeight.Bold,
                maxLines = 3,overflow = TextOverflow.Ellipsis)
            if (clip != null) {
                Text(listOf(clip.title,clip.author).filter { it.isNotBlank() }.joinToString(" · "),
                    Modifier.padding(top = 10.dp),color = Color.White.copy(.84f),fontSize = 17.sp,lineHeight = 24.sp,
                    maxLines = 2,overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(24.dp))
                val enabled = clip.cid > 0 && opening == null && !reading
                Row(Modifier.fillMaxWidth().height(54.dp)
                    .then(if (enabled) Modifier.target(CircleShape,play) else Modifier.clip(CircleShape))
                    .background(Color.White.copy(if (enabled) 1f else .65f)),
                    horizontalArrangement = Arrangement.spacedBy(10.dp,Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_player_play),null,Modifier.size(20.dp),tint = Color.Black)
                    Text(when {
                        clip.cid <= 0 -> "暂不可播放"
                        opening == clip.key -> "加载中…"
                        reading -> "读取进度…"
                        else -> action
                    },fontSize = 19.sp,fontWeight = FontWeight.Bold,color = Color.Black)
                }
            }
        }
    }
}

@Composable
private fun SeasonEpisode(ep: Clip, selected: Boolean, pick: () -> Unit) {
    val preview = rememberPreviewFocus(ep.key)
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.previewFocus(preview, respondSelf = true).videoCardScaleTarget(preview, shape, click = pick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f/9).clip(shape).background(primary.copy(.08f))
            .then(if (selected) Modifier.border(3.dp,pink,shape) else Modifier)) {
            if (ep.cover.isNotBlank()) ListImage(ep.cover,Modifier.fillMaxSize(),600)
            if (selected || ep.badge.isNotBlank()) Text(if (selected) "已选" else ep.badge,
                Modifier.padding(10.dp).background(if (selected) SakuraPink else Color.Black.copy(.66f),CircleShape)
                    .padding(10.dp,4.dp),color = Color.White,fontSize = 14.sp,fontWeight = FontWeight.Medium)
            if (ep.duration > 0) Text(timeLabel(ep.duration),Modifier.align(Alignment.BottomEnd).padding(9.dp)
                .background(Color.Black.copy(.7f),RoundedCornerShape(6.dp)).padding(7.dp,3.dp),color = Color.White,fontSize = 14.sp)
        }
        Text(ep.title,Modifier.padding(start = 4.dp,top = 10.dp),color = if (selected) pink else primary,
            fontSize = 18.sp,fontWeight = FontWeight.Bold,maxLines = 1,overflow = TextOverflow.Ellipsis)
        if (ep.author.isNotBlank()) Text(ep.author,Modifier.padding(start = 4.dp,top = 3.dp),color = secondary,
            fontSize = 16.sp,maxLines = 1,overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SeasonCredits(data: SeasonInfo) {
    val cast = remember(data) { credits(data.actors,true) }
    val crew = remember(data) { credits(data.staff,false) }
    val images by produceState(emptyMap<Credit,String>(),data) {
        try { value = CreditImages.load(data,cast + crew) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: java.io.IOException) { /* Keep the original credits available offline. */ }
        catch (_: org.json.JSONException) { /* No reliable match. */ }
        catch (_: ServiceError) { /* Optional catalog unavailable. */ }
    }
    val mirror = stringResource(R.string.portrait_mirror_host)
    val animated = data.type == 1 || data.type == 4
    LazyColumn(contentPadding = PaddingValues(bottom = 28.dp)) {
        listOf("作品信息" to data.metadata,"剧情简介" to data.summary.replace(Regex("\\n\\s*\\n"),"\n").trim()).forEach { (title,text) ->
            if (text.isNotBlank()) item {
                Text(title,Modifier.padding(vertical = 12.dp),color = primary,fontSize = 20.sp,fontWeight = FontWeight.Bold)
                Text(text,color = if (title == "剧情简介") primary.copy(.86f) else secondary,fontSize = 18.sp,lineHeight = 30.sp)
            }
        }
        listOf((if (animated) "角色与配音" else "演员") to cast,"制作团队" to crew).forEach { (title,people) ->
            if (people.isNotEmpty()) item {
                Text(title,Modifier.padding(top = 22.dp,bottom = 15.dp),color = primary,fontSize = 20.sp,fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(people) { person ->
                        val url = images[person]
                        Column(Modifier.width(122.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(86.dp).clip(CircleShape).background(primary.copy(.09f)),
                                contentAlignment = Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_person_fill),null,Modifier.size(48.dp),tint = secondary)
                                if (url != null) {
                                    var model by remember(url,mirror) { mutableStateOf(
                                        if (mirror.isEmpty()) url else url.replaceFirst("lain.bgm.tv",mirror)
                                    ) }
                                    FocusImage(model,null,Modifier.fillMaxSize(),contentScale = ContentScale.Crop,
                                        animate = false,onError = { model = url })
                                }
                            }
                            Text(person.name,Modifier.padding(top = 9.dp),color = primary,fontSize = 17.sp,
                                maxLines = 2,overflow = TextOverflow.Ellipsis,textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            if (person.role.isNotBlank()) Text(person.role,Modifier.padding(top = 4.dp),color = secondary,
                                fontSize = 15.sp,maxLines = 2,overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                }
            }
        }
        if (images.isNotEmpty()) item { Text("人物图片来自 Bangumi",Modifier.padding(top = 20.dp),color = secondary,fontSize = 14.sp) }
    }
}

@Composable
private fun SeasonReviews(account: Account, media: Long, long: Boolean) {
    var latest by remember { mutableStateOf(false) }
    key(latest) {
        var rows by remember { mutableStateOf(emptyList<Review>()) }
        var cursor by remember { mutableStateOf<String?>(null) }
        var next by remember { mutableStateOf<String?>(null) }
        var retry by remember { mutableIntStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf<String?>(null) }
        val seen = remember { mutableSetOf<String>() }
        LaunchedEffect(cursor,retry) {
            loading = true
            error = null
            try {
                val page = parseReviews(account.read(reviewPath(media,long,latest,cursor)))
                rows = (rows + page.rows).distinctBy { if (it.id > 0) it.id else it }
                next = page.next?.takeIf { seen.add(it) }
            } catch (e: Exception) { error = e.readable() }
            finally { loading = false }
        }
        LazyColumn(Modifier.fillMaxSize(),contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action("默认",!latest) { latest = false }
                    Action("最新",latest) { latest = true }
                }
            }
            items(rows) { review ->
                var expanded by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().padding(top = 14.dp).background(primary.copy(.05f),RoundedCornerShape(18.dp)).padding(20.dp),horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (review.avatar.isNotBlank()) ListImage(review.avatar,Modifier.size(46.dp).clip(CircleShape),112)
                    Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (review.name.isNotBlank()) Text(review.name,Modifier.weight(1f,fill = false),
                                color = secondary,fontSize = 16.sp,maxLines = 1,overflow = TextOverflow.Ellipsis)
                            RatingStars(review.stars,onDark = primary.red > .5f)
                            if (review.time.isNotBlank()) Text(review.time,color = secondary,fontSize = 16.sp)
                        }
                        if (review.title.isNotBlank()) Text(review.title,color = primary,fontWeight = FontWeight.Bold,fontSize = 20.sp)
                        Text(review.body,Modifier.textTarget { expanded = !expanded },color = primary,fontSize = 17.sp,
                            lineHeight = 26.sp,maxLines = if (expanded) Int.MAX_VALUE else 5,overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            item {
                when {
                    loading -> Notice("加载中…")
                    error != null -> Notice(error.orEmpty()) { retry++ }
                    next != null -> Action("加载更多") { cursor = next }
                    rows.isEmpty() -> Notice("暂无评价")
                }
            }
        }
    }
}
