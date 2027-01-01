package ink.tooru.bicobico

import ink.tooru.bicobico.data.*
import ink.tooru.bicobico.player.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class AudioProcessingTest {
    private fun PcmGain.runBlock(samples: ShortArray, boost: Float, mode: AudioBalance): ShortArray {
        fun buffer() = ByteBuffer.allocate(samples.size*2).order(ByteOrder.nativeOrder())
        val input = buffer()
        input.asShortBuffer().put(samples)
        val out = buffer()
        process(input,out,boost,mode)
        assertEquals(0,input.remaining())
        out.flip()
        return ShortArray(samples.size) { out.short }
    }

    @Test fun originalIsBitExactAndBoostIsLinked() {
        val dsp = PcmGain(48000,2,null)
        val raw = shortArrayOf(-32768,32767,0,-1)
        assertArrayEquals(raw,dsp.runBlock(raw,1f,AudioBalance.OFF))
        val quiet = ShortArray(24000) { 1000 }
        assertEquals(2000,dsp.runBlock(quiet,2f,AudioBalance.OFF).last().toInt())
        val peak = dsp.runBlock(shortArrayOf(-32768,16384),2f,AudioBalance.OFF)
        assertEquals(-32766,peak[0].toInt())
        assertEquals(16383,peak[1].toInt())
        assertArrayEquals(raw,dsp.runBlock(raw,1f,AudioBalance.OFF))
    }

    @Test fun modesHandleSilencePeaksAndMissingMetadata() {
        for (mode in AudioBalance.entries) {
            val dsp = PcmGain(48000,2,null)
            val silence = ShortArray(48000)
            assertArrayEquals(silence,dsp.runBlock(silence,2f,mode))
            val loud = dsp.runBlock(ShortArray(24000) { 32000 },2f,mode)
            assertTrue(loud.all { it in 1..32766 })
        }
        val quiet = ShortArray(96000) { 1000 }
        for (mode in listOf(AudioBalance.DYNAMIC,AudioBalance.NORMALIZE))
            assertTrue(PcmGain(48000,2,null).runBlock(quiet,1f,mode).last() > 1200)
        val normalized = PcmGain(48000,2,-22f).runBlock(quiet,1f,AudioBalance.NORMALIZE)
        assertTrue(abs(normalized.last()-1995) <= 1)
    }

    @Test fun missingOrUnsupportedPreferencesShowOnlyPlayableChoices() {
        val track = AudioChoice(AudioQuality.HIGH,"https://aac",emptyList(),192000)
        val stream = Stream("video",80,listOf(80),0,audio = track.url,audioTracks = listOf(track),
            unsupportedAudio = setOf(AudioQuality.DOLBY))
        assertEquals(listOf(AudioQuality.AUTO,AudioQuality.HIGH),stream.audioOptions)
        assertEquals(AudioQuality.AUTO,stream.audioSelection(AudioQuality.DOLBY))
        assertEquals(AudioQuality.HIGH,stream.audioSelection(AudioQuality.HIGH))
        for (preference in AudioQuality.entries) {
            val selected = stream.selectAudio(preference)
            assertEquals("正在加载音轨 · 高品质 · 192 kbps",selected.audioStatus(false))
            assertEquals("当前音轨 · 高品质 · 192 kbps",selected.audioStatus(true))
        }
        assertEquals("当前音轨 · 合并音轨",stream.copy(audio = null).audioStatus(true))
        assertEquals(stream.selectAudio(AudioQuality.HIGH),stream.selectAudio(AudioQuality.AUTO))
    }

    @Test fun recognizeSeparateAndInlinePremiumTracksWithoutDuplicateOptions() {
        val data = JSONObject("""{"dash":{"video":[{"id":80,"baseUrl":"https://v"}],
          "audio":[{"id":30232,"baseUrl":"https://normal","bandwidth":162000},
                   {"id":30251,"baseUrl":"https://flac","bandwidth":900000},
                   {"codecs":"ec-3","baseUrl":"https://ec3","bandwidth":640000}],
          "flac":{"audio":[{"baseUrl":"https://flac"}]},
          "dolby":{"audio":{"baseUrl":"https://alt"}}}}""")
        val stream = dashChoices(data,80).first()
        assertEquals(listOf(AudioQuality.AUTO,AudioQuality.NORMAL,AudioQuality.HI_RES,AudioQuality.DOLBY),
            stream.audioOptions)
        assertEquals("https://normal",stream.selectAudio(AudioQuality.HIGH).audio)
        assertEquals("https://ec3",stream.selectAudio(AudioQuality.DOLBY).audio)
        assertEquals("https://flac",stream.selectAudio(AudioQuality.AUTO).audio)
        assertEquals(4,stream.audioTracks.size)
    }

    @Test fun selectAndFallbackKeepVideoAndMatchingBackup() {
        val data = JSONObject("""{"volume":{"measured_i":-23.4},"dash":{
          "video":[{"id":80,"baseUrl":"https://v"}],
          "audio":[{"id":30216,"baseUrl":"https://n","bandwidth":64000},
                   {"id":30280,"baseUrl":"https://h","bandwidth":192000}],
          "flac":{"audio":{"base_url":"https://f","backup_url":["https://b"]}},
          "dolby":{"audio":[{"baseUrl":"https://d"}]}}}""")
        val stream = dashChoices(data,80).first()
        assertEquals(-23.4f,stream.measuredI)
        assertEquals("https://n",stream.selectAudio(AudioQuality.NORMAL).audio)
        assertEquals("https://h",stream.selectAudio(AudioQuality.HIGH).audio)
        assertEquals("https://d",stream.selectAudio(AudioQuality.DOLBY).audio)
        val auto = stream.selectAudio(AudioQuality.AUTO)
        assertEquals("https://f",auto.audio)
        assertEquals(listOf("https://b"),auto.audioBackup)
        val fallback = auto.selectAudio(AudioQuality.HI_RES,true)
        assertEquals("https://h",fallback.audio)
        assertTrue(fallback.audioBackup.isEmpty())
        assertEquals(auto.url,fallback.url)
        val noFlac = stream.copy(audioTracks = stream.audioTracks.filterNot { it.quality == AudioQuality.HI_RES })
        assertEquals("https://h",noFlac.selectAudio(AudioQuality.AUTO).audio)
        assertEquals("https://h",noFlac.selectAudio(AudioQuality.DOLBY,true).audio)
        val onlyDolby = stream.copy(audioTracks = stream.audioTracks.filter { it.quality == AudioQuality.DOLBY })
        assertEquals("https://d",onlyDolby.selectAudio(AudioQuality.AUTO).audio)
        val limited = stream.copy(audioTracks = stream.audioTracks.take(2))
        assertEquals("https://h",limited.selectAudio(AudioQuality.DOLBY).audio)
    }
}
