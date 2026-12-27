package ink.tooru.bicobico.player

internal const val GUIDE = """
    precision highp float;
    varying vec2 uv;
    uniform sampler2D source;
    uniform vec2 pixel;
    void main() {
        vec2 d = pixel * .25;
        vec3 c = (texture2D(source,uv+d).rgb + texture2D(source,uv-d).rgb +
                  texture2D(source,uv+vec2(d.x,-d.y)).rgb +
                  texture2D(source,uv+vec2(-d.x,d.y)).rgb)*.25;
        gl_FragColor = vec4(dot(c,vec3(.299,.587,.114)),c);
    }
"""

// Reject a cross-shot anchor independently on each side. Keep this reduction on the GPU.
internal const val CUTS = """
    precision highp float;
    uniform sampler2D picture, past, future;
    #ifdef THREE_FRAMES
    uniform sampler2D oldest;
    #endif
    void main() {
        vec3 error = vec3(0.);
        for (int y=0;y<6;y++) for (int x=0;x<10;x++) {
            vec2 p = (vec2(float(x),float(y))+.5)/vec2(10.,6.);
            vec3 c = texture2D(picture,p).gba;
            error.xy += vec2(length(c-texture2D(past,p).gba),length(c-texture2D(future,p).gba));
            #ifdef THREE_FRAMES
            error.z += length(c-texture2D(oldest,p).gba);
            #endif
        }
        gl_FragColor = vec4(1.-smoothstep(vec3(.18),vec3(.38),error/60.),1.);
    }
"""

// Block optical flow on a half-resolution grid of the 224×128 guide.
// A small motion prior keeps stationary, low-texture patches at zero displacement.
internal const val FLOW = """
    precision highp float;
    varying vec2 uv;
    uniform sampler2D picture, reference;
    uniform vec2 pixel;
    float cost(vec2 v,mat3 block) {
        vec2 dest = uv+v*pixel;
        if (min(dest.x,dest.y)<0. || max(dest.x,dest.y)>1.) return 2.;
        float sad = 0.;
        for (int y=-1;y<=1;y++) for (int x=-1;x<=1;x++) {
            vec2 d = vec2(float(x),float(y))*pixel*1.5;
            sad += abs(block[y+1][x+1]-texture2D(reference,dest+d).r);
        }
        return sad/9.+dot(v,v)*.00022;
    }
    void main() {
        // All 25 candidate displacements compare against the same nine pixels.
        mat3 block;
        for (int y=-1;y<=1;y++) for (int x=-1;x<=1;x++) {
            vec2 d = vec2(float(x),float(y))*pixel*1.5;
            block[y+1][x+1] = texture2D(picture,uv+d).r;
        }
        vec2 v = vec2(0.);
        float score = cost(v,block);
        float stride = 4.;
        for (int level=0;level<3;level++) {
            if (score < .009) break;
            vec2 center = v;
            for (int y=-1;y<=1;y++) for (int x=-1;x<=1;x++) {
                if (x==0 && y==0) continue;
                vec2 candidate = center+stride*vec2(float(x),float(y));
                float e = cost(candidate,block);
                if (e < score) { score=e; v=candidate; }
            }
            stride *= .5;
        }
        gl_FragColor = vec4((v+8.)/15.,1.-smoothstep(.045,.17,score),1.);
    }
"""

internal const val MERGE = """
    precision highp float;
    varying vec2 uv;
    uniform sampler2D past, future, leftFlow, rightFlow, gates;
    uniform vec2 pixel;
    uniform float fraction, neutral;
    uniform bool exact;
    void main() {
        vec2 z;
        if (exact) {
            z = texture2D(past,uv).rg;
        } else {
            vec3 a = texture2D(leftFlow,uv).rgb;
            vec3 b = texture2D(rightFlow,uv).rgb;
            vec2 x = (a.rg*15.-8.)*pixel;
            vec2 y = (b.rg*15.-8.)*pixel;
            vec2 l = texture2D(past,uv+x).rg;
            vec2 r = texture2D(future,uv+y).rg;
            vec2 shot = texture2D(gates,vec2(.5)).rg;
            vec2 temporal = vec2(1.-fraction,fraction)*shot;
            vec2 weights = temporal*vec2(a.b,b.b);
            float total = weights.x+weights.y;
            z = (l*weights.x+r*weights.y)/max(.0001,total);
            // Poor block matches are common on moving textures. Fall back to unwarped
            // same-shot depth instead of flattening every other frame. A cut still
            // excludes each unrelated anchor, independent of its temporal weight.
            float available = max(.0001,temporal.x+temporal.y);
            float confidence = total/available;
            if (confidence < .32) {
                vec2 stable = (texture2D(past,uv).rg*temporal.x +
                               texture2D(future,uv).rg*temporal.y)/available;
                z = mix(stable,z,smoothstep(.0,.32,confidence));
            }
            z = mix(vec2(neutral),z,smoothstep(.0,.32,max(shot.x,shot.y)));
        }
        // D reads smooth and sharp inverse depths from RB with fractional parts in GA.
        vec2 whole = floor(z*255.)/255.;
        vec2 part = fract(z*255.);
        gl_FragColor = vec4(whole.x,part.x,whole.y,part.y);
    }
"""
