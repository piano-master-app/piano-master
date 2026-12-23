package app.pianomaster.score

enum class Hand { RIGHT, LEFT }

/** 实际要弹的一个音。延音线连接的几个音符已合并成一个。时间单位为毫秒，按曲谱原速。 */
class PerfNote(
    val index: Int,
    val midi: Int,
    val hand: Hand,
    val tick: Int,
    var endTick: Int,
    val velocity: Int,
    val grace: Boolean,
    var finger: String?,
    val measure: Int,
    /** 对应曲谱上的音符 id，延音线、两个声部同写一个音时会有多个。 */
    val ids: MutableList<String>,
) {
    var startMs = 0.0
    var endMs = 0.0
    /** 推荐的手指，由 [Fingering] 填入；曲谱已有标注时以标注为准。 */
    var suggested: Int? = null
    val shownFinger get() = finger ?: suggested?.toString()
}

/** 同一时刻要弹下的一组音。 */
class Step(val index: Int, val tick: Int, val timeMs: Double, val measure: Int, val notes: List<PerfNote>)

/** 演奏顺序中的一个小节（反复时同一小节会出现多次）。 */
class PlayedMeasure(val index: Int, val written: Measure, val startTick: Int, val startMs: Double, var endMs: Double) {
    val endTick get() = startTick + written.length
}

class PedalMark(val timeMs: Double, val down: Boolean)
class Beat(val timeMs: Double, val downbeat: Boolean)

class Timeline(
    val measures: List<PlayedMeasure>,
    val notes: List<PerfNote>,
    val steps: List<Step>,
    val pedals: List<PedalMark>,
    val beats: List<Beat>,
) {
    val durationMs get() = measures.lastOrNull()?.endMs ?: 0.0

    /** 某时刻所在的步序号；在第一步之前返回 -1。 */
    fun stepAt(ms: Double): Int {
        var lo = 0
        var hi = steps.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (steps[mid].timeMs <= ms) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }

    companion object {
        private const val DEFAULT_QPM = 100.0
        private const val GRACE_MS = 90.0

        fun of(score: Score): Timeline {
            val order = RepeatExpander.expand(score.measures)
            val tempos = score.measures
                .flatMap { m -> m.tempos.map { m.start + it.tick to it.qpm } }
                .sortedBy { it.first }

            // 1. 小节位置与速度
            class Segment(val startTick: Int, val startMs: Double, val msPerTick: Double)
            val segments = ArrayList<Segment>()
            val played = ArrayList<PlayedMeasure>()
            var tick = 0
            var ms = 0.0
            for (wi in order) {
                val m = score.measures[wi]
                var qpm = tempos.lastOrNull { it.first <= m.start }?.second ?: tempos.firstOrNull()?.second ?: DEFAULT_QPM
                val pm = PlayedMeasure(played.size, m, tick, ms, ms)
                var pos = 0
                for ((t, q) in tempos.filter { it.first > m.start && it.first < m.end } + (m.end to qpm)) {
                    val rel = t - m.start
                    val mpt = 60000.0 / qpm / TPQ
                    segments.add(Segment(tick + pos, ms, mpt))
                    ms += (rel - pos) * mpt
                    pos = rel
                    qpm = q
                }
                pm.endMs = ms
                played.add(pm)
                tick += m.length
            }
            fun msAt(t: Int): Double {
                if (segments.isEmpty()) return 0.0
                var lo = 0
                var hi = segments.size - 1
                while (lo < hi) {
                    val mid = (lo + hi + 1) ushr 1
                    if (segments[mid].startTick <= t) lo = mid else hi = mid - 1
                }
                val s = segments[lo]
                return s.startMs + (t - s.startTick) * s.msPerTick
            }

            // 2. 力度：每行谱表沿用最近一次标记；只标在一行时两手共用
            val dyn = score.measures.flatMap { m -> m.dynamics.map { Triple(m.start + it.tick, it.staff, it.velocity) } }.sortedBy { it.first }
            fun velocity(staff: Int, abs: Int): Int {
                val own = dyn.lastOrNull { it.first <= abs && it.second == staff }
                val any = dyn.lastOrNull { it.first <= abs }
                return own?.third ?: any?.third ?: 76
            }

            // 3. 音符
            val notes = ArrayList<PerfNote>()
            val openTies = HashMap<Long, PerfNote>()
            val struck = HashMap<Long, PerfNote>()
            for (pm in played) {
                val m = pm.written
                for (e in m.events.filter { !it.isRest }.sortedBy { it.tick }) {
                    val start = pm.startTick + e.tick
                    val shift = score.ottavaShift(e.staff, m.start + e.tick)
                    val accent = if (Artic.ACCENT in e.artics || Artic.MARCATO in e.artics) 16 else 0
                    val length = when {
                        e.grace != null -> TPQ / 8
                        Artic.STACCATISSIMO in e.artics -> e.dur / 3
                        Artic.STACCATO in e.artics -> e.dur / 2
                        else -> e.dur
                    }
                    for (n in e.notes) {
                        if (n.silent) continue
                        val midi = n.midi + shift
                        val key = midi * 64L + e.staff
                        val tied = if (n.tieStop) openTies.remove(key)?.takeIf { it.endTick == start } else null
                        // 两个声部同时写了同一个音，实际只按一次键，按住的时间以长的为准
                        val same = struck[key]?.takeIf { tied == null && e.grace == null && it.tick == start }
                        val note = if (tied != null) {
                            tied.endTick = start + e.dur
                            tied.ids.add(n.id)
                            tied
                        } else if (same != null) {
                            same.endTick = maxOf(same.endTick, start + length)
                            same.finger = same.finger ?: n.finger
                            same.ids.add(n.id)
                            same
                        } else {
                            PerfNote(
                                index = notes.size, midi = midi.coerceIn(0, 127),
                                hand = if (e.staff == 0) Hand.RIGHT else Hand.LEFT,
                                tick = start, endTick = start + length,
                                velocity = (velocity(e.staff, m.start + e.tick) + accent).coerceIn(1, 127),
                                grace = e.grace != null, finger = n.finger, measure = pm.index,
                                ids = arrayListOf(n.id),
                            ).also { notes.add(it); if (e.grace == null) struck[key] = it }
                        }
                        if (n.tieStart) {
                            note.endTick = maxOf(note.endTick, start + e.dur)
                            openTies[key] = note
                        }
                    }
                }
            }
            val gracesBefore = notes.filter { it.grace }.groupBy { it.tick to it.hand }
            for (n in notes) {
                n.startMs = msAt(n.tick)
                n.endMs = msAt(n.endTick)
            }
            // 倚音排在主音之前，不占用主音的时间
            for (group in gracesBefore.values) group.forEachIndexed { i, n ->
                n.startMs = (n.startMs - (group.size - i) * GRACE_MS).coerceAtLeast(0.0)
                n.endMs = n.startMs + GRACE_MS
            }

            // 4. 步
            val steps = notes.filter { !it.grace }.groupBy { it.tick }.toSortedMap().entries.mapIndexed { i, (t, group) ->
                Step(i, t, msAt(t), group[0].measure, group.sortedBy { it.midi })
            }

            // 5. 踏板与节拍
            val pedals = ArrayList<PedalMark>()
            // 换踩踏板时前后两段常有重叠，前一段在后一段踩下时就结束，否则会把新踩的踏板松开
            val feet = score.spans.filter { it.kind == SpanKind.PEDAL }.sortedBy { it.start }
                .let { l -> l.mapIndexed { i, s -> s.start to minOf(s.end, l.getOrNull(i + 1)?.start?.takeIf { it > s.start } ?: s.end) } }
            val beats = ArrayList<Beat>()
            for (pm in played) {
                val m = pm.written
                for ((down, up) in feet) {
                    if (up > m.start && up <= m.end) pedals.add(PedalMark(msAt(pm.startTick + up - m.start) - 1, false))
                    if (down >= m.start && down < m.end) pedals.add(PedalMark(msAt(pm.startTick + down - m.start), true))
                }
                // 弱起小节的拍点从小节末尾往回数
                val offset = if (m.length < m.nominal && m.number == 0) m.length % m.beatTicks else 0
                var t = offset
                while (t < m.length) {
                    beats.add(Beat(msAt(pm.startTick + t), t == 0 && m.length >= m.nominal))
                    t += m.beatTicks
                }
            }
            return Timeline(played, notes, steps, pedals.sortedBy { it.timeMs }, beats)
        }
    }
}

/** 把反复、房子、D.C. / D.S. / Coda 展开成实际演奏的小节顺序。 */
object RepeatExpander {
    fun expand(ms: List<Measure>): List<Int> {
        val out = ArrayList<Int>()
        val limit = ms.size * 12 + 64
        var i = 0
        var start = 0
        var pass = 1
        var jumped: Jump? = null

        fun groupMax(at: Int): Int {
            var a = at
            var b = at
            while (a > 0 && ms[a - 1].endings.isNotEmpty()) a--
            while (b < ms.size - 1 && ms[b + 1].endings.isNotEmpty()) b++
            return (a..b).maxOf { ms[it].endings.max() }
        }

        while (i < ms.size && out.size < limit) {
            val m = ms[i]
            if (m.startRepeat && i != start) { start = i; pass = 1 }
            if (m.endings.isEmpty() && i > 0 && ms[i - 1].endings.isNotEmpty() && pass > 1 && i != start) { start = i; pass = 1 }
            val onlyLast = jumped != null && !jumped.playRepeats
            if (m.endings.isNotEmpty()) {
                val play = if (onlyLast) groupMax(i) in m.endings else pass in m.endings
                if (!play) { i++; continue }
            }
            out.add(i)

            if (jumped != null) {
                if (jumped.until == JumpUntil.FINE && m.fine) break
                if (jumped.until == JumpUntil.CODA && m.toCoda) {
                    val coda = ms.indexOfFirst { it.coda }
                    if (coda < 0) break
                    i = coda; start = coda; pass = 1
                    jumped = null
                    // 尾声里若还留着同一个跳转记号，不再执行
                    while (i < ms.size && out.size < limit) out.add(i++)
                    break
                }
            }
            if (m.endRepeat > 0 && !onlyLast) {
                if (pass < m.endRepeat) { pass++; i = start; continue }
                if (m.endings.isEmpty()) { pass = 1; start = i + 1 }
            }
            val j = m.jump
            if (j != null && jumped == null) {
                jumped = j
                i = if (j.toSegno) ms.indexOfFirst { it.segno }.coerceAtLeast(0) else 0
                start = i; pass = 1
                continue
            }
            i++
        }
        return out
    }
}
