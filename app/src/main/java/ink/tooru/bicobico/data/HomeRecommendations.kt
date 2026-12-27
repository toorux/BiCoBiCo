package ink.tooru.bicobico.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

// A refresh can return a short batch or repeat videos from the previous grid.
internal suspend fun fillHomeRefresh(
    first: HomeRecommendations, previous: List<Clip>, columns: Int,
    hidden: Set<String>, feedback: Set<String>, loadMore: suspend (Int) -> HomeRecommendations
): HomeRecommendations {
    val target = columns.coerceIn(1, 10) * 3
    val old = previous.mapTo(hashSetOf()) { it.bvid }
    val seen = hashSetOf<String>()
    val fresh = mutableListOf<Clip>()
    val repeated = mutableListOf<Clip>()
    fun add(batch: HomeRecommendations) {
        for (card in batch.cards) {
            if (!seen.add(card.bvid)) continue
            if (card.bvid in old || card.hiddenFromFeed(hidden, feedback)) repeated.add(card)
            else fresh.add(card)
        }
    }
    add(first)
    var cursor = first.nextIndex
    // Keep successful batches if optional pagination stalls or fails.
    if (fresh.size < target) withTimeoutOrNull(2000L) {
        for (attempt in 1..2) {
            val next = try {
                loadMore(cursor)
            } catch (_: IOException) {
                break
            } catch (_: ServiceError) {
                break
            }
            if (next.cards.isEmpty() || next.nextIndex <= cursor) break
            cursor = next.nextIndex
            add(next)
            if (fresh.size >= target) break
        }
    }
    return first.copy(cards = fresh + repeated, nextIndex = cursor)
}

internal fun twoScreenCount(width: Int, height: Int, cardWidth: Int, cardHeight: Int, gap: Int): Int {
    if (minOf(width,height,cardWidth,cardHeight) <= 0) return 0
    val columns = ((width + gap) / (cardWidth + gap).toFloat()).roundToInt().coerceAtLeast(1)
    val rows = (2 * height + cardHeight + gap - 1) / (cardHeight + gap)
    return columns * rows
}

internal data class HomeRecommendations(val cards: List<Clip>, val nextIndex: Int, val fromWeb: Boolean = false) {
    fun encode(): String = JSONObject().apply {
        put("next",nextIndex)
        put("fromWeb",fromWeb)
        put("cards",JSONArray().apply {
            cards.forEach { card ->
                put(clipJson(card).apply {
                    put("info",card.info)
                    put("tag",card.tag)
                    put("track",card.recommendationTrack)
                    put("aspect",card.videoAspect?.toDouble())
                    put("links",JSONObject(card.linkTitles))
                })
            }
        })
    }.toString()

    companion object {
        fun decode(raw: String?): HomeRecommendations? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val root = JSONObject(raw)
                val next = root.getInt("next")
                val cards = root.getJSONArray("cards").objects().map { item ->
                    val links = item.getJSONObject("links")
                    readClip(item).copy(
                        info = item.str("info"), tag = item.str("tag"),
                        recommendationTrack = if (item.has("track")) item.getString("track") else null,
                        videoAspect = item.optDouble("aspect").toFloat().takeIf { it.isFinite() && it > 0 },
                        linkTitles = links.keys().asSequence().associateWith { links.getString(it) }
                    )
                }
                require(next > 0 && cards.isNotEmpty() && cards.all { it.bvid.startsWith("BV") && it.title.isNotBlank() })
                HomeRecommendations(cards.distinctBy { it.bvid },next,root.optBoolean("fromWeb"))
            }.getOrNull()
        }
    }
}
