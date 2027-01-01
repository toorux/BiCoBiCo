package ink.tooru.bicobico.platform

import android.content.Context
import ink.tooru.bicobico.data.*
import ink.tooru.bicobico.player.CdnSample
import ink.tooru.bicobico.player.Mirror
import ink.tooru.bicobico.player.mediaUrl
import ink.tooru.bicobico.player.testCdn
import kotlinx.coroutines.*
import org.json.JSONObject

// Keep the original video pair at columns 53–54 for compatibility with earlier exports.
private fun unavailable(state: Long) = listOf(-1L,-1L,state) + List(10 + Mirror.entries.size * 3) { -1L }

internal suspend fun Context.checkDash(account: Account?, clip: Clip?): List<Long> {
    val user = account?.videoUser ?: return unavailable(0)
    if (clip == null) return unavailable(2)
    val prefs = getSharedPreferences(viewingPreferences(user.id),0)
    val quality = prefs.getInt("resolution",80)
    val preferred = VideoCodec.fromId(prefs.getInt("videoCodec",0))
    val data = try {
        account.videoWeb.videoFormats(clip,quality)
    } catch (e: CancellationException) { throw e }
      catch (_: SignedOut) { return unavailable(3) }
      catch (_: Exception) { return unavailable(4) }
    val start = System.nanoTime()
    return dashResults(data,quality,preferred) { url ->
        currentCoroutineContext().ensureActive()
        if (account.videoUser?.id != user.id) CdnSample(-8)
        else withTimeoutOrNull(18000-elapsed(start)) { testCdn(url,65536) } ?: CdnSample(-9)
    }
}

internal suspend fun dashResults(data: JSONObject, quality: Int, preferred: VideoCodec? = null,
                                 sample: suspend (String) -> CdnSample): List<Long> {
    if (data.optBoolean("is_drm") || data.optInt("is_drm") == 1 ||
        data.optBoolean("is_preview") || data.optInt("is_preview") == 1) return unavailable(5)
    val stream = dashChoices(data,quality).preferCodec(preferred).firstOrNull() ?: return unavailable(5)
    val tracks = data.optJSONObject("dash")?.optJSONArray("video").objects()
        .filter { it.optInt("id") == stream.quality && it.mediaUrl().isNotEmpty() }
    val selected = tracks.firstOrNull { it.mediaUrl() == stream.url } ?: return unavailable(5)
    val cache = mutableMapOf<String,CdnSample>()
    suspend fun probe(url: String?): CdnSample {
        if (url == null) return CdnSample(-1)
        if (videoUrl(url) == null) return CdnSample(-7)
        return cache.getOrPut(url) { sample(url) }
    }
    suspend fun pair(main: String?, backups: List<String>) =
        listOf(probe(main).status,probe(backups.firstOrNull { videoUrl(it) != null } ?: backups.firstOrNull()).status)
    val video = pair(stream.url,stream.videoBackup)
    val audio = pair(stream.audio,stream.audioBackup)
    // Probe the selected video before optional codecs consume the shared time budget.
    val urls = listOf(stream.url) + stream.videoBackup
    val mirrors = Mirror.entries.flatMap { mirror ->
        val result = mirror.mediaUrl(urls)?.let { probe(it) } ?: CdnSample(-7)
        listOf(result.status,result.firstByteMs,result.bps)
    }
    val codecs = listOf(7,12,13).flatMap { code ->
        val track = tracks.firstOrNull { it.optInt("codecid") == code }
        pair(track?.mediaUrl(),track?.backups().orEmpty())
    }
    return video + listOf(1L,stream.quality.toLong(),selected.optLong("codecid",-1)) + audio + codecs + mirrors
}
