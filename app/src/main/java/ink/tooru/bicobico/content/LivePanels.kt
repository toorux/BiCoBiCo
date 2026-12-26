package ink.tooru.bicobico.content

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.TextFieldDefaults
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.tooltip
import ink.tooru.bicobico.R
import ink.tooru.bicobico.data.*
import ink.tooru.bicobico.player.Playback
import kotlinx.coroutines.launch

@Composable
internal fun LiveDanmakuPanel(
    clip: Clip,
    player: Playback?,
    chat: List<Comment>,
    roomError: String?,
    onReconnect: () -> Unit
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var dismissSignal by remember { mutableIntStateOf(0) }
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press) {
                                focus.clearFocus()
                                keyboard?.hide()
                                dismissSignal++
                            }
                        }
                    }
                }
        ) {
            val listState = rememberLazyListState()
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                reverseLayout = true,
                contentPadding = PaddingValues(top = 8.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)
            ) {
                // Keep the newest message pinned at the bottom while scrolling upward.
                item(key = "live-edge") { Spacer(Modifier.height(1.dp)) }
                if (roomError != null) {
                    item(key = "live-error") {
                        LiveStatusCapsule("$roomError · 点击重连", clickable = onReconnect)
                    }
                } else if (chat.isEmpty()) {
                    item(key = "live-empty") {
                        LiveStatusCapsule("等待新的直播弹幕…")
                    }
                }
                items(chat.asReversed(), key = { it.chatSequence }) { comment ->
                    LiveDanmakuCapsule(comment)
                }
            }
        }
        LiveDanmakuComposerCapsule(clip, player, dismissSignal)
    }
}

@Composable
private fun LiveStatusCapsule(text: String, clickable: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(18.dp)
    val base = Modifier.floatingChatCapsule(shape)
        .then(if (clickable != null) Modifier.spatialHoverEffect().clickable(role = Role.Button, onClick = clickable) else Modifier)
        .padding(horizontal = 13.dp, vertical = 8.dp)
    Row(base, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Spacer(Modifier.size(6.dp).clip(CircleShape).background(if (clickable != null) SakuraPink else secondary.copy(.6f)))
        Text(text, color = secondary, fontSize = 13.5.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun LiveDanmakuCapsule(comment: Comment) {
    // 22dp avatar + 8dp equal top/start inset => 19dp concentric corner radius.
    val shape = RoundedCornerShape(19.dp)
    val authorColor = if (comment.vip) SakuraPink else accent
    val hasAvatar = comment.avatar.isNotBlank()
    Row(
        Modifier.widthIn(max = 352.dp).floatingChatCapsule(shape)
            .padding(start = if (hasAvatar) 8.dp else 13.dp, top = 8.dp, end = 13.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (hasAvatar) {
            Box(Modifier.size(22.dp).clip(CircleShape).avatarTarget(comment.mid)) {
                ListImage(comment.avatar, Modifier.fillMaxSize(), 96)
            }
        }
        val body = remember(comment.message) { comment.message.replace('\r', ' ').replace('\n', ' ').trim() }
        val modifier = if (hasAvatar) Modifier.padding(top = 1.dp) else Modifier
        if (comment.liveStickerUrl.isNotEmpty()) {
            Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (comment.author.isNotBlank()) {
                    Text(comment.author, color = authorColor,
                        fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, lineHeight = 20.sp)
                }
                LiveChatEmote(body, comment.liveStickerUrl, Modifier.size(52.dp))
            }
        } else {
            LiveChatText(comment, body, authorColor, modifier)
        }
    }
}

@Composable
private fun LiveChatEmote(key: String, url: String, modifier: Modifier) {
    var failed by remember(url) { mutableStateOf(false) }
    if (failed) Text(key, modifier, color = secondary, fontSize = 9.sp, maxLines = 1)
    else FocusImage(url, key, modifier, onError = { failed = true })
}

@Composable
private fun LiveChatText(comment: Comment, body: String, authorColor: Color, modifier: Modifier) {
    val annotated = remember(comment.author, authorColor, body, comment.emotes) {
        buildAnnotatedString {
            if (comment.author.isNotBlank()) {
                withStyle(SpanStyle(color = authorColor, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)) {
                    append(comment.author)
                    append("  ")
                }
            }
            val keys = comment.emotes.keys.filter(String::isNotEmpty).sortedByDescending { it.length }
            if (keys.isEmpty()) {
                append(body)
            } else {
                val regex = Regex(keys.joinToString("|") { Regex.escape(it) })
                var cursor = 0
                regex.findAll(body).forEach { match ->
                    if (match.range.first > cursor) append(body.substring(cursor, match.range.first))
                    appendInlineContent(match.value, match.value)
                    cursor = match.range.last + 1
                }
                if (cursor < body.length) append(body.substring(cursor))
            }
        }
    }
    val inlineContent = remember(comment.emotes) {
        if (comment.emotes.isEmpty()) emptyMap()
        else comment.emotes.mapValues { (key, url) ->
            InlineTextContent(Placeholder(20.sp, 20.sp, PlaceholderVerticalAlign.TextCenter)) {
                LiveChatEmote(key, url, Modifier.fillMaxSize())
            }
        }
    }
    BasicText(
        text = annotated,
        style = TextStyle(color = primary, fontSize = 14.5.sp, lineHeight = 20.sp),
        inlineContent = inlineContent,
        modifier = modifier
    )
}

@Composable
private fun LiveDanmakuComposerCapsule(clip: Clip, player: Playback?, dismissSignal: Int) {
    val account = LocalAccount.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val inputFocusRequester = remember { FocusRequester() }
    var draft by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var inputFocused by remember { mutableStateOf(false) }
    var composerOpen by remember { mutableStateOf(false) }
    var pendingIme by remember { mutableStateOf(false) }
    var imeWasVisible by remember { mutableStateOf(false) }
    var hovered by remember { mutableStateOf(false) }
    val ready = player?.ready == true
    val canSend = ready && !sending && draft.isNotBlank()
    val expanded = composerOpen || inputFocused || sending || hovered
    val pillWidth by animateDpAsState(
        targetValue = if (expanded) 360.dp else 156.dp,
        animationSpec = tween(durationMillis = if (expanded) 200 else 160),
        label = "直播弹幕输入条宽度"
    )

    fun collapse() {
        composerOpen = false
        pendingIme = false
        inputFocused = false
        imeWasVisible = false
        hovered = false
    }

    LaunchedEffect(dismissSignal) {
        if (dismissSignal > 0 && !sending) collapse()
    }

    LaunchedEffect(pendingIme) {
        if (pendingIme) {
            withFrameNanos { }
            runCatching { inputFocusRequester.requestFocus() }
            keyboard?.show()
            pendingIme = false
        }
    }

    // Collapse shortly after focus leaves (short delay lets the Send button click fire first).
    LaunchedEffect(composerOpen, inputFocused, pendingIme, sending) {
        if (composerOpen && !inputFocused && !pendingIme && !sending) {
            kotlinx.coroutines.delay(150)
            if (!inputFocused && !sending) collapse()
        }
    }

    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            imeWasVisible = true
        } else if (imeWasVisible && !pendingIme && !sending) {
            focus.clearFocus()
            collapse()
        }
    }

    LaunchedEffect(windowFocused, imeVisible) {
        if (!windowFocused && !imeVisible && !pendingIme && !sending && (composerOpen || inputFocused || hovered)) {
            focus.clearFocus()
            collapse()
        }
    }

    fun submit() {
        if (!canSend) return
        val time = player?.position ?: 0L
        val body = draft.trim()
        sending = true
        scope.launch {
            try {
                account.sendDanmaku(clip, body, time)
                focus.clearFocus()
                keyboard?.hide()
                draft = ""
                collapse()
                result = "弹幕已提交"
            } catch (e: Exception) {
                result = e.readable()
            } finally {
                sending = false
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (result.isNotBlank()) {
            Box(
                Modifier.floatingChatCapsule(CircleShape)
                    .padding(horizontal = 11.dp, vertical = 4.dp)
            ) {
                Text(result, color = SakuraPink, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(
            Modifier.width(pillWidth).height(46.dp)
                .floatingGlassCard(CircleShape)
                .then(
                    if (!expanded) Modifier.spatialHoverEffect().clickable(role = Role.Button) {
                        composerOpen = true
                        pendingIme = true
                    } else Modifier
                )
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Enter -> hovered = true
                                PointerEventType.Move -> if (event.changes.none { it.pressed }) hovered = true
                                PointerEventType.Exit, PointerEventType.Press, PointerEventType.Release -> hovered = false
                            }
                        }
                    }
                }
                .padding(start = if (expanded) 2.dp else 16.dp, end = if (expanded) 5.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (!expanded) {
                Text(
                    draft.ifBlank { "发一条直播弹幕…" },
                    color = if (draft.isBlank()) secondary.copy(alpha = .85f) else primary,
                    fontSize = 14.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                TextField(
                    value = draft,
                    onValueChange = {
                        if (it.codePointCount(0, it.length) <= 20) draft = it.replace('\n', ' ')
                        result = ""
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                        .focusRequester(inputFocusRequester)
                        .onFocusChanged { state ->
                            inputFocused = state.hasFocus
                        }
                        .composerFocus(player),
                    placeholder = {
                        Text(
                            "发一条直播弹幕…",
                            color = secondary.copy(alpha = .85f),
                            fontSize = 14.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Clip
                        )
                    },
                    enabled = !sending,
                    textStyle = TextStyle(color = primary, fontSize = 14.5.sp, lineHeight = 20.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                    singleLine = true,
                    cornerRadius = 23.dp,
                    colors = TextFieldDefaults.textFieldColors(
                        textColor = primary,
                        backgroundColor = Color.Transparent,
                        focusedColor = Color.Transparent,
                        placeholderColor = secondary.copy(alpha = .85f),
                        errorColor = SakuraPink
                    ),
                    clearable = false
                )
                IconButton(
                    onClick = { submit() },
                    shape = CircleShape,
                    enabled = canSend,
                    modifier = Modifier.clip(CircleShape)
                        .semantics { contentDescription = if (sending) "发送中" else "发送弹幕" }
                        .tooltip(text = if (sending) "发送中" else "发送弹幕"),
                    size = IconButtonDefaults.iconButtonSize(36.dp),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = if (canSend) SakuraPink else primary.copy(alpha = .10f),
                        contentColor = if (canSend) Color.White else primary.copy(alpha = .78f)
                    )
                ) {
                    Icon(painterResource(R.drawable.ic_paper_plane_fill), null, Modifier.size(17.dp))
                }
            }
        }
    }
}

@Composable
internal fun LiveLeftPanel(
    clip: Clip,
    data: VideoInfo?,
    actions: VideoActions,
    suggestions: List<Clip>,
    recLoading: Boolean,
    recError: Boolean,
    locked: Boolean,
    onSearchTag: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpen: (Clip) -> Unit
) {
    val account = LocalAccount.current
    val scope = rememberCoroutineScope()
    val title = data?.title.orEmpty().ifBlank { clip.title }
    val avatar = data?.avatar.orEmpty().ifBlank { clip.face }
    var following by remember(clip.mid, account.revision) { mutableStateOf<Boolean?>(null) }
    var followBusy by remember(clip.mid) { mutableStateOf(false) }
    var followNotice by remember(clip.mid) { mutableStateOf("") }
    var introExpanded by remember(clip.key) { mutableStateOf(false) }

    LaunchedEffect(clip.mid, account.revision) {
        followNotice = ""
        if (clip.mid <= 0L || clip.mid == account.user?.id) {
            following = null
            return@LaunchedEffect
        }
        following = try {
            account.creator(clip.mid).following
        } catch (_: Exception) {
            null
        }
    }

    val tags = remember(data?.tags, clip.tag) {
        (data?.tags.orEmpty() + listOfNotNull(clip.tag.takeIf { it.isNotBlank() }))
            .map { it.trim().removePrefix("#") }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(4)
    }

    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Card 1: Compact floating Live Room Info card (zero wasted whitespace).
        Column(
            Modifier.fillMaxWidth().floatingGlassCard(RoundedCornerShape(24.dp))
                .padding(horizontal = 15.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            // Live badge + popularity / category metadata
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier.background(SakuraPink.copy(alpha = .16f), CircleShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Spacer(Modifier.size(6.dp).clip(CircleShape).background(SakuraPink))
                    Text("直播中", color = SakuraPink, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                val meta = listOfNotNull(
                    clip.audience.takeIf { it.isNotBlank() }?.let { if (it.contains("人")) it else "$it 人看过" }
                        ?: clip.views.takeIf { it > 0 }?.let { "${countLabel(it)} 人气" },
                    clip.tag.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, color = secondary, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            // Room title
            Text(
                title,
                color = primary,
                fontSize = 17.5.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Host + compact Follow & Share buttons
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier.weight(1f).author(clip.mid)
                        .semantics { if (clip.mid > 0) contentDescription = "打开主播主页" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (avatar.isNotBlank()) {
                        Box(Modifier.size(32.dp).clip(CircleShape).background(primary.copy(.07f))) {
                            ListImage(avatar, Modifier.fillMaxSize(), 128)
                        }
                    }
                    Text(
                        clip.author.ifBlank { "主播" },
                        color = primary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (clip.mid > 0L && clip.mid != account.user?.id) {
                    val isFollowed = following == true
                    Box(
                        Modifier.height(32.dp).clip(CircleShape)
                            .background(if (isFollowed) primary.copy(alpha = .08f) else SakuraPink, CircleShape)
                            .spatialHoverEffect()
                            .clickable(enabled = !followBusy, role = Role.Button) {
                                followBusy = true
                                followNotice = ""
                                scope.launch {
                                    try {
                                        account.relation(clip.mid, if (isFollowed) 2 else 1)
                                        following = !isFollowed
                                    } catch (e: Exception) {
                                        followNotice = e.readable()
                                    } finally {
                                        followBusy = false
                                    }
                                }
                            }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (isFollowed) "已关注" else "+ 关注",
                            color = if (isFollowed) secondary else Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
                if (clip.cardId.isNotEmpty()) {
                    IconButton(
                        onClick = { actions.previewCard = true },
                        shape = CircleShape,
                        modifier = Modifier.clip(CircleShape)
                            .semantics { contentDescription = "分享直播间" }
                            .tooltip(text = "分享直播间"),
                        size = IconButtonDefaults.iconButtonSize(32.dp),
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = primary.copy(alpha = .08f),
                            contentColor = primary
                        )
                    ) {
                        Icon(painterResource(R.drawable.ic_share), null, Modifier.size(16.dp))
                    }
                }
            }

            if (followNotice.isNotBlank()) {
                Text(followNotice, color = SakuraPink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            if (clip.info.isNotBlank()) {
                Text(
                    clip.info.trim(),
                    color = secondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = if (introExpanded) 8 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable { introExpanded = !introExpanded }
                )
            }

            if (tags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    tags.forEach { tag ->
                        Box(
                            Modifier.heightIn(min = 24.dp).background(primary.copy(alpha = .075f), CircleShape)
                                .target(CircleShape) { onSearchTag(tag) }
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("#$tag", color = secondary, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1)
                        }
                    }
                }
            }
        }

        // Card 2: Floating Related Lives card filling the lower space for one-tap channel switching.
        Column(
            Modifier.weight(1f).fillMaxWidth().floatingGlassCard(RoundedCornerShape(24.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("相关直播", color = primary, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(
                    onClick = onRefresh,
                    shape = CircleShape,
                    modifier = Modifier.clip(CircleShape)
                        .semantics { contentDescription = "刷新相关直播" }
                        .tooltip(text = "刷新相关直播"),
                    size = IconButtonDefaults.iconButtonSize(30.dp),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = Color.Transparent,
                        contentColor = secondary
                    )
                ) {
                    Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(16.dp))
                }
            }
            PullRefresh(refresh = onRefresh) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = refreshList(),
                    contentPadding = PaddingValues(bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (suggestions.isEmpty()) {
                        item {
                            when {
                                recLoading -> Text("正在查找相关直播…", color = secondary, fontSize = 13.5.sp)
                                recError -> Notice("推荐暂不可用") { onRefresh() }
                                else -> Notice("暂无相关直播") { onRefresh() }
                            }
                        }
                    }
                    items(suggestions.take(12), key = { it.key }) { item ->
                        LiveRelatedCard(item, enabled = !locked) { onOpen(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveRelatedCard(clip: Clip, enabled: Boolean, onClick: () -> Unit) {
    val preview = rememberPreviewFocus(clip.key)
    val cardShape = RoundedCornerShape(14.dp)
    val coverShape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth()
            .videoCardScale(preview, scale = 1.03f, enabled = enabled)
            .background(primary.copy(alpha = .055f), cardShape)
            .previewFocus(preview)
            .then(if (enabled) Modifier.videoCardTarget(cardShape, onClick) else Modifier)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.width(102.dp).aspectRatio(1.6f).clip(coverShape)) {
            VideoCover(clip, preview, Modifier.fillMaxSize(), 320)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                clip.title,
                color = primary,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val sub = listOfNotNull(
                clip.author.takeIf { it.isNotBlank() },
                clip.audience.takeIf { it.isNotBlank() }?.let { if (it.contains("人")) it else "$it 人看过" }
                    ?: clip.views.takeIf { it > 0 }?.let { "${countLabel(it)} 人气" }
            ).joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(sub, color = secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
