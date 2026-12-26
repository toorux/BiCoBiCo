package ink.tooru.bicobico.player

import android.view.Surface
import com.pico.spatial.core.ecs.resource.SurfaceRenderTexture

/** Full Space and the window share the decoder, with separate output surfaces. */
internal class PanoramaBuffer(val size: PanoramaSize) {
    val texture = SurfaceRenderTexture(size.width,size.height)
    val surface: Surface

    init {
        try {
            texture.toGlobal()
            surface = requireNotNull(texture.acquireSurface())
        } catch (e: Exception) {
            texture.close()
            throw e
        }
    }

    fun close() {
        surface.release()
        texture.close()
    }
}
