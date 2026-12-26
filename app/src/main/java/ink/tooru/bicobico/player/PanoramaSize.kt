package ink.tooru.bicobico.player

import kotlin.math.sqrt

internal data class PanoramaSize(val width: Int, val height: Int) {
    // Cap exceptionally large inputs at the pixel budget of an 8192 x 4096 frame.
    // Keep the original packing (including top/bottom) and never upscale a smaller source.
    fun bounded(): PanoramaSize {
        require(width > 0 && height > 0)
        val scale = minOf(1.0,8192.0/maxOf(width,height),sqrt(8192.0*4096/width/height))
        if (scale == 1.0) return this
        fun scaled(n: Int) = (n*scale/2).toInt().coerceAtLeast(1)*2
        return PanoramaSize(scaled(width),scaled(height))
    }

    override fun toString() = "$width × $height"
}

// The perspective preview always uses side-by-side output for stereo video.
internal fun vrPreviewSize(format: VideoFormat, sourceHeight: Int): PanoramaSize {
    val eyes = if (format.split) 2 else 1
    val eyeHeight = sourceHeight / if (format.packing == Packing.TB) 2 else 1
    val h = eyeHeight.coerceIn(810,minOf(1920,4096/(eyes*2)))
    return PanoramaSize(eyes*2*h,h)
}
