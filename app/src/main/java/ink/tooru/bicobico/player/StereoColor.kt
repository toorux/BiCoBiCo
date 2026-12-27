package ink.tooru.bicobico.player

import android.hardware.DataSpace
import androidx.media3.common.C

// The decoder may already have tone-mapped the source. Prefer the actual output frame.
internal fun stereoTransfer(dataSpace: Int, source: Int?): Int {
    // Legacy JFIF, BT.601, BT.709 and sRGB tags have no packed transfer bits.
    if (dataSpace in 0x101..0x104 || dataSpace in 0x200..0x201) return 0
    return when (DataSpace.getTransfer(dataSpace)) {
        DataSpace.TRANSFER_ST2084 -> 1
        DataSpace.TRANSFER_HLG -> 2
        DataSpace.TRANSFER_UNSPECIFIED -> when (source) {
            C.COLOR_TRANSFER_ST2084 -> 1
            C.COLOR_TRANSFER_HLG -> 2
            else -> 0
        }
        else -> 0
    }
}

// Primaries and transfer are independent. A decoder can return SDR in BT.2020,
// or a fully converted BT.709 frame from a wide-gamut stream.
internal fun stereoUses2020(dataSpace: Int, sourceSpace: Int?, transfer: Int): Boolean {
    if (dataSpace in 0x101..0x104 || dataSpace in 0x200..0x201) return false
    return when (DataSpace.getStandard(dataSpace)) {
        DataSpace.STANDARD_BT2020, DataSpace.STANDARD_BT2020_CONSTANT_LUMINANCE -> true
        DataSpace.STANDARD_UNSPECIFIED -> when (sourceSpace) {
            C.COLOR_SPACE_BT2020 -> true
            C.COLOR_SPACE_BT709, C.COLOR_SPACE_BT601 -> false
            else -> transfer != 0
        }
        else -> false
    }
}

// SDR fallback, model preview and native HDR presentation share the decoder metadata.
internal const val STEREO_COLOR_GLSL = """
    uniform int hdrTransfer;
    uniform bool convert2020;
    vec3 to709(vec3 rgb) {
        if (!convert2020) return rgb;
        return mat3(1.6605,-0.1246,-0.0182,
                   -0.5876,1.1329,-0.1006,
                   -0.0729,-0.0083,1.1188) * rgb;
    }
    // At normal brightness pass the original encoded components through.
    // When dimming, scale light rather than multiplying nonlinear PQ codes.
    vec3 dimStereoHdr(vec3 v,float brightness) {
        if (brightness >= 1.) return v;
        v=clamp(v,0.,1.);
        if (hdrTransfer==1) {
            vec3 p=pow(v,vec3(32./2523.));
            vec3 l=max(p-3424./4096.,0.)/(2413./128.-(2392./128.)*p);
            l*=pow(brightness,2.2*2610./16384.);
            return pow((3424./4096.+(2413./128.)*l)/(1.+(2392./128.)*l),vec3(2523./32.));
        }
        vec3 scene=mix(v*v/3.,(exp((v-.55991073)/.17883277)+.28466892)/12.,step(vec3(.5),v));
        scene*=pow(brightness,2.2/1.2);
        return mix(sqrt(3.*scene),.17883277*log(max(12.*scene-.28466892,.00001))+.55991073,
            step(vec3(1./12.),scene));
    }
    vec3 toStereoSdr(vec3 signal) {
        if (hdrTransfer == 0 && !convert2020) return signal;
        vec3 v = clamp(signal, 0.0, 1.0);
        if (hdrTransfer == 0) {
            // BT.2020 SDR uses the same video transfer as BT.709. Change
            // primaries in linear light, keeping neutral video levels intact.
            vec3 linear = mix(v/4.5,pow((v+.099)/1.099,vec3(1./.45)),step(vec3(.081),v));
            vec3 rgb = clamp(to709(linear),0.,1.);
            return mix(4.5*rgb,1.099*pow(rgb,vec3(.45))-.099,step(vec3(.018),rgb));
        }
        vec3 nits;
        if (hdrTransfer == 1) {
            // ST 2084 EOTF, absolute luminance.
            vec3 p = pow(v, vec3(32.0 / 2523.0));
            nits = 10000.0 * pow(max(p - 3424.0/4096.0, 0.0) /
                (2413.0/128.0 - (2392.0/128.0)*p), vec3(16384.0/2610.0));
        } else {
            // Inverse HLG OETF and reference 1000-nit display OOTF.
            vec3 scene = mix(v*v/3.0, (exp((v-0.55991073)/0.17883277)+0.28466892)/12.0,
                step(vec3(0.5),v));
            vec3 luma = convert2020 ? vec3(.2627,.6780,.0593) : vec3(.2126,.7152,.0722);
            nits = 1000.0 * scene * pow(dot(scene,luma),0.2);
        }
        vec3 rgb = max(to709(nits),0.0);
        float peak = max(rgb.r,max(rgb.g,rgb.b));
        #ifdef PANORAMA_OUTPUT
        rgb /= 203.;
        peak /= 203.;
        if (peak > 0.5) rgb *= (1.0 - 0.25/peak)/peak;
        #else
        // Continuous shoulder instead of crowding all bright detail near white.
        // 150 nits maps to half linear output. A shared gain preserves hue,
        // opens low levels and leaves zero exactly black.
        rgb /= 150. + peak;
        #endif
        return mix(12.92*rgb,1.055*pow(rgb,vec3(1.0/2.4))-0.055,step(vec3(0.0031308),rgb));
    }
"""
