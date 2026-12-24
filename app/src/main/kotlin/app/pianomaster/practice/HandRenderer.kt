package app.pianomaster.practice

import android.content.Context
import android.opengl.GLES30.*
import android.util.Log
import app.pianomaster.score.Hand
import app.pianomaster.score.hand.HandPerformer
import app.pianomaster.score.hand.HandPose
import app.pianomaster.score.hand.HandShape
import app.pianomaster.score.hand.Q
import app.pianomaster.score.hand.V3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.tan
import app.pianomaster.score.t

/** 看手的角度。[dir] 是注视点到相机的方向，[at] 是相对两手中间的注视点，[fov] 是镜头张角。与 Mac 端相同。 */
enum class HandAngle(private val zh: String, val dir: V3, val at: V3, val fov: Double) {
    PLAYER("弹琴者", V3(0.0, 0.80, 0.74), V3(0.0, 14.0, -66.0), 32.0),
    TOP("俯视", V3(0.0, 1.0, 0.16), V3(0.0, 10.0, -64.0), 26.0),
    SIDE("侧面", V3(-0.90, 0.36, 0.52), V3(0.0, 22.0, -66.0), 24.0);

    val label get() = t(zh)

    /** 编号贴在手指的哪里：从身后看，指尖常被自己的手指挡住，贴在中间一节上。[j] 是这根手指的四个关节。 */
    fun spot(j: Array<V3>, finger: Int): V3 = (if (this == PLAYER && finger > 0) j[1] * 0.45 + j[2] * 0.55 else j[3] * 0.45 + j[2] * 0.55) + V3(0.0, 9.0, 0.0)
}

/** 手和琴键的尺寸，读一次后一直留着。 */
object HandModel {
    @Volatile private var loaded: HandShape? = null
    fun shape(context: Context): HandShape = loaded ?: HandShape(context.assets.open("hand/shape.json").use { it.readBytes() }.decodeToString()).also { loaded = it }
}

/** 用 OpenGL ES 3.0 画琴键和双手。只能在画面线程上用；画面重建后要重新 [create]。着色器与 Mac 端 Resources/hand/hand.metal 对应。 */
class HandRenderer(private val context: Context) {
    private var solid = 0; private var skin = 0; private var solidShadow = 0; private var skinShadow = 0
    private var solidArray = 0; private var skinArray = 0; private var solidCount = 0; private var indexCount = 0
    private var shadowMap = 0; private var shadowTarget = 0
    private var width = 1; private var height = 1
    private val bones = FloatArray(17 * 8); private val keys = FloatArray(88 * 4)
    private val pressed = DoubleArray(88); private val coming = DoubleArray(88)
    private var view = DoubleArray(16)
    /** 上一次画的时候相机在哪。 */
    var eye = V3(); private set

    fun create() {
        solid = program(SOLID, PAINT); skin = program(SKIN, PAINT); solidShadow = program("#define SHADOW\n$SOLID", EMPTY); skinShadow = program("#define SHADOW\n$SKIN", EMPTY)
        val k = asset("hand/keys.bin"); solidCount = k.getInt(0)
        solidArray = vertices(k, 4, solidCount * 40) { attribute(0, 3, 40, 0); attribute(1, 3, 40, 12); attribute(2, 3, 40, 24); attribute(3, 1, 40, 36) }
        val h = asset("hand/hand.bin"); val n = h.getInt(0) * 48; indexCount = h.getInt(4)
        skinArray = vertices(h, 8, n) {
            attribute(0, 3, 48, 0); attribute(1, 3, 48, 12); attribute(4, 4, 48, 28)
            glEnableVertexAttribArray(2); glVertexAttribIPointer(2, 4, GL_UNSIGNED_BYTE, 48, 24)
            glEnableVertexAttribArray(3); glVertexAttribPointer(3, 4, GL_UNSIGNED_BYTE, true, 48, 44)
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, id { glGenBuffers(1, it, 0) })
            h.position(8 + n); glBufferData(GL_ELEMENT_ARRAY_BUFFER, indexCount * 2, h, GL_STATIC_DRAW)
        }
        shadowMap = id { glGenTextures(1, it, 0) }
        glBindTexture(GL_TEXTURE_2D, shadowMap)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, SHADOW, SHADOW, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, null)
        for ((p, v) in listOf(GL_TEXTURE_MIN_FILTER to GL_LINEAR, GL_TEXTURE_MAG_FILTER to GL_LINEAR, GL_TEXTURE_WRAP_S to GL_CLAMP_TO_EDGE, GL_TEXTURE_WRAP_T to GL_CLAMP_TO_EDGE, GL_TEXTURE_COMPARE_MODE to GL_COMPARE_REF_TO_TEXTURE, GL_TEXTURE_COMPARE_FUNC to GL_LEQUAL)) glTexParameteri(GL_TEXTURE_2D, p, v)
        shadowTarget = id { glGenFramebuffers(1, it, 0) }
        glBindFramebuffer(GL_FRAMEBUFFER, shadowTarget)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, shadowMap, 0)
        glDrawBuffers(1, intArrayOf(GL_NONE), 0); glReadBuffer(GL_NONE)
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "阴影画不出来" }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glGetError().let { check(it == GL_NO_ERROR) { "OpenGL 出错 $it" } }
    }

    fun resize(w: Int, h: Int) { width = max(w, 1); height = max(h, 1) }

    private fun asset(name: String): ByteBuffer { val b = context.assets.open(name).use { it.readBytes() }; return ByteBuffer.allocateDirect(b.size).order(ByteOrder.nativeOrder()).put(b).also { it.position(0) } }
    private fun id(make: (IntArray) -> Unit) = IntArray(1).also(make)[0]
    private fun attribute(at: Int, n: Int, stride: Int, offset: Int) { glEnableVertexAttribArray(at); glVertexAttribPointer(at, n, GL_FLOAT, false, stride, offset) }
    private fun vertices(data: ByteBuffer, from: Int, bytes: Int, layout: () -> Unit): Int {
        val array = id { glGenVertexArrays(1, it, 0) }
        glBindVertexArray(array); glBindBuffer(GL_ARRAY_BUFFER, id { glGenBuffers(1, it, 0) })
        data.position(from); glBufferData(GL_ARRAY_BUFFER, bytes, data, GL_STATIC_DRAW)
        layout(); glBindVertexArray(0)
        return array
    }
    private fun program(vertex: String, fragment: String): Int {
        val p = glCreateProgram()
        for ((type, source) in listOf(GL_VERTEX_SHADER to vertex, GL_FRAGMENT_SHADER to fragment)) {
            val s = glCreateShader(type); glShaderSource(s, HEAD + source); glCompileShader(s)
            val ok = IntArray(1); glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "着色器编译失败：${glGetShaderInfoLog(s)}" }
            glAttachShader(p, s)
        }
        glLinkProgram(p)
        val ok = IntArray(1); glGetProgramiv(p, GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "着色器链接失败：${glGetProgramInfoLog(p)}" }
        return p
    }

    /** [shown] 画哪只手；[center] 画面中间的横坐标；[span] 至少要看到多宽（毫米）；[fromRight] 侧面看时从右边看。 */
    fun draw(p: HandPerformer, shown: Set<Hand>, t: Double, angle: HandAngle, fromRight: Boolean, center: Double, span: Double) {
        val aspect = width / height.toDouble(); val half = tan(angle.fov * PI / 360)
        // 又宽又矮的画面里，手的高度也要放得下
        val distance = max(span / (2 * half * aspect), 235 / (2 * half)); val at = V3(center) + angle.at
        eye = at + V3(if (fromRight) -angle.dir.x else angle.dir.x, angle.dir.y, angle.dir.z).unit() * distance
        view = perspective(half, aspect, 60.0, 6000.0) * looking(eye, at, if (angle == HandAngle.TOP) V3(0.0, 0.0, -1.0) else V3(0.0, 1.0, 0.0))
        val sun = V3(-0.42, 1.0, 0.34).unit(); val mid = V3(center, 0.0, -70.0); val w = max(distance * half * aspect * 1.35, 330.0) // 看得到的范围都要有阴影
        val ortho = doubleArrayOf(1 / w, 0.0, 0.0, 0.0, 0.0, 1 / 330.0, 0.0, 0.0, 0.0, 0.0, -2 / 1700.0, 0.0, 0.0, 0.0, -1.0, 1.0)
        val light = floats(ortho * looking(mid + sun * 900.0, mid, V3(0.0, 0.0, -1.0))); val camera = floats(view)
        p.keys(t, pressed); p.upcoming(t, coming)
        for (i in 0..87) { keys[i * 4] = abs(pressed[i]).toFloat(); keys[i * 4 + 1] = abs(coming[i]).toFloat(); keys[i * 4 + 2] = if ((if (pressed[i] != 0.0) pressed[i] else coming[i]) > 0) 1f else 0f }

        glEnable(GL_DEPTH_TEST); glDepthFunc(GL_LESS)
        glBindFramebuffer(GL_FRAMEBUFFER, shadowTarget); glViewport(0, 0, SHADOW, SHADOW); glClear(GL_DEPTH_BUFFER_BIT)
        scene(solidShadow, skinShadow, p, shown, light, light, sun)
        glBindFramebuffer(GL_FRAMEBUFFER, 0); glViewport(0, 0, width, height); glClearColor(0.19f, 0.196f, 0.22f, 1f); glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, shadowMap)
        scene(solid, skin, p, shown, camera, light, sun)
        glBindVertexArray(0)
    }

    private fun scene(a: Int, b: Int, p: HandPerformer, shown: Set<Hand>, view: FloatArray, light: FloatArray, sun: V3) {
        fun frame(program: Int) {
            glUseProgram(program)
            glUniformMatrix4fv(glGetUniformLocation(program, "view"), 1, false, view, 0); glUniformMatrix4fv(glGetUniformLocation(program, "light"), 1, false, light, 0)
            glUniform3f(glGetUniformLocation(program, "eye"), eye.x.toFloat(), eye.y.toFloat(), eye.z.toFloat()); glUniform3f(glGetUniformLocation(program, "sun"), sun.x.toFloat(), sun.y.toFloat(), sun.z.toFloat())
            glUniform1i(glGetUniformLocation(program, "shadowMap"), 0)
        }
        frame(a); glDisable(GL_CULL_FACE)
        glUniform4fv(glGetUniformLocation(a, "keys"), 88, keys, 0); glBindVertexArray(solidArray); glDrawArrays(GL_TRIANGLES, 0, solidCount)
        frame(b); glEnable(GL_CULL_FACE); glBindVertexArray(skinArray)
        for ((hand, pose, side) in listOf(Triple(Hand.LEFT, p.left, -1f), Triple(Hand.RIGHT, p.right, 1f))) if (hand in shown) {
            pack(pose); glFrontFace(if (side > 0) GL_CCW else GL_CW)
            glUniform1f(glGetUniformLocation(b, "side"), side); glUniform4fv(glGetUniformLocation(b, "bones"), 34, bones, 0)
            glDrawElements(GL_TRIANGLES, indexCount, GL_UNSIGNED_SHORT, 0)
        }
    }

    private fun pack(h: HandPose) = h.bones.forEachIndexed { i, b ->
        val q = b.q; val d = Q(b.t.x / 2, b.t.y / 2, b.t.z / 2, 0.0) * q; val k = i * 8
        bones[k] = q.x.toFloat(); bones[k + 1] = q.y.toFloat(); bones[k + 2] = q.z.toFloat(); bones[k + 3] = q.w.toFloat()
        bones[k + 4] = d.x.toFloat(); bones[k + 5] = d.y.toFloat(); bones[k + 6] = d.z.toFloat(); bones[k + 7] = d.w.toFloat()
    }

    /** 上一次画的画面里，某个位置在哪（左上角为原点，0–1）；在相机后面时为 null。 */
    fun project(p: V3): Pair<Float, Float>? {
        val w = view[3] * p.x + view[7] * p.y + view[11] * p.z + view[15]
        if (w <= 0) return null
        val x = view[0] * p.x + view[4] * p.y + view[8] * p.z + view[12]; val y = view[1] * p.x + view[5] * p.y + view[9] * p.z + view[13]
        return (x / w * 0.5 + 0.5).toFloat() to (0.5 - y / w * 0.5).toFloat()
    }

    // 矩阵按列存放
    private operator fun DoubleArray.times(b: DoubleArray) = DoubleArray(16) { i -> val r = i % 4; val c = i / 4; (0..3).sumOf { this[it * 4 + r] * b[c * 4 + it] } }
    private fun floats(m: DoubleArray) = FloatArray(16) { m[it].toFloat() }
    private fun perspective(half: Double, aspect: Double, near: Double, far: Double) = doubleArrayOf(1 / half / aspect, 0.0, 0.0, 0.0, 0.0, 1 / half, 0.0, 0.0, 0.0, 0.0, (far + near) / (near - far), -1.0, 0.0, 0.0, 2 * far * near / (near - far), 0.0)
    private fun looking(eye: V3, at: V3, up: V3): DoubleArray {
        val z = (eye - at).unit(); val x = up.cross(z).unit(); val y = z.cross(x)
        return doubleArrayOf(x.x, y.x, z.x, 0.0, x.y, y.y, z.y, 0.0, x.z, y.z, z.z, 0.0, -(x dot eye), -(y dot eye), -(z dot eye), 1.0)
    }

    private companion object {
        const val SHADOW = 2048
        const val HEAD = "#version 300 es\nprecision highp float;\nprecision highp int;\nprecision highp sampler2DShadow;\n"
        const val EMPTY = "void main() {}"

        /** 琴键与琴身。keys[i] = 按下多少、快要按了多少、是不是右手；按下时绕后面的支点转。 */
        const val SOLID = """
layout(location = 0) in vec3 aPos; layout(location = 1) in vec3 aNormal; layout(location = 2) in vec3 aColor; layout(location = 3) in float aKey;
uniform mat4 view, light; uniform vec4 keys[88];
out vec3 vP, vN; out vec4 vColor, vBio;
void main() {
    vec4 key = aKey < 0. ? vec4(0.) : keys[int(aKey)]; vec3 p = aPos;
    if (aKey >= 0.) { float a = .0454 * key.x, y = p.y + 15., z = p.z + 222., s = sin(a), c = cos(a); p = vec3(p.x, y * c - z * s - 15., y * s + z * c - 222.); }
#ifndef SHADOW
    float top = smoothstep(.5, 1., aNormal.y), tint = max(key.x * (.55 + .35 * top), key.y * key.y * .42 * top);
    vP = p; vN = aNormal; vColor = vec4(mix(aColor, key.z > .5 ? vec3(.18, .44, .92) : vec3(.95, .52, .12), tint), aKey < 0. ? 0. : 1.); vBio = vec4(0.);
#endif
    gl_Position = view * vec4(p, 1.);
}"""

        /** 手：每个顶点跟着最多四节骨头走。用对偶四元数混合，手指弯曲处不会塌。 */
        const val SKIN = """
layout(location = 0) in vec3 aPos; layout(location = 1) in vec3 aNormal; layout(location = 2) in uvec4 aJoint; layout(location = 3) in vec4 aBio; layout(location = 4) in vec4 aWeight;
uniform mat4 view, light; uniform vec4 bones[34]; uniform float side;
out vec3 vP, vN; out vec4 vColor, vBio;
void main() {
    vec4 r = vec4(0.), d = vec4(0.), first = bones[int(aJoint.x) * 2];
    for (int k = 0; k < 4; k++) { int b = int(aJoint[k]) * 2; float g = dot(bones[b], first) < 0. ? -aWeight[k] : aWeight[k]; r += g * bones[b]; d += g * bones[b + 1]; }
    float l = 1. / length(r); r *= l; d *= l;
    vec3 p = aPos + 2. * cross(r.xyz, cross(r.xyz, aPos) + r.w * aPos) + 2. * (r.w * d.xyz - d.w * r.xyz + cross(r.xyz, d.xyz));
    p.x *= side;
#ifndef SHADOW
    vec3 n = aNormal + 2. * cross(r.xyz, cross(r.xyz, aNormal) + r.w * aNormal); n.x *= side;
    vP = p; vN = n; vBio = aBio; vColor = vec4(0., 0., 0., aJoint.x == 16u && aBio.w > .999 && aBio.x > .999 ? 3. : 2.);
#endif
    gl_Position = view * vec4(p, 1.);
}"""

        const val PAINT = """
in vec3 vP, vN; in vec4 vColor, vBio;
uniform mat4 light; uniform vec3 eye, sun; uniform sampler2DShadow shadowMap;
out vec4 color;
float sat(float x) { return clamp(x, 0., 1.); }
vec3 lin(vec3 c) { return pow(c, vec3(2.2)); }
float shade(vec3 p, vec3 n) {
    vec4 q = light * vec4(p + n * 1.2, 1.); vec3 u = q.xyz * .5 + .5; float sum = 0.;
    for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) sum += texture(shadowMap, vec3(u.xy + vec2(x, y) * 1.9 / 2048., u.z - .0012));
    return sum / 9.;
}
float spec(vec3 n, vec3 l, vec3 v, float rough) {
    vec3 h = normalize(l + v); float a = rough * rough, nh = sat(dot(n, h)), d = nh * nh * (a * a - 1.) + 1., vh = sat(dot(v, h));
    return a * a / (4. * d * d * max(.1, vh * vh) * (rough + .5));
}
void main() {
    vec3 n = normalize(vN), v = normalize(eye - vP), l = sun, c;
    if (dot(n, v) < 0. && vColor.a >= 1.5) n = normalize(n - 1.02 * dot(n, v) * v);
    float lit = shade(vP, n), nl = dot(n, l);
    vec3 sky = mix(vec3(.26, .22, .20), vec3(.56, .60, .66), n.y * .5 + .5), day = vec3(1.50, 1.42, 1.30);
    float near = sat((vP.y + 2.) / 46.), ao = mix(.62, 1., mix(near, 1., sat(n.y)));
    if (vColor.a > 2.5) c = lin(vec3(.30, .38, .50)) * (day * sat(nl * .8 + .2) * lit * .8 + sky * .8);
    else if (vColor.a > 1.5) {
        float nail = smoothstep(.29, .66, vBio.x);
        vec3 base = mix(vec3(.90, .68, .58), vec3(.86, .64, .53), vBio.w);
        base = mix(base, vec3(.88, .55, .47), vBio.z * .4); base = mix(base, vec3(.74, .60, .58), vBio.y * .18); base = mix(base, vec3(.95, .76, .70), nail);
        vec3 k = vec3(.42, .20, .12), wrap = clamp((nl + k) / (1. + k), 0., 1.), soft = mix(vec3(.42, .24, .19), vec3(1.), lit);
        c = lin(base) * (day * wrap * soft * .72 + sky * mix(ao, 1., .3) * .78);
        c += day * lit * sat(nl) * spec(n, l, v, mix(.52, .26, nail)) * .045 + pow(1. - sat(dot(n, v)), 4.) * .05 * sky;
    } else {
        c = lin(vColor.rgb) * (day * sat(nl) * lit * .62 + sky * ao * .70);
        c += day * lit * sat(nl) * spec(n, l, v, .33) * (vColor.a > .5 ? .045 : .02);
    }
    c = c / (1. + c * .16);
    color = vec4(pow(c, vec3(1. / 2.2)), 1.);
}"""
    }
}
