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
    val compensate: Boolean = true,
    val rear: Float = .65f,
    val height: Float = .4f,
    val contrast: Boolean = true
) {
    // Keep stored slider positions, but give quiet surrounds enough headroom to be audible.
    val rearTrim get() = .5f + 2.5f*rear
    val bedGain get() = .48f + surround*.55f
    val centerGain get() = 1f + dialogue*.5f
    val frontAngle get() = width*30f/.7f

    fun defaultField() = Cinema(enabled = enabled)
}

// Panel-local metres, +X right, +Y up, +Z towards the viewer.
internal data class CinemaPoint(val x: Float, val y: Float, val z: Float) {
    val length get() = hypot(hypot(x,z),y)
}

internal data class CinemaDirection(
    val yaw: Float = 0f, val elevation: Float = 0f, val radius: Float = 2f,
    val forwardOffset: Float = 0f, val leftOffset: Float = 0f, val upOffset: Float = 0f,
    val gaze: CinemaPoint? = null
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

// The rear center is a phantom image. LFE goes directly to W.
internal enum class CinemaSpeaker(val label: String, val azimuth: Float, val high: Boolean = false) {
    FL("左前",30f), C("正前",0f), FR("右前",-30f),
    SR("右侧",-90f), BR("右后",-145f), BC("正后",180f), BL("左后",145f), SL("左侧",90f),
    TFL("左前上",45f,true), TFR("右前上",-45f,true),
    TBR("右后上",-135f,true), TBL("左后上",135f,true);

    fun angle(settings: Cinema) = when (this) {
        FL -> settings.frontAngle
        FR -> -settings.frontAngle
        else -> azimuth
    }

    fun gain(settings: Cinema) = when (this) {
        BL, BR, BC -> settings.bedGain*settings.rearTrim
        SL, SR -> settings.bedGain
        C -> settings.centerGain*.8f
        FL, FR -> 1f
        else -> settings.height
    }
}

/** Single-clock, first-order AmbiX (ACN/SN3D W,Y,Z,X). PICO performs the binaural decode. */
internal class CinemaEncoder(private val rate: Int, private val channels: Int) {
    private val size = rate/10 + 2
    private val difference = FloatArray(size)
    private val shared = FloatArray(size)
    private val stereoRoom = if (channels == 2) StereoRoom(rate) else null
    private val walls = FloatArray(size)
    private val leftRoom = FloatArray(size)
    private val rightRoom = FloatArray(size)
    private val early = rate*13/1000
    private val late = rate*23/1000
    private var reflection = 0f
    private var cursor = 0
    private val bassShelf = CinemaBass(rate)
    private val field = FloatArray(4)
    private var subGain = 1f
    private var bassEnabled = false
    private val release = (1-exp(-1.0/(rate*.12))).toFloat()
    private var limiter = 1f
    private val sample = FloatArray(8)
    private val count = CinemaSpeaker.entries.size
    private val speakers = FloatArray(count)
    private val contrast = CinemaContrast(rate,count)
    private var contrastEnabled = false
    private val matrix = FloatArray(count*3)
    private val target = FloatArray(matrix.size)
    private var previous: CinemaDirection? = null
    private var previousWidth = -1f
    private var reflectionTarget = 0f
    private val slew = (1-exp(-1.0/(rate*.02))).toFloat()
    private var common = 0f
    private var energy = 0f

    private fun aim(d: CinemaDirection, settings: Cinema) {
        val width = settings.width
        bassEnabled = settings.bass
        if (previous == d && previousWidth == width && contrastEnabled == settings.contrast) return
        contrastEnabled = settings.contrast
        val s = sin(d.yaw)
        val c = cos(d.yaw)
        val u = sin(d.elevation)
        val h = cos(d.elevation)
        for (speaker in CinemaSpeaker.entries) {
            val i = speaker.ordinal
            val angle = speaker.angle(settings) * (PI/180).toFloat()
            val up = if (speaker.high) .70710677f else 0f
            val horizontal = if (speaker.high) up else 1f
            val front = cos(angle)*horizontal
            val left = sin(angle)*horizontal
            val x = c*h*front-s*left-c*u*up+d.forwardOffset
            val y = s*h*front+c*left-s*u*up+d.leftOffset
            val z = u*front+h*up+d.upOffset
            val norm = sqrt(x*x+y*y+z*z).coerceAtLeast(.025f)
            target[i] = x/norm
            target[count+i] = y/norm
            target[2*count+i] = z/norm
            val facing = if (contrastEnabled) d.gaze?.let {
                // Panel coordinates are right/up/back. AmbiX axes are front/left/up.
                (-it.z*x-it.x*y+it.y*z)/norm
            } else null
            contrast.aim(i,facing,previous == null)
        }
        reflectionTarget = rate*(.025f + 2f*d.radius/343f).coerceIn(.026f,.085f)
        if (previous == null) {
            reflection = reflectionTarget
            target.copyInto(matrix)
        }
        previous = d
        previousWidth = width
    }

    private fun mix(offset: Int): Float {
        var result = 0f
        for (i in speakers.indices) {
            val j = offset+i
            matrix[j] += (target[j]-matrix[j])*slew
            result += speakers[i]*matrix[j]
        }
        return result
    }

    private fun write(out: ByteBuffer, level: Float, bass: Float) {
        var sum = 0f
        for (i in speakers.indices) {
            speakers[i] = contrast.process(i,speakers[i])
            sum += speakers[i]
        }
        val ceiling = 30000f/level
        // The discrete LFE goes to W only. When it coincides with a large
        // foreground peak, trim the sub first instead of ducking dialogue.
        subGain += (1f-subGain)*release
        if (bass != 0f && sum*bass >= 0f && abs(sum+subGain*bass) > ceiling) {
            subGain = min(subGain,max(0f,ceiling-abs(sum))/abs(bass))
        }
        field[0] = sum+bass*subGain
        field[1] = mix(count)
        field[2] = mix(2*count)
        field[3] = mix(0)
        bassShelf.process(field,bassEnabled,ceiling)
        val peak = max(max(abs(field[0]),abs(field[1])),max(abs(field[2]),abs(field[3])))
        limiter += (1f-limiter)*release
        if (peak*limiter > ceiling) limiter = ceiling/peak
        val gain = level*limiter
        for (i in 0..3) out.putShort((field[i]*gain).roundToInt().toShort())
    }

    // Route the same noise through the selected speaker's orientation and live trim.
    fun probe(out: ByteBuffer, settings: Cinema, direction: CinemaDirection,
              speaker: CinemaSpeaker, noise: FloatArray, start: Int, frames: Int, compare: Boolean = false) {
        aim(direction,settings)
        val gain = if (compare) 1f else speaker.gain(settings)
        val room = if (compare) 0f else settings.room
        for (i in start until start+frames) {
            speakers.fill(0f)
            val direct = noise[i]*gain
            val wall = echo(walls,1f)
            val side = echo(walls,.54f)
            walls[cursor] = direct*.35f + wall*room*.38f
            if (++cursor == size) cursor = 0
            speakers[CinemaSpeaker.BC.ordinal] = wall*room*.6f
            speakers[CinemaSpeaker.SL.ordinal] = side*room*.2f
            speakers[CinemaSpeaker.SR.ordinal] = echo(walls,.61f)*room*.2f
            speakers[speaker.ordinal] += direct
            write(out,1f,0f)
        }
    }

    private fun tap(line: FloatArray, offset: Int): Float {
        val pos = cursor-offset
        return line[if (pos < 0) pos+size else pos]
    }

    private fun echo(line: FloatArray, scale: Float): Float {
        val delay = reflection*scale
        val i = delay.toInt()
        val a = tap(line,i)
        return a+(tap(line,i+1)-a)*(delay-i)
    }

    fun encode(input: ByteBuffer, out: ByteBuffer, settings: Cinema, direction: CinemaDirection) {
        aim(direction,settings)
        val surround = settings.surround
        val centerGain = settings.centerGain
        // Match a centered stereo source (default direct W = 1.075) to unity.
        // Discrete layouts need more headroom for simultaneous channels.
        val level = when {
            !settings.compensate -> .68f
            channels <= 2 -> .93f
            else -> .87f
        }
        val rear = when (channels) {
            4 -> 2
            5 -> 3
            in 6..8 -> 4
            else -> -1
        }
        val bedGain = if (rear >= 0) settings.bedGain else surround*.82f
        val rearGain = bedGain * settings.rearTrim
        val height = settings.height
        val room = settings.room
        val diffusion = sqrt(room)
        while (input.remaining() >= channels*2) {
            for (i in 0 until channels) sample[i] = input.short.toFloat()
            val left = sample[0]
            val right = if (channels == 1) left else sample[1]
            val mid = (left+right)*.5f
            val diff = (left-right)*.5f
            val center = when {
                channels >= 5 || channels == 3 -> sample[2]*.8f
                channels == 4 -> 0f
                else -> mid*.6f
            }
            val mains = if (channels <= 2) mid-center else mid
            val lfe = if (channels >= 6) sample[3]*.68f else 0f

            // Preserve discrete beds. Stereo also gets decorrelated reflections
            // when L-R alone would leave the back of the room empty.
            val bl: Float
            val br: Float
            if (rear >= 0) {
                bl = sample[rear]
                br = sample[rear+1]
            } else if (stereoRoom != null) {
                shared[cursor] = stereoRoom.send(mid,diff)
                bl = tap(difference,early) + stereoRoom.left(echo(shared,.52f))*diffusion
                br = -tap(difference,late) + stereoRoom.right(echo(shared,.73f))*diffusion
            } else {
                bl = tap(difference,early)
                br = -tap(difference,late)
            }
            val sl = if (channels == 8) sample[6] else 0f
            val sr = if (channels == 8) sample[7] else 0f
            // Steer only positively correlated rear energy to the phantom center.
            // Subtract the same contribution from the pair so W does not gain a duplicate.
            val share = if (rear >= 0 && channels != 7) {
                common += (2f*bl*br-common)*slew
                energy += (bl*bl+br*br-energy)*slew
                (common/(energy+1f)).coerceIn(0f,1f)*.7f
            } else 0f
            val extracted = (bl+br)*.5f*share
            val bc = if (channels == 7) sample[6] else 2f*extracted
            reflection += ((reflectionTarget-reflection)*slew).coerceIn(-.01f,.01f)
            val rearWall = echo(walls,1f)
            val sideL = echo(leftRoom,.54f)
            val sideR = echo(rightRoom,.61f)
            val ceilingL = echo(leftRoom,.76f)
            val ceilingR = echo(rightRoom,.82f)
            val frontReflection = room*mid*.22f
            difference[cursor] = diff
            val wallSend = if (stereoRoom != null) .55f else .35f
            walls[cursor] = mid*wallSend + (bl+br+sl+sr)*bedGain*.14f + rearWall*room*.38f
            leftRoom[cursor] = (bl+sl)*bedGain + frontReflection
            rightRoom[cursor] = (br+sr)*bedGain + frontReflection
            if (++cursor == size) cursor = 0

            speakers[CinemaSpeaker.FL.ordinal] = (mains+diff)*.5f
            speakers[CinemaSpeaker.FR.ordinal] = (mains-diff)*.5f
            speakers[CinemaSpeaker.C.ordinal] = center*centerGain
            speakers[CinemaSpeaker.BL.ordinal] = (bl-extracted)*rearGain
            speakers[CinemaSpeaker.BR.ordinal] = (br-extracted)*rearGain
            speakers[CinemaSpeaker.BC.ordinal] = bc*rearGain + rearWall*room*.6f*settings.rearTrim
            // 7.1 already has discrete sides. Other layouts get a quieter lateral arrival.
            val spread = if (channels == 8) 0f else .32f
            speakers[CinemaSpeaker.SL.ordinal] = sl*bedGain + sideL*(spread+room*.2f)
            speakers[CinemaSpeaker.SR.ordinal] = sr*bedGain + sideR*(spread+room*.2f)
            speakers[CinemaSpeaker.TFL.ordinal] = ceilingL*height*.27f
            speakers[CinemaSpeaker.TFR.ordinal] = ceilingR*height*.27f
            speakers[CinemaSpeaker.TBL.ordinal] = echo(leftRoom,.94f)*height*.42f
            speakers[CinemaSpeaker.TBR.ordinal] = echo(rightRoom,.99f)*height*.42f
            write(out,level,lfe)
        }
    }
}
