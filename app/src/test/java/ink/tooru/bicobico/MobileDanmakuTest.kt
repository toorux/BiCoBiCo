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
import java.util.Base64
import java.util.Locale
import java.util.TimeZone

class MobileDanmakuTest {
    private data class ProtoField(val tag: Int, val number: Long?, val bytes: ByteArray?)

    private fun parseProto(bytes: ByteArray): List<ProtoField> {
        val result = mutableListOf<ProtoField>()
        var at = 0
        fun varint(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                require(at < bytes.size)
                val next = bytes[at++].toInt() and 255
                value = value or ((next and 127).toLong() shl shift)
                if (next < 128) return value
                shift += 7
                require(shift < 64)
            }
        }
        while (at < bytes.size) {
            val key = varint().toInt()
            val tag = key ushr 3
            when (key and 7) {
                0 -> result += ProtoField(tag,varint(),null)
                1 -> {
                    require(at + 8 <= bytes.size)
                    val value = bytes.copyOfRange(at,at + 8)
                    at += 8
                    result += ProtoField(tag,null,value)
                }
                2 -> {
                    val length = varint().toInt()
                    require(length >= 0 && at + length <= bytes.size)
                    val value = bytes.copyOfRange(at,at + length)
                    at += length
                    result += ProtoField(tag,null,value)
                }
                5 -> {
                    require(at + 4 <= bytes.size)
                    val value = bytes.copyOfRange(at,at + 4)
                    at += 4
                    result += ProtoField(tag,null,value)
                }
                else -> error("Invalid protobuf wire type")
            }
        }
        return result
    }

    private fun numbers(bytes: ByteArray) =
        parseProto(bytes).filter { it.number != null }.associate { it.tag to it.number!! }

    private fun texts(bytes: ByteArray) =
        parseProto(bytes).filter { it.bytes != null }.associate { it.tag to it.bytes!!.decodeToString() }

    private fun headerBytes(request: okhttp3.Request, name: String) =
        Base64.getDecoder().decode(request.header(name))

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

    @Test fun mobileRequestCarriesConsistentDeviceNetworkLocaleAndAuthorizationMetadata() {
        val info = DeviceInfo(23,"1.3.2","PICO","B3110","15") { 5 }
        val token = MobileToken(11,"fixture-key/android_hd","fixture-access","fixture-refresh",
            1700003600000L)
        val request = mobileRequest(
            300,5,info,"android_hd",token,"buvid-fixture","channel-fixture",42
        ).mobileWire()
        assertTrue(request.url.isHttps)
        assertEquals("app.bilibili.com",request.url.host)
        assertEquals("/bilibili.community.service.dm.v1.DM/DmSegMobile",request.url.encodedPath)
        assertEquals("identify_v1 fixture-access",request.header("authorization"))
        assertEquals("buvid-fixture",request.header("buvid"))
        assertNull(request.header("Cookie"))
        assertTrue(request.header("x-bili-trace-id")!!.matches(
            Regex("[0-9a-f]{32}:[0-9a-f]{16}:0:0")))
        assertTrue(request.header("User-Agent")!!.contains("BiliDroid/2.0.1"))
        assertTrue(request.header("User-Agent")!!.contains("osVer/15"))
        assertEquals("trailers",request.header("te"))
        assertEquals("gzip,identity",request.header("grpc-accept-encoding"))
        assertEquals("gzip,identity",request.header("gzip-accept-encoding"))
        assertEquals("8S",request.header("grpc-timeout"))
        assertEquals("",request.header("x-bili-gaia-vtoken"))
        assertEquals("",request.header("x-bili-aurora-zone"))
        assertEquals("",request.header("x-bili-exps-bin"))
        assertTrue(request.body!!.contentType().toString().startsWith("application/grpc",ignoreCase = true))

        val device = texts(headerBytes(request,"x-bili-device-bin"))
        val deviceNumbers = numbers(headerBytes(request,"x-bili-device-bin"))
        assertEquals(42L,deviceNumbers[1])
        assertEquals(2001100L,deviceNumbers[2])
        assertEquals("buvid-fixture",device[3])
        assertEquals("android_hd",device[4])
        assertEquals("android",device[5])
        assertEquals("android",device[6])
        assertEquals("channel-fixture",device[7])
        assertEquals("PICO",device[8])
        assertEquals("B3110",device[9])
        assertEquals("15",device[10])
        assertEquals("2.0.1",device[13])

        val metadata = texts(headerBytes(request,"x-bili-metadata-bin"))
        val metadataNumbers = numbers(headerBytes(request,"x-bili-metadata-bin"))
        assertEquals("fixture-access",metadata[1])
        assertEquals("android_hd",metadata[2])
        assertEquals("android",metadata[3])
        assertEquals(2001100L,metadataNumbers[4])
        assertEquals("channel-fixture",metadata[5])
        assertEquals("buvid-fixture",metadata[6])
        assertEquals("android",metadata[7])

        assertEquals(5L,numbers(headerBytes(request,"x-bili-network-bin"))[1])
        val fawkes = texts(headerBytes(request,"x-bili-fawkes-req-bin"))
        assertEquals("android_hd",fawkes[1])
        assertEquals("prod",fawkes[2])
        assertTrue(fawkes.getValue(3).isNotBlank())

        val locale = Locale.getDefault()
        val localeBytes = headerBytes(request,"x-bili-locale-bin")
        val localeOuter = parseProto(localeBytes)
        for (tag in listOf(1,2)) {
            val ids = texts(localeOuter.single { it.tag == tag }.bytes!!)
            assertEquals(locale.language,ids[1])
            if (locale.script.isNotBlank()) assertEquals(locale.script,ids[2])
            if (locale.country.isNotBlank()) assertEquals(locale.country,ids[3])
        }
        assertEquals(TimeZone.getDefault().id,texts(localeBytes)[4])

        val anonymous = mobileRequest(300,5,info).mobileWire()
        assertNull(anonymous.header("authorization"))
        val anonymousDevice = headerBytes(anonymous,"x-bili-device-bin")
        assertEquals(5L,numbers(anonymousDevice)[1])
        assertEquals(2001100L,numbers(anonymousDevice)[2])
        assertEquals("android_hd",texts(anonymousDevice)[4])
        assertEquals("master",texts(anonymousDevice)[7])
        assertEquals("2.0.1",texts(anonymousDevice)[13])
        assertFalse(texts(headerBytes(anonymous,"x-bili-metadata-bin")).containsKey(1))
        val guest = mobileRequest(
            300,5,info,"android_hd",null,"buvid-fixture","channel-fixture",42
        ).mobileWire()
        assertNull(guest.header("authorization"))
        assertFalse(texts(headerBytes(guest,"x-bili-metadata-bin")).containsKey(1))
        assertEquals("android_hd",texts(headerBytes(guest,"x-bili-device-bin"))[4])
        assertEquals("buvid-fixture",texts(headerBytes(guest,"x-bili-device-bin"))[3])
        assertEquals(5L,numbers(headerBytes(guest,"x-bili-network-bin"))[1])
        assertThrows(IllegalArgumentException::class.java) {
            mobileRequest(300,5,info,"other-client",token).mobileWire()
        }
    }
}
