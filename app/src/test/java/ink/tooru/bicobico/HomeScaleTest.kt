package ink.tooru.bicobico.content

import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class HomeScaleTest {
    @Test fun navigationShrinksMoreGentlyThanCards() {
        assertEquals(.9f, HomeScale(1100.dp).navigationFactor, .0001f)
        assertEquals(.95f, HomeScale(1318.dp).navigationFactor, .0001f)
        assertEquals(1f, HomeScale(1536.dp).navigationFactor, 0f)
        assertEquals(1f, HomeScale(1920.dp).navigationFactor, 0f)
    }

    @Test fun scalesWithWidthUntilDefaultThenAllowsMoreColumns() {
        assertEquals(1100f / 1536f, HomeScale(1100.dp).factor, .0001f)
        assertEquals(1280f / 1536f, HomeScale(1280.dp).factor, .0001f)
        assertEquals(1f, HomeScale(1536.dp).factor, 0f)
        assertEquals(1f, HomeScale(1920.dp).factor, 0f)
        assertEquals(7, columns(1920, 1f, 230))
    }

    @Test fun compactWidthsKeepTheDefaultGridsAndReadableControls() {
        for (width in 1100..1536) {
            val scale = HomeScale(width.dp)
            assertTrue(scale.factor * scale.fontAdjustment >= .8499f)
            assertTrue(scale.control(38.dp).value * scale.factor >= 35.99f)
            for (density in listOf(1f, 1.333f, 1.5f, 2f)) {
                assertEquals(6, columns(width, density, 230))
                assertEquals(9, columns(width, density, 147))
                assertEquals(3, columns(width, density, 430, sidebar = 120))
            }
        }
    }

    // Adaptive grids round each padding, gap and minimum cell width to pixels.
    private fun columns(width: Int, density: Float, cell: Int, sidebar: Int = 0): Int {
        val factor = HomeScale(width.dp).factor
        fun px(dp: Int) = (dp * density * factor).roundToInt()
        val available = (width * density).roundToInt() - px(sidebar) - 2 * px(32)
        return (available + px(12)) / (px(cell) + px(12))
    }
}
