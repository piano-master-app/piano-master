package app.pianomaster.score.hand

import app.pianomaster.score.PerfNote
import app.pianomaster.score.Fingering
import app.pianomaster.score.Hand
import app.pianomaster.score.Timeline
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 三维向量。单位毫米。 */
class V3(@JvmField val x: Double = 0.0, @JvmField val y: Double = 0.0, @JvmField val z: Double = 0.0) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = V3(x * k, y * k, z * k)
    operator fun div(k: Double) = V3(x / k, y / k, z / k)
    infix fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val lengthSquared get() = x * x + y * y + z * z
    val length get() = sqrt(lengthSquared)
    fun unit() = this * (1 / length)
    fun flipped() = V3(-x, y, z)
}

/** 四元数，表示旋转。 */
class Q(@JvmField val x: Double = 0.0, @JvmField val y: Double = 0.0, @JvmField val z: Double = 0.0, @JvmField val w: Double = 1.0) {
    operator fun times(o: Q) = Q(
        w * o.x + x * o.w + y * o.z - z * o.y, w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w, w * o.w - x * o.x - y * o.y - z * o.z,
    )
    fun turn(v: V3): V3 {
        val tx = 2 * (y * v.z - z * v.y); val ty = 2 * (z * v.x - x * v.z); val tz = 2 * (x * v.y - y * v.x)
        return V3(v.x + w * tx + y * tz - z * ty, v.y + w * ty + z * tx - x * tz, v.z + w * tz + x * ty - y * tx)
    }
    fun unit(): Q { val l = 1 / sqrt(x * x + y * y + z * z + w * w); return Q(x * l, y * l, z * l, w * l) }

    companion object {
        fun around(angle: Double, axis: V3): Q { val s = kotlin.math.sin(angle / 2); return Q(axis.x * s, axis.y * s, axis.z * s, kotlin.math.cos(angle / 2)) }
        /** 把单位向量 a 转到单位向量 b。 */
        fun between(a: V3, b: V3): Q {
            val r = (a dot b) + 1
            if (r < 1e-8) return (if (abs(a.x) > abs(a.z)) Q(-a.y, a.x, 0.0, 0.0) else Q(0.0, -a.z, a.y, 0.0)).unit()
            val v = a.cross(b); return Q(v.x, v.y, v.z, r).unit()
        }
    }
}

/** 一个要弹的音。时间单位是秒。 */
data class HandNote(val pitch: Int, val time: Double, val release: Double, val velocity: Double, val right: Boolean, val finger: Int)

/** 手和琴键的尺寸，来自 assets/hand/shape.json，两端用同一份。对应 Mac 端 PracticeKit/Hand/HandShape.swift。 */
class HandShape(json: String) {
    class Key(val black: Boolean, val x: Double, val low: Double, val high: Double, val stem: Double)
    class Digit(val joints: List<V3>, val radius: Double) {
        private val steps = (0..2).map { joints[it + 1] - joints[it] }
        val length = DoubleArray(3) { steps[it].length }
        val dirs = List(3) { steps[it] / length[it] }
        val reach = length.sum()
    }

    @Serializable private class File(val keys: List<List<Double>>, val rig: List<List<List<Double>>>, val pads: List<List<Double>>)

    val keys: List<Key>
    val digits: List<Digit>
    val pads: List<List<V3>>

    init {
        val f = Json.decodeFromString(File.serializer(), json)
        keys = f.keys.map { Key(it[0] == 1.0, it[1], it[2], it[3], (it[4] + it[5]) * 0.5) }
        digits = f.rig.mapIndexed { i, p -> Digit(p.map { V3(it[0], it[1], it[2]) }, doubleArrayOf(9.22, 7.28, 7.63, 7.42, 6.35)[i]) }
        pads = f.pads.map { p -> p.chunked(3) { V3(it[0], it[1], it[2]) } }
    }

    /** 键中心的横坐标。 */
    fun x(pitch: Int) = keys[pitch.coerceIn(21, 108) - 21].x

    /** 由时间轴和推荐指法得到要弹的音。没标手指的倚音略去，颤音、波音按实际弹的每一下来。 */
    fun notes(t: Timeline): List<HandNote> {
        val f = Fingering.recommend(t)
        return articulate(t.notes.filter { (!it.grace || finger(it) != null) && it.midi in 21..108 }.flatMap { n ->
            val main = finger(n) ?: f[n.index] ?: 3
            val right = n.hand == Hand.RIGHT
            fun note(p: PerfNote, finger: Int) = HandNote(p.midi, p.startMs / 1000, p.endMs / 1000, p.velocity / 127.0, right, finger)
            // 颤音、波音：没标手指时，邻音用旁边的手指；到了手的边上就一起往里挪一根
            val sides = n.strokes.filter { it.midi != n.midi }.map { (it.midi > n.midi) == right }
            val base = main.coerceIn(if (false in sides) 2 else 1, if (true in sides) 4 else 5)
            n.strokes.filter { it.midi in 21..108 }.map { s ->
                note(s, finger(s) ?: if (s.midi == n.midi) base else if ((s.midi > n.midi) == right) base + 1 else base - 1)
            }.ifEmpty { listOf(note(n, main)) }
        })
    }

    private fun finger(n: PerfNote) = n.finger?.firstOrNull()?.digitToIntOrNull()?.takeIf { it in 1..5 }

    /** 曲谱上的时值是连着的；手指要换键就得提前松开，离得越远松得越早。 */
    fun articulate(notes: List<HandNote>): List<HandNote> {
        val out = notes.sortedWith(compareBy({ it.time }, { it.pitch })).toMutableList()
        for (i in out.indices) {
            val n = out[i]
            val long = n.release - n.time
            var release = n.release - min(0.04, long * 0.12)
            fun cut(gap: Double, next: HandNote?) { if (next != null && next.time < release + gap) release = max(n.time + long * 0.55, next.time - min(gap, long * 0.42)) }
            // 只看之后几秒，长曲子也不慢
            var end = i + 1
            while (end < out.size && out[end].time < n.release + 1) end++
            val later = out.subList(i + 1, end).filter { it.time > n.time + 0.01 }
            later.firstOrNull { it.right == n.right && it.finger == n.finger }?.let { if (it.pitch != n.pitch) cut(0.13 + min(0.22, abs(x(it.pitch) - x(n.pitch)) * 0.0018), it) }
            cut(0.13, later.firstOrNull { it.pitch == n.pitch })
            // 换手位：后面的音用的手指要到另一边去（拇指可以从下面过，不算），先松开才过得去
            cut(0.2, later.firstOrNull { m -> m.right == n.right && m.finger != n.finger && m.finger > 1 && n.finger > 1 && (x(m.pitch) - x(n.pitch)) * (m.finger - n.finger) * (if (n.right) 1 else -1) < 0 })
            out[i] = n.copy(release = release)
        }
        return out
    }
}
