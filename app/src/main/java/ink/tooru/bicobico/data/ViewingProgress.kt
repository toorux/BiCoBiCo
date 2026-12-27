package ink.tooru.bicobico.data

import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal data class Bookmark(val cid: Long, val ms: Long, val episode: Long = 0)
internal val Clip.progressGroup get() = if (season > 0) "season:$season" else "video:$bvid"

internal fun playerBookmark(data: JSONObject): Bookmark? {
    val cid = data.optLong("last_play_cid",data.optLong("lastplaycid"))
    val time = data.optLong("last_play_time",data.optLong("lastplaytime",Long.MIN_VALUE))
    return if (cid > 0 && time >= -1) Bookmark(cid,time) else null
}

internal fun seasonBookmark(data: JSONObject): Bookmark? {
    val progress = data.optJSONObject("progress") ?: return null
    val ep = progress.optLong("last_ep_id")
    val time = progress.optLong("last_time",Long.MIN_VALUE)
    return if (ep > 0 && time in -1..Int.MAX_VALUE.toLong()) Bookmark(0,time*1000,ep) else null
}

internal fun resumePoint(source: Clip, detail: Detail, bookmark: Bookmark?, localCid: Long,
                         localTime: (Clip) -> Long): Pair<Detail,Long> {
    if (source.live) return detail to 0L
    fun Clip.matches(b: Bookmark) = if (b.episode > 0) episode == b.episode else cid > 0 && cid == b.cid
    val choice = bookmark ?: Bookmark(localCid,0)
    val clip = if (source.explicitPart || source.episode > 0 || detail.parts.size < 2) detail.clip
        else detail.parts.firstOrNull { it.matches(choice) } ?: detail.clip
    val time = bookmark?.takeIf { clip.matches(it) }?.ms ?: localTime(clip)
    val length = clip.duration*1000
    val resume = if (time <= 0 || length > 0 && time >= length-minOf(3000,length/20)) 0L else time
    return detail.copy(clip = clip) to resume
}

internal fun heartbeat(clip: Clip, seconds: Long): Map<String,String> {
    require(!clip.live && clip.cid > 0 && (clip.bvid.isNotEmpty() || clip.aid > 0) && seconds >= -1)
    return buildMap {
        if (clip.bvid.isNotEmpty()) put("bvid",clip.bvid) else put("aid",clip.aid.toString())
        put("cid",clip.cid.toString())
        put("played_time",seconds.toString())
        put("type",if (clip.episode > 0) "4" else "3")
        if (clip.episode > 0) {
            put("epid",clip.episode.toString())
            if (clip.season > 0) put("sid",clip.season.toString())
            if (clip.seasonType > 0) put("sub_type",clip.seasonType.toString())
        }
    }
}

internal suspend fun Account.playerData(clip: Clip): JSONObject {
    val fields = buildMap {
        put("cid",clip.cid.toString())
        if (clip.aid > 0) put("aid",clip.aid.toString())
        if (clip.bvid.isNotBlank()) put("bvid",clip.bvid)
        if (clip.episode > 0) put("ep_id",clip.episode.toString())
        if (clip.season > 0) put("season_id",clip.season.toString())
    }
    return historyWeb.read(RequestStage.PLAYER,fields)
}

// A disconnected POST may already be recorded. Wait for a new playback checkpoint
// before submitting progress again.
internal fun progressFailure(e: Exception): String = when (e) {
    is ServiceError -> e.message ?: "进度同步失败，已保存在本机"
    is SignedOut -> "进度同步需要登录，已保存在本机"
    else -> "进度同步失败，已保存在本机"
}

// Confined to Main. A window may close while the final request is in flight.
internal class ProgressSync(private val account: Account) {
    private class Report(val revision: Int,val clip: Clip,val seconds: Long) {
        val created = android.os.SystemClock.elapsedRealtime()
        var error: String? = null
    }
    private val queue = Channel<Report>(32,kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    private val pending = linkedMapOf<String,Report>()
    private var lastSyncSucceeded: Boolean? = null
    // Finish any in-flight heartbeat before deleting. Recheck the queued reports under
    // the same lock so a stale checkpoint cannot recreate an acknowledged deletion.
    private val writes = Mutex()
    private val worker = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate).launch(start = CoroutineStart.LAZY) {
        for (report in queue) {
            writes.withLock {
                val key = report.clip.historyIdentity
                if (pending[key] !== report || !enabled(report.revision)) return@withLock
                try {
                    account.submit("/x/click-interface/web/heartbeat",heartbeat(report.clip,report.seconds),report.revision)
                    if (pending[key] === report) pending.remove(key)
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    if (!enabled(report.revision) || pending[key] !== report) return@withLock
                    report.error = progressFailure(e)
                }
                if (enabled(report.revision)) {
                    val success = report.error == null
                    if (lastSyncSucceeded != success) {
                        Diagnostics.record(if (success) AppEvent.PROGRESS_OK else AppEvent.PROGRESS_FAILED)
                        lastSyncSucceeded = success
                    }
                    account.syncIssue = pending.values.lastOrNull { it.error != null }?.error
                }
            }
        }
    }
    private fun enabled(revision: Int) = account.syncProgress && account.historyUser != null && account.revision == revision
    fun reset() { pending.clear(); lastSyncSucceeded = null }

    suspend fun deleteHistory(entry: Entry, prefs: SharedPreferences, revision: Int): Clip {
        if (revision != account.revision) throw CancellationException()
        val clip = requireNotNull(entry.clip)
        val guest = account.historyId == 0L
        val target = if (guest) {
            if (!clip.localHistory || entry.historyKid != null) throw SignedOut()
            clip
        } else {
            if (account.historyUser == null) throw SignedOut()
            val remote = if (entry.historyKid != null) entry else account.findHistoryEntry(clip,revision)
            val kid = remote.historyKid ?: throw ServiceError("缺少 B 站历史记录编号，请刷新后重试")
            val resolved = if (clip.episode > 0 && clip.season == 0L)
                clip.copy(season = requireNotNull(remote.clip).season) else clip
            writes.withLock {
                account.submit(HISTORY_DELETE,mapOf("kid" to kid,"jsonp" to "jsonp"),revision)
                if (revision != account.revision) throw CancellationException()
                pending.values.removeAll { it.revision == revision && it.clip.sameHistoryRecord(resolved) }
                account.syncIssue = pending.values.lastOrNull { it.revision == revision && it.error != null }?.error
                account.historyWeb.clearPlayerCache()
            }
            resolved
        }
        prefs.removeViewing(target,localOnly = guest)
        account.historyVersion++
        return target
    }

    fun report(revision: Int, clip: Clip, seconds: Long) {
        if (!enabled(revision) || clip.live || clip.cid <= 0) return
        val item = Report(revision,clip,seconds)
        pending.remove(clip.historyIdentity)
        pending[clip.historyIdentity] = item
        if (pending.size > 32) pending.remove(pending.keys.first())
        worker.start()
        queue.trySend(item)
    }
    suspend fun resolve(revision: Int, source: Clip, detail: Detail, prefs: SharedPreferences,
                        onPlayerData: (Clip,JSONObject) -> Unit = { _,_ -> }): Pair<Detail,Long> {
        val c = detail.clip
        val group = c.progressGroup
        val active = pending.values.lastOrNull {
            enabled(revision) && it.revision == revision && it.clip.progressGroup == group &&
                android.os.SystemClock.elapsedRealtime()-it.created < 30000
        }
        val cloud = when {
            !enabled(revision) || c.live -> null
            source.localHistory && source.historyMs != null && source.viewedAt > 0 && source.key == c.key ->
                Bookmark(c.cid,prefs.getLong(c.key,source.historyMs),c.episode)
            active != null -> Bookmark(active.clip.cid,active.seconds*1000,active.clip.episode)
            source.explicitPart && source.episode > 0 && source.episode == c.episode && source.historyMs != null ->
                Bookmark(c.cid,source.historyMs,c.episode)
            else -> try {
                val bookmark = if (source.episode == 0L && !source.explicitPart && c.season > 0) {
                    seasonBookmark(account.get("/pgc/view/web/season/user/status?season_id=${c.season}"))
                } else {
                    val data = account.playerData(c)
                    onPlayerData(c,data)
                    playerBookmark(data)
                }
                bookmark.also {
                    android.util.Log.i("BiCoBiCo","Progress read succeeded season=${c.season > 0} hasBookmark=${it != null}")
                }
            } catch (e: CancellationException) { throw e }
              catch (e: Exception) {
                  android.util.Log.i("BiCoBiCo","Progress unavailable: ${e.javaClass.simpleName}")
                  null
              }
        }
        val record = if (!enabled(revision)) null else {
            cloud?.takeIf {
                !source.explicitPart || if (it.episode > 0) it.episode == c.episode else it.cid == c.cid
            } ?: source.historyMs?.let { Bookmark(source.cid,it,source.episode) }
        }
        return resumePoint(source,detail,record,prefs.getLong(group,0)) { prefs.getLong(it.key,0L) }
    }
}

// Count elapsed playing time across seeks and player rebuilds, never media position.
internal class FeedWatchTime {
    private var since: Long? = null
    private var elapsed = 0L

    fun allows(minSeconds: Int, playing: Boolean, now: Long): Boolean {
        since?.let { elapsed += now - it }
        since = if (playing) now else null
        return minSeconds >= 0 && elapsed >= minSeconds * 1000L
    }
}

internal class ProgressClock(private val anonymous: Boolean = false) {
    private var lastLocal = Long.MIN_VALUE
    private var lastSavedPosition = Long.MIN_VALUE
    private var lastRemote = Long.MIN_VALUE
    private var lastSecond = Long.MIN_VALUE
    private var started = false

    fun update(playing: Boolean,ended: Boolean,position: Long,now: Long,force: Boolean,
               save: (Long) -> Unit, send: (Long) -> Unit, enabled: Boolean = true) {
        // Disposal can force a checkpoint even when the periodic playback job never ran.
        if (anonymous) return
        if (playing) started = true
        if (!enabled || !started || position <= 0 && !ended && (!force || lastLocal == Long.MIN_VALUE)) return
        val second = if (ended) -1L else position / 1000
        // Closing an already paused window must not date the old bookmark as a new view.
        val savePosition = if (ended) -1L else position
        if (savePosition != lastSavedPosition && (force || ended || lastLocal == Long.MIN_VALUE || now-lastLocal >= 5000)) {
            save(if (ended) 0L else position)
            lastSavedPosition = savePosition
            lastLocal = now
        }
        // Register the first actual second, including videos closed before the first periodic update.
        val due = if (lastRemote == Long.MIN_VALUE) second > 0 else now-lastRemote >= 5000
        if (second != 0L && (force || ended || due) && second != lastSecond) {
            lastRemote = now
            lastSecond = second
            send(second)
        }
    }
}
