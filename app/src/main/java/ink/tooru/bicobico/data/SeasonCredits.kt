package ink.tooru.bicobico.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class Credit(val name: String, val role: String, val cast: Boolean)

internal fun credits(text: String, cast: Boolean): List<Credit> = buildList {
    for (line in text.split('\n','；',';')) {
        val split = line.indexOfAny(charArrayOf('：',':'))
        val role = if (split < 0) "" else line.take(split).trim()
        val names = line.substring(split + 1)
        // Keep parenthetical affiliations intact, including punctuation inside them.
        var depth = 0
        var start = 0
        for (i in 0..names.length) {
            val c = names.getOrNull(i)
            when {
                c == null || depth == 0 && c in "、，,／/" -> {
                    val name = names.substring(start,i).trim()
                    if (name.isNotEmpty()) add(Credit(name,role,cast))
                    start = i+1
                }
                c == '(' || c == '（' -> depth++
                c == ')' || c == '）' -> depth = (depth-1).coerceAtLeast(0)
            }
        }
    }
}.distinct()

private fun normalized(s: String) = s.filterNot { it.isWhitespace() || it in "·・" }.replace('﨑','崎').lowercase()
private fun JSONObject.creditNames() = listOf(str("name"),str("name_cn")).map(::normalized).filter(String::isNotBlank)
private fun job(s: String) = when (s) {
    "监督","監督" -> "导演"
    "脚本" -> "编剧"
    "主演","出演","配角","演员" -> "演员"
    else -> s
}

internal fun subjectId(result: JSONObject,title: String,type: Int) =
    result.optJSONArray("list").objects().filter {
        it.optInt("type") == type && normalized(title) in it.creditNames() && it.optLong("id") > 0
    }.map { it.optLong("id") }.distinct().singleOrNull()

private val portraitPath = Regex("""https?://lain\.bgm\.tv(/pic/crt/[lms]/[a-f0-9]{2}/[a-f0-9]{2}/(\d+)_prsn_[\w-]+\.(?:jpg|jpeg|png|webp)(?:\?r=\d+)?)""")

internal fun portraits(subject: JSONObject, id: Long, title: String, type: Int, year: Int,
                       people: List<Credit>, simplify: (String) -> String = { it }): Map<Credit,String> {
    if (subject.optLong("id") != id || subject.optInt("type") != type || normalized(title) !in subject.creditNames() ||
        subject.str("air_date").take(4).toIntOrNull() != year) return emptyMap()
    val staff = subject.optJSONArray("staff").objects()
    val characters = subject.optJSONArray("crt").objects()
    fun key(name: String) = normalized(simplify(name))
    return buildMap {
        for (person in people) {
            val name = key(person.name.substringBefore('（').substringBefore('('))
            if (name.isBlank()) continue
            val candidates = if (person.cast && person.role.isNotBlank() && job(person.role) != "演员") {
                characters.filter { key(person.role) in it.creditNames().map(::key) }
                    .flatMap { it.optJSONArray("actors").objects() }
            } else {
                val role = if (person.cast) "演员" else job(person.role)
                if (role.isBlank()) continue
                staff.filter { item ->
                    val jobs = item.optJSONArray("jobs")
                    jobs != null && (0 until jobs.length()).any { job(jobs.optString(it)) == role }
                }
            }
            val match = candidates.filter { name in it.creditNames().map(::key) }.distinctBy { it.optLong("id") }
                .singleOrNull() ?: continue
            val images = match.optJSONObject("images") ?: continue
            val path = portraitPath.matchEntire(images.str("medium").ifBlank { images.str("large") }) ?: continue
            if (match.optLong("id") > 0 && path.groupValues[2].toLongOrNull() == match.optLong("id"))
                put(person,"https://lain.bgm.tv" + path.groupValues[1])
        }
    }
}

// Public catalog requests never use Bilibili sessions or viewer identifiers.
internal object CreditImages {
    private val calls = ApiCalls()
    private val client = Bili.client.newBuilder().followRedirects(false).callTimeout(6,TimeUnit.SECONDS).build()
    private suspend fun read(url: okhttp3.HttpUrl): JSONObject? {
        val request = Request.Builder().url(url).header("User-Agent","MediaCredits/1.0 (Android)").build()
        return calls.execute(client,request,retry = false).use {
            if (it.isSuccessful) it.body?.string()?.let(::JSONObject) else null
        }
    }

    suspend fun load(data: SeasonInfo, people: List<Credit>): Map<Credit,String> = withContext(Dispatchers.IO) {
        val year = data.year ?: return@withContext emptyMap()
        if (people.isEmpty() || data.title.isBlank()) return@withContext emptyMap()
        val type = if (data.type == 1 || data.type == 4) 2 else 6
        val url = "https://api.bgm.tv/search/subject/".toHttpUrl().newBuilder().addPathSegment(data.title)
            .addQueryParameter("responseGroup","small").addQueryParameter("max_results","5").build()
        val result = read(url) ?: return@withContext emptyMap()
        val id = subjectId(result,data.title,type) ?: return@withContext emptyMap()
        val subject = read("https://api.bgm.tv/subject/$id?responseGroup=large".toHttpUrl()) ?: return@withContext emptyMap()
        val converter = android.icu.text.Transliterator.getInstance("Traditional-Simplified")
        portraits(subject,id,data.title,type,year,people) { converter.transliterate(it) }
    }
}
