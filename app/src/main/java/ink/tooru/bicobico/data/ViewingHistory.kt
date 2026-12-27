package ink.tooru.bicobico.data

import android.content.SharedPreferences

// A history card represents the last part watched of an upload. Episodes and live
// rooms have independent identities, even when the cloud omits a BV or CID.
internal val Clip.historyIdentity: String get() = when {
    live -> "room:$room"
    episode > 0 -> "ep:$episode"
    bvid.isNotBlank() -> "video:$bvid"
    aid > 0 -> "aid:$aid"
    else -> key
}

internal val Clip.reportSeconds: Long? get() = historyMs?.let { if (it < 0) -1L else it / 1000 }

// Bilibili deletes a whole upload, season or live room, even if a different part
// or episode was last viewed on the other device. Never match by title or CID.
internal fun Clip.sameHistoryRecord(other: Clip): Boolean = when {
    live || other.live -> room == other.room
    season > 0 && other.season > 0 -> season == other.season
    episode > 0 || other.episode > 0 -> episode == other.episode
    season > 0 || other.season > 0 -> false
    bvid.isNotBlank() && other.bvid.isNotBlank() -> bvid == other.bvid
    else -> aid > 0 && aid == other.aid
}

private fun Clip.replaces(other: Clip): Boolean {
    if (viewedAt != other.viewedAt) return viewedAt > other.viewedAt
    if (viewedAt == 0L || other.localHistory) return false
    return key != other.key || reportSeconds != other.reportSeconds
}

internal fun mergeViewingHistory(cloud: List<Entry>, recent: List<Clip>, hasMore: Boolean = false): List<Entry> {
    val rows = linkedMapOf<String,Entry>()
    var oldest = Long.MAX_VALUE
    for (entry in cloud) {
        val clip = entry.clip ?: continue
        if (clip.viewedAt > 0) oldest = minOf(oldest,clip.viewedAt)
        val old = rows[clip.historyIdentity]?.clip
        if (old == null || old.viewedAt < clip.viewedAt) rows[clip.historyIdentity] = entry
    }
    for (local in recent) {
        val row = rows[local.historyIdentity]
        val other = row?.clip
        // Older items, including ties at the cursor, may still arrive on the next page.
        if (other == null && hasMore && local.viewedAt <= oldest) continue
        // Records from older builds have no time. Keep them in their saved order,
        // but never let an undated bookmark replace a dated cross-device record.
        if (other != null && !local.replaces(other)) continue
        // The server can timestamp a view before the final local checkpoint.
        // Keep its entry when the part and reported position already agree.
        if (other != null && !other.localHistory && local.key == other.key &&
            local.reportSeconds == other.reportSeconds) {
            rows[local.historyIdentity] = row.copy(clip = other.copy(viewedAt = local.viewedAt))
            continue
        }
        val clip = local.copy(explicitPart = true,localHistory = true,
            season = other?.season?.takeIf { it > 0 } ?: local.season)
        rows[clip.historyIdentity] = Entry(clip.title,clip.author,clip.cover,clip,historyKid = row?.historyKid)
    }
    return rows.values.sortedByDescending { it.clip?.viewedAt }
}

internal fun SharedPreferences.localViewingHistory(): List<Clip> =
    readRecent(getString("history","[]") ?: "[]").map { clip ->
        val position = when {
            clip.live -> null
            contains(clip.key) -> getLong(clip.key,0L)
            else -> clip.historyMs
        }
        clip.copy(explicitPart = true,localHistory = true,historyMs = position,
            viewedAt = getLong("viewedAt:" + clip.key,clip.viewedAt))
    }

// Keep the index, timestamp and resume position in the same account-specific file.
// The index changes only when the active video changes, not on every progress tick.
internal fun SharedPreferences.recordViewing(item: Clip) {
    val editor = edit().putLong("viewedAt:" + item.key,item.viewedAt)
    if (!item.live && item.historyMs != null) {
        editor.putLong(item.key,item.historyMs).putLong(item.progressGroup,item.cid)
    }
    if (getString("historyHead",null) != item.key) {
        val recent = readRecent(getString("history","[]") ?: "[]")
        val updated = listOf(item) + recent.filterNot { it.key == item.key }
        editor.putString("history",recentJson(updated)).putString("historyHead",item.key)
    }
    editor.apply()
}

// Guest history is per part. Signed-in deletion follows the server's scope.
internal fun SharedPreferences.removeViewing(target: Clip, localOnly: Boolean) {
    val recent = readRecent(getString("history","[]") ?: "[]")
    val (removed,kept) = recent.partition {
        if (localOnly) it.key == target.key else it.sameHistoryRecord(target)
    }
    val editor = edit().putString("history",recentJson(kept))
    val head = getString("historyHead",null)
    for (clip in removed + target) {
        if (head == clip.key) editor.remove("historyHead")
        editor.remove("viewedAt:" + clip.key)
        if (!clip.live) {
            editor.remove(clip.key)
            if (!localOnly || getLong(clip.progressGroup,0L) == clip.cid) editor.remove(clip.progressGroup)
        }
    }
    editor.apply()
}
