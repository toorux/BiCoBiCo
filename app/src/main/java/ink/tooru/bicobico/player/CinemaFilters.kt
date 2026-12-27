package ink.tooru.bicobico.player

import kotlin.math.*

/** One shared set of coefficients, independent histories per channel. */
internal class Biquad(n: Int, b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
    private val b0 = (b0/a0).toFloat()
    private val b1 = (b1/a0).toFloat()
    private val b2 = (b2/a0).toFloat()
    private val a1 = (a1/a0).toFloat()
    private val a2 = (a2/a0).toFloat()
    private val z1 = FloatArray(n)
    private val z2 = FloatArray(n)

    fun filter(i: Int, x: Float): Float {
        val y = b0*x+z1[i]
        z1[i] = b1*x-a1*y+z2[i]
        z2[i] = b2*x-a2*y
        return y
    }

    companion object {
        fun band(n: Int, rate: Int, hz: Double, q: Double): Biquad {
            val w = 2*PI*min(hz/rate,.44)
            val a = sin(w)/(2*q)
            return Biquad(n,a,0.0,-a,1+a,-2*cos(w),1-a)
        }

        fun peak(n: Int, rate: Int, hz: Int, db: Double, q: Double): Biquad {
            val a = 10.0.pow(db/40)
            val w = 2*PI*hz/rate
            val alpha = sin(w)/(2*q)
            val c = -2*cos(w)
            return Biquad(n,1+alpha*a,c,1-alpha*a,1+alpha/a,c,1-alpha/a)
        }

        fun shelf(rate: Int, n: Int = 4, hz: Int = 205, db: Double = 7.0, high: Boolean = false): Biquad {
            val a = 10.0.pow(db/40)
            val w = 2*PI*hz/rate
            val c = cos(w)
            val k = sqrt(2*a)*sin(w)
            val p = a+1
            val m = a-1
            if (high) return Biquad(n,a*(p+m*c+k),-2*a*(m+p*c),a*(p+m*c-k),
                p-m*c+k,2*(m-p*c),p-m*c-k)
            return Biquad(n,a*(p-m*c+k),2*a*(m-p*c),a*(p-m*c-k),
                p+m*c+k,-2*(m+p*c),p+m*c-k)
        }
    }
}

internal class CinemaBass(rate: Int) {
    private val shelf = Biquad.shelf(rate)
    private val step = 1f/(rate*.025f)
    private var blend = 0f
    private var first = true

    private val release = (1-exp(-1.0/(rate*.09))).toFloat()
    private val extra = FloatArray(4)
    private var lift = 1f

    // Limit only the extra low shelf before the full-band safety limiter. Link
    // all four components so the low end keeps the same spatial orientation.
    fun process(field: FloatArray, enabled: Boolean, ceiling: Float) {
        val target = if (enabled) 1f else 0f
        blend = if (first) target else blend + (target-blend).coerceIn(-step,step)
        first = false
        lift += (1f-lift)*release
        for (i in 0..3) {
            val x = field[i]
            val delta = blend*(shelf.filter(i,x)-x)
            extra[i] = delta
            val next = x+lift*delta
            if (next > ceiling && delta > 0f) lift = max(0f,(ceiling-x)/delta)
            if (next < -ceiling && delta < 0f) lift = max(0f,(-ceiling-x)/delta)
        }
        for (i in 0..3) field[i] += lift*extra[i]
    }
}

/** Delayed, spectrally diffuse returns for the shared part of a stereo pair. */
internal class StereoRoom(rate: Int) {
    // Two short all-pass delays with different lengths and feedback signs.
    private class Diffuser(size: Int, val feedback: Float) {
        private val line = FloatArray(size)
        private var pos = 0
        fun process(input: Float): Float {
            val output = line[pos]-feedback*input
            line[pos] = input+feedback*output
            if (++pos == line.size) pos = 0
            return output
        }
    }

    private val left = Diffuser((rate*.0047f).toInt().coerceAtLeast(1),.61f)
    private val right = Diffuser((rate*.0073f).toInt().coerceAtLeast(1),-.57f)
    private val smooth = (1-exp(-1.0/(rate*.035))).toFloat()
    private val lowStep = (1-exp(-2*PI*145/rate)).toFloat()
    private val highStep = (1-exp(-2*PI*5400/rate)).toFloat()
    private var common = 0f
    private var power = 0f
    private var low = 0f
    private var high = 0f

    fun send(mid: Float, side: Float): Float {
        val m = mid*mid
        val s = side*side
        common += (m-s-common)*smooth
        power += (m+s-power)*smooth
        val correlation = (common/(power+1f)).coerceIn(0f,1f)
        // Keep deep bass in the direct bed and avoid a second clear dialogue image.
        low += (mid-low)*lowStep
        high += (mid-high)*highStep
        return (high-low)*(.20f+.50f*correlation)
    }

    fun left(input: Float) = left.process(input)
    fun right(input: Float) = right.process(input)
}

/**
 * Extra spectral contrast before the system binaural renderer. A look vector
 * changes only the colour of each source, never its AmbiX direction or delay.
 * No pose means an uncoloured signal. This is not a second HRTF convolution.
 */
internal class CinemaContrast(rate: Int, count: Int) {
    private val presence = Biquad.band(count,rate,4200.0,1.65)
    private val upper = Biquad.band(count,rate,8100.0,1.9)
    private val a = FloatArray(count)
    private val b = FloatArray(count)
    private val ta = FloatArray(count)
    private val tb = FloatArray(count)
    private val slew = (1-exp(-1.0/(rate*.014))).toFloat()
    private val supported = rate >= 22050

    fun aim(i: Int, facing: Float?, first: Boolean) {
        if (facing == null || !supported) {
            ta[i] = 0f
            tb[i] = 0f
        } else {
            val f = facing.coerceIn(-1f,1f)
            val rear = max(0f,-f)
            val side = 1f-f*f
            ta[i] = .035f*max(0f,f)-.12f*rear
            tb[i] = .10f*rear-.09f*side*side
        }
        if (first) {
            a[i] = ta[i]
            b[i] = tb[i]
        }
    }

    fun process(i: Int, x: Float): Float {
        a[i] += (ta[i]-a[i])*slew
        b[i] += (tb[i]-b[i])*slew
        return x+a[i]*presence.filter(i,x)+b[i]*upper.filter(i,x)
    }
}
