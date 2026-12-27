package ink.tooru.bicobico.player

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.VideoComponent
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import kotlin.math.*

internal const val PANORAMA_STAGE = "Panorama"

internal val VideoFormat.sourceDimension get() = when {
    packing == Packing.TB || packing == Packing.HALF_TB -> VideoDimensionMode.TOP_AND_DOWN
    split -> VideoDimensionMode.SIDE_BY_SIDE
    else -> VideoDimensionMode.MONO
}

internal interface PanoramaPlayer {
    val angle: ViewAngle
    val panorama: PanoramaBuffer?
    fun setPanorama(next: VideoFormat?)
}

// Full Space belongs to the player window. Changing quality replaces its decoder,
// and can leave the stage temporarily without a video while the new stream loads.
internal class PanoramaStage(initial: VideoFormat) {
    companion object {
        var owner by mutableStateOf<PanoramaStage?>(null)
            private set
    }

    var visible by mutableStateOf(false)
        private set
    var session by mutableStateOf<PanoramaPlayer?>(null)
        private set
    var format by mutableStateOf(initial)
        private set
    var enterRequested by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    private var closePlayer: (() -> Unit)? = null

    fun open(onClosePlayer: () -> Unit = {}): Boolean {
        if (!enterRequested) return false
        enterRequested = false
        if (owner != null || !format.vr) return false
        failed = false
        closePlayer = onClosePlayer
        owner = this
        return true
    }

    fun requestPlayerClose() { closePlayer?.invoke() }

    fun show() {
        if (owner === this) visible = true
    }

    fun bind(next: PanoramaPlayer?) {
        if (owner !== this || session === next) return
        session?.setPanorama(null)
        session = next
        next?.setPanorama(format)
    }

    fun select(next: VideoFormat, enter: Boolean = false) {
        if (owner === this && !next.vr) return
        // Only an explicit projection tap can request Full Space. Keep the
        // selected format on exit so the same tile can be used to enter again.
        enterRequested = enter && next.vr && owner !== this
        format = next
        session?.setPanorama(next)
    }

    fun fail(buffer: PanoramaBuffer) {
        if (session?.panorama === buffer) failed = true
    }

    fun clear() {
        enterRequested = false
        if (owner !== this) return
        bind(null)
        visible = false
        closePlayer = null
        owner = null
    }
}

@Composable
internal fun PanoramaScene() {
    val stage = PanoramaStage.owner ?: return
    BackHandler(onBack = stage::requestPlayerClose)
    DisposableEffect(stage) {
        stage.show()
        onDispose { stage.clear() }
    }
    val session = stage.session ?: return
    val buffer = session.panorama ?: return
    val format = stage.format
    key(buffer) {
        val resources = remember { SphereResources() }
        DisposableEffect(resources) { onDispose { resources.close() } }
        val view = session.angle
        LaunchedEffect(view.heading,view.elevation) { resources.orient(view) }
        LaunchedEffect(format) {
            if (session.panorama === buffer) try {
                resources.update(format)
            } catch (error: Exception) {
                Log.e("BiCoBiCo","Cannot update panorama",error)
                stage.fail(buffer)
            }
        }
        SpatialView(initial = { content, _ ->
            if (session.panorama === buffer) try {
                content.addEntity(resources.attach(buffer,stage.format,session.angle))
                Log.i("BiCoBiCo","Panorama stage ready ${stage.format}")
            } catch (error: Exception) {
                Log.e("BiCoBiCo","Cannot attach panorama",error)
                stage.fail(buffer)
            }
        })
    }
}

private class SphereResources {
    private var mesh: MeshResource? = null
    private var material: VideoMaterial? = null
    private var entity: Entity? = null
    private var transform: TransformComponent? = null
    private var current: VideoFormat? = null

    fun attach(buffer: PanoramaBuffer, format: VideoFormat, view: ViewAngle): Entity {
        val sphere = sphereMesh(format.projection).also { mesh = it }
        val mat = VideoMaterial(BlendingMode.OPAQUE,format.sourceDimension,MaterialCullingMode.NONE).also { material = it }
        mat.bindSurfaceRenderTexture(buffer.texture)
        return Entity().also {
            entity = it
            val pose = TransformComponent()
            it.components.set(pose)
            pose.setPosition(Vector3(0f,1.6f,0f))
            transform = pose
            orient(view)
            it.components.set(VideoComponent(sphere,mat))
            current = format
        }
    }

    fun update(format: VideoFormat) {
        val previous = current ?: return
        if (previous.projection != format.projection) {
            val video = requireNotNull(entity?.components?.get(VideoComponent::class.java))
            val next = sphereMesh(format.projection)
            try {
                video.setMesh(next)
            } catch (error: Exception) {
                next.close()
                throw error
            }
            mesh?.close()
            mesh = next
        }
        if (previous.sourceDimension != format.sourceDimension) material?.setDimensionMode(format.sourceDimension)
        current = format
    }

    fun orient(view: ViewAngle) {
        transform?.setQuaternion(view.panoramaRotation())
    }

    fun close() {
        current = null
        transform = null
        entity?.destroy()
        material?.close()
        mesh?.close()
    }
}

// Rotate the mesh around the viewer. The SDK's forward axis is -Z.
internal fun ViewAngle.panoramaRotation(): Quat {
    val rad = PI.toFloat()/180f
    val yaw = Quat(Vector3(0f,1f,0f),-heading*rad)
    val pitch = Quat(Vector3(1f,0f,0f),elevation*rad)
    return yaw*pitch
}

private fun sphereMesh(projection: Projection): MeshResource {
    val columns = 128
    val rows = 64
    val span = if (projection == Projection.HALF) PI else 2*PI
    val xyz = ArrayList<Vector3>()
    val uv = ArrayList<Vector2>()
    val indices = ArrayList<Int>()
    for (j in 0..rows) {
        val v = j.toFloat()/rows
        val latitude = (.5-v)*PI
        for (i in 0..columns) {
            val u = i.toFloat()/columns
            val longitude = (u-.5)*span
            val radius = 40.0
            val horizontal = radius*cos(latitude)
            xyz.add(Vector3((horizontal*sin(longitude)).toFloat(),(radius*sin(latitude)).toFloat(),
                (-horizontal*cos(longitude)).toFloat()))
            uv.add(Vector2(u,1f-v))
            if (i < columns && j < rows) {
                val a = j*(columns+1)+i
                val b = a+columns+1
                indices.addAll(listOf(a,b,a+1,a+1,b,b+1))
            }
        }
    }
    return MeshResource.createWithMeshModel(MeshModel(xyz,indices,uv0 = uv),name = "Panorama")
}
