package ink.tooru.bicobico.data

import kotlinx.coroutines.*
import okhttp3.Request
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

internal fun Request.segmentPayload(): ByteArray {
    val frame = Buffer().also { body!!.writeTo(it) }
    if (header("grpc-encoding") == null) return frame.readByteArray()
    assertEquals("gzip",header("grpc-encoding"))
    assertEquals(1,frame.readByte().toInt())
    assertEquals(frame.readInt().toLong(),frame.size)
    val data = java.util.zip.GZIPInputStream(frame.inputStream()).use { it.readBytes() }
    return Buffer().writeByte(0).writeInt(data.size).write(data).readByteArray()
}

class MobileLeaseTest {
    private var now = 100000L
    private fun token(until: Long = now+1, mid: Long = 11, audience: String = "local/test") =
        MobileToken(mid,audience,"fixture-$until","fixture-next-$until",until)
    private fun client(renew: (suspend (MobileToken) -> MobileToken)? = null) =
        MobileClient("local","test","local",true,true,{ "b".repeat(32) },renew)

    @Test fun concurrentRefreshRotatesOnceAndIgnoresOldRejection() = runBlocking {
        val old = token()
        val rotated = token(now+300000)
        val writes = mutableListOf<MobileToken?>()
        var count = 0
        val lease = MobileLease(client { count++; delay(20); rotated },old,{ now }) { writes.add(it) }
        val results = List(16) { async(Dispatchers.Default) { lease.acquire() } }.awaitAll()
        assertTrue(results.all { it === rotated })
        assertEquals(1,count)
        assertEquals(listOf(rotated),writes)
        lease.reject(old)
        assertSame(rotated,lease.acquire())
        lease.reject(rotated)
        assertTrue(runCatching { lease.acquire() }.exceptionOrNull() is SignedOut)
        assertNull(writes.last())
    }

    @Test fun backoffExpiryAndNoInventedRenewal() = runBlocking {
        var count = 0
        val old = token()
        val lease = MobileLease(client { count++; throw IOException() },old,{ now }) { fail() }
        assertSame(old,lease.acquire())
        now++
        repeat(5) { assertTrue(runCatching { lease.acquire() }.isFailure) }
        assertEquals(1,count)
        now += 5000
        assertTrue(runCatching { lease.acquire() }.isFailure)
        assertEquals(2,count)
        var cleared = false
        val unsupported = MobileLease(client(),old,{ now }) { cleared = it == null }
        assertTrue(runCatching { unsupported.acquire() }.isFailure)
        assertTrue(cleared)
    }

    @Test fun renewalRefusalStopsRequestsEvenWithTimeRemaining() = runBlocking {
        var count = 0
        val lease = MobileLease(client { count++; throw ServiceError("fixture",429) },token(now+50000),{ now }) { fail() }
        repeat(2) {
            val failure = runCatching { lease.acquire() }.exceptionOrNull()
            assertEquals(429,(failure as ServiceError).status)
        }
        assertEquals(1,count)
    }

    @Test fun wrongIssuerOrUserCannotReplaceToken() = runBlocking {
        val old = token(now)
        assertThrows(IllegalArgumentException::class.java) {
            MobileLease(client(),token(audience = "other/test"),{ now }) { fail() }
        }
        listOf(token(now+70000,22),token(now+70000,audience = "other/test"),token(now-1)).forEach { bad ->
            val lease = MobileLease(client { bad },old,{ now }) { fail() }
            assertTrue(runCatching { lease.acquire() }.isFailure)
        }
    }

    @Test fun compressesOnlyMessagesLargerThan64Bytes() {
        val small = Buffer().writeByte(0).writeInt(64).write(ByteArray(64)).readByteArray()
        assertSame(small,grpcBody(small))
        val large = Buffer().writeByte(0).writeInt(65).write(ByteArray(65)).readByteArray()
        val frame = Buffer().write(grpcBody(large))
        assertEquals(1,frame.readByte().toInt())
        assertEquals(frame.readInt().toLong(),frame.size)
        assertArrayEquals(ByteArray(65),java.util.zip.GZIPInputStream(frame.inputStream()).use { it.readBytes() })
    }

    @Test fun queuedRequestRedactsDeviceMetadataAndAuthorization() {
        val info = DeviceInfo(23,"1.3.2","test","model","15") { 5 }
        val mobile = token()
        val guest = mobileRequest(300,5,info).mobileWire()
        val queued = mobileRequest(300,5,info,"test",mobile)
        val authorized = queued.mobileWire()
        for (request in listOf(guest,authorized)) {
            assertNull(request.header("Cookie"))
            assertEquals("app.bilibili.com",request.url.host)
            assertNull(request.url.query)
            assertArrayEquals(mobileSegmentRequest(300,5),request.segmentPayload())
            assertNotNull(request.header("x-bili-device-bin"))
            assertNotNull(request.header("x-bili-locale-bin"))
            assertArrayEquals(byteArrayOf(8,5),request.header("x-bili-network-bin")!!.decodeBase64()!!.toByteArray())
        }
        assertNull(guest.header("authorization"))
        assertFalse(guest.header("x-bili-metadata-bin")!!.decodeBase64()!!.utf8().contains(mobile.access))
        assertEquals("identify_v1 ${mobile.access}",authorized.header("authorization"))
        assertTrue(authorized.header("x-bili-metadata-bin")!!.decodeBase64()!!.utf8().contains(mobile.access))
        assertFalse(authorized.header("x-bili-metadata-bin")!!.decodeBase64()!!.utf8().contains(mobile.refresh))
        assertFalse(queued.toString().contains(mobile.access))
        assertNull(queued.header("x-bili-metadata-bin"))
        assertThrows(IllegalArgumentException::class.java) {
            queued.newBuilder().url("https://example.org/").build().mobileWire()
        }
        assertNull(legacyCookies("SESSDATA=test").header(authorized.url,now))
    }
}
