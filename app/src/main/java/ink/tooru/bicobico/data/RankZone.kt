package ink.tooru.bicobico.data

import okhttp3.HttpUrl
import org.json.JSONArray

internal enum class RankZone(val label: String, val rid: Int = 0, val seasonType: Int = 0) {
    ALL("全站"), ANIME("番剧", seasonType = 1), DOMESTIC("国创", seasonType = 4),
    ANIMATION("动画", 1005), MUSIC("音乐", 1003), DANCE("舞蹈", 1004),
    GAME("游戏", 1008), KNOWLEDGE("知识", 1010), TECH("科技", 1012),
    SPORTS("运动", 1018), CAR("汽车", 1013), FOOD("美食", 1020),
    ANIMAL("动物", 1024), KICHIKU("鬼畜", 1007), FASHION("时尚", 1014),
    ENTERTAINMENT("娱乐", 1002), FILM("影视", 1001), DOCUMENTARY("记录", seasonType = 3),
    MOVIE("电影", seasonType = 2), TV("剧集", seasonType = 5), VARIETY("综艺", seasonType = 7);

    val path get() = when (seasonType) {
        0 -> "/x/web-interface/ranking/v2"
        1 -> "/pgc/web/rank/list"
        else -> "/pgc/season/rank/web/list"
    }
    val fields get() = if (seasonType == 0) mapOf("rid" to rid.toString(), "type" to "all")
        else mapOf("season_type" to seasonType.toString(), "day" to "3")

    fun cards(list: JSONArray?): List<Clip> = if (seasonType == 0) list.objects().mapNotNull(::video)
        else seasonCards(list).map { it.copy(seasonType = seasonType, cinema = seasonType in setOf(2,3,5,7)) }
}

internal fun isRankEndpoint(url: HttpUrl): Boolean =
    url.isHttps && url.host == "api.bilibili.com" && url.port == 443 &&
        RankZone.entries.any { it.path == url.encodedPath }

internal suspend fun Account.ranking(zone: RankZone): List<Clip> {
    val owner = homeWeb
    val query = owner.signedQuery(zone.fields)
    return zone.cards(recommendationData("${zone.path}?$query", owner).optJSONArray("list"))
}
