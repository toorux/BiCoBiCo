package ink.tooru.bicobico.player

import android.os.Handler
import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider

/** PICO rotates the Ambisonic field for head motion. Only update the field relative to the panel here. */
internal class CinemaPlacement(
    private val panel: Entity,
    private val mode: AudioMode,
    private val processor: PlayerAudioProcessor,
    private val handler: Handler
) : Runnable {
    private var provider: HMDTrackingProvider? = null
    private var running = false

    fun start() {
        if (running) return
        running = true
        try {
            provider = HMDTrackingProvider()
            provider?.start()
            run()
        } catch (e: Throwable) {
            fallback(e)
        }
    }

    override fun run() {
        if (!running) return
        try {
            provider?.latestData?.hmdPose?.let { pose ->
                val head = pose.position
                // Convert world vectors using rotation only: scaling the window must not
                // shrink the room. The tracking origin is on the floor, not at ear level.
                val window = panel.convertPositionTo(Vector3.ZERO,null)
                val rotation = panel.convertRotationFrom(com.pico.spatial.core.math.Quat.identity(),null)
                fun local(point: Vector3): CinemaPoint {
                    val v = rotation.rotateVector(point-window)
                    return CinemaPoint(v.x,v.y,v.z)
                }
                val listener = local(head)
                val center = if (mode == AudioMode.OBJECT) local(Vector3(0f,head.y,0f)) else listener
                val view = rotation.rotateVector(pose.rotation.rotateVector(Vector3(0f,0f,-1f)))
                val gaze = CinemaPoint(view.x,view.y,view.z).takeIf { it.length in .99f..1.01f }
                processor.direction = CinemaDirection.from(listener,center).copy(gaze = gaze)
            }
            handler.postDelayed(this,40L)
        } catch (e: Throwable) {
            fallback(e)
        }
    }

    private fun fallback(e: Throwable) {
        if (e !is Exception && e !is LinkageError) throw e
        Log.w("BiCoBiCo","Cinema using panel orientation only",e)
        processor.direction = CinemaDirection()
        stop()
    }

    fun stop() {
        running = false
        handler.removeCallbacks(this)
        val old = provider
        provider = null
        try { old?.stop() } catch (e: RuntimeException) {
            Log.w("BiCoBiCo","Stopping cinema tracking",e)
        }
    }
}
