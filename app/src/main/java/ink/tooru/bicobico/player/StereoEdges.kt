package ink.tooru.bicobico.player

import kotlin.math.abs
import kotlin.math.ceil

// projectRow reaches half the shift, and the fold test reaches 0.72 of it.
// Include the neighbour needed for bilinear sampling on either side.
internal fun occlusionRadius(width: Int, separation: Float) =
    ceil(.72f * abs(separation) * width).toInt() + 1

// The sharp map can open a gap at a 0.10 step. The smooth warp can fold
// at a 0.42 change. Test both conservatively before shading at eye resolution.
internal const val OCCLUSION_MASK = """
    precision highp float;
    varying vec2 uv;
    uniform highp sampler2D depthMap;
    uniform vec2 stepRadius;
    void main() {
        float lo=1., hi=0., steep=0., previous=0.;
        float radius=stepRadius.y;
        // Largest depth map is 896 wide at 2% separation.
        for (int i=0; i<29; i++) {
            if (float(i)>2.*radius) break;
            vec2 p=uv+vec2((float(i)-radius)*stepRadius.x,0.);
            vec4 d=texture2D(depthMap,p);
            vec2 z=d.rb+d.ga/255.;
            lo=min(lo,z.x);
            hi=max(hi,z.x);
            if (i>0) steep=max(steep,abs(z.y-previous));
            previous=z.y;
        }
        float edge=max(smoothstep(.045,.085,steep),smoothstep(.28,.38,hi-lo));
        gl_FragColor=vec4(edge,0.,0.,1.);
    }
"""
