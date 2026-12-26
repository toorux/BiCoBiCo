package ink.tooru.bicobico.content

import android.util.Log
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LookAtComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.geometry.Rotation3D
import com.pico.spatial.ui.foundation.layout.depth
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.*

private const val RAD = (PI / 180).toFloat()

internal data class BarFacing(val pitch: Float, val yaw: Float) {
    fun toward(direction: Vector3): BarFacing {
        val x = direction.x
        val y = direction.y
        val z = direction.z
        if (z <= 0f) return this
        val up = atan2(y,hypot(x,z)) / RAD
        val right = atan2(x,z) / RAD
        // Hold still for small head movements, independent of where the user looks.
        if (abs(up - pitch) < 1f && abs(right - yaw) < 1f) return this
        return BarFacing(up,right)
    }

    fun rotation(): Rotation3D {
        // ECS has +Y up, whereas Augment has +Y down. Keep the controls level.
        val horizontal = Quat(Vector3(0f,1f,0f),yaw * RAD)
        val vertical = Quat(Vector3(1f,0f,0f),pitch * RAD)
        return Rotation3D.fromQuaternion(horizontal * vertical)
    }
}

// A meshless reference at the bar's center lets the runtime resolve the direction
// to the viewer in window space, including window moves, resizes and rotations.
@Composable
internal fun panoramaBarRotation(centerY: Dp, depth: Dp, frozen: Boolean): Rotation3D {
    val converter = LocalPhysicalLengthConverter.current
    val y = converter.dpToLength(-centerY - 1.dp,LengthUnit.Meters)
    val z = converter.dpToLength(depth,LengthUnit.Meters)
    var reference by remember { mutableStateOf<Entity?>(null) }
    var target by remember { mutableStateOf(BarFacing(DEFAULT_PLAYER_BAR_TILT.toFloat(),0f)) }
    val hold by rememberUpdatedState(frozen)
    DisposableEffect(Unit) { onDispose { reference?.destroy() } }
    Box(Modifier.fillMaxSize(),contentAlignment = Alignment.BottomCenter) {
        SpatialView(modifier = Modifier.size(2.dp).depth(2.dp),initial = { content, _ ->
            val point = Entity()
            try {
                point.components.set(TransformComponent().apply { position = Vector3(0f,y,z) })
                point.components.set(LookAtComponent().apply {
                    alignLocalUpToWorldUp = false
                    setViewerAsTarget()
                })
                content.addEntity(point)
                reference?.destroy()
                reference = point
            } catch (e: Exception) {
                point.destroy()
                Log.w("BiCoBiCo","Using default panorama bar tilt",e)
            }
        })
    }
    LaunchedEffect(reference,y,z) {
        val point = reference ?: return@LaunchedEffect
        try {
            val pose = point.components[TransformComponent::class.java] ?: return@LaunchedEffect
            pose.position = Vector3(0f,y,z)
            val forward = Vector3(0f,0f,1f)
            var tracked = false
            while (true) {
                delay(120)
                if (hold) continue
                val direction = pose.quaternion.rotateVector(forward)
                // Before the runtime resolves the viewer, the transform is still identity.
                if (!tracked && direction.x == 0f && direction.y == 0f) continue
                target = target.toward(direction)
                tracked = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("BiCoBiCo","Keeping last panorama bar orientation",e)
        }
    }
    val pitch by animateFloatAsState(target.pitch,tween(160),label = "全景底栏俯仰")
    val yaw by animateFloatAsState(target.yaw,tween(160),label = "全景底栏朝向")
    val rotation = remember(pitch,yaw) { BarFacing(pitch,yaw).rotation() }
    return if (frozen) remember { rotation } else rotation
}
