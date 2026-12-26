package ink.tooru.bicobico.player

import kotlin.math.*

/** One shared set of coefficients, independent histories per channel. */
private class Biquad(n: Int, b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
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

        fun shelf(rate: Int): Biquad {
            // +7 dB low shelf, S=1. All AmbiX components use the same phase response.
            val a = 10.0.pow(7.0/40)
            val w = 2*PI*165/rate
            val c = cos(w)
            val k = sqrt(2*a)*sin(w)
            val p = a+1
            val m = a-1
            return Biquad(4,a*(p-m*c+k),2*a*(m-p*c),a*(p-m*c-k),
                p+m*c+k,-2*(m+p*c),p+m*c-k)
        }
    }
}

internal class CinemaBass(rate: Int) {
    private val shelf = Biquad.shelf(rate)
    private val step = 1f/(rate*.025f)
    private var blend = 0f
    private var first = true

    fun advance(enabled: Boolean) {
        val target = if (enabled) 1f else 0f
        blend = if (first) target else blend + (target-blend).coerceIn(-step,step)
        first = false
    }

    fun process(i: Int, x: Float): Float = x + blend*(shelf.filter(i,x)-x)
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
            ta[i] = .12f*max(0f,f)-.72f*rear
            tb[i] = .48f*rear-.42f*side*side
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
