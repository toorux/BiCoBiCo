package ink.tooru.bicobico.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Format
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.DecoderReuseEvaluation
import ink.tooru.bicobico.data.MediaDetail
import ink.tooru.bicobico.data.playbackFailure
import ink.tooru.bicobico.data.QualityReason
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import ink.tooru.bicobico.data.NetworkCompatibility
import ink.tooru.bicobico.data.smartNetwork
import ink.tooru.bicobico.data.singleAttempt
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import android.net.Uri
import java.io.IOException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.SortAsUIElementComponent
import com.pico.spatial.core.ecs.VideoComponent
import com.pico.spatial.core.ecs.VideoPlayerComponent
import com.pico.spatial.core.ecs.resource.VideoMaterial
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.SurfaceRenderTexture
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.video.CypressMediaPlayer
import com.pico.spatial.core.ecs.video.CypressMediaPlayerErrorCode
import com.pico.spatial.core.ecs.video.CypressMediaPlayerCallback
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.layout.depth
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import ink.tooru.bicobico.data.Bili
import ink.tooru.bicobico.data.RequestStage
import ink.tooru.bicobico.data.AppEvent
import ink.tooru.bicobico.data.Diagnostics
import ink.tooru.bicobico.data.Metric
import ink.tooru.bicobico.data.PlaybackMetrics
import ink.tooru.bicobico.data.Stream
import ink.tooru.bicobico.data.AudioQuality
import ink.tooru.bicobico.data.playingAudio
import ink.tooru.bicobico.data.softwareDolbyAvailable
import kotlinx.coroutines.delay

// Keep media independent of API cookies, metrics and the API's whole-call timeout.
internal fun playbackClient(dash: Boolean, recovery: ink.tooru.bicobico.data.NetworkRecovery = NetworkCompatibility.recovery) =
    okhttp3.OkHttpClient.Builder().singleAttempt().smartNetwork(recovery)
        .connectTimeout(3500,java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(if (dash) 3500L else DefaultHttpDataSource.DEFAULT_READ_TIMEOUT_MILLIS.toLong(),
            java.util.concurrent.TimeUnit.MILLISECONDS)
        .followSslRedirects(false).build()

private val dashClient by lazy { playbackClient(true) }
private val streamClient by lazy { playbackClient(false) }

internal fun playbackHttp(dash: Boolean, live: Boolean = false): HttpDataSource.Factory {
    val agent = if (dash || live) Bili.WEB_UA else Bili.UA
    val factory: HttpDataSource.Factory = if (NetworkCompatibility.options.enabled)
        OkHttpDataSource.Factory(if (dash) dashClient else streamClient).setUserAgent(agent)
    else DefaultHttpDataSource.Factory().setUserAgent(agent).setConnectTimeoutMs(3500).apply {
        if (dash) setReadTimeoutMs(3500)
    }
    return factory.setDefaultRequestProperties(if (live) mapOf("Referer" to "https://live.bilibili.com/") else
        mapOf("Referer" to "https://www.bilibili.com/", "Origin" to "https://www.bilibili.com"))
}

internal fun mediaFailure(error: IOException): Long {
    if (error is HttpDataSource.InvalidResponseCodeException) return error.responseCode.toLong()
    return when (error.cause ?: error) {
        is java.net.UnknownHostException -> -2
        is javax.net.ssl.SSLException -> -3
        is java.io.InterruptedIOException -> -4
        else -> -5
    }
}

private class MediaRetry(attempts: Int) :
    androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(attempts) {
    override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (info.exception.mediaDenied()) androidx.media3.common.C.TIME_UNSET else super.getRetryDelayMsFor(info)
}

/** Keep retries on the same track and preserve byte offsets on seeks. */
private class TrackSource(private val factory: HttpDataSource.Factory, private val session: Long,
                          private val track: CdnTrack) : androidx.media3.datasource.BaseDataSource(true) {
    private class Connection(val http: HttpDataSource, override val index: Int, override val length: Long,
                             override val total: Long, val buffer: ByteArray, val buffered: Int) : RangeInput {
        var offset = 0
        override fun read(out: ByteArray, offset: Int, length: Int): Int {
            if (this.offset >= buffered) return http.read(out,offset,length)
            val n = minOf(length,buffered-this.offset)
            buffer.copyInto(out,offset,this.offset,this.offset+n)
            this.offset += n
            return n
        }
        override fun close() = http.close()
    }
    private var reader: CdnReader? = null
    private val current get() = reader?.active as? Connection
    override fun getUri() = current?.http?.uri
    override fun getResponseHeaders() = current?.http?.responseHeaders ?: emptyMap()
    private var lastOpen: MediaDetail? = null
    private val stage = if (track.audio) RequestStage.AUDIO else RequestStage.VIDEO

    private fun detail(index: Int, http: HttpDataSource, status: Int = http.responseCode) =
        MediaDetail(session,"request",audio = if (track.audio) 1 else 0,route = index,
            host = http.uri?.host ?: track.hosts[index],httpStatus = status)

    private fun record(index: Int, http: HttpDataSource, error: IOException, reading: Boolean) {
        if (Thread.currentThread().isInterrupted) return
        val status = (error as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: http.responseCode
        Diagnostics.media(detail(index,http,status).failed(error,if (reading) "read" else "open"))
        stage.record((error as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: 0)
        Diagnostics.record(AppEvent.SOURCE_ERROR)
        Diagnostics.measure(Metric.TRACK,session,if (track.audio) 1L else 0L,index.toLong(),
            if (reading) 1L else 0L,mediaFailure(error))
        track.penalize(index)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val input = requireNotNull(reader)
        val size = try {
            input.read(buffer,offset,length)
        } catch (e: IOException) {
            val c = input.active as Connection
            record(c.index,c.http,e,true)
            track.routes.failed(c.index,track.urls.size)
            throw e
        }
        if (size > 0) bytesTransferred(size)
        return size
    }

    private fun connect(spec: DataSpec, index: Int): Connection {
        val http = factory.createDataSource()
        try {
            val request = spec.withUri(Uri.parse(track.urls[index]))
            val size = http.open(if (request.position == 0L && request.length < 0)
                request.withAdditionalHeaders(mapOf("Range" to "bytes=0-")) else request)
            val header = http.responseHeaders.entries.firstOrNull { it.key.equals("Content-Range",true) }?.value?.firstOrNull()
            val total = rangeTotal(http.responseCode,header,spec.position,size)
            if (http.responseCode == 206 && header != null && total < 0)
                throw IOException("Invalid DASH range")
            val prefix = ByteArray(16384)
            // Don't award the initial race to a line that just trickles the first few bytes.
            val start = cdnNow()
            var n = 0
            while (size != 0L && n < 8192 && cdnNow()-start < 250) {
                val bytes = http.read(prefix,n,prefix.size-n)
                if (bytes <= 0) {
                    if (n == 0 && size > 0) throw java.io.EOFException()
                    break
                }
                n += bytes
            }
            return Connection(http,index,size,total,prefix,n)
        } catch (e: Exception) {
            if (e is IOException) record(index,http,e,false)
            runCatching { http.close() }
            throw e
        }
    }

    private fun report(c: Connection) {
        val request = detail(c.index,c.http)
        if (request != lastOpen) {
            Diagnostics.media(request)
            stage.record(c.http.responseCode)
        }
        lastOpen = request
    }

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val start = cdnNow()
        val c = track.routes.open(track.urls.size,order = track.order()) { connect(dataSpec,it) }
        reader = CdnReader(track,c,dataSpec.position,
            open = { index,from -> connect(dataSpec.subrange(from-dataSpec.position),index) },
            switched = { report(it as Connection) })
        track.opened(c.index,RouteReason.OPEN,cdnNow()-start)
        report(c)
        Log.i("BiCoBiCo","Track audio=${track.audio} route=${c.index} firstBytesMs=${cdnNow()-start}")
        transferStarted(dataSpec)
        return c.length
    }

    override fun close() {
        val input = reader ?: return
        reader = null
        try { input.close() } finally { transferEnded() }
    }
}

internal const val SEEK_NOTICE_MS = 10_000L
private const val QUICK_SEEK_MS = 1_000L

internal class SeekChange(val origin: Long, val destination: Long, val committedAt: Long, val shortGesture: Boolean)

internal class SeekFeedback(private val now: () -> Long = { System.nanoTime() / 1_000_000L }) {
    var previewMs by mutableStateOf<Long?>(null)
    var change by mutableStateOf<SeekChange?>(null)
        private set

    fun displayedMs(position: Long) = previewMs ?: position
    fun committed(origin: Long?, destination: Long, gestureMs: Long = 0L) {
        if (origin == null) {
            change = null
            return
        }
        if (origin == destination) return
        val end = now()
        val previous = change
        val short = gestureMs in 0L..QUICK_SEEK_MS
        // Measure the idle gap between release and the next press. A long
        // scrub stands alone, even when the next press follows immediately.
        val start = if (short && previous?.shortGesture == true &&
            end - gestureMs - previous.committedAt in 0L until QUICK_SEEK_MS
        ) previous.origin else origin
        change = if (start == destination) null else SeekChange(start,destination,end,short)
    }
    fun remainingMs(expected: SeekChange) = (SEEK_NOTICE_MS - (now() - expected.committedAt)).coerceAtLeast(0L)
    fun dismiss(expected: SeekChange) {
        if (change === expected) change = null
    }
    fun undoTarget(expected: SeekChange) =
        expected.origin.takeIf { change === expected && previewMs == null && remainingMs(expected) > 0L }
}

/** One session owns one video entity. Layout changes only resize the mesh. */
internal class Playback(private val context: Context, val live: Boolean, val fallback: Boolean,
                        stereo: Boolean = false, private var autoplay: Boolean = true,
                        val audioMode: AudioMode = AudioMode.DEFAULT, format: VideoFormat = VideoFormat(),
                        viewState: MutableState<ViewAngle> = mutableStateOf(ViewAngle()),
                        private val routes: StreamRoutes = StreamRoutes(), private val cdnPreference: Int = CDN_AUTO,
                        val theater: Boolean = false) : PanoramaPlayer {
    private var cdn: CdnSession? = null
    var waitingSince by mutableStateOf<Long?>(null)
        private set
    private fun buffering(active: Boolean) {
        metrics.buffering(active)
        if (cdn != null || live) waitingSince = if (active) waitingSince ?: cdnNow() else null
    }
    var stereo by mutableStateOf(stereo)
        private set
    var format by mutableStateOf(format)
        private set
    var projectionFailed = false
        private set
    private var screenAspect = 16f / 9f
    override var angle by viewState
        private set
    fun look(next: ViewAngle) {
        angle = next
        (pending ?: output)?.redraw()
    }
    var immersive by mutableStateOf(false)
        private set
    val panoramaReady get() = ready && error == null && pending == null && format.vr &&
        output?.kind == VideoOutput.PROJECTION
    override var panorama by mutableStateOf<PanoramaBuffer?>(null)
        private set
    var panoramaFailed by mutableStateOf(false)
        private set
    private var decodedSize by mutableStateOf<PanoramaSize?>(null)
    val decodedAspect get() = decodedSize?.let { it.width.toFloat() / it.height }
    var sourcePacking by mutableStateOf<Packing?>(null)
        private set

    override fun setPanorama(next: VideoFormat?) {
        if (closed || next == format.takeIf { immersive }) return
        require(next == null || format.vr && next.vr)
        immersive = next != null
        if (next != null) applyFormat(next)
        entity?.enabled = !immersive
        if (next == null) {
            panoramaFailed = false
            output?.let { detachPanorama(it) }
            output?.redraw()
        } else visibility(true)
        if (next != null) updatePanorama()
    }

    private fun updatePanorama() {
        if (closed || !immersive || panoramaFailed) return
        val out = output ?: return
        val renderer = out.renderer ?: return
        val size = decodedSize?.bounded() ?: return
        if (out.panorama?.size == size) return
        detachPanorama(out)
        val target = try {
            PanoramaBuffer(size).also { out.panorama = it }
        } catch (e: Exception) {
            Log.w("BiCoBiCo","Cannot allocate panorama surface",e)
            panoramaFailed = true
            return
        }
        renderer.setPanorama(target.surface,target.size) { active ->
            handler.post {
                // Stream switches and rapid exits can retire this surface while EGL is binding it.
                if (closed || output !== out || out.panorama !== target) return@post
                if (active) {
                    panorama = target
                    Log.i("BiCoBiCo","Panorama output=$size format=$format")
                } else panoramaFailed = true
            }
        }
    }

    private fun detachPanorama(out: Output) {
        panorama = null
        val buffer = out.panorama ?: return
        out.panorama = null
        // Release the surface only after StereoGL has detached its EGL window.
        requireNotNull(out.renderer).setPanorama(null) { handler.post { buffer.close() } }
    }

    val displayAspect get() = format.aspect(aspect)
    private var panelAudio: PanelAudio? = null
    val playRequested get() = autoplay
    val resumePosition get() = when {
        ended -> 0L
        immersive && error == null -> exo?.currentPosition?.coerceAtLeast(0L) ?: position
        else -> position
    }
    private inner class Output(val kind: VideoOutput, val material: VideoMaterial) {
        var dimension = windowDimension(kind)
            private set
        var texture: SurfaceRenderTexture? = null
        var stereoSize: PanoramaSize? = null
        var panorama: PanoramaBuffer? = null
        var surface: Surface? = null
        var renderer: StereoRenderer? = null

        fun redraw() {
            if (kind == VideoOutput.PROJECTION) renderer?.view(angle,screenAspect,format,immersive)
        }

        fun updateFormat() {
            val mode = windowDimension(kind)
            if (dimension != mode) {
                material.setDimensionMode(mode)
                dimension = mode
            }
            redraw()
        }

        fun close() {
            fun release() {
                panorama?.close()
                surface?.release()
                texture?.close()
            }
            renderer?.close { handler.post { release() } } ?: release()
            material.close()
        }
    }
    private var output: Output? = null
    private var viewport = VideoRect()

    suspend fun videoFrost(): VideoFrost? {
        if (closed || !foreground || immersive) return null
        val current = output ?: return null
        // Cypress manages its own surface. Leave the native material intact there.
        val surface = current.surface ?: return null
        val colors = sampleVideoColors(surface,current.dimension,handler) ?: return null
        if (closed || current !== output) return null
        return VideoFrost(colors,viewport)
    }

    private var pending by mutableStateOf<Output?>(null)
    @Volatile private var renderer: StereoRenderer? = null
    var depthReady by mutableStateOf(false)
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private var native: CypressMediaPlayer? = null
    private var pendingNativeSeekUntil = 0L
    private var source: RangeSource? = null
    private var exo: ExoPlayer? = null
    private var videoDecoder: String? = null
    private var audioDecoder: String? = null
    private var entity: Entity? = null
    private var mesh: MeshResource? = null
    private var foreground = true
    private var resumeOnStart = false
    private val inputPause = InputPause()
    var locked = false
    var pauseOnInput by mutableStateOf(true)
    val continuePlaying get() = playing || inputPause.active || resumeOnStart
    var ready by mutableStateOf(false)
    var playing by mutableStateOf(false)
    /** A native Cypress pause can be caused by a transient surface or decoder stall. */
    var recovering by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
    var changeLiveFormat = false
        private set
    var mediaRestricted = false
        private set
    var rendered by mutableStateOf(false)
        private set
    var errorCause: Throwable? = null
        private set
    var errorCode = 0
        private set
    var error by mutableStateOf<String?>(null)
    var duration by mutableLongStateOf(0)
    var position by mutableLongStateOf(0)
    val seekFeedback = SeekFeedback()
    var previewMs by seekFeedback::previewMs
    var onUserSeek: ((Long) -> Unit)? = null
    var nextSkipMs: Long? = null
    var aspect by mutableFloatStateOf(16f / 9f)
    var speed by mutableFloatStateOf(1f)
    var muted by mutableStateOf(false)
    var volume by mutableFloatStateOf(1f)
    private var processor: PlayerAudioProcessor? = null
    var cinema = Cinema()
        set(value) {
            field = value
            processor?.cinema = value
        }
    var tuning = SoundTuning.flat
        set(value) {
            field = value
            processor?.tuning = value
        }
    var balance = AudioBalance.PRESERVE
        set(value) {
            field = value
            processor?.balance = value
        }
    private var stereoPrefs = StereoOptions()
    private val metrics = PlaybackMetrics(if (stereo) 2 else if (fallback) 1 else 0,live)
    internal fun stereoOptions(tuning: StereoTuning, reverse: Boolean, edgeBlur: Float, edgeFeather: Float, brightness: Float, mode: DepthMode) {
        val wasDetail = stereoPrefs.detail
        stereoPrefs = stereoPrefs.copy(tuning=tuning,reverse=reverse,edgeBlur=edgeBlur,edgeFeather=edgeFeather,
            brightness=brightness,performance=mode != DepthMode.BALANCED,
            detail=mode == DepthMode.DETAIL && !live && !format.render)
        renderer?.configure(stereoPrefs)
        pending?.renderer?.configure(stereoPrefs)
        if (wasDetail != stereoPrefs.detail && stereo && pending == null && !live) {
            exo?.let { if (!it.playWhenReady) it.seekTo(it.currentPosition) }
        }
    }
    val engine get() = if (format.render) format.projection.label + " · " + format.packing.label else if (stereo) { if (depthReady) "实时 3D · ZipDepth Base" else "正在计算深度…" } else if (fallback) "兼容播放" else "PICO 原生"

    private fun windowDimension(kind: VideoOutput) = when {
        kind == VideoOutput.DIRECT -> format.sourceDimension
        kind == VideoOutput.DEPTH || format.split -> VideoDimensionMode.SIDE_BY_SIDE
        else -> VideoDimensionMode.MONO
    }

    private fun videoMaterial(kind: VideoOutput) = if (kind == VideoOutput.DEPTH)
        VideoMaterial(BlendingMode.TRANSPARENT,VideoDimensionMode.SIDE_BY_SIDE,MaterialCullingMode.BACK,Color4.TRANSPARENT)
    else VideoMaterial(BlendingMode.OPAQUE,windowDimension(kind),MaterialCullingMode.BACK)

    private fun applyFormat(next: VideoFormat) {
        format = next
        (pending ?: output)?.updateFormat()
    }

    // Keep Media3, the audio panel, timeline and its buffered samples alive across flat/3D switches.
    fun switchOutput(stream: Stream, enabled: Boolean, next: VideoFormat): Boolean {
        if (closed || !ready || error != null || immersive) return false
        val kind = next.output(enabled,angle)
        return try {
            if (pending?.kind != kind) {
                pending?.close()
                pending = null
            }
            if ((pending ?: output)?.kind == kind) {
                applyFormat(next)
                return true
            }
            // Cypress owns its decoder surface. Only Media3 can rebind it in place.
            if (exo == null || ended) return false
            format = next
            prepareOutput(stream,position,kind)
            true
        } catch (e: Exception) {
            Log.w("BiCoBiCo","Rebuilding video output: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun stereoSize(stream: Stream): PanoramaSize {
        val source = decodedSize
        val fps = exo?.videoFormat?.frameRate?.takeIf { it > 0f } ?: stream.fps
        return stereoOutputSize(source?.width ?: stream.width,source?.height ?: stream.height,fps,displayAspect)
    }

    private fun prepareOutput(stream: Stream, start: Long, kind: VideoOutput) {
        val enabled = kind == VideoOutput.DEPTH
        val next = Output(kind,videoMaterial(kind))
        pending = next
        val started = android.os.SystemClock.elapsedRealtime()
        fun bind(input: Surface) {
            if (closed || pending !== next) return
            val previous = output
            val player = exo
            val obj = requireNotNull(entity)
            if (previous != null) obj.components.set(VideoComponent(requireNotNull(mesh),next.material))
            renderer = next.renderer
            output = next
            pending = null
            stereo = enabled
            depthReady = false
            try {
                if (format.vr) {
                    if (decodedSize == null && stream.width > 0 && stream.height > 0) {
                        decodedSize = PanoramaSize(stream.width,stream.height)
                    }
                    if (immersive) {
                        panorama = null
                        next.redraw()
                        updatePanorama()
                    }
                }
                if (player == null) openCompatibility(stream,start,input)
                else {
                    renderer?.playbackRate = player.playbackParameters.speed
                    renderer?.paused = !player.playWhenReady
                    player.setVideoSurface(input)
                    if (!player.playWhenReady && !live) player.seekTo(player.currentPosition)
                    Log.i("BiCoBiCo","Reused Media3 stereo=$enabled outputMs=${android.os.SystemClock.elapsedRealtime()-started} bufferedMs=${player.totalBufferedDuration}")
                }
            } finally {
                previous?.close()
            }
        }
        fun failed() {
            if (closed || (pending !== next && output !== next)) return
            projectionFailed = kind == VideoOutput.PROJECTION
            fail(if (projectionFailed) "视频投影初始化失败" else "视频输出初始化失败")
        }
        val texture = if (format.vr) {
            val size = vrPreviewSize(format,stream.height)
            SurfaceRenderTexture(size.width,size.height)
        } else if (enabled) {
            val size = stereoSize(stream)
            next.stereoSize = size
            SurfaceRenderTexture(size.width,size.height)
        } else if (kind != VideoOutput.DIRECT) {
            val ratio = displayAspect.coerceIn(.3f,3f)
            val height = minOf(1280, (1440 / ratio).toInt())
            SurfaceRenderTexture((if (format.split) 2 else 1) * (height * ratio).toInt(),height)
        } else if (stream.width > 0 && stream.height > 0)
            SurfaceRenderTexture(stream.width,stream.height) else SurfaceRenderTexture()
        next.texture = texture
        texture.toGlobal()
        next.material.bindSurfaceRenderTexture(texture)
        val surface = requireNotNull(texture.acquireSurface())
        next.surface = surface
        if (output == null) requireNotNull(entity).components.set(VideoComponent(requireNotNull(mesh),next.material))
        if (kind != VideoOutput.DIRECT) {
            next.renderer = StereoRenderer(context,surface,format = format,sessionStart = metrics.start,
                hdrStream = enabled && stream.quality in listOf(125,126,129),
                ready = { input -> handler.post {
                    try { bind(input) } catch (e: Exception) {
                        Log.w("BiCoBiCo","Video output bind failed: ${e.javaClass.simpleName}")
                        failed()
                    }
                } },
                firstDepth = { handler.post { if (!closed && output === next) depthReady = true } },
                error = { handler.post { failed() } })
            requireNotNull(next.renderer).apply {
                configure(stereoPrefs)
                next.redraw()
                start()
            }
        } else bind(surface)
    }

    fun attach(stream: Stream, start: Long, w: Float, h: Float): Entity {
        metrics.begin(stream)
        Diagnostics.media(MediaDetail(metrics.start,"selected",stream.codecId,stream.codecString,
            stream.bitrate,stream.fps,host = Uri.parse(stream.url).host))
        val url = stream.url
        val obj = Entity()
        entity = obj
        if (immersive) obj.enabled = false
        val panel = MeshResource.createVideoPanel(w, h, 0.012f)
        mesh = panel
        if (stereo) stereoPrefs = stereoPrefs.copy(scale = projectionScale(w,VideoRect()))
        obj.components.set(SortAsUIElementComponent(distanceBias = -0.002f))
        Log.i("BiCoBiCo", "Preparing $engine, live=$live quality=${stream.quality} codec=${stream.codecId} options=${stream.options} dash=${stream.audio != null}")
        Diagnostics.record(when {
            !fallback -> AppEvent.PLAYER_NATIVE
            stereo -> AppEvent.PLAYER_3D
            else -> AppEvent.PLAYER_COMPAT
        })
        if (fallback) {
            prepareOutput(stream,start,format.output(stereo,angle))
        } else {
            val mat = videoMaterial(VideoOutput.DIRECT)
            output = Output(VideoOutput.DIRECT,mat)
            val p = CypressMediaPlayer()
            native = p
            obj.components.set(VideoPlayerComponent(p, panel, mat))
            p.registerCypressMediaPlayerCallback(object : CypressMediaPlayerCallback {
                fun dispatch(block: () -> Unit) { handler.post { if (!closed) block() } }
                override fun onPrepared() = dispatch {
                    metrics.ready()
                    ready = true
                    duration = p.getDuration().coerceAtLeast(0)
                    if (!live && start in 1 until duration) {
                        seekNative(p,start)
                    }
                    p.setVolume(if (muted) 0f else volume.coerceAtMost(1f))
                    if (speed != 1f && !p.setPlaybackSpeed(speed)) speed = 1f
                    if (autoplay && !inputPause.active) { if (foreground) p.play() else resumeOnStart = true }
                }
                override fun onStarted() = dispatch {
                    Log.i("BiCoBiCo","Cypress started")
                    Diagnostics.record(AppEvent.PLAYER_READY)
                    playing = true; recovering = false; ended = false; error = null
                }
                override fun onPaused() = dispatch {
                    playing = false
                    Log.w("BiCoBiCo","Cypress paused autoplay=$autoplay foreground=$foreground inputPause=${inputPause.active}")
                    if (autoplay && foreground && !inputPause.active && !closed) {
                        recovering = true
                        handler.postDelayed({
                            if (!closed && autoplay && foreground && !inputPause.active && !playing) {
                                Log.i("BiCoBiCo","Cypress pause recovery")
                                native?.resume()
                            }
                        },220L)
                        handler.postDelayed({
                            if (!closed && autoplay && foreground && !inputPause.active && !playing) {
                                Log.i("BiCoBiCo","Cypress pause recovery fallback")
                                native?.play()
                            }
                        },700L)
                        handler.postDelayed({ if (!closed && !playing) recovering = false },1200L)
                    } else recovering = false
                }
                override fun onStopped() = dispatch {
                    playing = false
                    recovering = false
                    Log.w("BiCoBiCo","Cypress stopped autoplay=$autoplay foreground=$foreground")
                }
                override fun onCompleted() = dispatch {
                    // Cypress may signal completion on a truncated CDN read. Preserve the last
                    // sampled position before getCurrentPosition() jumps to the end.
                    if (!live && duration - position > 2500) {
                        fail("视频流提前中断")
                        return@dispatch
                    }
                    ended = true
                    playing = false
                }
                override fun onVideoSizeChanged(width: Int, height: Int) = dispatch { videoSize(width, height) }
                override fun onSeekToCompleted() = dispatch {
                    pendingNativeSeekUntil = 0L
                    tick()
                }
                override fun onError(error: CypressMediaPlayerErrorCode) = dispatch {
                    fail("PICO 播放失败 · ${error.code}",error.code.toInt())
                }
            })
            val accepted = if (!live && stream.length > 0) {
                val ranges = RangeSource(url, stream.length)
                source = ranges
                p.setDataSource(ranges.open(context), 0L, stream.length)
            } else p.setDataSource(url)
            if (!accepted || !p.prepareAsync()) fail("PICO 无法打开此片源")
        }
        return obj
    }

    private fun openCompatibility(stream: Stream, start: Long, input: Surface) {
        val http = playbackHttp(stream.audio != null,live)
        val builder = ExoPlayer.Builder(context)
            .setAudioAttributes(audioMode.audioAttributes, false)
        if (live) builder.setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(15000,30000,900,2000).build())
        else builder.setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(50000,50000,900,2500).build())
        val audioProcessor = PlayerAudioProcessor(stream.measuredI,theater).also {
            it.cinema = cinema
            it.volume = volume
            it.tuning = tuning
            it.balance = balance
            processor = it
        }
        val factory = PanelAudio(context,requireNotNull(entity),audioMode,audioProcessor,
            stream.playingAudio == AudioQuality.DOLBY && softwareDolbyAvailable) {
            fail("空间音频不可用")
        }.also { panelAudio = it; it.visibility(foreground) }
        builder.setRenderersFactory(if (live) factory else detailRenderers(factory) { renderer })
        val sources = DefaultMediaSourceFactory(http)
        sources.setLoadErrorHandlingPolicy(MediaRetry(if (live) 0 else 1))
        val p = builder.setMediaSourceFactory(sources).build()
        exo = p
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format,
                                                   decoderReuseEvaluation: DecoderReuseEvaluation?) {
                sourcePacking = trackPacking(format.stereoMode)
                val codec = when (format.sampleMimeType) {
                    "video/avc" -> 7
                    "video/hevc" -> 12
                    "video/av01" -> 13
                    else -> 0
                }
                Diagnostics.media(MediaDetail(metrics.start,"format",codec,format.codecs,format.bitrate,
                    format.frameRate,format.colorInfo?.lumaBitdepth ?: -1))
            }
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
                                                   initializedTimestampMs: Long, initializationDurationMs: Long) {
                videoDecoder = decoderName
                Diagnostics.media(MediaDetail(metrics.start,"decoder",decoder = decoderName))
            }
            override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
                                                   initializedTimestampMs: Long, initializationDurationMs: Long) {
                audioDecoder = decoderName
            }
        })
        renderer?.playbackRate = speed
        p.setVideoFrameMetadataListener { pts, releaseNs, format, _ ->
            renderer?.let { stereoRenderer ->
                stereoRenderer.frameTiming(pts,format.frameRate,format.width,format.height,releaseNs)
                stereoRenderer.sourceColor = format.colorInfo
            }
        }
        p.setVideoSurface(input)
        p.volume = if (muted) 0f else volume.coerceAtMost(1f)
        p.setPlaybackSpeed(speed)
        p.addListener(object : Player.Listener {
            override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
                renderer?.playbackRate = playbackParameters.speed
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                metrics.size(videoSize.width,videoSize.height)
                if (videoSize.width > 0 && videoSize.height > 0) {
                    decodedSize = PanoramaSize(videoSize.width,videoSize.height)
                    updatePanorama()
                    aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    Log.i("BiCoBiCo","Decoded video ${videoSize.width}x${videoSize.height}")
                    // Live and progressive streams may have no dimensions at attach.
                    // Rebinding a surface can itself repeat this callback.
                    val size = output?.stereoSize
                    if (!closed && pending == null && size != null && size != stereoSize(stream)) {
                        try {
                            prepareOutput(stream,position,VideoOutput.DEPTH)
                        } catch (e: Exception) {
                            pending?.close()
                            pending = null
                            Log.w("BiCoBiCo","Keeping previous stereo surface $size",e)
                        }
                    }
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                buffering(state == Player.STATE_BUFFERING && p.playWhenReady)
                if (state == Player.STATE_READY) {
                    // ExoPlayer can play video silently when every audio format is unsupported.
                    if (stream.audio != null && !p.currentTracks.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_AUDIO)) {
                        fail("当前音轨无法解码",PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
                        return
                    }
                    metrics.ready()
                    if (!ready) {
                        Diagnostics.record(AppEvent.PLAYER_READY)
                        Log.i("BiCoBiCo","Media3 ready ${p.videoSize.width}x${p.videoSize.height}, audio=${p.audioFormat != null}")
                    }
                    ready = true; tick()
                }
                ended = state == Player.STATE_ENDED
                if (live && ended) fail("直播流已结束，请刷新房间")
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                buffering(playWhenReady && p.playbackState == Player.STATE_BUFFERING)
                renderer?.paused = !playWhenReady
            }
            override fun onRenderedFirstFrame() {
                if (live && !rendered) RequestStage.FRAME.record(200)
                rendered = true
                metrics.firstFrame()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                metrics.playing(isPlaying)
                playing = isPlaying
            }
            override fun onPlayerError(error: PlaybackException) {
                errorCause = error.cause
                fail("兼容播放失败 · ${error.errorCode}",error.errorCode,error)
            }
        })
        val audio = stream.audio
        if (audio != null || !live && (cdnPreference > 0 || Mirror.find(cdnPreference) != null)) {
            val lines = CdnSession(context,stream,routes,cdnPreference,metrics.start)
            cdn = lines
            fun track(line: CdnTrack) = ProgressiveMediaSource.Factory {
                TrackSource(http,metrics.start,line)
            }.setLoadErrorHandlingPolicy(MediaRetry(if (line.urls.size > 1) 0 else 1))
                .createMediaSource(MediaItem.fromUri(line.urls.first()))
            val video = track(lines.video)
            p.setMediaSource(lines.audio?.let { MergingMediaSource(true,video,track(it)) } ?: video)
        } else if (live) {
            val mime = if (stream.liveLines[stream.liveIndex].format == "flv") "video/x-flv" else "application/x-mpegURL"
            p.setMediaItem(MediaItem.Builder().setUri(stream.url).setMimeType(mime).build())
        } else p.setMediaItem(MediaItem.fromUri(stream.url))
        if (!live && start > 0) p.seekTo(start)
        p.prepare()
        p.playWhenReady = foreground && autoplay && !inputPause.active
        renderer?.paused = !p.playWhenReady
    }

    private fun videoSize(w: Int, h: Int) {
        metrics.size(w,h)
        if (w > 0 && h > 0) {
            decodedSize = PanoramaSize(w,h)
            aspect = w.toFloat() / h
        }
    }

    fun resize(w: Float, h: Float, fit: PictureFit) {
        val obj = entity ?: return
        screenAspect = w/h
        (pending ?: output)?.redraw()
        val sourceAspect = if (format.vr) screenAspect else displayAspect
        val next = try { videoMesh(w,h,sourceAspect,fit) } catch (e: Exception) {
            Log.w("BiCoBiCo","Video mesh unavailable: ${e.javaClass.simpleName}")
            return
        }
        viewport = videoRect(sourceAspect,screenAspect,fit)
        if (stereo) {
            val rect = videoRect(aspect,w/h,fit)
            stereoPrefs = stereoPrefs.copy(scale = projectionScale(w,rect),visible = rect)
            (renderer ?: pending?.renderer)?.configure(stereoPrefs)
        }
        Log.i("BiCoBiCo","Video fit=$fit source=$aspect screen=${w/h}")
        obj.components[VideoPlayerComponent::class.java]?.setMesh(next)
        obj.components[VideoComponent::class.java]?.setMesh(next)
        mesh?.close()
        mesh = next
    }

    private fun seekNative(player: CypressMediaPlayer, ms: Long) {
        // A Cypress tick before the asynchronous seek settles can still report 0 or the old
        // position. Do not treat that sample as a new intro or a manual rewind.
        position = ms
        pendingNativeSeekUntil = android.os.SystemClock.elapsedRealtime() + 1500L
        player.seekTo(ms)
    }

    // Called on the player thread only while the information tab is visible.
    fun playbackStats(): PlaybackStats {
        val p = exo?.takeUnless { closed }
        val counters = p?.videoDecoderCounters?.also { it.ensureUpdated() }
        return PlaybackStats(
            engine = if (fallback && !stereo) "Media3 · ExoPlayer" else engine,
            state = when {
                error != null -> "播放失败"
                ended -> "已结束"
                p?.playbackState == Player.STATE_BUFFERING -> "缓冲中"
                playing -> "播放中"
                ready -> "已暂停"
                else -> "加载中"
            },
            position = position, duration = duration, speed = speed, volume = if (muted) 0f else volume,
            audioMode = audioMode.label, firstFrameMs = metrics.firstFrameMs,
            videoLine = cdn?.video?.stats(), audioLine = cdn?.audio?.stats(),
            bufferCount = cdn?.let { metrics.rebufferCount }, bufferMs = cdn?.let { metrics.rebufferMs },
            bufferedMs = p?.totalBufferedDuration, rendered = counters?.renderedOutputBufferCount,
            dropped = counters?.droppedBufferCount, width = p?.videoSize?.width ?: 0, height = p?.videoSize?.height ?: 0,
            video = p?.videoFormat, audio = p?.audioFormat, videoDecoder = videoDecoder, audioDecoder = audioDecoder
        )
    }

    private fun sampleFrames() {
        exo?.videoDecoderCounters?.let {
            it.ensureUpdated()
            metrics.frames(it.renderedOutputBufferCount,it.droppedBufferCount)
        }
    }

    fun tick() {
        if (!closed && error == null) {
            sampleFrames()
            metrics.tick(speed)
            val p = exo
            if (p != null) cdn?.update(p,waitingSince)
            if (ready && waitingSince?.let { cdnNow()-it >= 18_000 } == true)
                fail("线路持续缓冲",PlaybackException.ERROR_CODE_TIMEOUT)
        }
        if (closed || !ready || error != null) return
        if (pendingNativeSeekUntil > android.os.SystemClock.elapsedRealtime()) return
        position = (native?.getCurrentPosition() ?: exo?.currentPosition ?: 0).coerceAtLeast(0)
        duration = (native?.getDuration() ?: exo?.duration ?: 0).coerceAtLeast(0)
    }

    fun stopFailedTrack() {
        if (closed || error == null) return
        exo?.stop()
    }

    fun recordAddressRefresh() {
        Diagnostics.measure(Metric.CDN,metrics.start,0,RouteReason.REFRESH.code,-1,-1,-1,-1)
    }

    fun fail(message: String,code: Int = 0, cause: Throwable? = null) {
        if (closed || error != null) return
        val http = generateSequence(cause) { it.cause }.take(12)
            .filterIsInstance<HttpDataSource.HttpDataSourceException>().firstOrNull()
        val stage = when {
            http?.type == HttpDataSource.HttpDataSourceException.TYPE_OPEN -> "open"
            http?.type == HttpDataSource.HttpDataSourceException.TYPE_READ -> "read"
            code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "decoderInit"
            else -> when (playbackFailure(code,cause)) {
                QualityReason.PARSE -> "parse"
                QualityReason.DECODE -> "decode"
                QualityReason.TIMEOUT -> "timeout"
                QualityReason.IO, QualityReason.NETWORK -> "io"
                else -> if (ready) "playback" else "startup"
            }
        }
        val failure = MediaDetail(metrics.start,"failure",stage = stage,host = http?.dataSpec?.uri?.host,
            httpStatus = (http as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: -1)
        Diagnostics.media(if (cause == null) failure else failure.failed(cause,stage))
        sampleFrames()
        metrics.finish(true,code)
        Diagnostics.record(AppEvent.PLAYER_ERROR)
        Log.w("BiCoBiCo","Playback failure stage=$stage code=$code")
        errorCode = code
        val denied = http as? HttpDataSource.InvalidResponseCodeException
        val status = denied?.responseCode ?: source?.denied
        mediaRestricted = denied?.mediaDenied() == true || source?.denied != null
        changeLiveFormat = live && (stage in setOf("decoderInit","decode","parse") || !rendered && stage == "timeout")
        error = if (live) {
            when {
                status != null -> {
                    RequestStage.LIVE_MEDIA.record(status)
                    if (status == 410) "直播地址已过期，请刷新房间"
                    else "直播媒体请求失败 · HTTP $status，请稍后刷新"
                }
                stage in setOf("decoderInit","decode") || !rendered && stage == "timeout" -> {
                    RequestStage.FRAME.record(200,invalid = true)
                    "直播解码失败或首帧超时，请切换线路或降低画质"
                }
                else -> {
                    RequestStage.LIVE_MEDIA.record(0,invalid = stage == "parse")
                    "直播媒体中断，请刷新或更换线路"
                }
            }
        } else if (mediaRestricted) "媒体访问受限 · HTTP $status，请稍后重试" else message
        playing = false
    }
    var seekRevision by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    fun seek(ms: Long, user: Boolean = true, origin: Long? = if (user) position else null, gestureMs: Long = 0L) {
        if (locked || live || duration <= 0) return
        val t = ms.coerceIn(0, duration)
        if (user) onUserSeek?.invoke(t)
        if (t < duration) ended = false
        renderer?.invalidateDepth()
        native?.let { seekNative(it,t) }
        exo?.seekTo(t)
        position = t
        seekFeedback.committed(origin,t,gestureMs)
        seekRevision++
    }

    fun pauseForGuide(token: Any, manual: Boolean = false): Boolean {
        if (closed || !foreground || !ready || locked || ended ||
            error != null || inputPause.active) return false
        if (!manual && (!playing || !autoplay)) return false
        inputPause.acquire(token,true)
        resumeOnStart = false
        if (playing || autoplay) pause()
        return true
    }

    fun pausedFor(token: Any) = inputPause.owns(token)

    fun inputFocused(field: Any) {
        if (closed || ended || error != null) return
        val wouldPlay = autoplay && (playing || !ready || resumeOnStart || exo?.playWhenReady == true)
        if (!inputPause.acquire(field,wouldPlay)) return
        resumeOnStart = false
        if (ready) pause() else exo?.playWhenReady = false
        Log.i("BiCoBiCo","Player paused for text input")
    }
    fun inputBlurred(field: Any) {
        if (!inputPause.active || closed) return
        // Let a new input, a manual toggle or window disposal take precedence in this frame.
        handler.post {
            if (!inputPause.release(field) || closed || !autoplay || ended || error != null) return@post
            if (!foreground) resumeOnStart = true
            else if (ready) play() else exo?.playWhenReady = true
            Log.i("BiCoBiCo","Text input released, foreground=$foreground")
        }
    }
    private fun pause() { native?.pause(); exo?.pause() }
    private fun play() {
        autoplay = true
        recovering = native != null
        if (ended) { seek(0,origin = null); native?.play() } else native?.resume()
        exo?.play()
    }
    fun toggle() {
        if (locked) return
        inputPause.cancel()
        resumeOnStart = false
        if (playing) {
            autoplay = false
            recovering = false
            pause()
        } else play()
    }
    fun changeSpeed(next: Float) { if (!locked) restoreHoldSpeed(next) }
    fun restoreHoldSpeed(next: Float) {
        if (native?.setPlaybackSpeed(next) == false) return
        exo?.setPlaybackSpeed(next); speed = next
    }
    fun adjustVolume(next: Float) {
        if (locked) return
        volume = next.coerceIn(0f,AudioMode.MAX_VOLUME)
        muted = volume == 0f
        applyVolume()
    }
    fun toggleMute() {
        if (locked) return
        muted = !muted
        if (!muted && volume == 0f) volume = 1f
        applyVolume()
    }
    private fun applyVolume() {
        processor?.volume = volume
        val gain = if (muted) 0f else volume.coerceAtMost(1f)
        native?.setVolume(gain)
        exo?.volume = gain
    }
    fun visibility(active: Boolean) {
        if (closed || active == foreground || (!active && immersive)) return
        foreground = active
        panelAudio?.visibility(active)
        if (!active) {
            resumeOnStart = !inputPause.active && autoplay && (playing || !ready || exo?.playWhenReady == true)
            if (playing) pause()
            exo?.playWhenReady = false
        } else if (resumeOnStart && !inputPause.active) {
            resumeOnStart = false
            if (ready) { native?.play(); exo?.play() } else exo?.playWhenReady = true
        }
    }
    fun close() {
        if (closed) return
        sampleFrames()
        metrics.finish(false)
        closed = true
        panorama = null
        // Output release callbacks must still run after the session closes.
        native?.unregisterCypressMediaPlayerCallback()
        source?.close()
        panelAudio?.close()
        exo?.clearVideoSurface(); exo?.release()
        entity?.destroy()
        native?.close()
        pending?.close()
        output?.close()
        mesh?.close()
    }
}

@Composable
internal fun VideoPanel(session: Playback, stream: Stream, start: Long, fit: PictureFit, windowFocused: Boolean) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(session, owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) session.visibility(false)
            if (event == Lifecycle.Event.ON_START) session.visibility(true)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(session,windowFocused,session.playing,session.ready,session.error,session.waitingSince) {
        if ((!session.ready && session.waitingSince == null) || session.error != null) return@LaunchedEffect
        if (session.playing) Log.i("BiCoBiCo","Playback UI windowFocused=$windowFocused")
        do {
            session.tick()
            if (!session.playing && session.waitingSince == null) break
            val interval = if (windowFocused) 240L else 480L
            val untilSkip = session.nextSkipMs?.minus(session.position)?.takeIf { it > 0 }
            delay(if (untilSkip == null) interval else (untilSkip / session.speed).toLong().coerceIn(16L,interval))
        } while (true)
    }
    LaunchedEffect(session,session.playing,session.rendered) {
        if (session.live && session.playing && !session.rendered) {
            delay(if (stream.liveLines.size > 1) 7500 else 12000)
            if (!session.rendered && session.playing) session.fail("首帧超时",PlaybackException.ERROR_CODE_TIMEOUT)
        }
    }
    LaunchedEffect(session, session.ready) {
        if (!session.ready) {
            delay(18000)
            if (!session.ready && session.error == null) session.fail("连接超时",PlaybackException.ERROR_CODE_TIMEOUT)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val converter = LocalPhysicalLengthConverter.current
        val w = converter.dpToLength(maxWidth, LengthUnit.Meters)
        val h = converter.dpToLength(maxHeight, LengthUnit.Meters)
        SpatialView(modifier = Modifier.fillMaxSize().depth(8.dp), initial = { content, _ ->
            try {
                content.addEntity(session.attach(stream, start, w, h))
            } catch (e: Exception) { session.fail("视频初始化失败 · ${e.javaClass.simpleName}",cause = e) }
        })
        // A stereo switch keeps the panel size but the new renderer still needs the current crop.
        LaunchedEffect(w,h,session.displayAspect,session.format.vr,session.stereo,fit) { session.resize(w,h,fit) }
    }
}
