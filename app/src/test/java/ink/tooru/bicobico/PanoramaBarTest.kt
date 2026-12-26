package ink.tooru.bicobico

import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import ink.tooru.bicobico.content.BarFacing
import ink.tooru.bicobico.content.packingIcon
import ink.tooru.bicobico.player.Packing
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class PanoramaBarTest {
    @Test fun packingButtonShowsTheActiveEyeLayout() {
        assertEquals(R.drawable.ic_packing_mono,packingIcon(Packing.MONO))
        assertEquals(R.drawable.ic_packing_lr,packingIcon(Packing.LR))
        assertEquals(R.drawable.ic_packing_tb,packingIcon(Packing.TB))
        assertEquals(packingIcon(Packing.MONO),packingIcon(Packing.YOUTUBE))
        assertEquals(packingIcon(Packing.LR),packingIcon(Packing.YOUTUBE_LR))
        assertEquals(packingIcon(Packing.LR),packingIcon(Packing.HALF_LR))
        assertEquals(packingIcon(Packing.TB),packingIcon(Packing.HALF_TB))
    }

    @Test fun normalPointsAtViewerWithoutRollingOrMovingTheCenter() {
        for (x in listOf(-.8f,0f,.8f)) for (y in listOf(-.4f,0f,.6f,1.6f)) {
            val facing = BarFacing(20f,0f).toward(Vector3(x,y,1.2f))
            val rotation = facing.rotation()
            assertEquals(NormalizedPoint3D.Center,rotation.pivot)
            val q = rotation.toQuaternion()
            val normal = q.rotateVector(Vector3(0f,0f,1f))
            val length = sqrt(x*x + y*y + 1.2f*1.2f)
            assertEquals(x/length,normal.x,1e-4f)
            assertEquals(-y/length,normal.y,1e-4f)
            assertEquals(1.2f/length,normal.z,1e-4f)
            assertEquals(0f,q.rotateVector(Vector3(1f,0f,0f)).y,1e-4f)
        }
    }

    @Test fun smallMovementsAndDirectionsBehindThePanelDoNotMoveTheControls() {
        val initial = BarFacing(0f,0f)
        assertSame(initial,initial.toward(Vector3(.008f,-.012f,1f)))
        assertSame(initial,initial.toward(Vector3(0f,0f,0f)))
        assertSame(initial,initial.toward(Vector3(0f,1f,-1f)))
        assertSame(initial,initial.toward(Vector3(1f,1f,0f)))
        val lower = initial.toward(Vector3(0f,1f,1f))
        assertEquals(45f,lower.pitch,1e-4f)
        assertSame(lower,lower.toward(Vector3(0f,2f,2f)))
    }
}
