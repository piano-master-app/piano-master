package app.pianomaster.score.hand

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

// 钢琴手部动作：由“什么时候、用第几指、按哪个键”算出两只手每个关节的位置。
// 与 Mac 端 PracticeKit/Hand/HandMotion.swift 逐行对应，改一边必须同时改另一边，再用 docs/hand-vectors.json 核对。
// 起点是 OpenPiano（MIT，https://github.com/qiao/openpiano）的动作算法，之后按教学需要改过，见 docs/hand-motion.md。
// 单位：毫米、秒。x 向右，y 向上，z 朝弹琴的人；z = 0 是白键前沿，y = 0 是白键表面。左手先按右手算，画的时候再镜像。

private fun limit(x: Double, a: Double = 0.0, b: Double = 1.0) = max(a, min(x, b))
private fun mix(a: Double, b: Double, t: Double) = a + (b - a) * t
private fun mix(a: V3, b: V3, t: Double) = V3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)
private fun ease(x: Double): Double { val t = limit(x); return t * t * (3 - 2 * t) }
private fun smoother(x: Double): Double { val t = limit(x); return t * t * t * (t * (t * 6 - 15) + 10) }
private fun pulse(t: Double, c: Double, w: Double): Double { val u = (t - c) / w; return exp(-(u * u)) }
private fun sq(x: Double) = x * x
private fun cube(x: Double) = x * x * x
private const val INF = Double.POSITIVE_INFINITY

/** 动作的节奏：先到位、再按下，这是初学者最该看到的。 */
private object Pace {
    /** 最多提前多久开始移向下一个键；到位后离落键还有多久；悬停在键上方多高。 */
    const val LEAD = 0.62; const val SETTLE = 0.16; const val HOVER = 7.0
    /** 松键后多久完全放开；快按下和刚松开时，多长时间内从“抹平的”过渡到“精确的”。 */
    const val LET_GO = 0.2; const val BLEND = 0.08
}

private const val KEY_TRAVEL = 0.0454
private const val BALANCE = 222.0
private val home = doubleArrayOf(-54.0, -28.0, -5.0, 17.0, 39.0)
private val reaches = doubleArrayOf(112.0, 160.0, 174.0, 165.0, 146.0)
private val offsetsBlack = doubleArrayOf(63.5, 75.0, 82.0, 77.0, 68.0)
private val reachMin = doubleArrayOf(-7.0, 12.0, 36.0, 63.0, 93.0)
private val reachMax = doubleArrayOf(-103.0, -75.0, -46.0, -18.0, 1.0)
private val fingerY = doubleArrayOf(13.2, 18.6, 19.3, 18.4, 16.5)
private val fingerZ = doubleArrayOf(-110.0, -158.0, -171.0, -161.0, -133.0)
private val webFractions = doubleArrayOf(0.0, 0.36, 0.59, 0.82, 1.0)
/** 弹白键时，闲着的手指最深悬到哪里：刚好在黑键前面。 */
private val hoverZ = doubleArrayOf(0.0, -45.0, -49.0, -45.0, -34.0)

class Strike(val note: HandNote, k: HandShape.Key) {
    val dark = k.black
    var x = k.x
    var down = note.time - mix(0.078, 0.031, note.velocity)
    var up = note.release + 0.049
    var leave = note.release + 0.018
    var touchZ = 0.0
    var center = 0.0
    val time get() = note.time
    val release get() = note.release
    val finger get() = note.finger

    /** 琴键按下的程度，0–1。 */
    fun depression(t: Double) = when {
        t < down || t > up -> 0.0
        t < time -> ease((t - down) / (time - down))
        t > release -> 1 - ease((t - release) / (up - release))
        else -> 1.0
    }
}

internal fun surface(dark: Boolean, z: Double, depression: Double): Double {
    val a = KEY_TRAVEL * depression
    return ((if (dark) 12.5 else 0.0) + 15 - sin(a) * (z + BALANCE)) / cos(a) - 15
}

private fun after(n: List<Strike>, t: Double): Int {
    var l = 0; var r = n.size
    while (l < r) { val m = (l + r) ushr 1; if (n[m].time > t) r = m else l = m + 1 }
    return l
}

/** 排好每个音的落键、离键时间，同一根手指、同一个键前后不打架。 */
private fun prepare(notes: List<HandNote>, shape: HandShape): List<Strike> {
    val byKey = HashMap<Int, Strike>(); val byFinger = HashMap<Int, Strike>()
    return notes.map { note ->
        val slot = (if (note.right) 10 else 0) + note.finger
        val other = byKey[note.pitch]; val before = byFinger[slot]; val start = note.time
        val n = Strike(note, shape.keys[note.pitch - 21])
        if (other != null) { n.down = max(n.down, mix(other.release, start, 0.49)); other.up = min(other.up, n.down) }
        if (before != null && before.note.pitch != note.pitch) {
            val gap = start - before.release
            n.down = max(n.down, before.release + max(gap * 0.7, gap - max(0.018, gap * 0.223)))
            before.up = min(before.up, before.release + gap * 0.29)
        }
        before?.let { it.leave = min(it.leave, it.up) }
        other?.let { it.leave = min(it.leave, it.up) }
        byFinger[slot] = n; byKey[note.pitch] = n
        n
    }
}

private class Guide(var position: V3 = V3(), var pitch: Double = 0.0, var yaw: Double = 0.0, var roll: Double = 0.0, var leap: Double = 0.0, var idle: Double = 0.0, var wide: Double = 0.0, var deep: Double = 0.0) {
    fun rotation() = Q.around(yaw, V3(0.0, 1.0, 0.0)) * Q.around(pitch, V3(1.0, 0.0, 0.0)) * Q.around(roll, V3(0.0, 0.0, 1.0))
}

private class Cluster {
    var time = INF; var down = INF; var release = -INF; var leave = -INF; var x = 0.0; var low = -INF; var high = INF; var z = 0.0
    var yOffset = 0.0; var depth = 0.0; var thumb = 0.0; var across = 0.0; var outer = 0.0; var inside = 0.0; var wide = 0.0; var roll = 0.0
}

private fun hermiteSlope(tp: Double, vp: Double, tc: Double, vc: Double, tn: Double, vn: Double, flow: Double): Double {
    if (flow <= 0.001) return 0.0
    val h0 = tc - tp; val h1 = tn - tc
    if (h0 <= 1e-4 || h1 <= 1e-4) return 0.0
    val d0 = (vc - vp) / h0; val d1 = (vn - vc) / h1
    if (d0 * d1 <= 0) return 0.0
    val w0 = 2 * h1 + h0; val w1 = h1 + 2 * h0
    return (w0 + w1) / (w0 / d0 + w1 / d1) * flow
}

private fun evalHermite(v0: Double, v1: Double, m0: Double, m1: Double, u: Double, span: Double): Double {
    val u2 = u * u; val u3 = u2 * u
    return (2 * u3 - 3 * u2 + 1) * v0 + (u3 - 2 * u2 + u) * m0 * span + (-2 * u3 + 3 * u2) * v1 + (u3 - u2) * m1 * span
}

/** 一只手要弹的全部音，和手腕随时间走的大致路线。 */
private class Part(events: List<Strike>, right: Boolean, private val shape: HandShape) {
    val side = if (right) 1.0 else -1.0
    val all = events.filter { it.note.right == right }
    val fingers = (1..5).map { f -> all.filter { it.finger == f } }
    private val clusters: List<Cluster>

    init {
        for (n in all) n.center = n.x * side - home[n.finger - 1]
        clusters = buildClusters()
        // 每个音在键上的落点只定一次，按住时不随手腕滑动
        for (n in all) {
            val landing = phrase(n.time).first; val f = n.finger
            val z = 0.5 * (landing.position.z + phrase(n.release).first.position.z)
            val natural = limit(reaches[f - 1] - z, if (f == 1) 8.0 else 36.0, if (f == 1) 12.0 else 42.3)
            val deeper = if (f == 1) 0.0 else limit(83 - z, 0.0, 28.0) * 0.77
            val wide = landing.wide
            n.touchZ = -(if (n.dark) offsetsBlack[f - 1] + deeper else natural)
            if (!n.dark && f != 1) {
                if (f == 5) place(n, mix(limit(natural - 14, 22.0, 28.0), 36.5, wide)) else place(n, min(if (f == 3) 36.5 else 39.0, natural))
            } else if (!n.dark) {
                val reach = landing.position.x - n.x * side
                n.x -= 1.42 * side * ease((reach - 30) / 38)
                n.touchZ = -mix(4.7, 19.0, wide)
            }
        }
    }

    private fun buildClusters(): List<Cluster> {
        val groups = ArrayList<MutableList<Strike>>()
        for (n in all) { val first = groups.lastOrNull()?.first(); if (first != null && n.time - first.time < 0.035) groups.last().add(n) else groups.add(mutableListOf(n)) }
        val cs = groups.map { notes ->
            val c = Cluster()
            var sx = 0.0; var sw = 0.0; var blackW = 0.0; var thumb = 0.0; var rollSum = 0.0; var lo = INF; var hi = -INF
            for (n in notes) {
                lo = min(lo, n.x); hi = max(hi, n.x)
                c.time = min(c.time, n.time); c.down = min(c.down, n.down); c.release = max(c.release, n.release); c.leave = max(c.leave, n.leave)
                val w = (if (n.finger == 1 || n.finger == 5) 1.25 else 1.0) * (0.75 + 0.45 * n.note.velocity)
                sx += w * n.center; sw += w
                if (n.dark) blackW += w
                if (n.finger == 1) thumb = max(thumb, if (n.dark) 2.0 else 1.0)
                if (n.dark && n.finger == 5) c.outer = 1.0
                if (!n.dark && n.finger != 1) c.inside = 1.0
                rollSum += w * (n.finger - 3) * 0.04
                val p = n.x * side
                c.low = max(c.low, p - reachMin[n.finger - 1]); c.high = min(c.high, p - reachMax[n.finger - 1])
            }
            c.wide = ease(((if (notes.size > 1) hi - lo else 0.0) - 95) / 48)
            val meanX = sx / sw - 4.8 * c.wide
            c.x = if (c.low <= c.high) limit(meanX, c.low, c.high) else (c.low + c.high) / 2
            c.depth = blackW / sw; c.across = max(0.0, thumb - 1)
            c.z = mix(122 - 19 * c.depth - 22 * min(1.0, thumb), 47.0, c.across) + 6 * c.wide * (1 - c.across)
            c.thumb = min(1.0, thumb); c.roll = limit(-rollSum / (sw + 0.002), -0.12, 0.12)
            c
        }
        // 相邻的落点互相照应，跑动时手腕不会一个音一个音地来回拐
        repeat(2) {
            val nx = DoubleArray(cs.size); val nz = DoubleArray(cs.size)
            for (k in cs.indices) {
                val cur = cs[k]; val keep = 1 - 0.65 * cur.wide
                var wx = 1.0; var sumX = cur.x; var wz = 1.0; var sumZ = cur.z
                if (k > 0) {
                    val p = cs[k - 1]; val dt = cur.time - p.time
                    if (dt < 0.38) { val w = smoother(1 - dt / 0.38) * 0.28 * keep; sumX += p.x * w; wx += w }
                    if (dt < 0.45) { val w = smoother(1 - dt / 0.45) * 0.22 * keep; sumZ += p.z * w; wz += w }
                }
                if (k + 1 < cs.size) {
                    val n = cs[k + 1]; val dt = n.time - cur.time
                    if (dt < 0.42) { val w = smoother(1 - dt / 0.42) * 0.34 * keep; sumX += n.x * w; wx += w }
                    if (dt < 0.5) { val w = smoother(1 - dt / 0.5) * (if (n.across > 0.5) 0.36 else 0.24) * keep; sumZ += n.z * w; wz += w }
                }
                nx[k] = if (cur.low <= cur.high) limit(sumX / wx, cur.low, cur.high) else (cur.low + cur.high) / 2
                nz[k] = sumZ / wz
            }
            for (k in cs.indices) { cs[k].x = nx[k]; cs[k].z = nz[k] }
        }
        return cs
    }

    /** 手转向时绕着指尖转：手腕要往旁边让这么多，手指才仍对着各自的键。 */
    private fun swing(x: Double) = 150 * sin(limit((184 - x) * 0.00055, -0.24, 0.25))

    /** 让每组音的目标手位等于实际够得到的手位。 */
    fun calibrate(sample: (Double) -> V3) {
        val targets = clusters.map { c ->
            val base = phrase(c.time).first.position; val landed = sample(c.time)
            var x = landed.x
            repeat(3) { x = landed.x - swing(x) }
            V3(x, limit(landed.y - base.y, -12.0, 12.0), landed.z)
        }
        clusters.forEachIndexed { k, c -> c.x = targets[k].x; c.z = targets[k].z; c.yOffset = targets[k].y }
    }

    fun place(n: Strike, depth: Double) {
        val k = shape.keys[n.note.pitch - 21]
        n.touchZ = -depth
        n.x = mix(k.x, k.stem, mix(0.45, 1.0, ease((depth - 42) / 10)))
    }

    /** 长休止时手放到腿上的程度。 */
    fun rest(t: Double): Double {
        val next = all.getOrNull(after(all, t))
        var last = 0.0
        for (list in fingers) { val k = after(list, t); if (k > 0) last = max(last, list[k - 1].leave) }
        val nextDown = next?.down ?: INF
        val long = smoother((nextDown - last - 3.6) / 1.4)
        if (!(long > 0)) return 0.0
        return long * smoother((t - last - 0.35) / 1.35) * (if (nextDown == INF) 1.0 else ease((nextDown - t + 0.02) / 1.15))
    }

    fun phrase(t: Double): Pair<Guide, List<Strike>> {
        val i = after(all, t)
        val recent = ArrayList<Strike>()
        var w = 0.0; var accent = 0.0; var raise = 0.0
        for (j in max(i - 22, 0) until min(all.size, i + 21)) {
            val n = all[j]
            if (n.time > t + 1.05) break
            val dt = max(0.0, max(n.down - t, t - n.leave)); val v = n.note.velocity
            w += (0.75 + 0.45 * v) * pulse(dt, 0.0, 0.38)
            if (dt < 0.35) {
                recent.add(n)
                accent = max(accent, pulse(t, n.time + 0.021, 0.102) * (0.4 + v))
                raise = max(raise, pulse(t, n.time - 0.105, 0.106) * (0.36 + v))
            }
        }
        var l = 0; var r = clusters.size
        while (l < r) { val m = (l + r) ushr 1; if (clusters[m].time > t) r = m else l = m + 1 }
        val prev = clusters.getOrNull(l - 1); val next = clusters.getOrNull(l)
        var c = Cluster().apply { x = 159.0; z = 122.0 }
        var leap = 0.0; var floatArc = 0.0
        if (prev != null && next != null) {
            val freeGap = next.down - prev.leave; val holdDur = prev.leave - prev.time; val stepDur = next.time - prev.time
            val waitHold = smoother((holdDur - 0.55) / 0.45) * smoother(freeGap / 0.14)
            val tStart = mix(prev.time, max(prev.time, prev.leave - 0.12), waitHold); val tEnd = max(tStart + 0.04, next.time); val span = tEnd - tStart
            val u = limit((t - tStart) / span)
            val prev2 = clusters.getOrNull(l - 2); val next2 = clusters.getOrNull(l + 1)
            val flow0 = if (prev2 != null && waitHold < 0.85) (1 - waitHold) * smoother((0.85 - max(stepDur, prev.time - prev2.time)) / 0.45) else 0.0
            val flow1 = if (next2 != null && waitHold < 0.85) (1 - waitHold) * smoother((0.85 - max(stepDur, next2.time - next.time)) / 0.45) else 0.0
            val detach = smoother((freeGap - 0.5) / 0.45) * (1 - waitHold) * (1 - max(flow0, flow1))
            val prep = min(span, limit(0.24 + abs(next.x - prev.x) * 0.00075, 0.24, 0.46))
            val uPrep = smoother((t - (tEnd - prep)) / max(0.06, prep))
            val s = mix(smoother(u), 0.18 * smoother(u) + 0.82 * uPrep, detach); val blend = max(flow0, flow1) * (1 - detach)
            c.x = mix(prev.x, next.x, s); c.z = mix(prev.z, next.z, s)
            if (blend > 0.001) {
                val mx0 = prev2?.let { hermiteSlope(it.time, it.x, prev.time, prev.x, next.time, next.x, flow0) } ?: 0.0
                val mx1 = next2?.let { hermiteSlope(prev.time, prev.x, next.time, next.x, it.time, it.x, flow1) } ?: 0.0
                val mz0 = prev2?.let { hermiteSlope(it.time, it.z, prev.time, prev.z, next.time, next.z, flow0) } ?: 0.0
                val mz1 = next2?.let { hermiteSlope(prev.time, prev.z, next.time, next.z, it.time, it.z, flow1) } ?: 0.0
                c.x = mix(c.x, evalHermite(prev.x, next.x, mx0, mx1, u, span), blend)
                c.z = mix(c.z, evalHermite(prev.z, next.z, mz0, mz1, u, span), blend)
            }
            c.yOffset = mix(prev.yOffset, next.yOffset, s); c.depth = mix(prev.depth, next.depth, s); c.thumb = mix(prev.thumb, next.thumb, s)
            c.across = mix(prev.across, next.across, s); c.outer = mix(prev.outer, next.outer, s); c.inside = mix(prev.inside, next.inside, s)
            val drift = abs(prev.x - next.x); val rapid = ease((drift - 55) / 55) * (1 - ease((stepDur - 0.14) / 0.18)) * 0.35
            c.wide = max(mix(prev.wide, next.wide, s), rapid); c.roll = mix(prev.roll, next.roll, s)
            if (freeGap > 0.02) {
                val arc = sq(sin(limit((t - prev.leave) / max(0.04, next.down - prev.leave)) * PI))
                leap = min(26.0, max(0.0, drift - 42) * 0.132) * smoother(freeGap / 0.08) * arc
                floatArc = smoother((freeGap - 0.35) / 0.85) * arc
            }
        } else (next ?: prev)?.let { c = it }

        // 手腕要够得着所有正按着的键
        var x = c.x; var low = -INF; var high = INF; var wide = c.wide
        for (n in recent) {
            val gap = max(0.0, max(n.down - t, t - n.release)); val p = n.x * side; val move = sq(gap * 1.6) * 1000
            low = max(low, p - reachMin[n.finger - 1] - move); high = min(high, p - reachMax[n.finger - 1] + move)
        }
        if (low.isFinite()) x = if (low <= high) limit(x, low, high) else (low + high) / 2
        if (recent.size > 1) {
            var a = INF; var b = -INF
            for (n in recent) if (n.down - t < 0.1 && t - n.leave < 0.1) { a = min(a, n.x); b = max(b, n.x) }
            if (b > a) wide = max(wide, ease((b - a - 95) / 48))
        }
        val ext = c.outer * (1 - 0.9 * c.across)
        val y = 51.4 - 6.5 * wide + c.yOffset + 3.6 * c.depth + 3 * ext * c.inside + 2.6 * raise - 2.6 * accent + floatArc * 4.5 + leap - 5 * c.across
        return Guide(
            V3(x + swing(x), y, c.z + floatArc * 3.5), idle = 1 - smoother(w / 0.55), leap = leap, wide = wide, deep = c.depth,
            roll = (c.roll - 0.238 * ext - 0.105 * c.thumb * (1 - c.across)) * (1 - 0.35 * wide),
            pitch = 0.016 + 0.034 * raise - 0.021 * accent + 0.05 * c.across + 0.099 * c.thumb + 0.072 * ext * c.inside,
            yaw = limit((184 - x) * 0.00055, -0.24, 0.25) - 0.16 * c.across,
        ) to recent
    }
}

class Tip(var pos: V3, var pin: Double, val event: Strike?, val touch: Boolean) { val fixed get() = touch || pin >= 0.999 }
/** 一节骨头：先转 q 再移 t。 */
class Bone(val q: Q = Q(), var t: V3 = V3())

private fun bone(source: V3, target: V3, q: Q) = Bone(q, target - q.turn(source))

/** 由指尖到指根的距离，反推三节手指各弯多少。骨头长度始终不变。 */
private fun flex(l: DoubleArray, distance: Double, thumb: Boolean, flat: Double, out: DoubleArray) {
    val a = l[0]; val b = l[1]; val c = l[2]; val ratio = if (thumb) 0.47 else mix(0.35, 0.23, flat)
    var lo = 0.0; var hi = if (thumb) 1.42 else 1.94
    val r = distance * distance - a * a - b * b - c * c
    repeat(12) { val g = (lo + hi) * 0.5; if (2 * (a * b * cos(g) + b * c * cos(ratio * g) + a * c * cos((1 + ratio) * g)) > r) lo = g else hi = g }
    val v = (lo + hi) * 0.5; val w = (1 + ratio) * v
    out[0] = atan2(b * sin(v) + c * sin(w), a + b * cos(v) + c * cos(w)); out[1] = out[0] - v; out[2] = out[0] - w
}

class HandPose {
    /** 17 节骨头：手掌、五指各三节（拇指在前）、前臂。[joints] 是每根手指的四个关节，[pads] 是指腹。 */
    val bones = Array(17) { Bone() }
    val pads = Array(5) { V3() }
    val joints = Array(5) { Array(4) { V3() } }
    var origin = V3(); internal set
    var elbow = V3(); internal set
    var tips: List<Tip> = emptyList(); internal set
    internal var rot = Q()

    /** 从 [eye] 看过去，[finger] 指尖附近的 [p] 有没有被这只手挡住。坐标是这只手自己的（左手要先镜像）；看另一只手时 finger 给 -1。 */
    fun hides(p: V3, eye: V3, finger: Int): Boolean {
        val away = (eye - p).unit(); val start = p + away * 13.0
        fun near(a: V3, b: V3, radius: Double): Boolean {
            // 视线（射线）到骨头（线段）的最近距离
            val u = b - a; val w = start - a; val uu = u dot u; val ud = u dot away; val uw = u dot w; val dw = away dot w; val k = uu - ud * ud
            var s = if (k > 1e-9) limit((uw - ud * dw) / k) else 0.0
            var t = s * ud - dw
            if (t < 0) { t = 0.0; s = limit(uw / uu) }
            return (a + u * s - start - away * t).length < radius
        }
        for (f in 0..4) {
            if (near(origin, joints[f][0], 13.0)) return true
            for (j in 0 until if (f == finger) 1 else 3) if (near(joints[f][j], joints[f][j + 1], 7.5)) return true
        }
        return false
    }
}

/** 两只手。[at] 的结果只取决于时间：快进、慢放、循环，同一时刻的姿势都一样。不能多个线程同时用。 */
class HandPerformer(notes: List<HandNote>, private val shape: HandShape) {
    val left = HandPose()
    val right = HandPose()
    internal val events = prepare(notes, shape)
    private val digits = shape.digits
    private val parts = listOf(Part(events, false, shape), Part(events, true, shape))
    private var lean = 0.0

    private class Target(var origin: V3 = V3(), val pads: Array<V3> = Array(5) { V3() })
    private val knots = List(2) { HashMap<Int, Guide>() }
    private val gestures = HashMap<Int, List<Target>>()
    private val finals = HashMap<Int, List<Target>>()
    private val sway = HashMap<Int, Double>()
    private inline fun <T> HashMap<Int, T>.memo(k: Int, make: () -> T): T = this[k] ?: make().also { if (size >= 256) clear(); this[k] = it }

    init { for (p in parts) { settle(p); p.calibrate { steer(p, it).position } } }

    /** 每个键按下的程度：正数右手，负数左手。 */
    fun keys(t: Double, out: DoubleArray = DoubleArray(88)): DoubleArray {
        out.fill(0.0)
        for (n in events) if (t >= n.down && t <= n.up) { val d = n.depression(t); val i = n.note.pitch - 21; if (d > abs(out[i])) out[i] = if (n.note.right) d else -d }
        return out
    }

    /** 快要按的键，越近数值越大（0–1），正数右手、负数左手。 */
    fun upcoming(t: Double, out: DoubleArray = DoubleArray(88)): DoubleArray {
        out.fill(0.0)
        for (n in events) if (n.time > t && n.time - t < Pace.LEAD) { val v = 1 - (n.time - t) / Pace.LEAD; val i = n.note.pitch - 21; if (v > abs(out[i])) out[i] = if (n.note.right) v else -v }
        return out
    }

    // ---- 手指 ----

    private fun exact(n: Strike, t: Double, side: Double) = V3(n.x * side, surface(n.dark, n.touchZ, n.depression(t)) + digits[n.finger - 1].radius, n.touchZ)

    private fun goal(t: Double, part: Part, i: Int, wrist: Guide, q: Q): Tip {
        val notes = part.fingers[i]; val k = after(notes, t); val prev = notes.getOrNull(k - 1); val next = notes.getOrNull(k); val side = part.side
        val homeX = if (i in 1..3) home[i] * (1 + 0.18 * wrist.wide) else home[i]
        val rest = q.turn(V3(homeX, 0.0, fingerZ[i])) + wrist.position
        val neutral = V3(rest.x, fingerY[i] + wrist.idle * 10 + wrist.leap + limit(wrist.position.y - 51, -3.0, 4.0), rest.z)
        val a = if (prev != null) t - prev.leave else INF
        val b = if (next != null) next.down - t else INF
        if (a <= 0 || b <= 0) { val n = if (b <= 0) next!! else prev!!; return Tip(exact(n, t, side), 1.0, n, true) }
        // 刚松开的键先抬起来；同一个键马上再弹一次，就只抬一下，不离开
        val holding = 1 - smoother(a / Pace.LET_GO)
        val stay = if (prev != null && prev.note.pitch == next?.note?.pitch) 1 - smoother((a + b - 0.3) / 0.5) else 0.0
        var from = neutral
        if (prev != null) { val m = mix(exact(prev, t, side), neutral, (1 - holding) * (1 - stay)); from = V3(m.x, m.y + 5 * sin(PI * limit(a / Pace.LET_GO)), m.z) }
        if (next == null || b >= Pace.LEAD) return Tip(from, 0.9999 * holding, if (holding > 0) prev else null, false)
        // 再平着移到下一个键上方，悬停，最后一刻落下
        val lead = min(Pace.LEAD, a + b); val settle = min(Pace.SETTLE, lead * 0.35); val target = exact(next, t, side)
        val over = 1 - smoother((b - settle) / max(0.05, lead - settle)); val drop = 1 - smoother(b / settle); val arc = sin(PI * over)
        val p = mix(from, target, over)
        val y = mix(from.y, target.y + Pace.HOVER * (1 - drop), over) + arc * min(if (i == 0) 5.0 else 12.0, 3 + abs(from.x - target.x) * 0.09)
        // 拇指从手掌下面穿过去时贴着键面走，黑键旁边先往外让
        val z = p.z + if (i == 0) arc * (if (next.dark || prev?.dark == true) 26 else 6) else 0.0
        val coming = 0.94 * over + 0.0599 * drop; val leaving = 0.9999 * holding
        return Tip(V3(p.x, y, z), max(max(coming, leaving), 0.985 * stay), if (leaving > coming) prev else next, false)
    }

    private fun push(tips: List<Tip>, i: Int, j: Int, gap: Double) {
        val a = tips[i]; val b = tips[j]; val d = gap - (b.pos.x - a.pos.x)
        if (d <= 0) return
        val fa = if (a.fixed) 0.0 else 1 - a.pin; val fb = if (b.fixed) 0.0 else 1 - b.pin; val s = fa + fb
        if (s < 1e-5) return
        a.pos = V3(a.pos.x - d / s * fa, a.pos.y, a.pos.z); b.pos = V3(b.pos.x + d / s * fb, b.pos.y, b.pos.z)
    }

    /** 除拇指外，手指左右顺序不能交叉。 */
    private fun uncross(tips: List<Tip>, wide: Double, passes: Int) {
        for (k in 0 until passes) {
            for (step in 1..3) {
                val i = if (k % 2 == 0) step else 4 - step; val base = if (i == 3) mix(19.0, 21.0, wide) else mix(19.5, 22.0, wide)
                push(tips, i, i + 1, max(if (i == 3) 16.0 else 17.0, base - limit(abs(tips[i].pos.z - tips[i + 1].pos.z) - 5, 0.0, 10.0) * 0.35))
            }
            for (i in 1..3) for (j in i + 2..4) push(tips, i, j, (j - i) * 16.0)
        }
    }

    private fun open(tips: List<Tip>, wide: Double) {
        uncross(tips, wide, 3)
        repeat(3) {
            val pulls = DoubleArray(5)
            for (i in 1..3) {
                val excess = tips[i + 1].pos.x - tips[i].pos.x - (if (i == 3) mix(23.5, 32.0, wide) else mix(24.0, 40.0, wide))
                if (excess <= 0) continue
                val fa = if (tips[i].fixed) 0.0 else (1 - tips[i].pin).pow(1.35); val fb = if (tips[i + 1].fixed) 0.0 else (1 - tips[i + 1].pin).pow(1.35)
                if (fa + fb < 1e-4) continue
                val wa = if (i == 3) fa * 1.35 else fa; val pull = 0.65 * excess / max(0.25, wa + fb)
                pulls[i] += pull * wa; pulls[i + 1] -= pull * fb
            }
            for (i in 0..4) if (pulls[i] != 0.0) tips[i].pos = V3(tips[i].pos.x + pulls[i], tips[i].pos.y, tips[i].pos.z)
            uncross(tips, wide, 1)
        }
        // 无名指和小指的筋连在一起，小指伸远时无名指会跟着
        if (!tips[3].touch && tips[3].pin < 0.72 && tips[4].pos.x - tips[2].pos.x > 30) {
            val free = 1 - tips[3].pin; val p = tips[3].pos; val a = tips[2].pos; val b = tips[4].pos
            val x = mix(p.x, mix(a.x, b.x, 0.57), free * 0.62)
            val k = free * max(tips[4].pin, 0.25) * 0.22
            tips[3].pos = if (k > 0.005) V3(x, max(digits[3].radius + 2, mix(p.y, mix(a.y, b.y, 0.57), k)), mix(p.z, mix(a.z, b.z, 0.57), k)) else V3(x, p.y, p.z)
            uncross(tips, wide, 2)
        }
        // 只有拇指可以从别的手指下面过
        if (!tips[0].fixed) for (i in 1..2) {
            val p = tips[0].pos
            val tuck = ease((47 - (tips[i].pos.x - p.x)) / 50) * ease((1 - tips[0].pin) * 1.18)
            tips[0].pos = V3(p.x, p.y, p.z + tuck * limit(tips[i].pos.z + 29 - p.z, 0.0, 57.0))
        }
    }

    private val bend = DoubleArray(3)

    private fun trace(i: Int, tip: Tip, points: Array<V3>, q: Q) {
        val d = digits[i]
        val v = tip.pos - points[0]; val distance = v.length
        val dir = if (distance < 0.001) V3(0.0, -1.0, 0.0) else v / distance
        val flat = if (i == 0) 0.0 else ease((distance / d.reach - 0.88) / 0.09) * (if (i == 4) max(0.35, tip.pin) else tip.pin)
        val up: V3
        if (i == 0) {
            val curl = ease((1 - tip.pin) * 3.22); val u = V3(-0.89, 0.82 - curl * 0.39, -0.31 + curl * 0.76)
            up = (u - dir * (u dot dir)).unit()
        } else {
            val right = q.turn(V3(1.0, 0.0, 0.0)); val sag = right.cross(dir)
            up = if (sag.lengthSquared > 0.01 && sag.y > 0.25) sag.unit() else { val u = q.turn(V3(limit((dir dot right) * 0.18, -0.08, 0.08), 1.0, -1.35)); (u - dir * (u dot dir)).unit() }
        }
        flex(d.length, distance, i == 0, flat, bend)
        for (j in 0..2) {
            val c = cos(bend[j]) * d.length[j]; val s = sin(bend[j]) * d.length[j]; val p = points[j]
            points[j + 1] = V3(p.x + dir.x * c + up.x * s, p.y + dir.y * c + up.y * s, p.z + dir.z * c + up.z * s)
        }
    }

    /** 指节上的取样点：下标从指根数，单数是两个关节的中点。 */
    private fun knuckles(joints: Array<Array<V3>>) = Array(5) { f -> Array(7) { s -> if (s % 2 == 0) joints[f][s shr 1] else mix(joints[f][s shr 1], joints[f][(s shr 1) + 1], 0.5) } }

    private fun shove(tip: Tip, i: Int, o: V3) {
        if (o.lengthSquared < 0.0001) return
        val p = tip.pos; val ground = mix(digits[i].radius + 1, 21.8, ease((-p.z - 41) / 17))
        val y = if (o.y < 0) max(o.y, min(0.0, ground - p.y)) else o.y
        val z = if (o.z < 0 && p.y < ground + 2) o.z * ease((p.z + 57) / 16) else o.z
        tip.pos = V3(p.x + o.x, p.y + y, p.z + z)
    }

    /** 闲着的手指让开按着的手指，不互相穿过。 */
    private fun avoid(tips: List<Tip>, joints: Array<Array<V3>>, q: Q, wide: Double) {
        val freedom = DoubleArray(5) { if (tips[it].fixed) 0.0 else ease((1 - tips[it].pin) * 5.6) }
        for (round in 0..3) {
            var changed = false
            val offsets = Array(5) { V3() }
            for (i in 0..4) trace(i, tips[i], joints[i], q)
            val k = knuckles(joints)
            for (i in 0..3) for (j in i + 1..4) {
                val total = freedom[i] + freedom[j]
                if (total < 0.001) continue
                var largest = 0.0; var best = V3()
                for (s in 2..6) {
                    val a = k[i][s]; val ra = (if (i == 0) 10.1 else 8.7) - (s - 2) * 0.36
                    for (r in 2..6) {
                        val b = k[j][r]; val dx = b.x - a.x; val dy = b.y - a.y; val dz = b.z - a.z
                        val radius = ra + (if (j == 4) 7.5 else 8.68) - (r - 2) * 0.35; val dsq = dx * dx + dy * dy + dz * dz
                        if (dsq > radius * radius) continue
                        val len = sqrt(dsq)
                        if (radius - len <= largest) continue
                        largest = radius - len
                        best = if (len < 0.01) V3(1.0, 0.0, 0.0) else V3(dx, dy, dz).unit()
                        if (i >= 1 && best.x < 0.32) best = V3(0.32, best.y, best.z).unit()
                    }
                }
                if (largest < 0.01) continue
                val strength = min(5.0, largest * 0.79) / max(1.0, total)
                offsets[i] = offsets[i] - best * (strength * freedom[i]); offsets[j] = offsets[j] + best * (strength * freedom[j]); changed = true
            }
            if (!changed) break
            for (i in 0..4) shove(tips[i], i, offsets[i])
            uncross(tips, wide, 2)
        }
        for (i in 0..4) trace(i, tips[i], joints[i], q)
    }

    private fun reach(start: V3, roots: List<V3>, tips: List<Tip>, onlyTouching: Boolean = false): V3 {
        var origin = start
        for (round in 0..7) for (j in 0..4) {
            val i = if (round % 2 == 0) j else 4 - j; val tip = tips[i]; val pin = if (onlyTouching && !tip.touch) 0.0 else tip.pin
            if (pin < 0.45 || (round > 3 && !tip.touch)) continue
            var delta = tip.pos - roots[i] - origin
            val n = delta.length; val d = digits[i].reach
            if (n < 0.01) continue
            val over = n - limit(n, d * (if (i == 0) 0.684 else 0.49), d * 0.993)
            if (over == 0.0) continue
            if (over < 0) delta = V3(delta.x, delta.y * 0.35, if (delta.z > 0) -delta.z * 0.5 else delta.z)
            val o = origin + delta * (pin.pow(8) * over / n)
            origin = V3(o.x, max(o.y, 33.2), o.z)
        }
        return origin
    }

    private fun clampFree(tips: List<Tip>, origin: V3, roots: List<V3>, wide: Double) {
        for (i in 1..3) {
            val tip = tips[i]
            if (tip.touch || tip.pin >= 0.25) continue
            val start = origin + roots[i]; val reach = digits[i].reach; val maxLat = reach * 0.78; val dx = tip.pos.x - start.x
            if (abs(dx) > maxLat) {
                val lo = tips[i - 1].pos.x + 15.2; val hi = tips[i + 1].pos.x - 15.2
                if (lo <= hi) tip.pos = V3(limit(start.x + (if (dx > 0) maxLat else -maxLat), lo, hi), tip.pos.y, tip.pos.z)
            }
            val cur = tip.pos - start; val len = cur.length; val maxLen = reach * 0.94
            if (len > maxLen) {
                val target = mix(len, maxLen, 1 - tip.pin / 0.25); val remain = max(0.06 * target * target, target * target - cur.x * cur.x); val yz = hypot(cur.y, cur.z)
                if (yz > 0.01) { val s = min(1.0, sqrt(remain) / yz); tip.pos = V3(tip.pos.x, start.y + cur.y * s, start.z + cur.z * s) }
                val total = (tip.pos - start).length
                if (total > target) tip.pos = start + (tip.pos - start) * (target / total)
            }
        }
        uncross(tips, wide, 1)
    }

    // ---- 手腕 ----

    /** 手腕往够得着的方向修正。 */
    private fun steer(part: Part, t: Double): Guide {
        val (wrist, recent) = part.phrase(t)
        val q = wrist.rotation()
        var origin = wrist.position
        class Anchor(val point: V3, val far: Double, val near: Double, val weight: Double)
        val anchors = recent.mapNotNull { n ->
            val dt = max(0.0, max(n.down - t, t - n.leave))
            if (dt > 0.26) return@mapNotNull null
            val i = n.finger - 1; val r = digits[i].reach
            Anchor(exact(n, t, part.side) - q.turn(digits[i].joints[0]), r * (if (i == 0) 0.95 else 0.939) + dt * (143 + 4250 * dt), r * (if (i == 0) 0.684 else 0.49) - dt * 180, smoother(1 - dt / 0.26))
        }
        for (round in 0..5) for (k in anchors.indices) {
            val a = anchors[if (round % 2 == 1) k else anchors.size - 1 - k]
            val v = a.point - origin; val n = v.length
            if (n < 0.01) continue
            val o = if (n > a.far) origin + V3(v.x, v.y * 0.385, v.z) * (a.weight * (n - a.far) / n)
            else if (n < a.near) origin + V3(v.x, v.y * 0.28, if (v.z > 0) -v.z * 0.5 else v.z) * (a.weight * 0.75 * (n - a.near) / n)
            else continue
            origin = V3(o.x, max(36.5, o.y), o.z)
        }
        wrist.position = origin
        return wrist
    }

    /** 白键上的落点往里挪一点，手指不至于竖着戳键。 */
    private fun settle(part: Part) {
        for (n in part.all) {
            if (n.dark || n.finger == 1) continue
            val d = digits[n.finger - 1]
            var knuckle = V3()
            for (t in doubleArrayOf(n.time, n.release)) { val w = steer(part, t); knuckle += (w.rotation().turn(d.joints[0]) + w.position) * 0.5 }
            val height = knuckle.y - d.radius; val used = height * height + sq(n.x * part.side - knuckle.x)
            val long = sqrt(max(0.0, sq(d.reach * 0.93) - used)); val upright = sqrt(max(0.0, sq(height / 1.15) - (used - height * height)))
            val deepest = mix(112.0, 48.0, ease((abs(n.x * part.side - knuckle.x) - 14) / 18))
            part.place(n, limit(min(upright, long) - knuckle.z, -n.touchZ, max(-n.touchZ, deepest)))
        }
    }

    private val binomial = doubleArrayOf(1.0, 4.0, 6.0, 4.0, 1.0)

    private fun path(k: Int, t: Double): Guide {
        val i = floor(t * 40).toInt(); val u = t * 40 - i; val s = 1 - u
        val spline = doubleArrayOf(cube(s), 3 * cube(u) - 6 * u * u + 4, 3 * cube(s) - 6 * s * s + 4, cube(u))
        val out = Guide()
        for (j in 0..7) {
            var w = 0.0
            for (m in max(0, j - 4)..min(3, j)) w += spline[m] * binomial[j - m] / 96
            val f = i + j - 3
            val p = knots[k].memo(f) { steer(parts[k], f / 40.0) }
            out.position += p.position * w; out.pitch += p.pitch * w; out.yaw += p.yaw * w; out.roll += p.roll * w; out.leap += p.leap * w; out.idle += p.idle * w; out.wide += p.wide * w; out.deep += p.deep * w
        }
        return out
    }

    private fun withdraw(h: Guide, rest: Double) {
        if (rest <= 0) return
        val s = smoother(rest); val p = h.position
        h.position = V3(mix(p.x, 133.0, s), mix(p.y, 58.0, s) + 14 * sin(rest * PI), mix(p.z, 355.0, smoother(limit(rest * 1.22))))
        h.pitch = mix(h.pitch, -0.086, s); h.yaw = mix(h.yaw, 0.153, s); h.roll = mix(h.roll, -0.132, s); h.leap *= 1 - s
    }

    private fun guides(t: Double): Pair<Guide, Guide> {
        val l = path(0, t); val r = path(1, t); val lapL = parts[0].rest(t); val lapR = parts[1].rest(t)
        withdraw(l, lapL); withdraw(r, lapR)
        // 两手靠近时互相让开
        val onKeys = (1 - ease((lapL - 0.45) / 0.35)) * (1 - ease((lapR - 0.45) / 0.35)); val zNear = 1 - ease((abs(l.position.z - r.position.z) - 85) / 95); val distance = l.position.x + r.position.x
        if (onKeys > 0.001 && zNear > 0.001 && distance < 138) {
            val le = (1 - l.idle) * (1 - lapL); val re = (1 - r.idle) * (1 - lapR); val ls = 0.5 + 0.32 * tanh((re - le) * 2.5); val rs = 1 - ls
            val push = limit((138 - distance) * onKeys * zNear, 0.0, 72.0)
            l.position += V3(push * ls); r.position += V3(push * rs); l.yaw -= push * ls * 0.0024; r.yaw -= push * rs * 0.0024
            val cross = ease((118 - distance) / 68) * onKeys * zNear
            if (cross > 0.001) {
                val bias = re - le + 0.18 + limit((l.position.y - r.position.y) * 0.012, -0.12, 0.12); val lo = 0.5 + 0.5 * tanh(bias * 4.5); val ro = 1 - lo
                val nl = max(0.0, r.position.y + 44 - l.position.y) * cross; val nr = max(0.0, l.position.y + 44 - r.position.y) * cross
                l.position += V3(0.0, nl * lo, cross * 26 * lo * (1 - le)); r.position += V3(0.0, nr * ro, cross * 26 * ro * (1 - re))
            }
        }
        return l to r
    }

    // ---- 先估一遍两手的姿势，再在时间上抹平 ----

    private class Draft(val origin: V3, val tips: List<Tip>, val joints: Array<Array<V3>>, val rot: Q)

    private fun draft(t: Double, part: Part, wrist: Guide): Draft {
        val q = wrist.rotation(); val roots = digits.map { q.turn(it.joints[0]) }
        val tips = List(5) { goal(t, part, it, wrist, q) }; val joints = Array(5) { Array(4) { V3() } }
        val origin = reach(wrist.position, roots, tips)
        val shift = origin - wrist.position; val active = (0..4).filter { tips[it].touch || tips[it].pin >= 0.92 }
        for (i in 0..4) {
            val tip = tips[i]
            if (tip.touch || tip.pin <= 0 || tip.pin >= 0.92) continue
            var fade = 1.0
            for (k in active) {
                val a = tip.event; val b = tips[k].event
                if (a != null && b != null && max(a.down, b.down) <= min(a.leave, b.leave) + 0.015) continue
                val sep = abs(tip.pos.x - tips[k].pos.x)
                if (sep > 136) fade = min(fade, 1 - ease((sep - 136) / 36))
            }
            tip.pin *= fade
        }
        val anchored = BooleanArray(5) { val tip = tips[it]; tip.touch || (tip.pin >= 0.42 && (tip.event == null || t <= tip.event.leave + 0.05) && abs(tip.pos.x - origin.x) <= 98) }
        var spanMax = 0.0
        for (l in 0..3) if (anchored[l]) for (r in l + 1..4) if (anchored[r]) {
            val span = tips[r].pos.x - tips[l].pos.x
            if (span > 172) continue
            val a = tips[l].event; val b = tips[r].event
            if ((tips[l].touch && tips[r].touch) || a == null || b == null || max(a.down, b.down) <= min(a.leave, b.leave) + 0.035) spanMax = max(spanMax, span)
        }
        val outer = tips[4].pos.x - tips[0].pos.x
        if (outer <= 172 && tips[0].pin >= 0.35 && tips[4].pin >= 0.35) spanMax = max(spanMax, outer)
        val spread = max(wrist.wide, ease((spanMax - 98) / 48)); val starts = roots.map { it + origin }
        val baseX = DoubleArray(5) { starts[it].x + mix(CLOSED[it], OPENED[it], spread) + wrist.yaw * fingerZ[it] * 0.35 }
        val anchorX = DoubleArray(5) { i -> if (anchored[i]) tips[i].pos.x else if (i == 0) min(tips[i].pos.x, baseX[0]) else if (i == 4) max(tips[i].pos.x, baseX[4]) else baseX[i] }
        val hasLeft = anchored[0] || spread > 0.08; val hasRight = anchored[4] || spread > 0.08
        for (i in 0..4) {
            val tip = tips[i]
            if (tip.touch) continue
            val p = tip.pos + shift * (1 - tip.pin)
            var targetX = baseX[i]
            if (i >= 1) {
                val li = (i - 1 downTo 0).firstOrNull { anchored[it] || (it == 0 && hasLeft) } ?: -1
                val ri = if (i == 4) -1 else (i + 1..4).firstOrNull { anchored[it] || (it == 4 && hasRight) } ?: -1
                var slot = baseX[i]
                if (li >= 0 && ri >= 0 && anchorX[ri] - anchorX[li] > (ri - li) * 18.0 && anchorX[ri] - anchorX[li] <= 172) slot = mix(anchorX[li], anchorX[ri], (webFractions[i] - webFractions[li]) / (webFractions[ri] - webFractions[li]))
                else if (li >= 1) slot = max(baseX[i], anchorX[li] + (i - li) * mix(22.0, 23.5, spread))
                else if (ri in 0..3) slot = min(baseX[i], anchorX[ri] - (ri - i) * mix(22.0, 23.5, spread))
                val half = digits[i].reach * 0.55
                targetX = mix(baseX[i], limit(limit(slot, baseX[i] - 25, baseX[i] + 27), starts[i].x - half, starts[i].x + half), 0.78)
            }
            tip.pos = V3(mix(p.x, targetX, (1 - tip.pin).pow(1.08)), p.y, p.z)
        }
        open(tips, spread)
        for (i in 0..4) {
            val tip = tips[i]
            if (tip.touch) continue
            val start = starts[i]; val pin = tip.pin; val px = tip.pos.x; var y = tip.pos.y; var z = tip.pos.z
            y = min(y, max(23.0, start.y - (if (i == 0) 6 else 16)))
            y = max(y, mix(y, mix(digits[i].radius + 2, 22.0, ease((-z - 43) / 17)), ease((1 - pin) * 5)))
            val flank = if (i in 1..3) 0.5 * ((if (tips[i - 1].touch) 1 else 0) + (if (tips[i + 1].touch) 1 else 0)) else 0.0
            val l = digits[i].reach * (if (i == 0) SHARE[0] else mix(SHARE[i] - ease(wrist.leap / 18) * 0.022, if (i == 4) 0.946 else 0.924, spread * (1 - flank * 0.65)))
            val x = px - start.x; val spanY = sqrt(max(0.04 * l * l, l * l * 0.92 - x * x))
            if (abs(y - start.y) > spanY) y = start.y - min(start.y - y, spanY)
            val h = y - start.y; val forward = sqrt(max(l * l - x * x - h * h, 0.015 * l * l))
            // 弹白键时闲着的手指弯起来，悬在白键上方，不伸到黑键中间去
            val rest = if (i == 0) start.z - forward else max(start.z - forward, mix(hoverZ[i], start.z - forward, wrist.deep))
            z = mix(z, rest, ease(1 - pin))
            // 弯起来的手指落低一些，贴近键面，不悬在半空
            val curl = ease((rest - (start.z - forward)) / 14) * ease(1 - pin)
            y = mix(y, min(y, digits[i].radius + 4.5), curl)
            if (z < -48) y = max(y, mix(y, 23.85 + 0.52 * wrist.leap, ease((-z - 48) / 10) * ease((1 - pin) * 5)))
            tip.pos = V3(px, y, z)
        }
        val by = DoubleArray(5) { tips[it].pos.y }; val bz = DoubleArray(5) { tips[it].pos.z }
        for (i in 1..3) {
            val tip = tips[i]
            if (tip.touch || tip.pin >= 0.3) continue
            val w = 0.22 * (1 - tip.pin / 0.3); val low = mix(digits[i].radius + 2, 22.0, ease((-tip.pos.z - 43) / 17))
            tip.pos = V3(tip.pos.x, max(low, mix(by[i], 0.5 * (by[i - 1] + by[i + 1]), w)), mix(bz[i], 0.5 * (bz[i - 1] + bz[i + 1]), w))
        }
        open(tips, spread)
        clampFree(tips, origin, roots, spread)
        for (i in 0..4) joints[i][0] = origin + roots[i]
        avoid(tips, joints, q, spread)
        return Draft(origin, tips, joints, q)
    }

    /** 两只手的手指和手掌互不穿过。 */
    private fun separate(lo: V3, lt: List<Tip>, lj: Array<Array<V3>>, lq: Q, ro: V3, rt: List<Tip>, rj: Array<Array<V3>>, rq: Q) {
        val gap = ro.x + lo.x
        if (gap > 240 || abs(lo.z - ro.z) > 190 || abs(lo.y - ro.y) > 120) return
        val fl = DoubleArray(5) { if (lt[it].fixed) 0.0 else ease((1 - lt[it].pin) * 4.5) }; val fr = DoubleArray(5) { if (rt[it].fixed) 0.0 else ease((1 - rt[it].pin) * 4.5) }
        if (fl.none { it > 0.001 } && fr.none { it > 0.001 }) return
        val normal = gap > 20
        for (round in 0..3) {
            var changed = false
            val ol = Array(5) { V3() }; val or = Array(5) { V3() }
            for (i in 0..4) { trace(i, lt[i], lj[i], lq); trace(i, rt[i], rj[i], rq) }
            val kl = knuckles(lj); val kr = knuckles(rj)
            for (f in kl) for (s in f.indices) f[s] = f[s].flipped()
            val palmL = listOf(mix(lo, lj[0][0], 0.55).flipped(), mix(lo, lj[1][0], 0.55).flipped()); val palmR = listOf(mix(ro, rj[0][0], 0.55), mix(ro, rj[1][0], 0.55))
            for (i in 0..4) for (j in 0..4) {
                val total = fl[i] + fr[j]
                if (total < 0.001) continue
                var largest = 0.0; var dir = V3()
                for (s in 1..6) {
                    val a = kl[i][s]; val ra = (if (i == 0) 12.2 else 9.4) - (s - 1) * 0.35
                    for (r in 1..6) {
                        val b = kr[j][r]; val dx = b.x - a.x; val dy = b.y - a.y; val dz = b.z - a.z
                        val radius = ra + (if (j == 0) 12.2 else 9.4) - (r - 1) * 0.35 + 2.5; val dsq = dx * dx + dy * dy + dz * dz
                        if (dsq > radius * radius) continue
                        val len = sqrt(dsq)
                        if (radius - len <= largest) continue
                        largest = radius - len
                        val m = max(len, 1.0)
                        dir = (if (normal) V3(max(0.75, dx / m), dy / m * 0.45, dz / m * 0.25) else V3(dx / m * 0.25, (if (lo.y >= ro.y) -1 else 1) * 0.92, dz / m * 0.25)).unit()
                    }
                }
                if (largest < 0.05) continue
                val strength = min(10.0, largest * 0.85) / max(0.6, total)
                if (fl[i] > 0.001) { val w = strength * fl[i]; ol[i] += V3(dir.x * w, max(-dir.y * w, if (normal) 0.18 * w else -dir.y * w), if (i == 0) max(-dir.z * w, 0.22 * w) else -dir.z * w) }
                if (fr[j] > 0.001) { val w = strength * fr[j]; or[j] += V3(dir.x * w, max(dir.y * w, if (normal) 0.18 * w else dir.y * w), if (j == 0) max(dir.z * w, 0.22 * w) else dir.z * w) }
                changed = true
            }
            fun palms(p: V3, i: Int, all: List<V3>, free: Double, sign: Double): V3 {
                var sum = V3()
                for (palm in all) {
                    val delta = p - palm; val radius = (if (i == 0) 11.5 else 9.0) + 21.0; val dsq = delta.lengthSquared
                    if (dsq >= radius * radius) continue
                    val len = sqrt(dsq); val pen = min(10.0, (radius - len) * 0.8) * free; val u = delta / max(len, 1.0)
                    val d = V3(if (normal) 0.75 * sign else u.x * 0.3, max(0.55, u.y), max(0.15, u.z)).unit()
                    sum += V3(d.x * sign, d.y, d.z) * pen; changed = true
                }
                return sum
            }
            for (i in 0..4) {
                if (fl[i] > 0.001) for (s in 2..6) ol[i] += palms(kl[i][s], i, palmR, fl[i], -1.0)
                if (fr[i] > 0.001) for (s in 2..6) or[i] += palms(kr[i][s], i, palmL, fr[i], 1.0)
            }
            if (!changed) break
            for (i in 0..4) { shove(lt[i], i, ol[i]); shove(rt[i], i, or[i]) }
            uncross(lt, 0.0, 2); uncross(rt, 0.0, 2)
        }
    }

    private fun gesture(t: Double): List<Target> {
        val center = t * 50; val first = floor(center).toInt() - 5
        val out = List(2) { Target() }; var total = 0.0
        for (i in first until first + 12) {
            val pose = gestures.memo(i) {
                val time = i / 50.0; val (l, r) = guides(time)
                val a = draft(time, parts[0], l); val b = draft(time, parts[1], r)
                separate(a.origin, a.tips, a.joints, a.rot, b.origin, b.tips, b.joints, b.rot)
                listOf(Target(a.origin, Array(5) { a.tips[it].pos }), Target(b.origin, Array(5) { b.tips[it].pos }))
            }
            total += gather(out, pose, exp(-sq((i - center) / 1.99)))
        }
        return out.onEach { o -> o.origin /= total; for (f in 0..4) o.pads[f] /= total }
    }

    private fun gather(out: List<Target>, pose: List<Target>, w: Double): Double {
        for (k in 0..1) { out[k].origin += pose[k].origin * w; for (f in 0..4) out[k].pads[f] += pose[k].pads[f] * w }
        return w
    }

    // ---- 某一时刻的最终姿势 ----

    /** 避让是一段一段算的，偶尔会跳。每 10 毫秒取一次结果再抹平；快按下和正按着的手指不参与，保证准。 */
    private fun smooth(t: Double) {
        val center = t * 100; val first = floor(center).toInt() - 7
        val out = List(2) { Target() }; var total = 0.0
        for (i in first until first + 16) {
            val pose = finals.memo(i) { solve(i / 100.0); listOf(left, right).map { h -> Target(h.origin, Array(5) { h.tips[it].pos }) } }
            total += gather(out, pose, exp(-sq((i - center) / 3.6)))
        }
        solve(t)
        for ((k, h) in listOf(left, right).withIndex()) {
            val part = parts[k]; val roots = digits.map { h.rot.turn(it.joints[0]) }
            for (f in 0..4) {
                val notes = part.fingers[f]; val n = after(notes, t); val tip = h.tips[f]
                val near = min(if (n > 0) t - notes[n - 1].leave else INF, if (n < notes.size) notes[n].down - t else INF)
                val sharp = 1 - ease(near / Pace.BLEND)
                val p = mix(out[k].pads[f] / total, tip.pos, sharp)
                tip.pos = if (tip.touch) p else V3(p.x, max(p.y, mix(floorUnder(p, f, part.side), p.y, sharp)), p.z)
            }
            // 抹平后的手腕也要够得着正按着的键
            h.origin = reach(out[k].origin / total, roots, h.tips, true)
            for (f in 0..4) { h.joints[f][0] = h.origin + roots[f]; trace(f, h.tips[f], h.joints[f], h.rot) }
        }
    }

    private val blacks = shape.keys.filter { it.black }

    /** 没在弹的手指，指腹不能低过下面的键：正上方是黑键就抬到黑键上面。 */
    private fun floorUnder(p: V3, i: Int, side: Double): Double {
        if (p.z > 4) return -1000.0
        val x = p.x * side; val base = digits[i].radius + 1.2; val deep = ease((-p.z - 44) / 10)
        if (deep <= 0) return base
        val k = blacks.minBy { abs(it.x - x) }
        return base + 12.5 * (1 - ease((abs(x - k.x) - 6.2) / 2.5)) * deep
    }

    fun at(t: Double) {
        smooth(t)
        finish(left, t, parts[0]); finish(right, t, parts[1])
    }

    private fun swayX(p: Part, t: Double) = mix(p.phrase(t).first.position.x, 133.0, p.rest(t))

    private fun solve(t: Double) {
        val (l, r) = guides(t); val path = gesture(t)
        var body = 0.0; var weight = 0.0
        val phase = t * 6 + 0.56; val k0 = floor(phase).toInt()
        for (k in k0 - 5..k0 + 6) {
            val p = sway.memo(k) { limit((swayX(parts[1], k / 6.0) - swayX(parts[0], k / 6.0)) * 0.32, -154.0, 154.0) }
            val w = exp(-sq((k - phase) / 2.07)); body += p * w; weight += w
        }
        lean = body / weight
        pose(left, t, parts[0], l, path[0]); pose(right, t, parts[1], r, path[1])
        separate(left.origin, left.tips, left.joints, left.rot, right.origin, right.tips, right.joints, right.rot)
    }

    private fun pose(h: HandPose, t: Double, part: Part, wrist: Guide, path: Target) {
        val q = wrist.rotation(); val roots = digits.map { q.turn(it.joints[0]) }
        h.rot = q
        val tips = List(5) { goal(t, part, it, wrist, q) }
        for (i in 0..4) {
            val tip = tips[i]
            if (tip.pin == 1.0) continue
            val pin = tip.pin; val free = ease((1 - pin) * 9)
            val p = mix(tip.pos, path.pads[i], free); var z = p.z
            // 先抬过旁边的键，再往里走
            val e = tip.event
            if (e != null && !e.dark && i > 0) z -= min(0.0, z - e.touchZ) * 0.48 * (1 - ease((p.y - 8) / 19)) * ease(pin * 2.2)
            tip.pos = V3(p.x, max(p.y, mix(p.y, mix(digits[i].radius + 1, 21.9, ease((-z - 42) / 14)), free)), z)
        }
        open(tips, wrist.wide)
        h.origin = reach(path.origin, roots, tips)
        for (i in 0..4) h.joints[i][0] = h.origin + roots[i]
        avoid(tips, h.joints, q, wrist.wide)
        clampFree(tips, h.origin, roots, wrist.wide)
        for (i in 0..4) trace(i, tips[i], h.joints[i], q)
        h.tips = tips
    }

    /** 指腹离键面的高度取决于最末一节弯多少。 */
    private fun support(i: Int, b: Bone, n: Strike, t: Double): Double {
        val a = KEY_TRAVEL * n.depression(t); val slope = tan(a); val edgeZ = sin(a); val q = b.q
        // 旋转矩阵只算一次，指腹上的点很多
        val cx = q.turn(V3(1.0, 0.0, 0.0)); val cy = q.turn(V3(0.0, 1.0, 0.0)); val cz = q.turn(V3(0.0, 0.0, 1.0))
        var clearance = 0.0
        for (p in shape.pads[i]) {
            val vz = cx.z * p.x + cy.z * p.y + cz.z * p.z
            var h = -(cx.y * p.x + cy.y * p.y + cz.y * p.z) - slope * vz
            if (n.dark) {
                val edge = max(0.0, abs(cx.x * p.x + cy.x * p.y + cz.x * p.z) - 4.94); val nose = max(0.0, n.touchZ + vz + 62.4 - 27.5 * edgeZ)
                h -= edge * edge * 6 + min(2.12 * nose, 0.56 * nose * nose)
            } else if (n.touchZ + vz > 15 * edgeZ) continue
            clearance = max(clearance, h)
        }
        return clearance
    }

    private fun finish(h: HandPose, t: Double, part: Part) {
        val q = h.rot; val side = part.side; val rest = part.rest(t)
        h.bones[0] = bone(V3(), h.origin, q)
        for (i in 0..4) {
            val d = digits[i]; val tip = h.tips[i]; val points = h.joints[i]
            val weight = if (tip.event == null) 0.0 else ease((tip.pin - 0.73) / 0.27); val goalY = tip.pos.y; val count = if (weight > 0) 3 else 1
            for (pass in 0 until count) {
                trace(i, tip, points, q)
                var r = q
                for (j in 0..2) {
                    r = (Q.between(r.turn(d.dirs[j]), (points[j + 1] - points[j]).unit()) * r).unit()
                    h.bones[1 + i * 3 + j] = bone(d.joints[j], points[j], r)
                }
                if (pass < count - 1) tip.pos = V3(tip.pos.x, goalY + (support(i, h.bones[i * 3 + 3], tip.event!!, t) - d.radius - 0.074) * weight, tip.pos.z)
            }
            h.pads[i] = points[3]
        }
        if (rest > 0.38) {
            val down = V3(0.0, (h.origin.y + 86) * smoother((rest - 0.38) / 0.62), 0.0)
            h.origin -= down
            for (i in 0..4) { for (j in 0..3) h.joints[i][j] -= down; h.pads[i] -= down; h.tips[i].pos -= down }
            for (i in 0..15) h.bones[i].t -= down
        }
        val o = h.origin; val shoulder = lean * side + 177; val ex = shoulder + limit((o.x - shoulder) * 0.56 + 36, -112.0, 258.0); val ey = 33 + (o.y - 53) * 0.37
        h.elbow = V3(ex, ey, o.z + sqrt(max(8600.0, 266.0 * 266 - sq(o.x - ex) - sq(o.y - ey))))
        h.bones[16] = bone(V3(), o, Q.between(V3(0.0, 0.0, 1.0), (h.elbow - o).unit()))
    }

    private companion object {
        val CLOSED = doubleArrayOf(-34.0, -6.0, 0.7, 4.0, 10.0)
        val OPENED = doubleArrayOf(-35.0, -13.0, 2.0, 17.0, 27.0)
        val SHARE = doubleArrayOf(0.918, 0.898, 0.91, 0.9, 0.915)
    }
}
