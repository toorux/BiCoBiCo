package ink.tooru.bicobico.data

import ink.tooru.bicobico.player.normalizeDepth
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class CommunityTest {
    @Test fun notificationCursorUsesBothFieldsAndRespectsEnd() {
        for (kind in listOf(Inbox.AT, Inbox.REPLY, Inbox.LIKE)) {
            val body = JSONObject("""{"cursor":{"id":12345678901,"time":987,"is_end":false},"items":[{"id":1}]}""")
            val data = if (kind == Inbox.LIKE) JSONObject().put("total",body)
                .put("latest",JSONObject("""{"items":[{"id":2}]}""")) else body
            val path = "/x/msgfeed/"+kind.path+"?platform=web&mobi_app=web&build=0&web_location=333.40164"
            assertEquals(path,notificationPath(kind,null))
            val page = notificationPage(data,kind,null)
            assertEquals(if (kind == Inbox.LIKE) listOf("2","1") else listOf("1"),page.items.map { it.key })
            assertEquals(InboxCursor(12345678901L,987),page.next)
            assertEquals(path+"&id=12345678901&"+kind.path+"_time=987",notificationPath(kind,page.next))
            assertNull(notificationPage(data,kind,page.next).next)
            body.getJSONObject("cursor").put("is_end",true)
            assertNull(notificationPage(data,kind,null).next)
        }
    }

    @Test fun latestLikesRemainVisibleWithoutTotal() {
        val data = JSONObject("""{"latest":{"items":[{"id":42}]}}""")
        val page = notificationPage(data,Inbox.LIKE,null)
        assertEquals("42",page.items.single().key)
        assertNull(page.next)
    }

    @Test fun dashShowsPlayableTracksAndSelectsHevcWithSeparateAudio() {
        val data = JSONObject("""{"accept_quality":[127,120,80,64,32],
          "dash":{"video":[{"id":120,"baseUrl":"https://cdn/4k","codecid":12},
             {"id":80,"base_url":"//cdn/hevc","codecid":12,"width":1920,"height":1080},
             {"id":80,"baseUrl":"https://cdn/avc","codecid":7,"width":1920,"height":1080},
             {"id":64,"baseUrl":"//cdn/720"}],
            "audio":[{"bandwidth":20,"base_url":"//cdn/low"},{"bandwidth":100,"baseUrl":"//cdn/audio"}]}}""")
        val result = dashStream(data,80)!!
        assertEquals(80,result.quality)
        assertEquals(listOf(120,80,64),result.options)
        assertEquals("https://cdn/hevc",result.url)
        assertEquals("https://cdn/audio",result.audio)
        assertEquals(1080,result.height)
        assertEquals(120,dashStream(data,127)?.quality)
        assertEquals(64,dashStream(data,32)?.quality)
        data.getJSONObject("dash").remove("audio")
        assertNull(dashStream(data,80))
    }

    @Test fun recommendationsDistinguishStartRefreshAndPagination() {
        assertEquals("4",recommendationFields(0)["fresh_type"])
        assertEquals("4",recommendationFields(1)["fresh_type"])
        assertEquals("4",recommendationFields(2)["fresh_type"])
    }

    @Test fun refreshPrependsDeduplicatedCardsAndPagingAppends() {
        val old = Clip("旧", "", "", bvid = "BV1")
        val updated = old.copy(title = "更新")
        val incoming = old.copy(bvid = "BV2")
        val rest = old.copy(bvid = "BV3")
        val previous = listOf(old,rest)
        val next = listOf(incoming,updated)
        assertEquals(listOf(incoming,updated,rest),mergePage(Channel.HOME,1,previous,next))
        assertEquals(listOf(old,rest,incoming),mergePage(Channel.HOME,2,previous,next))
        assertEquals(next,mergePage(Channel.SERIES,1,previous,next))
    }

    @Test fun sourcesOnlyUseReturnedMediaLinksInOrder() {
        val body = JSONObject("""{"durl":[{"url":"//host/a","backup_url":["https://host/a","file:///x","https://other/b"]}]}""")
        assertEquals(listOf("https://host/a","https://other/b"),streamCandidates(body))
    }

    @Test fun seriesIsUniquePerSeasonAndCanOpenWithoutAnEpisode() {
        val cards = seasonCards(JSONArray("""[
            {"season_id":3,"title":"作品甲","index_show":"更新至12话","badge":"会员","order":"9.5分"},
            {"season_id":3,"title":"作品甲","index_show":"更新至11话"},
            {"season_id":4,"title":"作品乙"},{"title":"无效"}]"""))
        assertEquals(listOf("ss:3","ss:4"),cards.map { it.key })
        assertEquals("会员",cards.first().badge)
        assertEquals("更新至12话", cards.first().author)
        assertEquals("9.5分",cards.first().tag)
    }

    @Test fun cardPreservesAuthorAndCountsAcrossLocalHistory() {
        val item = video(JSONObject("""{"bvid":"BVtest","title":"测试","owner":{"name":"UP","mid":8765432100},
          "stat":{"view":456,"danmaku":33}}"""))!!
        assertEquals(8765432100L,item.mid)
        assertEquals(33L,item.danmaku)
        assertEquals(item,readRecent(recentJson(listOf(item))).single())
        assertNull(readRecent("""[{"title":"旧条目","bvid":"BVabc"}]""").single().danmaku)
        val favorite = archive(JSONObject("""{"bvid":"BVabc","upper":{"mid":456},"cnt_info":{"play":123,"danmaku":2}}"""))!!.clip!!
        assertEquals(123L,favorite.views)
        assertEquals(456L,favorite.mid)
        assertEquals(2L,favorite.danmaku)
    }

    @Test fun nestedCommentKeepsRootSeparateFromReplyTarget() {
        val top = commentFields(4,"  评论  ",0,0)
        assertEquals("评论",top["message"])
        assertEquals(mapOf("type" to "1","oid" to "4","message" to "评论"),top)
        val nested = commentFields(4,"回复",5000000000,6000000000,17)
        assertEquals("5000000000",nested["root"])
        assertEquals("6000000000",nested["parent"])
        assertEquals("17",nested["type"])
        assertThrows(IllegalArgumentException::class.java) { commentFields(1," ",0,0) }
        assertThrows(IllegalArgumentException::class.java) { commentFields(1,"x",0,1) }
    }

    @Test fun forwardedPostKeepsOriginalDestinationAndCommentTarget() {
        val post = dynamic(JSONObject("""{"id_str":"1234","basic":{"comment_id_str":"9876543210","comment_type":17},
          "modules":{"module_author":{"mid":4},"module_dynamic":{}},
          "orig":{"id_str":"2222","modules":{"module_author":{"mid":6},"module_dynamic":{"desc":{"text":"原文"}}}}}"""))!!.post!!
        assertEquals("2222",post.original?.id)
        assertEquals(6L,post.original?.mid)
        assertEquals(9876543210L,post.commentId)
        assertEquals(17,post.commentType)
    }

    @Test fun inboxParsesReplyAndLikeGroups() {
        val reply = inboxItems(JSONObject("""{"items":[{"user":{"mid":9,"nickname":"甲"},
            "item":{"source_content":"内容","uri":"https://www.bilibili.com/video/BV1234567890"},"reply_time":10}]}"""),Inbox.REPLY).single()
        assertEquals("BV1234567890",reply.bvid)
        assertEquals(9L,reply.mid)
        assertEquals("内容",reply.text)
        val like = inboxItems(JSONObject("""{"total":{"items":[{"users":[{"nickname":"乙","mid":11}]}]}}"""),Inbox.LIKE)
        assertEquals("乙",like.single().author)
    }

    @Test fun protobufHandlesUnknownFieldsZeroTimeAndUnorderedItems() {
        val data = byteArrayOf(10,8,16,0x96.toByte(),1,24,1,58,1,65, 34,2,8,1, 10,3,58,1,66)
        assertEquals(listOf(Bullet(0,"B"),Bullet(150,"A")),decodeSegment(data))
        assertThrows(IllegalArgumentException::class.java) { decodeSegment(byteArrayOf(10,120,1)) }
        assertThrows(IllegalArgumentException::class.java) { decodeSegment(byteArrayOf(10,2,58,6)) }
    }

    @Test fun depthNormalizesInverseDistanceAndNoSignalIsFlat() {
        val map = ByteBuffer.allocate(3)
        val history = FloatArray(3)
        normalizeDepth(floatArrayOf(4f,6f,8f),history,false,map)
        assertArrayEquals(byteArrayOf(0,128.toByte(),255.toByte()),map.array())
        normalizeDepth(floatArrayOf(1f,1f,Float.NaN),history,false,map)
        assertTrue(map.array().all { (it.toInt() and 255) == 128 })
        normalizeDepth(floatArrayOf(0f,.6f,1f),history,true,map)
        assertEquals(.552f,history[1],.001f)
    }
}
