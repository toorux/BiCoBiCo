package ink.tooru.bicobico.data

import ink.tooru.bicobico.content.BulletArchive
import ink.tooru.bicobico.content.Viewport
import kotlinx.coroutines.*
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class MobileDanmakuTest {
    @Test fun requestUsesOneBasedSegmentsAndVarints() {
        assertArrayEquals(byteArrayOf(0,0,0,0,7,16,-84,2,24,1,32,5),mobileSegmentRequest(300,5))
        assertThrows(IllegalArgumentException::class.java) { mobileSegmentRequest(1,0) }
    }

    @Test fun plainCompressedAndEmptyReplies() {
        val msg = byteArrayOf(10,3,58,1,65)
        fun frame(flag: Int, data: ByteArray) = Buffer().writeByte(flag).writeInt(data.size).write(data)
        val compressed = Buffer()
        GzipSink(compressed).buffer().use { it.write(msg) }
        val expected = listOf(Bullet(0,"A"))
        assertEquals(expected,decodeMobileSegment(frame(0,msg),null))
        assertEquals(expected,decodeMobileSegment(frame(1,compressed.readByteArray()),"gzip"))
        assertTrue(decodeMobileSegment(frame(0,byteArrayOf()),null).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { decodeMobileSegment(frame(0,msg).writeByte(0),null) }
    }

    @Test fun boundedFallbackAndRefusal() = runBlocking {
        val waits = mutableListOf<Long>()
        val archive = BulletArchive(wait = { waits.add(it) })
        val calls = mutableListOf<Boolean>()
        archive.load(1) { web ->
            calls.add(web)
            if (!web) throw IOException()
            Segment(listOf(Bullet(0,"A")),web = true)
        }
        assertEquals(listOf(false,true),calls)
        assertEquals(listOf(350L),waits)
        archive.load(2) { assertTrue(it); Segment(emptyList(),web = true) }
        val refused = BulletArchive()
        runCatching { refused.load(1) { assertFalse(it); throw ServiceError("gRPC 8",8) } }
        refused.load(2) { error("restricted") }
        assertEquals("gRPC 8",refused.stopped)
    }

    @Test fun failedOrCancelledSegmentDoesNotBlockSeekingOrRetry() = runBlocking {
        val archive = BulletArchive()
        archive.current = 5
        runCatching { archive.load(5) { throw IOException() } }
        assertTrue(archive.failed)
        archive.retryMissing()
        archive.current = 7
        archive.load(7) { Segment(listOf(Bullet(2160000,"seven"))) }
        assertFalse(archive.failed)
        archive.load(7) { error("cached segment requested again") }
        val loading = launch(start = CoroutineStart.UNDISPATCHED) { archive.load(5) { awaitCancellation() } }
        loading.cancelAndJoin()
        assertFalse(archive.hasSegment(5))
        archive.load(5) { Segment(listOf(Bullet(1440000,"five"))) }
        assertEquals(listOf("five","seven"),archive.items.map { it.text })
        assertEquals(2,archive.loaded)
        archive.load(1) { Segment(emptyList()) }
        archive.load(1) { error("empty segment requested again") }
    }
}
