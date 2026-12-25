package ink.tooru.bicobico.content

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockPositionTest {
    private fun position(x: Int,y: Int,height: Int) = ClockPosition(8).calculatePosition(
        IntRect(x,y,x + 124,y + 40),IntSize(1100,640),LayoutDirection.Ltr,IntSize(544,height))

    @Test fun rightEdgeStaysAlignedAsPickerChangesHeight() {
        assertEquals(IntOffset(530,198),position(950,150,300))
        assertEquals(IntOffset(530,198),position(950,150,400))
    }

    @Test fun opensAboveNearBottomAndClampsToWindow() {
        assertEquals(IntOffset(8,152),position(20,560,400))
        assertEquals(IntOffset(548,232),position(975,300,400))
    }
}
