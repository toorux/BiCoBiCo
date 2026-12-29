package ink.tooru.bicobico.data

import org.json.JSONObject
import kotlin.math.floor

private const val BV_XOR = 23442827791579L
private const val BV_MASK = 2251799813685247L
private const val BV_MAX_AID = 1L shl 51
private const val BV_BASE = 58
private const val BV_ALPHABET = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf"
private val mobileCount = Regex("""([0-9]+(?:\.[0-9]+)?)\s*(千|万|亿)?""")

internal fun aidToBvid(aid: Long): String? {
    if (aid <= 0 || aid >= BV_MAX_AID) return null
    val chars = CharArray(12) { if (it < 3) "BV1"[it] else '0' }
    var index = chars.lastIndex
    var value = (BV_MAX_AID or aid) xor BV_XOR
    while (value > 0 && index >= 3) {
        chars[index--] = BV_ALPHABET[(value % BV_BASE).toInt()]
        value /= BV_BASE
    }
    if (value > 0) return null
    chars[3] = chars[9].also { chars[9] = chars[3] }
    chars[4] = chars[7].also { chars[7] = chars[4] }
    return chars.concatToString()
}

internal fun bvidToAid(bvid: String): Long? {
    if (!Regex("BV1[0-9A-Za-z]{9}").matches(bvid)) return null
    val chars = bvid.substring(3).toCharArray()
    chars[0] = chars[6].also { chars[6] = chars[0] }
    chars[1] = chars[4].also { chars[4] = chars[1] }
    var value = 0L
    for (char in chars) {
        val digit = BV_ALPHABET.indexOf(char)
        if (digit < 0) return null
        value = value * BV_BASE + digit
    }
    return ((value and BV_MASK) xor BV_XOR).takeIf { it > 0 }
}

internal fun parseMobileCount(raw: String): Long {
    val match = mobileCount.find(raw) ?: return 0
    val number = match.groupValues[1].toDoubleOrNull() ?: return 0
    val scale = when (match.groupValues[2]) {
        "千" -> 1_000.0
        "万" -> 10_000.0
        "亿" -> 100_000_000.0
        else -> 1.0
    }
    val result = floor(number * scale)
    return if (result.isFinite() && result >= 0 && result <= Long.MAX_VALUE.toDouble()) result.toLong() else 0
}

private fun Any?.positiveLong(): Long? = when (this) {
    is Number -> toLong()
    is String -> trim().toLongOrNull()
    else -> null
}?.takeIf { it > 0 }

private fun Any?.nonNegativeLong(): Long? = when (this) {
    is Number -> toLong()
    is String -> trim().toLongOrNull()
    else -> null
}?.takeIf { it >= 0 }

private fun JSONObject.count(
    textField: String,
    statField: String,
    stat: JSONObject?,
    fallbackField: String
): Long? {
    if (has(textField) && !isNull(textField)) return parseMobileCount(str(textField))
    if (stat != null && stat.has(statField) && !stat.isNull(statField))
        return stat.opt(statField).nonNegativeLong()
    if (has(fallbackField) && !isNull(fallbackField))
        return opt(fallbackField).nonNegativeLong()
    return null
}

private fun JSONObject.isUpload(): Boolean {
    val target = str("goto")
    val kind = str("card_goto").ifBlank { target }
    if (kind.startsWith("ad_") || target.startsWith("ad_") || !isNull("ad_info") || optInt("is_ad") == 1)
        return false
    if (kind == "bangumi" || target == "bangumi" || kind == "live" || target == "live") return false
    val playable = opt("can_play").positiveLong() == 1L
    if (!isNull("can_play") && !playable) return false
    if (kind.isBlank() || kind == "av") return true

    // Presentation variants need an explicit video target. Their param may be a room or episode ID.
    val player = optJSONObject("player_args") ?: return false
    val aid = player.opt("aid").positiveLong() ?: return false
    if (!playable || player.opt("cid").positiveLong() == null) return false
    if (target != "av" && str("uri").substringBefore('?') != "bilibili://video/$aid") return false
    return str("bvid").let { it.isBlank() || it == aidToBvid(aid) }
}

private fun mobileCard(item: JSONObject, fallbackTrack: String): Clip? {
    if (!item.isUpload()) return null
    val player = item.optJSONObject("player_args")
    val args = item.optJSONObject("args")
    val aid = player?.opt("aid").positiveLong()
        ?: item.opt("param").positiveLong()
        ?: item.opt("aid").positiveLong()
        ?: item.opt("id").positiveLong()
        ?: 0L
    val declared = item.str("bvid").trim().let {
        if (it.startsWith("bv",ignoreCase = true)) "BV" + it.substring(2) else it
    }
    val bvid = declared.takeIf { it.startsWith("BV") && it.length > 2 } ?: aidToBvid(aid)
    if (bvid.isNullOrBlank()) return null
    val resolvedAid = aid.takeIf { it > 0 } ?: bvidToAid(bvid) ?: 0L
    val owner = item.optJSONObject("owner")
    val desc = item.optJSONObject("desc_button")
    val author = args?.str("up_name").orEmpty()
        .ifBlank { desc?.str("text").orEmpty() }
        .ifBlank { owner?.str("name").orEmpty() }
    val stat = item.optJSONObject("stat")
    val cover = item.str("cover").ifBlank { item.str("pic") }.secureUrl()
    val views = item.count("cover_left_text_1", "view", stat, "play") ?: 0L
    val danmaku = item.count("cover_left_text_2", "danmaku", stat, "video_review")
    val track = item.str("track_id").ifBlank { fallbackTrack }.takeIf { it.isNotBlank() }
    return Clip(
        item.str("title"),
        author,
        cover,
        bvid,
        aid = resolvedAid,
        cid = player?.opt("cid").nonNegativeLong() ?: item.opt("cid").nonNegativeLong() ?: 0L,
        duration = player?.opt("duration").nonNegativeLong() ?: item.opt("duration").nonNegativeLong() ?: 0L,
        views = views,
        published = item.optLong("pubdate",args?.optLong("pubdate") ?: 0L),
        info = item.str("desc"),
        tag = args?.str("tname").orEmpty(),
        mid = args?.opt("up_id").positiveLong() ?: owner?.opt("mid").positiveLong() ?: 0L,
        danmaku = danmaku,
        recommendationTrack = track,
        videoAspect = item.videoAspect(),
        panorama = item.markedPanorama() || player?.markedPanorama() == true
    )
}

internal fun mobileRecommendationCards(data: JSONObject, more: Boolean): List<Clip> {
    val items = data.optJSONArray("items")
        ?: throw ServiceError("移动推荐数据缺失")
    val track = data.str("track_id")
    val cards = (0 until items.length()).mapNotNull { index ->
        val item = items.optJSONObject(index) ?: return@mapNotNull null
        runCatching { mobileCard(item, track) }.getOrNull()
    }.distinctBy { it.bvid }
    if (cards.isEmpty() && !more)
        throw ServiceError("暂时没有推荐内容，请重试")
    return cards
}
