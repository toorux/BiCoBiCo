package ink.tooru.bicobico.content

internal fun timelineRatio(x: Float, down: Float, start: Float, width: Float, radius: Float): Float {
    val track = (width - radius*2).coerceAtLeast(1f)
    val thumb = radius + track*start
    // Keep the user's pinch offset within the thumb, avoiding a jump at drag start.
    return (if (kotlin.math.abs(down-thumb) <= radius) start+(x-down)/track
        else (x-radius)/track).coerceIn(0f,1f)
}

internal fun timelinePositionRatio(x: Float, width: Float, radius: Float): Float {
    val track = (width - radius * 2).coerceAtLeast(1f)
    return ((x - radius) / track).coerceIn(0f,1f)
}

internal fun timelineThumbCenter(ratio: Float, width: Float, radius: Float): Float {
    val track = (width - radius * 2).coerceAtLeast(1f)
    return radius + track * ratio.coerceIn(0f,1f)
}

internal fun isTimelineThumbHit(x: Float, ratio: Float, width: Float, radius: Float, hitRadius: Float): Boolean =
    kotlin.math.abs(x - timelineThumbCenter(ratio,width,radius)) <= hitRadius

internal fun timelineTooltipLeft(centerX: Float, tooltipWidth: Float, trackWidth: Float): Float {
    val maxLeft = (trackWidth - tooltipWidth).coerceAtLeast(0f)
    return (centerX - tooltipWidth / 2f).coerceIn(0f,maxLeft)
}
