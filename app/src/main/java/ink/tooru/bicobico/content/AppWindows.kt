package ink.tooru.bicobico.content

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.design.windows.SubwindowPlacement
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.geometry.Rotation3D
import com.pico.spatial.ui.foundation.geometry.RotationAxis3D
import android.app.ActivityManager
import android.view.View
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.util.Log
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import ink.tooru.bicobico.R
import ink.tooru.bicobico.platform.LaunchActivity
import ink.tooru.bicobico.platform.PlayerActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import com.pico.spatial.ui.design.menu.Menu
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.lifecycle.withResumed
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import kotlin.math.roundToInt
import com.pico.spatial.ui.foundation.dsl.*
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.LocalWindowContainerParamsUpdater
import com.pico.spatial.ui.platform.containers.WindowContainerParamsUpdater
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.resize.ContainerResizeType
import com.pico.spatial.ui.platform.resize.ContainerResizeRestriction
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import ink.tooru.bicobico.data.*
import ink.tooru.bicobico.player.PictureRatio
import ink.tooru.bicobico.player.PictureFit
import ink.tooru.bicobico.player.PlayerSize

internal const val DEFAULT_PANEL_TILT_ENABLED = true
internal const val DEFAULT_PANEL_TILT = 25
internal val panelTiltRange = 1..30
internal const val DEFAULT_PLAYER_BAR_TILT = 20
internal val playerBarTiltRange = 0..20

// Earlier versions stored the negative of the displayed tilt magnitude.
internal fun restorePlayerBarTilt(saved: Int) =
    kotlin.math.abs(saved.toLong()).coerceAtMost(playerBarTiltRange.last.toLong()).toInt()

// Each panel turns about the edge next to the video, keeping the gap constant.
internal fun panelRotation(side: SubwindowPlacement, angle: Float): Rotation3D {
    val left = side == SubwindowPlacement.Left
    return Rotation3D(angle,if (left) RotationAxis3D.Y else -RotationAxis3D.Y,
        if (left) NormalizedPoint3D.Right else NormalizedPoint3D.Left)
}

// Work in the panel's local coordinates. Both edges stay inside the panel
// even when the trigger is next to the video or on the outermost card.
internal fun panelPopupLeft(center: Int, panelWidth: Int, menuWidth: Int, inset: Int): Int {
    val room = panelWidth - menuWidth
    if (room <= 0) return room / 2
    val margin = minOf(inset,room / 2)
    return (center - menuWidth / 2).coerceIn(margin,room - margin)
}

// Each focusable Augment has its own window and can receive Back instead of the video.
@Composable
internal fun PlayerPanelBackHandler() {
    val view = LocalView.current
    val player = view.context.hostActivity() as? PlayerActivity
        ?: LocalContext.current.hostActivity() as? PlayerActivity ?: return
    if (view.rootView === player.window.decorView) return
    DisposableEffect(view,player) {
        val back = OnBackInvokedCallback { player.onBackPressedDispatcher.onBackPressed() }
        val dispatcher = view.findOnBackInvokedDispatcher()
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,back)
        val keys = View.OnUnhandledKeyEventListener { _, event -> player.handleControllerKey(event) }
        view.addOnUnhandledKeyEventListener(keys)
        onDispose {
            view.removeOnUnhandledKeyEventListener(keys)
            dispatcher?.unregisterOnBackInvokedCallback(back)
        }
    }
}

@Composable
internal fun PlayerSideWindow(side: SubwindowPlacement, tilt: Int, sideHeight: Int,
                              transparent: Boolean = false, topOffset: Int = 0, content: @Composable () -> Unit) {
    val angle by animateFloatAsState(tilt.toFloat(),tween(180),label = "侧面板倾斜")
    val leftSide = side == SubwindowPlacement.Left
    val popups = remember { mutableStateListOf<PlayerPopupAnchor>() }
    val anchor = if (leftSide) NormalizedPoint3D.TopLeftFront else NormalizedPoint3D.TopRightFront
    val alignment = if (leftSide) AugmentContentAlignment.TopRight else AugmentContentAlignment.TopLeft
    val gap = if (leftSide) (-24).dp else 24.dp
    val rotation = panelRotation(side,angle)
    val panelWidth = ShortcutGrid.PANEL_WIDTH.dp
    Augment(
        anchor = anchor, alignment = alignment, offset = DpOffset3D(gap,topOffset.dp,0.dp),
        rotation3D = rotation, cornerRadius = 24.dp, enableMaterialBackground = !transparent
    ) {
        PlayerPanelBackHandler()
        var bounds by remember { mutableStateOf<IntRange?>(null) }
        val shape = RoundedCornerShape(24.dp)
        val panel = Modifier.size(panelWidth,sideHeight.dp)
        val surface = if (transparent) panel else panel.clip(shape).themeSurface(shape)
        Box(surface
            .onGloballyPositioned {
            val left = it.positionInWindow().x.roundToInt()
            bounds = left until left + it.size.width
        }) {
            CompositionLocalProvider(LocalTiltedPanel provides bounds, LocalPlayerPopups provides popups) {
                content()
            }
        }
    }
    popups.forEach { popup ->
        val x = popup.center ?: return@forEach
        key(popup) {
            // The same hinge, width and rotation keep the menu parallel to the
            // panel. Lift its entire surface, including the rounded background.
            Augment(anchor = anchor, alignment = alignment, rotation3D = rotation,
                offset = DpOffset3D(gap,topOffset.dp + popup.top,12.dp),enableMaterialBackground = false) {
                val density = LocalDensity.current
                val above = topOffset > 0 || popup.top + popup.height / 2 > sideHeight.dp / 2
                val provider = remember(x,popup.height,above,density) {
                    val center = with(density) { (panelWidth / 2 + x).roundToPx() }
                    val inset = with(density) { 16.dp.roundToPx() }
                    val clearance = with(density) { 8.dp.roundToPx() }
                    val height = with(density) { popup.height.roundToPx() }
                    object : PopupPositionProvider {
                        override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
                            layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                            val left = panelPopupLeft(center,anchorBounds.width,popupContentSize.width,inset)
                            val y = if (above) -clearance - popupContentSize.height else height + clearance
                            return anchorBounds.topLeft + IntOffset(left,y)
                        }
                    }
                }
                Box(Modifier.size(panelWidth,1.dp)) {
                    CompositionLocalProvider(LocalPlayerMenuPosition provides provider) { popup.content.value() }
                }
            }
        }
    }
}

internal val LocalTiltedPanel = compositionLocalOf<IntRange?> { null }
internal val LocalPlayerMenuPosition = compositionLocalOf<PopupPositionProvider?> { null }

@Composable
internal fun panelMenuPosition(): PopupPositionProvider =
    LocalPlayerMenuPosition.current ?: rememberMenuPositionProvider()

@Composable
internal fun PanelMenu(onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    PlayerPopup {
        Menu(modifier = Modifier.menuSurface(), positionProvider = panelMenuPosition(),onDismissRequest = onDismissRequest,content = content)
    }
}

internal class VideoFraming(private val prefs: SharedPreferences) {
    var ratio by mutableStateOf(PictureRatio.AUTO)
    var fit by mutableStateOf(prefs.getString("pictureFit",null).let { saved ->
        PictureFit.entries.find { it.name == saved } ?: PictureFit.FIT
    })
        private set

    fun changeFit(next: PictureFit) {
        fit = next
        prefs.edit().putString("pictureFit",next.name).apply()
    }
}

/** These choices belong to the open player window, not to an individual clip. */
internal class PlayerPanels {
    var locked by mutableStateOf(false)
    var focusHeight by mutableStateOf<Int?>(null)
    val focused get() = focusHeight != null
    var focusSettings by mutableStateOf(false)
    fun toggleFocus(height: Int, aspect: Float) {
        focusSettings = false
        focusHeight = if (focused) null else PlayerSize.fit(height * 3 / 2,aspect).height
    }

    var settingsOpen by mutableStateOf(false)
    var settingsTab by mutableIntStateOf(0)
    var left by mutableStateOf("简介")
    var right by mutableIntStateOf(2)
    var descending by mutableStateOf(false)
    var newest by mutableStateOf(false)

    fun enterFeed() {
        left = "简介"
        right = 0
        locked = false
        settingsOpen = false
    }

    fun leftTab(hasParts: Boolean) = when {
        left == "选集" && !hasParts -> "简介"
        else -> left
    }
    fun rightTab(live: Boolean, hasPlaylist: Boolean, inFeed: Boolean = false) = when {
        live -> 1
        right == 3 && !inFeed -> if (hasPlaylist) 0 else 2
        right == 0 && !hasPlaylist -> 2
        else -> right
    }
}

// Each tag click is a new request, even when the previous search had the same text.
internal class SearchRequest(val term: String = "") : androidx.lifecycle.ViewModelStoreOwner {
    override val viewModelStore = androidx.lifecycle.ViewModelStore()
    val text = mutableStateOf("")
    val query = mutableStateOf("")
    val kind = mutableStateOf(ink.tooru.bicobico.domain.model.SearchKind.VIDEO)
    val order = mutableStateOf("")
    val revision = mutableIntStateOf(0)
}

internal class HomeState(val revision: Int) {
    var initialized = false
    var selectedChannel by mutableStateOf(Channel.HOME)
    var recommendationTab by mutableStateOf(Channel.HOME)
    var rankZone by mutableStateOf(RankZone.ALL)
    val rankFeeds = mutableMapOf<RankZone, Feed>()
    private val feeds = Channel.entries.associateWith { Feed() }.toMutableMap()
    private var source: RecommendationSource? = null
    fun feed(channel: Channel, selected: RecommendationSource): Feed {
        if (source != null && source != selected) {
            // A source change always fetches a new first page, even with startup refresh off.
            feeds[Channel.HOME] = Feed().apply { refresh = 1 }
        }
        source = selected
        return feeds.getValue(channel)
    }
    var season by mutableStateOf<Clip?>(null)
}

internal class HomeNavigation {
    var homeWindow: HomeWindow? = null
    var homeResumed by mutableStateOf(false)
    var returnHome: (() -> Boolean)? = null
    private var homeGeneration = 0
    private var activeHomeClose: (() -> Unit)? = null
    private val retiredHomes = mutableListOf<() -> Unit>()
    private var uiState: HomeState? = null

    fun homeState(revision: Int): HomeState =
        uiState?.takeIf { it.revision == revision } ?: HomeState(revision).also { uiState = it }

    fun nextHomeTag(): String = "home-${++homeGeneration}"

    fun attachHome(home: HomeWindow, close: () -> Unit) {
        val previous = homeWindow
        if (previous !== home) homeResumed = false
        val previousClose = activeHomeClose
        if (previous != null && previous !== home && previousClose != null) {
            retiredHomes += {
                previous.onTaskResumed()
                previousClose()
            }
        }
        homeWindow = home
        activeHomeClose = close
    }

    fun detachHome(home: HomeWindow) {
        if (homeWindow === home) {
            homeResumed = false
            homeWindow = null
            activeHomeClose = null
            homeHidden = false
        }
    }

    fun retirePreviousHomes() {
        val pending = retiredHomes.toList()
        retiredHomes.clear()
        pending.forEach { runCatching { it() } }
    }

    suspend fun returnBeforeClose(autoHideHome: Boolean): Boolean {
        if (!autoHideHome) return true
        if (returnHome?.invoke() != true) return false
        return withTimeoutOrNull(2000) {
            snapshotFlow { homeResumed && !homeHidden }.first { it }
        } == true
    }
    private var currentSearch by mutableStateOf<SearchRequest?>(null)
    var search: SearchRequest?
        get() = currentSearch
        set(value) {
            if (currentSearch === value) return
            currentSearch?.viewModelStore?.clear()
            currentSearch = value
        }
    var playingClip by mutableStateOf<Clip?>(null)
    var homeMaskDismissed by mutableStateOf(false)
    var homeHidden by mutableStateOf(false)
    private var returnGeneration = 0

    fun markHomeHidden() {
        returnGeneration++
        homeHidden = true
    }

    // Opening a container is asynchronous. During system focus mode the SDK can
    // accept the request while only the original, still invisible task survives.
    fun watchHomeReturn(original: HomeWindow): () -> Unit {
        val generation = ++returnGeneration
        return check@{
            if (generation != returnGeneration) return@check
            val current = homeWindow ?: return@check
            if (current === original) {
                if (!homeHidden || !current.revealInPlace()) return@check
                homeHidden = false
            } else if (homeResumed && current.isOnstage()) return@check
            if (!current.restoreContainer() && (!homeResumed || !current.isOnstage())) {
                current.bringToFront()
            }
        }
    }

    var restoreHomeContainer: (() -> Boolean)? = null
    private var homeRestarted = false

    fun markHomeStarted() {
        homeRestarted = false
    }

    fun restoreOrLaunch(context: Context, original: HomeWindow?, finalAttempt: Boolean): Boolean {
        val home = original?.takeIf { it.hiddenByPlayerNow } ?: homeWindow
        if (home != null && !home.hiddenByPlayerNow) return true
        if (home?.restore() == true) return true
        // Let later lifecycle events retry a failed task restore. An accepted
        // startActivity request is not evidence that Android brought Home back.
        if (home?.taskHidden == true && !finalAttempt) return false
        if (restoreHomeContainer?.invoke() == true) return true
        if (homeRestarted) return true
        homeRestarted = true
        val task = context.getSystemService(ActivityManager::class.java)?.appTasks?.firstOrNull {
            it.taskInfo.baseActivity?.className == LaunchActivity::class.java.name
        }
        if (task != null) {
            Log.i("BiCoBiCo","Bringing Home task to front task=${task.taskInfo.taskId}")
            if (runCatching { task.moveToFront() }.isSuccess) return true
        }
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return false
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
            android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
            android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        Log.i("BiCoBiCo","Launching Home activity")
        return runCatching { context.startActivity(intent) }
            .onFailure { Log.w("HomeTask","Home launch refused",it) }.isSuccess
    }

    fun searchTag(context: Context, tag: String) {
        val term = tagKeyword(tag)
        if (term.isEmpty()) return
        search = SearchRequest(term)
        if (homeWindow?.restore() == true) return
        val home = context.getSystemService(ActivityManager::class.java)?.appTasks?.firstOrNull {
            it.taskInfo.baseActivity?.className == LaunchActivity::class.java.name
        }
        if (home != null) home.moveToFront()
        else context.packageManager.getLaunchIntentForPackage(context.packageName)?.let(context::startActivity)
    }
}
// Only restore a window that this player actually minimized.
internal class HomeWindow(private val minimize: () -> Boolean, private val show: () -> Boolean,
                          val minimizeContainer: () -> Boolean = { false }, val restoreContainer: () -> Boolean = { false },
                          val isOnstage: () -> Boolean = { true },
                          val bringToFront: () -> Unit = {},
                          private val hideTask: (Int) -> (() -> Boolean)? = { null }) {
    private var restoreTask: (() -> Boolean)? = null
    private var hiddenByPlayer = false
    val hiddenByPlayerNow get() = hiddenByPlayer
    val taskHidden get() = restoreTask != null
    fun onTaskResumed() {
        if (!taskHidden) return
        restoreTask = null
        hiddenByPlayer = false
    }
    fun requestReturn(): Boolean = restoreTask?.invoke() ?: (!hiddenByPlayer || restore())
    fun revealInPlace(): Boolean {
        if (!show()) return false
        onTaskResumed()
        return true
    }
    fun hide(playerTaskId: Int? = null) {
        if (hiddenByPlayer) return
        restoreTask = playerTaskId?.let(hideTask)
        hiddenByPlayer = restoreTask != null || minimize()
    }
    fun restore(): Boolean {
        if (!hiddenByPlayer) return false
        if (!(restoreTask?.invoke() ?: show())) return false
        restoreTask = null
        hiddenByPlayer = false
        return true
    }
}

internal const val HOME_WINDOW = "BiCoBiCo"
internal const val PLAYER_WINDOW = "Player"
internal const val CREATOR_WINDOW = "Creator"
private const val CREATOR_MID = "profileMid"

internal fun creatorWindowTag(mid: Long): String {
    require(mid > 0)
    return "profile-$mid"
}

private fun SpatialNavigator.openCreator(mid: Long) {
    if (mid <= 0) return
    openWindowContainer(CREATOR_WINDOW,tag = creatorWindowTag(mid),
        bundle = Bundle().apply { putLong(CREATOR_MID,mid) })
}

internal class AppWindows {
    private val navigation = HomeNavigation()
    private data class SinglePlayback(val clip: Clip, val anonymous: Boolean)
    private var watching by mutableStateOf<SinglePlayback?>(null)
    private var browsing by mutableStateOf<WatchFeed?>(null)

    private val opener = SingleOpener()
    private var singleRevision by mutableIntStateOf(0)
    private var singlePreview by mutableStateOf<VideoPreview?>(null)

    private fun openSingle(scope: kotlinx.coroutines.CoroutineScope, account: Account, clip: Clip,
                           anonymous: Boolean, show: () -> Unit = {}) {
        val revision = account.revision
        opener.open(scope,clip,account::details) { preview ->
            if (account.revision != revision) return@open
            viewer = account.historyId
            browsing = null
            singleRevision = revision
            singlePreview = preview
            watching = SinglePlayback(clip,anonymous)
            show()
        }
    }
    private var viewer by mutableLongStateOf(0L)
    private var shared by mutableStateOf<Account?>(null)

    @Composable
    fun WindowContainerScope.Home() {
        AppTheme {
            WindowName(LocalContext.current.getString(R.string.app_name))
            val navigator = LocalSpatialNavigator.current
            val container = LocalSpatialContainerStateManager.current
            val updater by rememberUpdatedState(LocalWindowContainerParamsUpdater.current)
            val openScope = rememberCoroutineScope()
            val activity = LocalView.current.context.hostActivity() as? LaunchActivity
                ?: LocalContext.current.hostActivity() as? LaunchActivity
            var localHidden by remember(activity) { mutableStateOf(false) }
            DisposableEffect(activity) {
                navigation.markHomeStarted()
                val caption = HomeCaption(openScope, awaitVisible = {
                    activity?.lifecycle?.withResumed { }
                    withFrameNanos { }
                }) { type ->
                    try {
                        updater?.setCaptionBarType(type) is WindowContainerParamsUpdater.UpdateResult.Success
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("HomeCaption","Could not update Home caption to $type",e)
                        false
                    }
                }
                activity?.onHomeTouch = caption::onTouch
                lateinit var home: HomeWindow
                home = HomeWindow(
                    isOnstage = { container.isOnstage.value },
                    bringToFront = {
                        if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                            runCatching {
                                activity.getSystemService(ActivityManager::class.java)
                                    ?.moveTaskToFront(activity.taskId, 0)
                            }.onFailure { Log.w("HomeTask","Could not raise Home task",it) }
                        }
                    },
                    hideTask = hideTask@{ playerTaskId ->
                        // Keep LaunchActivity as a visible task so Android 15 BAL still allows
                        // restoring Home if the user closes Player via the system menu after
                        // >10s, while hiding decor, Augment and caption bar during playback.
                        if (activity == null || activity.isFinishing || activity.isDestroyed ||
                            activity.taskId == playerTaskId || playerTaskId < 0 || activity.taskId < 0) {
                            Log.w("HomeTask","Cannot separate Home=${activity?.taskId} player=$playerTaskId")
                            return@hideTask null
                        }
                        if (shared?.autoHideHome == true) caption.hide()
                        activity.decorHiddenByPlayer = true
                        localHidden = true
                        navigation.markHomeHidden()
                        Log.i("HomeTask","Hidden Home in-task task=${activity.taskId} player=$playerTaskId")
                        var replacementTag: String? = null
                        val restore: () -> Boolean = {
                            if (activity.isDestroyed || activity.isFinishing) false
                            else {
                                val tag = replacementTag ?: navigation.nextHomeTag().also { replacementTag = it }
                                val checkReturn = navigation.watchHomeReturn(home)
                                runCatching {
                                    Log.i("HomeTask","Opening fresh Home container tag=$tag")
                                    navigator.openWindowContainer(HOME_WINDOW, tag = tag)
                                    // The Player composition is about to be disposed and the
                                    // hidden Home may still be stopped. Neither owns this check.
                                    Handler(Looper.getMainLooper()).postDelayed({ checkReturn() }, 800L)
                                    true
                                }.recoverCatching { err ->
                                    Log.w("HomeTask","Fresh Home open failed, falling back in-place", err)
                                    replacementTag = null
                                    checkReturn()
                                    !localHidden
                                }.getOrDefault(false)
                            }
                        }
                        restore
                    },
                    minimizeContainer = { navigator.minimizeWindowContainer() },
                    restoreContainer = {
                        runCatching { navigator.restoreWindowContainer() }
                            .onFailure { Log.w("HomeTask","Container restore failed",it) }
                            .getOrDefault(false)
                    },
                    minimize = {
                        if (activity == null || activity.isFinishing ||
                            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) false
                        else {
                            val minimized = navigator.minimizeWindowContainer()
                            if (!minimized) {
                                // Panorama can also hide Home independently of the playback preference.
                                if (shared?.autoHideHome == true) caption.hide()
                                activity.decorHiddenByPlayer = true
                            }
                            localHidden = true
                            navigation.markHomeHidden()
                            Log.i("BiCoBiCo","Home hidden task=${activity.taskId} minimized=$minimized")
                            true
                        }
                    },
                    show = {
                        if (activity == null || activity.isFinishing || activity.isDestroyed) false
                        else {
                            val restored = if (activity.decorHiddenByPlayer) {
                                activity.decorHiddenByPlayer = false
                                caption.restore()
                                true
                            } else navigator.restoreWindowContainer()
                            if (restored) {
                                localHidden = false
                                navigation.homeHidden = false
                                Log.i("BiCoBiCo","Home container restored task=${activity.taskId}")
                            }
                            restored
                        }
                    }
                )
                navigation.restoreHomeContainer = { navigator.restoreWindowContainer() }
                navigation.attachHome(home) {
                    if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                        Log.i("HomeTask","Retiring previous Home task=${activity.taskId}")
                        runCatching { navigator.closeWindowContainer() }
                            .onFailure { activity.finishAndRemoveTask() }
                    }
                }
                val resumed = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_PAUSE && navigation.homeWindow === home) {
                        navigation.homeResumed = false
                    }
                    if (event == Lifecycle.Event.ON_RESUME && navigation.homeWindow === home) {
                        navigation.homeResumed = true
                        navigation.homeHidden = localHidden
                        navigation.markHomeStarted()
                        if (!localHidden) navigation.retirePreviousHomes()
                    }
                }
                activity?.lifecycle?.addObserver(resumed)
                if (activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true) {
                    navigation.homeResumed = true
                    navigation.homeHidden = false
                    navigation.retirePreviousHomes()
                }
                onDispose {
                    activity?.lifecycle?.removeObserver(resumed)
                    activity?.onHomeTouch = null
                    caption.dispose()
                    navigation.detachHome(home)
                }
            }
            Box(Modifier.windowConstraints(minWidth = 1100.dp, minHeight = 640.dp).fillMaxSize()
                .windowMaterial(RoundedCornerShape(24.dp))) {
                val context = LocalContext.current
                val account = remember { shared ?: Account(context).also { shared = it } }
                fun play(clip: Clip, anonymous: Boolean) = openSingle(openScope,account,clip,anonymous) {
                    navigator.openWindowContainer(PLAYER_WINDOW,"active")
                }
                if (!localHidden) CommunityScope(account, opener.loading, navigator::openCreator, ::play) {
                    HomePage(account, account.historyVersion, navigation, hidden = false,
                        showPlayer = { navigator.openWindowContainer(PLAYER_WINDOW, "active") },
                        browse = { feed ->
                            opener.cancel()
                            singlePreview = null
                            viewer = account.historyId
                            watching = null
                            browsing = feed
                            navigator.openWindowContainer(PLAYER_WINDOW, "active")
                        }) {
                        play(it,false)
                    }
                }
            }
        }
    }

    @Composable
    fun WindowContainerScope.Creator() {
        AppTheme {
            val navigator = LocalSpatialNavigator.current
            val openScope = rememberCoroutineScope()
            val account = shared
            val mid = bundle?.getLong(CREATOR_MID) ?: 0L
            if (mid <= 0L) {
                LaunchedEffect(Unit) { navigator.closeWindowContainer() }
                return@AppTheme
            }
            if (account == null) return@AppTheme
            fun play(clip: Clip, anonymous: Boolean) = openSingle(openScope,account,clip,anonymous) {
                navigator.openWindowContainer(PLAYER_WINDOW,"active")
            }
            CommunityScope(account, opener.loading, { other ->
                if (canVisitCreator(other,mid)) navigator.openCreator(other)
            }, ::play) {
                key(mid,account.revision) {
                    CreatorPage(account,mid,back = { navigator.closeWindowContainer() }) { clip ->
                        play(clip,false)
                    }
                }
            }
        }
    }

    @Composable
    fun WindowContainerScope.Player() {
        AppTheme {
            val context = LocalContext.current
            val navigator = LocalSpatialNavigator.current
            val openScope = rememberCoroutineScope()
            // Observe the player window itself, not individual clips or focus changes in other apps.
            val playerFocused = LocalSpatialContainerStateManager.current.isFocused.value
            LaunchedEffect(playerFocused) {
                if (playerFocused) navigation.homeMaskDismissed = false
            }
            val storage = viewingPreferences(viewer)
            val prefs = remember(storage) { context.getSharedPreferences(storage,0) }
            val options = remember(prefs) { PlaybackOptions(prefs) }
            val panels = remember(prefs) {
                PlayerPanels().apply {
                    focusHeight = prefs.getInt("focusHeight",0).takeIf { it > 0 }
                    descending = prefs.getBoolean("descending",false)
                    newest = prefs.getBoolean("newest",false)
                }
            }
            LaunchedEffect(panels.focusHeight,panels.descending,panels.newest) {
                prefs.edit().remove("pictureRatio").putInt("focusHeight",panels.focusHeight ?: 0)
                    .putBoolean("descending",panels.descending).putBoolean("newest",panels.newest).apply()
            }
            val feed = browsing
            val account = shared
            if (account == null || account.revision != (feed?.revision ?: singleRevision)) {
                LaunchedEffect(feed) {
                    browsing = null
                    navigator.closeWindowContainer()
                }
                return@AppTheme
            }
            // Follow the player window, including loading and empty feeds, across clip changes.
            if (account.autoHideHome) {
                val player = LocalView.current.context.hostActivity() ?: context.hostActivity()
                DisposableEffect(player) {
                    // Retain the original handle even if minimizing detaches Home's composition.
                    val home = navigation.homeWindow
                    val lifecycle = (player as? androidx.lifecycle.LifecycleOwner)?.lifecycle
                    var restored = false
                    fun restoreHome(finalAttempt: Boolean = false) {
                        if (!restored) restored = navigation.restoreOrLaunch(context,home,finalAttempt)
                    }
                    navigation.returnHome = {
                        Log.i("HomeTask","Returning from player")
                        val original = home ?: navigation.homeWindow
                        original?.requestReturn() ?: navigation.restoreOrLaunch(context,null,true)
                    }
                    val playerActivity = player as? PlayerActivity
                    playerActivity?.beforeFinish = { restoreHome() }
                    // Restore before the last foreground window disappears. A normal pause
                    // (system UI or focus change) must leave Home hidden.
                    val closing = LifecycleEventObserver { _, event ->
                        Log.i("BiCoBiCo","Player lifecycle $event finishing=${player?.isFinishing}")
                        if (event == Lifecycle.Event.ON_DESTROY ||
                            (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) &&
                            player?.isFinishing == true) {
                            Log.i("BiCoBiCo","Restoring Home after player close")
                            restoreHome(finalAttempt = event == Lifecycle.Event.ON_DESTROY)
                        }
                    }
                    lifecycle?.addObserver(closing)
                    home?.hide(player?.taskId)
                    onDispose {
                        navigation.returnHome = null
                        playerActivity?.beforeFinish = null
                        lifecycle?.removeObserver(closing)
                        restoreHome(finalAttempt = true)
                    }
                }
            }
            if (feed != null) {
                FeedUpdates(feed,account)
                LaunchedEffect(feed) { panels.enterFeed() }
            }
            val single = watching
            val clip = feed?.queue?.current ?: single?.clip
            val anonymous = feed == null && single?.anonymous == true
            if (clip == null && feed != null) {
                WindowName(FEED_TITLE)
                EmptyFeed(feed) {
                    browsing = null
                    navigator.closeWindowContainer()
                }
            } else if (clip == null) {
                LaunchedEffect(Unit) { navigator.closeWindowContainer() }
            } else key(clip.key,clip.explicitPart,clip.noticeThread,viewer,feed,anonymous) {
                CommunityScope(account, opener.loading, navigator::openCreator, { target, forceAnonymous ->
                    openSingle(openScope,account,target,anonymous || forceAnonymous)
                }) {
                    // Part changes, related videos and autoplay inherit only this player's mode.
                    WatchPage(clip, storage, panels, options, navigation, feed, singlePreview, anonymous,
                        open = { openSingle(openScope,account,it,anonymous) }, record = { item ->
                            prefs.recordViewing(item)
                            account.historyVersion++
                        })
                }
            }
        }
    }
}
