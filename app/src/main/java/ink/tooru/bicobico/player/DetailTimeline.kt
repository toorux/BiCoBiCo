package ink.tooru.bicobico.player

import kotlin.math.abs

/** Times are stream PTS in microseconds. Grow the lead gradually to avoid codec drops on entry. */
internal class DetailTimeline {
    private var previous = Long.MIN_VALUE
    private var lead = 0L

    fun advance(position: Long, fps: Float, started: Boolean): Long {
        val step = position - previous
        if (previous == Long.MIN_VALUE || step !in 0..250_000L) lead = 0
        else if (started) {
            val target = (4_000_000f / fps.coerceIn(1f,120f)).toLong().coerceAtMost(200_000)
            lead += (target-lead).coerceIn(-step/3,step/3)
        }
        previous = position
        return lead
    }

    fun reset() { previous = Long.MIN_VALUE; lead = 0 }
}

/** The codec may release several frames before SurfaceTexture latches the newest one. */
internal class DetailStamps {
    data class Stamp(val releaseNs: Long, val pts: Long, val epoch: Int)
    private val stamps = ArrayDeque<Stamp>()
    private var lastLatchedNs = Long.MIN_VALUE
    @Synchronized fun add(releaseNs: Long, pts: Long, epoch: Int) {
        if (stamps.size == 24) stamps.removeFirst()
        stamps.addLast(Stamp(releaseNs,pts,epoch))
    }

    @Synchronized fun take(timestampNs: Long): Stamp? {
        if (stamps.isEmpty()) return null
        // Codec variants use either the scheduled release time or the buffer PTS.
        val match = stamps.indexOfFirst { it.releaseNs == timestampNs || it.pts*1000 == timestampNs }
        // updateTexImage can latch several queued buffers at once. A redundant
        // callback must not consume a future stamp. Exact matches win after a seek.
        if (match < 0 && timestampNs > 0 && timestampNs == lastLatchedNs) return null
        lastLatchedNs = timestampNs
        if (match >= 0) repeat(match) { stamps.removeFirst() }
        else while (stamps.size > 1 && abs(stamps[1].releaseNs-timestampNs) <
            abs(stamps.first().releaseNs-timestampNs)) stamps.removeFirst()
        return stamps.removeFirst()
    }
}

// Four frames cover one missed estimate at the normal two-frame sampling interval.
internal fun detailMaxAgeUs(fps: Float) = (4_000_000f/fps).toLong().coerceIn(60_000L,160_000L)

/** A late estimate shouldn't switch stereo off for one frame. Extend usable
 * anchors briefly, with the same optical-flow and cut checks. */
internal class DetailDepthWindow {
    private var lastPts = Long.MIN_VALUE
    var gain = 0f
        private set

    fun reset() {
        lastPts = Long.MIN_VALUE
        gain = 0f
    }

    fun select(pts: Long, times: LongArray, maxAge: Long, paused: Boolean): DepthBracket? {
        val fade = minOf(maxAge,100_000L)
        val bracket = depthBracket(pts,times,maxAge) ?: depthBracket(pts,times,maxAge+fade)
        val elapsed = if (lastPts == Long.MIN_VALUE) 0L else (pts-lastPts).coerceAtLeast(0L)
        lastPts = pts
        if (bracket == null) {
            gain = 0f
            return null
        }
        val age = minOf(abs(pts-times[bracket.before]),abs(pts-times[bracket.after]))
        val target = depthBlend(maxAge+fade-age,fade)
        gain = if (paused) target else minOf(target,gain+elapsed.toFloat()/fade)
        return bracket
    }
}

internal data class DepthBracket(val before: Int, val after: Int, val mix: Float)

internal fun depthBracket(pts: Long, times: LongArray, maxAge: Long): DepthBracket? {
    var a = -1
    var b = -1
    for (i in times.indices) {
        val t = times[i]
        if (t == Long.MIN_VALUE || abs(t-pts) > maxAge) continue
        if (t == pts) return DepthBracket(i,i,0f)
        if (t < pts && (a < 0 || t > times[a])) a = i
        if (t > pts && (b < 0 || t < times[b])) b = i
    }
    if (a < 0 && b < 0) return null
    if (a < 0 || b < 0) return DepthBracket(maxOf(a,b),maxOf(a,b),0f)
    return DepthBracket(a,b,(pts-times[a]).toFloat()/(times[b]-times[a]))
}
