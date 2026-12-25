package ink.tooru.bicobico.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SeasonCreditsTest {
    private val actor = Credit("甲","",true)
    private val director = Credit("甲","导演",false)
    private fun subject() = JSONObject("""{"id":12,"name_cn":"作品","type":6,"air_date":"2020-03-02",
        "staff":[{"id":18,"name":"甲","jobs":["主演"],"images":{"medium":"http://lain.bgm.tv/pic/crt/m/aa/bb/18_prsn_abc.jpg"}},
                 {"id":19,"name":"甲","jobs":["导演"],"images":{"medium":"https://lain.bgm.tv/pic/crt/m/aa/bb/19_prsn_xyz.jpg"}}]}""")
    private fun match(j: JSONObject) = portraits(j,12,"作品",6,2020,listOf(actor,director))

    @Test fun splitsNamesAndPreservesRoles() {
        assertEquals(listOf(actor,Credit("乙","",true)),credits("甲、乙、甲",true))
        assertEquals(listOf(director,Credit("乙（工作室/原案）","导演",false)),credits("导演：甲、乙（工作室/原案）",false))
        assertEquals(Credit("甲","角色",true),credits("角色: 甲",true).single())
    }

    @Test fun sameNameDifferentJobsUseDifferentIds() {
        val images = match(subject())
        assertEquals("https://lain.bgm.tv/pic/crt/m/aa/bb/18_prsn_abc.jpg",images[actor])
        assertTrue(images.getValue(director).endsWith("19_prsn_xyz.jpg"))
    }

    @Test fun rejectsAmbiguousOrUnverifiedSubjectsAndPeople() {
        val j = subject()
        assertTrue(match(j.put("air_date","2021-03-02")).isEmpty())
        val list = JSONObject("""{"list":[{"name":"作品","id":1,"type":6},{"name":"作品","id":2,"type":6}]}""")
        assertNull(subjectId(list,"作品",6))
        val duplicate = subject()
        duplicate.getJSONArray("staff").put(JSONObject("""{"id":88,"name":"甲","jobs":["主演"]}"""))
        assertNull(match(duplicate)[actor])
        val bad = subject()
        bad.getJSONArray("staff").getJSONObject(0).put("id",999)
        assertNull(match(bad)[actor])
    }

    @Test fun voiceRequiresMatchingCharacterAndPerson() {
        val j = subject().put("crt",org.json.JSONArray("""[{"name_cn":"角色","actors":[
            {"id":33,"name":"乙﨑","images":{"medium":"http://lain.bgm.tv/pic/crt/m/aa/bb/33_prsn_x.jpg?r=1671262190"}}]}]"""))
        val voice = Credit("乙崎","角色",true)
        val people = listOf(voice,voice.copy(role="其他"),voice.copy(name="甲"))
        assertEquals(setOf(voice),portraits(j,12,"作品",6,2020,people).keys)
    }
}
