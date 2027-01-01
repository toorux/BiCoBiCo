package ink.tooru.bicobico.content

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.windows.BasicAlertDialog
import androidx.compose.ui.res.painterResource
import ink.tooru.bicobico.R
import ink.tooru.bicobico.data.*
import kotlinx.coroutines.*

internal val loginUpgradeColor @Composable get() = if (primary.red > .5f) Color(0xFFFFBA72) else Color(0xFF9B4B00)

@Composable
internal fun LoginUpgradeDialog(account: Account, id: Long, login: () -> Unit) {
    var visible by remember(account,id) { mutableStateOf(account.shouldPromptLoginUpgrade(id)) }
    if (!visible) return
    BasicAlertDialog(onDismissRequest = { visible = false }) {
        LaunchedEffect(account,id) { account.markLoginUpgradeShown(id) }
        Column(Modifier.width(440.dp).themeSurface().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(painterResource(R.drawable.ic_person_fill),null,
                Modifier.size(48.dp).background(pink.copy(.12f),CircleShape).padding(10.dp),tint = pink)
            Text("登录方式已升级",color = primary,fontSize = 24.sp,fontWeight = FontWeight.Bold)
            Text("为了获得更稳定的播放和推荐体验，建议重新登录当前账号。也可以稍后在「我的」中完成。",
                color = secondary,fontSize = 17.sp,lineHeight = 25.sp,textAlign = TextAlign.Center)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp),horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("稍后再说",modifier = Modifier.weight(1f)) { visible = false }
                Action("重新登录",true,modifier = Modifier.weight(1f)) {
                    visible = false
                    login()
                }
            }
        }
    }
}

@Composable
private fun QrLogin(account: Account, cancel: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var qr by remember(attempt) { mutableStateOf<Bitmap?>(null) }
    var status by remember(attempt) { mutableStateOf("正在获取二维码…") }
    var remaining by remember(attempt) { mutableIntStateOf(0) }
    var active by remember(attempt) { mutableStateOf<Scan?>(null) }
    LaunchedEffect(attempt) {
        try {
            val scan = account.begin()
            active = scan
            val timer = launch {
                while (true) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    remaining = scan.secondsLeft(now)
                    if (remaining == 0) break
                    delay((scan.deadline - now - 1) % 1000 + 1)
                }
            }
            val done = try {
                withTimeoutOrNull(scan.deadline - android.os.SystemClock.elapsedRealtime()) {
                    qr = withContext(Dispatchers.Default) { qrBitmap(scan.url) }
                    status = "请用哔哩哔哩手机客户端扫码"
                    while (true) {
                        val left = scan.deadline - android.os.SystemClock.elapsedRealtime()
                        if (left <= 0) break
                        // Skip ticks occupied by an in-flight poll. Respect explicit server waits.
                        delay(if (scan.retryMs > 1000) scan.retryMs else (left - 1) % 1000 + 1)
                        when (account.poll(scan)) {
                            ScanStatus.Waiting -> status = if (scan.interrupted) "连接中断，正在重试…" else "请用哔哩哔哩手机客户端扫码"
                            ScanStatus.Confirm -> {
                                qr = null
                                status = if (scan.interrupted) "已扫码，正在恢复连接…" else "已扫码，请在手机上确认登录"
                            }
                            ScanStatus.Expired -> break
                            ScanStatus.Done -> return@withTimeoutOrNull true
                        }
                    }
                    false
                }
            } finally { timer.cancel() }
            if (done == true) return@LaunchedEffect
            status = "二维码已过期，请刷新"
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            status = when (e) {
                is AuthFailure, is EndpointWait -> e.message.orEmpty()
                is ServiceError -> if (e.status == -105) "账号需要进一步验证" else "扫码登录失败，请刷新二维码"
                else -> "无法获取扫码授权，请稍后重试"
            }
        } finally {
            active?.let(account::cancelScan)
            active = null
            qr = null
            remaining = 0
        }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) {
        qr?.let { Image(it.asImageBitmap(), "哔哩哔哩登录二维码", Modifier.size(280.dp)) }
        Text(status, color = primary, fontSize = 21.sp)
        Text("剩余有效时间 ${remaining} 秒", color = secondary, fontSize = 18.sp,
            modifier = Modifier.semantics { contentDescription = "剩余有效时间 ${remaining} 秒" })
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Action("取消", onClick = cancel)
            RefreshButton("刷新二维码") {
                active?.let(account::cancelScan)
                attempt++
            }
        }
    }
}

@Composable
private fun HomePlaybackSettings(account: Account) {
    DropdownSetting("首页推荐算法来源",account.recommendationSource,RecommendationSource.entries,{ it.label },
        hint = "切换后重新加载首页。游客或移动授权不可用时使用网页推荐。",
        change = account::updateRecommendationSource)
    Setting("打开播放器时隐藏主窗口",account.autoHideHome,
        hint = "关闭播放器后自动恢复主窗口",change = account::updateAutoHideHome)
    if (!account.autoHideHome) {
        Setting("播放时自动模糊主窗口",account.autoBlurHome,change = account::updateAutoBlurHome)
    }
    Setting("视频卡片中的 UP 主名称可点击",account.clickableAuthors,
        hint = if (account.clickableAuthors) "点击卡片中的 UP 主名称打开个人空间" else "关闭后名称不可聚焦也不可点击",
        change = account::updateClickableAuthors)
    Setting("启动时自动刷新首页",account.refreshHomeOnStart,
        hint = if (account.refreshHomeOnStart) "启动时获取新推荐" else "启动时优先显示上次的推荐",
        change = account::updateRefreshHomeOnStart)
    Setting("下拉刷新保留旧内容",account.keepHomeOnRefresh,
        hint = "开启后，新推荐排在旧内容前面。关闭后，刷新将替换首页推荐，向下滚动继续加载。",
        change = account::updateKeepHomeOnRefresh)
    Setting("我的页面默认打开播放历史",account.myPageHistory,
        hint = if (account.myPageHistory) "进入「我的」时先显示播放历史" else "进入「我的」时先显示个人空间",
        change = account::updateMyPageHistory)
}

@Composable
internal fun MyPage(account: Account, recent: List<Clip>, feed: Boolean, open: (Clip) -> Unit,
                    settings: Boolean, showSettings: (Boolean) -> Unit) {
    val user = account.user
    var about by remember(user?.id, feed) { mutableStateOf(false) }
    var loggingIn by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (account.checking) { Notice("正在检查登录状态…"); return }
    LaunchedEffect(account.revision) { loggingIn = false }
    var target by remember(user?.id) {
        mutableStateOf(Destination(when {
            account.openProfileAfterLogin -> Shelf.PROFILE
            settings -> Shelf.SETTINGS
            account.myPageHistory -> Shelf.HISTORY
            else -> Shelf.PROFILE
        }))
    }
    var back by remember(user?.id) { mutableStateOf<Destination?>(null) }
    if (loggingIn) { Login(account) { loggingIn = false }; return }
    var switching by remember { mutableStateOf(false) }
    if (account.openProfileAfterLogin) SideEffect {
        showSettings(false)
        account.profileOpened()
    }
    if (switching) {
        AccountSwitcher(account,close = { switching = false },login = { loggingIn = true })
        return
    }
    @Composable
    fun loginPrompt() {
        Column(Modifier.fillMaxSize(),horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp,Alignment.CenterVertically)) {
            Icon(painterResource(R.drawable.ic_person_fill),null,Modifier.size(46.dp),tint = secondary)
            if (account.accounts.users.isNotEmpty()) {
                Text("当前未登录",color = primary,fontSize = 20.sp)
                Action("切换账号",true) { switching = true }
            } else Text("请先登录",color = primary,fontWeight = FontWeight.Bold,fontSize = 23.sp)
            account.problem?.let { Text(it,color = secondary,fontSize = 16.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (account.problem != null) RefreshButton("重试登录") { scope.launch { account.restore() } }
                Action("登录",true) { loggingIn = true }
            }
        }
    }
    if (feed) {
        if (user == null) loginPrompt() else DynamicPage(account,user,open)
        return
    }
    val requiresLogin = (if (target.shelf == Shelf.HISTORY) account.historyUser else user) == null && target.shelf != Shelf.SETTINGS && target.shelf != Shelf.LOCAL
    fun select(shelf: Shelf) {
        about = false
        showSettings(shelf == Shelf.SETTINGS)
        target = Destination(shelf)
        back = null
    }
    Row(Modifier.fillMaxSize().padding(24.dp,18.dp),horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.width(222.dp).fillMaxHeight().background(primary.copy(.045f),RoundedCornerShape(26.dp))
            .padding(10.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val selected = target.shelf == Shelf.PROFILE
            Row(Modifier.fillMaxWidth().then(
                if (selected) Modifier.background(selectedSurface,RoundedCornerShape(20.dp))
                else Modifier.target(RoundedCornerShape(20.dp)) { select(Shelf.PROFILE) }
            ).padding(10.dp,14.dp),verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (user == null) {
                    Icon(painterResource(R.drawable.ic_person_fill),null,
                        Modifier.size(50.dp).background(primary.copy(.08f),CircleShape).padding(12.dp),tint = secondary)
                } else FocusImage(user.face,null,Modifier.size(50.dp).clip(CircleShape),contentScale = ContentScale.Crop)
                Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(user?.name ?: "未登录",color = primary,fontWeight = FontWeight.Bold,fontSize = 19.sp,
                        maxLines = 1,overflow = TextOverflow.Ellipsis)
                    Text(if (user == null) "个人空间" else "UID ${user.id}",color = secondary,fontSize = 13.sp,maxLines = 1)
                }
            }
            Box(Modifier.fillMaxWidth()) {
                var expanded by remember { mutableStateOf(false) }
                Action("切换账号",modifier = Modifier.fillMaxWidth(),trailingIcon = { DropdownArrow(expanded) }) {
                    expanded = true
                }
                if (expanded) QuickAccountMenu(account,{ expanded = false }) { loggingIn = true }
            }
            if (user != null && account.needsLoginUpgrade(user.id)) {
                Column(Modifier.fillMaxWidth().background(loginUpgradeColor.copy(.10f),RoundedCornerShape(18.dp))
                    .padding(10.dp),horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("登录方式已升级",color = loginUpgradeColor,fontSize = 15.sp)
                    Action("重新登录",modifier = Modifier.fillMaxWidth()) { loggingIn = true }
                }
            }
            @Composable fun row(shelf: Shelf,icon: Int) {
                val active = target.shelf == shelf || shelf == Shelf.SETTINGS && target.shelf == Shelf.BLOCKED
                val tint = if (active) pink else primary
                Row(Modifier.fillMaxWidth().height(44.dp)
                    .choiceTarget(active,RoundedCornerShape(20.dp)) { select(shelf) }.padding(horizontal = 14.dp),verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(icon),null,Modifier.size(20.dp),tint = tint)
                    Text(shelf.label,Modifier.weight(1f),color = tint,fontSize = 17.sp)
                    if (shelf == Shelf.MESSAGES && account.showBadge && account.unreadCount > 0)
                        Text(if (account.unreadCount > 99) "99+" else account.unreadCount.toString(),color = Color.White,
                            fontSize = 13.sp,modifier = Modifier.background(pink,RoundedCornerShape(14.dp)).padding(7.dp,2.dp))
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(3.dp)) {
                row(Shelf.MESSAGES,R.drawable.ic_message)
                row(Shelf.HISTORY,R.drawable.ic_playback_speed)
                row(Shelf.FAVORITES,R.drawable.ic_star)
                row(Shelf.LATER,R.drawable.ic_list_bulleted)
                row(Shelf.SERIES,R.drawable.ic_film)
                Spacer(Modifier.padding(10.dp,6.dp).fillMaxWidth().height(1.dp).background(primary.copy(.09f)))
                row(Shelf.FOLLOWING,R.drawable.ic_person_fill)
                row(Shelf.FANS,R.drawable.ic_person_fill)
                row(Shelf.LOCAL,R.drawable.ic_player_play)
            }
            row(Shelf.SETTINGS,R.drawable.ic_playback_settings)
        }
        Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (about) {
                AboutPage(account) { about = false }
                return@Column
            }
            if (target.shelf == Shelf.PROFILE && user != null) {
                CreatorPage(account,user.id,null,open)
                return@Column
            }
            var refresh by remember(target) { mutableIntStateOf(0) }
            val control = rememberRefreshControl()
            Row(Modifier.fillMaxWidth().height(52.dp),verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                back?.let { parent -> BackButton { target = parent; back = null } }
                Text(target.title,color = primary,fontWeight = FontWeight.Bold,fontSize = 26.sp,
                    modifier = Modifier.weight(1f),maxLines = 1,overflow = TextOverflow.Ellipsis)
                if (target.shelf == Shelf.HISTORY && account.historyUser != null) {
                    val hint = if (!account.syncProgress) "同步已关闭，新进度仅保存在本机" else account.syncIssue
                    if (hint != null) Text(hint,color = secondary,fontSize = 15.sp,maxLines = 1,
                        modifier = Modifier.widthIn(max = 420.dp),overflow = TextOverflow.Ellipsis)
                }
                if (!requiresLogin && target.shelf != Shelf.SETTINGS) RefreshButton(onClick = control::refresh)
            }
            if (requiresLogin) {
                loginPrompt()
                return@Column
            }
            PullRefresh(enabled = target.shelf != Shelf.SETTINGS,control = control,refresh = { refresh++ }) {
            key(target,if (target.shelf == Shelf.MESSAGES) 0 else refresh) {
            when (target.shelf) {
            Shelf.SETTINGS -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                AppearanceOptions(account.textHomeTabs, account::updateTextHomeTabs)
                Text("播放与通知",color = secondary,fontSize = 16.sp)
                Column(Modifier.fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(22.dp))
                    .padding(18.dp,10.dp)) {
                    val syncIssue = account.syncIssue
                    Setting("同步播放进度",account.syncProgress,
                        hint = when {
                            syncIssue != null -> null
                            account.syncProgress -> "在其他设备上继续播放"
                            else -> "新进度仅保存在本机"
                        },change = account::enableProgress)
                    if (syncIssue != null) Text(syncIssue,Modifier.padding(horizontal = 4.dp),color = pink,fontSize = 14.sp)
                    Spacer(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(1.dp).background(primary.copy(.07f)))
                    HomePlaybackSettings(account)
                    Spacer(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(1.dp).background(primary.copy(.07f)))
                    Setting("我的消息角标",account.showBadge,change = account::setBadge)
                }
                Text("网络",color = secondary,fontSize = 16.sp)
                NetworkSettings()
                Text("隐私",color = secondary,fontSize = 16.sp)
                Row(Modifier.fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(22.dp)).target(RoundedCornerShape(22.dp)) {
                    back = target
                    target = Destination(Shelf.BLOCKED)
                }.padding(18.dp),verticalAlignment = Alignment.CenterVertically) {
                    Text("黑名单",color = primary,fontSize = 17.sp,modifier = Modifier.weight(1f))
                    SettingHint("管理已拉黑的用户  ›")
                }
                AccountSettings(account) { switching = true }
                Text("应用",color = secondary,fontSize = 16.sp)
                AboutEntry { about = true }
            }
            Shelf.MESSAGES -> Messages(account, open, refresh) { account.inboxVersion++ }
            Shelf.LOCAL -> LocalGrid(recent, open)
            else -> LibraryContent(account, target, false, open,refreshId = refresh,recent = recent) { back = target; target = it }
            }
            }
            }
        }
    }
}

@Composable
private fun NetworkSettings() {
    Column(Modifier.fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(22.dp))
        .padding(18.dp,10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var options by remember { mutableStateOf(NetworkCompatibility.options) }
        fun save(next: NetworkOptions) {
            NetworkCompatibility.save(next)
            options = next
        }
        Setting("智能网络兼容",options.enabled,hint = "连接失败时尝试其他地址，保留播放器原有线路选择。") {
            save(options.copy(enabled = it))
        }
        if (options.enabled) {
            DropdownSetting("备用 DNS",options.backup,BackupDns.entries,{ it.label },
                hint = "自动模式按需向阿里、腾讯查询站点域名。选择「仅系统」可停用公共 DNS 回退。",
                hintMark = "!") {
                save(options.copy(backup = it))
            }
            Setting("优先 IPv4",options.ipv4First,hint = "IPv6 不稳定时可开启。") {
                save(options.copy(ipv4First = it))
            }
        }
    }
}

@Composable
internal fun Login(account: Account, cancel: () -> Unit) {
    var sms by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action("扫码登录", !sms) { sms = false }
            Action("手机验证码", sms) { sms = true }
        }
        if (!account.supportsMobile) {
            Text(ink.tooru.bicobico.data.LOGIN_UNAVAILABLE, color = primary)
            Action("取消", onClick = cancel)
            return@Column
        }
        key(sms) {
            if (sms) SmsLogin(account, cancel) else QrLogin(account,cancel)
        }
    }
}

@Composable
private fun historyDeletion(account: Account, onDeleted: (Clip) -> Unit = {}): (Entry) -> Unit {
    val revision = account.revision
    val context = LocalContext.current
    val storage = viewingPreferences(account.historyId)
    var selected by remember(revision) { mutableStateOf<Entry?>(null) }
    selected?.let { entry ->
        val clip = requireNotNull(entry.clip)
        val guest = account.historyId == 0L
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        BasicAlertDialog(onDismissRequest = { if (!busy) selected = null }) {
            Column(Modifier.width(424.dp).themeSurface().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(if (guest) "删除本机记录？" else "删除观看历史？",
                    color = primary,fontSize = 23.sp,fontWeight = FontWeight.Bold)
                Text(clip.title,color = primary,fontSize = 18.sp,maxLines = 2,overflow = TextOverflow.Ellipsis)
                Text(when {
                    guest -> "这条记录来自游客模式，将删除这台设备上的观看记录和进度。"
                    clip.live -> "将同时删除 B 站和本机的直播间观看记录。"
                    clip.episode > 0 || clip.season > 0 -> "将删除 B 站的本季观看记录，并清除本机该季各集的进度。"
                    else -> "将删除 B 站的观看记录，并清除本机该视频所有分 P 的进度。"
                },color = secondary,fontSize = 17.sp,lineHeight = 24.sp)
                if (error.isNotEmpty()) Text(error,color = pink,fontSize = 16.sp)
                Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Action("取消",enabled = !busy,modifier = Modifier.weight(1f)) { selected = null }
                    Action(if (busy) "正在删除…" else "确认删除",true,!busy,Modifier.weight(1f)) {
                        if (busy) return@Action
                        busy = true
                        error = ""
                        scope.launch {
                            try {
                                val prefs = context.getSharedPreferences(storage,0)
                                val deleted = account.progress.deleteHistory(entry,prefs,revision)
                                onDeleted(deleted)
                                selected = null
                            } catch (e: Exception) { error = e.readable() }
                            finally { busy = false }
                        }
                    }
                }
            }
        }
    }
    return { selected = it }
}

@Composable
private fun LocalGrid(recent: List<Clip>, open: (Clip) -> Unit) {
    val account = LocalAccount.current
    val delete = historyDeletion(account)
    val hidden = account.hidden
    val cards = remember(recent,hidden) {
        recent.filterNot { it.key in hidden || "mid:${it.mid}" in hidden }.distinctBy { it.key }
    }
    if (cards.isEmpty()) Column(Modifier.fillMaxSize().verticalScroll(refreshScroll())) {
        Notice("在这台设备上看过的视频和直播会出现在这里")
    } else LazyVerticalGrid(GridCells.Adaptive(232.dp), state = refreshGrid(), horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        items(cards,key = { it.key }) { c ->
            CoverCard(c,deleteHistory = { delete(Entry(c.title,c.author,c.cover,c)) }) { open(c) }
        }
    }
}

@Composable
internal fun LibraryContent(account: Account, target: Destination, videosOnly: Boolean, open: (Clip) -> Unit,
                            filter: PostFilter = PostFilter.ALL, onAuthors: (List<Post>) -> Unit = {},
                            creatorAvatar: String = "", refreshId: Int = 0, recent: List<Clip> = emptyList(), visit: (Destination) -> Unit) {

    val visitUser = LocalCreator.current
    val dynamic = target.shelf == Shelf.FEED || target.shelf == Shelf.SPACE
    var later by remember(target,account.revision) { mutableStateOf(LaterFilter()) }
    val cache = remember(account,target) { if (dynamic) account.dynamicPages.cached(target) else null }
    var entries by remember(target,later,account.revision) { mutableStateOf(cache?.entries.orEmpty()) }
    val postIndex = remember(target) { PageIndex<Entry,String> { it.post?.id } }
    var next by remember(target,later,account.revision) { mutableStateOf(cache?.next) }
    var request by remember(target,refreshId,later,account.revision) { mutableIntStateOf(0) }
    var loading by remember(target,refreshId,later,account.revision) { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(target,refreshId,request,later,account.revision) {
        loading = true
        error = null
        message = null
        val cursor = if (request == 0) null else next
        suspend fun fetch(): Page = if (dynamic) {
            account.dynamicPages.load(target,cursor,refreshId > 0 || request > 0) { account.library(target,cursor) }
        } else account.library(target,cursor,later)
        try {
            val page = fetch()
            message = page.notice
            val previous = if (cursor == null) emptyList() else entries
            entries = when (target.shelf) {
                Shelf.SPACE -> mergeSpace(previous + page.entries)
                Shelf.LATER -> (previous + page.entries).distinctBy { it.clip?.bvid }
                Shelf.FEED -> postIndex.append(previous,page.entries)
                else -> if (cursor == null) page.entries else entries + page.entries
            }
            if (target.shelf == Shelf.FEED) onAuthors(page.entries.mapNotNull { it.post })
            next = page.next
            if (dynamic) {
                Diagnostics.record(if (cursor == null) AppEvent.FEED_READY else AppEvent.FEED_APPEND)
                if (next == null) Diagnostics.record(AppEvent.FEED_END)
            }
        } catch (e: Exception) {
            error = e.readable()
            if (e is FeedLimited && entries.isEmpty()) entries = e.preview?.entries.orEmpty()
            message = when {
                !dynamic || entries.isEmpty() -> null
                e is FeedLimited -> "${e.reason}，已保留列表，请稍后刷新"
                cursor == null -> "更新失败，已保留上次的动态"
                else -> null
            }
            if (cursor == null && entries.isEmpty()) next = null
            if (cursor == null && dynamic && entries.isNotEmpty()) error = null
        } finally { loading = false }
    }
    if (!videosOnly && (target.shelf == Shelf.FEED || target.shelf == Shelf.SPACE)) {
        val cards = remember(entries,creatorAvatar) {
            if (creatorAvatar.isBlank()) entries else entries.map { entry ->
                val post = entry.post
                if (post != null && post.avatar.isBlank()) entry.copy(post = post.copy(avatar = creatorAvatar)) else entry
            }
        }
        Column(Modifier.fillMaxSize()) {
            message?.let { Text(it,Modifier.padding(10.dp,6.dp),color = secondary,fontSize = 15.sp) }
            Box(Modifier.weight(1f)) {
                if (cards.isEmpty() && loading && message != null) return@Box
                PostFeed(account,cards,loading,error,next,target.shelf == Shelf.SPACE,filter,refreshId,open) {
                    if (!loading) {
                        loading = true
                        request++
                    }
                }
            }
        }
        return
    }
    val scope = rememberCoroutineScope()
    var removing by remember { mutableLongStateOf(0L) }
    var confirming by remember { mutableLongStateOf(0L) }
    var actionError by remember { mutableStateOf("") }
    val delete = if (target.shelf == Shelf.HISTORY) historyDeletion(account) { deleted ->
        entries = entries.filterNot { it.clip?.sameHistoryRecord(deleted) == true }
    } else null
    // Merge for display only. The next cursor and the accumulated pages always refer to the server.
    val display = if (target.shelf == Shelf.HISTORY) {
        val hasMore = next != null || (loading && entries.isEmpty())
        remember(entries,recent,hasMore) { mergeViewingHistory(entries,recent,hasMore) }
    } else entries
    val hidden = account.hidden
    val visible = remember(display,hidden,videosOnly,target.shelf) {
        display.filter { entry ->
            if (entry.clip == null) !videosOnly
            else target.shelf == Shelf.LATER || (entry.clip.key !in hidden && "mid:${entry.clip.mid}" !in hidden)
        }
    }
    val grid = refreshGrid()
    val end = if (dynamic) rememberFeedPageEnd(grid, visible.size, refreshId)
        else rememberPageEnd(grid, visible.size, refreshId)
    LazyVerticalGrid(GridCells.Adaptive(if (target.shelf == Shelf.SERIES) 156.dp else 232.dp), state = grid,
        modifier = if (dynamic) end.scrollModifier else Modifier, verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        if (target.shelf == Shelf.LATER) item(span = { GridItemSpan(maxLineSpan) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("全部",!later.unfinished) { later = later.copy(unfinished = false) }
                Action("未看完",later.unfinished) { later = later.copy(unfinished = true) }
                Action(if (later.ascending) "最早添加" else "最近添加") { later = later.copy(ascending = !later.ascending) }
            }
        }
        items(visible,contentType = { it.clip != null }) { item ->
            if (item.clip != null)
                CoverCard(item.clip, remove = if (target.shelf == Shelf.LATER) ({
                    entries = entries.filterNot { it.clip?.aid == item.clip.aid }
                }) else null,deleteHistory = delete?.let { action -> { action(item) } }) { open(item.clip) }
            else Column(Modifier.fillMaxWidth().semantics {
                if (item.destination?.shelf == Shelf.SPACE) contentDescription = "打开用户主页 ${item.title}"
            }.target {
                item.clip?.let(open)
                item.destination?.let { if (it.shelf == Shelf.SPACE) visitUser(it.id) else visit(it) }
            }.padding(10.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                val person = target.shelf in listOf(Shelf.FANS,Shelf.FOLLOWING,Shelf.BLOCKED)
                if (item.image.isNotBlank()) ListImage(item.image,
                    if (person) Modifier.size(70.dp).clip(CircleShape) else Modifier.fillMaxWidth()
                        .aspectRatio(16f / 9).clip(RoundedCornerShape(18.dp)), if (person) 160 else 640)
                Text(item.title, fontSize = 19.sp, color = primary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(item.subtitle, fontSize = 16.sp, color = secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (target.shelf == Shelf.BLOCKED && item.destination != null) {
                    val mid = item.destination.id
                    if (confirming == mid) {
                        if (actionError.isNotEmpty()) Text(actionError,color = pink,fontSize = 15.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Action("取消",enabled = removing == 0L) { confirming = 0 }
                            Action("确认移出",true,removing == 0L) {
                                removing = mid
                                scope.launch {
                                    try {
                                        account.relation(mid,6)
                                        entries = entries.filterNot { it.destination?.id == mid }
                                        confirming = 0
                                    } catch (e: Exception) { actionError = e.readable() }
                                    finally { removing = 0 }
                                }
                            }
                        }
                    } else Action("移出黑名单",enabled = removing == 0L) { confirming = mid; actionError = "" }
                }
            }
        }
        item(key = end.key, span = { GridItemSpan(maxLineSpan) }) {
            when {
                loading -> Notice("正在加载…")
                error != null -> Notice(error!!) { request++ }
                next != null -> end.LoadMore(request, if (videosOnly && visible.isEmpty()) "继续查找视频" else "加载更多") {
                    loading = true
                    request++
                }
                entries.isEmpty() && target.shelf == Shelf.SPACE -> Notice("还没有动态")
                videosOnly && entries.none { it.clip != null } -> Notice("已加载的动态中没有视频")
                visible.isEmpty() -> Notice("暂无内容")
            }
        }
    }
}
