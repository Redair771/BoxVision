package com.tushick.boxvision.engine.graphics

object VisualizerShaders {

  const val FULLSCREEN_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

  const val HARDWARE_BASE_FRAGMENT_SHADER = """#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uPhotoTex;
uniform vec2 uViewSize;
uniform vec2 uImageSize;
uniform int uFramingMode; // 0=Fit, 1=Fill, 2=Custom
uniform vec3 uCustomTransform; // panX, panY, zoom
uniform int uRotate90;

// Up to 6 speakers: (cx, cy, radius, bassWarp)
uniform int uSpeakerCount;
uniform vec4 uSpeakers[6];
uniform float uSpeakerOpacities[6];
// Ring burst state: (ringProgress 0..1, ringIntensity, ringSize, ringGlow)
uniform vec4 uRingState;

// Up to 4 reels: (cx, cy, radius, angleRad)
uniform int uReelCount;
uniform vec4 uReels[4];
uniform float uReelOpacities[4];

// Up to 2 VU meters: (cx, cy, radius, needleAngleNorm)
uniform int uVuCount;
uniform vec4 uVuMeters[2];
uniform float uVuOpacities[2];

// Up to 4 Power LEDs: (cx, cy, radius, pulse)
uniform int uLedCount;
uniform vec4 uLeds[4];
uniform float uLedOpacities[4];

// Up to 8 Music Notes: (x, y, size, alpha) and meta (rotRad, variant, glowPulse, unused)
uniform int uNoteCount;
uniform vec4 uNotes[8];
uniform vec4 uNoteMeta[8];

uniform vec3 uAccentColor;
uniform vec3 uGlowColor;
uniform vec4 uPostFx; // x=bloom, y=scanlines, z=grain, w=vignette
uniform vec2 uExtraFx; // x=chromaticAberration, y=timeSec
uniform float uBypassFx;
uniform vec4 uHardwareOpacities; // x=reels, y=vu, z=leds, w=postFx
uniform vec3 uRingColor;
uniform vec3 uReelColor;
uniform vec3 uVuColor;
uniform vec3 uLedColor;
uniform vec3 uNoteColor;

vec2 effectiveUv() {
    return uRotate90 == 1 ? vec2(vUv.y, 1.0 - vUv.x) : vUv;
}

vec2 effectiveViewSize() {
    return uRotate90 == 1 ? uViewSize.yx : uViewSize;
}

vec2 viewportToImageUv(vec2 screenUv) {
    vec2 vs = effectiveViewSize();
    float viewAspect = vs.x / max(vs.y, 1.0);
    float imgAspect = uImageSize.x / max(uImageSize.y, 1.0);
    vec2 centered = screenUv - 0.5;
    vec2 scaled = centered;

    if (uFramingMode == 1) {
        if (imgAspect > viewAspect) {
            scaled.x *= viewAspect / imgAspect;
        } else {
            scaled.y *= imgAspect / viewAspect;
        }
    } else {
        if (imgAspect > viewAspect) {
            scaled.y *= imgAspect / viewAspect;
        } else {
            scaled.x *= viewAspect / imgAspect;
        }
    }
    if (uFramingMode == 2) {
        scaled = (scaled / max(uCustomTransform.z, 0.4)) - uCustomTransform.xy;
    }
    return scaled + 0.5;
}

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float aaWidth(float pxStep, float fallback) {
    return max(pxStep, fallback);
}

float sdSegment(vec2 p, vec2 a, vec2 b) {
    vec2 pa = p - a;
    vec2 ba = b - a;
    float h = clamp(dot(pa, ba) / max(dot(ba, ba), 1e-5), 0.0, 1.0);
    return length(pa - ba * h);
}

void main() {
    vec2 eUv = effectiveUv();
    vec2 eView = effectiveViewSize();
    vec2 imgUv = viewportToImageUv(eUv);
    if (imgUv.x < 0.0 || imgUv.x > 1.0 || imgUv.y < 0.0 || imgUv.y > 1.0) {
        float bgGrad = mix(0.055, 0.025, length(eUv - 0.5));
        fragColor = vec4(vec3(0.043, 0.051, 0.067) + bgGrad * 0.35, 1.0);
        return;
    }

    float aspect = uImageSize.x / max(uImageSize.y, 1.0);
    float pxStep = 1.25 / max(min(eView.x, eView.y), 64.0);
    vec2 warpedUv = imgUv;
    vec3 ringAccum = vec3(0.0);
    vec3 coneRimAccum = vec3(0.0);

    // Speaker radial bass warp, cone-rim pulse & dual-ripple ring bursts
    for (int i = 0; i < 6; i++) {
        if (i >= uSpeakerCount) break;
        vec4 sp = uSpeakers[i];
        float spOp = uSpeakerOpacities[i];
        vec2 delta = vec2((imgUv.x - sp.x) * aspect, imgUv.y - sp.y);
        float dist = length(delta);
        float rad = max(sp.z, 0.01);
        if (dist < rad * 1.18) {
            float normD = dist / rad;
            float coneProfile = smoothstep(1.08, 0.0, normD);
            float disp = sp.w * 0.045 * coneProfile * (1.0 - normD * 0.32);
            vec2 dir = dist > 0.0001 ? delta / dist : vec2(0.0);
            warpedUv -= vec2(dir.x / aspect, dir.y) * disp;

            // Subtle speaker surround pulse rim
            float rimDist = abs(dist - rad * (0.94 + sp.w * 0.35));
            float rimAa = aaWidth(pxStep, rad * 0.025);
            float rimMask = smoothstep(rad * 0.055 + rimAa, 0.0, rimDist);
            coneRimAccum += uRingColor * rimMask * (0.14 + abs(sp.w) * 1.9) * spOp;
        }
        // Dual harmonic transient light ring burst
        if (uRingState.y > 0.005) {
            float targetR1 = rad * (0.64 + uRingState.x * 0.72 * uRingState.z);
            float targetR2 = rad * (0.50 + uRingState.x * 0.52 * uRingState.z);
            float thick = max(rad * 0.075, 0.003);
            float ring1 = exp(-pow(abs(dist - targetR1) / thick, 2.0));
            float ring2 = exp(-pow(abs(dist - targetR2) / (thick * 0.8), 2.0)) * 0.55;
            float fade = 1.0 - uRingState.x * 0.72;
            vec3 rTint = mix(uRingColor, uGlowColor, 0.25);
            ringAccum += rTint * (ring1 + ring2) * uRingState.y * uRingState.w * fade * spOp;
        }
    }

    vec3 baseCol;
    float postScale = (1.0 - uBypassFx) * uHardwareOpacities.w;
    float ca = postScale * uExtraFx.x * 0.004;
    if (ca > 0.0001) {
        baseCol.r = texture(uPhotoTex, clamp(warpedUv + vec2(ca, 0.0), 0.0, 1.0)).r;
        baseCol.g = texture(uPhotoTex, clamp(warpedUv, 0.0, 1.0)).g;
        baseCol.b = texture(uPhotoTex, clamp(warpedUv - vec2(ca, 0.0), 0.0, 1.0)).b;
    } else {
        baseCol = texture(uPhotoTex, clamp(warpedUv, 0.0, 1.0)).rgb;
    }

    // Cassette Reel Spin Overlays (bezel rim, 6-tooth splines, 3 structural spokes, center spindle)
    for (int i = 0; i < 4; i++) {
        if (i >= uReelCount) break;
        vec4 rl = uReels[i];
        float rOp = uHardwareOpacities.x * uReelOpacities[i];
        if (rOp <= 0.01) continue;
        vec2 d = vec2((imgUv.x - rl.x) * aspect, imgUv.y - rl.y);
        float dist = length(d);
        float rad = max(rl.z, 0.008);
        if (dist < rad * 1.18) {
            float fw = aaWidth(pxStep, rad * 0.03);
            float ang = atan(d.y, d.x) + rl.w;

            // Outer recessed bezel & metallic trim
            float outerRim = smoothstep(rad * 0.08 + fw, 0.0, abs(dist - rad * 0.98));
            float innerHub = smoothstep(rad * 0.07 + fw, 0.0, abs(dist - rad * 0.42));
            float discMask = smoothstep(rad * 0.98, rad * 0.90, dist);

            // 6 precision drive teeth near hub + 3 crisp rotating spoke arms
            float teethBand = smoothstep(rad * 0.24, rad * 0.30, dist) * smoothstep(rad * 0.46, rad * 0.40, dist);
            float teeth = smoothstep(0.35, 0.85, cos(ang * 6.0)) * teethBand;
            float spokeBand = smoothstep(rad * 0.42, rad * 0.48, dist) * smoothstep(rad * 0.94, rad * 0.88, dist);
            float spokes = smoothstep(0.68, 0.94, cos(ang * 3.0)) * spokeBand;

            // Center chrome spindle & specular glint
            float spindle = smoothstep(rad * 0.24 + fw, rad * 0.16, dist);
            float glint = smoothstep(rad * 0.11, 0.0, length(d - vec2(-rad * 0.07, -rad * 0.07)));

            baseCol = mix(baseCol, baseCol * 0.62 + vec3(0.03, 0.04, 0.06), discMask * 0.48 * rOp);
            vec3 metalCol = mix(vec3(0.75, 0.80, 0.88), uReelColor, 0.55);
            baseCol += uReelColor * (spokes * 0.88 + teeth * 0.95 + outerRim * 0.55) * rOp;
            baseCol = mix(baseCol, metalCol, (innerHub * 0.72 + spindle * 0.65) * rOp);
            baseCol += vec3(0.95) * glint * 0.55 * rOp;
        }
    }

    // Analog VU Meters (translucent dial housing, calibrated dB arc, scale ticks, overload zone, needle, pivot cap)
    for (int i = 0; i < 2; i++) {
        if (i >= uVuCount) break;
        vec4 vu = uVuMeters[i];
        float vOp = uHardwareOpacities.y * uVuOpacities[i];
        if (vOp <= 0.01) continue;
        float rad = max(vu.z, 0.012);
        vec2 winDelta = vec2((imgUv.x - vu.x) * aspect, imgUv.y - vu.y);
        float winDist = length(winDelta);
        if (winDist < rad * 1.25) {
            float fw = aaWidth(pxStep, rad * 0.025);
            // Meter window bezel and subtle warm/accent glass backlight
            float windowMask = smoothstep(rad * 1.04 + fw, rad * 0.98, winDist);
            float bezelMask = smoothstep(rad * 0.07 + fw, 0.0, abs(winDist - rad * 1.02));
            vec3 dialBg = vec3(0.08, 0.06, 0.04) + uVuColor * (0.16 + 0.14 * clamp(vu.w, 0.0, 1.0));
            baseCol = mix(baseCol, dialBg, windowMask * 0.56 * vOp);
            baseCol = mix(baseCol, vec3(0.55, 0.60, 0.68) + uVuColor * 0.25, bezelMask * 0.78 * vOp);

            // Pivot & calibrated dB scale arc
            vec2 pivot = vec2(vu.x, vu.y + rad * 0.44);
            vec2 d = vec2((imgUv.x - pivot.x) * aspect, imgUv.y - pivot.y);
            float rPiv = length(d);
            float relAngle = atan(d.y, d.x) + 1.5708; // 0 = straight up
            float sweepLimit = 0.72;
            float inArc = step(abs(relAngle), sweepLimit);

            float arcR = rad * 1.02;
            float arcLine = smoothstep(rad * 0.032 + fw, 0.0, abs(rPiv - arcR)) * inArc;

            // 9 crisp radial tick marks along the scale arc
            float tickPhase = abs(fract((relAngle + sweepLimit) / (2.0 * sweepLimit) * 8.0 + 0.5) - 0.5);
            float tickRadial = step(arcR - rad * 0.09, rPiv) * step(rPiv, arcR + rad * 0.09);
            float ticks = smoothstep(0.14, 0.03, tickPhase) * tickRadial * inArc;

            vec3 scaleCol = relAngle > 0.24 ? vec3(1.0, 0.25, 0.28) : mix(vec3(0.95, 0.92, 0.85), uVuColor, 0.55);
            baseCol += scaleCol * (arcLine * 0.78 + ticks * 0.92) * vOp;

            // Needle shadow + tapered needle body + tip highlight
            float needleAngle = mix(-0.68, 0.68, clamp(vu.w, 0.0, 1.0)) - 1.5708;
            vec2 nDir = vec2(cos(needleAngle), sin(needleAngle));
            float nLen = rad * 1.18;

            vec2 dSh = d - vec2(rad * 0.03, rad * 0.04);
            float projSh = dot(dSh, nDir);
            float perpSh = length(dSh - nDir * clamp(projSh, 0.0, nLen));
            float shadowMask = smoothstep(rad * 0.055, rad * 0.015, perpSh) * step(0.0, projSh) * step(projSh, nLen);
            baseCol *= (1.0 - shadowMask * 0.42 * vOp);

            float proj = dot(d, nDir);
            float perp = length(d - nDir * clamp(proj, 0.0, nLen));
            float halfW = mix(rad * 0.042, rad * 0.018, clamp(proj / nLen, 0.0, 1.0));
            float needleMask = smoothstep(halfW + fw, halfW * 0.25, perp) * step(0.0, proj) * step(proj, nLen);
            vec3 needleCol = mix(vec3(1.0, 0.36, 0.20), uVuColor, 0.30);
            baseCol = mix(baseCol, needleCol, needleMask * 0.96 * vOp);

            // Metallic center pivot cap
            float cap = smoothstep(rad * 0.14 + fw, rad * 0.08, rPiv);
            baseCol = mix(baseCol, vec3(0.22, 0.25, 0.30) + uVuColor * 0.2, cap * 0.95 * vOp);
        }
    }

    // Power LEDs (metallic bezel ring, bright core diode, glass specular highlight, outer halo)
    for (int i = 0; i < 4; i++) {
        if (i >= uLedCount) break;
        vec4 ld = uLeds[i];
        float lOp = uHardwareOpacities.z * uLedOpacities[i];
        if (lOp <= 0.01) continue;
        vec2 d = vec2((imgUv.x - ld.x) * aspect, imgUv.y - ld.y);
        float dist = length(d);
        float rad = max(ld.z, 0.006);
        if (dist < rad * 3.0) {
            float fw = aaWidth(pxStep, rad * 0.04);
            float intensity = 0.42 + 0.95 * clamp(ld.w, 0.0, 1.2);
            float bezel = smoothstep(rad * 0.14 + fw, 0.0, abs(dist - rad * 0.72));
            float core = smoothstep(rad * 0.56 + fw, rad * 0.26, dist);
            float hotCenter = smoothstep(rad * 0.34, 0.0, dist);
            float spec = smoothstep(rad * 0.18, 0.02, length(d - vec2(-rad * 0.16, -rad * 0.16)));
            float halo = exp(-pow(dist / (rad * 1.35), 2.0)) * intensity;

            baseCol = mix(baseCol, vec3(0.20, 0.23, 0.28), bezel * 0.85 * lOp);
            baseCol = mix(baseCol, uLedColor * (0.85 + 0.35 * ld.w), core * 0.9 * lOp);
            baseCol += (uLedColor * halo * 0.72 + vec3(1.0) * (hotCenter * 0.45 * intensity + spec * 0.65)) * lOp;
        }
    }

    // Floating Multi-Glyph Vector Music Notes (single & beamed double-eighth notes with AA + soft aura)
    for (int i = 0; i < 8; i++) {
        if (i >= uNoteCount) break;
        vec4 nt = uNotes[i];
        if (nt.w <= 0.01) continue;
        vec4 meta = uNoteMeta[i];
        float rot = meta.x;
        float cR = cos(rot);
        float sR = sin(rot);
        vec2 rawD = vec2((imgUv.x - nt.x) * aspect, imgUv.y - nt.y) / max(nt.z, 0.01);
        vec2 d = vec2(cR * rawD.x - sR * rawD.y, sR * rawD.x + cR * rawD.y);

        if (dot(d, d) > 3.6) continue;
        float fw = clamp(pxStep / max(nt.z, 0.01) * 1.15, 0.03, 0.14);
        float noteShape = 0.0;
        float aura = 0.0;

        if (meta.y < 0.5) {
            // Variant 0: Crisp tilted eighth note
            vec2 hc = d - vec2(-0.18, 0.28);
            float hLen = length(vec2(hc.x * 0.92 + hc.y * 0.32, hc.y * 1.18 - hc.x * 0.22));
            float head = smoothstep(0.29 + fw, 0.27 - fw, hLen);
            float stemD = sdSegment(d, vec2(0.06, 0.26), vec2(0.06, -0.58));
            float stem = smoothstep(0.068 + fw, 0.052 - fw, stemD);
            float flagD = sdSegment(d, vec2(0.06, -0.58), vec2(0.46, -0.34));
            float flag2D = sdSegment(d, vec2(0.46, -0.34), vec2(0.36, -0.10));
            float flag = smoothstep(0.072 + fw, 0.052 - fw, min(flagD, flag2D));
            noteShape = clamp(max(head, max(stem, flag)), 0.0, 1.0);
            aura = exp(-min(hLen, stemD * 1.4) * 3.2) * 0.45;
        } else {
            // Variant 1: Crisp beamed double-eighth note
            vec2 h1c = d - vec2(-0.34, 0.32);
            vec2 h2c = d - vec2(0.28, 0.22);
            float h1Len = length(vec2(h1c.x * 0.95 + h1c.y * 0.28, h1c.y * 1.2 - h1c.x * 0.2));
            float h2Len = length(vec2(h2c.x * 0.95 + h2c.y * 0.28, h2c.y * 1.2 - h2c.x * 0.2));
            float heads = max(smoothstep(0.25 + fw, 0.23 - fw, h1Len), smoothstep(0.25 + fw, 0.23 - fw, h2Len));
            float s1 = sdSegment(d, vec2(-0.14, 0.30), vec2(-0.14, -0.46));
            float s2 = sdSegment(d, vec2(0.48, 0.20), vec2(0.48, -0.56));
            float beam = sdSegment(d, vec2(-0.15, -0.46), vec2(0.49, -0.56));
            float stems = smoothstep(0.062 + fw, 0.048 - fw, min(s1, s2));
            float beamMask = smoothstep(0.095 + fw, 0.075 - fw, beam);
            noteShape = clamp(max(heads, max(stems, beamMask)), 0.0, 1.0);
            aura = exp(-min(min(h1Len, h2Len), beam * 1.5) * 3.0) * 0.45;
        }

        vec3 nCol = mix(uNoteColor, uGlowColor, 0.22);
        baseCol += nCol * (noteShape * (0.95 + 0.25 * meta.z) + aura) * nt.w;
    }

    vec3 finalCol = baseCol + ringAccum + coneRimAccum;

    if (postScale > 0.01) {
        if (uPostFx.y > 0.01) {
            float scan = 0.5 + 0.5 * sin(eUv.y * eView.y * 1.15);
            finalCol *= mix(1.0, 0.82 + 0.18 * scan, uPostFx.y * postScale);
        }
        if (uPostFx.z > 0.005) {
            float n = (hash12(eUv * eView + uExtraFx.y * 37.0) - 0.5) * uPostFx.z * 0.18 * postScale;
            finalCol += n;
        }
        if (uPostFx.w > 0.01) {
            float vig = smoothstep(0.95, 0.28, length(eUv - 0.5));
            finalCol *= mix(1.0, vig, uPostFx.w * 0.65 * postScale);
        }
    }

    fragColor = vec4(clamp(finalCol, 0.0, 1.0), 1.0);
}
"""

  const val QUAD_VISUALIZER_FRAGMENT_SHADER = """#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform mat3 uInvHomography;
uniform vec2 uViewSize;
uniform vec2 uImageSize;
uniform int uFramingMode;
uniform vec3 uCustomTransform;
uniform int uRotate90;

uniform int uQuadMode; // 0=MainTheme, 1=WaveDisplay, 2=EqMeter, 3=LrRms, 4=LrPeak, 5=Progress, 6=MappedMetadata
uniform int uThemeIndex; // 0..17
uniform float uOpacity;
uniform float uAccentLock;
uniform vec3 uAccentColor;
uniform vec3 uPeakColor;
uniform vec3 uBgTint;
uniform vec3 uGlowColor;
uniform vec3 uGradStart;
uniform vec3 uGradEnd;
uniform float uHasGradient;
uniform float uQuadAspect;
uniform float uGridEnabled;
uniform float uPixelation;
uniform float uGlowStrength;

uniform sampler2D uSpectrumTex; // 128x4: row0(r=spec128,g=wave128), row1(r=peak128,g=scope128), row2(r=spec96,g=peak96)
uniform sampler2D uProgressTex; // 256x64 two-tile timestamp atlas: left=elapsed, right=total
uniform sampler2D uPinMetaTex; // 768x192 mapped Title / Artist / Metadata card overlay texture

// x=intensity, y=timeSec, z=density, w=bassEnergy
uniform vec4 uThemeParams;
// x=transient, y=progress, z=decay, w=bloom
uniform vec4 uMotionParams;
// x=leftRms, y=rightRms, z=leftPeak, w=rightPeak
uniform vec4 uStereoParams;
// x=leftFastPeak, y=rightFastPeak
uniform vec2 uStereoInstPeak;
// x=scanlines, y=curvature, z=pixelation, w=reflection
uniform vec4 uFxParams;
uniform float uBypassFx;

vec2 effectiveUv() {
    return uRotate90 == 1 ? vec2(vUv.y, 1.0 - vUv.x) : vUv;
}

vec2 effectiveViewSize() {
    return uRotate90 == 1 ? uViewSize.yx : uViewSize;
}

vec2 viewportToImageUv(vec2 screenUv) {
    vec2 vs = effectiveViewSize();
    float viewAspect = vs.x / max(vs.y, 1.0);
    float imgAspect = uImageSize.x / max(uImageSize.y, 1.0);
    vec2 centered = screenUv - 0.5;
    vec2 scaled = centered;

    if (uFramingMode == 1) {
        if (imgAspect > viewAspect) scaled.x *= viewAspect / imgAspect;
        else scaled.y *= imgAspect / viewAspect;
    } else {
        if (imgAspect > viewAspect) scaled.y *= imgAspect / viewAspect;
        else scaled.x *= viewAspect / imgAspect;
    }
    if (uFramingMode == 2) {
        scaled = (scaled / max(uCustomTransform.z, 0.4)) - uCustomTransform.xy;
    }
    return scaled + 0.5;
}

float texel128U(float u) {
    return (0.5 + clamp(u, 0.0, 1.0) * 127.0) / 128.0;
}

float specAt(float u) {
    return texture(uSpectrumTex, vec2(texel128U(u), 0.125)).r;
}

float waveAt(float u) {
    return texture(uSpectrumTex, vec2(texel128U(u), 0.125)).g;
}

float peakAt(float u) {
    return texture(uSpectrumTex, vec2(texel128U(u), 0.375)).r;
}

float scopeAt(float u) {
    return texture(uSpectrumTex, vec2(texel128U(u), 0.375)).g * 2.0 - 1.0;
}

float spec96At(float bandNorm) {
    float idx96 = floor(clamp(bandNorm, 0.0, 0.9999) * 96.0);
    return texture(uSpectrumTex, vec2((idx96 + 0.5) / 128.0, 0.625)).r;
}

float peak96At(float bandNorm) {
    float idx96 = floor(clamp(bandNorm, 0.0, 0.9999) * 96.0);
    return texture(uSpectrumTex, vec2((idx96 + 0.5) / 128.0, 0.625)).g;
}

float sdSegment(vec2 p, vec2 a, vec2 b) {
    vec2 pa = p - a;
    vec2 ba = b - a;
    float h = clamp(dot(pa, ba) / max(dot(ba, ba), 1e-5), 0.0, 1.0);
    return length(pa - ba * h);
}

float channelBadgeGlyph(vec2 bp, bool isLeft) {
    if (isLeft) {
        float d1 = sdSegment(bp, vec2(-0.28, -0.46), vec2(-0.28, 0.44));
        float d2 = sdSegment(bp, vec2(-0.28, 0.44), vec2(0.32, 0.44));
        return smoothstep(0.17, 0.06, min(d1, d2));
    }
    float stem = sdSegment(bp, vec2(-0.30, -0.46), vec2(-0.30, 0.46));
    float topB = sdSegment(bp, vec2(-0.30, -0.46), vec2(0.14, -0.46));
    float midB = sdSegment(bp, vec2(-0.30, -0.02), vec2(0.14, -0.02));
    float loopA = sdSegment(bp, vec2(0.14, -0.46), vec2(0.28, -0.24));
    float loopB = sdSegment(bp, vec2(0.28, -0.24), vec2(0.14, -0.02));
    float leg = sdSegment(bp, vec2(-0.02, -0.02), vec2(0.30, 0.46));
    float d = min(min(stem, topB), min(midB, min(min(loopA, loopB), leg)));
    return smoothstep(0.16, 0.055, d);
}

vec3 themeDefaultColor(int idx) {
    if (idx == 0) return vec3(1.0, 0.69, 0.0);
    if (idx == 1) return vec3(0.0, 0.90, 1.0);
    if (idx == 2) return vec3(1.0, 0.18, 0.58);
    if (idx == 3) return vec3(0.06, 0.91, 0.54);
    if (idx == 4) return vec3(0.89, 0.93, 0.97);
    if (idx == 5) return vec3(0.72, 0.30, 1.0);
    if (idx == 6) return vec3(1.0, 0.57, 0.20);
    if (idx == 7) return vec3(0.34, 0.80, 0.95);
    if (idx == 8) return vec3(1.0, 0.84, 0.0);
    if (idx == 9) return vec3(0.0, 1.0, 0.64);
    if (idx == 10) return vec3(0.22, 1.0, 0.08);
    if (idx == 11) return vec3(1.0, 0.43, 0.25);
    if (idx == 12) return vec3(0.22, 0.74, 0.97);
    if (idx == 13) return vec3(0.0, 0.94, 1.0);
    if (idx == 14) return vec3(0.06, 0.91, 0.54);
    if (idx == 15) return vec3(0.0, 0.90, 1.0);
    if (idx == 16) return vec3(0.20, 0.96, 0.71);
    return vec3(0.66, 0.33, 0.97);
}

vec3 quadBaseBg(vec3 tintOverride) {
    return max(mix(uBgTint, tintOverride, 0.35), vec3(0.022, 0.030, 0.048));
}

vec3 gradBarColor(float yNorm, vec3 baseCol) {
    vec3 lo = (uAccentLock < 0.5 && uHasGradient > 0.5) ? mix(baseCol, uGradStart, 0.45) : baseCol;
    vec3 mid = (uAccentLock < 0.5 && uHasGradient > 0.5) ? mix(baseCol, uGradEnd, 0.65) : baseCol;
    vec3 c = mix(lo, mid, smoothstep(0.15, 0.75, yNorm));
    return mix(c, uPeakColor, smoothstep(0.78, 0.98, yNorm));
}

vec3 renderBars(
    vec2 uv,
    vec3 col,
    float bars,
    bool mirrored,
    bool segmented,
    bool dots,
    bool stereoSplit,
    bool triColor,
    bool forceReflection
) {
    float x = uv.x;
    float sampleU = x;
    float stereoBias = 1.0;
    if (stereoSplit) {
        bool isLeft = x < 0.5;
        sampleU = isLeft ? x * 2.0 : (1.0 - x) * 2.0;
        stereoBias = isLeft ? mix(0.78, 1.22, clamp(uStereoParams.x * 1.8, 0.0, 1.0))
                            : mix(0.78, 1.22, clamp(uStereoParams.y * 1.8, 0.0, 1.0));
    }

    float colIdx = floor(sampleU * bars);
    float cellX = fract(sampleU * bars);
    float bandU = (colIdx + 0.5) / bars;
    float val = clamp(spec96At(bandU) * uThemeParams.x * stereoBias, 0.0, 1.0);
    float pk = clamp(peak96At(bandU) * uThemeParams.x * stereoBias, 0.0, 1.0);

    float y = mirrored ? abs(uv.y - 0.5) * 2.0 : (1.0 - uv.y);
    float gapEdge = mix(0.10, 0.06, smoothstep(32.0, 96.0, bars));
    float barWidth = smoothstep(gapEdge, gapEdge + 0.10, cellX) * smoothstep(1.0 - gapEdge, 1.0 - gapEdge - 0.10, cellX);
    float segMask = 1.0;
    float segRows = 20.0;

    if (segmented) {
        segMask = smoothstep(0.14, 0.26, fract(y * segRows)) * smoothstep(0.88, 0.76, fract(y * segRows));
    }
    if (dots) {
        float dotRows = max(round(bars / max(uQuadAspect, 0.45)), 8.0);
        float cellY = fract(y * dotRows);
        // Aspect-correct dot distance so dots stay circular across wide screens
        float cellAspect = max((uQuadAspect / bars) * dotRows, 0.35);
        vec2 dc = vec2((cellX - 0.5) * cellAspect, cellY - 0.5);
        float dLen = length(dc);
        float fw = clamp(bars / max(min(uViewSize.x, uViewSize.y), 64.0) * 1.4, 0.035, 0.14);
        float dotShape = smoothstep(0.36 + fw, 0.24 - fw, dLen);
        float dotCenter = smoothstep(0.18, 0.04, dLen) * 0.25;
        barWidth = dotShape;
        segMask = 1.0 + dotCenter;
    }

    float litBody = step(y, val) * barWidth * segMask;
    float unlitMatrix = barWidth * (segmented || dots ? segMask : 0.45) * 0.085;
    float peakCap = smoothstep(0.038, 0.009, abs(y - pk)) * barWidth;

    vec3 barCol = triColor
        ? mix(vec3(0.08, 0.92, 0.52), mix(vec3(1.0, 0.75, 0.08), uPeakColor, smoothstep(0.72, 0.92, y)), smoothstep(0.45, 0.72, y))
        : gradBarColor(y, col);

    vec3 bg = quadBaseBg(col * 0.12);
    if (uGridEnabled > 0.5) {
        float hGrid = smoothstep(0.018, 0.004, abs(fract(uv.y * 4.0) - 0.5));
        bg += col * hGrid * 0.10;
    }

    float glowBoost = 0.85 + 0.45 * uMotionParams.w * uGlowStrength;
    vec3 outCol = bg + col * unlitMatrix + barCol * litBody * glowBoost + uPeakColor * peakCap * 1.15;

    if (stereoSplit) {
        float centerBridge = smoothstep(0.012, 0.002, abs(uv.x - 0.5));
        outCol += col * centerBridge * 0.55;
    }

    if ((forceReflection || uFxParams.w > 0.05) && !mirrored && uv.y > 0.74) {
        float reflStr = forceReflection ? max(uFxParams.w, 0.55) : uFxParams.w;
        float refl = smoothstep(0.74, 1.0, uv.y) * 0.36 * reflStr;
        outCol += barCol * spec96At(bandU) * refl * barWidth;
    }
    return outCol;
}

vec3 renderMainTheme(vec2 uv) {
    vec3 baseAccent = mix(themeDefaultColor(uThemeIndex), uAccentColor, uAccentLock);
    float t = uThemeParams.y;
    float intensity = uThemeParams.x;
    float bass = uThemeParams.w;
    float bars = mix(24.0, 96.0, clamp(uThemeParams.z, 0.1, 1.0));

    // Theme 01: Retro Amber VU (dual calibrated stereo analog dial arcs, ticks, overload zone, needles)
    if (uThemeIndex == 0) {
        vec3 bg = mix(vec3(0.11, 0.065, 0.02), uBgTint, 0.35);
        bool rightHalf = uv.x > 0.5;
        vec2 local = vec2(rightHalf ? (uv.x - 0.5) * 2.0 : uv.x * 2.0, uv.y);
        float halfAspect = max(uQuadAspect * 0.5, 0.45);
        float level = rightHalf ? uStereoParams.y : uStereoParams.x;
        float peakLvl = rightHalf ? uStereoParams.w : uStereoParams.z;

        vec2 piv = vec2(0.5, 0.94);
        vec2 d = vec2((local.x - piv.x) * halfAspect, local.y - piv.y);
        float r = length(d);
        float relAng = atan(d.y, d.x) + 1.5708;
        float inArc = step(abs(relAng), 0.76);

        float arcR = 0.66;
        float arc = smoothstep(0.028, 0.008, abs(r - arcR)) * inArc;
        float tickPhase = abs(fract((relAng + 0.76) / 1.52 * 8.0 + 0.5) - 0.5);
        float ticks = smoothstep(0.15, 0.03, tickPhase) * step(arcR - 0.07, r) * step(r, arcR + 0.07) * inArc;
        vec3 scaleCol = relAng > 0.25 ? vec3(1.0, 0.24, 0.28) : baseAccent;

        float ang = mix(-0.72, 0.72, clamp(level * intensity, 0.0, 1.0)) - 1.5708;
        vec2 nDir = vec2(cos(ang), sin(ang));
        float proj = dot(d, nDir);
        float perp = length(d - nDir * clamp(proj, 0.0, 0.78));
        float needle = smoothstep(0.026, 0.007, perp) * step(0.0, proj);
        float cap = smoothstep(0.11, 0.06, r);
        float peakLed = smoothstep(0.09, 0.03, length(vec2((local.x - 0.85) * halfAspect, local.y - 0.20))) *
            mix(0.18, 1.25, smoothstep(0.58, 0.72, peakLvl));
        float divider = smoothstep(0.010, 0.002, abs(uv.x - 0.5));
        float warmGlow = smoothstep(0.85, 0.1, length(local - vec2(0.5, 0.55))) * (0.20 + 0.16 * level);
        return bg + baseAccent * warmGlow + scaleCol * (arc * 0.8 + ticks * 0.95) +
            vec3(1.0, 0.94, 0.82) * needle + vec3(0.32, 0.30, 0.28) * cap +
            uPeakColor * peakLed + baseAccent * divider * 0.35;
    }
    // Theme 02: VFD Cyber Deck
    if (uThemeIndex == 1) {
        return renderBars(uv, baseAccent, bars, false, true, false, false, false, false);
    }
    // Theme 03: Neon Synthwave
    if (uThemeIndex == 2) {
        float horizon = 0.46;
        vec3 sky = mix(quadBaseBg(vec3(0.07, 0.02, 0.14)), baseAccent * 0.48, smoothstep(0.0, horizon, uv.y));
        if (uv.y < horizon) {
            float sunDist = length(vec2((uv.x - 0.5) * max(uQuadAspect, 0.8), uv.y - 0.31));
            float sunR = 0.21 + bass * 0.05;
            float sun = smoothstep(sunR + 0.02, sunR - 0.01, sunDist);
            float stripe = step(0.26, fract(uv.y * 24.0));
            sky += mix(baseAccent, vec3(1.0, 0.74, 0.22), 1.0 - uv.y * 2.0) * sun * stripe;
            return sky;
        }
        float z = (uv.y - horizon) + 0.04;
        float gx = abs(fract((uv.x - 0.5) / z * 1.4) - 0.5);
        float gz = abs(fract(0.35 / z + t * 1.6) - 0.5);
        float grid = smoothstep(0.08, 0.015, min(gx, gz));
        float smoothLaser = mix(specAt(uv.x), waveAt(uv.x), 0.45);
        float wave = abs((1.0 - uv.y) - (0.54 - smoothLaser * 0.36 * intensity));
        float laser = smoothstep(0.042, 0.006, wave);
        float horLine = smoothstep(0.025, 0.004, abs(uv.y - horizon));
        return quadBaseBg(vec3(0.04, 0.01, 0.08)) + mix(baseAccent, uGlowColor, 0.3) * (grid * 0.78 + horLine * 0.9) + baseAccent * laser * 1.35;
    }
    // Theme 04: Phosphor Oscilloscope
    if (uThemeIndex == 3) {
        float s1 = 0.5 - scopeAt(uv.x) * 0.36 * intensity;
        float s2 = 0.5 - (waveAt(uv.x) - 0.35) * 0.42 * intensity;
        float d1 = smoothstep(0.042, 0.005, abs(uv.y - s1));
        float halo1 = exp(-abs(uv.y - s1) * 16.0) * 0.42;
        float d2 = smoothstep(0.055, 0.012, abs(uv.y - s2));
        float grid = smoothstep(0.022, 0.004, min(abs(fract(uv.x * 8.0) - 0.5), abs(fract(uv.y * 4.0) - 0.5)));
        float centerAxis = smoothstep(0.014, 0.003, abs(uv.y - 0.5));
        return quadBaseBg(vec3(0.01, 0.05, 0.03)) + baseAccent * (grid * 0.24 + centerAxis * 0.28 + d1 * 1.25 + halo1 + d2 * 0.45);
    }
    // Theme 05: Clean Studio Glass
    if (uThemeIndex == 4) {
        float smoothEnv = mix(specAt(uv.x), waveAt(uv.x), 0.55);
        float env = (0.04 + smoothEnv * 0.42) * intensity;
        float pkEnv = (0.04 + peakAt(uv.x) * 0.42) * intensity;
        float ribbon = smoothstep(0.030, 0.005, abs(abs(uv.y - 0.5) - env));
        float peakHair = smoothstep(0.016, 0.003, abs(abs(uv.y - 0.5) - pkEnv)) * 0.42;
        float fill = smoothstep(env + 0.02, env - 0.04, abs(uv.y - 0.5)) * 0.32;
        float axis = smoothstep(0.012, 0.003, abs(uv.y - 0.5)) * 0.35;
        return quadBaseBg(vec3(0.04, 0.06, 0.09)) + mix(baseAccent, uGlowColor, 0.25) * (ribbon + fill + axis) + uPeakColor * peakHair;
    }
    // Theme 06: Plasma Bass Matrix
    if (uThemeIndex == 5) {
        vec2 p = uv * vec2(6.0 * max(uQuadAspect * 0.6, 0.7), 6.0);
        float v = sin(p.x + t * 2.1 + bass * 4.0) + sin(p.y * 1.4 - t * 1.7) + sin((p.x + p.y) + t);
        float glow = 0.5 + 0.5 * sin(v * 1.8 + specAt(uv.x) * 4.0 * intensity);
        float cell = smoothstep(0.08, 0.16, fract(uv.x * 20.0)) * smoothstep(0.08, 0.16, fract(uv.y * 8.0));
        vec3 col = mix(quadBaseBg(vec3(0.04, 0.02, 0.09)), gradBarColor(glow, baseAccent), glow * (0.68 + 0.45 * bass));
        return col * (0.72 + 0.32 * cell);
    }
    // Theme 07: Cassette Reel Deck (aspect-corrected hubs + tape bridge + lower bias spectrum)
    if (uThemeIndex == 6) {
        float ax = max(uQuadAspect, 0.6);
        vec2 dL = (uv - vec2(0.28, 0.46)) * vec2(ax, 1.0);
        vec2 dR = (uv - vec2(0.72, 0.46)) * vec2(ax, 1.0);
        float rL = smoothstep(0.035, 0.008, abs(length(dL) - 0.24));
        float rR = smoothstep(0.035, 0.008, abs(length(dR) - 0.24));
        float spL = smoothstep(0.72, 0.96, cos(atan(dL.y, dL.x) * 3.0 + t * 3.2)) * step(length(dL), 0.23);
        float spR = smoothstep(0.72, 0.96, cos(atan(dR.y, dR.x) * 3.0 + t * 3.2)) * step(length(dR), 0.23);
        float tapeVib = sin(uv.x * 24.0 + t * 8.0) * bass * 0.035;
        float tape = smoothstep(0.022, 0.004, abs(uv.y - (0.70 + tapeVib))) * step(0.28, uv.x) * step(uv.x, 0.72);
        float bias = step(1.0 - uv.y, specAt(uv.x) * 0.38 * intensity) * 0.48 * smoothstep(0.15, 0.28, fract(uv.x * 24.0));
        return quadBaseBg(vec3(0.06, 0.04, 0.02)) + baseAccent * (rL + rR + spL + spR + tape * 0.85 + bias);
    }
    // Theme 08: Liquid Ferrofluid (128-band smooth continuous magnetic wave surface)
    if (uThemeIndex == 7) {
        float smoothSpec = mix(specAt(uv.x), waveAt(uv.x), 0.55);
        float spikes = (sin(uv.x * 28.0 + t * 3.4) * 0.65 + sin(uv.x * 46.0 - t * 2.2) * 0.35) * smoothSpec * 0.26 * intensity;
        float surf = 0.58 - bass * 0.16 - spikes;
        float fluid = smoothstep(surf + 0.025, surf - 0.02, uv.y);
        float rim = smoothstep(0.030, 0.005, abs(uv.y - surf));
        float sheen = pow(clamp(1.0 - abs(uv.y - surf) * 3.5, 0.0, 1.0), 3.0) * 0.45;
        return quadBaseBg(vec3(0.02, 0.04, 0.07)) + baseAccent * (fluid * 0.58 + sheen) + mix(baseAccent, vec3(1.0), 0.45) * rim * 1.15;
    }
    // Theme 09: 8-Bit Arcade EQ (crisp separated arcade pixel blocks + unlit slots + peak caps)
    if (uThemeIndex == 8) {
        float cols = mix(24.0, 48.0, clamp(uThemeParams.z, 0.2, 1.0));
        float rows = 12.0;
        vec2 cell = fract(vec2(uv.x * cols, (1.0 - uv.y) * rows));
        float colU = (floor(uv.x * cols) + 0.5) / cols;
        float rowIdx = floor((1.0 - uv.y) * rows);
        float rowNorm = (rowIdx + 0.5) / rows;
        float blockMask = step(0.14, cell.x) * step(cell.x, 0.86) * step(0.16, cell.y) * step(cell.y, 0.84);
        float v = clamp(spec96At(colU) * intensity, 0.0, 1.0);
        float pk = clamp(peak96At(colU) * intensity, 0.0, 1.0);
        float on = step(rowNorm, v) * blockMask;
        float pkOn = step(abs(rowNorm - pk), 0.5 / rows) * blockMask;
        vec3 tier = mix(baseAccent, mix(vec3(1.0, 0.45, 0.15), uPeakColor, smoothstep(0.65, 0.90, rowNorm)), smoothstep(0.45, 0.80, rowNorm));
        return quadBaseBg(vec3(0.03, 0.03, 0.06)) + baseAccent * blockMask * 0.08 + tier * on * 1.05 + uPeakColor * pkOn;
    }
    // Theme 10: Circular Radial Halo (128-band continuous polar orbit)
    if (uThemeIndex == 9) {
        vec2 c = (uv - 0.5) * vec2(max(uQuadAspect, 0.6), 1.0);
        float ang = (atan(c.y, c.x) + 3.14159) / 6.28318;
        float r = length(c);
        float radialAmp = mix(specAt(ang), waveAt(ang), 0.35);
        float targetR = 0.18 + radialAmp * 0.25 * intensity + bass * 0.07;
        float halo = smoothstep(0.032, 0.006, abs(r - targetR));
        float outerRing = smoothstep(0.018, 0.004, abs(r - (targetR + 0.06))) * 0.5;
        float core = smoothstep(0.14 + bass * 0.05, 0.03, r);
        return quadBaseBg(vec3(0.01, 0.04, 0.04)) + baseAccent * (halo * 1.25 + outerRing + core * 0.65);
    }
    // Theme 11: Matrix Telemetry (48 separated vertical digital rain columns driven by 96-band log FFT)
    if (uThemeIndex == 10) {
        float cols = 48.0;
        float colIdx = floor(uv.x * cols);
        float cellX = fract(uv.x * cols);
        float colMask = smoothstep(0.16, 0.28, cellX) * smoothstep(0.84, 0.72, cellX);
        float speed = 0.85 + fract(sin(colIdx * 12.9898) * 43758.5453) * 1.35;
        float offset = fract(cos(colIdx * 78.233) * 19341.12);
        float bandEnergy = spec96At((colIdx + 0.5) / cols);
        float stream = fract(uv.y * 1.65 - t * speed + offset - bandEnergy * 0.45);
        float trail = smoothstep(0.18, 0.96, stream);
        float head = smoothstep(0.92, 0.99, stream);
        float cellY = step(0.28, fract(uv.y * 18.0));
        float glyph = colMask * cellY;
        return quadBaseBg(vec3(0.01, 0.04, 0.01)) + baseAccent * glyph * (0.08 + trail * (0.45 + bandEnergy * intensity)) +
            vec3(0.85, 1.0, 0.88) * glyph * head * 0.9;
    }
    // Theme 12: Analog Saturation (128-point centered tube-drive harmonic oscilloscope + warm filament glow)
    if (uThemeIndex == 11) {
        float w = 0.5 - scopeAt(uv.x) * 0.34 * intensity;
        float harm = 0.5 - (waveAt(uv.x) - 0.3) * 0.32 * intensity;
        float core = smoothstep(0.040, 0.006, abs(uv.y - w));
        float bloom = exp(-abs(uv.y - w) * 14.0) * 0.75;
        float harmGlow = exp(-abs(uv.y - harm) * 20.0) * 0.35;
        float edgeWarm = smoothstep(0.75, 0.0, length(uv - vec2(0.5))) * (0.14 + bass * 0.16);
        return quadBaseBg(vec3(0.07, 0.03, 0.02)) + baseAccent * (core * 1.15 + bloom + harmGlow + edgeWarm);
    }
    // Theme 13: Pro RTA (calibrated dB grid + up to 96 log bars + 128-band continuous envelope spline)
    if (uThemeIndex == 12) {
        float rtaCols = mix(31.0, 96.0, smoothstep(0.25, 1.0, clamp(uThemeParams.z, 0.1, 1.0)));
        vec3 barsCol = renderBars(uv, baseAccent, rtaCols, false, false, false, false, false, false);
        float envY = 1.0 - clamp(waveAt(uv.x) * intensity, 0.0, 1.0);
        float spline = smoothstep(0.024, 0.005, abs(uv.y - envY));
        float dbGrid = smoothstep(0.014, 0.003, abs(fract(uv.y * 5.0) - 0.5)) * 0.22;
        return barsCol + baseAccent * (dbGrid + spline * 0.75);
    }
    // Theme 14: Mirrored Horizon EQ (up to 96 logarithmic bars)
    if (uThemeIndex == 13) {
        vec3 col = renderBars(uv, baseAccent, bars, true, false, false, false, false, false);
        float horizon = smoothstep(0.016, 0.003, abs(uv.y - 0.5));
        return col + baseAccent * horizon * 0.65;
    }
    // Theme 15: Hi-Fi Glass Reflection (up to 96 segmented tri-color log LEDs + mirror reflection)
    if (uThemeIndex == 14) {
        return renderBars(uv, baseAccent, bars, false, true, false, false, true, true);
    }
    // Theme 16: Stereo Twin-Deck EQ (dual L/R stereo spectrum up to 48 bars per side = 96 total)
    if (uThemeIndex == 15) {
        return renderBars(uv, baseAccent, clamp(bars * 0.5, 16.0, 48.0), false, true, false, true, false, false);
    }
    // Theme 17: Dot-Matrix LED Pill EQ (aspect-corrected circular LED pills)
    if (uThemeIndex == 16) {
        return renderBars(uv, baseAccent, mix(16.0, 48.0, clamp(uThemeParams.z, 0.1, 1.0)), false, false, true, false, false, false);
    }
    // Theme 18: 3D Perspective Prism EQ (full-bleed 3D studio floor grid + beveled 96-band sampled prism bars)
    float hor = 0.24;
    vec3 bg = quadBaseBg(vec3(0.03, 0.02, 0.07));
    if (uv.y < hor) {
        // Vanishing sky glow
        return bg + baseAccent * smoothstep(0.0, hor, uv.y) * 0.24;
    }
    float zDepth = (uv.y - hor) + 0.08;
    float px = (uv.x - 0.5) / zDepth * 0.55;
    float pz = 0.25 / zDepth + t * 0.9;
    float floorGrid = smoothstep(0.06, 0.012, min(abs(fract(px) - 0.5), abs(fract(pz) - 0.5)));
    vec3 floorCol = bg + mix(baseAccent, uGlowColor, 0.4) * floorGrid * 0.42;

    float prismScale = mix(0.68, 1.05, uv.y);
    vec2 pUv = vec2((uv.x - 0.5) / prismScale + 0.5, uv.y);
    if (pUv.x < 0.0 || pUv.x > 1.0) {
        return floorCol;
    }
    float pCols = mix(24.0, 48.0, clamp(uThemeParams.z, 0.1, 1.0));
    float cellX = fract(pUv.x * pCols);
    float colU = (floor(pUv.x * pCols) + 0.5) / pCols;
    float val = clamp(spec96At(colU) * intensity, 0.0, 1.0);
    float pk = clamp(peak96At(colU) * intensity, 0.0, 1.0);
    float y = 1.0 - uv.y;
    float bevel = mix(0.65, 1.15, 1.0 - abs(cellX - 0.5) * 2.0);
    float barMask = smoothstep(0.10, 0.20, cellX) * smoothstep(0.90, 0.80, cellX);
    float body = step(y, val) * barMask;
    float peakCap = smoothstep(0.035, 0.008, abs(y - pk)) * barMask;
    vec3 prismCol = gradBarColor(y, baseAccent) * bevel;
    return floorCol + baseAccent * barMask * 0.06 + prismCol * body + uPeakColor * peakCap;
}

void main() {
    vec2 imgUv = viewportToImageUv(effectiveUv());
    if (imgUv.x < 0.0 || imgUv.x > 1.0 || imgUv.y < 0.0 || imgUv.y > 1.0) discard;
    vec3 proj = uInvHomography * vec3(imgUv, 1.0);
    if (abs(proj.z) < 1e-5) discard;
    vec2 qUv = proj.xy / proj.z;
    if (qUv.x < 0.0 || qUv.x > 1.0 || qUv.y < 0.0 || qUv.y > 1.0) discard;

    if (uQuadMode == 6) {
        vec4 m = texture(uPinMetaTex, qUv);
        if (m.a <= 0.004) discard;
        vec3 rgb = clamp(m.rgb / m.a, 0.0, 1.0);
        fragColor = vec4(rgb, m.a * uOpacity);
        return;
    }

    // Optional CRT Curvature inside screen quads
    vec2 uv = qUv;
    if (uBypassFx < 0.5 && uFxParams.y > 0.01 && uQuadMode == 0) {
        vec2 cc = uv - 0.5;
        float dist = dot(cc, cc) * uFxParams.y * 0.45;
        uv = uv + cc * dist;
        if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
            fragColor = vec4(quadBaseBg(vec3(0.02)), uOpacity);
            return;
        }
    }

    // Optional Pixelation FX
    if (uBypassFx < 0.5 && uPixelation > 0.02) {
        float gridRes = mix(128.0, 24.0, clamp(uPixelation, 0.0, 1.0));
        uv = (floor(uv * vec2(gridRes, gridRes * 0.5)) + 0.5) / vec2(gridRes, gridRes * 0.5);
    }

    vec3 col;
    float alpha = uOpacity;
    vec3 bg = quadBaseBg(uAccentColor * 0.08);
    float qAspect = max(uQuadAspect, 0.6);

    if (uQuadMode == 1) {
        // Wave Display Quad: true time-domain scope128 + secondary harmonic wave + calibrated axis
        float sPrimary = 0.5 - scopeAt(uv.x) * 0.36 * clamp(uThemeParams.x, 0.25, 1.4);
        float sHarmonic = 0.5 - (waveAt(uv.x) - 0.32) * 0.38 * clamp(uThemeParams.x, 0.25, 1.4);
        float line = smoothstep(0.048, 0.008, abs(uv.y - sPrimary));
        float halo = exp(-abs(uv.y - sPrimary) * 14.0) * 0.45;
        float harmLine = smoothstep(0.040, 0.008, abs(uv.y - sHarmonic)) * 0.38;
        float centerAxis = smoothstep(0.018, 0.004, abs(uv.y - 0.5)) * 0.28;
        float ticks = smoothstep(0.05, 0.01, abs(fract(uv.x * 8.0) - 0.5)) * smoothstep(0.18, 0.0, abs(uv.y - 0.5)) * 0.24;
        col = bg + uAccentColor * (centerAxis + ticks + line * 1.15 + halo) + uGlowColor * harmLine;
    } else if (uQuadMode == 2) {
        // EQ Meter Quad: 24 high-res segmented LED bars sampled from 96-band log spectrum
        col = renderBars(uv, uAccentColor, 24.0, false, true, false, false, true, false);
    } else if (uQuadMode == 3 || uQuadMode == 4) {
        // Vertical (standing) opaque dark studio meter housing with bottom L/R badges, dB scale ticks, and 24 bottom-to-top LEDs
        bool isPeakMeter = (uQuadMode == 4);
        bool leftCol = uv.x < 0.5;
        vec3 housingBg = vec3(0.022, 0.028, 0.042);

        float colX = leftCol ? (uv.x / 0.5) : ((uv.x - 0.5) / 0.5);
        float meterY = 1.0 - uv.y; // 0 = bottom, 1 = top
        float badgeH = clamp(0.44 * qAspect, 0.09, 0.24);
        float barStartY = badgeH + 0.020;
        float barEndY = 0.982;

        col = housingBg;

        if (meterY < badgeH) {
            // Bottom Left/Right channel badge housing + crisp vector glyph
            vec2 bp = vec2(colX * 2.0 - 1.0, ((uv.y - (1.0 - badgeH)) / badgeH) * 2.0 - 1.0);
            float badgeBox = smoothstep(0.95, 0.88, max(abs(bp.x), abs(bp.y)));
            float chLvl = isPeakMeter
                ? (leftCol ? uStereoParams.z : uStereoParams.w)
                : (leftCol ? uStereoParams.x : uStereoParams.y);
            float glyph = channelBadgeGlyph(bp, leftCol);
            vec3 badgeBg = vec3(0.036, 0.046, 0.068) + uAccentColor * 0.04;
            vec3 glyphCol = mix(uAccentColor, vec3(1.0), 0.45 + 0.35 * clamp(chLvl, 0.0, 1.0));
            col = mix(col, badgeBg, badgeBox);
            col += glyphCol * glyph * (0.85 + 0.45 * chLvl);
        } else if (meterY >= barStartY && meterY <= barEndY) {
            float barV = clamp((meterY - barStartY) / max(barEndY - barStartY, 0.1), 0.0, 1.0);
            float segs = 24.0;
            float cellIdx = floor(barV * segs);
            float cellCenter = (cellIdx + 0.5) / segs;
            float segPhase = fract(barV * segs);
            float segY = smoothstep(0.09, 0.21, segPhase) * smoothstep(0.91, 0.79, segPhase);
            float segX = smoothstep(0.11, 0.21, colX) * smoothstep(0.89, 0.79, colX);
            float cellMask = segX * segY;
            float coreShade = 0.88 + 0.42 * smoothstep(0.5, 0.0, abs(colX - 0.5));

            vec3 tierCol = mix(uAccentColor, uPeakColor, smoothstep(0.66, 0.90, cellCenter));
            float gainDrive = clamp(0.92 + uThemeParams.x * 0.12, 0.85, 1.20);

            // Recessed LED slots so full vertical scale is always legible
            col += tierCol * cellMask * 0.15;

            if (!isPeakMeter) {
                // L/R RMS: solid vertical ballistic dB meter bar + hot top-cell halo
                float rmsLvl = clamp((leftCol ? uStereoParams.x : uStereoParams.y) * gainDrive, 0.0, 1.0);
                float lit = step(cellCenter, rmsLvl) * step(0.015, rmsLvl);
                float headGlow = exp(-abs(barV - rmsLvl) * 20.0) * segX * step(0.02, rmsLvl) * 0.42;
                col += tierCol * cellMask * lit * coreShade * 1.25 + uAccentColor * headGlow;
            } else {
                // L/R Peak: fast vertical transient level bar + bright held peak-hold cap that slowly drops
                float fastRaw = leftCol ? uStereoInstPeak.x : uStereoInstPeak.y;
                float holdRaw = leftCol ? uStereoParams.z : uStereoParams.w;
                float fastLvl = clamp(fastRaw * gainDrive, 0.0, 1.0);
                float holdLvl = clamp(max(holdRaw * gainDrive, fastLvl), 0.0, 1.0);

                float fastLit = step(cellCenter, fastLvl) * step(0.015, fastLvl);
                float peakIdx = floor(clamp(holdLvl, 0.0, 0.999) * segs);
                float isPeakCap = step(abs(cellIdx - peakIdx), 0.25) * step(0.02, holdLvl);
                float capHalo = exp(-abs(barV - holdLvl) * 26.0) * segX * step(0.02, holdLvl) * 0.55;

                vec3 capCol = mix(uPeakColor, vec3(1.0, 0.96, 0.88), 0.48);
                col += tierCol * cellMask * fastLit * coreShade * 0.96;
                col += capCol * cellMask * isPeakCap * 1.45 + uPeakColor * capHalo;
            }
        }

        // Center vertical divider with calibrated -24 / -12 / -6 / 0 dB ticks
        float divider = smoothstep(0.028, 0.006, abs(uv.x - 0.5));
        col += mix(uAccentColor, vec3(0.75, 0.82, 0.90), 0.45) * divider * 0.34;
        if (meterY >= barStartY && meterY <= barEndY && abs(uv.x - 0.5) < 0.085) {
            float barV = (meterY - barStartY) / max(barEndY - barStartY, 0.1);
            float dbTick = max(
                max(smoothstep(0.012, 0.002, abs(barV - 0.43)), smoothstep(0.012, 0.002, abs(barV - 0.71))),
                max(smoothstep(0.012, 0.002, abs(barV - 0.86)), smoothstep(0.012, 0.002, abs(barV - 0.98)))
            );
            col += mix(uAccentColor, vec3(1.0), 0.4) * dbTick * 0.42;
        }
    } else if (uQuadMode == 5) {
        // Opaque Progress Bar with 00:00----04:20 timestamps, glowing Color Lab track & brushed metallic knob
        float a = max(qAspect, 2.0);
        float desiredTileW = (0.86 * 2.0) / a;
        float tileW = clamp(desiredTileW, 0.085, 0.23);
        float tileH = clamp(tileW * a / 2.0, 0.34, 0.88);
        float padX = 0.014;

        // Solid dark obsidian background with subtle brushed horizontal grain (no transparency)
        float grain = sin(qUv.y * 54.0) * 0.004;
        col = vec3(0.020, 0.022, 0.028) + grain;

        // Left & right aspect-safe timestamp tiles from uProgressTex
        float halfH = tileH * 0.5;
        if (abs(uv.y - 0.5) <= halfH) {
            float tileV = (uv.y - (0.5 - halfH)) / tileH;
            if (uv.x >= padX && uv.x <= padX + tileW) {
                float tileU = (uv.x - padX) / tileW;
                vec4 stamp = texture(uProgressTex, vec2(tileU * 0.495, tileV));
                col = mix(col, stamp.rgb, stamp.a);
            } else if (uv.x >= (1.0 - padX - tileW) && uv.x <= (1.0 - padX)) {
                float tileU = (uv.x - (1.0 - padX - tileW)) / tileW;
                vec4 stamp = texture(uProgressTex, vec2(0.505 + tileU * 0.495, tileV));
                col = mix(col, stamp.rgb, stamp.a);
            }
        }

        // Aspect-corrected glowing groove + fill + brushed metallic circular scrubber knob
        float trackStart = padX + tileW + 0.022;
        float trackEnd = 1.0 - padX - tileW - 0.022;
        if (trackEnd > trackStart + 0.05) {
            float prog = clamp(uMotionParams.y, 0.0, 1.0);
            float knobX = mix(trackStart, trackEnd, prog);
            vec2 p = vec2(uv.x * a, uv.y);
            float trackR = 0.095;
            float knobR = 0.275;
            float aa = 0.024;

            // Unlit recessed dark groove track
            float dGroove = sdSegment(p, vec2(trackStart * a, 0.5), vec2(trackEnd * a, 0.5));
            float grooveMask = smoothstep(trackR + aa, trackR - aa, dGroove);
            float grooveEdge = smoothstep(trackR + aa * 1.4, trackR * 0.65, dGroove);
            vec3 grooveCol = vec3(0.075, 0.068, 0.062) + uAccentColor * 0.06 +
                vec3(0.03) * clamp((uv.y - 0.5) / max(trackR, 0.01), -1.0, 1.0);
            col = mix(col, grooveCol, grooveMask);
            col += vec3(0.06) * grooveEdge * 0.35;

            // Glowing Color Lab accent filled bar up to scrubber knob
            if (prog > 0.002) {
                float dFill = sdSegment(p, vec2(trackStart * a, 0.5), vec2(knobX * a, 0.5));
                float fillMask = smoothstep(trackR + aa, trackR - aa, dFill);
                float coreLine = smoothstep(trackR * 0.62, 0.0, dFill);
                float fillHalo = exp(-max(dFill - trackR * 0.45, 0.0) * 6.0) * (0.48 + 0.16 * uGlowStrength);
                vec3 hotCore = mix(uAccentColor, vec3(1.0, 0.97, 0.90), 0.72);
                vec3 fillBody = mix(uAccentColor * 0.95, hotCore, coreLine * 0.85);
                col += uAccentColor * fillHalo;
                col = mix(col, fillBody, fillMask);
            }

            // Brushed radial metallic circular knob + drop shadow + halo
            vec2 kp = p - vec2(knobX * a, 0.5);
            float dKnob = length(kp);
            float dShadow = length(kp - vec2(0.032, 0.040));
            float shadowMask = smoothstep(knobR * 1.15, knobR * 0.4, dShadow);
            col *= (1.0 - shadowMask * 0.55);

            float knobHalo = exp(-max(dKnob - knobR, 0.0) * 5.0) * (0.55 + 0.18 * uGlowStrength);
            col += mix(uAccentColor, uGlowColor, 0.25) * knobHalo;

            float knobMask = smoothstep(knobR + aa, knobR - aa, dKnob);
            if (knobMask > 0.001) {
                float kAng = atan(kp.y, kp.x);
                float sheen = 0.5 + 0.5 * cos(kAng * 2.0 + 0.85);
                float bevel = smoothstep(knobR, knobR * 0.15, dKnob);
                vec3 darkMetal = uAccentColor * 0.50;
                vec3 brightMetal = mix(uAccentColor, vec3(1.0, 0.97, 0.90), 0.72);
                vec3 knobCol = mix(darkMetal, brightMetal, sheen * 0.78 + bevel * 0.28);
                float rim = smoothstep(0.038, 0.0, abs(dKnob - knobR * 0.90));
                knobCol += vec3(0.45) * rim;
                col = mix(col, knobCol, knobMask);
            }
        }
    } else {
        col = renderMainTheme(uv);
    }

    if (uBypassFx < 0.5 && uFxParams.x > 0.01) {
        float scan = 0.5 + 0.5 * sin(qUv.y * 90.0);
        col *= mix(1.0, 0.78 + 0.22 * scan, uFxParams.x);
    }

    // Crisp metallic bezel frame on quad edges
    float edgeDistX = min(qUv.x, 1.0 - qUv.x) * max(qAspect, 1.0);
    float edgeDistY = min(qUv.y, 1.0 - qUv.y);
    float bezel = smoothstep(0.045, 0.0, min(edgeDistX, edgeDistY));
    col += mix(uAccentColor, vec3(0.75), 0.45) * bezel * (uQuadMode >= 3 ? 0.22 : 0.18);

    float edge = (uQuadMode >= 3)
        ? 1.0
        : smoothstep(0.0, 0.022, qUv.x) * smoothstep(1.0, 0.978, qUv.x) *
          smoothstep(0.0, 0.032, qUv.y) * smoothstep(1.0, 0.968, qUv.y);
    fragColor = vec4(clamp(col, 0.0, 1.0), alpha * edge);
}
"""

  const val DECAL_OVERLAY_FRAGMENT_SHADER = """#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uDecalTex;
uniform vec2 uViewSize;
uniform vec2 uImageSize;
uniform int uFramingMode;
uniform vec3 uCustomTransform;
uniform int uRotate90;
uniform float uDecalOpacity;

vec2 effectiveUv() {
    return uRotate90 == 1 ? vec2(vUv.y, 1.0 - vUv.x) : vUv;
}

vec2 effectiveViewSize() {
    return uRotate90 == 1 ? uViewSize.yx : uViewSize;
}

vec2 viewportToImageUv(vec2 screenUv) {
    vec2 vs = effectiveViewSize();
    float viewAspect = vs.x / max(vs.y, 1.0);
    float imgAspect = uImageSize.x / max(uImageSize.y, 1.0);
    vec2 centered = screenUv - 0.5;
    vec2 scaled = centered;

    if (uFramingMode == 1) {
        if (imgAspect > viewAspect) scaled.x *= viewAspect / imgAspect;
        else scaled.y *= imgAspect / viewAspect;
    } else {
        if (imgAspect > viewAspect) scaled.y *= imgAspect / viewAspect;
        else scaled.x *= viewAspect / imgAspect;
    }
    if (uFramingMode == 2) {
        scaled = (scaled / max(uCustomTransform.z, 0.4)) - uCustomTransform.xy;
    }
    return scaled + 0.5;
}

void main() {
    vec2 imgUv = viewportToImageUv(effectiveUv());
    if (imgUv.x < 0.0 || imgUv.x > 1.0 || imgUv.y < 0.0 || imgUv.y > 1.0) discard;
    vec4 decal = texture(uDecalTex, imgUv);
    if (decal.a <= 0.005) discard;
    fragColor = vec4(decal.rgb, decal.a * uDecalOpacity);
}
"""

  const val HARDWARE_PIN_OVERLAY_FRAGMENT_SHADER = """#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform vec2 uViewSize;
uniform vec2 uImageSize;
uniform int uFramingMode;
uniform vec3 uCustomTransform;
uniform int uRotate90;

uniform int uPinKind; // 0=Reel, 1=VuMeter, 2=PowerLed, 3=Notes
uniform vec4 uPinGeom; // (cx, cy, radius, param: angleRad / vuNeedle / ledPulse)
uniform float uPinOpacity;
uniform vec3 uPinColor;
uniform vec3 uGlowColor;

uniform int uNoteCount;
uniform vec4 uNotes[8];
uniform vec4 uNoteMeta[8];

vec2 effectiveUv() {
    return uRotate90 == 1 ? vec2(vUv.y, 1.0 - vUv.x) : vUv;
}

vec2 effectiveViewSize() {
    return uRotate90 == 1 ? uViewSize.yx : uViewSize;
}

vec2 viewportToImageUv(vec2 screenUv) {
    vec2 vs = effectiveViewSize();
    float viewAspect = vs.x / max(vs.y, 1.0);
    float imgAspect = uImageSize.x / max(uImageSize.y, 1.0);
    vec2 centered = screenUv - 0.5;
    vec2 scaled = centered;

    if (uFramingMode == 1) {
        if (imgAspect > viewAspect) scaled.x *= viewAspect / imgAspect;
        else scaled.y *= imgAspect / viewAspect;
    } else {
        if (imgAspect > viewAspect) scaled.y *= imgAspect / viewAspect;
        else scaled.x *= viewAspect / imgAspect;
    }
    if (uFramingMode == 2) {
        scaled = (scaled / max(uCustomTransform.z, 0.4)) - uCustomTransform.xy;
    }
    return scaled + 0.5;
}

float aaWidth(float pxStep, float fallback) {
    return max(pxStep, fallback);
}

float sdSegment(vec2 p, vec2 a, vec2 b) {
    vec2 pa = p - a;
    vec2 ba = b - a;
    float h = clamp(dot(pa, ba) / max(dot(ba, ba), 1e-5), 0.0, 1.0);
    return length(pa - ba * h);
}

void main() {
    if (uPinOpacity <= 0.01) discard;
    vec2 eUv = effectiveUv();
    vec2 eView = effectiveViewSize();
    vec2 imgUv = viewportToImageUv(eUv);
    if (imgUv.x < 0.0 || imgUv.x > 1.0 || imgUv.y < 0.0 || imgUv.y > 1.0) discard;

    float aspect = uImageSize.x / max(uImageSize.y, 1.0);
    float pxStep = 1.25 / max(min(eView.x, eView.y), 64.0);

    // Premultiplied alpha accumulator (GL_ONE, GL_ONE_MINUS_SRC_ALPHA):
    // outRgb = premulRgb + additiveGlow, outA = coverageAlpha
    vec3 outRgb = vec3(0.0);
    float outA = 0.0;

    if (uPinKind == 0) {
        vec2 d = vec2((imgUv.x - uPinGeom.x) * aspect, imgUv.y - uPinGeom.y);
        float dist = length(d);
        float rad = max(uPinGeom.z, 0.008);
        if (dist >= rad * 1.18) discard;
        float fw = aaWidth(pxStep, rad * 0.03);
        float ang = atan(d.y, d.x) + uPinGeom.w;

        float outerRim = smoothstep(rad * 0.08 + fw, 0.0, abs(dist - rad * 0.98));
        float innerHub = smoothstep(rad * 0.07 + fw, 0.0, abs(dist - rad * 0.42));
        float discMask = smoothstep(rad * 0.98, rad * 0.90, dist);
        float teethBand = smoothstep(rad * 0.24, rad * 0.30, dist) * smoothstep(rad * 0.46, rad * 0.40, dist);
        float teeth = smoothstep(0.35, 0.85, cos(ang * 6.0)) * teethBand;
        float spokeBand = smoothstep(rad * 0.42, rad * 0.48, dist) * smoothstep(rad * 0.94, rad * 0.88, dist);
        float spokes = smoothstep(0.68, 0.94, cos(ang * 3.0)) * spokeBand;
        float spindle = smoothstep(rad * 0.24 + fw, rad * 0.16, dist);
        float glint = smoothstep(rad * 0.11, 0.0, length(d - vec2(-rad * 0.07, -rad * 0.07)));

        float discA = discMask * 0.48 * uPinOpacity;
        outRgb = vec3(0.03, 0.04, 0.06) * discA;
        outA = discA;

        vec3 metalCol = mix(vec3(0.75, 0.80, 0.88), uPinColor, 0.55);
        float hubA = clamp((innerHub * 0.72 + spindle * 0.65) * uPinOpacity, 0.0, 1.0);
        outRgb = outRgb * (1.0 - hubA) + metalCol * hubA;
        outA = outA + hubA * (1.0 - outA);

        outRgb += uPinColor * (spokes * 0.88 + teeth * 0.95 + outerRim * 0.55) * uPinOpacity;
        outRgb += vec3(0.95) * glint * 0.55 * uPinOpacity;
    } else if (uPinKind == 1) {
        float rad = max(uPinGeom.z, 0.012);
        vec2 winDelta = vec2((imgUv.x - uPinGeom.x) * aspect, imgUv.y - uPinGeom.y);
        float winDist = length(winDelta);
        if (winDist >= rad * 1.25) discard;
        float fw = aaWidth(pxStep, rad * 0.025);

        float windowMask = smoothstep(rad * 1.04 + fw, rad * 0.98, winDist);
        float bezelMask = smoothstep(rad * 0.07 + fw, 0.0, abs(winDist - rad * 1.02));
        vec3 dialBg = vec3(0.08, 0.06, 0.04) + uPinColor * (0.16 + 0.14 * clamp(uPinGeom.w, 0.0, 1.0));
        float winA = windowMask * 0.56 * uPinOpacity;
        outRgb = dialBg * winA;
        outA = winA;

        float bezA = bezelMask * 0.78 * uPinOpacity;
        vec3 bezCol = vec3(0.55, 0.60, 0.68) + uPinColor * 0.25;
        outRgb = outRgb * (1.0 - bezA) + bezCol * bezA;
        outA = outA + bezA * (1.0 - outA);

        vec2 pivot = vec2(uPinGeom.x, uPinGeom.y + rad * 0.44);
        vec2 d = vec2((imgUv.x - pivot.x) * aspect, imgUv.y - pivot.y);
        float rPiv = length(d);
        float relAngle = atan(d.y, d.x) + 1.5708;
        float sweepLimit = 0.72;
        float inArc = step(abs(relAngle), sweepLimit);
        float arcR = rad * 1.02;
        float arcLine = smoothstep(rad * 0.032 + fw, 0.0, abs(rPiv - arcR)) * inArc;
        float tickPhase = abs(fract((relAngle + sweepLimit) / (2.0 * sweepLimit) * 8.0 + 0.5) - 0.5);
        float tickRadial = step(arcR - rad * 0.09, rPiv) * step(rPiv, arcR + rad * 0.09);
        float ticks = smoothstep(0.14, 0.03, tickPhase) * tickRadial * inArc;
        vec3 scaleCol = relAngle > 0.24 ? vec3(1.0, 0.25, 0.28) : mix(vec3(0.95, 0.92, 0.85), uPinColor, 0.55);
        outRgb += scaleCol * (arcLine * 0.78 + ticks * 0.92) * uPinOpacity;

        float needleAngle = mix(-0.68, 0.68, clamp(uPinGeom.w, 0.0, 1.0)) - 1.5708;
        vec2 nDir = vec2(cos(needleAngle), sin(needleAngle));
        float nLen = rad * 1.18;

        vec2 dSh = d - vec2(rad * 0.03, rad * 0.04);
        float projSh = dot(dSh, nDir);
        float perpSh = length(dSh - nDir * clamp(projSh, 0.0, nLen));
        float shadowMask = smoothstep(rad * 0.055, rad * 0.015, perpSh) * step(0.0, projSh) * step(projSh, nLen);
        float shA = shadowMask * 0.42 * uPinOpacity;
        outRgb *= (1.0 - shA);
        outA = outA + shA * (1.0 - outA);

        float proj = dot(d, nDir);
        float perp = length(d - nDir * clamp(proj, 0.0, nLen));
        float halfW = mix(rad * 0.042, rad * 0.018, clamp(proj / nLen, 0.0, 1.0));
        float needleMask = smoothstep(halfW + fw, halfW * 0.25, perp) * step(0.0, proj) * step(proj, nLen);
        vec3 needleCol = mix(vec3(1.0, 0.36, 0.20), uPinColor, 0.30);
        float ndA = needleMask * 0.96 * uPinOpacity;
        outRgb = outRgb * (1.0 - ndA) + needleCol * ndA;
        outA = outA + ndA * (1.0 - outA);

        float cap = smoothstep(rad * 0.14 + fw, rad * 0.08, rPiv);
        float capA = cap * 0.95 * uPinOpacity;
        vec3 capCol = vec3(0.22, 0.25, 0.30) + uPinColor * 0.2;
        outRgb = outRgb * (1.0 - capA) + capCol * capA;
        outA = outA + capA * (1.0 - outA);
    } else if (uPinKind == 2) {
        vec2 d = vec2((imgUv.x - uPinGeom.x) * aspect, imgUv.y - uPinGeom.y);
        float dist = length(d);
        float rad = max(uPinGeom.z, 0.006);
        if (dist >= rad * 3.0) discard;
        float fw = aaWidth(pxStep, rad * 0.04);
        float intensity = 0.42 + 0.95 * clamp(uPinGeom.w, 0.0, 1.2);
        float bezel = smoothstep(rad * 0.14 + fw, 0.0, abs(dist - rad * 0.72));
        float core = smoothstep(rad * 0.56 + fw, rad * 0.26, dist);
        float hotCenter = smoothstep(rad * 0.34, 0.0, dist);
        float spec = smoothstep(rad * 0.18, 0.02, length(d - vec2(-rad * 0.16, -rad * 0.16)));
        float halo = exp(-pow(dist / (rad * 1.35), 2.0)) * intensity;

        float bezA = bezel * 0.85 * uPinOpacity;
        outRgb = vec3(0.20, 0.23, 0.28) * bezA;
        outA = bezA;

        float coreA = core * 0.9 * uPinOpacity;
        vec3 coreCol = uPinColor * (0.85 + 0.35 * uPinGeom.w);
        outRgb = outRgb * (1.0 - coreA) + coreCol * coreA;
        outA = outA + coreA * (1.0 - outA);

        outRgb += (uPinColor * halo * 0.72 + vec3(1.0) * (hotCenter * 0.45 * intensity + spec * 0.65)) * uPinOpacity;
    } else {
        for (int i = 0; i < 8; i++) {
            if (i >= uNoteCount) break;
            vec4 nt = uNotes[i];
            if (nt.w <= 0.01) continue;
            vec4 meta = uNoteMeta[i];
            float rot = meta.x;
            float cR = cos(rot);
            float sR = sin(rot);
            vec2 rawD = vec2((imgUv.x - nt.x) * aspect, imgUv.y - nt.y) / max(nt.z, 0.01);
            vec2 d = vec2(cR * rawD.x - sR * rawD.y, sR * rawD.x + cR * rawD.y);
            if (dot(d, d) > 3.6) continue;
            float fw = clamp(pxStep / max(nt.z, 0.01) * 1.15, 0.03, 0.14);
            float noteShape = 0.0;
            float aura = 0.0;

            if (meta.y < 0.5) {
                vec2 hc = d - vec2(-0.18, 0.28);
                float hLen = length(vec2(hc.x * 0.92 + hc.y * 0.32, hc.y * 1.18 - hc.x * 0.22));
                float head = smoothstep(0.29 + fw, 0.27 - fw, hLen);
                float stemD = sdSegment(d, vec2(0.06, 0.26), vec2(0.06, -0.58));
                float stem = smoothstep(0.068 + fw, 0.052 - fw, stemD);
                float flagD = sdSegment(d, vec2(0.06, -0.58), vec2(0.46, -0.34));
                float flag2D = sdSegment(d, vec2(0.46, -0.34), vec2(0.36, -0.10));
                float flag = smoothstep(0.072 + fw, 0.052 - fw, min(flagD, flag2D));
                noteShape = clamp(max(head, max(stem, flag)), 0.0, 1.0);
                aura = exp(-min(hLen, stemD * 1.4) * 3.2) * 0.45;
            } else {
                vec2 h1c = d - vec2(-0.34, 0.32);
                vec2 h2c = d - vec2(0.28, 0.22);
                float h1Len = length(vec2(h1c.x * 0.95 + h1c.y * 0.28, h1c.y * 1.2 - h1c.x * 0.2));
                float h2Len = length(vec2(h2c.x * 0.95 + h2c.y * 0.28, h2c.y * 1.2 - h2c.x * 0.2));
                float heads = max(smoothstep(0.25 + fw, 0.23 - fw, h1Len), smoothstep(0.25 + fw, 0.23 - fw, h2Len));
                float s1 = sdSegment(d, vec2(-0.14, 0.30), vec2(-0.14, -0.46));
                float s2 = sdSegment(d, vec2(0.48, 0.20), vec2(0.48, -0.56));
                float beam = sdSegment(d, vec2(-0.15, -0.46), vec2(0.49, -0.56));
                float stems = smoothstep(0.062 + fw, 0.048 - fw, min(s1, s2));
                float beamMask = smoothstep(0.095 + fw, 0.075 - fw, beam);
                noteShape = clamp(max(heads, max(stems, beamMask)), 0.0, 1.0);
                aura = exp(-min(min(h1Len, h2Len), beam * 1.5) * 3.0) * 0.45;
            }

            vec3 nCol = mix(uPinColor, uGlowColor, 0.22);
            float nCov = clamp(noteShape * nt.w * 0.85, 0.0, 1.0);
            outRgb = outRgb * (1.0 - nCov) + nCol * noteShape * (0.95 + 0.25 * meta.z) * nt.w + nCol * aura * nt.w;
            outA = outA + nCov * (1.0 - outA);
        }
    }

    if (outA <= 0.002 && max(outRgb.r, max(outRgb.g, outRgb.b)) <= 0.002) discard;
    fragColor = vec4(clamp(outRgb, 0.0, 1.0), clamp(outA, 0.0, 1.0));
}
"""
}
