package ink.tooru.bicobico.content

import android.net.ConnectivityManager
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import ink.tooru.bicobico.data.*
import ink.tooru.bicobico.player.Playback
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

internal data class Viewport(val full: Boolean, val first: Long?, val last: Long?,
                             val nearStart: Boolean, val nearEnd: Boolean)

// Padding and the footer do not count as visible messages.
internal fun fillsViewport(height: Int, top: Int, bottom: Int, clipped: Boolean) =
    height > 0 && (clipped || bottom - top >= height)

// Owned by one video and login. Playback and the reader can independently enqueue one
// demand each. Serial admission also protects against bursts during scrubbing.
internal class BulletArchive(private val catalog: Map<String,String> = emptyMap(),
                             private val network: () -> Any? = { Unit },
                             private val wait: suspend (Long) -> Unit = { delay(it) }) {
    private fun resolve(b: Bullet) = if ('[' !in b.text) b else
        b.copy(emotes = bulletEmotes(b.text,catalog,b.emotes))

    val list = LazyListState()
    var browsing by mutableStateOf(false)
    var expanded by mutableStateOf(false)
    var items by mutableStateOf<List<Bullet>>(emptyList())
        private set
    private val segments = mutableStateMapOf<Long,Segment>()
    private val failures = mutableStateMapOf<Long,String>()
    val loaded get() = segments.size
    var current by mutableLongStateOf(1L)
    var stopped by mutableStateOf<String?>(null)
        private set
    val failed get() = stopped != null || current in failures
    val ready get() = current in segments
    val canCheck get() = stopped == null && segments[current]?.let { !it.web && !it.verified && it.raw == 0 } == true
    val verifiedEmpty get() = segments[current]?.verified == true
    private var consecutiveFailures by mutableIntStateOf(0)
    val filtered get() = segments.values.any { it.raw > 0 && it.rows.isEmpty() }
    val failure get() = stopped ?: failures[current] ?: failures.values.firstOrNull()
    var retry by mutableIntStateOf(0)
        private set
    var verify by mutableLongStateOf(0)
        private set
    private var localKey = -1L
    private val gate = Mutex()
    private var route = network()
    private var preferWeb = false
    private var previousEmpty: Long? = null
    private var checked = false

    fun add(posted: Bullet) {
        val at = currentBullet(items,posted.ms) + 1
        items = items.toMutableList().apply { add(at,resolve(posted).copy(rowKey = localKey--)) }
    }

    fun retryMissing() {
        failures.clear()
        consecutiveFailures = 0
        stopped = null
        retry++
    }
    fun checkEmpty() { if (canCheck) verify = current }
    fun hasSegment(part: Long) = part in segments

    fun next(count: Long, view: Viewport): Long? {
        if (stopped != null || loaded.toLong() == count) return null
        fun available(i: Long) = i in 1..count && i !in segments && i !in failures
        if (available(current)) return current
        if (consecutiveFailures >= 2) return null
        fun scan(start: Long, step: Long): Long? {
            var i = start
            while (i in 1..count && !available(i)) i += step
            return i.takeIf(::available)
        }
        // Close gaps created by a seek before crossing them in the list.
        val first = view.first ?: current
        val last = view.last ?: current
        if (first < last) scan(first,1)?.takeIf { it <= last }?.let { return it }
        if (!view.full || view.nearEnd) scan(if (browsing) last else minOf(last,current),1)?.let { return it }
        if (!view.full || view.nearStart) scan(if (browsing) first else maxOf(first,current),-1)?.let { return it }
        return null
    }

    private fun accept(value: Segment) {
        if (value.state != 0) throw ServiceError(if (value.state == 1) "UP 主已关闭弹幕"
            else "弹幕不可用（状态 ${value.state}）",value.state)
    }

    suspend fun load(part: Long, manual: Boolean = false, fetch: suspend (Boolean) -> Segment) {
        gate.withLock {
            val cached = segments[part]
            if (stopped != null || part in failures || !manual && cached != null ||
                manual && (cached == null || cached.raw != 0 || cached.web || cached.verified)) return
            val active = network()
            if (active != route) {
                route = active
                preferWeb = false
                previousEmpty = null
                checked = false
            }
            try {
                val useWeb = preferWeb || manual
                var checkedEmpty = manual
                var value = try { fetch(useWeb) }
                catch (e: Exception) {
                    val transport = e is IOException && e.transient()
                    val malformed = e is IllegalArgumentException || e is IllegalStateException && e !is CancellationException
                    if (manual || !transport && (useWeb || !malformed)) throw e
                    wait(350)
                    fetch(true)
                }
                accept(value)
                if (!value.web && value.raw == 0) {
                    if (!checked && previousEmpty != null && previousEmpty != part) {
                        checked = true
                        // Publishing midway would cancel the list effect that owns this verification.
                        val primary = value
                        checkedEmpty = true
                        try {
                            wait(350)
                            value = fetch(true).also(::accept)
                        } catch (e: Exception) {
                            segments[part] = primary
                            throw e
                        }
                    }
                    previousEmpty = part
                } else previousEmpty = null
                currentCoroutineContext().ensureActive()
                if (value.web && value.rows.isNotEmpty() && active == network()) preferWeb = true
                val resolved = withContext(Dispatchers.Default) { value.rows.map(::resolve) }
                items = mergeBullets(items,part,resolved)
                segments[part] = value.copy(rows = resolved,verified = checkedEmpty && value.web && value.raw == 0)
                consecutiveFailures = 0
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is SignedOut || e is ServiceError && e.status !in 500..599) stopped = (e as? ServiceError)?.message ?: "登录已失效"
                else {
                    consecutiveFailures++
                    failures[part] = if (part in segments) "网页核对失败" else "第 ${part} 段加载失败"
                }
                throw e
            } finally {
                if (manual) verify = 0
            }
        }
    }

    suspend fun demand(owner: WebRequests, clip: Clip, part: Long, manual: Boolean = false) {
        try {
            load(part,manual) { web -> owner.segment(clip,part,web) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Diagnostics.record(AppEvent.failure(e)) }
    }

    var page by mutableLongStateOf(0)
}

@Composable
internal fun rememberBulletArchive(clip: Clip, player: Playback?, start: Long,
                                   catalog: Map<String,String>, enabled: Boolean): Pair<BulletArchive,Long> {
    val account = LocalAccount.current
    val owner = remember(account,account.revision) { account.videoWeb }
    val connectivity = LocalContext.current.getSystemService(ConnectivityManager::class.java)
    val archive = remember(clip.bvid,clip.cid,owner,catalog) {
        BulletArchive(catalog,network = { connectivity?.activeNetwork })
    }
    val position = player?.takeIf { it.ready }?.position ?: start
    val duration = player?.duration?.takeIf { it > 0 } ?: (clip.duration * 1000L)
    val count = bulletSegmentCount(if (duration > 0) duration else position + 1)
    val segment = bulletSegment(position).coerceAtMost(count)
    val needed = clip.cid > 0 && !clip.live && (enabled || archive.expanded)
    LaunchedEffect(archive,needed,segment,archive.retry) {
        archive.current = segment
        if (needed) archive.demand(owner,clip,segment)
    }
    LaunchedEffect(archive,archive.expanded,archive.page,archive.retry) {
        val target = archive.page
        if (needed && archive.expanded && target in 1..count) {
            delay(450)
            archive.demand(owner,clip,target)
        }
    }
    LaunchedEffect(archive,archive.verify) {
        if (needed && archive.verify > 0) archive.demand(owner,clip,archive.verify,true)
    }
    return archive to count
}
