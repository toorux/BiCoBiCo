package ink.tooru.bicobico.player

import java.nio.ByteBuffer
import kotlin.math.*

internal data class Cinema(
    val enabled: Boolean = true,
    val width: Float = .7f,
    val surround: Float = .4f,
    val dialogue: Float = .25f,
    val room: Float = .15f,
    val bass: Boolean = false,
    val compensate: Boolean = true
)

// Panel-local metres, +X right, +Y up, +Z towards the viewer.
internal data class CinemaPoint(val x: Float, val y: Float, val z: Float) {
    val length get() = hypot(hypot(x,z),y)
}

internal data class CinemaDirection(
    val yaw: Float = 0f, val elevation: Float = 0f, val radius: Float = 2f,
    val forwardOffset: Float = 0f, val leftOffset: Float = 0f, val upOffset: Float = 0f
) {
    companion object {
        fun screen(x: Float, y: Float, z: Float) = from(CinemaPoint(x,y,z))

        // The window is at local zero. Scale the whole speaker array so its front is there.
        fun from(listener: CinemaPoint, center: CinemaPoint = listener): CinemaDirection {
            val radius = center.length
            if (!radius.isFinite() || radius < .05f || !listener.length.isFinite()) return CinemaDirection()
            return CinemaDirection(atan2(center.x,center.z),atan2(-center.y,hypot(center.x,center.z)),
                radius,(listener.z-center.z)/radius,(listener.x-center.x)/radius,(center.y-listener.y)/radius)
        }
    }
}

/** Single-clock, first-order AmbiX (ACN/SN3D W,Y,Z,X). PICO performs the binaural decode. */
internal class CinemaEncoder(private val rate: Int, private val channels: Int) {
    private val delay = FloatArray(rate/10)
    private val early = rate*13/1000
    private val late = rate*23/1000
    private var reflection = 0f
    private var cursor = 0
    private var low = 0f
    private val lowPass = (1-exp(-2*PI*110/rate)).toFloat()
    private val release = (1-exp(-1.0/(rate*.12))).toFloat()
    private var limiter = 1f
    private val sample = FloatArray(8)
    // FL, FR, center, back L/R, side L/R, back center, ceiling reflection.
    private val matrix = FloatArray(9*3)
    private val target = FloatArray(matrix.size)
    private var previous: CinemaDirection? = null
    private var previousWidth = -1f
    private var reflectionTarget = 0f
    private val slew = (1-exp(-1.0/(rate*.02))).toFloat()

    private fun aim(d: CinemaDirection, width: Float) {
        if (previous == d && previousWidth == width) return
        val s = sin(d.yaw)
        val c = cos(d.yaw)
        val u = sin(d.elevation)
        val h = cos(d.elevation)
        // Unit directions from the listener to each speaker. Distance changes the
        // geometry, never the master gain. PICO applies the head rotation once.
        fun speaker(index: Int, front: Float, left: Float, up: Float = 0f) {
            val x = c*h*front-s*left-c*u*up+d.forwardOffset
            val y = s*h*front+c*left-s*u*up+d.leftOffset
            val z = u*front+h*up+d.upOffset
            val norm = sqrt(x*x+y*y+z*z).coerceAtLeast(.025f)
            target[index] = x/norm
            target[9+index] = y/norm
            target[18+index] = z/norm
        }
        val angle = width*.95f
        speaker(0,cos(angle),sin(angle))
        speaker(1,cos(angle),-sin(angle))
        speaker(2,1f,0f)
        val rear = if (channels == 8) .84f else .5f
        val side = sqrt(1f-rear*rear)
        speaker(3,-rear,side)
        speaker(4,-rear,-side)
        speaker(5,0f,1f)
        speaker(6,0f,-1f)
        speaker(7,-1f,0f)
        speaker(8,-.6f,0f,.8f)
        // A larger room has a longer reflected path. Keep direct sound sample synchronous.
        reflectionTarget = rate*(.025f + 2f*d.radius/343f).coerceIn(.026f,.085f)
        if (previous == null) {
            reflection = reflectionTarget
            target.copyInto(matrix)
        }
        previous = d
        previousWidth = width
    }

    private val speakers = FloatArray(9)
    private fun mix(offset: Int): Float {
        var result = 0f
        for (i in speakers.indices) {
            val j = offset+i
            matrix[j] += (target[j]-matrix[j])*slew
            result += speakers[i]*matrix[j]
        }
        return result
    }

    private fun tap(offset: Int): Float {
        val pos = cursor-offset
        return delay[if (pos < 0) pos+delay.size else pos]
    }

    fun encode(input: ByteBuffer, out: ByteBuffer, settings: Cinema, direction: CinemaDirection) {
        aim(direction,settings.width)
        val surround = settings.surround
        val centerGain = 1f + settings.dialogue*.5f
        val level = if (settings.compensate) .87f else .68f
        val multichannel = channels >= 5
        while (input.remaining() >= channels*2) {
            for (i in 0 until channels) sample[i] = input.short.toFloat()
            val left = sample[0]
            val right = if (channels == 1) left else sample[1]
            val mid = (left+right)*.5f
            val diff = (left-right)*.5f
            // Android interleaved order: FL FR FC LFE BL BR SL SR. 5.0 omits LFE.
            val center = when {
                multichannel || channels == 3 -> sample[2]*.8f
                channels == 4 -> 0f
                else -> mid*.6f
            }
            val mains = if (channels <= 2) mid-center else mid
            val lfe = if (channels >= 6) sample[3]*.36f else 0f
            val direct = center*centerGain
            val a = tap(early)
            val b = tap(late)
            reflection += ((reflectionTarget-reflection)*slew).coerceIn(-.01f,.01f)
            val index = reflection.toInt()
            val echo = tap(index)+(tap(index+1)-tap(index))*(reflection-index)
            delay[cursor] = diff + settings.room*(mid*.35f + echo*.45f)
            if (++cursor == delay.size) cursor = 0
            val rear = when (channels) {
                4 -> 2
                5 -> 3
                in 6..8 -> 4
                else -> -1
            }
            // Preserve discrete surrounds. Stereo uses only delayed difference for the surround pair.
            val backL = if (rear >= 0) sample[rear] else a
            val backR = if (rear >= 0) sample[rear+1] else -b
            val rearGain = if (rear >= 0) .38f + surround*.55f else surround*.55f
            val backSum = (backL+backR)*rearGain
            val sideL = if (channels == 8) sample[6]*rearGain else 0f
            val sideR = if (channels == 8) sample[7]*rearGain else 0f
            val backCenter = if (channels == 7) sample[6]*rearGain else 0f
            low += (mid+center-low)*lowPass
            val bass = lfe + if (settings.bass) low*.22f else 0f
            val reverb = settings.room*echo
            val w = mains+direct+backSum+sideL+sideR+backCenter+bass+reverb
            speakers[0] = (mains+diff)*.5f
            speakers[1] = (mains-diff)*.5f
            speakers[2] = direct
            speakers[3] = backL*rearGain
            speakers[4] = backR*rearGain
            speakers[5] = sideL
            speakers[6] = sideR
            speakers[7] = backCenter
            speakers[8] = reverb*.75f
            val forward = mix(0)
            val lateral = mix(9)
            val vertical = mix(18)+(a-b)*surround*.08f
            val omni = w
            val peak = max(max(abs(omni),abs(lateral)),max(abs(vertical),abs(forward)))
            limiter += (1f-limiter)*release
            if (peak*level*limiter > 30000f) limiter = 30000f/(peak*level)
            val gain = level*limiter
            out.putShort((omni*gain).roundToInt().toShort())
            out.putShort((lateral*gain).roundToInt().toShort())
            out.putShort((vertical*gain).roundToInt().toShort())
            out.putShort((forward*gain).roundToInt().toShort())
        }
    }
}
