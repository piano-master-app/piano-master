package app.pianomaster.ui

import android.app.ActivityManager
import android.content.Context
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.Settings
import app.pianomaster.practice.HandAngle
import app.pianomaster.practice.HandModel
import app.pianomaster.practice.HandRenderer
import app.pianomaster.practice.PracticeController
import app.pianomaster.score.Hand
import app.pianomaster.score.PracticeMode
import app.pianomaster.score.hand.HandPerformer
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import app.pianomaster.score.t

/** 手势演示现在开不开：跟拍时默认关，其余默认开。 */
fun Settings.handsOn(mode: PracticeMode) = if (mode == PracticeMode.TEMPO) handsInTempo else hands
fun Settings.withHands(mode: PracticeMode, on: Boolean) = if (mode == PracticeMode.TEMPO) copy(handsInTempo = on) else copy(hands = on)

@Composable
fun canShowHands(): Boolean {
    val context = LocalContext.current
    return remember { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).deviceConfigurationInfo.reqGlEsVersion >= 0x30000 }
}

/** 指尖旁的手指编号。 */
private class Mark(val x: Float, val y: Float, val finger: Int, val hand: Hand, val alpha: Float)

/** 跟着练习的进度，用 3D 双手示范。等待你弹的时候，手停在键上方，隔一会儿示范按一下。 */
@Composable
fun HandDemo(app: Container, c: PracticeController, modifier: Modifier = Modifier) {
    val settings by app.settings.state.collectAsStateWithLifecycle()
    var marks by remember(c) { mutableStateOf<List<Mark>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<HandView?>(null) }
    val measurer = rememberTextMeasurer(cacheSize = 8)
    LifecycleResumeEffect(view) { view?.onResume(); onPauseOrDispose { view?.onPause() } }
    Box(modifier.clipToBounds().background(Color(0xFF303238)).semantics { contentDescription = t("手势演示") }) {
        if (failed) return@Box
        if (pageSettled()) AndroidView({ HandView(it, c, { m -> marks = m }) { failed = true }.also { v -> v.angle = settings.handAngle; view = v } }, Modifier.fillMaxSize(), update = { it.angle = settings.handAngle })
        Canvas(Modifier.fillMaxSize()) {
            for (m in marks) {
                val p = Offset(m.x * size.width, m.y * size.height); val r = 12.dp.toPx()
                drawCircle((if (m.hand == Hand.RIGHT) Fixed.Right else Fixed.Left).copy(alpha = m.alpha), r, p)
                drawCircle(Color.White.copy(alpha = m.alpha), r, p, style = Stroke(1.5.dp.toPx()))
                val t = measurer.measure("${m.finger}", TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold))
                drawText(t, Color.White.copy(alpha = m.alpha), Offset(p.x - t.size.width / 2f, p.y - t.size.height / 2f))
            }
        }
        Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { Segments(HandAngle.entries, settings.handAngle, { it.label }) { a -> app.settings.update { it.copy(handAngle = a) } } }
    }
}

private class HandView(context: Context, private val c: PracticeController, private val show: (List<Mark>) -> Unit, private val fail: () -> Unit) : GLSurfaceView(context), GLSurfaceView.Renderer {
    @Volatile var angle = HandAngle.PLAYER
    // 以下只在画面线程上用
    private val renderer = HandRenderer(context.applicationContext)
    private var performer: HandPerformer? = null
    private var last = 0L; private var seen = -1.0; private var idle = 0.0; private var back = 0.0; private var center = Double.NaN; private var span = 420.0
    private var broken = false; private var frames = 0; private var spent = 0L; private var since = 0L

    init {
        setEGLContextClientVersion(3); setEGLConfigChooser(Chooser); preserveEGLContextOnPause = true
        setRenderer(this); renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) = guarded {
        renderer.create()
        if (performer == null) { val shape = HandModel.shape(context); shape.notes(c.timeline).takeIf { it.isNotEmpty() }?.let { performer = HandPerformer(it, shape) } }
        last = SystemClock.elapsedRealtimeNanos()
    }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) = guarded { renderer.resize(w, h) }
    override fun onDrawFrame(gl: GL10?) = guarded { frame() }

    /** 个别设备的驱动不支持时，收起手势，不影响练习。 */
    private fun guarded(f: () -> Unit) {
        if (broken) return
        try { f() } catch (e: Exception) { broken = true; Log.e("HandDemo", "画不了手势", e); post(fail) }
    }

    /** 现在该示范到哪一刻（秒）。 */
    private fun moment(dt: Double): Double {
        val p = c.position / 1000
        idle = if (abs(p - seen) > 0.0005) 0.0 else idle + dt; seen = p
        // 停下来等人弹：退回到将要落键的样子；停久了，每隔两秒多按一下给你看
        var goal = 0.0
        if ((c.mode == PracticeMode.WAIT || !c.playing) && idle > 0.12) goal = if (c.mode == PracticeMode.WAIT && idle > 1.4 && (idle - 1.4) % 2.6 < 0.7) -0.03 else 0.15
        back += (goal - back) * (1 - exp(-dt * 14))
        return max(p - back, 0.0)
    }

    private fun frame() {
        val p = performer ?: return
        val now = SystemClock.elapsedRealtimeNanos(); val dt = min((now - last) / 1e9, 0.1); last = now
        val t = moment(dt); p.at(t)
        spent += SystemClock.elapsedRealtimeNanos() - now; frames++
        // 只练一只手时，另一只不画，免得挡住
        val hands = c.hands.intersect(c.usedHands).ifEmpty { c.usedHands }; val onlyLeft = hands == setOf(Hand.LEFT)
        val l = -p.left.origin.x; val r = p.right.origin.x
        val goal = if (hands.size == 2) (l + r) / 2 else if (onlyLeft) l + 12 else r - 12; val wide = if (hands.size == 2) max(abs(r - l) + 320, 480.0) else 320.0
        val k = 1 - exp(-dt * 2.2)
        if (center.isNaN()) { center = goal; span = wide } else { center += (goal - center) * k; span += (wide - span) * k }
        renderer.draw(p, hands, t, angle, onlyLeft, center, span)
        show(marks(p, hands))
        if (now - since > 5_000_000_000L) { if (since != 0L) Log.d("HandDemo", "每秒 %.0f 帧，算动作 %.2f 毫秒".format(frames / ((now - since) / 1e9), spent / 1e6 / frames)); since = now; frames = 0; spent = 0 }
    }

    private fun marks(p: HandPerformer, hands: Set<Hand>) = buildList {
        for ((hand, h, other) in listOf(Triple(Hand.LEFT, p.left, p.right), Triple(Hand.RIGHT, p.right, p.left))) if (hand in hands) for (i in 0..4) {
            if (h.tips[i].pin <= 0.02) continue
            val own = angle.spot(h.joints[i], i); val left = hand == Hand.LEFT; val world = if (left) own.flipped() else own; val eye = renderer.eye
            // 从身后看，编号贴在手指中节，只有拇指会钻到手掌下面
            val hidden = (angle != HandAngle.PLAYER || i == 0) && (h.hides(own, if (left) eye.flipped() else eye, i) || (hands.size == 2 && other.hides(if (left) world else world.flipped(), if (left) eye else eye.flipped(), -1)))
            val at = renderer.project(world) ?: continue
            add(Mark(at.first, at.second, i + 1, hand, ((if (h.tips[i].touch) 1.0 else h.tips[i].pin * 0.7) * (if (hidden) 0.22 else 1.0)).toFloat()))
        }
    }

    /** 优先要四倍抗锯齿，没有就用普通的。 */
    private object Chooser : EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            for (samples in intArrayOf(4, 0)) {
                val want = intArrayOf(EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 24, EGL10.EGL_RENDERABLE_TYPE, 0x40, EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL10.EGL_SAMPLES, samples, EGL10.EGL_NONE)
                val count = IntArray(1); val found = arrayOfNulls<EGLConfig>(1)
                if (egl.eglChooseConfig(display, want, found, 1, count) && count[0] > 0) return found[0]!!
            }
            error("没有可用的画面配置")
        }
    }
}
