package ink.tooru.bicobico.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NoticeMarksTest {
    private fun notice(id: Int) = Message("作者",42,"","内容",id.toLong(),key = id.toString())

    @Test fun newRowsStayMarkedAcrossReadReceiptsTabChangesAndPaging() {
        val first = listOf(notice(5),notice(4))
        val marks = NoticeMarks().page(first,3,true)
        assertEquals(3,marks.count)
        val back = marks.open(notice(5).noticeKey).page(first,0,true)
        assertEquals(2,back.count)
        val next = back.page(listOf(notice(3),notice(2)),null,false)
        assertEquals(setOf("notice:4","notice:3"),next.keys)
        assertEquals(next.keys,next.page(first,2,true).keys)
        assertEquals(setOf("notice:6","notice:4","notice:3"),
            next.page(listOf(notice(6)) + first,1,true).keys)
    }

    @Test fun explicitStatusWinsOverPositionAndHandlesDuplicateIds() {
        val items = inboxItems(JSONObject("""{"items":[{"id":10,"is_read":1},
            {"id":9,"unread":true},{"id":9,"unread":true},{"id":8,"is_read":false}]}"""),Inbox.REPLY)
        val marks = NoticeMarks().page(items,1,false)
        assertEquals(setOf("notice:9","notice:8"),marks.keys)
        assertEquals(1,marks.page(listOf(notice(9).copy(noticeUnread=false)),0,true).count)
    }

    @Test fun systemNoticesUseCursorAndMissingIdsHaveDistinctFallbacks() {
        val rows = inboxItems(JSONObject("""{"system_notify_list":[{"cursor":123,"title":"消息"}]}"""),Inbox.SYSTEM)
        assertEquals("notice:123",rows.single().noticeKey)
        val fallback = listOf(notice(2),notice(1)).map { it.copy(key = "") }
        assertEquals(2,NoticeMarks().page(fallback,5,false).count)
        assertTrue(NoticeMarks().page(fallback,0,false).keys.isEmpty())
    }
}
