package com.example.engine3d

import android.opengl.GLES30
import android.util.Log

/**
 * Compiles and manages the GLSL ES 3.00 shader programs for the unified True-3D Paper Studio engine:
 * 1. BackdropShader: smooth studio vertical gradient (Slate-Lavender <-> Twilight Navy)
 * 2. StudioMeshShader: studio key light + hemisphere ambient fill + double-sided gl_FrontFacing textures
 *    + procedural cloth micro-weave + dynamic Gutter AO + SDF rounded corners + multi-select border
 * 3. SoftShadowShader: smooth analytical Gaussian rounded-rect drop shadow plane
 */
internal interface GlShaderOps {
    fun createShader(type: Int): Int
    fun shaderSource(shader: Int, source: String)
    fun compileShader(shader: Int)
    fun getShaderCompileStatus(shader: Int): Int
    fun getShaderInfoLog(shader: Int): String
    fun deleteShader(shader: Int)
    fun createProgram(): Int
    fun attachShader(program: Int, shader: Int)
    fun linkProgram(program: Int)
    fun getProgramLinkStatus(program: Int): Int
    fun getProgramInfoLog(program: Int): String
    fun deleteProgram(program: Int)
    fun getUniformLocation(program: Int, name: String): Int
}

internal object AndroidGlShaderOps : GlShaderOps {
    override fun createShader(type: Int): Int = GLES30.glCreateShader(type)

    override fun shaderSource(shader: Int, source: String) {
        GLES30.glShaderSource(shader, source)
    }

    override fun compileShader(shader: Int) {
        GLES30.glCompileShader(shader)
    }

    override fun getShaderCompileStatus(shader: Int): Int {
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        return status[0]
    }

    override fun getShaderInfoLog(shader: Int): String = GLES30.glGetShaderInfoLog(shader)

    override fun deleteShader(shader: Int) {
        GLES30.glDeleteShader(shader)
    }

    override fun createProgram(): Int = GLES30.glCreateProgram()

    override fun attachShader(program: Int, shader: Int) {
        GLES30.glAttachShader(program, shader)
    }

    override fun linkProgram(program: Int) {
        GLES30.glLinkProgram(program)
    }

    override fun getProgramLinkStatus(program: Int): Int {
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        return status[0]
    }

    override fun getProgramInfoLog(program: Int): String = GLES30.glGetProgramInfoLog(program)

    override fun deleteProgram(program: Int) {
        GLES30.glDeleteProgram(program)
    }

    override fun getUniformLocation(program: Int, name: String): Int =
        GLES30.glGetUniformLocation(program, name)
}

class GlShaderPrograms internal constructor(
    private val glOps: GlShaderOps
) {
    constructor() : this(AndroidGlShaderOps)

    var backdropProgram: Int = 0
        private set
    var studioProgram: Int = 0
        private set
    var shadowProgram: Int = 0
        private set

    // Backdrop uniforms
    var uBgTopColor = -1
    var uBgMidColor = -1
    var uBgBotColor = -1

    // Studio mesh uniforms
    var uMvpMatrix = -1
    var uModelMatrix = -1
    var uNormalMatrix = -1
    var uFrontTex = -1
    var uBackTex = -1
    var uUseBackTex = -1
    var uAlpha = -1
    var uMaterialType = -1   // 0 = matte paper, 1 = cloth cover, 2 = paper block edge
    var uGutterStrength = -1 // 0..1 dynamic crease/gutter ambient occlusion
    var uCornerRadius = -1   // normalized height corner radius (0 = sharp)
    var uCornerAspect = -1   // card width / height aspect ratio so SDF corners stay strictly circular
    var uLeftRoundFactor = -1 // 0 = sharp left spine, 1 = rounded all 4 corners, 2 = sharp right spine (continuous in [0,2])
    var uSelectedBorder = -1 // 0..1 bright green border highlight for grid multi-select
    var uTintColor = -1      // multiplicative / fallback tint
    var uFrontUvRect = -1    // vec4(offsetX, offsetY, scaleX, scaleY)
    var uBackUvRect = -1     // vec4(offsetX, offsetY, scaleX, scaleY)
    var uWingShadow = -1     // 0..1 accordion wing inter-card separation shadow & outer-edge paper highlight

    // Soft shadow uniforms
    var uShadowMvp = -1
    var uShadowAlpha = -1
    var uShadowSoftness = -1
    var uShadowCorner = -1

    fun init(): Boolean {
        release()

        val linkedBackdrop = linkProgram(BACKDROP_VERT, BACKDROP_FRAG)
        if (linkedBackdrop == 0) {
            release()
            return false
        }
        backdropProgram = linkedBackdrop

        val linkedStudio = linkProgram(STUDIO_VERT, STUDIO_FRAG)
        if (linkedStudio == 0) {
            release()
            return false
        }
        studioProgram = linkedStudio

        val linkedShadow = linkProgram(SHADOW_VERT, SHADOW_FRAG)
        if (linkedShadow == 0) {
            release()
            return false
        }
        shadowProgram = linkedShadow

        uBgTopColor = glOps.getUniformLocation(backdropProgram, "uTopColor")
        uBgMidColor = glOps.getUniformLocation(backdropProgram, "uMidColor")
        uBgBotColor = glOps.getUniformLocation(backdropProgram, "uBotColor")

        uMvpMatrix = glOps.getUniformLocation(studioProgram, "uMvpMatrix")
        uModelMatrix = glOps.getUniformLocation(studioProgram, "uModelMatrix")
        uNormalMatrix = glOps.getUniformLocation(studioProgram, "uNormalMatrix")
        uFrontTex = glOps.getUniformLocation(studioProgram, "uFrontTex")
        uBackTex = glOps.getUniformLocation(studioProgram, "uBackTex")
        uUseBackTex = glOps.getUniformLocation(studioProgram, "uUseBackTex")
        uAlpha = glOps.getUniformLocation(studioProgram, "uAlpha")
        uMaterialType = glOps.getUniformLocation(studioProgram, "uMaterialType")
        uGutterStrength = glOps.getUniformLocation(studioProgram, "uGutterStrength")
        uCornerRadius = glOps.getUniformLocation(studioProgram, "uCornerRadius")
        uCornerAspect = glOps.getUniformLocation(studioProgram, "uCornerAspect")
        uLeftRoundFactor = glOps.getUniformLocation(studioProgram, "uLeftRoundFactor")
        uSelectedBorder = glOps.getUniformLocation(studioProgram, "uSelectedBorder")
        uTintColor = glOps.getUniformLocation(studioProgram, "uTintColor")
        uFrontUvRect = glOps.getUniformLocation(studioProgram, "uFrontUvRect")
        uBackUvRect = glOps.getUniformLocation(studioProgram, "uBackUvRect")
        uWingShadow = glOps.getUniformLocation(studioProgram, "uWingShadow")

        uShadowMvp = glOps.getUniformLocation(shadowProgram, "uMvpMatrix")
        uShadowAlpha = glOps.getUniformLocation(shadowProgram, "uShadowAlpha")
        uShadowSoftness = glOps.getUniformLocation(shadowProgram, "uSoftness")
        uShadowCorner = glOps.getUniformLocation(shadowProgram, "uCornerRadius")
        return true
    }

    fun release() {
        if (backdropProgram != 0) glOps.deleteProgram(backdropProgram)
        if (studioProgram != 0) glOps.deleteProgram(studioProgram)
        if (shadowProgram != 0) glOps.deleteProgram(shadowProgram)
        backdropProgram = 0
        studioProgram = 0
        shadowProgram = 0
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = glOps.createShader(type)
        if (shader == 0) {
            Log.e(TAG, "Failed to create shader handle for type=$type")
            return 0
        }
        glOps.shaderSource(shader, src)
        glOps.compileShader(shader)
        if (glOps.getShaderCompileStatus(shader) == 0) {
            val log = glOps.getShaderInfoLog(shader)
            Log.e(TAG, "Shader compile error: $log")
            glOps.deleteShader(shader)
            return 0
        }
        return shader
    }

    private fun linkProgram(vertSrc: String, fragSrc: String): Int {
        val v = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        if (v == 0) return 0
        val f = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        if (f == 0) {
            glOps.deleteShader(v)
            return 0
        }
        val prog = glOps.createProgram()
        if (prog == 0) {
            glOps.deleteShader(v)
            glOps.deleteShader(f)
            Log.e(TAG, "Failed to create shader program handle")
            return 0
        }
        glOps.attachShader(prog, v)
        glOps.attachShader(prog, f)
        glOps.linkProgram(prog)
        val linkStatus = glOps.getProgramLinkStatus(prog)
        glOps.deleteShader(v)
        glOps.deleteShader(f)
        if (linkStatus == 0) {
            Log.e(TAG, "Program link error: ${glOps.getProgramInfoLog(prog)}")
            glOps.deleteProgram(prog)
            return 0
        }
        return prog
    }

    companion object {
        private const val TAG = "GlShaderPrograms"

        private val BACKDROP_VERT = """
            #version 300 es
            layout(location = 0) in vec2 aPos;
            out vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.999, 1.0);
            }
        """.trimIndent()

        private val BACKDROP_FRAG = """
            #version 300 es
            precision mediump float;
            in vec2 vUv;
            uniform vec3 uTopColor;
            uniform vec3 uMidColor;
            uniform vec3 uBotColor;
            out vec4 fragColor;
            void main() {
                float y = 1.0 - vUv.y;
                vec3 col = y < 0.5
                    ? mix(uTopColor, uMidColor, y * 2.0)
                    : mix(uMidColor, uBotColor, (y - 0.5) * 2.0);
                // Soft overhead studio spotlight radial warmth
                vec2 centerDelta = (vUv - vec2(0.5, 0.56)) * vec2(1.0, 1.25);
                float vignette = 1.0 - dot(centerDelta, centerDelta) * 0.22;
                fragColor = vec4(col * clamp(vignette, 0.84, 1.04), 1.0);
            }
        """.trimIndent()

        internal val STUDIO_VERT = """
            #version 300 es
            layout(location = 0) in vec3 aPos;
            layout(location = 1) in vec3 aNormal;
            layout(location = 2) in vec2 aUv;

            uniform mat4 uMvpMatrix;
            uniform mat4 uModelMatrix;
            uniform mat3 uNormalMatrix;

            out vec3 vWorldNormal;
            out vec2 vUv;
            out vec3 vWorldPos;

            void main() {
                vec4 worldPos = uModelMatrix * vec4(aPos, 1.0);
                vWorldPos = worldPos.xyz;
                vWorldNormal = normalize(uNormalMatrix * aNormal);
                vUv = aUv;
                gl_Position = uMvpMatrix * vec4(aPos, 1.0);
            }
        """.trimIndent()

        private val STUDIO_FRAG = """
            #version 300 es
            precision highp float;

            in vec3 vWorldNormal;
            in vec2 vUv;
            in vec3 vWorldPos;

            uniform sampler2D uFrontTex;
            uniform sampler2D uBackTex;
            uniform int uUseBackTex;
            uniform float uAlpha;
            uniform int uMaterialType;
            uniform float uGutterStrength;
            uniform float uCornerRadius;
            uniform float uCornerAspect;
            uniform float uLeftRoundFactor;
            uniform float uSelectedBorder;
            uniform vec3 uTintColor;
            uniform vec4 uFrontUvRect;
            uniform vec4 uBackUvRect;
            uniform float uWingShadow;

            out vec4 fragColor;

            float sdRoundedBox(vec2 p, vec2 b, vec4 r) {
                r.xy = (p.x > 0.0) ? r.xy : r.zw;
                r.x  = (p.y > 0.0) ? r.x  : r.y;
                vec2 q = abs(p) - b + r.x;
                return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
            }

            void main() {
                float cornerAlpha = 1.0;
                float borderMask = 0.0;
                // uLeftRoundFactor encodes continuous edge mode in [0, 2]:
                //  1.0 -> All 4 corners rounded (standalone grid card / full spread)
                //  0.0 -> Left edge (vUv.x == 0) is straight airtight spine (right leaf / right wing)
                //  2.0 -> Right edge (vUv.x == 1) is straight airtight spine (left leaf / left wing)
                if (uCornerRadius > 0.0005) {
                    float aspect = max(uCornerAspect, 0.25);
                    vec2 p = vec2((vUv.x - 0.5) * aspect, vUv.y - 0.5);
                    float fwX = max(fwidth(vUv.x) * aspect, 0.0020);
                    float fwY = max(fwidth(vUv.y), 0.0020);
                    float aa = max(max(fwX, fwY) * 1.15, 0.0028);

                    float leftScale = clamp(uLeftRoundFactor, 0.0, 1.0);
                    float rightScale = clamp(2.0 - uLeftRoundFactor, 0.0, 1.0);

                    // Inset outer non-spine edges by 1.35*aa so alpha fades cleanly to 0 strictly INSIDE
                    // the triangle boundary (eliminates 100% of jagged silhouette stairs even at 0x MSAA!),
                    // while keeping straight spine seams completely un-inset so left & right halves weld airtight!
                    float insetLeft = smoothstep(0.0, 0.20, leftScale) * aa * 1.35;
                    float insetRight = smoothstep(0.0, 0.20, rightScale) * aa * 1.35;
                    float insetY = aa * 1.35;

                    float halfW = 0.5 * aspect - 0.5 * (insetLeft + insetRight);
                    float shiftX = 0.5 * (insetLeft - insetRight);
                    vec2 qCenter = vec2(p.x - shiftX, p.y);
                    vec2 boxHalf = vec2(max(halfW, 0.01), 0.5 - insetY);

                    float rRight = max(uCornerRadius * rightScale, 0.0001);
                    float rLeft = max(uCornerRadius * leftScale, 0.0001);
                    float dist = sdRoundedBox(qCenter, boxHalf, vec4(rRight, rRight, rLeft, rLeft));

                    // Do not fade alpha across a straight spine seam so left+right leaves weld invisibly!
                    bool onSpineEdge = (leftScale < 0.05 && vUv.x < (aa / aspect) * 2.5) ||
                                       (rightScale < 0.05 && vUv.x > 1.0 - (aa / aspect) * 2.5);
                    if (!onSpineEdge) {
                        cornerAlpha = 1.0 - smoothstep(-aa * 0.85, aa * 0.85, dist);
                        if (cornerAlpha < 0.01) discard;
                    }
                    if (uSelectedBorder > 0.01) {
                        borderMask = smoothstep(-0.022, -0.014, dist) * uSelectedBorder;
                    }
                }

                // Double-sided texture lookup via gl_FrontFacing with sub-rect UV mapping
                bool front = gl_FrontFacing;
                vec2 localUv = front ? vUv : vec2(1.0 - vUv.x, vUv.y);
                vec4 uvRect = (!front && uUseBackTex == 1) ? uBackUvRect : uFrontUvRect;
                vec2 sampleUv = uvRect.xy + localUv * uvRect.zw;
                vec4 texCol = (!front && uUseBackTex == 1)
                    ? texture(uBackTex, sampleUv)
                    : texture(uFrontTex, sampleUv);

                // Material 3: Unlit crisp 3D-pinned UI badge (zero frame lag / zero lighting distortion)
                if (uMaterialType == 3) {
                    float ba = texCol.a * uAlpha;
                    if (ba < 0.01) discard;
                    fragColor = vec4(texCol.rgb * uTintColor, ba);
                    return;
                }

                vec3 albedo = texCol.rgb * uTintColor;
                vec3 N = normalize(front ? vWorldNormal : -vWorldNormal);

                // Subtle woven fabric normal perturbation for cloth covers (materialType == 1)
                if (uMaterialType == 1) {
                    float weaveX = sin(vUv.x * 260.0) * 0.025;
                    float weaveY = sin(vUv.y * 340.0) * 0.025;
                    N = normalize(N + vec3(weaveX, weaveY, 0.0));
                }

                // Studio lighting: directional top-left key + soft opposite fill so standing 3D turning leaves
                // show authentic sculptural light-to-shadow gradation without ever blacking out at 90 deg
                vec3 keyDir = normalize(vec3(-0.30, 0.38, 0.87));
                vec3 fillDir = normalize(vec3(0.48, 0.16, 0.86));

                // Sculpted wrapped diffuse preserves luminous matte cotton paper while modeling V-fold angle
                float keyWrap = clamp((dot(N, keyDir) + 0.54) / 1.54, 0.0, 1.0);
                float fillWrap = clamp((dot(N, fillDir) + 0.62) / 1.62, 0.0, 1.0);

                // Warm studio hemisphere ambient floor
                vec3 hemi = mix(vec3(0.83, 0.83, 0.87), vec3(1.03, 1.01, 0.99), N.y * 0.5 + 0.5);

                // Ultra-restrained matte specular (paper roughness ~0.92, cloth ~0.85, paper fore-edge crisp sheen)
                vec3 viewDir = normalize(vec3(0.0, 0.0, 1.0));
                vec3 halfVec = normalize(keyDir + viewDir);
                float specPower = (uMaterialType == 1) ? 18.0 : ((uMaterialType == 2) ? 22.0 : 12.0);
                float specStrength = (uMaterialType == 1) ? 0.055 : ((uMaterialType == 2) ? 0.085 : 0.025);
                float spec = pow(max(dot(N, halfVec), 0.0), specPower) * specStrength;

                vec3 lit = albedo * (hemi * 0.50 + vec3(0.39) * keyWrap + vec3(0.15) * fillWrap) + vec3(spec);

                // Subtle warm rim sheen on extruded cream paper edges & accordion cardstock side rims
                if (uMaterialType == 2) {
                    float rimFresnel = pow(1.0 - abs(dot(N, viewDir)), 1.6);
                    lit += vec3(0.075, 0.072, 0.064) * rimFresnel;
                }

                // Dynamic Spine / Gutter Ambient Occlusion (soft, broad warm-paper V-crease shading)
                if (uGutterStrength > 0.001) {
                    float gutterDist;
                    if (uLeftRoundFactor > 1.5) {
                        gutterDist = 1.0 - vUv.x;        // Left leaf: spine at right edge (vUv.x = 1)
                    } else if (uLeftRoundFactor < 0.5) {
                        gutterDist = vUv.x;              // Right / curling leaf: spine at left edge (vUv.x = 0)
                    } else {
                        gutterDist = abs(vUv.x - 0.5) * 2.0; // Full-spread card: spine at center (vUv.x = 0.5)
                    }
                    // Wide, airy two-band crease falloff with warm-gray paper tint (zero harsh black seam)
                    float innerFold = smoothstep(0.0, 0.11, gutterDist);
                    float broadFold = smoothstep(0.0, 0.38, gutterDist);
                    float shadowMask = 1.0 - mix(innerFold, broadFold, 0.68);
                    float strength = clamp(uGutterStrength, 0.0, 1.0);
                    vec3 warmCreaseTint = lit * vec3(0.72, 0.705, 0.68);
                    lit = mix(lit, warmCreaseTint, shadowMask * strength * 0.78);
                }

                // Concertina Wing Separation Shadow & Outer Cardstock Rim Highlight:
                // Casts a soft contact shadow from the overlapping card in front onto the exposed strip of each wing,
                // while adding a crisp warm-white paper edge highlight along the outer perimeter!
                if (uWingShadow > 0.001) {
                    // outerDist = 0 at the visible outer edge of the wing, increasing inward toward the overlapping card
                    float outerDist = (uLeftRoundFactor > 1.5) ? vUv.x : (1.0 - vUv.x);
                    // Exposed strip is roughly outerDist in [0.0..0.18]; shadow deepens softly inward under the front card
                    float contactShadow = smoothstep(0.012, 0.185, outerDist);
                    float wingAo = 1.0 - contactShadow * (0.34 * clamp(uWingShadow, 0.0, 1.2));
                    lit *= wingAo;
                    // Crisp subtle paper-edge highlight right along the outer cardstock lip
                    float edgeHighlight = (1.0 - smoothstep(0.0, 0.026, outerDist)) * clamp(uWingShadow, 0.0, 1.0);
                    lit = mix(lit, vec3(0.995, 0.990, 0.975), edgeHighlight * 0.36);
                }

                // Multi-select bright green border highlight (#34C759)
                if (borderMask > 0.01) {
                    lit = mix(lit, vec3(0.204, 0.780, 0.349), clamp(borderMask, 0.0, 1.0));
                }

                fragColor = vec4(lit, texCol.a * cornerAlpha * uAlpha);
            }
        """.trimIndent()

        private val SHADOW_VERT = """
            #version 300 es
            layout(location = 0) in vec3 aPos;
            layout(location = 1) in vec3 aNormal;
            layout(location = 2) in vec2 aUv;
            uniform mat4 uMvpMatrix;
            out vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = uMvpMatrix * vec4(aPos, 1.0);
            }
        """.trimIndent()

        private val SHADOW_FRAG = """
            #version 300 es
            precision mediump float;
            in vec2 vUv;
            uniform float uShadowAlpha;
            uniform float uSoftness;
            uniform float uCornerRadius;
            out vec4 fragColor;

            float sdBox(vec2 p, vec2 b, float r) {
                vec2 q = abs(p) - b + vec2(r);
                return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
            }

            void main() {
                vec2 p = vUv - vec2(0.5);
                // Dynamically inset core half-size by softness so falloff ALWAYS hits 0.0 strictly inside |p| < 0.492
                // guaranteeing ZERO hard rectangular shadow clipping anywhere in the 3D scene!
                float soft = clamp(uSoftness, 0.04, 0.42);
                vec2 coreHalf = vec2(max(0.05, 0.492 - soft));
                float r = min(uCornerRadius, coreHalf.x * 0.90);
                float d = sdBox(p, coreHalf, r);
                float t = clamp(d / soft, 0.0, 1.0);
                float outer = (1.0 - t) * (1.0 - t) * (1.0 - 0.25 * t);
                float core = 1.0 - smoothstep(-0.02, soft * 0.42, d);
                float a = (outer * 0.62 + core * 0.38) * uShadowAlpha;
                if (a < 0.002) discard;
                fragColor = vec4(0.05, 0.06, 0.12, a);
            }
        """.trimIndent()
    }
}
