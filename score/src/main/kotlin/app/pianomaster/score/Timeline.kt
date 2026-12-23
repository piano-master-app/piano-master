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
    /** 颤音、波音、回音：谱上是一个音，实际要连着弹的几下，按先后排列。判定仍只看这一个音。 */
    var strokes: List<PerfNote> = emptyList()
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

            // 2. 力度：每行谱表沿用最近一次标记；只标在一行时两手共用。sfz 这类只管当下这一个音，fp 是响一下马上轻
            val marks = score.measures.flatMap { m -> m.dynamics.map { m.start + it.tick to it } }.sortedBy { it.first }
            val (sudden, steady) = marks.partition { (_, d) -> d.name in SUDDEN }
            val dyn = (steady.map { (t, d) -> Triple(t, d.staff, d.velocity) } + sudden.mapNotNull { (t, d) -> SUDDEN.getValue(d.name)?.let { Triple(t + 1, d.staff, velocityOf(it)) } }).sortedBy { it.first }
            val hairpins = score.spans.filter { it.kind == SpanKind.CRESCENDO || it.kind == SpanKind.DIMINUENDO }.sortedBy { it.start }
            val together = Loudness(dyn.map { it.first to it.third }, hairpins)
            val apart = List(score.staffCount) { st -> Loudness(dyn.filter { it.second == st }.map { it.first to it.third }, hairpins.filter { it.staff == st }.ifEmpty { hairpins }) }
            fun velocity(staff: Int, abs: Int): Int = sudden.filter { it.first == abs }.let { hit -> hit.firstOrNull { it.second.staff == staff } ?: hit.firstOrNull()?.takeIf { dyn.none { it.second == staff } } }?.second?.velocity
                ?: (if (dyn.any { it.first <= abs && it.second == staff }) apart.getOrNull(staff) ?: together else together).at(abs)

            // 3. 音符
            val notes = ArrayList<PerfNote>()
            val openTies = HashMap<Long, PerfNote>()
            val struck = HashMap<Long, PerfNote>()
            class Ornament(val note: PerfNote, val kind: Artic, val above: Int, val below: Int, val fingers: List<Int>)
            val ornaments = ArrayList<Ornament>()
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
                        // 装饰记号管和弦里最高的音
                        if (e.grace == null && tied == null && n === e.notes.maxByOrNull { it.midi }) {
                            ORNAMENTS.firstOrNull { it in e.artics }?.let { ornaments.add(Ornament(note, it, neighbour(m, e, n, 1) + shift, neighbour(m, e, n, -1) + shift, n.fingers)) }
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

            for (o in ornaments) {
                // 后面紧跟着倚音（颤音的收尾）时，要在倚音之前停下
                val tail = gracesBefore[o.note.endTick to o.note.hand]?.minOf { it.startMs } ?: Double.MAX_VALUE
                o.note.strokes = strokes(o.note, o.kind, o.above, o.below, o.fingers, minOf(o.note.endMs, tail))
            }

            // 4. 步
            val steps = notes.filter { !it.grace }.groupBy { it.tick }.toSortedMap().entries.mapIndexed { i, (t, group) ->
                Step(i, t, msAt(t), group[0].measure, group.sortedBy { it.midi })
            }

            // 5. 踏板与节拍
            val pedals = ArrayList<PedalMark>()
            val beats = ArrayList<Beat>()
            for (pm in played) {
                val m = pm.written
                for ((down, up) in score.pedals.map { it.start to it.end }) {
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

        /** 只管一个音的力度记号，以及之后停在什么力度；null 表示回到原来的。 */
        private val SUDDEN = mapOf("sf" to null, "sfz" to null, "fz" to null, "sffz" to null, "rf" to null, "rfz" to null, "fp" to "p", "sfp" to "p", "sfzp" to "p", "sfpp" to "pp")
        private val ORNAMENTS = listOf(Artic.TRILL, Artic.SHORT_TRILL, Artic.MORDENT, Artic.TURN)

        /** 上方或下方相邻的音：先看记号自带的升降号，再看本小节里同一个音前面的升降，最后看调号。 */
        private fun neighbour(m: Measure, e: ScoreEvent, n: ScoreNote, side: Int): Int {
            val s = spell(n.midi, n.tpc)
            val i = STEPS.indexOf(s.step) + side
            val step = STEPS[Math.floorMod(i, 7)]
            val octave = s.octave + Math.floorDiv(i, 7)
            val written = m.events.filter { it.staff == e.staff && it.tick < e.tick }.sortedBy { it.tick }.flatMap { it.notes }
                .map { spell(it.midi, it.tpc) }.lastOrNull { it.step == step && it.octave == octave }?.alter
            val alter = e.ornamentAlter?.takeIf { side > 0 } ?: written ?: keyAlter(m.fifths, step)
            return (octave + 1) * 12 + SEMITONES[STEPS.indexOf(step)] + alter
        }

        /** 从主音开始：颤音主、上交替，最后停在主音；波音主、上（或下）、主；回音上、主、下、主。 */
        private fun strokes(n: PerfNote, kind: Artic, above: Int, below: Int, fingers: List<Int>, endMs: Double): List<PerfNote> {
            val length = endMs - n.startMs
            if (length < 120) return emptyList()
            val pitches: List<Int>
            val each: Double
            if (kind == Artic.TRILL) {
                val count = maxOf(3, (length / TRILL_MS).toInt()).let { if (it % 2 == 0) it - 1 else it }
                pitches = List(count) { if (it % 2 == 0) n.midi else above }
                each = length / count
            } else {
                pitches = when (kind) {
                    Artic.TURN -> listOf(above, n.midi, below, n.midi)
                    Artic.MORDENT -> listOf(n.midi, below, n.midi)
                    else -> listOf(n.midi, above, n.midi)
                }
                each = minOf(GRACE_MS, length / (pitches.size + 1))
            }
            return pitches.mapIndexed { i, p ->
                PerfNote(n.index, p.coerceIn(0, 127), n.hand, n.tick, n.endTick, if (p == n.midi) n.velocity else (n.velocity - 6).coerceAtLeast(1), n.grace,
                    if (fingers.size < 2) null else (fingers.getOrNull(i) ?: fingers[i % 2]).toString(), n.measure, n.ids).also {
                    it.startMs = n.startMs + i * each
                    it.endMs = if (i == pitches.lastIndex) endMs else it.startMs + each
                }
            }
        }

        private const val TRILL_MS = 100.0
        private const val STEPS = "CDEFGAB"
        private val SEMITONES = intArrayOf(0, 2, 4, 5, 7, 9, 11)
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

/** 力度随位置的变化：两个记号之间不变；渐强渐弱里匀速变化，结束后停在新的力度上，直到下一个记号。 */
internal class Loudness(marks: List<Pair<Int, Int>>, hairpins: List<Span>) {
    private class Piece(val start: Int, val end: Int, val from: Int, val to: Int)
    private val pieces = ArrayList<Piece>()

    init {
        var level = DEFAULT
        val items = marks.map { (t, v) -> Triple(t, v, null as Span?) } + hairpins.map { Triple(it.start, 0, it) }
        for ((t, v, pin) in items.sortedWith(compareBy({ it.first }, { if (it.third == null) 0 else 1 }))) {
            if (pin == null) { level = v; pieces.add(Piece(t, t, v, v)); continue }
            val up = pin.kind == SpanKind.CRESCENDO
            // 线尾写着新的力度就变到那里，没写就变一级
            val goal = marks.firstOrNull { it.first >= pin.end - TPQ / 2 && it.first <= pin.end + TPQ }?.second?.takeIf { if (up) it > level else it < level }
                ?: (level + if (up) STEP else -STEP).coerceIn(LOW, HIGH)
            pieces.add(Piece(t, pin.end, level, goal)); level = goal
        }
    }

    fun at(t: Int): Int {
        val p = pieces.lastOrNull { it.start <= t } ?: return DEFAULT
        return if (t >= p.end) p.to else p.from + (p.to - p.from) * (t - p.start) / (p.end - p.start)
    }

    private companion object { const val DEFAULT = 76; const val STEP = 16; const val LOW = 32; const val HIGH = 112 }
}
