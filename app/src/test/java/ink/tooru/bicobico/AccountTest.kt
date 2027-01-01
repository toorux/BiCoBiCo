package ink.tooru.bicobico.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AccountTest {
    @Test fun liveDynamicUsesRoomInsteadOfAuthorOrPostId() {
        val item = JSONObject("""{"id_str":"123","type":"DYNAMIC_TYPE_LIVE_RCMD","modules":{
            "module_author":{"name":"主播","type":"AUTHOR_TYPE_NORMAL","mid":42},
            "module_dynamic":{"major":{"live_rcmd":{}}}}}""")
        val major = item.getJSONObject("modules").getJSONObject("module_dynamic").getJSONObject("major")
        val recommendation = major.getJSONObject("live_rcmd")
        val content = JSONObject("""{"live_play_info":{"room_id":"567","title":"开播啦","cover":"//img.example/live"}}""")
        for (value in listOf(content.toString(), content)) {
            recommendation.put("content", value)
            val clip = requireNotNull(dynamic(item)?.clip)
            assertEquals("room:567", clip.key)
            assertEquals("开播啦", clip.title)
            assertEquals("https://img.example/live", clip.cover)
            assertEquals(42L, clip.mid)
        }
        recommendation.put("content", "bad json")
        assertNull(requireNotNull(dynamic(item)).clip)
        major.remove("live_rcmd")
        major.put("live", JSONObject("""{"id":789}"""))
        assertEquals(789L, dynamic(item)?.clip?.room)
    }

    @Test fun separateViewingDataForGuestAndAccounts() {
        assertEquals("local_viewing", viewingPreferences(0))
        assertNotEquals(viewingPreferences(0), viewingPreferences(7))
        assertNotEquals(viewingPreferences(5), viewingPreferences(7))
    }

    @Test fun qrStatesRequireConfirmation() {
        assertEquals(ScanStatus.Waiting, scanStatus(86101))
        assertEquals(ScanStatus.Confirm, scanStatus(86090))
        assertEquals(ScanStatus.Expired, scanStatus(86038))
        assertEquals(ScanStatus.Done, scanStatus(0))
        assertThrows(ServiceError::class.java) { scanStatus(-1) }
    }

    @Test fun validatesAccountBeforeSaving() {
        assertThrows(SignedOut::class.java) { profile(JSONObject("""{"isLogin":false,"mid":1}""")) }
        val p = profile(JSONObject("""{"isLogin":true,"mid":8123456789,"uname":"用户",
            "level_info":{"current_level":5},"money":9.5,"face":"//image.example/head"}"""))
        assertEquals(8123456789L, p.id)
        assertEquals("https://image.example/head", p.face)
        assertEquals(5, p.level)
        assertEquals(9.5, p.coins, .001)
    }

    @Test fun historyAndFavoritesOpenCorrectContent() {
        val entry = archive(JSONObject("""{"history":{"oid":123,"bvid":"BVabc","cid":44361256549},
            "title":"视频","author_name":"UP"}"""))
        assertEquals("BVabc:44361256549", entry?.clip?.key)
        val favorite = archive(JSONObject("""{"bvid":"BV123","upper":{"name":"UP"}}"""))
        assertEquals("UP", favorite?.clip?.author)
        assertNull(archive(JSONObject("""{"title":"已失效"}""")))
    }

    @Test fun dynamicVideoOpensNativelyAndTextHasAPublicLink() {
        val post = JSONObject("""{"id_str":"123456789","modules":{"module_author":{"name":"UP"},
            "module_dynamic":{"desc":{"text":"图文"},"major":{"archive":{"bvid":"BV123","title":"投稿"}}}}}""")
        assertEquals("BV123", dynamic(post)?.clip?.bvid)
        post.getJSONObject("modules").getJSONObject("module_dynamic").remove("major")
        assertEquals("图文", dynamic(post)?.title)
        assertEquals("https://t.bilibili.com/123456789", dynamic(post)?.link)
    }

    @Test fun dynamicLikeStatusIsIdempotentAndNeverGoesNegative() {
        val post = requireNotNull(dynamic(JSONObject("""{"id_str":"123","modules":{
            "module_author":{},"module_dynamic":{"desc":{"text":"动态"}},
            "module_stat":{"like":{"count":3,"status":true}}}}"""))?.post)
        assertTrue(post.liked)
        assertEquals(post,post.withLike(true))
        val removed = post.withLike(false)
        assertFalse(removed.liked)
        assertEquals(2L,removed.likes)
        assertEquals(post,removed.withLike(true))
        assertEquals(0L,post.copy(likes = 0).withLike(false).likes)
    }

    @Test fun timelineKeepsTextAndMediaOnReposts() {
        val json = JSONObject("""{
            "id_str":"10000000000000000001",
            "modules":{"module_author":{"name":"甲","face":"//example.org/avatar","pub_ts":123},
                "module_stat":{"comment":{"count":10},"like":{"count":0}},
                "module_dynamic":{"desc":{"text":"我的看法"},"major":{"draw":{"items":[
                    {"src":"//example.org/a","width":800,"height":400},{"src":"https://example.org/b"}]}}}},
            "orig":{"id_str":"22","modules":{"module_author":{"name":"乙"},
                "module_dynamic":{"desc":{"text":"投稿配文"},"major":{"archive":{
                    "bvid":"BV123","title":"视频标题","duration_text":"03:10"}}}}}
        }""")
        val post = requireNotNull(dynamic(json)?.post)
        assertTrue(PostFilter.FORWARD.accepts(post))
        assertTrue(PostFilter.PICTURES.accepts(post))
        assertFalse(PostFilter.VIDEO.accepts(post))
        assertTrue(PostFilter.VIDEO.accepts(requireNotNull(post.original)))
        assertEquals("我的看法", post.text)
        assertEquals("https://example.org/avatar", post.avatar)
        assertEquals(2, post.pictures.size)
        assertEquals(2f, post.pictures.first().aspect, .01f)
        assertEquals(10L, post.comments)
        assertEquals(0L, post.likes)
        assertNull(post.shares)
        assertEquals("投稿配文", post.original?.text)
        assertEquals("乙", post.original?.author)
        assertEquals("BV123", post.original?.video?.bvid)
        assertEquals("03:10", post.original?.duration)
    }

    @Test fun opusKeepsPicturesAndArticleText() {
        val post = dynamic(JSONObject("""{"id_str":"12","modules":{"module_author":{"name":"UP"},
            "module_dynamic":{"major":{"opus":{"title":"图文","summary":{"text":"正文"},
            "pics":[{"url":"//example.org/a"},{"url":""}]}}}}}"""))?.post
        assertTrue(PostFilter.ARTICLE.accepts(requireNotNull(post)))
        assertEquals("正文", post.text)
        assertEquals("图文", post.article)
        assertEquals("https://example.org/a", post.pictures.single().url)
    }

    private fun collectionPost(ids: String) = JSONObject("""{
        "id_str":"123","type":"DYNAMIC_TYPE_UGC_SEASON",
        "basic":{"comment_id_str":"456","comment_type":17},
        "modules":{"module_author":{"mid":88,"name":"订阅合集","type":"AUTHOR_TYPE_UGC_SEASON"},
        "module_dynamic":{"major":{"type":"MAJOR_TYPE_UGC_SEASON","ugc_season":{
            "title":"更新视频","cover":"//image.example/video","duration_text":"03:21",$ids}}}}}""")

    @Test fun collectionUsesVideoAidAndKeepsCommentsSeparateFromCreator() {
        val entry = requireNotNull(dynamic(collectionPost(""""aid":"170001"""")))
        val post = requireNotNull(entry.post)
        val video = requireNotNull(entry.clip)
        assertEquals("BV17x411w7KC", video.bvid)
        assertEquals(170001L, video.aid)
        assertEquals("更新视频", video.title)
        assertEquals("https://image.example/video", video.cover)
        assertEquals("03:21", post.duration)
        assertEquals(0L, post.mid)
        assertEquals(0L, video.mid)
        assertEquals(456L, post.commentId)
        assertTrue(PostFilter.VIDEO.accepts(post))
        assertFalse(PostFilter.SERIES.accepts(post))
    }

    @Test fun forwardedCollectionUsesExplicitBvidAndNeverPlaysCollectionId() {
        val forward = JSONObject("""{"id_str":"789","modules":{"module_author":{},"module_dynamic":{}}}""")
        forward.put("orig", collectionPost(""""bvid":"BV17x411w7KC""""))
        assertEquals("BV17x411w7KC", dynamic(forward)?.post?.original?.video?.bvid)
        assertNull(requireNotNull(dynamic(collectionPost(""""id":88"""))).clip)
    }

    @Test fun onlyNormalAuthorsExposeProfileLinksOnTypedCards() {
        fun post(type: String) = requireNotNull(dynamic(JSONObject("""{
            "id_str":"345","type":"DYNAMIC_TYPE_PGC","modules":{
              "module_author":{"name":"更新","mid":88,"type":"$type"},
              "module_dynamic":{"major":{"pgc":{"epid":52,"title":"第七集"}}}}}"""))?.post)
        assertEquals(0L,post("AUTHOR_TYPE_PGC").mid)
        assertEquals(0L,post("AUTHOR_TYPE_UNKNOWN").mid)
        assertEquals(88L,post("AUTHOR_TYPE_NORMAL").mid)
        assertEquals(52L,post("AUTHOR_TYPE_PGC").video?.episode)
    }

    @Test fun seriesDynamicOpensEpisode() {
        val entry = dynamic(JSONObject("""{"id_str":"123","type":"DYNAMIC_TYPE_PGC",
          "modules":{"module_author":{"mid":88,"name":"更新"},
          "module_dynamic":{"major":{"pgc":{"epid":52,"title":"第七集"}}}}}"""))
        assertEquals(52L, entry?.clip?.episode)
        assertTrue(PostFilter.SERIES.accepts(requireNotNull(entry?.post)))
        assertEquals(88L, entry?.post?.mid)
    }
}
