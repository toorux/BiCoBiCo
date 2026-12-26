package ink.tooru.bicobico.player

import kotlin.math.cos
import kotlin.math.sin

/** All distances in dp. The chart looks down on the listener, facing the screen. */
internal class SpeakerPlot(width: Float) {
    data class Point(val x: Float, val y: Float)
    val cx = width/2
    val radius = (cx-63f).coerceIn(42f,88f)
    val cy = radius+75f
    val height = cy+radius+52f

    fun point(speaker: CinemaSpeaker, mix: Cinema): Point {
        val angle = Math.toRadians(speaker.angle(mix).toDouble())
        return Point(cx-radius*sin(angle).toFloat(),cy-radius*cos(angle).toFloat())
    }

    // Labels live outside the listening circle so even coincident sources stay selectable.
    fun label(speaker: CinemaSpeaker): Point {
        val side = when (speaker) {
            CinemaSpeaker.C, CinemaSpeaker.BC -> 0
            else -> if (speaker.azimuth > 0) -1 else 1
        }
        val lateral = speaker == CinemaSpeaker.SL || speaker == CinemaSpeaker.SR
        val x = if (lateral) radius+33f else maxOf(64f,radius*.96f)
        val y = when {
            lateral -> 0f
            side == 0 -> radius+29f
            else -> radius+21f
        }
        return Point(cx+side*x,cy+if (kotlin.math.abs(speaker.azimuth)>90f) y else -y)
    }
}
