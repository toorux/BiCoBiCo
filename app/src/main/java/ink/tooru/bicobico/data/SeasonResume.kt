package ink.tooru.bicobico.data

import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal fun SeasonInfo.localEpisode(prefs: SharedPreferences): Clip? {
    val cid = prefs.getLong("season:$id",0L)
    if (cid <= 0) return null
    val clip = groups.firstNotNullOfOrNull { (_,clips) -> clips.find { it.cid == cid } } ?: return null
    return clip.copy(historyMs = prefs.getLong(clip.key,0L),localHistory = true,
        viewedAt = prefs.getLong("viewedAt:" + clip.key,0L))
}

internal fun SeasonInfo.episodeById(episode: Long): Clip? =
    groups.firstNotNullOfOrNull { (_,clips) -> clips.find { it.episode == episode && it.cid > 0 } }

internal fun latestEpisode(local: Clip?, cloud: Clip?): Clip? = when {
    local == null -> cloud
    cloud == null -> local
    cloud.viewedAt > 0 -> if (cloud.viewedAt > local.viewedAt) cloud else local
    else -> cloud
}

internal suspend fun Account.cloudEpisode(data: SeasonInfo, local: Clip?): Clip? {
    val status = get("/pgc/view/web/season/user/status?season_id=${data.id}")
    val progress = status.optJSONObject("progress") ?: return null
    val clip = data.episodeById(progress.optLong("last_ep_id")) ?: return null
    val remote = clip.copy(historyMs = seasonBookmark(status)?.ms,viewedAt = progress.optLong("view_at"))
    if (local == null || remote.viewedAt > 0) return remote
    if (local.episode == remote.episode && local.reportSeconds == remote.reportSeconds) return local
    // Season status often carries a position but no timestamp. Compare dated history
    // only on disagreement, so a delayed heartbeat cannot rewind recent local viewing.
    val dated = try {
        withTimeoutOrNull(1500) {
            library(Destination(Shelf.HISTORY),null).entries.firstNotNullOfOrNull { entry ->
                entry.clip?.takeIf { it.episode == remote.episode && it.viewedAt > 0 }
            }
        }
    } catch (e: CancellationException) { throw e }
      catch (_: Exception) { null }
    return if (dated != null) remote.copy(viewedAt = dated.viewedAt)
        else if (syncIssue != null || local.viewedAt >= System.currentTimeMillis()/1000 - 30) local
        else remote
}

internal fun SeasonInfo.resumeEpisode(source: Clip, history: Clip?): Clip? {
    val requested = episodeById(source.episode)
    if (requested != null && (source.explicitPart || source.season == 0L)) {
        return if (requested.episode == history?.episode) history else requested
    }
    val watched = history ?: return requested
    val group = groups.firstOrNull { (_,clips) -> clips.any { it.episode == watched.episode } } ?: return requested
    if (watched.historyMs != null && watched.historyMs < 0) {
        val index = group.second.indexOfFirst { it.episode == watched.episode }
        group.second.drop(index + 1).firstOrNull { it.cid > 0 }?.let { return it }
    }
    return watched
}
