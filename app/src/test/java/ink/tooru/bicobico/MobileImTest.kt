package ink.tooru.bicobico.data

import org.junit.Assert.*
import org.junit.Test

class MobileImTest {
    @Test fun historyUsesTwentyAndExplicitZeroForOlderPages() {
        assertArrayEquals(byteArrayOf(8,42,16,1,40,20,58,1,49),historyRequest(42,null))
        assertArrayEquals(byteArrayOf(8,42,16,1,24,9,32,0,40,20,58,1,49),historyRequest(42,9))
        assertArrayEquals(byteArrayOf(18,0),sessionRequest(emptyMap()))
        assertArrayEquals(byteArrayOf(18,8,10,6,8,1,18,2,8,7),sessionRequest(mapOf(1 to ImOffset(7,null))))
    }

    @Test fun privateSessionsPreserveOffsetsAndIgnoreOtherSessionKinds() {
        val bytes = imBytes {
            message(1) {
                message(1) { number(1,3); message(2) { number(1,91); number(2,17) } }
                message(1) { message(2) { number(1,123) }; number(1,5) }
                number(2,1)
            }
            message(5) { message(1) { message(2) { number(1,999) } } }
            message(5) {
                message(1) { message(1) { number(1,42) } }
                message(2) {
                    text(1,"friend")
                    message(3) { message(3) { message(2) { message(5) {
                        message(2) { message(1) { message(3) { text(1,"https://i0.hdslb.com/a.png") } } }
                    } } } }
                }
                message(3) { number(2,4) }
                message(4) { text(1,"summary") }
                number(5,5000000)
                number(6,1)
                number(7,12)
                number(8,1)
            }
        }
        val page = sessionReply(bytes,null)
        val item = page.items.single()
        assertEquals(42L,item.conversation)
        assertEquals(4,item.unread)
        assertEquals("friend",item.author)
        assertEquals("https://i0.hdslb.com/a.png",item.avatar)
        assertEquals("summary",item.text)
        assertEquals(5L,item.time)
        assertEquals(12L,item.seq)
        assertTrue(item.pinned && item.muted)
        assertEquals(mapOf(3 to ImOffset(91,17),5 to ImOffset(123,null)),page.next?.offsets)
        assertNull(sessionReply(bytes,page.next).next)
        assertNull(sessionReply(byteArrayOf(),null).next)
    }

    @Test fun historyMapsTextEmojiRetractionAndCursor() {
        val bytes = imBytes {
            message(1) {
                number(1,42); number(5,1); text(6,"""{"content":"hello[ok]"}""")
                number(7,33); number(8,987); number(11,9007199254740993L)
            }
            message(1) { number(1,11); number(5,1); number(7,32); number(12,1) }
            message(1) { number(1,11); number(5,5); number(7,31) }
            number(2,1)
            message(5) { text(1,"[ok]"); text(2,"https://i0.hdslb.com/a.png") }
            number(90,1)
        }
        val page = historyReply(bytes,Message("peer",42,"","",0),Profile(11,"me","",0,"",0.0),34)
        assertEquals(31L,page.next)
        assertEquals(2,page.items.size)
        assertFalse(page.items.any { it.kind == 5 })
        assertTrue(page.items.first().withdrawn)
        val row = page.items.last()
        assertEquals("hello[ok]",row.text)
        assertEquals("9007199254740993",row.key)
        assertEquals("https://i0.hdslb.com/a.png",row.emotes["[ok]"])
    }

    @Test fun sentReplyHandlesKeysAndEmptySuccess() {
        val data = sentMessageReply(imBytes { number(1,123); text(3,"ok"); number(6,8) })
        assertEquals("123",data.getString("msg_key"))
        assertEquals("ok",data.getString("msg_content"))
        assertEquals(8L,data.getLong("msg_seqno"))
        assertEquals(0,sentMessageReply(byteArrayOf()).length())
    }

    @Test fun sendPayloadUsesTheReferenceMessageTypesAndFreshDeviceId() {
        val ids = mutableSetOf<String>()
        for ((action,type) in listOf(ChatAction.SEND to 1L,ChatAction.IMAGE to 2L,ChatAction.RECALL to 5L)) {
            val frame = Wire(sendRequest(11,42,action,"123",12345))
            assertEquals(10L,frame.number())
            val msg = frame.message()
            for (value in listOf(8L,11,16,1,24,42,40,type,50)) assertEquals(value,msg.number())
            assertEquals(if (type == 1L) """{"content":"123"}""" else "123",msg.message().text())
            for (value in listOf(64L,12345,96,0,128,1)) assertEquals(value,msg.number())
            assertEquals(msg.limit,msg.offset)
            assertEquals(42L,frame.number())
            val id = frame.message().text()
            assertEquals(4,java.util.UUID.fromString(id).version())
            assertTrue(ids.add(id))
        }
    }
}
