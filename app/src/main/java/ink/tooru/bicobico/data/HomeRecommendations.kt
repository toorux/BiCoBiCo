package ink.tooru.bicobico.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

internal enum class RecommendationSource(val label: String) {
    PHONE("手机端"), TABLET("平板端"), WEB("网页端")
}

internal data class RefreshedHome(val cards: List<Clip>, val boundary: Int)

internal fun refreshHomeCards(previous: List<Clip>, incoming: List<Clip>, keep: Boolean): RefreshedHome {
    val retained = if (keep) previous else emptyList()
    val cards = mergePage(Channel.HOME,1,retained,incoming)
    val seen = retained.mapTo(hashSetOf()) { it.bvid }
    return RefreshedHome(cards,cards.indexOfFirst { it.bvid in seen }.coerceAtLeast(0))
}

// Both mobile and web use consecutive indices starting at zero for a fresh list.
internal suspend fun fillHomeRefresh(
    previous: List<Clip>, hidden: Set<String>, feedback: Set<String>,
    load: suspend (index: Int, more: Boolean) -> HomeRecommendations
): HomeRecommendations = coroutineScope {
    val firstPage = async { load(0, false) }
    val extraPage = async {
        // A slow or failed second page must not discard the first or skip a page.
        try {
            withTimeoutOrNull(2000L) { load(1, true) }
        } catch (_: IOException) {
            null
        } catch (_: ServiceError) {
            null
        }
    }
    val first = firstPage.await()
    val extra = extraPage.await()?.takeIf { it.cards.isNotEmpty() && it.nextIndex > first.nextIndex }
    val old = previous.mapTo(hashSetOf()) { it.bvid }
    val cards = (first.cards + extra?.cards.orEmpty()).distinctBy { it.bvid }
    val (fresh, repeated) = cards.partition {
        it.bvid !in old && !it.hiddenFromFeed(hidden, feedback)
    }
    first.copy(cards = fresh + repeated, nextIndex = extra?.nextIndex ?: first.nextIndex)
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
