package app.pianomaster.score

import kotlin.math.abs

/**
 * 指法推荐。
 *
 * 每个时刻把一只手正按着的全部琴键（新按下的和还没松开的）看作一个手型，用动态规划求全曲总代价最小的
 * 手型序列。代价规则取自 Parncutt 等人 1997 年的钢琴指法模型（跨度表与第 1–12 条规则），并扩展到和弦、
 * 保持音和有停顿的换把。左手通过镜像复用右手规则。曲谱已标的指法作为固定条件。
 */
object Fingering {
    /** 各条规则的权重。默认值由标准音阶指法和人工标注的曲谱调出，见 FingeringTest。 */
    class Weights(val v: DoubleArray) {
        val stretch get() = v[0]; val smallThumb get() = v[1]; val smallOther get() = v[2]
        val largeThumb get() = v[3]; val largeOther get() = v[4]; val beyond get() = v[5]
        val weak get() = v[6]; val same get() = v[7]; val sameSize get() = v[8]; val repeatChange get() = v[9]
        val threeFour get() = v[10]; val fourBlack get() = v[11]; val thumbBlack get() = v[12]; val fiveBlack get() = v[13]
        val passLevel get() = v[14]; val passUp get() = v[15]; val moveFull get() = v[16]; val moveHalf get() = v[17]
        val moveSize get() = v[18]; val weakRun get() = v[19]; val chord get() = v[20]; val outer get() = v[21]; val ease get() = v[22]
        val scale get() = v[23]
        /** 长音按住多久以后，开始算作准备时间；以及折算比例。 */
        val prepareAfter get() = v[24]; val prepareRate get() = v[25]
        /** 慢速重复音换指。 */
        val repeatSlow get() = v[26]; val repeatFast get() = v[27]
        /** 五度、六度双音不用 1-5 指。 */
        val dyad get() = v[28]
    }

    val DEFAULT = Weights(doubleArrayOf(
        0.52, 1.39, 4.33, 0.22, 4.30, 1.23, 1.06, 26.06, 1.28, 1.16, 0.14, 2.93, 13.15, 1.03, 13.41, 35.60, 1.57, 0.84, 0.93, 0.10, 0.57, 0.44, 1.34, 4.10, 1597.52, 0.06, 4.0, 500.0, 6.0,
    ))

    /** 每对手指的跨度（半音）：极限最小、舒适最小、放松最小、放松最大、舒适最大、极限最大。 */
    private val SPAN: Array<Array<IntArray?>> = Array(6) { arrayOfNulls<IntArray>(6) }.also { t ->
        fun set(a: Int, b: Int, vararg v: Int) { t[a][b] = v }
        set(1, 2, -5, -3, 1, 5, 8, 10); set(1, 3, -4, -2, 3, 7, 10, 12); set(1, 4, -3, -1, 5, 9, 12, 14); set(1, 5, -1, 1, 7, 11, 13, 15)
        set(2, 3, 1, 1, 1, 2, 3, 5); set(2, 4, 1, 1, 3, 4, 5, 7); set(2, 5, 2, 2, 5, 6, 8, 10)
        set(3, 4, 1, 1, 1, 2, 2, 4); set(3, 5, 1, 1, 3, 4, 5, 7); set(4, 5, 1, 1, 1, 2, 3, 5)
    }

    private fun black(midi: Int) = Math.floorMod(midi, 12) in BLACK
    private val BLACK = setOf(1, 3, 6, 8, 10)

    /** 某时刻的手型。[keys] 为镜像后的音高，升序；[isNew] 标记哪些是新按下的。 */
    private class Shape(
        val notes: List<PerfNote>, val keys: IntArray, val dark: BooleanArray, val isNew: BooleanArray,
        /** 从上一个手型移过来的余地：前面的空隙，长音按住期间也算一部分。 */
        val gapMs: Double, val states: List<IntArray>,
        /** 处在音阶跑动里时，教材惯用的手指；否则为 0。 */
        val scaleFinger: Int = 0,
    )

    /** 返回 [Timeline.notes] 下标 → 手指（1–5）。放不下的音（如六个音的和弦）没有推荐。 */
    fun recommend(timeline: Timeline, useMarked: Boolean = true, weights: Weights = DEFAULT): Map<Int, Int> {
        val out = HashMap<Int, Int>()
        for (hand in Hand.entries) {
            val notes = timeline.notes.filter { it.hand == hand }
            if (notes.isEmpty()) continue
            val scale = scaleFingers(notes, hand) { timeline.measures[it.measure].written.fifths }
            Solver(weights).solve(notes, hand == Hand.LEFT, useMarked, scale, out)
        }
        return out
    }

    private val COMBOS: List<List<IntArray>> = (0..5).map { k ->
        (0 until 32).filter { Integer.bitCount(it) == k }.map { m -> (1..5).filter { m shr (it - 1) and 1 == 1 }.toIntArray() }
    }

    /** 值得标出来的音：每段开头、换把位和拇指穿越处。其余的顺着手型弹即可。 */
    fun keyPoints(timeline: Timeline, fingers: Map<Int, Int>): Set<Int> {
        val out = HashSet<Int>()
        for (hand in Hand.entries) {
            var anchor: Int? = null
            var lastEnd = 0.0
            for (step in timeline.notes.filter { it.hand == hand }.groupBy { it.tick }.toSortedMap().values) {
                val known = step.filter { it.index in fingers }
                if (known.isEmpty()) continue
                // 手的位置：由音高和手指反推拇指下面是哪个白键
                val now = known.map { n ->
                    val f = fingers.getValue(n.index) - 1
                    whiteIndex(n.midi) + if (hand == Hand.RIGHT) -f else f
                }.average().let { Math.round(it).toInt() }
                val moved = anchor == null || abs(now - anchor) >= 2 || step[0].startMs - lastEnd > 1000
                if (moved) { out.addAll(known.map { it.index }); anchor = now }
                lastEnd = step.maxOf { it.endMs }
            }
        }
        return out
    }

    private fun whiteIndex(midi: Int) = midi / 12 * 7 + intArrayOf(0, 0, 1, 1, 2, 3, 3, 4, 4, 5, 5, 6)[midi % 12]

    /** 十二个大调的惯用指法，从 C 起按半音排列，0 表示不在该调内。同一个音在音阶中途总用同一个手指。 */
    private val SCALE_RIGHT = scaleTable(
        0 to "1231234", 7 to "1231234", 2 to "1231234", 9 to "1231234", 4 to "1231234", 11 to "1231234",
        6 to "2341231", 1 to "2312341", 8 to "3412312", 3 to "3123412", 10 to "4123123", 5 to "1234123",
    )
    private val SCALE_LEFT = scaleTable(
        0 to "1432132", 7 to "1432132", 2 to "1432132", 9 to "1432132", 4 to "1432132", 11 to "1321432",
        6 to "4321321", 1 to "3214321", 8 to "3214321", 3 to "3214321", 10 to "3214321", 5 to "1432132",
    )

    private fun scaleTable(vararg rows: Pair<Int, String>): Map<Int, IntArray> = rows.associate { (tonic, fingers) ->
        val steps = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        tonic to IntArray(12).also { t -> steps.forEachIndexed { i, st -> t[(tonic + st) % 12] = fingers[i].digitToInt() } }
    }

    /** 找出六个音以上、方向不变的级进跑动，给出惯用手指。首尾两个音常要换指，不作要求。 */
    private fun scaleFingers(notes: List<PerfNote>, hand: Hand, fifths: (PerfNote) -> Int): Map<Int, Int> {
        val table = if (hand == Hand.RIGHT) SCALE_RIGHT else SCALE_LEFT
        val line = notes.filter { !it.grace }.groupBy { it.tick }.toSortedMap().values.map { it.singleOrNull() }
        val out = HashMap<Int, Int>()
        var from = 0
        while (from < line.size - 1) {
            val a = line[from]
            val b = line[from + 1]
            val dir = if (a == null || b == null) 0 else Integer.signum(b.midi - a.midi)
            var to = from
            while (dir != 0 && to + 1 < line.size) {
                val x = line[to]; val y = line[to + 1]
                if (x == null || y == null || (y.midi - x.midi) * dir !in 1..2 || y.startMs - x.startMs > 700) break
                to++
            }
            if (to - from >= 5) {
                val run = line.subList(from, to + 1).filterNotNull()
                val home = Math.floorMod(fifths(run[0]) * 7, 12)
                val key = table.keys.filter { k -> run.all { table.getValue(k)[it.midi % 12] != 0 } }
                    .minByOrNull { k -> Math.floorMod((k - home) * 7, 12).let { minOf(it, 12 - it) } }
                if (key != null) for (n in run.subList(1, run.size - 1)) out[n.index] = table.getValue(key)[n.midi % 12]
            }
            from = maxOf(to, from + 1)
        }
        return out
    }

    private const val CROSSING = 30.0

    private class Solver(private val w: Weights) {
        fun solve(notes: List<PerfNote>, mirror: Boolean, useMarked: Boolean, scale: Map<Int, Int>, out: MutableMap<Int, Int>) {
            val shapes = shapes(notes, mirror, useMarked, scale)
            // 隔了一秒以上的停顿，手可以从容放到任何位置，前后分开求解
            var from = 0
            for (i in 1..shapes.size) if (i == shapes.size || shapes[i].gapMs > 1000) { viterbi(shapes.subList(from, i), out); from = i }
        }

        private fun shapes(notes: List<PerfNote>, mirror: Boolean, useMarked: Boolean, scale: Map<Int, Int>): List<Shape> {
            val groups = notes.groupBy { Math.round(it.startMs * 4) }.toSortedMap().values
            val out = ArrayList<Shape>()
            var held: List<PerfNote> = emptyList()
            var lastEnd = 0.0
            var lastStart = 0.0
            for (g in groups) {
                val now = g[0].startMs
                val fresh = g.distinctBy { it.midi }.sortedBy { if (mirror) -it.midi else it.midi }
                val still = held.filter { h -> h.endMs > now + 30 && fresh.none { it.midi == h.midi } }
                var all = (fresh + still).sortedBy { if (mirror) -it.midi else it.midi }
                // 按不住的长音由踏板保持，不占手指
                if (all.size > 5 || all.maxOf { it.midi } - all.minOf { it.midi } > 15) all = fresh
                val usable = if (all.size > 5) all.takeLast(5) else all
                val keys = IntArray(usable.size) { if (mirror) -usable[it].midi else usable[it].midi }
                val marks = usable.map { if (useMarked) it.finger?.toIntOrNull() else null }
                val combos = COMBOS[usable.size]
                val allowed = combos.filter { c -> marks.indices.all { marks[it] == null || marks[it] == c[it] } }.ifEmpty { combos }
                out.add(Shape(
                    usable, keys, BooleanArray(usable.size) { black(usable[it].midi) }, BooleanArray(usable.size) { usable[it] in fresh },
                    if (out.isEmpty()) 0.0 else maxOf(now - lastEnd, (now - lastStart - w.prepareAfter) * w.prepareRate), allowed,
                    if (usable.size == 1) scale[usable[0].index] ?: 0 else 0,
                ))
                held = all
                lastStart = now
                lastEnd = all.maxOf { it.endMs }
            }
            return out
        }

        // ---- 动态规划：状态是相邻两个手型，便于使用涉及三个音的规则 ----

        private fun viterbi(s: List<Shape>, out: MutableMap<Int, Int>) {
            val n = s.size
            val own = s.map { sh -> DoubleArray(sh.states.size) { vertical(sh, sh.states[it]) } }
            if (n == 1) { assign(s[0], s[0].states[own[0].indices.minBy { own[0][it] }], out); return }
            val move = (1 until n).map { i ->
                Array(s[i - 1].states.size) { a -> DoubleArray(s[i].states.size) { b -> horizontal(s[i - 1], s[i - 1].states[a], s[i], s[i].states[b]) } }
            }
            var cost = Array(s[0].states.size) { a -> DoubleArray(s[1].states.size) { b -> own[0][a] + own[1][b] + move[0][a][b] } }
            val back = ArrayList<Array<IntArray>>()
            for (i in 2 until n) {
                val prev = s[i - 2]; val mid = s[i - 1]; val cur = s[i]
                val next = Array(mid.states.size) { DoubleArray(cur.states.size) { Double.MAX_VALUE } }
                val from = Array(mid.states.size) { IntArray(cur.states.size) }
                for (b in mid.states.indices) for (c in cur.states.indices) {
                    val step = own[i][c] + move[i - 1][b][c]
                    for (a in prev.states.indices) {
                        val v = cost[a][b] + step + triple(prev, prev.states[a], mid, mid.states[b], cur, cur.states[c])
                        if (v < next[b][c]) { next[b][c] = v; from[b][c] = a }
                    }
                }
                back.add(from)
                cost = next
            }
            var bestA = 0
            var bestB = 0
            for (a in cost.indices) for (b in cost[a].indices) if (cost[a][b] < cost[bestA][bestB]) { bestA = a; bestB = b }
            val path = IntArray(n)
            path[n - 1] = bestB; path[n - 2] = bestA
            for (i in n - 1 downTo 2) path[i - 2] = back[i - 2][path[i - 1]][path[i]]
            for (i in 0 until n) assign(s[i], s[i].states[path[i]], out)
        }

        private fun assign(s: Shape, fingers: IntArray, out: MutableMap<Int, Int>) {
            for (i in s.notes.indices) if (s.isNew[i]) out[s.notes[i].index] = fingers[i]
        }

        // ---- 代价 ----

        /** 从手指 [f] 到 [g]、音程 [d] 的跨度代价（规则 1–3）。同指换键单独处理。 */
        private fun span(f: Int, g: Int, d: Int): Double {
            val up = f < g
            val t = (if (up) SPAN[f][g] else SPAN[g][f])!!
            val x = if (up) d else -d
            val thumb = f == 1 || g == 1
            // 不经过拇指的手指交叉（如上行时 4 指后接 3 指）基本弹不了，不交给权重去权衡
            var c = if (!thumb && x <= 0) CROSSING else 0.0
            if (x > t[4]) c += w.stretch * (x - t[4])
            if (x < t[1]) c += w.stretch * (t[1] - x)
            if (x < t[2]) c += (if (thumb) w.smallThumb else w.smallOther) * (t[2] - x)
            if (x > t[3]) c += (if (thumb) w.largeThumb else w.largeOther) * (x - t[3])
            if (x > t[5]) c += w.beyond * (x - t[5])
            if (x < t[0]) c += w.beyond * (t[0] - x)
            return c
        }

        private fun vertical(s: Shape, f: IntArray): Double {
            var c = 0.0
            if (s.scaleFinger != 0 && f[0] != s.scaleFinger) c += w.scale
            for (i in f.indices) {
                if (s.isNew[i] && f.size == 1 && f[i] >= 4) c += w.weak
                if (f.size > 1 && f[i] == 1 && s.dark[i]) c += 1.0
            }
            for (i in 0 until f.size - 1) c += span(f[i], f[i + 1], s.keys[i + 1] - s.keys[i])
            // 双音达到五度，惯用拇指和小指，手保持自然张开
            if (f.size == 2 && s.isNew[0] && s.isNew[1] && s.keys[1] - s.keys[0] in 7..9 && !(f[0] == 1 && f[1] == 5)) c += w.dyad
            // 原位和第二转位三和弦惯用 1-3-5，外侧是四度的转位用 1-2-5
            if (f.size == 3 && s.keys[2] - s.keys[0] in 6..9) {
                if (f[0] != 1 || f[2] != 5 || f[1] != (if (s.keys[2] - s.keys[1] == 5) 2 else 3)) c += 4.0
            }
            if (f.size > 2) c += w.outer * span(f[0], f[f.size - 1], s.keys[f.size - 1] - s.keys[0])
            return c
        }

        private fun horizontal(p: Shape, pf: IntArray, q: Shape, qf: IntArray): Double {
            // 前后有空隙时手能抬起来移动，跨度就不那么要紧
            val ease = 1.0 / (1.0 + (q.gapMs - 60).coerceAtLeast(0.0) / w.ease)
            var c = 0.0
            var pairs = 0
            for (j in qf.indices) for (i in pf.indices) {
                val d = q.keys[j] - p.keys[i]
                if (!q.isNew[j]) {
                    // 保持音不能换指
                    if (d == 0 && qf[j] != pf[i]) c += 40.0
                    continue
                }
                pairs++
                c += when {
                    pf[i] == qf[j] && d == 0 -> 0.0
                    pf[i] == qf[j] -> (w.same + abs(d) * w.sameSize) * ease
                    // 快速重复音换指更轻松；慢的时候换指只会添乱
                    d == 0 -> if (q.notes[j].startMs - p.notes[i].startMs < w.repeatFast) w.repeatChange else w.repeatSlow
                    else -> span(pf[i], qf[j], d) * ease
                }
            }
            if (pairs > 1) c = if (p.keys.size > 1 && q.keys.size > 1) c / pairs * w.chord else c / pairs
            if (pf.size == 1 && qf.size == 1) c += single(pf[0], p.dark[0], qf[0], q.dark[0], q.keys[0] - p.keys[0])
            return c
        }

        /** 规则 8–12：两个单音之间与黑白键、拇指穿越有关的部分。 */
        private fun single(f: Int, fDark: Boolean, g: Int, gDark: Boolean, d: Int): Double {
            var c = 0.0
            if (f == 3 && g == 4) c += w.threeFour
            if ((f == 3 && !fDark && g == 4 && gDark) || (f == 4 && fDark && g == 3 && !gDark)) c += w.fourBlack
            if (f == 1 && fDark) c += w.thumbBlack * (if (gDark) 0.2 else 1.0)
            if (g == 1 && gDark) c += w.thumbBlack * (if (fDark) 0.2 else 1.0)
            if (f == 5 && fDark && !gDark) c += w.fiveBlack
            if (g == 5 && gDark && !fDark) c += w.fiveBlack
            val pass = (g == 1 && f != 1 && d > 0) || (f == 1 && g != 1 && d < 0)
            if (pass) {
                val thumbDark = if (g == 1) gDark else fDark
                val otherDark = if (g == 1) fDark else gDark
                c += if (thumbDark && !otherDark) w.passUp else if (thumbDark == otherDark) w.passLevel else 0.0
            }
            return c
        }

        /** 规则 4、5、7：三个连续单音的换把与弱指连用。 */
        private fun triple(p: Shape, a: IntArray, q: Shape, b: IntArray, r: Shape, c: IntArray): Double {
            if (a.size != 1 || b.size != 1 || c.size != 1) return 0.0
            val f = a[0]; val g = b[0]; val h = c[0]
            var v = 0.0
            if (f >= 3 && g >= 3 && h >= 3 && f != g && g != h && f != h) v += w.weakRun
            if (r.gapMs > 200 || q.gapMs > 200) return v
            val d = r.keys[0] - p.keys[0]
            if (f == h) {
                val through = g == 1 && (q.keys[0] - p.keys[0]).toLong() * (r.keys[0] - q.keys[0]) > 0
                // 拇指穿过去之后又用回原来的手指，整只手已经挪了位置
                if (d != 0) v += if (through) w.moveFull + abs(d) * w.moveSize else w.moveHalf + abs(d) * w.moveSize * 0.5
            } else {
                val t = (if (f < h) SPAN[f][h] else SPAN[h][f])!!
                val x = if (f < h) d else -d
                val over = maxOf(x - t[4], t[1] - x)
                if (over > 0) {
                    val middle = (q.keys[0] - p.keys[0]).toLong() * (r.keys[0] - q.keys[0]) > 0
                    val full = g == 1 && middle && (x > t[5] || x < t[0])
                    v += (if (full) w.moveFull else w.moveHalf) + over * w.moveSize
                }
            }
            return v
        }
    }
}
