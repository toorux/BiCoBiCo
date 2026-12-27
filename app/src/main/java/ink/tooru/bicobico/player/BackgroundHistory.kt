package ink.tooru.bicobico.player

import android.opengl.GLES30.*
import kotlin.math.roundToInt

/**
 * Presented monocular frames only. R holds sharp inverse depth, GBA holds the
 * original colour before either eye's warp, brightness, feathering or gap fill.
 * At 16:9 the four 1024x576 RGBA8 slots occupy 9 MiB. No CPU readback.
 */
internal class BackgroundHistory(
    eyeWidth: Int, eyeHeight: Int, vertex: String, private val renderer: Int,
    private val fbo: Int
) : AutoCloseable {
    private val scale = minOf(1f,1024f/maxOf(eyeWidth,eyeHeight))
    private val w = (eyeWidth*scale).roundToInt().coerceAtLeast(1)
    private val h = (eyeHeight*scale).roundToInt().coerceAtLeast(1)
    private val ids = IntArray(5)
    private val times = LongArray(4) { Long.MIN_VALUE }
    private var current = -1
    private val cuts = stereoProgram(vertex,"#define THREE_FRAMES\n"+CUTS,glGetAttribLocation(renderer,"position"))
    private val capture = glGetUniformLocation(renderer,"captureHistory")
    private val count = glGetUniformLocation(renderer,"historyCount")

    init {
        // Units 0..2 belong to the stereo renderer, 3..7 to DetailFrames.
        glUniform1i(glGetUniformLocation(renderer,"recentFrame"),8)
        glUniform1i(glGetUniformLocation(renderer,"olderFrame"),9)
        glUniform1i(glGetUniformLocation(renderer,"oldestFrame"),10)
        glUniform1i(glGetUniformLocation(renderer,"historyGates"),11)
        glUniform2f(glGetUniformLocation(renderer,"historyPixel"),1f/w,1f/h)
        glUseProgram(cuts)
        glUniform1i(glGetUniformLocation(cuts,"picture"),12)
        glUniform1i(glGetUniformLocation(cuts,"past"),8)
        glUniform1i(glGetUniformLocation(cuts,"future"),9)
        glUniform1i(glGetUniformLocation(cuts,"oldest"),10)
        glUseProgram(renderer)
        glGenTextures(ids.size,ids,0)
        for (i in ids.indices) {
            val mask = i == ids.lastIndex
            bind(if (mask) 11 else 12,ids[i])
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,if (mask) 1 else w,if (mask) 1 else h,
                0,GL_RGBA,GL_UNSIGNED_BYTE,null)
        }
    }

    private fun bind(unit: Int, id: Int) {
        glActiveTexture(GL_TEXTURE0+unit)
        glBindTexture(GL_TEXTURE_2D,id)
    }

    fun reset() {
        current = -1
        times.fill(Long.MIN_VALUE)
        glUniform1i(count,0)
    }

    // Input can be a decoder timestamp or a DetailFrames PTS, always in microseconds.
    // Repaint reuses the current slot. It must never push a second copy into history.
    fun prepare(timeUs: Long) {
        if (current >= 0 && timeUs-times[current] !in 0L..MAX_AGE_US) reset()
        if (current < 0 || times[current] != timeUs) current = (current+1)%times.size
        times[current] = timeUs
        var available = 0
        for (age in 1 until times.size) {
            val i = (current+times.size-age)%times.size
            if (times[i] != Long.MIN_VALUE && timeUs-times[i] in 1..MAX_AGE_US) available++
            bind(7+age,ids[i])
        }
        bind(12,ids[current])
        glUniform1i(count,available)
        glBindFramebuffer(GL_FRAMEBUFFER,fbo)
        glDisable(GL_DITHER)
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,ids[current],0)
        glViewport(0,0,w,h)
        glUniform1i(capture,1)
        glDrawArrays(GL_TRIANGLE_STRIP,0,4)
        glUniform1i(capture,0)
        if (available > 0) {
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,ids.last(),0)
            glViewport(0,0,1,1)
            glUseProgram(cuts)
            glDrawArrays(GL_TRIANGLE_STRIP,0,4)
            glUseProgram(renderer)
        }
        glEnable(GL_DITHER)
        glBindFramebuffer(GL_FRAMEBUFFER,0)
    }

    override fun close() {
        glDeleteProgram(cuts)
        glDeleteTextures(ids.size,ids,0)
    }

    private companion object {
        const val MAX_AGE_US = 135_000L
    }
}

internal const val BACKGROUND_GLSL = """
    uniform bool captureHistory;
    uniform int historyCount;
    uniform highp sampler2D recentFrame, olderFrame, oldestFrame, historyGates;
    uniform vec2 historyPixel;

    // Estimate motion from the visible background beside the gap. Following
    // the foreground at the missing pixel would just copy its old silhouette.
    float patchError(sampler2D past,vec2 at,vec2 stepUV,vec3 a,vec3 b,vec3 c,float z) {
        vec4 x=texture2D(past,at);
        vec4 y=texture2D(past,at+stepUV);
        vec4 w=texture2D(past,at+vec2(stepUV.x,-stepUV.y));
        float layer=max(abs(x.r-z),max(abs(y.r-z),abs(w.r-z)));
        float error=max(length(x.gba-a),max(length(y.gba-b),length(w.gba-c)));
        return max(error,layer*1.5);
    }
    vec4 recover(sampler2D past,vec2 back,vec2 at,vec2 stepUV,vec3 a,vec3 b,vec3 c,float z) {
        vec2 flow=vec2(0.);
        float score=patchError(past,at,stepUV,a,b,c,z);
        // Small, bounded block search, only for missing pixels with a moving patch.
        for (int level=0;level<2;level++) {
            if (score<.025) break;
            vec2 center=flow;
            vec2 stride=historyPixel*(level==0 ? 2. : 1.);
            for (int i=0;i<4;i++) {
                vec2 axis=i<2 ? vec2(stride.x,0.) : vec2(0.,stride.y);
                vec2 d=center+((i==0 || i==2) ? axis : -axis);
                float cost=patchError(past,at+d,stepUV,a,b,c,z);
                if (cost<score) { score=cost; flow=d; }
            }
        }
        vec2 source=back+flow;
        if (score>=.12 || min(source.x,source.y)<=0. || max(source.x,source.y)>=1.)
            return vec4(0.);
        vec4 found=texture2D(past,source);
        float layer=abs(found.r-z);
        float confidence=(1.-smoothstep(.035,.12,score))*(1.-smoothstep(.025,.08,layer));
        return vec4(found.gba,confidence);
    }
    vec4 temporalBackground(vec2 back,vec4 hole) {
        vec3 sameShot=texture2D(historyGates,vec2(.5)).rgb;
        if (sameShot.x<.8 || sharpDepth(back.x,back.y)<hole.z+.05) return vec4(0.);
        float dx=sign(hole.y)*max(2.*historyPixel.x,1./projection.z);
        vec2 at=vec2(hole.x+dx,back.y);
        vec2 stepUV=vec2(dx,2.*historyPixel.y);
        vec2 end=at+stepUV;
        if (end.x<=0. || end.x>=1. || abs(sharpDepth(at.x,at.y)-hole.z)>.06 ||
            abs(sharpDepth(end.x,end.y)-hole.z)>.06 ||
            abs(sharpDepth(end.x,at.y-stepUV.y)-hole.z)>.06) return vec4(0.);
        vec3 a=sampleVideo(vec2(at.x,1.-at.y));
        vec3 b=sampleVideo(vec2(end.x,1.-end.y));
        vec3 c=sampleVideo(vec2(end.x,1.-at.y+stepUV.y));
        vec4 result=recover(recentFrame,back,at,stepUV,a,b,c,hole.z);
        if (historyCount>1 && sameShot.y>=.8 && result.a<.9) {
            vec4 other=recover(olderFrame,back,at,stepUV,a,b,c,hole.z);
            if (other.a>result.a) result=other;
            if (historyCount>2 && sameShot.z>=.8 && result.a<.9) {
                other=recover(oldestFrame,back,at,stepUV,a,b,c,hole.z);
                if (other.a>result.a) result=other;
            }
        }
        return result;
    }
"""
