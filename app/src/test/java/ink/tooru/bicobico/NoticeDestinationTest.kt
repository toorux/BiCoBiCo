package ink.tooru.bicobico.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NoticeDestinationTest {
    @Test fun videoReplyTargetsNestedComment() {
        val item = JSONObject("""{"native_uri":"bilibili://video/170001/?comment_root_id=88&comment_secondary_id=99&cid=42","source_id":44}""")
        val dest = requireNotNull(noticeDestination(item,Inbox.REPLY))
        assertEquals(NoticeThread(1,170001,88,99),dest.thread)
        assertEquals(dest.thread,dest.clip?.noticeThread)
        assertEquals("BV17x411w7KC",dest.clip?.bvid)
        assertEquals(42L,dest.clip?.cid)
        assertTrue(requireNotNull(dest.clip).explicitPart)
    }

    @Test fun foldedMentionSeparatesCommentSubjectAndDynamic() {
        val item = JSONObject("""{"native_uri":"bilibili://comment/msg_fold/11/101/201/301/?anchor=401&enterUri=bilibili%3A%2F%2Ffollowing%2Fdetail%2F1073543151725051921"}""")
        val dest = requireNotNull(noticeDestination(item,Inbox.AT))
        assertEquals(NoticeThread(11,101,201,401),dest.thread)
        assertEquals(1073543151725051921L,dest.dynamicId)
    }

    @Test fun aggregatedLikesOpenContentOrComment() {
        val rows = inboxItems(JSONObject("""{"latest":{"items":[{"item":{"native_uri":"bilibili://video/170001"}}]},
            "total":{"items":[{"item":{"native_uri":"bilibili://comment/detail/1/170001/42?anchor=50"}}]}}"""),Inbox.LIKE)
        assertNull(rows.first().destination?.thread)
        assertEquals(170001L,rows.first().destination?.clip?.aid)
        assertEquals(NoticeThread(1,170001,42,50),rows.last().destination?.thread)
        assertEquals(170001L,rows.last().destination?.clip?.aid)
    }

    @Test fun webAndStructuredFallbacks() {
        val web = JSONObject("""{"uri":"https://www.bilibili.com/video/BV17x411w7KC?p=3#reply88","root_id":42}""")
        assertEquals(NoticeThread(1,170001,42,88),noticeDestination(web,Inbox.AT)?.thread)
        assertEquals(3,noticeDestination(web,Inbox.AT)?.clip?.linkedPage)
        assertTrue(requireNotNull(noticeDestination(web,Inbox.AT)?.clip).explicitPart)
        val reply = JSONObject("""{"subject_id":1073543151725051921,"business_id":17,"root_id":0,"source_id":234}""")
        assertEquals(NoticeThread(17,1073543151725051921,234,234),noticeDestination(reply,Inbox.REPLY)?.thread)
        val post = JSONObject("""{"native_uri":"bilibili://opus/detail/1234"}""")
        assertEquals(1234L,noticeDestination(post,Inbox.AT)?.dynamicId)
        assertNull(noticeDestination(post,Inbox.AT)?.thread)
    }

    @Test fun unrelatedTextAndUnknownLinksStayInMessageDetails() {
        val item = JSONObject("""{"uri":"https://www.bilibili.com.invalid/video/av170001","title":"BV17x411w7KC","id":55}""")
        assertNull(noticeDestination(item,Inbox.AT))
        item.put("native_uri","bilibili://video/170001")
        assertNull(noticeDestination(item,Inbox.PRIVATE))
        assertNull(noticeDestination(item,Inbox.SYSTEM))
    }

    @Test fun threadMustMatchRequestedParent() {
        val data = JSONObject("""{"root":{"rpid":123,"content":{"message":"parent"}},
            "replies":[{"rpid":456,"content":{"message":"child"}}]}""")
        assertEquals(123L,threadRoot(data,123)?.id)
        assertNull(threadRoot(data,789))
        assertEquals(listOf(456L),commentPage(data,1,true).items.map { it.id })
    }
}
