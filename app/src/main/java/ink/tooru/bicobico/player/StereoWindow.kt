package ink.tooru.bicobico.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.view.Display

// EGL_KHR_gl_colorspace, EGL_EXT_gl_colorspace_bt2020_pq/hlg and EGL_EXT_pixel_format_float.
internal const val EGL_COLORSPACE = 0x309D
private const val BT2020_PQ = 0x3340
private const val BT2020_HLG = 0x3540
private const val COMPONENT_TYPE = 0x3339
private const val COMPONENT_FLOAT = 0x333B

internal class StereoWindow(context: Context, private val display: EGLDisplay) {
    private val extensions = eglQueryString(display,EGL_EXTENSIONS).orEmpty().split(' ').toSet()
    @Suppress("DEPRECATION")
    private val types = context.getSystemService(DisplayManager::class.java)
        ?.getDisplay(Display.DEFAULT_DISPLAY)?.hdrCapabilities?.supportedHdrTypes ?: intArrayOf()

    fun colorSpace(transfer: Int, wide: Boolean): Int = when {
        !wide || "EGL_KHR_gl_colorspace" !in extensions -> 0
        transfer == 1 && Display.HdrCapabilities.HDR_TYPE_HDR10 in types &&
            "EGL_EXT_gl_colorspace_bt2020_pq" in extensions -> BT2020_PQ
        transfer == 2 && Display.HdrCapabilities.HDR_TYPE_HLG in types &&
            "EGL_EXT_gl_colorspace_bt2020_hlg" in extensions -> BT2020_HLG
        else -> 0
    }

    // RGB10_A2 only has four opacity levels. Use floating point for the
    // translucent HDR panel when available, and ordinary RGBA8 for SDR.
    fun floatConfig(): EGLConfig? {
        if ("EGL_EXT_pixel_format_float" !in extensions ||
            (colorSpace(1,true)==0 && colorSpace(2,true)==0)) return null
        val attributes = intArrayOf(EGL_RENDERABLE_TYPE,EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RED_SIZE,16,EGL_GREEN_SIZE,16,EGL_BLUE_SIZE,16,
            EGL_ALPHA_SIZE,16,COMPONENT_TYPE,COMPONENT_FLOAT,EGL_NONE)
        val configs = arrayOfNulls<EGLConfig>(1)
        return if (eglChooseConfig(display,attributes,0,configs,0,1,IntArray(1),0)) configs[0] else null
    }
}
