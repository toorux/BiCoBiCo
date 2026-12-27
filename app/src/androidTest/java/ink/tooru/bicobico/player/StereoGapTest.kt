package ink.tooru.bicobico.player

import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.GLES30.*
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Test

class StereoGapTest {
    private fun shader(name: String) = StereoRenderer::class.java.getDeclaredField(name).apply {
        isAccessible = true
    }.get(null) as String

    // Substitute only the decoder texture with deterministic pixels.
    private val stereo = shader("FRAGMENT").replace("samplerExternalOES","sampler2D")
        .replace("#extension GL_OES_EGL_image_external : require","")

    private fun render(height: Int, fragment: String, width: Int = 2048, run: (Int)->Unit) {
        val display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
        check(eglInitialize(display,null,0,null,0))
        val configs = arrayOfNulls<EGLConfig>(1)
        val attrs = intArrayOf(EGL_RENDERABLE_TYPE,android.opengl.EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE)
        check(eglChooseConfig(display,attrs,0,configs,0,1,IntArray(1),0))
        val ctx = eglCreateContext(display,configs[0],EGL_NO_CONTEXT,intArrayOf(EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE),0)
        val surface = eglCreatePbufferSurface(display,configs[0],intArrayOf(EGL_WIDTH,width,EGL_HEIGHT,height,EGL_NONE),0)
        try {
            check(eglMakeCurrent(display,surface,surface,ctx))
            val program = glCreateProgram()
            val status = IntArray(1)
            fun compile(type: Int, source: String) {
                val shader = glCreateShader(type)
                glShaderSource(shader,source)
                glCompileShader(shader)
                glGetShaderiv(shader,GL_COMPILE_STATUS,status,0)
                check(status[0] != 0) { glGetShaderInfoLog(shader) }
                glAttachShader(program,shader)
                glDeleteShader(shader)
            }

            compile(GL_VERTEX_SHADER,shader("VERTEX"))
            compile(GL_FRAGMENT_SHADER,fragment)
            glLinkProgram(program)
            glGetProgramiv(program,GL_LINK_STATUS,status,0)
            check(status[0] != 0) { glGetProgramInfoLog(program) }
            glUseProgram(program)
            glDisable(GL_DITHER)
            val position = glGetAttribLocation(program,"position")
            val quad = direct(32).asFloatBuffer().apply {
                put(floatArrayOf(-1f,-1f,1f,-1f,-1f,1f,1f,1f)); rewind()
            }
            glEnableVertexAttribArray(position)
            glVertexAttribPointer(position,2,GL_FLOAT,false,0,quad)
            fun loc(key: String) = glGetUniformLocation(program,key)
            glUniform1i(loc("video"),0)
            glUniform1i(loc("depthMap"),1)
            glUniform1i(loc("incoming"),2)
            glUniformMatrix4fv(loc("matrix"),1,false,FloatArray(16){if(it%5==0) 1f else 0f},0)
            glUniform2f(loc("eyeSize"),width*.5f,height.toFloat())
            glUniform2f(loc("visibleUV"),1f,1f)
            glUniform2f(loc("shape"),1f,0f)
            glUniform1f(loc("brightness"),1f)
            run(program)
            glDeleteProgram(program)
        } finally {
            eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)
            eglDestroySurface(display,surface)
            eglDestroyContext(display,ctx)
            eglTerminate(display)
        }
    }

    @Test fun aSinglePixelGratingSurvivesDirectAndDetailRenderingInBothEyes() {
        val width = stereoOutputSize(1920,1080,30f,16f/9f).width
        render(32,stereo,width) { program ->
            val ids = IntArray(2)
            glGenTextures(2,ids,0)
            val image = direct(1920*4)
            repeat(1920) { image.putInt(if (it%2==0) -1 else 0) }
            upload(0,ids[0],1920,1,image)
            upload(1,ids[1],1,1,direct(4).putInt(0))
            val fbo = IntArray(1)
            glGenFramebuffers(1,fbo,0)
            fun loc(name: String) = glGetUniformLocation(program,name)
            glUniform3f(loc("projection"),0f,1f,256f)
            glUniform1f(loc("strength"),.02f)
            fun checkEyes() {
                glViewport(0,0,width,32)
                glDrawArrays(GL_TRIANGLE_STRIP,0,4)
                val row = direct(width*4)
                glReadPixels(0,16,width,1,GL_RGBA,GL_UNSIGNED_BYTE,row)
                check(glGetError()==GL_NO_ERROR)
                repeat(3840) { x ->
                    val red = row[4*x].toInt() and 255
                    check(if (x%2==0) red>245 else red<10) { "Lost detail at x=$x, red=$red" }
                }
            }
            checkEyes()
            DetailFrames(width/2,32,shader("VERTEX"),glGetAttribLocation(program,"position"),program,fbo[0]).use {
                val frame = requireNotNull(it.capture(0,loc("preview")))
                glActiveTexture(GL_TEXTURE2)
                glBindTexture(GL_TEXTURE_2D,frame.color)
                glUniform1i(loc("replay"),1)
                checkEyes()
            }
        }
    }

    @Test fun hdrPresentationKeepsSourceCodesWhileTheModelSeesSdr() = render(64,stereo) { program ->
        fun loc(name: String) = glGetUniformLocation(program,name)
        val ids = IntArray(2)
        glGenTextures(2,ids,0)
        val fbo = IntArray(1)
        glGenFramebuffers(1,fbo,0)
        upload(1,ids[1],1,1,direct(4).putInt(0))
        val pixel = direct(4)
        fun read(x: Int = 512): Int {
            glViewport(0,0,2048,64)
            glDrawArrays(GL_TRIANGLE_STRIP,0,4)
            glReadPixels(x,32,1,1,GL_RGBA,GL_UNSIGNED_BYTE,pixel)
            check(glGetError()==GL_NO_ERROR)
            return pixel[0].toInt() and 255
        }
        for (mode in 1..2) {
            val code = if (mode==1) 148 else 191
            val image = direct(4)
            repeat(3) { image.put(code.toByte()) }
            upload(0,ids[0],1,1,image.put(-1))
            glUniform1i(loc("hdrTransfer"),mode)
            glUniform1i(loc("convert2020"),1)
            glUniform1i(loc("hdrOutput"),1)
            glUniform1i(loc("replay"),0)
            glUniform1f(loc("brightness"),1f)
            check(abs(read()-code)<=1 && abs(read(1536)-code)<=1)
            DetailFrames(1024,64,shader("VERTEX"),glGetAttribLocation(program,"position"),program,fbo[0],true).use {
                val frame = requireNotNull(it.capture(0,loc("preview")))
                glActiveTexture(GL_TEXTURE2)
                glBindTexture(GL_TEXTURE_2D,frame.color)
                glUniform1i(loc("replay"),1)
                check(abs(read()-code)<=1 && abs(read(1536)-code)<=1)
                glUniform1f(loc("brightness"),.5f)
                check(read() in 1 until code)
                glUniform1i(loc("preview"),1)
                check(read() in 197..203)
                glUniform1i(loc("preview"),0)
                glUniform1f(loc("brightness"),1f)
                glUniform1i(loc("hdrOutput"),0)
                check(read() in 197..203)
            }
        }
    }

    @Test fun narrowDarkOutlineIsNotCopiedOverTheGap() {
        render(16,stereo) { program ->
            fun loc(key: String) = glGetUniformLocation(program,key)
            val ids = IntArray(2)
            glGenTextures(2,ids,0)
            fun texture(unit: Int, width: Int, smooth: ((Int)->Int)? = null, sample: (Int)->Int) {
                val values=direct(width*4)
                repeat(width) { x ->
                    val c=sample(x).toByte()
                    values.put(smooth?.invoke(x)?.toByte() ?: c).put(if(unit==0) c else 0).put(c).put(if(unit==0) -1 else 0)
                }
                upload(unit,ids[unit],width,1,values)
            }
            texture(1,256) { if (it<128) 255 else 0 }
            val row=direct(2048*4)
            for (dark in listOf(false,true)) {
                texture(0,1024) { when {
                    it<512 -> 115
                    dark || it in 513..514 -> 0
                    else -> 222
                } }
                for (plane in listOf(.5f,.56f)) for (shift in listOf(0f,.004f,.02f,-.02f)) {
                    glUniform3f(loc("projection"),plane,1f,256f)
                    glUniform1f(loc("strength"),shift)
                    glDrawArrays(GL_TRIANGLE_STRIP,0,4)
                    glReadPixels(0,8,2048,1,GL_RGBA,GL_UNSIGNED_BYTE,row)
                    check(glGetError()==GL_NO_ERROR)
                    val start=if (shift>=0) 1024 else 0
                    fun red(x: Int) = row.get(4*(start+x)).toInt() and 255
                    val black=(470..550).count { red(it)<30 }
                    android.util.Log.i("GapTest","dark=$dark plane=$plane shift=$shift black=$black")
                    check((0..2047).all { row.get(4*it+3).toInt()==-1 })
                    if (!dark) check(black<=3) { "Stretched outline $black px at $shift" }
                    else check(red(540)==0)
                    if (shift==0f && !dark) check(black==2)
                }
            }
            // Compare both eyes at identical settings while the contour moves past
            // an older depth boundary. RG contains the stabilized slope, BA the sharp map.
            val reference=direct(2048*4)
            var comparisons=0
            var corrected=0
            var newBlack=0
            var worst=0
            for (width in listOf(256,448,896)) {
                fun z(i: Int, slope: Float) =
                    (255f*(.5f+(width*.5f-i-.5f)*slope).coerceIn(.04f,.96f)).toInt()
                texture(1,width,{ z(it,.05f*256/width) }) { z(it,.6f) }
                for (offset in -16..16 step 4) {
                    val edge=512+offset
                    texture(0,1024) { x -> when {
                        x in (edge-7)..edge || x in (edge+8)..(edge+18) -> 5
                        x<edge -> 124
                        else -> 222+(x%11)
                    } }
                    for (plane in listOf(.5f,.66f)) for (shift in listOf(.004f,.01f,.02f,-.02f)) {
                        glUniform1f(loc("strength"),shift)
                        fun draw(fill: Float, target: java.nio.ByteBuffer) {
                            glUniform3f(loc("projection"),plane,fill,width.toFloat())
                            glDrawArrays(GL_TRIANGLE_STRIP,0,4)
                            glReadPixels(0,8,2048,1,GL_RGBA,GL_UNSIGNED_BYTE,target)
                            check(glGetError()==GL_NO_ERROR)
                        }
                        draw(0f,reference)
                        draw(1f,row)
                        comparisons++
                        for (i in 0..2047) {
                            val before=reference.get(4*i).toInt() and 255
                            val after=row.get(4*i).toInt() and 255
                            if (before>81 && after<31) newBlack++
                            if (before!=after) corrected++
                            worst=maxOf(worst,kotlin.math.abs(before-after))
                            check(row.get(4*i+3)==reference.get(4*i+3))
                        }
                    }
                }
            }
            android.util.Log.i("GapTest","R3 pairs=$comparisons changed=$corrected newBlack=$newBlack worst=$worst")
            check(newBlack==0 && worst<=26 && corrected>0)
        }
    }

    private fun upload(unit: Int, id: Int, w: Int, h: Int, pixels: java.nio.ByteBuffer) {
        glActiveTexture(GL_TEXTURE0+unit)
        glBindTexture(GL_TEXTURE_2D,id)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
        pixels.flip()
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,pixels)
    }

    @Test fun aWideDisocclusionKeepsOneContinuousDiagonalInEitherEye() = render(128,stereo) { program ->
        val ids = IntArray(2)
        glGenTextures(2,ids,0)
        val image = direct(1024*128*4)
        for (y in 0 until 128) for (x in 0 until 1024) {
            val coverage = (x+1f-512f-(y+.5f-64f)*.35f).coerceIn(0f,1f)
            val c = (48+160*coverage).roundToInt().toByte()
            image.put(c).put(c).put(c).put(-1)
        }
        upload(0,ids[0],1024,128,image)
        val rows = direct(120*96*4)
        for (w in listOf(256,448,672,896)) {
            val h = w/8
            val depth = direct(w*h*4)
            for (y in 0 until h) for (x in 0 until w) {
                val z = if (x+.5f-w/2 < (h/2-y-.5f)*.35f) 255.toByte() else 0.toByte()
                depth.put(z).put(0).put(z).put(0)
            }
            upload(1,ids[1],w,h,depth)
            glUniform3f(glGetUniformLocation(program,"projection"),.5f,1f,w.toFloat())
            for (shift in listOf(.02f,-.02f)) {
                glUniform1f(glGetUniformLocation(program,"strength"),shift)
                glDrawArrays(GL_TRIANGLE_STRIP,0,4)
                glReadPixels(if (shift>0) 1474 else 450,16,120,96,GL_RGBA,GL_UNSIGNED_BYTE,rows)
                check(glGetError()==GL_NO_ERROR)
                // Integrate foreground coverage to measure subpixel edge position.
                val positions = List(96) { y ->
                    var sum = 0
                    for (x in 0 until 120) sum += 208-(rows[4*(y*120+x)].toInt() and 255)
                    sum/160f
                }
                val steps = positions.zipWithNext { a,b -> b-a }
                check(abs(steps.average()-.35)<.05 && steps.maxOf { abs(it) }<1.0f)
                check(steps.zipWithNext { a,b -> abs(a-b) }.average()<.28)
            }
        }
    }

    @Test fun onlyDisocclusionsRecoverHistoryAndEyeDisparityStaysFull() = render(64,stereo) { program ->
        val ids = IntArray(3)
        glGenTextures(3,ids,0)
        val fbo = IntArray(1)
        glGenFramebuffers(1,fbo,0)
        fun loc(name: String) = glGetUniformLocation(program,name)
        val mask = stereoProgram(shader("VERTEX"),OCCLUSION_MASK,glGetAttribLocation(program,"position"))
        upload(13,ids[2],256,1,direct(256*4).apply { position(capacity()) })
        glUniform1i(loc("occlusionMask"),13)
        glUniform3f(loc("projection"),.5f,2f,256f)
        BackgroundHistory(1024,64,shader("VERTEX"),program,fbo[0]).use { history ->
            // A bright stripe at x=504 disappears under a foreground moving from
            // x=480 to x=512. The right eye should see it at x=511 on the far plane.
            fun frame(time: Long, exposed: Boolean, shift: Float = .02f, pan: Int = 0,
                      wrongDepth: Boolean = false, cut: Boolean = false, replay: Boolean = false) {
                val edge = if (exposed) 480 else 512
                val color = direct(1024*4)
                repeat(1024) { x ->
                    val u = x-pan
                    val c = when {
                        cut && x !in 490..540 -> 0
                        x in 336..343 -> 240
                        x in 719..726 -> 48
                        x<edge -> 48
                        u in 503..505 -> 248
                        u in 516..530 -> if (u%4<2) 100 else 215
                        else -> 178
                    }.toByte()
                    color.put(c).put(c).put(c).put(-1)
                }
                glUniform1i(loc("replay"),if (replay) 1 else 0)
                upload(if (replay) 2 else 0,ids[0],1024,1,color)
                val depth = direct(256*4)
                repeat(256) { i ->
                    val z = if (i*4<edge || (wrongDepth && i in 124..127)) (-1).toByte() else 0.toByte()
                    depth.put(z).put(0).put(z).put(0)
                }
                upload(1,ids[1],256,1,depth)
                glUniform1f(loc("strength"),shift)
                glUseProgram(mask)
                glUniform1i(glGetUniformLocation(mask,"depthMap"),1)
                glUniform2f(glGetUniformLocation(mask,"stepRadius"),1f/256,occlusionRadius(256,shift).toFloat())
                glBindFramebuffer(GL_FRAMEBUFFER,fbo[0])
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,ids[2],0)
                glViewport(0,0,256,1)
                glDrawArrays(GL_TRIANGLE_STRIP,0,4)
                glUseProgram(program)
                history.prepare(time)
            }
            fun row(): IntArray {
                glViewport(0,0,2048,64)
                glDrawArrays(GL_TRIANGLE_STRIP,0,4)
                val out = direct(2048*4)
                glReadPixels(0,32,2048,1,GL_RGBA,GL_UNSIGNED_BYTE,out)
                check(glGetError()==GL_NO_ERROR)
                return IntArray(2048) { out[4*it].toInt() and 255 }
            }
            for (shift in listOf(.02f,-.02f)) for (replay in listOf(false,true)) {
                history.reset()
                frame(0,false,shift,replay=replay)
                val baseline = row()
                history.reset()
                frame(0,true,shift,replay=replay)
                frame(33_333,false,shift,replay=replay)
                val filled = row()
                val start = if (shift>0) 1024 else 0
                check(filled[start+511]>235 && baseline[start+511]<220) { "Hidden stripe missing" }
                check(filled.indices.all { it-start in 501..519 || abs(filled[it]-baseline[it])<=1 })
                fun centroid(eye: Int,center: Int,base: Int): Double {
                    var weight = 0
                    var sum = 0
                    for (x in center-24..center+24) {
                        val contrast = abs(filled[eye+x]-base)
                        weight += contrast
                        sum += x*contrast
                    }
                    return sum.toDouble()/weight
                }
                val near = centroid(0,340,48)-centroid(1024,340,48)
                val far = centroid(0,723,178)-centroid(1024,723,178)
                check(abs(near-shift*1024)<.15 && abs(far+.65*shift*1024)<.15) { "near=$near far=$far" }
            }
            history.reset()
            // The stripe is visible for exactly one frame in a full ring. Don't
            // skip the middle slot and make it disappear then reappear.
            frame(-33_333,false)
            frame(0,true,pan=2)
            frame(33_333,false)
            check(row()[1024+510]>235) { "Background motion was not tracked" }
            frame(66_666,false)
            check(row()[1024+510]>235) { "Skipped the only visible background" }
            repeat(5) { frame(66_666,false) }
            check(row()[1024+510]>235) { "Repainting displaced the older background" }
            frame(99_999,false)
            check(row()[1024+510]>235)
            frame(133_332,false)
            check(row()[1024+510]<220) { "A filled pixel leaked back into history" }
            for (reason in listOf("seek","rewind","expired","layer","cut")) {
                history.reset()
                frame(100_000,true,wrongDepth=reason=="layer",cut=reason=="cut")
                if (reason=="seek") history.reset()
                frame(when(reason) { "rewind" -> 0L; "expired" -> 350_000L; else -> 133_333L },false)
                check(row()[1024+511]<220) { "Old stripe survived $reason" }
            }
        }
    }

    @Test fun unreliableMotionKeepsSameShotDepthAndRejectsCuts() = render(1,MERGE) { program ->
        glViewport(0,0,1,1)
        fun loc(key: String) = glGetUniformLocation(program,key)
        val ids = IntArray(5)
        glGenTextures(5,ids,0)
        listOf("past","future","leftFlow","rightFlow","gates").forEachIndexed { i,name ->
            glUniform1i(loc(name),i)
        }
        fun sample(unit: Int, r: Int, g: Int, b: Int = 0) {
            upload(unit,ids[unit],1,1,direct(4).put(r.toByte()).put(g.toByte()).put(b.toByte()).put(-1))
        }
        sample(0,204,204)
        sample(1,204,204)
        sample(2,136,136)
        sample(3,136,136)
        glUniform1f(loc("neutral"),.5f)
        glUniform1f(loc("fraction"),.5f)
        val pixel = direct(4)
        fun expect(past: Int, future: Int, expected: Float) {
            sample(4,past,future)
            glDrawArrays(GL_TRIANGLE_STRIP,0,4)
            glReadPixels(0,0,1,1,GL_RGBA,GL_UNSIGNED_BYTE,pixel)
            check(glGetError()==GL_NO_ERROR)
            for (i in listOf(0,2)) {
                val z = (pixel[i].toInt() and 255)+(pixel[i+1].toInt() and 255)/255f
                check(abs(z-expected)<1f)
            }
        }
        expect(255,255,204f)
        sample(1,66,66)
        expect(255,255,135f)
        expect(0,0,127.5f)
        glUniform1f(loc("fraction"),.05f)
        expect(0,255,66f)
        glUniform1f(loc("fraction"),.95f)
        expect(255,0,204f)
    }

    @Test fun stationaryBlockHasZeroFlowAndFullConfidence() = render(1,FLOW) { program ->
        glViewport(0,0,1,1)
        val ids = IntArray(2)
        glGenTextures(2,ids,0)
        for ((i,key) in listOf("picture","reference").withIndex()) {
            glUniform1i(glGetUniformLocation(program,key),i)
            upload(i,ids[i],1,1,direct(4).putInt(-1))
        }
        glUniform2f(glGetUniformLocation(program,"pixel"),1/224f,1/128f)
        val pixel = direct(4)
        glDrawArrays(GL_TRIANGLE_STRIP,0,4)
        glReadPixels(0,0,1,1,GL_RGBA,GL_UNSIGNED_BYTE,pixel)
        check(glGetError()==GL_NO_ERROR)
        check((pixel[0].toInt() and 255)==136 && (pixel[1].toInt() and 255)==136)
        check((pixel[2].toInt() and 255)==255)
    }

    @Test fun delayedDepthSurvivesRingReuseAndResizingButNeverASeek() = render(16,stereo) { program ->
        val ids = IntArray(2)
        glGenTextures(2,ids,0)
        upload(0,ids[0],1,1,direct(4).putInt(-1))
        val fbo = IntArray(1)
        glGenFramebuffers(1,fbo,0)
        val position = glGetAttribLocation(program,"position")
        val preview = glGetUniformLocation(program,"preview")
        val pixel = direct(4)
        DetailFrames(64,32,shader("VERTEX"),position,program,fbo[0]).use { frames ->
            val fps = 60f
            fun pts(frame: Int) = frame*1_000_000L/60
            fun size(frame: Int) = if (frame<16) DepthProfile(32,16) else DepthProfile(48,24)
            val pair = direct(48*24*2)
            repeat(pair.capacity()) { pair.put(204.toByte()) }
            val stale = requireNotNull(frames.capture(pts(0),preview))
            val colors = mutableSetOf<Int>()
            repeat(40) { i ->
                val frame = if (i==0) stale else requireNotNull(frames.capture(pts(i),preview))
                colors.add(frame.color)
                val size = size(i)
                if (i%2==0 && i !in 16..18) {
                    pair.rewind()
                    frames.upload(frame,size,pair,.5f)
                }
                check(frames.select(pts(i),false,false)===frame)
                if (i==0 || i==16) upload(1,ids[1],size.width,size.height,direct(size.pixels*4).apply {
                    position(capacity())
                })
                check(frames.resolve(frame,size,ids[1],detailMaxAgeUs(fps),false))
                // At frame 19 the last map is five frames old and begins fading.
                if (i==19) check(frames.gain in .8f.. .9f)
                else if (i>5) check(frames.gain>.99f)
                glBindFramebuffer(GL_FRAMEBUFFER,fbo[0])
                glReadPixels(0,0,1,1,GL_RGBA,GL_UNSIGNED_BYTE,pixel)
                glBindFramebuffer(GL_FRAMEBUFFER,0)
                check(glGetError()==GL_NO_ERROR)
                check(abs((pixel[0].toInt() and 255)-204)<=1)
            }
            check(colors.size==2) { "Only the displayed and incoming pictures need full colour" }
            val queued = (40..43).map { requireNotNull(frames.capture(pts(it),preview)) }
            check(queued.map { it.color }.distinct().size==4)
            check(queued.none { it.color==frames.select(pts(39),true,false)?.color })
            frames.reset()
            val first = requireNotNull(frames.capture(0,preview))
            pair.rewind()
            frames.upload(stale,size(0),pair,.5f)
            check(!frames.resolve(first,size(0),ids[1],detailMaxAgeUs(fps),true))
            check(frames.gain==0f)
        }
    }
}
