package ink.tooru.bicobico.content

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.foundation.tooltip
import ink.tooru.bicobico.R
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.disableSpatialHoverEffect
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.spatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.tween as hoverTween
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import ink.tooru.bicobico.data.*
import kotlinx.coroutines.CancellationException

internal val primary @Composable get() = PicoTheme.colorScheme.labelPrimary
internal val panelBacking @Composable get() = if (primary.red > .5f) Color.Black.copy(.90f) else Color.White.copy(.92f)
internal val secondary @Composable get() = PicoTheme.colorScheme.labelSecondary

@Composable
internal fun RefreshButton(label: String = "刷新", enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(
        onClick = onClick, enabled = enabled, shape = CircleShape,
        modifier = Modifier.clip(CircleShape).tooltip(text = label),
        size = IconButtonDefaults.iconButtonSize(if (LocalPlayerBar.current) 56.dp else LocalHomeScale.current.control(38.dp)),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = primary.copy(alpha = .10f), contentColor = primary
        )
    ) {
        Icon(painterResource(R.drawable.ic_refresh), label, Modifier.size(if (LocalPlayerBar.current) 26.dp else 19.dp))
    }
}

@Composable
internal fun DropdownArrow(expanded: Boolean, tint: Color = secondary) {
    Icon(painterResource(R.drawable.ic_chevron_down),null,
        Modifier.size(18.dp).rotate(if (expanded) 180f else 0f),tint = tint)
}

@Composable
internal fun Action(label: String, selected: Boolean = false, enabled: Boolean = true,
                    modifier: Modifier = Modifier, trailingIcon: (@Composable () -> Unit)? = null,
                    onClick: () -> Unit) {
    Button(onClick = onClick, modifier = modifier.clip(RoundedCornerShape(30.dp)).semantics { this.selected = selected }, enabled = enabled, shape = RoundedCornerShape(30.dp),
        size = ButtonDefaults.buttonSize(minWidth = 62.dp, height = LocalHomeScale.current.control(40.dp)),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) selectedSurface else primary.copy(alpha = .10f),
            contentColor = if (selected) pink else primary
        )) {
        if (trailingIcon == null) Text(label, fontSize = 16.sp, maxLines = 1)
        else Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, fontSize = 16.sp, maxLines = 1)
            trailingIcon()
        }
    }
}

internal val selectedSurface @Composable get() = PicoTheme.colorScheme.lightenHover

private val homeTabs = listOf(
    Channel.HOME to R.drawable.ic_nav_home,
    Channel.LIVE to R.drawable.ic_nav_live,
    Channel.SERIES to R.drawable.ic_nav_television,
    Channel.CINEMA to R.drawable.ic_film,
    Channel.FEED to R.drawable.ic_nav_users
)

@Composable
private fun HomeNavItem(channel: Channel?, icon: Int, active: Boolean, modifier: Modifier,
                        navScale: Float, textTabs: Boolean, click: () -> Unit) {
    val label = channel?.label ?: "搜索"
    if (textTabs) {
        Box(modifier.choiceTarget(active, CircleShape, click), contentAlignment = Alignment.Center) {
            if (channel == null) Icon(painterResource(icon), label, Modifier.size(25.dp * navScale), tint = primary)
            else Text(label, fontSize = 20.sp * navScale, color = primary, maxLines = 1)
        }
        return
    }
    val group = remember { SpatialHoverEffectGroup.obtain() }
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val tint = if (active) pink else primary
    val responder = Modifier.spatialHoverEffectGroup(group.behavior(SpatialHoverEffectGroup.Behavior.Responder))
    Box(modifier.clip(CircleShape)
        .background(if (active) selectedSurface else Color.Transparent)
        .semantics { selected = active }
        .spatialHoverEffectGroup(group.behavior(SpatialHoverEffectGroup.Behavior.Trigger))
        .spatialHoverEffect { alpha(1f) }
        .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = click),
        contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), label, Modifier.size(25.dp * navScale).then(responder).spatialHoverEffect { state ->
            val show = state.isActive || hovered || focused
            animation(hoverTween(durationMillis = 180)) {
                offset(x = 0.dp, y = if (show) (-8).dp * navScale else 0.dp)
                scale(if (show) .86f else 1f)
            }
        }, tint = tint)
        Text(label, Modifier.offset(y = 11.dp * navScale).clearAndSetSemantics { }.then(responder)
            .spatialHoverEffect { state ->
                val show = state.isActive || hovered || focused
                animation(hoverTween(durationMillis = 180)) { alpha(if (show) 1f else 0f) }
            }, fontSize = 13.sp * navScale, lineHeight = 16.sp * navScale,
            fontWeight = FontWeight.Medium, color = tint, maxLines = 1)
    }
}

// One shape for the persistent selection and the system hover mask. Avoid a second
// translucent highlight when the pointer moves over an already selected control.
@Composable
internal fun Modifier.choiceTarget(active: Boolean, shape: androidx.compose.ui.graphics.Shape,
                                   click: () -> Unit): Modifier = clip(shape)
    .background(if (active) selectedSurface else Color.Transparent)
    .semantics { selected = active }
    .spatialHoverEffect(enabled = !active)
    .clickable(role = Role.Button,onClick = click)

internal fun Modifier.target(click: () -> Unit) = target(RoundedCornerShape(12.dp),click)

internal fun Modifier.target(shape: androidx.compose.ui.graphics.Shape, click: () -> Unit) =
    clip(shape).spatialHoverEffect().clickable(role = Role.Button, onClick = click)

// Leave space inside the hover outline so a text glyph never touches a clipped corner.
internal fun Modifier.textTarget(click: () -> Unit) =
    target(RoundedCornerShape(7.dp),click).padding(horizontal = 5.dp)

internal fun Throwable.readable(): String {
    if (this is CancellationException) throw this
    Diagnostics.record(AppEvent.failure(this))
    return when (this) {
        is SignedOut -> "请先在「我的」登录"
        is FeedLimited -> message.orEmpty()
        is ServiceError -> message.orEmpty()
        is java.io.IOException -> "网络连接失败，请检查网络"
        else -> "内容暂时无法加载"
    }
}

@Composable
internal fun Notice(text: String, retry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(text, color = secondary, fontSize = 19.sp)
        if (retry != null) RefreshButton("重试", onClick = retry)
    }
}

internal class Feed {
    var cinema by mutableStateOf(CinemaCategory.ALL)
    var filters by mutableStateOf<Map<String,String>>(emptyMap())
    var group by mutableStateOf(LIVE_HOME)
    var groups by mutableStateOf<Map<String,List<Clip>>>(emptyMap())
    var following by mutableStateOf<List<Clip>>(emptyList())
    var recommendationIndex = 0
    var homeBoundary by mutableIntStateOf(0)
    var firstPageFromWeb by mutableStateOf(false)
    var savedHome: HomeRecommendations? = null
    var sort by mutableStateOf(SeriesSort.HOT)
    var days by mutableStateOf(emptyList<AirDay>())
    var date by mutableStateOf("")
    val state = LazyGridState()
    var cards by mutableStateOf<List<Clip>>(emptyList())
    var pendingScrollToTop by mutableStateOf(false)
    var page by mutableIntStateOf(1)
    var refresh by mutableIntStateOf(0)
    var error by mutableStateOf<String?>(null)
    var finished by mutableStateOf(false)
    var loaded by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun HomePage(account: Account, historyVersion: Int, navigation: HomeNavigation,
                      hidden: Boolean = false,
                      showPlayer: () -> Unit, browse: (WatchFeed) -> Unit, open: (Clip) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val homeScale = remember(maxWidth) { HomeScale(maxWidth) }
    val context = LocalContext.current
    val storage = viewingPreferences(account.historyId)
    val prefs = remember(storage) { context.getSharedPreferences(storage, Context.MODE_PRIVATE) }
    val recent = remember(historyVersion, prefs) { prefs.localViewingHistory() }
    val homeState = remember(account.revision) { navigation.homeState(account.revision) }
    val channel = if (account.openProfileAfterLogin) Channel.MINE else homeState.selectedChannel
    if (account.openProfileAfterLogin) SideEffect {
        homeState.selectedChannel = Channel.MINE
        homeState.season = null
        navigation.search = null
    }
    LaunchedEffect(account) { if (account.checking) account.restore() }
    LaunchedEffect(account.revision, account.showBadge, account.inboxVersion) {
        if (!account.showBadge || account.user == null) return@LaunchedEffect
        var failures = 0
        while (true) {
            try { account.inboxCounts = account.unreadByInbox(); failures = 0 }
            catch (e: Exception) {
                e.readable()
                if (e is SignedOut || e is ServiceError && e.cause !is java.io.IOException || ++failures >= 2) break
            }
            kotlinx.coroutines.delay(90000)
        }
    }
    LaunchedEffect(homeState) {
        if (homeState.initialized) return@LaunchedEffect
        homeState.initialized = true
        navigation.search = null
        account.reloadPreferences()
        if (account.user != null) try { account.enrich() } catch (e: Exception) { e.readable() }
    }
    val section = if (channel == Channel.HOME) homeState.recommendationTab else channel
    val zone = homeState.rankZone.takeIf { section == Channel.RANK }
    val feed = if (zone == null) homeState.feed(section,account.recommendationSource)
        else homeState.rankFeeds.getOrPut(zone) { Feed() }
    val control = key(section,feed) { rememberRefreshControl() }
    val search = if (account.openProfileAfterLogin) null else navigation.search
    val searching = search != null
    val inspect: (Clip) -> Unit = { clip ->
        if (!clip.live && (clip.season > 0 || clip.episode > 0)) homeState.season = clip else open(clip)
    }
    val maskClip = navigation.playingClip?.takeIf { !account.autoHideHome && account.autoBlurHome && !navigation.homeMaskDismissed }
    val showNavigation = maskClip == null && !hidden && !navigation.homeHidden
    val upgradeId = account.user?.id?.takeIf { account.needsLoginUpgrade(it) }
    var relogin by remember(account,account.revision) { mutableStateOf(false) }
    if (relogin) {
        HomeContent(homeScale) { Login(account) { relogin = false } }
        return@BoxWithConstraints
    }
    val themeGuide = rememberThemeGuide()
    if (showNavigation && navigation.playingClip == null) {
        if (themeGuide.visible) ThemeGuideDialog(themeGuide)
        else if (upgradeId != null) LoginUpgradeDialog(account,upgradeId) { relogin = true }
    }
    val textTabs = account.textHomeTabs
    val navScale = homeScale.navigationFactor
    val tabGap = 4.dp * navScale
    val inset = (if (textTabs) 8.dp else 6.dp) * navScale
    val barHeight = 64.dp * navScale
    val tabWidth = (if (textTabs) 72.dp else 64.dp) * navScale
    val barWidth = tabWidth * (homeTabs.size + 1) + tabGap * homeTabs.size + inset * 2
    val top = -barHeight - 24.dp * navScale
    if (showNavigation) Augment(anchor = NormalizedPoint3D.TopFront, alignment = AugmentContentAlignment.TopCenter,
        offset = DpOffset3D(0.dp,top,0.dp),enableMaterialBackground = false,cornerRadius = barHeight / 2) {
        Row(Modifier.height(barHeight).windowMaterial(CircleShape).padding(inset),
            horizontalArrangement = Arrangement.spacedBy(tabGap)) {
            val item = Modifier.width(tabWidth).fillMaxHeight()
            HomeNavItem(null, R.drawable.ic_search, searching, item, navScale, textTabs) {
                homeState.season = null
                navigation.search = if (searching) null else SearchRequest()
            }
            homeTabs.forEach { (tab, icon) ->
                val selected = !searching && channel == tab
                HomeNavItem(tab, icon, selected, item, navScale, textTabs) {
                    if (selected && homeState.season != null) homeState.season = null
                    else if (selected) control.reselect() else {
                        homeState.season = null
                        navigation.search = null
                        homeState.selectedChannel = tab
                    }
                }
            }
        }
    }
    val mine = !searching && channel == Channel.MINE
    if (showNavigation) Augment(anchor = NormalizedPoint3D.TopFront, alignment = AugmentContentAlignment.TopCenter,
        offset = DpOffset3D(barWidth / 2 + 12.dp * navScale + barHeight / 2, top, 0.dp),
        enableMaterialBackground = false, cornerRadius = barHeight / 2) {
        Box(Modifier.size(barHeight),contentAlignment = Alignment.Center) {
            var accountMenu by remember(account.revision) { mutableStateOf(false) }
            Box(Modifier.fillMaxSize().windowMaterial(CircleShape).clip(CircleShape)
                .background(if (mine) selectedSurface else Color.Transparent)
                .semantics { selected = mine }.spatialHoverEffect(enabled = !mine)
                .combinedClickable(role = Role.Button,onLongClickLabel = "切换账号",
                    onLongClick = { if (!account.checking) accountMenu = true }) {
                if (mine && homeState.season != null) homeState.season = null
                else if (mine) control.reselect()
                else {
                    homeState.season = null
                    navigation.search = null
                    homeState.selectedChannel = Channel.MINE
                }
            },contentAlignment = Alignment.Center) {
                val user = account.user
                if (user == null) Icon(painterResource(R.drawable.ic_person_fill),"我的",Modifier.size(28.dp * navScale),tint = primary)
                else FocusImage(user.face,if (upgradeId != null) "我的，建议重新登录" else "我的",Modifier.size(46.dp * navScale).clip(CircleShape),
                    placeholder = painterResource(R.drawable.bili_default_avatar),
                    error = painterResource(R.drawable.bili_default_avatar),contentScale = ContentScale.Crop)
            }
            if (accountMenu) QuickAccountMenu(account,{ accountMenu = false }) { relogin = true }
            if (upgradeId != null)
                Spacer(Modifier.align(Alignment.BottomEnd).zIndex(1f).zOffset { 12.dp.toPx() }
                    .padding(bottom = 9.dp * navScale,end = 9.dp * navScale)
                    .size(11.dp * navScale).background(Color(0xFFFFA347),CircleShape))
            if (account.showBadge && account.unreadCount > 0)
                Text(if (account.unreadCount>99) "99+" else account.unreadCount.toString(),
                    color = Color.White,fontSize = 13.sp * navScale,modifier = Modifier.align(Alignment.TopEnd)
                        .zIndex(1f).zOffset { 12.dp.toPx() }
                        .padding(top = 6.dp * navScale,end = 5.dp * navScale).background(PicoTheme.colorScheme.error,CircleShape)
                        .padding(6.dp * navScale,2.dp * navScale))
        }
    }
    HomeContent(homeScale) {
        // PICO resolves spatial hover separately from Compose pointer hit testing.
        val backdrop = if (maskClip == null) Modifier else Modifier
            .disableSpatialHoverEffect(true)
            .focusProperties { canFocus = false }
            .blur(16.dp)
            .clearAndSetSemantics {}
        Box(Modifier.fillMaxSize().then(backdrop)) {
            // Keep the originating search, filters and scroll position without placing its targets.
            val detail = homeState.season
            Box(Modifier.fillMaxSize().layout { measurable, constraints ->
                val page = measurable.measure(constraints)
                layout(page.width,page.height) { if (detail == null) page.place(0,0) }
            }) {
                if (search != null) key(account.revision,search) {
                    val searches = context.getSharedPreferences(viewingPreferences(account.recommendationId),0)
                    SearchPage(account,searches,inspect,search) { navigation.search = null }
                } else HomeSection(section,feed,control,account,recent,inspect,navigation.playingClip?.title,showPlayer,
                    zone, { homeState.rankZone = it },
                    browse = { cards ->
                        val firstKey = feed.state.layoutInfo.visibleItemsInfo.firstOrNull { it.contentType == section }?.key
                        val first = cards.indexOfFirst { it.key == firstKey }.coerceAtLeast(0)
                        val cursor = if (section == Channel.HOME) feed.recommendationIndex else feed.loaded + 1
                        browse(WatchFeed(section,account.revision,cursor,cards.drop(first),prefs))
                    }) {
                    homeState.season = null
                    homeState.recommendationTab = it
                }
            }
            if (detail != null) SeasonPage(account,detail,prefs,historyVersion,open) { homeState.season = null }
        }
        if (maskClip != null) PlaybackMask(maskClip,showPlayer) { navigation.homeMaskDismissed = true }
    }
}

@Composable
private fun PlaybackMask(clip: Clip, showPlayer: () -> Unit, dismiss: () -> Unit) {
    val preview = rememberPreviewFocus(clip.key)
    Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) {
        // Block input to the grid without making the whole window a dismissal target.
        Box(Modifier.matchParentSize().background(panelBacking.copy(alpha = .55f))
            .pointerInput(Unit) { awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { it.consume() }
            } })
        Column(Modifier.width(372.dp).background(panelBacking,RoundedCornerShape(30.dp)).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.fillMaxWidth().height(189.dp).clip(RoundedCornerShape(16.dp)).background(primary.copy(.07f)),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_player_play),null,Modifier.size(54.dp),tint = primary.copy(.18f))
                if (clip.cover.isNotBlank()) VideoCover(clip,preview,Modifier.fillMaxSize().previewFocus(preview)
                    .spatialHoverEffect { _ -> alpha(1f) },960)
            }
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Spacer(Modifier.size(9.dp).background(pink,CircleShape))
                    Text(if (clip.live) "正在直播" else "正在播放",color = pink,fontSize = 17.sp,fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(8.dp))
                Text(clip.title,color = primary,fontWeight = FontWeight.Bold,fontSize = 23.sp,lineHeight = 29.sp,
                    maxLines = 2,overflow = TextOverflow.Ellipsis)
                if (clip.author.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(clip.author,color = secondary,fontSize = 17.sp,maxLines = 1,overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                    Button(onClick = showPlayer,shape = CircleShape,
                        size = ButtonDefaults.buttonSize(minWidth = 168.dp,height = 52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = pink,contentColor = panelBacking.copy(alpha = 1f))) {
                        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(painterResource(R.drawable.ic_player_play),null,Modifier.size(20.dp))
                            Text("继续观看",fontSize = 18.sp,fontWeight = FontWeight.Medium)
                        }
                    }
                    Button(onClick = dismiss,shape = CircleShape,
                        size = ButtonDefaults.buttonSize(minWidth = 148.dp,height = 52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = primary.copy(.08f),contentColor = primary)) {
                        Text("继续浏览",fontSize = 18.sp,fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun NowPlaying(title: String,showPlayer: () -> Unit) {
    Row(Modifier.widthIn(max = 306.dp).height(LocalHomeScale.current.control(40.dp)).background(pink.copy(.10f),CircleShape)
        .target(CircleShape,showPlayer).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(painterResource(R.drawable.ic_player_play),null,Modifier.size(16.dp),tint = pink)
        Text("正在播放",color = pink,fontSize = 15.sp,fontWeight = FontWeight.Medium,maxLines = 1)
        key(title) {
            Text(title,modifier = Modifier.weight(1f,fill = false).basicMarquee(iterations = Int.MAX_VALUE,
                initialDelayMillis = 1200,repeatDelayMillis = 1500,velocity = 34.dp),
                fontSize = 15.sp,color = primary,softWrap = false,maxLines = 1,overflow = TextOverflow.Clip)
        }
    }
}

@Composable
private fun HomeSection(channel: Channel,feed: Feed,control: RefreshControl,account: Account,
                        recent: List<Clip>,open: (Clip) -> Unit,playerTitle: String?,showPlayer: () -> Unit,
                        zone: RankZone?, selectZone: (RankZone) -> Unit,
                        browse: (List<Clip>) -> Unit, selectRecommendation: (Channel) -> Unit) {
    if (channel == Channel.MINE || channel == Channel.FEED) {
        CompositionLocalProvider(LocalRefresh provides control) {
            var settings by remember(channel) { mutableStateOf(false) }
            key(channel,account.revision) {
                MyPage(account,recent,channel == Channel.FEED,open,settings) { settings = it }
            }
        }
        return
    }
    // Wait for the account before choosing its cache, without flashing a network notice.
    if (channel == Channel.HOME && account.checking) return
    val recommendation = channel == Channel.HOME || channel == Channel.HOT || zone != null
    val showLogin = recommendation && !account.checking && account.user == null
    var loggingIn by remember(channel, account.revision) { mutableStateOf(false) }
    if (showLogin && loggingIn) {
        Login(account) { loggingIn = false }
        return
    }
    val timetable = channel == Channel.SERIES && feed.sort == SeriesSort.HOT
    LaunchedEffect(timetable,feed,feed.refresh) {
        if (timetable) try {
            val schedule = Bili.schedule()
            feed.days = schedule
            if (schedule.none { it.date == feed.date }) feed.date = schedule.firstOrNull { it.today }?.date.orEmpty()
        } catch (e: Exception) { e.readable() }
    }
    val live = channel == Channel.LIVE
    val cinema = channel == Channel.CINEMA
    val followed = live && feed.group == LIVE_FOLLOWED
    LaunchedEffect(feed,feed.refresh,feed.group) {
        if (live && feed.group == LIVE_HOME && account.user != null) {
            try { feed.following = account.followedLive(1).items } catch (e: Exception) { e.readable() }
        }
    }
    val homePrefs = if (channel == Channel.HOME) {
        LocalContext.current.getSharedPreferences(viewingPreferences(account.recommendationId),Context.MODE_PRIVATE)
    } else null
    val cacheKey = remember(channel,feed) { account.homeCacheKey }
    val pageIndex = remember(channel,feed) { channel.cardIndex() }
    LaunchedEffect(channel, feed, feed.page, feed.refresh) {
        if (feed.loaded == feed.page) return@LaunchedEffect
        feed.error = null
        try {
            if (homePrefs != null && feed.page == 1 && feed.refresh == 0) {
                val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    HomeRecommendations.decode(homePrefs.getString(cacheKey,null))
                }
                if (saved != null) {
                    feed.savedHome = saved
                    feed.cards = saved.cards
                    feed.recommendationIndex = saved.nextIndex
                    feed.firstPageFromWeb = saved.fromWeb
                    if (!account.refreshCachedHome) {
                        feed.loaded = 1
                        Diagnostics.record(AppEvent.HOME_CACHE)
                        Diagnostics.record(AppEvent.HOME_READY)
                        return@LaunchedEffect
                    }
                }
            }
            feed.loading = true
            var liveCount: Int? = null
            val items = when {
                zone != null -> account.ranking(zone)
                channel == Channel.HOME -> {
                    val manualRefresh = feed.page == 1 && feed.refresh > 0 && feed.cards.isNotEmpty()
                    val result = if (manualRefresh && account.keepHomeOnRefresh) {
                        fillHomeRefresh(feed.cards,account.hidden,account.feedback,account::homeCards)
                    } else {
                        account.homeCards(homeRequestIndex(feed.page,feed.recommendationIndex),feed.page > 1)
                    }
                    feed.recommendationIndex = result.nextIndex
                    if (feed.page == 1) feed.firstPageFromWeb = result.fromWeb
                    result.cards
                }
                cinema -> account.cinemaPage(feed.cinema,feed.filters,feed.page)
                followed -> account.followedLive(feed.page).also { liveCount = it.count }.items
                live -> {
                    val groups = try { account.liveDirectory() } catch (e: Exception) {
                        e.readable()
                        if (feed.group != LIVE_HOME || e !is java.io.IOException || !e.transient()) throw e
                        kotlinx.coroutines.delay(350)
                        mapOf(LIVE_HOME to Bili.catalog(account,Channel.LIVE))
                    }
                    feed.groups = groups
                    if (feed.group !in groups) feed.group = LIVE_HOME
                    groups[feed.group].orEmpty()
                }
                else -> Bili.catalog(account,channel,feed.page,feed.sort)
            }
            val cards = if (channel == Channel.HOME && feed.page == 1) {
                val refreshed = refreshHomeCards(feed.cards,items,feed.refresh == 0 || account.keepHomeOnRefresh)
                feed.homeBoundary = refreshed.boundary
                refreshed.cards
            } else mergePage(channel,feed.page,feed.cards,items,pageIndex)
            feed.finished = zone != null || items.isEmpty() || (channel != Channel.HOME && feed.page > 1 && cards.size == feed.cards.size) ||
                (live && (!followed || liveCount?.let { cards.size >= it } == true)) || (cinema && items.size < 24)
            feed.cards = cards
            if (feed.page == 1) feed.pendingScrollToTop = true
            feed.loaded = feed.page
            Diagnostics.record(AppEvent.HOME_READY)
        } catch (e: Exception) { feed.error = e.readable() }
        finally { feed.loading = false }
    }

    // The first composition and local read are neither an empty feed nor a network load.
    if (homePrefs != null && feed.refresh == 0 && feed.loaded == 0 &&
        !feed.loading && feed.error == null) return

    fun refresh() { feed.loaded = 0; feed.page = 1; feed.refresh++ }
    fun reset() {
        feed.cards = emptyList()
        feed.error = null
        feed.finished = false
        refresh()
    }
    val hidden = account.hidden
    val feedback = account.feedback
    val cards = remember(feed.cards,hidden,feedback) {
        if (hidden.isEmpty() && feedback.isEmpty()) feed.cards
        else feed.cards.filterNot { it.hiddenFromFeed(hidden,feedback) }
    }
    val boundary = remember(feed,feed.homeBoundary,cards,hidden,feedback) {
        feed.cards.take(feed.homeBoundary).count { !it.hiddenFromFeed(hidden,feedback) }
            .takeIf { it in 1 until cards.size } ?: 0
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(76.dp).padding(horizontal = 32.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            val title = when (channel) {
                Channel.HOT -> "全站热门"
                Channel.RANK -> "分区排行"
                Channel.HOME -> when {
                    account.homeWeb.auth == null -> "游客推荐"
                    feed.firstPageFromWeb -> "网页推荐"
                    account.needsLoginUpgrade(account.recommendationId) -> "上次推荐"
                    else -> "为你推荐"
                }
                Channel.LIVE -> "正在直播"
                Channel.SERIES -> "番剧"
                Channel.CINEMA -> "影视"
                Channel.FEED -> "关注动态"
                else -> channel.label
            }
            Text(title, color = primary, fontWeight = FontWeight.Bold, fontSize = 26.sp)
            when {
                recommendation -> RecommendationTabs(channel, Modifier.weight(1f)) { tab ->
                    if (channel == tab) control.reselect() else selectRecommendation(tab)
                }
                channel == Channel.SERIES -> SeriesTabs(feed.sort, Modifier.weight(1f)) { sort ->
                    feed.sort = sort
                    feed.cards = emptyList()
                    refresh()
                }
                cinema -> CinemaTabs(feed.cinema,Modifier.weight(1f)) {
                    feed.cinema = it
                    feed.filters = emptyMap()
                    reset()
                }
                live -> LiveTabs(feed.groups.keys,feed.group,Modifier.weight(1f)) {
                    feed.group = it
                    val cached = feed.groups[it]
                    if (cached == null || feed.loading) reset()
                    else {
                        feed.cards = cached
                        feed.error = null
                        feed.finished = true
                        feed.loaded = 1
                        feed.page = 1
                        feed.pendingScrollToTop = true
                    }
                }
                else -> Spacer(Modifier.weight(1f))
            }
            if (playerTitle != null) NowPlaying(playerTitle,showPlayer)
            if (channel == Channel.HOME || channel == Channel.HOT) {
                val ready = cards.isNotEmpty() && !feed.loading
                val tint = if (ready) primary else secondary
                Row(Modifier.height(LocalHomeScale.current.control(40.dp)).background(primary.copy(.10f),CircleShape)
                    .then(if (ready) Modifier.target(CircleShape) { browse(cards) } else Modifier)
                    .padding(horizontal = 14.dp),verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(painterResource(R.drawable.ic_playlist_play),null,Modifier.size(20.dp),tint = tint)
                    Text(FEED_TITLE,color = tint,fontSize = 16.sp,fontWeight = FontWeight.Medium)
                }
            }
            if (channel == Channel.HOME) RecommendationSourceButton(account)
            RefreshButton(enabled = !feed.loading, onClick = control::refresh)
            if (showLogin) {
                Button(onClick = { loggingIn = true }, shape = CircleShape,
                    modifier = Modifier.clip(CircleShape),
                    size = ButtonDefaults.buttonSize(minWidth = 80.dp, height = LocalHomeScale.current.control(40.dp)),
                    colors = ButtonDefaults.buttonColors(containerColor = pink, contentColor = Color.White)) {
                    Text("登录", fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        if (cinema && feed.cinema != CinemaCategory.FOLLOW)
            Box(Modifier.padding(horizontal = 32.dp)) {
                CinemaFilters(account,feed.cinema,feed.filters,feed.refresh) { feed.filters = it; reset() }
            }
        Row(Modifier.fillMaxSize()) {
            if (zone != null) RankSidebar(zone, select = {
                if (it == zone) control.reselect() else selectZone(it)
            }) {
                Image(painterResource(it.logo), contentDescription = null, modifier = Modifier.size(32.dp))
            }
            key(feed) {
                PullRefresh(enabled = !feed.loading,control = control,refreshing = feed.loading && feed.page == 1 && feed.refresh > 0,
                    refresh = ::refresh) {
                    if (cards.isEmpty() && (feed.cards.isEmpty() || feed.finished)) {
                        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                            Notice(feed.error ?: when {
                                    feed.loading -> "正在获取内容…"
                                    followed -> "关注的主播暂未开播"
                                    cinema && feed.cinema == CinemaCategory.FOLLOW -> "还没有追剧，打开影片即可添加"
                                    cinema -> "没有符合条件的影片，试试其他筛选条件"
                                    else -> "暂无内容"
                                },
                                if (feed.error != null) control::refresh else null)
                        }
                    } else {
                        RefreshViewport(feed.state)
                        // Commit the new item keys before dropping the old first-visible anchor.
                        if (feed.pendingScrollToTop) SideEffect {
                            feed.state.requestScrollToItem(0)
                            feed.pendingScrollToTop = false
                        }
                        val end = rememberPageEnd(feed.state, cards.size, feed.refresh)
                        val cardWidth = when (channel) {
                            Channel.SERIES, Channel.CINEMA -> 147.dp
                            Channel.HOT -> 430.dp
                            Channel.RANK -> if (zone?.seasonType != 0) 147.dp else 430.dp
                            else -> 230.dp
                        }
                        if (homePrefs != null) {
                            val gap = with(LocalDensity.current) { 12.dp.roundToPx() }
                            val limit by remember(feed,gap) { derivedStateOf {
                                val layout = feed.state.layoutInfo
                                val size = layout.visibleItemsInfo.firstOrNull { it.contentType == Channel.HOME }?.size
                                if (size == null) 0 else twoScreenCount(layout.viewportSize.width,
                                    layout.viewportSize.height,size.width,size.height,gap)
                            } }
                            LaunchedEffect(feed,cards,limit,feed.firstPageFromWeb) {
                                if (limit <= 0 || cards.isEmpty()) return@LaunchedEffect
                                val first = cards.take(limit)
                                val snapshot = HomeRecommendations(first,feed.recommendationIndex,feed.firstPageFromWeb)
                                if (snapshot == feed.savedHome || (feed.page > 1 && first == feed.savedHome?.cards)) return@LaunchedEffect
                                val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                    snapshot.encode()
                                }
                                homePrefs.edit().putString(cacheKey,json).apply()
                                feed.savedHome = snapshot
                            }
                        }
                        LazyVerticalGrid(GridCells.Adaptive(cardWidth), state = feed.state,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 8.dp, bottom = 36.dp)) {
                            if (feed.error != null && feed.page == 1) item(span = { GridItemSpan(maxLineSpan) }) {
                                Notice(feed.error.orEmpty(),control::refresh)
                            }
                            if (live && feed.group == LIVE_HOME && feed.following.isNotEmpty())
                                item(key = "on-air", span = { GridItemSpan(maxLineSpan) }) {
                                    LiveFollowing(feed.following.filterNot { "mid:${it.mid}" in account.hidden || it.key in account.hidden },open)
                                }
                            if (timetable && feed.days.isNotEmpty()) item(key = "calendar", span = { GridItemSpan(maxLineSpan) }) {
                                SeriesCalendar(feed.days, feed.date, { feed.date = it }, open)
                            }
                            if (boundary > 0) {
                                items(cards.subList(0,boundary), key = { it.key }, contentType = { channel }) { c ->
                                    CoverCard(c) { open(c) }
                                }
                                item(key = "home-last-read") {
                                    LastReadCard(control::refresh)
                                }
                            }
                            items(cards.subList(boundary,cards.size), key = { it.key }, contentType = { channel }) { c ->
                                if (channel == Channel.HOT || (channel == Channel.RANK && c.season == 0L)) PopularCard(c) { open(c) }
                                else CoverCard(c) { open(c) }
                            }
                            item(key = end.key, span = { GridItemSpan(maxLineSpan) }) {
                                when {
                                    feed.error != null && feed.page > 1 -> Notice(feed.error.orEmpty()) { feed.refresh++ }
                                    feed.loading && feed.page > 1 -> Notice("正在加载…")
                                    !feed.finished && !feed.loading && feed.error == null && feed.loaded == feed.page ->
                                        end.LoadMore(feed.page) {
                                            feed.loading = true
                                            feed.page++
                                        }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// Official /x/v2/region/index logos use legacy IDs, separate from ranking RIDs.
private val RankZone.logo: Int get() = when (this) {
    RankZone.ALL -> R.drawable.rank_all
    RankZone.ANIME -> R.drawable.rank_anime
    RankZone.DOMESTIC -> R.drawable.rank_domestic
    RankZone.ANIMATION -> R.drawable.rank_animation
    RankZone.MUSIC -> R.drawable.rank_music
    RankZone.DANCE -> R.drawable.rank_dance
    RankZone.GAME -> R.drawable.rank_game
    RankZone.KNOWLEDGE -> R.drawable.rank_knowledge
    RankZone.TECH -> R.drawable.rank_tech
    RankZone.SPORTS -> R.drawable.rank_sports
    RankZone.CAR -> R.drawable.rank_car
    RankZone.FOOD -> R.drawable.rank_food
    RankZone.ANIMAL -> R.drawable.rank_animal
    RankZone.KICHIKU -> R.drawable.rank_kichiku
    RankZone.FASHION -> R.drawable.rank_fashion
    RankZone.ENTERTAINMENT -> R.drawable.rank_entertainment
    RankZone.FILM -> R.drawable.rank_film
    RankZone.DOCUMENTARY -> R.drawable.rank_documentary
    RankZone.MOVIE -> R.drawable.rank_movie
    RankZone.TV -> R.drawable.rank_tv
    RankZone.VARIETY -> R.drawable.rank_variety // 综艺 has no logo of its own. Use 放映厅.
}

@Composable
private fun RecommendationSourceButton(account: Account) {
    var expanded by remember { mutableStateOf(false) }
    val source = account.recommendationSource
    val label = "切换推荐来源，当前为${source.label}"
    Box {
        IconButton(onClick = { expanded = true },shape = CircleShape,
            modifier = Modifier.clip(CircleShape).tooltip(text = label),
            size = IconButtonDefaults.iconButtonSize(LocalHomeScale.current.control(38.dp)),
            colors = IconButtonDefaults.iconButtonColors(containerColor = primary.copy(.10f),contentColor = primary)) {
            Icon(painterResource(R.drawable.ic_recommend_source),label,Modifier.size(21.dp))
        }
        if (expanded) PanelMenu({ expanded = false }) {
            Column(Modifier.width(166.dp)) {
                RecommendationSource.entries.forEach { option ->
                    Choice(option.label,source == option) {
                        expanded = false
                        account.updateRecommendationSource(option)
                    }
                }
            }
        }
    }
}

@Composable
private fun PopularCard(c: Clip, open: () -> Unit) = VideoCardWithMenu(c) { menuSlot ->
    val preview = rememberPreviewFocus(c.key)
    val coverShape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().height(122.dp).videoCardScale(preview, scale = 1.035f),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxHeight().aspectRatio(16f/9).previewFocus(preview).videoCardTarget(coverShape, open)
            .background(primary.copy(.06f),coverShape)) {
            VideoCover(c,preview,Modifier.fillMaxSize())
            if (c.duration > 0) Text(timeLabel(c.duration),Modifier.align(Alignment.BottomEnd).padding(7.dp)
                .background(Color.Black.copy(.68f),RoundedCornerShape(7.dp)).padding(6.dp,2.dp),
                color = Color.White,fontSize = 14.sp)
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(c.title,Modifier.fillMaxWidth().weight(1f).previewFocus(preview).videoCardTarget(RoundedCornerShape(7.dp), open).padding(horizontal = 5.dp),
                maxLines = 2,overflow = TextOverflow.Ellipsis,
                fontSize = 16.sp,lineHeight = 21.sp,fontWeight = FontWeight.Medium,color = primary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.author,Modifier.fillMaxWidth().videoCardStandalone(preview).cardAuthor(c.mid),fontSize = 14.sp,color = secondary,
                        maxLines = 1,overflow = TextOverflow.Ellipsis)
                    VideoCardStats(c,Modifier.fillMaxWidth().previewFocus(preview).videoCardTarget(RoundedCornerShape(7.dp), open)
                        .padding(start = 5.dp,end = 5.dp,bottom = 5.dp))
                }
                menuSlot()
            }
        }
    }
}

@Composable
private fun VideoCardStats(c: Clip, modifier: Modifier) {
    val published = if (!c.live && c.season == 0L && c.episode == 0L) c.published else 0L
    var time by remember(published) { mutableStateOf(cardPublication(published,System.currentTimeMillis()/1000)) }
    time?.nextChange?.let { next ->
        LaunchedEffect(published,next) {
            kotlinx.coroutines.delay(next * 1000 - System.currentTimeMillis())
            time = cardPublication(published,System.currentTimeMillis()/1000)
        }
    }
    val counts = c.views > 0 || c.danmaku != null
    if (!counts && time == null) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (counts) {
            val plays = "${countLabel(c.views)} 播放"
            val full = c.danmaku?.let { "$plays · ${countLabel(it)} 弹幕" } ?: plays
            val style = PicoTheme.typography.bodyMedium.copy(fontSize = 13.sp)
            val left = Modifier.weight(1f)
            if (time != null && c.danmaku != null) {
                val meter = rememberTextMeasurer()
                BoxWithConstraints(left) {
                    val fits = meter.measure(full,style,softWrap = false).size.width <= constraints.maxWidth
                    Text(if (fits) full else plays,style = style,color = secondary,maxLines = 1,overflow = TextOverflow.Ellipsis)
                }
            } else Text(full,left,style = style,color = secondary,maxLines = 1,overflow = TextOverflow.Ellipsis)
        } else Spacer(Modifier.weight(1f))
        time?.let {
            Text(it.label,Modifier.padding(start = 6.dp),color = secondary,fontSize = 13.sp,maxLines = 1,softWrap = false)
        }
    }
}

private val coverShadow = Brush.verticalGradient(0.48f to Color.Transparent, 1f to Color.Black.copy(0.72f))

@Composable
private fun LastReadCard(refresh: () -> Unit) {
    val shape = RoundedCornerShape(15.dp)
    Column(Modifier.fillMaxWidth().background(primary.copy(.045f),shape).target(shape,refresh),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f/9)
            .background(pink.copy(.10f),RoundedCornerShape(13.dp)),contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_refresh),null,
                Modifier.size(64.dp).background(pink.copy(.14f),CircleShape).padding(14.dp),tint = pink)
        }
        Text("上次看到这",Modifier.padding(top = 16.dp),color = primary,fontSize = 18.sp,fontWeight = FontWeight.Medium)
        Text("点击刷新",Modifier.padding(top = 6.dp,bottom = 16.dp),color = pink,fontSize = 15.sp)
    }
}

@Composable
internal fun CoverCard(c: Clip, remove: (() -> Unit)? = null, deleteHistory: (() -> Unit)? = null,
                       click: () -> Unit) = VideoCardWithMenu(c,remove,deleteHistory) { menuSlot ->
    val preview = rememberPreviewFocus(c.key)
    val cardShape = RoundedCornerShape(15.dp)
    Column(Modifier.fillMaxWidth().videoCardScale(preview).background(primary.copy(.045f),cardShape)) {
        // Cover, title and counters open the same video. Keep the author and menu separate.
        Column(Modifier.fillMaxWidth().previewFocus(preview).videoCardTarget(RoundedCornerShape(13.dp),click)) {
            CoverArtwork(c,preview)
            val text = Modifier.fillMaxWidth().padding(start = 13.dp,end = 9.dp)
            Text(c.title, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = primary,
                maxLines = 2, softWrap = true, overflow = TextOverflow.Ellipsis,
                modifier = text.padding(top = 6.dp).height(44.dp * LocalHomeScale.current.fontAdjustment))
            if (!c.live && c.season == 0L) VideoCardStats(c,text)
        }
        Row(Modifier.fillMaxWidth().videoCardStandalone(preview).padding(start = 8.dp,end = 4.dp,bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).cardAuthor(c.mid),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (c.live && c.face.isNotBlank()) ListImage(c.face,Modifier.size(25.dp).clip(CircleShape),128)
                val byline = if (c.cinema && c.author.endsWith("上映")) c.author.removeSuffix("上映")
                    .replace("年",".").replace("月",".").removeSuffix("日") else c.author
                Text(byline,Modifier.weight(1f,fill = false),color = secondary,maxLines = 1,fontSize = 14.sp,overflow = TextOverflow.Ellipsis)
                if (c.live && c.tag.isNotBlank()) Text(c.tag,Modifier.widthIn(max = 88.dp),color = secondary,
                    fontSize = 13.sp,maxLines = 1,overflow = TextOverflow.Ellipsis)
            }
            menuSlot()
        }
    }
}

@Composable
private fun CoverArtwork(c: Clip, preview: PreviewFocus) {
    val history = c.localHistory || c.historyMs != null
    val shape = RoundedCornerShape(13.dp)
    Box(Modifier.fillMaxWidth().aspectRatio(if (c.season > 0 && !history) .76f else 16f/9).clip(shape)
        .background(primary.copy(alpha = 0.07f))) {
        VideoCover(c,preview,Modifier.fillMaxSize())
        Spacer(Modifier.matchParentSize().background(coverShadow))
        val opening = LocalOpening.current
        val loading by remember(opening,c.key) { derivedStateOf { opening.value == c.key } }
        if (loading) {
            Text("加载中…",color = Color.White,fontSize = 15.sp,modifier = Modifier.align(Alignment.Center)
                .background(Color.Black.copy(alpha = .65f),RoundedCornerShape(12.dp)).padding(12.dp,6.dp))
        }
        val progress = c.historyMs
        if (progress != null && c.duration > 0 && !c.live && progress != 0L) {
            val fraction = if (progress < 0L) 1f else (progress / (1000f*c.duration)).coerceIn(0f,1f)
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(Color.White.copy(.32f))) {
                Spacer(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(pink))
            }
        }
        if (c.season > 0 && c.badge.isNotBlank()) {
            Text(c.badge, color = Color.White, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)
                    .background(SakuraPink.copy(alpha = .90f), RoundedCornerShape(7.dp)).padding(7.dp,3.dp))
        }
        if (!history && !c.live && c.season == 0L && c.episode == 0L) {
            if (c.duration > 0) Text(timeLabel(c.duration),color = Color.White,fontSize = 14.sp,
                maxLines = 1,modifier = Modifier.align(Alignment.BottomEnd).padding(9.dp,7.dp))
        } else Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(9.dp,7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (c.live && !history) Text(c.audience.takeIf { it.isNotBlank() }?.let { "$it 人看过" } ?: "${countLabel(c.views)} 人气", color = Color.White, fontSize = 14.sp, maxLines = 1)
            if (progress != null && progress != 0L && !c.live)
                Text(if (progress < 0) "已看完" else "看到 ${timeLabel(progress/1000)}",
                    color = Color.White,fontSize = 14.sp,maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(when {
                history && c.live -> "直播间"
                history && c.duration > 0 -> timeLabel(c.duration)
                history -> ""
                c.season > 0 -> c.tag
                c.duration == 0L && !c.live && c.episode == 0L -> ""
                c.live -> "● 直播中"
                c.episode > 0 -> c.author
                else -> timeLabel(c.duration)
            }, color = if (c.live) Color(0xFFFFB3CA) else Color.White, fontSize = 14.sp, maxLines = 1) // design-style: fixed-figma-color BiCoBiCo screenshot livecheck.png · live status
        }
    }
}

@Composable
private fun SeriesCalendar(days: List<AirDay>, date: String, select: (String) -> Unit, open: (Clip) -> Unit) {
    val day = days.firstOrNull { it.date == date } ?: days.first()
    Column(Modifier.fillMaxWidth(),verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("追番时间表",color = primary,fontWeight = FontWeight.Bold,fontSize = 19.sp)
            days.forEach { d ->
                val weekday = if (d.today) "今天" else listOf("周日","周一","周二","周三","周四","周五","周六","周日")
                    .getOrNull(d.weekday).orEmpty()
                Action("${d.date} $weekday",day.date == d.date) { select(d.date) }
            }
        }
        if (day.entries.isEmpty()) Text("当天暂无更新",color = secondary,fontSize = 16.sp)
        else key(day.date) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                items(day.entries,key = { it.clip.key }) { entry ->
                    val clip = entry.clip
                    val preview = rememberPreviewFocus(clip.key)
                    val cardShape = RoundedCornerShape(14.dp)
                    val coverShape = RoundedCornerShape(13.dp)
                    val card = Modifier.width(140.dp).then(
                        if (entry.released) Modifier.previewFocus(preview, respondSelf = true).videoCardScaleTarget(preview, cardShape) { open(clip) }
                        else Modifier.clip(cardShape)
                    ).background(primary.copy(.045f), cardShape)
                    Column(card) {
                        Box(Modifier.fillMaxWidth().aspectRatio(.76f).clip(coverShape)) {
                            VideoCover(clip,preview,Modifier.fillMaxSize(),384)
                            if ("中配" in clip.title || "中文配音" in clip.title || "国语" in clip.title)
                                Text("中配",Modifier.align(Alignment.TopEnd).padding(6.dp)
                                    .background(Color.Black.copy(.72f),RoundedCornerShape(6.dp)).padding(6.dp,2.dp),
                                    color = Color.White,fontSize = 13.sp)
                            Text(entry.time,Modifier.align(Alignment.BottomStart).padding(8.dp)
                                .background(Color.Black.copy(.67f),RoundedCornerShape(6.dp)).padding(6.dp,2.dp),
                                color = Color.White,fontSize = 14.sp)
                        }
                        Text(clip.title,Modifier.padding(6.dp,4.dp),maxLines = 1,overflow = TextOverflow.Ellipsis,
                            color = primary,fontSize = 15.sp)
                        Text(if (entry.released) clip.author else "待更新 · ${clip.author}",
                            Modifier.padding(start = 6.dp,bottom = 7.dp),maxLines = 1,
                            overflow = TextOverflow.Ellipsis,color = secondary,fontSize = 14.sp)
                    }
                }
            }
        }
        Text("人气榜",color = primary,fontWeight = FontWeight.Bold,fontSize = 19.sp)
    }
}
