package ink.tooru.bicobico.player

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf
import androidx.media3.common.C

internal fun trackPacking(mode: Int): Packing? = when (mode) {
    C.STEREO_MODE_MONO -> Packing.MONO
    C.STEREO_MODE_LEFT_RIGHT -> Packing.LR
    C.STEREO_MODE_TOP_BOTTOM -> Packing.TB
    else -> null
}

private fun angleTag(degrees: Int) =
    Regex("""(?:VR[ _-]*$degrees(?!\d)|(?<!\d)$degrees\s*(?:°|度|VR|分[屏频]))""")
private val halfTag = angleTag(180)
private val fullTag = angleTag(360)
private val monoTag = Regex("""(?<![A-Z0-9])(?:2D|MONO)(?![A-Z0-9])|单眼|单目""")
private val stereoTag = Regex("""(?<!\d)3D(?!\d)|立体|双目""")
private fun layoutTag(direction: String, abbreviations: String) = Regex(
    """(?<![A-Z0-9])(?:$abbreviations)(?![A-Z0-9])""" +
    """|(?<![\p{L}\p{N}])$direction(?![\p{L}\p{N}])""" +
    """|$direction\s*(?:3D|分[屏频]|眼|格式|半幅|全幅|立体)|(?:3D|立体|半幅|全幅)\s*$direction"""
)
private val lrTag = layoutTag("左右","H?SBS|LR|L/R|SIDE[ _-]*BY[ _-]*SIDE")
private val tbTag = layoutTag("上下","H?OU|TB|T/B|TOP[ _-]*BOTTOM|OVER[ _-]*UNDER")

internal data class LayoutHints(val projection: Projection?, val packing: Packing?, val stereo: Boolean) {
    // Bilibili uses is_360 for panoramas including some explicitly labelled VR180 clips.
    fun recommended(marked: Boolean) = projection ?: Projection.FULL.takeIf { marked }

    companion object {
        fun fromTitles(part: String, title: String): LayoutHints {
            // A part title can describe its own layout even in a mixed-format collection.
            val titles = listOf(part,title).distinct().map { it.uppercase() }
            val projection = titles.firstNotNullOfOrNull {
                val half = halfTag.containsMatchIn(it)
                val full = fullTag.containsMatchIn(it)
                when {
                    half == full -> null
                    half -> Projection.HALF
                    else -> Projection.FULL
                }
            }
            val packing = titles.firstNotNullOfOrNull {
                val lr = lrTag.containsMatchIn(it)
                val tb = tbTag.containsMatchIn(it)
                when {
                    lr && !tb -> Packing.LR
                    tb && !lr -> Packing.TB
                    monoTag.containsMatchIn(it) && !stereoTag.containsMatchIn(it) -> Packing.MONO
                    else -> null
                }
            }
            return LayoutHints(projection,packing,titles.any { stereoTag.containsMatchIn(it) })
        }
    }
}

internal data class LayoutSuggestion(val hints: LayoutHints, val aspect: Float?, val track: Packing? = null) {
    fun packingFor(projection: Projection): Packing {
        if (projection == Projection.FLAT) return Packing.MONO
        track?.let { return it }
        hints.packing?.let { return it }
        // A single eye spans 1:1 for VR180 and 2:1 for VR360. Allow for cropped encodes.
        val eyeAspect = if (projection == Projection.HALF) 1f else 2f
        val ratio = aspect?.div(eyeAspect)
        return when {
            ratio != null && ratio in 1.7f..2.3f -> Packing.LR
            ratio != null && ratio in .425f.. .575f -> Packing.TB
            hints.stereo && (hints.projection == null || hints.projection == projection) ->
                if (projection == Projection.HALF) Packing.LR else Packing.TB
            else -> Packing.MONO
        }
    }
}

// The caller supplies the current account's viewing preferences and the individual clip/part key.
// Store explicit corrections only. Inferred layouts can improve when a better track becomes available.
internal class VideoLayouts(private val prefs: SharedPreferences, private val clipKey: String) {
    private fun key(projection: Projection) = "videoLayout.$clipKey.${projection.name}"
    private val manual = mutableStateMapOf<Projection,Packing>()

    init {
        for (projection in Projection.entries) {
            val name = prefs.getString(key(projection),null) ?: continue
            VideoFormat(projection).layouts.find { it.name == name }?.let { manual[projection] = it }
        }
    }

    fun isManual(projection: Projection) = projection in manual

    fun resolve(projection: Projection, suggestion: LayoutSuggestion) =
        VideoFormat(projection,manual[projection] ?: suggestion.packingFor(projection))

    fun choose(projection: Projection, packing: Packing?) {
        if (packing == null) {
            if (manual.remove(projection) != null) prefs.edit().remove(key(projection)).apply()
        } else if (packing in VideoFormat(projection).layouts && manual[projection] != packing) {
            manual[projection] = packing
            prefs.edit().putString(key(projection),packing.name).apply()
        }
    }
}
