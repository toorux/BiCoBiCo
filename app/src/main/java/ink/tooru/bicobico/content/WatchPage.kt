package ink.tooru.bicobico.content

import android.content.Context
import android.graphics.Region
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import androidx.compose.ui.platform.LocalDensity
import com.pico.spatial.ui.platform.resize.SpatialContainerUtils
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import com.pico.spatial.ui.design.windows.SubwindowPlacement
import ink.tooru.bicobico.R
import com.pico.spatial.ui.design.Text
import ink.tooru.bicobico.data.*
import ink.tooru.bicobico.player.Playback
import ink.tooru.bicobico.player.VideoFormat
import ink.tooru.bicobico.player.VideoLayouts
import ink.tooru.bicobico.player.LayoutHints
import ink.tooru.bicobico.player.LayoutSuggestion
import ink.tooru.bicobico.player.Packing
import ink.tooru.bicobico.player.PanoramaStage
import ink.tooru.bicobico.player.PANORAMA_STAGE
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import com.pico.spatial.ui.platform.containers.OpenStageResult
import ink.tooru.bicobico.player.ViewAngle
import ink.tooru.bicobico.player.Mirror
import ink.tooru.bicobico.player.effectiveLine
import ink.tooru.bicobico.player.mediaLine
import ink.tooru.bicobico.player.saveLine
import ink.tooru.bicobico.player.AudioMode
import ink.tooru.bicobico.player.PictureFit
import ink.tooru.bicobico.player.videoRect
import ink.tooru.bicobico.player.PlayerSize
import ink.tooru.bicobico.player.PlayerHeightProfile
import com.pico.spatial.ui.foundation.layout.zOffset
import ink.tooru.bicobico.player.VideoPanel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun WindowContainerScope.WatchPage(source: Clip, storage: String, panels: PlayerPanels, opts: PlaybackOptions,
    navigation: HomeNavigation, feed: WatchFeed?, singlePreview: VideoPreview?, anonymous: Boolean,
    open: (Clip) -> Unit, record: (Clip) -> Unit) {
    val account = LocalAccount.current
    val ownerRevision = remember { account.revision }
    val context = LocalContext.current
    val prefs = remember(storage) { context.getSharedPreferences(storage, Context.MODE_PRIVATE) }
    val framing = remember(prefs) { VideoFraming(prefs) }
    val preview = (feed?.currentPreview ?: singlePreview)?.takeIf { it.source.key == source.key }
    var previousAspect by remember {
        mutableFloatStateOf(preview?.aspect ?: source.videoAspect
            ?: prefs.getFloat("lastAspect",16f / 9f))
    }
    var volume by opts.volume
    val videoSpeed = remember(source.key,opts) { VideoSpeed(opts.quickSpeed) { opts.quickSpeed = it } }
    var detail by remember { mutableStateOf<Detail?>(null) }
    var cachedSubtitles by remember(account.revision) { mutableStateOf<PartSubtitles?>(null) }
    var cachedChapters by remember { mutableStateOf<PartChapters?>(null) }
    var infoError by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val resolutionKey = if (source.live) "liveResolution" else "resolution"
    var quality by remember { mutableIntStateOf(prefs.getInt(resolutionKey,if (source.live) 10000 else 80)) }
    var trackOptions by remember { mutableStateOf(emptyList<Int>()) }
    var preferredCodec by remember(prefs) { mutableStateOf(VideoCodec.fromId(prefs.getInt("videoCodec",0))) }
    var videoTracks by remember { mutableStateOf(emptyList<Stream>()) }
    var remaining by remember { mutableStateOf(emptyList<Stream>()) }
    var previousMarks by remember { mutableStateOf(emptyList<VideoMark>()) }
    var previousQuality by remember { mutableIntStateOf(0) }
    var progressive by remember { mutableStateOf(false) }
    var qualityNotice by remember { mutableStateOf(if (anonymous) "匿名播放 · 不保存历史和进度" else "") }
    var stream by remember { mutableStateOf<Stream?>(null) }
    var convert by remember { mutableStateOf(opts.convert) }
    var markedCid by remember { mutableStateOf<Long?>(null) }
    var conversionFailed by remember { mutableStateOf(false) }
    var autoplay by remember { mutableStateOf(true) }
    var muted by opts.muted

    var fallback by remember { mutableStateOf(source.live) }
    var attempt by remember { mutableIntStateOf(0) }
    var failedLines by remember(quality,attempt) { mutableStateOf(emptySet<Int>()) }
    var streamError by remember { mutableStateOf<String?>(null) }
    var start by remember { mutableLongStateOf(0L) }
    val dan by opts.dan
    val alpha by opts.alpha
    val size by opts.font
    val rows by opts.lines
    val emoteCatalog = remember {
        context.resources.openRawResource(R.raw.bili_emotes).bufferedReader().useLines(::readBulletEmotes)
    }
    var chat by remember { mutableStateOf<List<Comment>>(emptyList()) }
    var chatRequest by remember { mutableIntStateOf(0) }
    var roomError by remember { mutableStateOf<String?>(null) }
    var recommendations by remember { mutableStateOf<List<Clip>>(emptyList()) }
    var recLoading by remember { mutableStateOf(true) }
    var recError by remember { mutableStateOf(false) }
    val clip = detail?.clip ?: source
    val marked = clip.panorama || markedCid == clip.cid ||
        (source.panorama && (source.cid == 0L || source.cid == clip.cid))
    val hints = remember(clip.key,clip.title,detail?.info?.title,detail?.parts) {
        val part = detail?.parts?.firstOrNull { it.cid == clip.cid }?.title
        LayoutHints.fromTitles(part?.ifBlank { clip.title } ?: clip.title,detail?.info?.title.orEmpty())
    }
    val layouts = remember(prefs,clip.key) { VideoLayouts(prefs,clip.key) }
    val defaultProjection = VideoFormat.default(marked,hints.projection).projection
    val stage = remember(layouts,defaultProjection) {
        PanoramaStage(layouts.resolve(defaultProjection,LayoutSuggestion(hints,clip.videoAspect)))
    }
    var initialPreview by remember(stage) { mutableStateOf(true) }
    val format = stage.format
    val viewState = remember(clip.key) { mutableStateOf(ViewAngle()) }
    val stereo = convert && !format.render
    val overlayOpacity = opts.danmakuOpacity(stereo)
    val videoActions = rememberVideoActions(clip,reload)
    // Scope the label to the actual window content, not the last selection kept for restoration.
    val playingTitle = listOfNotNull(detail?.info?.title,clip.title)
        .map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" · ")
    if (anonymous) WindowName("匿名播放") else WindowName(if (clip.live) "直播" else "播放器",playingTitle)
    DisposableEffect(navigation,clip,playingTitle,source) {
        navigation.playingClip = if (anonymous) Clip("匿名播放","","") else clip.copy(
            title = playingTitle.ifEmpty { if (clip.live) "直播" else "视频" },
            cover = clip.cover.ifBlank { source.cover },
            author = clip.author.ifBlank { source.author }
        )
        onDispose { navigation.playingClip = null }
    }

    LaunchedEffect(reload) {
        infoError = null
        try {
            // Coalesce rapid next/previous taps before starting detail and stream requests.
            if (feed != null && detail == null) delay(220)
            val prepared = if (detail == null && reload == 0) preview?.await() else null
            val loaded = prepared ?: account.details(detail?.clip ?: source)
            if (detail == null) loaded.clip.videoAspect?.let { previousAspect = it }
            if (detail == null && !source.live && !anonymous) {
                val (selected,position) = account.progress.resolve(ownerRevision,source,loaded,prefs) { part,data ->
                    if (data.markedPanorama()) markedCid = part.cid
                    cachedSubtitles = PartSubtitles(part.cid,subtitleTracks(data))
                    if (opts.timeline.chapters && part.episode == 0L) {
                        cachedChapters = PartChapters(part.bvid,part.cid,parseChapters(data))
                    }
                }
                selected.clip.videoAspect?.let { previousAspect = it }
                start = position
                if (position > 0) qualityNotice = "已从 ${timeLabel(position/1000)} 继续播放"
                detail = selected
            } else detail = loaded
        }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) {
            if (source.live) {
                if (detail == null) detail = Detail(source)
                qualityNotice = e.readable()
            } else {
                infoError = e.readable()
                recLoading = false
            }
        }
    }
    var relatedRequest by remember { mutableIntStateOf(0) }
    var requestRelated by remember(feed,clip.key) { mutableStateOf(feed == null) }
    LaunchedEffect(detail?.clip?.key,relatedRequest,reload,requestRelated,account.recommendationId) {
        if (detail == null || !requestRelated) return@LaunchedEffect
        recError = false
        recLoading = true
        recommendations = try {
            if (clip.live) account.liveDirectory()[LIVE_HOME].orEmpty().filterNot { it.room == clip.room }
                .sortedByDescending { it.tag == clip.tag }
            else Bili.related(account,clip)
        }
        catch (e: Exception) { e.readable(); recError = true; emptyList() }
        if (recommendations.isEmpty()) {
            recError = true
            try {
                recommendations = if (clip.live) Bili.related(account,clip)
                else if (clip.cinema) account.cinemaPage(CinemaCategory.ALL,emptyMap(),1).filterNot { it.season == clip.season }
                else if (clip.season > 0) Bili.catalog(account,Channel.SERIES).filterNot { it.season == clip.season }
                else Bili.catalog(account,Channel.HOT).filterNot { it.bvid == clip.bvid }
            } catch (failure: Exception) { failure.readable() }
        }
        recLoading = false
    }
    LaunchedEffect(detail?.clip?.room,chatRequest,account.revision) {
        val room = detail?.clip?.room?.takeIf { it > 0 } ?: return@LaunchedEffect
        roomError = "正在连接直播弹幕…"
        fun addChat(messages: List<Comment>) {
            val resolved = messages.map { it.copy(emotes = bulletEmotes(it.message,emoteCatalog,it.emotes)) }
            chat = mergeChat(chat,resolved,android.os.SystemClock.elapsedRealtime())
        }
        suspend fun history() {
            try { addChat(Bili.liveChat(room)) } catch (e: Exception) { e.readable() }
        }
        launch { history() }
        try {
            account.liveMessages(room).collect { event ->
                if (event.messages.isEmpty()) roomError = null else addChat(event.messages)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            RequestStage.SOCKET.record((e as? ServiceError)?.status ?: 0,invalid = e !is java.io.IOException && (e as? ServiceError)?.status == 0)
            roomError = e.readable() + " · 下拉重连"
        }
    }
    var switchingAudio by remember(clip.key,attempt) { mutableStateOf<AudioQuality?>(null) }
    var standardOnly by remember(attempt,opts.audioQuality) { mutableStateOf(false) }
    val input = remember(stream,opts.audioQuality,standardOnly) {
        stream?.selectAudio(opts.audioQuality,standardOnly)
    }
    var audioFailed by remember(attempt) { mutableStateOf(false) }
    val audioMode = if (audioFailed) AudioMode.OFF else opts.audioMode
    val ordinary = !clip.live && clip.episode == 0L && clip.season == 0L
    var cdnPreference by remember(clip.key) { mutableIntStateOf(prefs.mediaLine(ordinary)) }
    var lastRefresh by remember(clip.key,attempt) { mutableStateOf<Long?>(null) }
    var refreshRevision by remember { mutableIntStateOf(0) }
    val selectedLine = if (clip.live) input?.liveIndex ?: 0 else if (cdnPreference > (input?.videoBackup?.size ?: 0)) ink.tooru.bicobico.player.CDN_AUTO else cdnPreference
    val effectiveLine = remember(input,selectedLine) { input?.effectiveLine(selectedLine) ?: selectedLine }
    val routes = remember(input,effectiveLine,refreshRevision) { ink.tooru.bicobico.player.StreamRoutes() }
    var outputRevision by remember { mutableIntStateOf(0) }
    var cinemaFailed by remember(attempt,audioMode,opts.cinema.enabled) { mutableStateOf(false) }
    val theater = audioMode.spatial && opts.cinema.enabled && !cinemaFailed
    val session = remember(input, fallback, attempt, outputRevision, audioMode, stage, routes,theater) {
        input?.let { Playback(context.applicationContext, source.live,
            fallback || stereo || format.render || it.audio != null || audioMode != AudioMode.OFF || volume > 1f || opts.sound.needsProcessing || effectiveLine > 0 || Mirror.find(effectiveLine) != null,
            stereo, autoplay, audioMode, format, viewState, routes,effectiveLine,theater).also { next ->
            next.cinema = opts.cinema
            next.aspect = if (it.width > 0 && it.height > 0) it.width.toFloat() / it.height else previousAspect
            next.volume = volume
            next.balance = opts.balance
            next.tuning = opts.sound.tuning
            next.muted = muted
            next.speed = if (source.live) 1f else videoSpeed.current
        } }
    }
    SideEffect {
        session?.balance = opts.balance
        session?.tuning = opts.sound.tuning
        session?.cinema = opts.cinema
        session?.pauseOnInput = opts.pauseOnInput
        session?.locked = panels.locked
    }
    LaunchedEffect(session,stereo,format.render,opts.tuning,opts.flip,opts.edgeBlur,opts.edgeFeather,opts.brightness,opts.depthMode) {
        if (session != null && (stereo || format.render)) session.stereoOptions(opts.tuning,stereo && opts.flip,opts.edgeBlur,opts.edgeFeather,opts.brightness,opts.depthMode)
    }
    LaunchedEffect(session?.volume,session?.muted) {
        if (session != null) {
            volume = session.volume
            muted = session.muted
        }
    }
    LaunchedEffect(opts.convert,opts.audioMode,opts.audioQuality,opts.balance,opts.sound.preset,opts.sound.tuning,
        opts.cinema,opts.quickSpeed,opts.pauseOnInput,opts.tuning,opts.flip,opts.edgeBlur,opts.edgeFeather,opts.holdSpeed,opts.depthMode,
        opts.stereoDanmaku,opts.danDuration,opts.spatialDan,opts.danStyle,opts.autoNext,opts.tiltEnabled,opts.tiltDegrees,opts.playerBarTiltDegrees,
        opts.brightness,volume,muted,dan,alpha,size,rows,opts.timeline) {
        delay(140)
        opts.save()
    }
    DisposableEffect(opts) { onDispose { opts.save() } }
    val (archive,segmentCount) = rememberBulletArchive(clip,session,start,emoteCatalog,dan)
    val bullets = archive.items
    val bulletError = archive.failed
    val progress = remember(session) { ProgressClock(anonymous) }
    val watchTime = remember(feed,source.key) { feed?.let { FeedWatchTime() } }
    // Exiting the feed can keep the same session and its disposal callback.
    val currentWatchTime by rememberUpdatedState(watchTime)
    val historySeconds by rememberUpdatedState(feed?.historySeconds ?: 0)
    fun localRecord(ms: Long?) {
        record(clip.copy(historyMs = ms,viewedAt = System.currentTimeMillis()/1000))
    }
    fun checkpoint(force: Boolean, closing: Boolean = false) {
        if (session == null || clip.live) return
        val now = android.os.SystemClock.elapsedRealtime()
        val playing = session.ready && session.playing && !session.ended && !closing
        val enabled = currentWatchTime?.allows(historySeconds,playing,now) != false
        if (!session.ready) return
        progress.update(session.playing,session.ended,session.position,now,force,
            { ms -> localRecord(if (session.ended) -1L else ms) },
            { seconds -> account.progress.report(ownerRevision,clip,seconds) },enabled = enabled)
    }
    DisposableEffect(session) {
        onDispose {
            checkpoint(true,closing = true)
            session?.close()
        }
    }
    LaunchedEffect(session,session?.playing,session?.ended,session?.ready,session?.seekRevision,feed,historySeconds) {
        if (anonymous) return@LaunchedEffect
        if (session?.playing == true && clip.live) localRecord(null)
        if (session == null || clip.live) return@LaunchedEffect
        if (!session.ready || !session.playing || session.ended) {
            checkpoint(true)
        } else while (true) {
            checkpoint(false)
            delay(1000)
        }
    }
    fun preservePlayback() {
        if (session != null) {
            if (!source.live && session.ready) start = session.resumePosition
            previousAspect = session.aspect
            autoplay = session.playRequested || session.ended
            muted = session.muted
            volume = session.volume
        }
    }
    // A native progressive/live source needs Media3 only once PCM processing is requested.
    LaunchedEffect(session,session?.volume,opts.sound.needsProcessing) {
        if (session != null && !session.fallback &&
            (session.volume > 1f || opts.sound.needsProcessing)) {
            preservePlayback()
            fallback = true
        }
    }
    fun switchCodec(next: VideoCodec?) {
        if (input == null || input.audio == null || source.live) return
        val choices = videoTracks.dropWhile { it.quality != input.quality }.preferCodec(next)
        val target = choices.firstOrNull() ?: return
        preferredCodec = next
        prefs.edit().putInt("videoCodec",next?.id ?: 0).apply()
        if (target.codecId == input.codecId) return
        preservePlayback()
        lastRefresh = null
        remaining = choices.drop(1)
        stream = target.copy(options = input.options)
        qualityNotice = ""
    }
    fun switchQuality(next: AudioQuality) {
        val selected = stream?.selectAudio(next)
        val target = selected?.playingAudio
        if (target != null && selected.audio != input?.audio) {
            preservePlayback()
            switchingAudio = target
            qualityNotice = ""
        } else if (target != null && session?.ready == true) {
            qualityNotice = "当前已是${selected.audioLabel(target)}，无需重新加载"
        }
        standardOnly = false
        opts.audioQuality = next
    }
    fun switchAudio(mode: AudioMode) {
        if (mode != audioMode || cinemaFailed) preservePlayback()
        cinemaFailed = false
        audioFailed = false
        opts.audioMode = mode
    }
    fun changeOutput(next: VideoFormat, enable: Boolean, failed: Boolean = false) {
        if (failed || input == null || session?.switchOutput(input,enable,next) != true) {
            preservePlayback()
            outputRevision++
        }
    }
    fun switchStereo(enable: Boolean, failed: Boolean = false) {
        val next = if (enable) VideoFormat() else format
        initialPreview = false
        changeOutput(next,enable,failed)
        stage.select(next)
        if (!failed) opts.convert = enable
        convert = enable
        conversionFailed = failed
    }
    fun selectLine(next: Int) {
        if (clip.live) {
            if (input == null || next == input.liveIndex || next !in input.liveLines.indices) return
            preservePlayback()
            failedLines = emptySet()
            account.rememberLine(input.liveLines[next])
            stream = input.liveLine(next)
            return
        }
        if (next == cdnPreference) return
        preservePlayback()
        cdnPreference = next
        if (input != null) streamError = null
        // Backup indices belong to this video only, never pin them to unrelated videos.
        prefs.saveLine(ordinary,next)
        lastRefresh = null
    }
    val stageNavigator = LocalSpatialNavigator.current
    val stageScope = rememberCoroutineScope()
    var restoreStageHome by remember { mutableStateOf<(() -> Boolean)?>(null) }
    fun restoreHome() {
        val restore = restoreStageHome ?: return
        restoreStageHome = null
        if (!restore()) android.util.Log.w("BiCoBiCo","Could not restore home container")
    }
    suspend fun leaveStage(restorePlayer: Boolean = true) {
        if (PanoramaStage.owner !== stage) return
        // PICO can only restore a minimized container while its stage is open.
        val bringPlayerForward = restoreStageHome != null
        restoreHome()
        stageNavigator.closeStage()
        stage.clear()
        if (restorePlayer && bringPlayerForward) stageNavigator.openWindowContainer(PLAYER_WINDOW,"active")
    }
    fun exitStage() {
        stageScope.launch { leaveStage() }
    }
    var closingPlayer by remember { mutableStateOf(false) }
    val closePlayer: () -> Unit = {
        if (!closingPlayer) {
            closingPlayer = true
            stageScope.launch {
                try {
                    leaveStage(restorePlayer = false)
                    if (navigation.returnBeforeClose(account.autoHideHome)) stageNavigator.closeWindowContainer()
                    else qualityNotice = "未能恢复主窗口，请重试或从 Dock 打开"
                } finally {
                    closingPlayer = false
                }
            }
        }
    }
    // PICO delivers controller B (and Y) as system Back in both spaces.
    BackHandler(onBack = closePlayer)
    val restricted = session?.mediaRestricted == true
    val networkError = !restricted && session?.error != null && input?.audio != null && !source.live &&
        isNetworkFailure(session.errorCode,session.errorCause)
    var exhausted by remember(session) { mutableStateOf(false) }
    var manualRefresh by remember(session) { mutableIntStateOf(0) }
    val reconnectDelay = if (source.live && session?.error != null)
        liveReconnectDelay(session.errorCode,session.errorCause,restricted,session.changeLiveFormat) else null
    val liveBackup = if (source.live && session?.changeLiveFormat == true && !restricted)
        input?.nextLiveLine(failedLines,true) else null
    LaunchedEffect(session, session?.error, manualRefresh) {
        if (restricted) return@LaunchedEffect
        if (session?.projectionFailed == true && format.render) {
            preservePlayback()
            leaveStage()
            stage.select(VideoFormat())
            outputRevision++
            convert = false
            qualityNotice = "视频投影不可用，已恢复平面播放"
            return@LaunchedEffect
        }
        if (session?.error != null && session.theater && !networkError &&
            (session.error == "空间音频不可用" || session.errorCode in 5000..5999)) {
            preservePlayback()
            cinemaFailed = true
            return@LaunchedEffect
        }
        if (session?.error != null && input != null && !standardOnly &&
            input.playingAudio in listOf(AudioQuality.HI_RES,AudioQuality.DOLBY) &&
            input.selectAudio(AudioQuality.AUTO,true).audio != input.audio) {
            preservePlayback()
            standardOnly = true
            switchingAudio = input.playingAudio
            qualityNotice = ""
            return@LaunchedEffect
        }
        if (networkError) {
            preservePlayback()
            streamError = null
            session.stopFailedTrack()
            val now = android.os.SystemClock.elapsedRealtime()
            if (lastRefresh?.let { now-it < 60_000 } == true) {
                exhausted = true
                return@LaunchedEffect
            }
            session.recordAddressRefresh()
            try {
                val tracks = Bili.playback(clip,input.quality,account).tracks
                val choices = tracks.preferCodec(preferredCodec)
                    .map { it.selectAudio(opts.audioQuality,standardOnly) }
                val fresh = refreshedTrack(input,choices)
                if (fresh != null) {
                    lastRefresh = android.os.SystemClock.elapsedRealtime()
                    videoTracks = tracks
                    remaining = choices.dropWhile { it !== fresh }.drop(1)
                    stream = fresh.copy(options = (input.options + fresh.options).distinct())
                    refreshRevision++
                    return@LaunchedEffect
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
              catch (e: Exception) { streamError = e.readable() }
            exhausted = true
            return@LaunchedEffect
        }
        if (session?.error != null && session.audioMode.spatial) {
            preservePlayback()
            audioFailed = true
            return@LaunchedEffect
        }
        if (session?.error != null && stereo) {
            switchStereo(false,true)
            return@LaunchedEffect
        }
        if (session?.error != null && input?.audio != null && !progressive) {
            if (session.position > 0) start = session.position
            previousAspect = session.aspect
            val next = remaining.firstOrNull()
            val reason = playbackFailure(session.errorCode,session.errorCause)
            qualityEvent(quality,input,next,reason,account.videoUser,session.errorCode)
            if (previousQuality == 0) previousQuality = input.quality
            if (next != null) {
                remaining = remaining.drop(1)
                stream = next
            } else {
                previousMarks = input.marks
                stream = null
                progressive = true
            }
            return@LaunchedEffect
        }
        if (reconnectDelay != null) {
            delay(reconnectDelay)
            autoplay = true
            refreshRevision++
            return@LaunchedEffect
        }
        if (session?.error != null && input != null && liveBackup != null) {
            failedLines = failedLines + input.liveIndex
            qualityNotice = "直播线路失败，已切换到线路 ${liveBackup+1}"
            stream = input.liveLine(liveBackup)
            return@LaunchedEffect
        }
        if (session != null && session.error != null && !fallback) {
            if (session.position > 0) start = session.position
            previousAspect = session.aspect
            fallback = true
        }
    }
    val currentSession by rememberUpdatedState(session)
    var streamRequest by remember { mutableIntStateOf(0) }
    var pendingQuality by remember(clip.key,progressive) { mutableStateOf<Int?>(null) }
    fun beginAttempt(q: Int) {
        if (session != null && session.ready) {
            preservePlayback()
            if (!session.immersive) autoplay = session.continuePlaying || session.ended
            if (session.error != null) autoplay = true
        }
        if (q != quality) prefs.edit().putInt(resolutionKey,q).apply()
        qualityNotice = ""
        remaining = emptyList()
        previousMarks = emptyList()
        previousQuality = 0
        trackOptions = emptyList()
        videoTracks = emptyList()
        stream = null; progressive = false; fallback = source.live; quality = q; attempt++
        if (source.live && session?.error != null) detail = null
        if (detail == null) reload++
    }
    fun retry(q: Int = quality) {
        pendingQuality = null
        beginAttempt(q)
        streamRequest++
    }
    // Live playback and H5 metadata start independently, with one stream request per attempt.
    LaunchedEffect(if (source.live) source.key else detail?.clip?.key, streamRequest, progressive, account.checking) {
        if (account.checking) return@LaunchedEffect
        val c = detail?.clip ?: source.takeIf { it.live } ?: return@LaunchedEffect
        val change = pendingQuality
        streamError = null
        try {
            val sources = Bili.playback(c,change ?: quality,account,progressive,previousMarks)
            val choices = sources.tracks.preferCodec(preferredCodec)
            val loaded = choices.first()
            if (change != null) {
                pendingQuality = null
                // Keep the old stream running until the new URL is available. Sample the
                // position here so a slow request doesn't rewind playback.
                if (currentSession !== session || session?.error != null) return@LaunchedEffect
                if (loaded.quality == input?.quality && loaded.quality != change) {
                    qualityNotice = "所选画质不可用，已保留当前画质"
                    return@LaunchedEffect
                }
                beginAttempt(change)
            }
            if (!anonymous && c.episode > 0 && !progressive && attempt == 0 && start == 0L && account.syncProgress &&
                account.historyUser != null && account.videoWeb === account.historyWeb && !source.localHistory && source.historyMs == null) {
                sources.resumeMs?.takeIf { it > 0 && (c.duration <= 0 || it < c.duration * 1000 - 3000) }?.let {
                    start = it
                    qualityNotice = "已从 ${timeLabel(it/1000)} 继续播放"
                }
            }
            videoTracks = sources.tracks
            remaining = choices.drop(1)
            if (loaded.audio != null) trackOptions = loaded.options
            stream = loaded.copy(options = (loaded.options + trackOptions).distinct())
            if (c.live && attempt > 0 && loaded.quality != quality)
                qualityNotice = "当前直播画质为 " + (loaded.labels[loaded.quality] ?: liveQualityLabel(loaded.quality))
            if (!c.live && !progressive && (sources.reason != QualityReason.MISSING || attempt > 0))
                previousQuality = quality
        }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) {
            if (change == null) streamError = e.readable()
            else {
                pendingQuality = null
                qualityNotice = "画质切换失败，已保留当前画质 · " + e.readable()
            }
        }
    }
    // Recoverable errors are handled above. Never flash the terminal retry panel between players.
    val recovering = if (networkError) !exhausted else session?.error != null && !restricted && (session.audioMode.spatial || stereo ||
        (input?.audio != null && !progressive) || !fallback || reconnectDelay != null || liveBackup != null)
    val failure = infoError ?: streamError ?: if (networkError && exhausted) "当前线路无法稳定播放，请重试或选择较低画质"
        else session?.error?.takeUnless { recovering }
    val active = session?.ready == true && !recovering && failure == null
    LaunchedEffect(session,active) {
        if (active && !source.live && input != null) {
            downgradeNotice(previousQuality,input.quality)?.let { qualityNotice = it }
            previousQuality = input.quality
            switchingAudio?.let { requested ->
                val actual = input.playingAudio
                qualityNotice = when {
                    actual == null -> "已回退到合并音轨"
                    actual != requested -> "${requested.label}加载失败，已回退到${input.audioLabel(actual)}"
                    else -> "音轨已切换 · ${input.audioLabel(actual)}"
                }
                switchingAudio = null
            }
        }
    }
    val timeline = rememberVideoTimeline(detail,input,cachedChapters,opts.timeline,opts.communitySources,
        session?.duration ?: 0L,reload)
    val marks = rememberPlayerMarks(session,timeline,panels.locked,clip.key)
    LaunchedEffect(conversionFailed) { if (conversionFailed) { delay(6000); conversionFailed = false } }

    LaunchedEffect(qualityNotice,active,pendingQuality) {
        if (active && pendingQuality == null && qualityNotice.isNotBlank()) { delay(4000); qualityNotice = "" }
    }
    val sourceAspect = session?.displayAspect ?: format.aspect(previousAspect)
    val aspect = framing.ratio.resolve(sourceAspect)
    val focused = panels.focused
    val density = LocalDensity.current
    val profile = PlayerHeightProfile.select(aspect,feed != null)
    var pictureHeight by remember(prefs,profile.key) {
        val saved = prefs.getInt(profile.key,0).takeIf { it > 0 }
        val restored = PlayerHeightProfile.restore(profile,saved)
        if (saved != null && saved != restored) prefs.edit().putInt(profile.key,restored).apply()
        mutableIntStateOf(restored)
    }
    val detachedBar = !source.live && opts.autoHideControls
    val layout = PlayerSize.fit(panels.focusHeight ?: pictureHeight,aspect,detachedBar)
    val portrait = sourceAspect < 1f || aspect < 1f
    val belowPicture = detachedBar || !panels.locked
    var barSize by remember { mutableStateOf(IntSize.Zero) }
    val barWidth = with(density) { barSize.width.toDp().value.roundToInt() }
    val barHeight = with(density) { barSize.height.toDp().value.roundToInt() }
    val sideHeight = layout.sideHeight(barWidth,barHeight,belowPicture,opts.matchPictureHeight)
    // Persist the last accepted size even when another clip is opened immediately after a drag.
    DisposableEffect(prefs,profile.key) {
        onDispose { prefs.edit().putInt(profile.key,pictureHeight).apply() }
    }
    val minimum = PlayerSize.fit(PlayerSize.MIN,aspect,detachedBar)
    val maximum = PlayerSize.fit(PlayerSize.MAX,aspect,detachedBar)
    val bounds = Modifier.windowConstraints(minWidth = minimum.windowWidth.dp, minHeight = minimum.windowHeight.dp,
        maxWidth = maximum.windowWidth.dp, maxHeight = maximum.windowHeight.dp)
    // PICO opens a registered container at its default size. Keep its content
    // transparent until the first requested size is measured or the system times out.
    var opening by remember { mutableStateOf(feed == null && !source.live) }
    val canSize = !opening || source.videoAspect != null || preview?.aspect != null ||
        detail?.clip?.videoAspect != null || stream != null || failure != null
    // System drags are observed below. Only explicit mode or aspect changes request a resize.
    LaunchedEffect(aspect,focused,profile,canSize,detachedBar) {
        if (!canSize) return@LaunchedEffect
        val sent = with(density) {
            SpatialContainerUtils.resizeCurrentWindowContainer(context,layout.windowWidth.dp.roundToPx(),layout.windowHeight.dp.roundToPx())
        }
        android.util.Log.i("BiCoBiCo","Player fit ${layout.width}x${layout.height} dp, sent=$sent")
    }
    if (opening && failure != null) SideEffect { opening = false }
    if (opening && failure == null) {
        LaunchedEffect(canSize) {
            delay(if (canSize) 500L else 600L)
            opening = false
        }
        BoxWithConstraints(if (canSize) bounds.fillMaxSize() else Modifier.fillMaxSize()) {
            if (canSize && layout.matchesWindow(maxWidth.value,maxHeight.value)) {
                SideEffect { opening = false }
            }
        }
        return
    }
    val parts = detail?.parts.orEmpty()
    val currentIndex = parts.indexOfFirst { it.key == clip.key }
    val nextPart = if (currentIndex >= 0) parts.getOrNull(currentIndex+1) else null

    val previousPart = parts.getOrNull(currentIndex - 1)
    val showParts = parts.size > 1 && currentIndex >= 0
    val navigationButtons = when {
        clip.live -> null
        feed != null -> PlayerNavigation(
            previous = if (feed.queue.history.size > 1) feed::back else null,
            next = if (feed.queue.upcoming.isNotEmpty()) ({ feed.advance() }) else null
        )
        showParts -> PlayerNavigation(
            previous = previousPart?.let { part -> { open(part.copy(explicitPart = true)) } },
            next = nextPart?.let { part -> { open(part.copy(explicitPart = true)) } }
        )
        else -> null
    }
    val playlist = detail?.playlist
    val queue = playlist?.videos.orEmpty()
    val queueIndex = remember(queue,clip.bvid) { queue.indexOfFirst { it.bvid == clip.bvid } }
    val nextClip = if (feed != null) feed.queue.upcoming.firstOrNull() else nextPart ?: queue.getOrNull(queueIndex+1)
    val autoNext = if (feed != null) feed.automatic && !feed.editing else opts.autoNext
    LaunchedEffect(session,session?.ended,autoNext,nextClip?.key,feed) {
        if (session?.ended == true && autoNext && nextClip != null && !clip.live) {
            delay(900)
            if (!session.ended) return@LaunchedEffect
            if (feed == null) open(if (nextPart != null) nextClip.copy(explicitPart = true) else nextClip)
            else if (feed.queue.current == source && !feed.editing && feed.automatic) feed.advance(nextClip)
        }
    }
    val immersive = stage.visible
    val sourceRatio = clip.videoAspect ?: session?.decodedAspect
        ?: input?.takeIf { it.width > 0 && it.height > 0 }?.let { it.width.toFloat()/it.height }
    val suggestion = LayoutSuggestion(hints,sourceRatio,session?.sourcePacking)
    // A track's stereo flag can arrive after the marked video's window preview was created.
    // Never change the user's view when refreshing a stream or returning from Full Space.
    LaunchedEffect(stage,session,session?.ready,suggestion) {
        if (initialPreview && format.vr && session?.ready == true && !stage.visible && !stage.enterRequested) {
            val next = layouts.resolve(format.projection,suggestion)
            if (next != stage.format) {
                changeOutput(next,false)
                stage.select(next)
            }
        }
    }
    fun selectFormat(next: VideoFormat, enter: Boolean = false) {
        initialPreview = false
        if (!stage.visible && next != stage.format) changeOutput(next,convert && !next.render)
        stage.select(next,enter)
    }
    fun selectPacking(packing: Packing?) {
        val projection = stage.format.projection
        layouts.choose(projection,packing)
        selectFormat(layouts.resolve(projection,suggestion))
    }
    fun adjustView(view: ViewAngle) {
        val previous = viewState.value
        session?.look(view)
        if (format.output(stereo,previous) != format.output(stereo,view)) changeOutput(format,stereo)
    }
    val formatMenu: @Composable (Boolean,() -> Unit) -> Unit = { compact,dismiss ->
        FormatPopup(format,session,compact,dismiss, recommended = hints.recommended(marked),
            resolve = { layouts.resolve(it,suggestion) }, adjust = ::adjustView,
            project = { selectFormat(it,enter = !stage.visible && it.vr) },
            pack = ::selectPacking, reset = {
                layouts.choose(format.projection,null)
                adjustView(ViewAngle())
                val projection = if (stage.visible) format.projection else defaultProjection
                selectFormat(layouts.resolve(projection,suggestion))
            })
    }
    // A first switch from direct playback may still be creating the GL input.
    // Consume a user request once the current session can actually present it.
    LaunchedEffect(stage,stage.enterRequested,session,session?.panoramaReady,format) {
        if (!stage.enterRequested || session?.panoramaReady != true || session.format != stage.format) return@LaunchedEffect
        if (!stage.open(closePlayer)) {
            qualityNotice = "无法进入全景，已保留画布播放"
            return@LaunchedEffect
        }
        stageScope.launch {
            if (PanoramaStage.owner !== stage) return@launch
            val result = runCatching { stageNavigator.openStage(PANORAMA_STAGE,StageStyle.Full) }
            android.util.Log.i("BiCoBiCo","Open panorama "+result)
            if (result.getOrNull() !is OpenStageResult.Allowed) {
                stage.clear()
                qualityNotice = "无法进入全景，已保留画布播放"
            }
        }
    }
    // A quality request can temporarily remove the player. Keep the stage and its controls alive.
    SideEffect { if (immersive) stage.bind(session) }
    LaunchedEffect(immersive,stage.failed,session?.panoramaFailed) {
        if (immersive && (stage.failed || session?.panoramaFailed == true)) {
            qualityNotice = "全景画面不可用，已恢复画布播放"
            exitStage()
        }
    }
    DisposableEffect(immersive) {
        // Hiding only the Android view leaves its system handle in Full Space.
        val home = navigation.homeWindow.takeIf { immersive }
        val minimized = home?.minimizeContainer?.invoke() == true
        if (minimized) restoreStageHome = home?.restoreContainer
        val fallback = home.takeIf { !minimized && !account.autoHideHome }
        fallback?.hide()
        onDispose {
            restoreHome()
            fallback?.restore()
        }
    }
    DisposableEffect(stage) {
        onDispose {
            if (PanoramaStage.owner === stage) {
                restoreHome()
                stage.clear()
                stageScope.launch(kotlinx.coroutines.NonCancellable) { stageNavigator.closeStage() }
            }
        }
    }
    // The unlock button and the full-space panorama toolbar must remain reachable.
    val bar = if (detachedBar && !panels.locked && !immersive && active) {
        remember(clip.key) { PlayerBarVisibility() }
    } else null
    val barVisible = bar?.visible != false
    if (session?.previewMs == null) bar?.Timer()
    val settingsVisible = if (focused) panels.focusSettings else panels.settingsOpen
    var detailPage by remember(clip.key,panels.locked,focused,immersive) {
        mutableStateOf<SettingsDetail?>(null)
    }
    fun setSettings(open: Boolean, page: SettingsDetail? = null) {
        detailPage = page
        if (focused) panels.focusSettings = open else panels.settingsOpen = open
    }
    var guideToken by remember(session,opts) { mutableStateOf(WheelGuide(opts.guideInput)) }
    fun practiceWheel() {
        val next = WheelGuide(opts.guideInput)
        if (session?.pauseForGuide(next,manual = true) == true) {
            guideToken = next
            if (opts.guidePage == GestureGuidePage.CHOOSE) opts.chooseGestureMode(GestureMode.WHEEL)
            setSettings(false)
        } else if (session?.pausedFor(guideToken) == true) {
            setSettings(false)
        } else qualityNotice = "请在视频加载完成后再试"
    }
    val subtitles = rememberSubtitles(detail?.clip,cachedSubtitles,settingsVisible && panels.settingsTab == 0,prefs)
    val windowShortcuts = remember(prefs,source.live) { ShortcutPreferences(prefs,ShortcutMode(source.live,false)) }
    val panoramaShortcuts = remember(prefs,source.live) { ShortcutPreferences(prefs,ShortcutMode(source.live,true)) }
    val shortcuts = if (immersive) panoramaShortcuts else windowShortcuts
    val controls = remember(shortcuts,shortcuts.order,layout.windowWidth,account.autoHideHome,navigationButtons != null,focused) {
        shortcuts.mode.layout(layout.windowWidth,shortcuts.order,account.autoHideHome,navigationButtons != null,focused)
    }
    val settingsContent: @Composable () -> Unit = {
        val playbackScroll = rememberScrollState()
        Column(Modifier.fillMaxSize().observeBarActivity(bar).padding(horizontal = 16.dp)) {
            val page = detailPage
            if (page != null) {
                Row(Modifier.fillMaxWidth().height(54.dp),verticalAlignment = Alignment.CenterVertically) {
                    BackButton { detailPage = null }
                    Box(Modifier.weight(1f),contentAlignment = Alignment.Center) {
                        Text(page.title,color = primary,fontSize = 18.sp,fontWeight = FontWeight.Medium)
                    }
                    Tool(R.drawable.ic_cross,"关闭播放与弹幕设置") { setSettings(false) }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (page) {
                        SettingsDetail.SHORTCUTS -> {
                            var fullSpace by remember { mutableStateOf(false) }
                            OptionGrid(listOf("窗口","全景"),if (fullSpace) 1 else 0,2) { fullSpace = it == 1 }
                            val edit = if (fullSpace) panoramaShortcuts else windowShortcuts
                            val preview = if (edit == shortcuts) controls else edit.mode.layout(
                                layout.windowWidth,edit.order,account.autoHideHome,navigationButtons != null,focused)
                            ShortcutEditor(edit.mode,edit.order,preview,edit::save)
                        }
                        SettingsDetail.SOURCES -> CommunitySettings(opts)
                        SettingsDetail.TUNING -> key(opts.audioMode) { ManualTuning(opts.sound,input?.measuredI != null) }
                        SettingsDetail.SPEED -> key(input,ordinary) {
                            CdnSettings(session,input,ordinary,selectedLine,::selectLine)
                        }
                    }
                }
                return@Column
            }
            val categories = settingsTabs.indices.toList()
            val motion = rememberPanelMotion(categories,panels.settingsTab) { panels.settingsTab = it }
            Row(Modifier.fillMaxWidth().height(54.dp),verticalAlignment = Alignment.CenterVertically) {
                Tool(R.drawable.ic_cross,"关闭播放与弹幕设置") { setSettings(false) }
                SettingsTabs(panels,motion,Modifier.weight(1f))
            }
            PanelPager(categories,motion,
                enabled = !panels.locked) { category ->
                if (category == INFO_TAB) {
                    PlaybackInfoPanel(clip,playingTitle,quality,input,session,Modifier.weight(1f))
                    return@PanelPager
                }
                val scroll = if (category == 0) playbackScroll else rememberScrollState()
                Column(Modifier.weight(1f).verticalScroll(scroll).padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (conversionFailed) Text("实时转换不可用，已恢复 2D", color = pink)
                    if (category == 0 && !clip.live) SubtitleSettings(subtitles)
                    PlaybackSettings(panels,category,framing,session,clip.live,opts,videoSpeed,stereo,active,{ switchStereo(it) },::switchAudio,::switchQuality,::preservePlayback,
                        input,ordinary,selectedLine,::selectLine,
                        feed,barOverhangs = layout.barOverhangs(barWidth),openDetail = { detailPage = it },
                        practiceWheel = if (immersive) null else ::practiceWheel)
                    if (category == 1 && (bulletError || (active && dan && !clip.live && archive.ready && bullets.isEmpty())))
                        SettingHint(archive.failure ?: if (archive.filtered) "没有符合显示条件的弹幕" else "当前分段暂无弹幕",Modifier.padding(horizontal = 4.dp))
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (active && marks != null && !panels.locked) {
            val noticeTop = if (!barVisible) 16.dp else if (immersive || barHeight <= 0) 36.dp
                else (layout.barBottom(barHeight,belowPicture) - layout.windowHeight + 16).dp
            SkipNotice(session,marks,maxWidth,noticeTop)
        }
        if (!immersive && active && marks != null && session.duration > 0 && timeline.showTopBar) {
            TopTimeline(session,timeline,marks,maxWidth,panels.locked,opts.showTopLabels)
        }
    }

    val commentScope = rememberCoroutineScope()
    val commentState = remember { Replies(commentScope).apply { newest = panels.newest } }
    LaunchedEffect(source.noticeThread) {
        if (source.noticeThread != null) {
            panels.right = 2
            panels.focusHeight = null
        }
    }
    val seasons = detail?.seasons.orEmpty()
    var browseId by remember(clip.season,seasons) { mutableLongStateOf(clip.season) }
    val browsing = seasons.firstOrNull { it.season == browseId }
    val otherSeason = browsing?.takeIf { it.season != clip.season }
    var retrySeason by remember(otherSeason) { mutableIntStateOf(0) }
    var browseDetail by remember(otherSeason) { mutableStateOf<Detail?>(null) }
    var seasonError by remember(otherSeason) { mutableStateOf<String?>(null) }
    LaunchedEffect(otherSeason,retrySeason,account.revision) {
        if (otherSeason == null) return@LaunchedEffect
        seasonError = null
        try {
            browseDetail = account.details(otherSeason)
        } catch (e: Exception) { seasonError = e.readable() }
    }
    val browsed = if (otherSeason == null) detail else browseDetail
    val groups = browsed?.episodeGroups.orEmpty()
    var group by remember(browseId,groups,clip.key) {
        mutableIntStateOf(groups.indexOfFirst { (_,items) -> items.any { it.key == clip.key } }.coerceAtLeast(0))
    }
    val displayed = groups.getOrNull(group)?.second ?: browsed?.parts.orEmpty()
    val hasEpisodes = parts.size > 1 || seasons.isNotEmpty() || groups.size > 1
    val introState = rememberSaveableStateHolder()
    var listWindow by remember(clip.key) { mutableStateOf<PlayerList?>(null) }
    val listContent: @Composable (PlayerList,Boolean) -> Unit = { list,full ->
        val changeView = { listWindow = if (full) null else list }
        when (list) {
            PlayerList.EPISODES -> EpisodeList(seasons,browseId,{ browseId = it },groups,group,{ group = it },
                displayed,clip,panels,full,changeView,loading = otherSeason != null && browseDetail == null,
                error = seasonError,retry = { retrySeason++ }) { part ->
                    listWindow = null
                    open(part)
                }
            PlayerList.QUEUE -> VideoQueue(playlist,feed,clip,panels.locked,full,changeView) {
                listWindow = null
                open(it)
            }
        }
    }
    val suggestions = recommendations.filterNot { it.key in account.hidden || "mid:${it.mid}" in account.hidden }
    val sections = listOfNotNull("简介","章节".takeIf { timeline.showChapterTab })
    val leftTab = panels.left.takeIf { it in sections } ?: "简介"
    val leftTransparent = clip.live && !panels.settingsOpen && !videoActions.previewCard
    val activeList = listWindow.takeUnless { panels.settingsOpen || videoActions.previewCard || clip.live }
    if (!focused && !immersive && activeList != null) {
        // Use a separate side window at the same hinge, leaving the video unobstructed.
        PlayerSideWindow(SubwindowPlacement.Left,opts.panelTilt,sideHeight) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) { listContent(activeList,true) }
        }
    } else if (!focused && !immersive) PlayerSideWindow(SubwindowPlacement.Left,opts.panelTilt,sideHeight,transparent = leftTransparent) {
        if (panels.settingsOpen) {
            settingsContent()
        } else if (videoActions.previewCard) {
            val info = detail?.info
            Box(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                key(clip.key,clip.cid) {
                    ShareCardPreview(clip.copy(
                        title = info?.title.orEmpty().ifBlank { clip.title },
                        face = info?.avatar.orEmpty().ifBlank { clip.face },
                        danmaku = info?.danmaku ?: clip.danmaku
                    )) { videoActions.previewCard = false }
                }
            }
        } else if (clip.live) {
            LiveLeftPanel(clip,detail?.info,videoActions,suggestions,recLoading,recError || infoError != null,
                locked = panels.locked,
                onSearchTag = { navigation.searchTag(context,it) },
                onRefresh = { reload++; relatedRequest++ },
                onOpen = { if (!panels.locked) open(it) })
        } else {
            val motion = rememberPanelMotion(sections,leftTab) { panels.left = it }
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).panelSwipe(sections,motion)) {
                if (sections.size > 1) {
                    Row(Modifier.fillMaxWidth().height(48.dp).tabIndicator(motion)) {
                        sections.forEachIndexed { index,name ->
                            PlayerTab(name,leftTab == name,motion,index,Modifier.weight(1f)) { panels.left = name }
                        }
                    }
                    PlayerPanelDivider()
                }
                PanelPager(sections,motion,enabled = false) { section ->
                    if (section == "章节") {
                        ChapterList(session,timeline.chapters,panels.locked)
                    } else introState.SaveableStateProvider(clip.key) {
                        PullRefresh(refresh = { if (otherSeason != null) retrySeason++ else reload++ }) {
                            IntroList {
                                item(key = "intro") {
                                    Column(Modifier.padding(top = 16.dp),verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        VideoDetails(clip,detail?.info,videoActions,session,loadTags = feed == null) { navigation.searchTag(context,it) }
                                        if (clip.season > 0) FollowSeason(account,clip.season,clip.cinema)
                                    }
                                }
                                if (hasEpisodes) item("parts") {
                                    Column(Modifier.fillMaxWidth()) { listContent(PlayerList.EPISODES,false) }
                                }
                                if (feed != null || queue.isNotEmpty()) item("queue") {
                                    Column(Modifier.fillMaxWidth()) { listContent(PlayerList.QUEUE,false) }
                                }
                                item(key = "related",contentType = "related") {
                                    LaunchedEffect(Unit) { requestRelated = true }
                                    PlayerPanelDivider()
                                    Section(when {
                                        recError -> "热门推荐"
                                        clip.cinema -> "相关影视"
                                        clip.season > 0 -> "相关番剧"
                                        else -> "相关视频"
                                    })
                                }
                                if (suggestions.isEmpty()) item(contentType = "related") {
                                    when {
                                        recLoading -> Text("正在查找相关内容…",color = secondary)
                                        recError || infoError != null -> Notice("推荐暂不可用") { reload++ }
                                        else -> Notice("暂无相关推荐") { relatedRequest++ }
                                    }
                                }
                                items(suggestions.take(12),contentType = { "related" }) { item ->
                                    Related(item) { if (!panels.locked) open(item) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    BoxWithConstraints(bounds.fillMaxSize()) {
        val measured = PlayerSize.fit(PlayerSize.pictureHeight(maxHeight.value.roundToInt(),detachedBar),aspect,detachedBar)
        LaunchedEffect(aspect,profile,maxWidth,maxHeight,detachedBar) {
            // Ignore intermediate dimensions from the previous video while PICO changes the aspect.
            val windowWidth = maxWidth.value.roundToInt()
            val windowHeight = maxHeight.value.roundToInt()
            // Narrow videos can have transparent side margins imposed by the 320 dp system minimum.
            if (abs(measured.windowHeight - windowHeight) <= 2 &&
                (abs(measured.windowWidth - windowWidth) <= 3 ||
                 (measured.width <= windowWidth && aspect < 1f && windowWidth <= windowHeight))) {
                if (focused) panels.focusHeight = measured.height else pictureHeight = measured.height
                delay(250)
                if (!focused) prefs.edit().putInt(profile.key,measured.height).putFloat("lastAspect",sourceAspect).apply()
                android.util.Log.i("BiCoBiCo","Player measured ${measured.width}x${measured.height} dp, window ${windowWidth}x${windowHeight}")
            }
        }
        // The transparent space below the picture still receives gaze pinches
        // ahead of a tilted Augment. Measure after padding to exclude it from input.
        val pictureInput = if (belowPicture || immersive) {
            val view = LocalView.current
            DisposableEffect(view) {
                onDispose { view.rootSurfaceControl?.setTouchableRegion(null) }
            }
            remember(view) {
                Modifier.onSizeChanged { size ->
                    view.rootSurfaceControl?.setTouchableRegion(Region(0,0,size.width,size.height))
                }
            }
        } else Modifier
        Box(Modifier.fillMaxSize().padding(bottom = maxHeight * layout.toolbarFraction)
            .then(pictureInput).clip(RoundedCornerShape(22.dp))
            .background(if (active) Color.Transparent else Color.Black), contentAlignment = Alignment.Center) {
            if (input != null && session != null && failure == null) {
                key(session) {
                    // Window focus is independent of the player's full-screen focus mode.
                    val spatial = LocalSpatialContainerStateManager.current
                    val windowFocused = spatial.isFocused.value
                    val showOverlay = windowFocused || (spatial.isOnstage.value && spatial.isSighted.value)
                    val wheelMode = opts.gestures.mode == GestureMode.WHEEL
                    val guide = activeGestureGuide(session,opts,guideToken,!panels.locked && !immersive)
                    val practice = guide?.takeIf { opts.guidePage == GestureGuidePage.PRACTICE }
                    val dialogOpen = guide != null && practice == null
                    Box(Modifier.aspectRatio(aspect).observeBarActivity(bar)
                        .panoramaInput(session,panels.locked || wheelMode || dialogOpen,bar)) {
                        PlaybackGestures(session,clip,opts,panels.locked || dialogOpen,bar,timeline.chapters,practice,onFocus = { requested ->
                            if (requested != panels.focused) panels.toggleFocus(pictureHeight,aspect)
                        },bullets = { links ->
                            if (guide == null && !immersive && overlayOpacity > 0f && showOverlay)
                                BulletLayer(session,bullets,chat,overlayOpacity,size,rows,opts.danDuration,windowFocused,opts.spatialDan,links,opts.danStyle)
                        }) {
                            if (!session.stereo && !format.vr && framing.fit == PictureFit.FIT) {
                                val rect = videoRect(session.displayAspect,aspect,framing.fit)
                                Canvas(Modifier.fillMaxSize()) {
                                    val dx = this.size.width*(1-rect.width)*.5f
                                    val dy = this.size.height*(1-rect.height)*.5f
                                    if (dx > 1) {
                                        drawRect(Color.Black,size = this.size.copy(width = dx))
                                        drawRect(Color.Black,androidx.compose.ui.geometry.Offset(this.size.width-dx,0f),this.size.copy(width = dx))
                                    }
                                    if (dy > 1) {
                                        drawRect(Color.Black,size = this.size.copy(height = dy))
                                        drawRect(Color.Black,androidx.compose.ui.geometry.Offset(0f,this.size.height-dy),this.size.copy(height = dy))
                                    }
                                }
                            }
                            VideoPanel(session,input,start,framing.fit,windowFocused)
                        }
                        if (guide == null && showOverlay) subtitles.timeline?.let {
                            SubtitleLayer(session,it,Modifier.align(Alignment.BottomCenter).zOffset { 14.dp.toPx() })
                        }
                    }
                    // Keep the controls outside the gesture target, even on narrow portrait videos.
                    if (guide != null) {
                        val resume = { session.inputBlurred(guide) }
                        if (practice != null) WheelGuideMenu(practice,session.live,session.playRequested,resume)
                        else GestureModeDialog(opts.guidePage,guide.input,opts::chooseGestureMode,resume)
                    }
                }
            }
            if (qualityNotice.isNotEmpty() && active) Text(qualityNotice, color = Color.White,
                modifier = Modifier.align(Alignment.BottomCenter).zOffset { 16.dp.toPx() }.background(Color.Black.copy(.7f)).padding(12.dp))
            if (conversionFailed && active) Text("实时转换不可用，已恢复 2D", color = Color.White,
                modifier = Modifier.align(Alignment.BottomCenter).zOffset { 16.dp.toPx() }.background(Color.Black.copy(.7f)).padding(12.dp))
            if (failure != null) Column(horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text(failure, color = Color.White, fontSize = 20.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.background(Color.White.copy(.8f),androidx.compose.foundation.shape.CircleShape)) {
                        RefreshButton("重试播放") {
                            if (networkError) {
                                lastRefresh = null
                                exhausted = false
                                manualRefresh++
                            } else retry()
                        }
                    }
                    if (networkError) {
                        remaining.firstOrNull { it.quality < input.quality }?.let { lower ->
                            Text("改用 " + qualityLabel(lower.quality),color = Color.Black,fontSize = 16.sp,
                                modifier = Modifier.background(Color.White.copy(.85f),RoundedCornerShape(19.dp))
                                    .target(RoundedCornerShape(19.dp)) {
                                        lastRefresh = null
                                        remaining = remaining.dropWhile { it !== lower }.drop(1)
                                        streamError = null
                                        stream = lower
                                    }.padding(horizontal = 16.dp,vertical = 9.dp))
                        }
                    }
                }
            } else if (source.live && session?.playing == true && !session.rendered) Text("正在等待直播首帧…",color = Color.White,fontSize = 20.sp)
            else if (!active && switchingAudio != null && !networkError && input?.playingAudio != null)
                Text("正在${if (standardOnly) "回退到" else "切换到"}${input.audioLabel(requireNotNull(input.playingAudio))}…",
                    color = Color.White,fontSize = 20.sp)
            else if (!active) Text(if (networkError) "正在刷新播放地址…" else if (source.live) "正在连接直播…" else if (fallback) "正在尝试兼容播放…" else "正在加载视频…",
                color = Color.White, fontSize = 20.sp)
        }
    }
    // Keep the controls and their menus visually above the canvas.
    BoxWithConstraints(Modifier.fillMaxSize().zIndex(10f)) {
        key(maxWidth) {
            PlayerTools(session,active,layout,shortcuts.mode,controls,sideHeight,
                belowPicture = immersive || belowPicture, bar = bar,
                onBarSize = { if (!immersive) barSize = it },
                returnHome = closePlayer.takeIf { account.autoHideHome }, settings = settingsVisible, focused = focused && !immersive,
                locked = panels.locked && !immersive, unlock = { panels.locked = false },
                toggleFocus = { panels.toggleFocus(pictureHeight,aspect) },
                reconnect = { retry() },toggleSettings = { setSettings(!settingsVisible) },
                openShortcuts = {
                    panels.settingsTab = 0
                    setSettings(true,SettingsDetail.SHORTCUTS)
                },
                settingsContent = settingsContent,subtitles = subtitles,navigation = navigationButtons,opts = opts,
                input = input,qualityReady = pendingQuality == null,changeAudio = ::switchQuality,
                videoTracks = videoTracks,preferredCodec = preferredCodec,changeCodec = ::switchCodec,
                changeQuality = { q ->
                    if (immersive && !progressive) {
                        pendingQuality = q
                        qualityNotice = "正在切换画质…"
                        streamRequest++
                    } else retry(q)
                },
                stereo = stereo,changeStereo = { switchStereo(it) },formatSelected = !immersive && format.render,
                formatMenu = { dismiss -> formatMenu(portrait,dismiss) },videoSpeed = videoSpeed,
                panorama = if (!immersive) null else PanoramaControls(format.packing,
                    suggestion.packingFor(format.projection),layouts.isManual(format.projection),::selectPacking,::exitStage),
                loading = (!active || session.recovering) && failure == null)
        }
    }
    if (!focused && !immersive) CommentPanel(clip, detail?.info?.replies, commentState, panels,notice = source.noticeThread,tilt = opts.panelTilt,
        sideHeight = controls.commentHeight(sideHeight,panels.locked),
        live = source.live,player = session,feedSettings = if (feed == null) null else ({
            if (panels.locked) Notice("解锁播放控制后可调整设置")
            else FeedSettings(feed,exit = { open(source) })
        }),danmaku = {
            if (source.live) {
                LiveDanmakuPanel(clip,session,chat,roomError,onReconnect = { chatRequest++ })
            } else {
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).fillMaxWidth()) {
                        BulletTimeline(session,archive,segmentCount)
                    }
                    DanmakuComposer(clip,session) { posted -> archive.add(posted) }
                }
            }
        })
}

@Composable internal fun Section(title: String) {
    Text(title, color = primary, fontWeight = FontWeight.Bold, fontSize = 19.sp, modifier = Modifier.padding(vertical = 5.dp))
}

@Composable internal fun Related(c: Clip, enabled: Boolean = true, click: () -> Unit) =
    VideoCardWithMenu(c.takeIf { it.episode == 0L }) { menuSlot ->
    val preview = rememberPreviewFocus(c.key)
    val cardShape = RoundedCornerShape(16.dp)
    val coverShape = RoundedCornerShape(10.dp)
    Column(Modifier.fillMaxWidth().videoCardScale(preview, scale = 1.035f, enabled = enabled)
        .background(primary.copy(.045f),cardShape).padding(9.dp)) {
        Row(Modifier.fillMaxWidth().previewFocus(preview).then(if (enabled) Modifier.videoCardTarget(RoundedCornerShape(12.dp),click) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.fillMaxWidth(.36f).aspectRatio(1.6f).clip(coverShape)) {
                VideoCover(c,preview,Modifier.fillMaxSize(),320)
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(c.title, color = primary, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val stats = listOfNotNull(c.duration.takeIf { it > 0 }?.let { timeLabel(it) },
                    c.views.takeIf { it > 0 }?.let { countLabel(it) + if (c.live) " 人气" else " 播放" },
                    c.danmaku?.let { countLabel(it) + " 弹幕" }).joinToString(" · ")
                if (stats.isNotEmpty()) Text(stats, color = secondary, fontSize = 13.sp)
            }
        }
        if (c.episode == 0L) Row(Modifier.videoCardStandalone(preview),verticalAlignment = Alignment.CenterVertically) {
            Text(c.author,Modifier.weight(1f).cardAuthor(c.mid),color = secondary,fontSize = 15.sp,
                maxLines = 1,overflow = TextOverflow.Ellipsis)
            menuSlot()
        }
    }
}

@Composable
private fun FollowSeason(account: Account, season: Long, cinema: Boolean) {
    val scope = rememberCoroutineScope()
    var followed by remember(season) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    LaunchedEffect(account.revision, season) {
        if (account.user != null) try {
            val info = account.get("/pgc/view/web/season/user/status?season_id=$season")
            followed = info.optInt("follow") == 1
        } catch (e: Exception) { e.readable() }
    }
    val action = if (cinema) "追剧" else "追番"
    Action(if (followed) "取消$action" else action, !followed, !busy) {
        busy = true
        scope.launch {
            try {
                val verb = if (followed) "del" else "add"
                account.submit("/pgc/web/follow/$verb",mapOf("season_id" to season.toString()))
                followed = !followed
                status = ""
            } catch (e: Exception) { status = e.readable() }
            finally { busy = false }
        }
    }
    if (status.isNotEmpty()) Text(status,color = secondary,fontSize = 16.sp)
}

internal enum class SettingsDetail(val title: String) {
    SOURCES("来源与类型"), SPEED("线路测速"), TUNING("声音调节"), SHORTCUTS("自定义快捷按钮")
}
