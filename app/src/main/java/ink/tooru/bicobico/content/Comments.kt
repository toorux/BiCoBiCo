package ink.tooru.bicobico.content

import android.graphics.Paint
import com.pico.spatial.ui.design.TextField
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextStyle
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.spatialHoverEffectGroup
import com.pico.spatial.core.platform.SpatialBuild
import com.pico.spatial.ui.foundation.hover.tween as hoverTween
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.SubwindowPlacement
import ink.tooru.bicobico.R
import ink.tooru.bicobico.data.*
import ink.tooru.bicobico.player.Playback

internal data class CommentRating(val liked: Boolean, val count: Long) {
    fun toggled() = CommentRating(!liked, if (liked) (count-1).coerceAtLeast(0) else count+1)
}

/** Shared by the main list and its thread. Only commit a count after the server accepts the action. */
internal class CommentLikes {
    private val changes = mutableStateMapOf<Long,CommentRating>()
    private val pending = mutableStateMapOf<Long,Boolean>()
    var error by mutableStateOf<String?>(null)
        private set

    fun rating(comment: Comment) = changes[comment.id] ?: CommentRating(comment.liked,comment.likes)
    fun busy(id: Long) = pending.containsKey(id)

    suspend fun toggle(comment: Comment, submit: suspend (Boolean) -> Unit) {
        if (busy(comment.id)) return
        val next = rating(comment).toggled()
        pending[comment.id] = true
        error = null
        try {
            submit(next.liked)
            changes[comment.id] = next
        } catch (e: Exception) {
            error = e.readable()
        } finally {
            pending.remove(comment.id)
        }
    }

    fun dismissError(message: String) { if (error == message) error = null }

    fun sync(items: List<Comment>) {
        for (item in items) if (!busy(item.id) && changes[item.id]?.liked == item.liked) changes.remove(item.id)
    }
}

internal class Replies(val ownerScope: CoroutineScope? = null, val likes: CommentLikes = CommentLikes()) {
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    val scroll = LazyListState(androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow(.5f, .5f))
    val pageIndex = PageIndex<Comment,Long> { it.id.takeIf { id -> id > 0 } }
    var list by mutableStateOf<List<Comment>>(emptyList())
    var total by mutableStateOf<Int?>(null)
    var offset = ""
    var revision = -1
    val offsets = mutableSetOf<String>()
    var newest by mutableStateOf(false)
    var page by mutableIntStateOf(1)
    var done by mutableIntStateOf(0)
    var more by mutableStateOf(true)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var request by mutableIntStateOf(0)
    var thread by mutableStateOf<Comment?>(null)
    private var child: Pair<Long,Replies>? = null
    fun repliesFor(root: Comment): Replies {
        child?.takeIf { it.first == root.id }?.let { return it.second }
        return Replies(ownerScope,likes).also { child = root.id to it }
    }
    var target by mutableStateOf<Comment?>(null)
    var draft by mutableStateOf("")

    fun finishEditing() {
        if (draft.isBlank()) target = null
    }
}

// The field can disappear without a final focus event when changing tabs or entering a thread.
@Composable
internal fun Modifier.composerFocus(player: Playback?, replies: Replies? = null): Modifier {
    var focused by remember { mutableStateOf(false) }
    val pause = player?.pauseOnInput == true
    DisposableEffect(player,focused,pause) {
        val field = if (focused && pause) Any() else null
        if (field != null) player?.inputFocused(field)
        onDispose { if (field != null) player?.inputBlurred(field) }
    }
    DisposableEffect(replies,focused) {
        val editing = focused
        onDispose { if (editing) replies?.finishEditing() }
    }
    return onFocusChanged { focused = it.hasFocus }
}

internal fun levelColor(level: Int) = if (level >= 5) Color(0xFFD95151) else Color(0xFF687894) // design-style: fixed-figma-color BiCoBiCo screenshot tryGesture13.png · comment author and level
internal val accent @Composable get() = if (primary.red > .5f) Color(0xFFAFC8FF) else Color(0xFF405984) // design-style: fixed-figma-color BiCoBiCo screenshot tryGesture13.png · comment author and level

@Composable
internal fun CommentPanel(clip: Clip, count: Long?, state: Replies, panels: PlayerPanels, tilt: Int, sideHeight: Int, live: Boolean,
                          player: Playback?, notice: NoticeThread? = null,
                          feedSettings: (@Composable () -> Unit)?, danmaku: @Composable () -> Unit) = with(state) {
    val floatingLive = live && feedSettings == null
    PlayerSideWindow(SubwindowPlacement.Right,tilt,sideHeight,transparent = floatingLive) {
        if (floatingLive) {
            Box(Modifier.fillMaxSize()) { danmaku() }
            return@PlayerSideWindow
        }
        val parent = thread
        val tab = panels.rightTab(live,hasPlaylist = false,inFeed = feedSettings != null)
        val tabs = rightPanelTabs(live,playlist = false,feed = feedSettings != null)
        val motion = rememberPanelMotion(tabs,tab) { panels.right = it }
        val swipe = if (parent == null) Modifier.panelSwipe(tabs,motion) else Modifier
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).then(swipe)) {
                var locating by remember(notice) { mutableStateOf(notice != null) }
                if (locating && notice != null && !live) {
                    NoticeDiscussion(notice,clip = clip) { locating = false }
                    return@Column
                }
                Row(Modifier.fillMaxWidth().height(48.dp).then(if (parent == null) Modifier.tabIndicator(motion) else Modifier), verticalAlignment = Alignment.CenterVertically) {
                    if (parent != null) {
                        BackButton { thread = null }
                        Text(parent.replySummary ?: "回复",color = primary,fontSize = 17.sp)
                    } else {
                        val number = total?.toLong() ?: count
                        if (3 in tabs) PlayerTab(FEED_TITLE,tab == 3,motion,tabs.indexOf(3),Modifier.weight(.92f)) { panels.right = 3 }
                        PlayerTab(if (live) "直播弹幕" else "弹幕",tab == 1,motion,tabs.indexOf(1),
                            Modifier.weight(1.18f)) { if (!live) panels.right = 1 }
                        if (!live) PlayerTab("评论"+(number?.let { " "+countLabel(it) } ?: ""),
                            tab == 2,motion,tabs.indexOf(2),Modifier.weight(if (feedSettings != null) 1.4f else 1.18f)) { panels.right = 2 }
                    }
                }
                PlayerPanelDivider()
                PanelPager(tabs,motion,enabled = false) { page ->
                    when {
                        page == 1 -> danmaku()
                        page == 3 && feedSettings != null -> feedSettings()
                        parent != null -> key(parent.id) { ReplyList(clip.aid,state.repliesFor(parent),parent,player = player,clip = clip) }
                        else -> ReplyList(clip.aid,state,null,player = player,clip = clip,sortChanged = { panels.newest = it })
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlayerTab(label: String, selected: Boolean, motion: PanelMotion, index: Int, modifier: Modifier, select: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val emphasized = hovered || focused
    Box(modifier.tabCenter(motion,index).height(48.dp).semantics { this.selected = selected }
        .spatialHoverEffect { context ->
            animation(hoverTween(durationMillis = if (context.isActive) 140 else 100)) {
                scale(if (context.isActive) 1.08f else 1f)
            }
        }
        .clickable(interactionSource = interactions, indication = null, role = Role.Tab, onClick = select)
        .padding(horizontal = 4.dp),contentAlignment = Alignment.Center) {
        Text(label,fontSize = if (focused && !hovered) 18.sp else 17.sp,
            fontWeight = when { emphasized -> FontWeight.ExtraBold; selected -> FontWeight.Bold; else -> FontWeight.Medium },
            color = androidx.compose.ui.graphics.lerp(if (emphasized) primary else secondary,pink,
                (1f - kotlin.math.abs(motion.position - index)).coerceIn(0f,1f)),
            maxLines = 1,overflow = TextOverflow.Ellipsis)
    }
}

@Composable internal fun PlayerPanelDivider() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(primary.copy(alpha = .09f)))

@Composable
internal fun ReplyList(aid: Long, state: Replies, parent: Comment?, type: Int = 1,
                       onRefresh: () -> Unit = {}, player: Playback? = null, clip: Clip? = null,
                       post: Post? = null, focusId: Long = 0, sortChanged: (Boolean) -> Unit = {}) = with(state) {
    val account = LocalAccount.current
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val manager = LocalFocusManager.current
    val uploaderId = clip?.mid ?: post?.video?.takeIf { type == 1 && it.aid == aid }?.mid ?: 0L
    fun like(comment: Comment) {
        (ownerScope ?: scope).launch {
            likes.toggle(comment) { desired ->
                account.submit("/x/v2/reply/action",likeFields(aid,type,comment.id,desired))
            }
        }
    }
    fun composeReply(to: Comment?) {
        if (sending) return
        target = to
        result = ""
        focus.requestFocus()
        keyboard?.show()
    }
    val control = rememberRefreshControl()
    fun refresh() { done = 0; page = 1; request++; onRefresh() }
    LaunchedEffect(aid, newest, page, request, account.revision) {
        if (revision != account.revision) {
            revision = account.revision
            list = emptyList()
            done = 0
            if (page != 1) { page = 1; return@LaunchedEffect }
        }
        if (aid == 0L || done == page) return@LaunchedEffect
        loading = true
        error = null
        try {
            if (page == 1) { offset = ""; offsets.clear() }
            val next = account.comments(aid, page, newest, parent?.id ?: 0, type,offset)
            likes.sync(next.items)
            list = if (page == 1) next.items else pageIndex.append(list,next.items)
            total = next.total
            offset = next.offset.orEmpty()
            more = next.more && (next.offset == null || offsets.add(offset))
            done = page
            if (page == 1) scroll.scrollToItem(0)
        } catch (e: Exception) { error = e.readable() }
        finally { loading = false }
    }
    val locating = parent != null && focusId > 0 && focusId != parent.id
    val index = if (locating) list.indexOfFirst { it.id == focusId } else -1
    if (locating) {
        LaunchedEffect(index) {
            // The sort toolbar slot and the parent precede the replies.
            if (index >= 0) scroll.scrollToItem(index + 2)
        }
        LaunchedEffect(done,index) {
            if (index < 0 && done == page && more && page < 3 && error == null) page++
        }
    }
    var sharing by remember(aid) { mutableStateOf<Comment?>(null) }
    val onShare: ((Comment) -> Unit)? = if (clip == null && post == null) null else { comment ->
        sharing = comment.copy(likes = likes.rating(comment).count)
    }
    val selected = sharing
    if (selected != null) {
        ShareCardPreview(clip ?: requireNotNull(post).cardClip, selected, post) { sharing = null }
        return@with
    }
    Column(Modifier.fillMaxSize()) {
    PullRefresh(Modifier.weight(1f).fillMaxWidth(),enabled = !loading,control = control,
        refreshing = loading && page == 1 && request > 0,refresh = ::refresh) {
    RefreshViewport(scroll)
    val end = rememberPageEnd(scroll, list.size, request)
    LazyColumn(state = scroll, modifier = Modifier.fillMaxSize()) {
        item {
    if (locating && index < 0 && done == page && (!more || page >= 3))
        Text(if (more) "已加载的回复中未找到目标，可继续加载" else "暂未找到对应回复",color = secondary,fontSize = 15.sp)
    if (parent == null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(if (newest) "最新评论" else "最热评论", color = primary, fontWeight = FontWeight.Medium,
            fontSize = 17.sp, modifier = Modifier.weight(1f))
        Row(Modifier.height(38.dp).target {
            newest = !newest
            sortChanged(newest)
            request++
            done = 0
            page = 1
            list = emptyList()
        }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(if (newest) R.drawable.ic_list_sort_up else R.drawable.ic_list_sort_down),
                "切换排序", Modifier.size(19.dp), tint = secondary)
            Text(if (newest) "最新" else "最热", color = secondary, fontSize = 15.sp)
        }
    }
        }
        if (parent != null) item { Reply(parent, respond = { composeReply(parent) }, likes = likes, onLike = ::like,player = player,onShare = onShare,uploaderId = uploaderId) }
        itemsIndexed(list, key = { i, comment -> if (comment.id > 0) comment.id else "comment-$i" },
            contentType = { _, _ -> "comment" }) { _, comment ->
            Reply(comment,highlighted = locating && comment.id == focusId,
                player = player,likes = likes,onLike = ::like,onShare = onShare,uploaderId = uploaderId, respond = { composeReply(comment) }, open = if (parent == null && comment.id > 0)
                ({ thread = comment }) else null)
        }
        item(key = end.key) {
            when {
                loading || aid == 0L -> Notice("加载中…")
                error != null -> Notice(error!!) { request++ }
                more && done == page -> end.LoadMore(page, "更多评论") { loading = true; page++ }
                list.isEmpty() -> Notice("暂无评论")
            }
        }
    }
    }
    PlayerPanelDivider()
    if (result.isNotBlank()) Text(result, fontSize = 14.sp,color = pink)
    val likeError = likes.error
    LaunchedEffect(likeError) {
        if (likeError != null) {
            kotlinx.coroutines.delay(3500)
            likes.dismissError(likeError)
        }
    }
    if (likeError != null) Text(likeError,color = pink,fontSize = 14.sp)
    val quote = target
    if (quote != null) Row(Modifier.fillMaxWidth().padding(top = 6.dp)
        .background(primary.copy(.06f),RoundedCornerShape(10.dp)).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(3.dp,28.dp).background(accent))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp,vertical = 5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(quote.author,Modifier.weight(1f,fill = false).author(quote.mid),color = accent,fontSize = 14.sp,
                    maxLines = 1,overflow = TextOverflow.Ellipsis)
                if (quote.isUploader(uploaderId)) UploaderBadge()
            }
            EmoteText(quote.message.ifBlank { "[图片]" },quote.emotes,14,19,2,mentions = quote.mentions,
                player = player,linkTitles = quote.linkTitles,selectable = quote.message.isNotBlank())
        }
        Tool(R.drawable.ic_cross,"取消引用",!sending) { target = null }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextField(value = draft,onValueChange = { draft = it.take(1000) },enabled = !sending,
            placeholder = { Text(when { quote != null -> "回复 ${quote.author}"; parent != null -> "回复主楼…"; else -> "发一条评论…" },maxLines = 1) },
            modifier = Modifier.weight(1f).heightIn(min = 42.dp,max = 104.dp)
                .focusRequester(focus).composerFocus(player,state))
        Tool(R.drawable.ic_paper_plane_fill,if (sending) "发送中" else "发送评论",
            !sending && draft.isNotBlank() && aid > 0,draft.isNotBlank()) {
            val to = target
            val body = draft
            sending = true
            scope.launch {
                try {
                    account.submit("/x/v2/reply/add",commentFields(aid,body,parent?.id ?: to?.id ?: 0,
                        to?.id ?: parent?.id ?: 0,type))
                    manager.clearFocus()
                    target = null; draft = ""
                    result = "已提交，审核通过后可见"
                    if (parent == null && to == null) { newest = true; sortChanged(true) }
                    refresh()
                } catch (e: Exception) { result = e.readable() }
                finally { sending = false }
            }
        }
    }
    }
}

@Composable
internal fun DanmakuComposer(clip: Clip, player: Playback?, sent: (Bullet) -> Unit) {
    val account = LocalAccount.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var draft by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val limit = if (clip.live) 20 else 99
    val ready = player?.ready == true && (clip.live || (clip.cid > 0 && (clip.aid > 0 || clip.bvid.isNotBlank())))
    PlayerPanelDivider()
    if (result.isNotBlank()) Text(result,color = pink,fontSize = 14.sp)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextField(value = draft,onValueChange = {
            if (it.codePointCount(0,it.length) <= limit) draft = it.replace('\n',' ')
            result = ""
        },enabled = !sending,placeholder = {
            Text(if (clip.live) "发一条直播弹幕…" else "发一条弹幕…",maxLines = 1)
        },modifier = Modifier.weight(1f).heightIn(min = 42.dp,max = 88.dp)
            .composerFocus(player))
        Tool(R.drawable.ic_paper_plane_fill,if (sending) "发送中" else "发送弹幕",
            ready && !sending && draft.isNotBlank(),draft.isNotBlank()) {
            val time = player?.position ?: 0L
            val body = draft.trim()
            sending = true
            scope.launch {
                try {
                    account.sendDanmaku(clip,body,time)
                    focus.clearFocus()
                    draft = ""
                    result = if (clip.live) "弹幕已提交" else "已提交到 ${timeLabel(time/1000)}"
                    sent(Bullet(time,body))
                } catch (e: Exception) { result = e.readable() }
                finally { sending = false }
            }
        }
    }
}

@Composable
internal fun UploaderBadge() {
    Text("UP",fontSize = 12.sp,lineHeight = 16.sp,color = pink,fontWeight = FontWeight.Bold,
        modifier = Modifier.background(pink.copy(.14f),RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp,vertical = 1.dp))
}

@Composable
internal fun Reply(comment: Comment, respond: (() -> Unit)? = null, open: (() -> Unit)? = null,
                   likes: CommentLikes? = null, onLike: ((Comment) -> Unit)? = null, player: Playback? = null,
                   onShare: ((Comment) -> Unit)? = null, uploaderId: Long = 0L, highlighted: Boolean = false) {
    val background = if (highlighted) Modifier.background(accent.copy(alpha = .10f),RoundedCornerShape(12.dp))
        else Modifier
    Row(Modifier.fillMaxWidth().then(background).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Avatar(comment.avatar, comment.author, Modifier.avatarTarget(comment.mid))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f,fill = false).author(comment.mid),contentAlignment = Alignment.CenterStart) {
                    Text(comment.author,fontSize = 16.sp,color = if (comment.vip) pink else accent,
                        fontWeight = FontWeight.Medium,maxLines = 1,overflow = TextOverflow.Ellipsis)
                }
                if (comment.isUploader(uploaderId)) UploaderBadge()
                if (comment.pinned) {
                    Text("置顶",fontSize = 12.sp,color = pink,fontWeight = FontWeight.Medium,
                        modifier = Modifier.background(pink.copy(.11f),RoundedCornerShape(5.dp))
                            .padding(horizontal = 5.dp,vertical = 1.dp))
                }
                comment.level?.let {
                    Text("LV$it", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(levelColor(it),
                            RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
                }
            }
            val meta = listOfNotNull(publishedAt(comment.timestamp, true),comment.location).filter { it.isNotBlank() }
            if (meta.isNotEmpty()) Text(meta.joinToString(" · "), color = secondary, fontSize = 14.sp)
            if (comment.message.isNotBlank()) EmoteText(comment.message,comment.emotes,16,23,mentions = comment.mentions,
                player = player,linkTitles = comment.linkTitles,selectable = true,ink = comment.ink)
            if (comment.pictures.isNotEmpty()) Pictures(comment.pictures,detail = false,comment = true)
            if (comment.id > 0) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (respond != null) Tool(R.drawable.ic_message, "回复评论", click = respond)
                Text(if (comment.count > 0) " ${comment.count}" else "回复", fontSize = 15.sp, color = secondary)
                Spacer(Modifier.weight(1f))
                if (onShare != null) Tool(R.drawable.ic_share, "分享评论") { onShare(comment) }
                if (likes != null && onLike != null) {
                    val rating = likes.rating(comment)
                    val busy = likes.busy(comment.id)
                    val tint = if (rating.liked) pink else secondary
                    val name = if (rating.liked) "取消评论点赞" else "点赞评论"
                    val shape = RoundedCornerShape(19.dp)
                    Row(Modifier.height(38.dp).semantics { selected = rating.liked }
                        .then(if (busy) Modifier else Modifier.target(shape) { onLike(comment) })
                        .padding(horizontal = 9.dp),verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(painterResource(if (rating.liked) R.drawable.ic_thumb_up_fill else R.drawable.ic_thumb_up),
                            name,Modifier.size(19.dp),tint = tint)
                        Text(if (busy) "…" else countLabel(rating.count),fontSize = 15.sp,color = tint)
                    }
                }
            }
            if (open != null && comment.count > 0) {
                val link = accent
                val summary = comment.replySummary
                Column(Modifier.fillMaxWidth().background(link.copy(alpha = .085f), RoundedCornerShape(12.dp))) {
                    // Keep the preview and footer as separate spatial hover targets.
                    if (comment.preview.isNotEmpty()) Column(Modifier.fillMaxWidth().target(open)
                        .padding(start = 11.dp,end = 11.dp,top = 11.dp,bottom = if (summary == null) 11.dp else 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        comment.preview.take(2).forEach { child ->
                            EmoteText(child.message,child.emotes,15,21,3,author = child.author,
                                authorId = child.mid,mentions = child.mentions,player = player,linkTitles = child.linkTitles,
                                selectable = true,authorIsUploader = child.isUploader(uploaderId))
                            if (child.pictures.isNotEmpty())
                                Pictures(child.pictures,detail = false,comment = true,preview = true)
                        }
                    }
                    if (summary != null) Box(Modifier.fillMaxWidth().heightIn(min = 38.dp).target(open)
                        .padding(horizontal = 11.dp),contentAlignment = Alignment.CenterStart) {
                        Text("$summary  ›",color = link,fontSize = 15.sp)
                    }
                }
            }
        }
    }
    PlayerPanelDivider()
}

internal enum class BulletOutline { NONE, STYLE, VIP_GRADIENT }

internal fun bulletOutline(ink: BulletInk, link: Boolean, strokeHalfDp: Int): BulletOutline = when {
    strokeHalfDp <= 0 -> BulletOutline.NONE
    link -> BulletOutline.STYLE
    ink.gradient -> BulletOutline.VIP_GRADIENT
    ink.colored -> BulletOutline.NONE
    else -> BulletOutline.STYLE
}

// Paint the outline from the same shaped glyphs as the fill. Scrolling only
// translates the layer and does not measure or lay out a second copy.
@Composable
internal fun BulletText(text: String, font: Float, opacity: Float, style: DanmakuStyle,
                        modifier: Modifier = Modifier, link: Boolean = false, fallback: Boolean = false,
                        ink: BulletInk = BulletInk()) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val color = if (link) Color(0xFF80CCFF) else ink.foreground(Color(style.fill.argb))
    val outline = bulletOutline(ink, link, style.strokeHalfDp)
    BasicText(text,modifier = modifier.drawBehind {
        if (outline != BulletOutline.NONE) layout?.let {
            val stroke = Stroke(width = style.strokeDp.dp.toPx() * 2f,join = StrokeJoin.Round)
            when (outline) {
                BulletOutline.VIP_GRADIENT -> drawText(it,brush = vipOutline,alpha = opacity,drawStyle = stroke)
                BulletOutline.STYLE -> drawText(it,color = Color(style.outline.argb).copy(alpha = opacity),drawStyle = stroke)
                BulletOutline.NONE -> Unit
            }
        }
    },onTextLayout = { layout = it },maxLines = if (fallback) 2 else 1,softWrap = fallback,
        overflow = TextOverflow.Visible,
        style = TextStyle(color = color.copy(alpha = opacity),fontWeight = FontWeight.Bold,
            fontSize = font.sp,lineHeight = if (fallback) (font*1.25f).sp else androidx.compose.ui.unit.TextUnit.Unspecified))
}

@Composable
private fun BulletTimeLabel(text: String, millis: Long, links: BulletLinks?, font: Float,
                            opacity: Float, style: DanmakuStyle, jump: () -> Unit) {
    val label = "弹幕跳转到 $text"
    val group = remember { SpatialHoverEffectGroup.obtain() }
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val spatial = remember { SpatialBuild.isSpatialPlatform() }
    val hit = if (links == null) Modifier.clickable(onClick = jump) else {
        val id = remember(links,millis) { Any() }
        DisposableEffect(links,id) {
            onDispose { links.labels.remove(id) }
        }
        // Keep the press on the canvas even when the label moves during a tap.
        Modifier.onGloballyPositioned { coordinates ->
            if (links.labels[id]?.first !== coordinates) links.labels[id] = coordinates to millis
        }.semantics {
            role = Role.Button
            onClick { jump(); true }
        }
    }
    Box {
        val highlight = if (spatial && !hovered)
            Modifier.spatialHoverEffectGroup(group.behavior(SpatialHoverEffectGroup.Behavior.Responder))
                .spatialHoverEffect { hover -> alpha(if (hover.isActive) 1f else 0f) }
        else Modifier.graphicsLayer { alpha = if (hovered) 1f else 0f }
        Spacer(Modifier.matchParentSize().then(highlight)
            .background(Color.White.copy(alpha = .32f),RoundedCornerShape(8.dp)))
        BulletText(text,font,opacity,style,link = true,modifier = Modifier.semantics { contentDescription = label }
            .spatialHoverEffectGroup(group.behavior(SpatialHoverEffectGroup.Behavior.Trigger))
            .spatialHoverEffect { _ -> alpha(1f) }
            .hoverable(source).then(hit))
    }
}

private data class PlacedBullet(
    val flight: BulletFlight, val overlay: String, val items: List<OverlayItem>, val linked: Boolean
)

// Isolate the mask within each depth plane so it cannot erase the video or other planes.
private fun Modifier.featherBulletEdges() = graphicsLayer {
    clip = true
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val band = size.width * .06f
    val strip = Size(band, size.height)
    val right = size.width - band
    // Sample the same smoothstep curve as the stereo renderer.
    val ramp = List(9) { i ->
        val t = i / 8f
        Color.White.copy(alpha = t * t * (3f - 2f * t))
    }
    val fadeIn = Brush.horizontalGradient(ramp, endX = band)
    val fadeOut = Brush.horizontalGradient(ramp.asReversed(), startX = right, endX = size.width)
    onDrawWithContent {
        drawContent()
        drawRect(fadeIn, size = strip, blendMode = BlendMode.DstIn)
        drawRect(fadeOut, topLeft = Offset(right, 0f), size = strip, blendMode = BlendMode.DstIn)
    }
}

@Composable
internal fun BulletLayer(player: Playback, bullets: List<Bullet>, chat: List<Comment>,
                         opacity: Float, font: Float, lines: Int,travel: Int,windowFocused: Boolean,spatial: Boolean,
                         links: BulletLinks?, style: DanmakuStyle) {
    val liveBatch = remember(chat) {
        chat.map { item -> Bullet(item.arrival,item.message.take(70),item.chatSequence,item.emotes,item.ink) }
    }
    val data = if (player.live) liveBatch else bullets
    if (data.isEmpty() || opacity <= 0f) return
    val density = LocalDensity.current
    val px = with(density) { font.sp.toPx() }
    val emoteSize = with(density) { (px * 1.25f).toDp() }
    val padding = with(density) { 10.dp.toPx() }
    val widths = remember(player,px) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = px; isFakeBoldText = true }
        object : android.util.LruCache<String,Float>(512) {
            override fun create(key: String) = paint.measureText(key)
        }
    }
    var liveClock by remember(player) { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(player,player.playing,liveBatch.lastOrNull()?.ms,travel,windowFocused) {
        if (player.live && player.playing) {
            do {
                liveClock = android.os.SystemClock.elapsedRealtime()
                kotlinx.coroutines.delay(if (windowFocused) 120L else 240L)
            } while (liveClock <= data.last().ms + travel)
        }
    }
    val sync = if (player.live) liveClock else player.position
    val playing = player.playing
    val revision = player.seekRevision
    var frame by remember(player,revision) { mutableLongStateOf(sync) }
    val latestData by rememberUpdatedState(data)
    // Wake before the next position poll, including at higher playback speeds.
    val ahead = ((if (windowFocused) 240 else 480) * player.speed).toInt()
    val near = firstVisibleBullet(data,sync + ahead,BULLET_ENTRY_WINDOW_MS + ahead) >= 0
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toFloat()
        val lineHeight = px * 1.25f + with(density) { (style.spacing + 2f * style.strokeDp).dp.toPx() }
        val topInset = with(density) { (2f + style.strokeDp).dp.toPx() }
        val lanes = lines.coerceIn(1,(constraints.maxHeight*.65f/lineHeight).toInt().coerceAtLeast(1))
        val schedule = remember(player,revision,width,lanes,px,padding,travel) {
            BulletScheduler(width,px,lanes,travel) { b ->
                val overlay = b.text.take(OVERLAY_LENGTH)
                var length = widths.get(overlay) + padding
                if (b.emotes.isNotEmpty()) for (item in overlayItems(b,0L)) {
                    if (item.image != null) length += px * 1.25f - widths.get(overlay.substring(item.range))
                }
                length
            }
        }
        var visible by remember(schedule) { mutableStateOf(emptyList<BulletFlight>()) }
        val running = playing && (near || visible.isNotEmpty())
        LaunchedEffect(schedule,running) {
            if (!running) return@LaunchedEffect
            val timer = BulletClock(sync,android.os.SystemClock.uptimeMillis())
            while (true) {
                withFrameMillis { time ->
                    val now = if (player.live) android.os.SystemClock.elapsedRealtime()
                        else maxOf(frame,timer.advance(time,player.position,player.speed))
                    frame = now
                    visible = schedule.advance(latestData,now)
                }
            }
        }
        if (visible.isEmpty()) return@BoxWithConstraints
        val planes = Array(if (spatial) bulletDepthsDp.size else 1) { mutableListOf<PlacedBullet>() }
        val duration = if (player.live || !player.ready) 0L else player.duration
        for (flight in visible) key(flight) {
            val b = flight.bullet
            val overlay = b.text.take(OVERLAY_LENGTH)
            val items = remember(duration) { overlayItems(b,duration) }
            val linked = items.any { it.time != null }
            planes[bulletPlane(b.rowKey,spatial,linked)].add(PlacedBullet(flight,overlay,items,linked))
        }

        // Clip each depth independently. A shared clipping layer can flatten nested spatial offsets.
        val bandHeight = with(density) { (lanes * lineHeight + topInset + px * .3f).toDp() }
        for ((index,entries) in planes.withIndex()) {
            if (entries.isNotEmpty()) key(index) {
                Box(Modifier.fillMaxWidth().height(bandHeight)
                    .zOffset { bulletDepthsDp[index].dp.toPx() }.featherBulletEdges()) {
                    for ((flight,overlay,items,linked) in entries) key(flight) {
                        val b = flight.bullet
                        val lane = flight.lane
                        val base = Modifier.wrapContentWidth(Alignment.Start,unbounded = true)
                        // Place links at their actual layout coordinates so the spatial hit box follows the text.
                        // Plain messages only move their drawing layer and never create a full-screen target.
                        val motion = if (linked) base.layout { measurable, constraints ->
                            val child = measurable.measure(constraints)
                            layout(child.width,child.height) {
                                val x = flight.x(frame,width,child.width.toFloat(),travel)
                                child.placeWithLayer(x.roundToInt(),(lane * lineHeight + topInset).roundToInt())
                            }
                        } else base.graphicsLayer {
                                translationX = flight.x(frame,width,size.width,travel)
                                translationY = lane * lineHeight + topInset
                            }
                        val modifier = motion.padding(horizontal = 5.dp)
                        if (items.isEmpty()) {
                            BulletText(overlay,font,opacity,style,modifier,ink = b.ink)
                        } else {
                            Row(modifier,verticalAlignment = Alignment.CenterVertically) {
                                @Composable fun segment(text: String, time: VideoTime? = null) {
                                    if (text.isEmpty()) return
                                    if (time == null) {
                                        BulletText(text,font,opacity,style,ink = b.ink)
                                    } else BulletTimeLabel(text,time.millis,links,font,opacity,style) {
                                        if (!player.locked && time.millis <= player.duration)
                                            player.seek(time.millis)
                                    }
                                }
                                var start = 0
                                items.forEach { item ->
                                    segment(overlay.substring(start,item.range.first))
                                    val label = overlay.substring(item.range)
                                    if (item.image == null) segment(label,item.time)
                                    else {
                                        var failed by remember(item.image) { mutableStateOf(false) }
                                        if (failed) BulletText(label,font*.44f,opacity,style,fallback = true,ink = b.ink)
                                        else FocusImage(item.image,label,Modifier.size(emoteSize),
                                            alpha = opacity,onError = { failed = true })
                                    }
                                    start = item.range.last + 1
                                }
                                segment(overlay.substring(start))
                            }
                        }
                    }
                }
            }
        }
    }
}
