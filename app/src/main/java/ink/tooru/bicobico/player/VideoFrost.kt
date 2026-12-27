package ink.tooru.bicobico.player

import android.graphics.Bitmap
import android.os.Handler
import android.view.PixelCopy
import android.view.Surface
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

internal class VideoFrost(val colors: Bitmap, val viewport: VideoRect)

// The spatial compositor's glass does not always include the video texture.
// Take only coarse colors from the app's own output, never the whole window.
internal suspend fun sampleVideoColors(surface: Surface, dimension: VideoDimensionMode,
                                       handler: Handler): Bitmap? = withContext(Dispatchers.Default) {
    if (!surface.isValid) return@withContext null
    val width = if (dimension == VideoDimensionMode.SIDE_BY_SIDE) 128 else 64
    val height = if (dimension == VideoDimensionMode.TOP_AND_DOWN) 96 else 48
    val sample = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    val status = suspendCancellableCoroutine { result ->
        try {
            PixelCopy.request(surface,sample,{ result.resume(it) },handler)
        } catch (_: IllegalArgumentException) {
            // The output may have been replaced between isValid and request.
            result.resume(PixelCopy.ERROR_SOURCE_INVALID)
        }
    }
    if (status != PixelCopy.SUCCESS) return@withContext null
    // Average 4x4 samples per color, keeping only one eye of a packed output.
    val eye = Bitmap.createBitmap(sample,0,0,64,48)
    val half = Bitmap.createScaledBitmap(eye,32,24,true)
    Bitmap.createScaledBitmap(half,16,12,true)
}
