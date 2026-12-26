package ink.tooru.bicobico.content

import ink.tooru.bicobico.R
import ink.tooru.bicobico.data.Stream
import ink.tooru.bicobico.data.qualityLabel
import org.junit.Assert.assertEquals
import org.junit.Test

class QualityLabelTest {
    private fun stream(quality: Int, width: Int = 0, height: Int = 0, labels: Map<Int,String> = emptyMap()) =
        Stream("https://cdn/video",quality,listOf(quality),0,width = width,height = height,labels = labels)

    @Test fun toolbarQualityLabelMatchesExpectedShortNames() {
        assertEquals("画质",qualityButtonLabel(null,live = false))
        assertEquals("4K 杜比",qualityButtonLabel(stream(126,3840,2160),live = false))
        assertEquals("1080P 杜比",qualityButtonLabel(stream(126,1920,1080),live = false))
        assertEquals("杜比",qualityButtonLabel(stream(126),live = false))
        assertEquals("4K HDR",qualityButtonLabel(stream(125,3840,2160),live = false))
        assertEquals("1080P HDR",qualityButtonLabel(stream(125,1920,1080),live = false))
        assertEquals("HDR",qualityButtonLabel(stream(125),live = false))
        assertEquals("HDR Vivid",qualityButtonLabel(stream(129,3840,2160),live = false))
        assertEquals("8K",qualityButtonLabel(stream(127),live = false))
        assertEquals("4K",qualityButtonLabel(stream(120),live = false))
        assertEquals("1080P60",qualityButtonLabel(stream(116),live = false))
        assertEquals("1080P+",qualityButtonLabel(stream(112),live = false))
        assertEquals("智能修复",qualityButtonLabel(stream(100),live = false))
        assertEquals("720P60",qualityButtonLabel(stream(74),live = false))
        assertEquals("真彩",qualityButtonLabel(stream(999,labels = mapOf(999 to "真彩")),live = false))
        assertEquals("原画",qualityButtonLabel(stream(10000,labels = mapOf(10000 to "原画")),live = true))
    }

    @Test fun fullQualityLabelsIncludeHdrVividAndSuperResolution() {
        assertEquals("HDR Vivid",qualityLabel(129))
        assertEquals("杜比视界",qualityLabel(126))
        assertEquals("HDR",qualityLabel(125))
        assertEquals("智能修复",qualityLabel(100))
    }

    @Test fun qualityIconMatchesFormatFamily() {
        assertEquals(R.drawable.ic_quality_8k,qualityIcon(stream(127)))
        assertEquals(R.drawable.ic_quality_dv,qualityIcon(stream(126)))
        assertEquals(R.drawable.ic_quality_hdr,qualityIcon(stream(125)))
        assertEquals(R.drawable.ic_quality_hdr,qualityIcon(stream(129)))
        assertEquals(R.drawable.ic_quality_4k,qualityIcon(stream(120)))
        assertEquals(R.drawable.ic_quality_60p,qualityIcon(stream(116)))
        assertEquals(R.drawable.ic_quality_fhd_plus,qualityIcon(stream(112)))
        assertEquals(R.drawable.ic_quality_ai,qualityIcon(stream(100)))
        assertEquals(R.drawable.ic_quality_fhd,qualityIcon(stream(80)))
        assertEquals(R.drawable.ic_quality_720,qualityIcon(stream(74)))
        assertEquals(R.drawable.ic_quality_720,qualityIcon(stream(64)))
        assertEquals(R.drawable.ic_quality_480,qualityIcon(stream(32)))
        assertEquals(R.drawable.ic_quality_360,qualityIcon(stream(16)))
        assertEquals(R.drawable.ic_quality_240,qualityIcon(stream(6)))
        assertEquals(R.drawable.ic_quality_hd,qualityIcon(null))
    }
}
