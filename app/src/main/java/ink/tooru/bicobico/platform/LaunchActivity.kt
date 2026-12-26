package ink.tooru.bicobico.platform

import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity
import com.pico.spatial.ui.platform.stub.SpatialStubActivity

class LaunchActivity : SpatialLaunchActivity() {
    internal var onHomeTouch: (() -> Unit)? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!decorHiddenByPlayer && event.actionMasked == MotionEvent.ACTION_DOWN) onHomeTouch?.invoke()
        return super.dispatchTouchEvent(event)
    }

    // When container minimization is unavailable, hide only the decor. Calling
    // Activity.setVisible(false) makes Android reject a subsequent resume.
    internal var decorHiddenByPlayer = false
        set(value) {
            field = value
            val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            if (value) window.addFlags(flags) else window.clearFlags(flags)
            window.decorView.visibility = if (value) View.INVISIBLE else View.VISIBLE
        }

    override fun onResume() {
        super.onResume()
        android.util.Log.i("HomeTask", "Resumed task=$taskId decorHidden=$decorHiddenByPlayer")
        // Android can make the decor visible again after onResume returns.
        if (decorHiddenByPlayer) window.decorView.post {
            if (decorHiddenByPlayer && !isFinishing && !isDestroyed) {
                window.decorView.visibility = View.INVISIBLE
            }
        }
    }
}

class PlayerActivity : SpatialStubActivity() {
    internal var beforeFinish: (() -> Unit)? = null

    override fun finish() {
        beforeFinish?.invoke()
        super.finish()
    }

    override fun finishAndRemoveTask() {
        beforeFinish?.invoke()
        super.finishAndRemoveTask()
    }
}

class CreatorActivity : SpatialStubActivity()
class GalleryActivity : SpatialStubActivity()
