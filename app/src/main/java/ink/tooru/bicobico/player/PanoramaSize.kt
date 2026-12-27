package ink.tooru.bicobico.player

import kotlin.math.roundToInt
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

// The decoder supplies a full, flat picture for EACH eye. Budget the colour
// pass separately from inference, the motion guide and the gap history.
internal fun stereoOutputSize(width: Int, height: Int, fps: Float, aspect: Float): PanoramaSize {
    // B3110 at max disparity, leaving headroom for decode and composition.
    val longSide = when {
        fps > 40f -> 1920
        fps > 31f -> 2560
        fps in 1f..25f -> 3840
        else -> 3200
    }
    val known = width > 0 && height > 0
    val ratio = if (known) width.toDouble()/height
        else if (aspect.isFinite() && aspect > 0) aspect.toDouble().coerceIn(.3,3.0) else 16.0/9
    val pixels = longSide * (longSide * 9 / 16)
    // Use a temporary 1080p budget until Media3 supplies the first decoded size.
    val budget = if (known) pixels else 1920*1080
    val h = minOf(if (known) height.toDouble() else Double.MAX_VALUE,
        longSide / maxOf(1.0,ratio),sqrt(budget / ratio))
    fun dimension(n: Double) = n.roundToInt().coerceAtLeast(SIDE)
    return PanoramaSize(2*dimension(h*ratio),dimension(h))
}
