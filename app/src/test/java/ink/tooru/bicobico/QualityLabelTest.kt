package ink.tooru.bicobico.content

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
}
