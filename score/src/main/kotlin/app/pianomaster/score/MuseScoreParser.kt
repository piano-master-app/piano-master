package app.pianomaster.score

import org.w3c.dom.Element

/**
 * 读取 MuseScore 的 .mscx（.mscz 解压后的内容），兼容 1.x / 2.x / 3.x / 4.x。
 *
 * 2.x 及以前：小节里直接排列元素，用绝对 `<tick>` 换位置、`<track>` 标声部、编号关联连音和连线。
 * 3.x 及以后：每个声部一个 `<voice>`，用 `<location>` 表示相对位移。
 */
class MuseScoreParser(private val fallbackTitle: String = "未命名曲谱") {

    private class OpenSpan(val type: String, val el: Element, val staff: Int, val measure: Int, val rel: Int)
    private class RawSpan(val type: String, val el: Element, val staff: Int, val start: Int, val end: Int)
    private class PartInfo(val name: String, val el: Element, val firstStaff: Int, val staves: Int)
    private class Frame(
        val length: Int, val beats: Int, val beatType: Int, val fifths: Int,
    )

    private var nextNote = 0
    private var nextEvent = 0
    private var division = 480
    private var legacy = false

    fun parse(bytes: ByteArray, partIndex: Int? = null): Score {
        val root = Xml.parse(bytes).documentElement
        if (root.tagName != "museScore") throw ScoreFormatException("不是 MuseScore 曲谱")
        val version = root.attr("version")?.toDoubleOrNull() ?: 3.0
        legacy = version < 3.0
        val score = root.child("Score") ?: root
        division = score.int("Division") ?: 480

        val parts = readParts(score)
        val staffEls = score.all("Staff")
        if (staffEls.isEmpty()) throw ScoreFormatException("曲谱里没有内容")
        val chosen = (partIndex ?: defaultPart(parts)).coerceIn(0, (parts.size - 1).coerceAtLeast(0))
        val part = parts.getOrNull(chosen)
        val first = part?.firstStaff ?: 0
        val count = (part?.staves ?: staffEls.size).coerceIn(1, (staffEls.size - first).coerceAtLeast(1))
        val staves = staffEls.subList(first.coerceAtMost(staffEls.size - 1), (first + count).coerceAtMost(staffEls.size))

        // 拍号、调号、反复记号只写在第一行谱表上，所以小节框架总是从整份曲谱的第一行读
        val measures = buildMeasures(staffEls[0])
        val rawSpans = ArrayList<RawSpan>()
        val slurs = ArrayList<Slur>()
        staves.forEachIndexed { staff, el -> readStaff(el, staff, measures, rawSpans, slurs) }
        if (first != 0) readGlobalMarks(staffEls[0], measures, rawSpans)
        applyVoltas(rawSpans, measures)

        val initial = List(staves.size) { i -> initialClef(part, i, staves.size) }
        val meta = score.all("metaTag").associate { (it.attr("name") ?: "") to it.textContent.trim() }
        return Score(
            title = titleOf(meta, staffEls[0]),
            composer = meta["composer"].orEmpty().ifEmpty { boxText(staffEls[0], "composer").orEmpty() },
            staffCount = staves.size,
            initialClefs = initial,
            measures = measures,
            spans = rawSpans.mapNotNull(::toSpan),
            slurs = slurs,
            partNames = parts.map { it.name },
            partIndex = chosen,
        )
    }

    // ---- 乐器与标题 ----

    private fun readParts(score: Element): List<PartInfo> {
        var staff = 0
        return score.all("Part").map { p ->
            val n = p.all("Staff").size.coerceAtLeast(1)
            val inst = p.child("Instrument")
            val name = listOf(p.text("trackName"), inst?.text("longName"), inst?.text("trackName"))
                .firstOrNull { !it.isNullOrBlank() } ?: "乐器"
            PartInfo(name, p, staff, n).also { staff += n }
        }
    }

    private fun defaultPart(parts: List<PartInfo>): Int {
        fun keyboard(p: PartInfo): Boolean {
            val inst = p.el.child("Instrument")
            val key = (p.name + " " + inst?.text("instrumentId") + " " + inst?.attr("id")).lowercase()
            return listOf("piano", "keyboard", "钢琴", "klavier").any { it in key }
        }
        parts.indexOfFirst { it.staves >= 2 && keyboard(it) }.let { if (it >= 0) return it }
        parts.indexOfFirst { it.staves >= 2 }.let { if (it >= 0) return it }
        return parts.indexOfFirst(::keyboard).coerceAtLeast(0)
    }

    private fun initialClef(part: PartInfo?, staff: Int, count: Int): Clef {
        val fallback = if (staff == 1 && count == 2) Clef.F else Clef.G
        part ?: return fallback
        part.el.all("Staff").getOrNull(staff)?.text("defaultClef")?.let { return Clef.ofMuseScore(it) }
        val clefs = part.el.child("Instrument")?.children.orEmpty()
            .filter { it.tagName == "clef" || it.tagName == "concertClef" }
        clefs.firstOrNull { (it.attr("staff")?.toIntOrNull() ?: 1) == staff + 1 }
            ?.let { return Clef.ofMuseScore(it.textContent.trim()) }
        return fallback
    }

    private fun titleOf(meta: Map<String, String>, staff: Element): String =
        meta["workTitle"]?.takeIf { it.isNotBlank() } ?: boxText(staff, "title") ?: fallbackTitle

    private fun boxText(staff: Element, style: String): String? = staff.all("VBox")
        .flatMap { it.all("Text") }
        .firstOrNull { it.text("style").equals(style, ignoreCase = true) }
        ?.text("text")?.takeIf { it.isNotBlank() }

    // ---- 小节框架 ----

    private fun buildMeasures(staff: Element): MutableList<Measure> {
        val out = ArrayList<Measure>()
        var start = 0
        var beats = 4
        var beatType = 4
        var fifths = 0
        for (el in staff.all("Measure")) {
            val stream = if (el.has("voice")) el.child("voice")!!.children else el.children
            for (c in stream) when (c.tagName) {
                "TimeSig" -> {
                    beats = c.int("sigN") ?: beats
                    beatType = c.int("sigD") ?: beatType
                }
                "KeySig" -> fifths = c.int("concertKey") ?: c.int("accidental") ?: c.int("actualKey") ?: c.int("subtype") ?: 0
            }
            val frame = Frame(
                length = el.attr("len")?.let(::fraction) ?: (beats * TPQ * 4 / beatType),
                beats = beats, beatType = beatType, fifths = fifths.coerceIn(-7, 7),
            )
            val m = Measure(out.size, start, frame.length, frame.beats, frame.beatType, frame.fifths)
            m.irregular = el.has("irregular")
            m.startRepeat = el.has("startRepeat")
            el.child("endRepeat")?.let { m.endRepeat = it.textContent.trim().toIntOrNull()?.coerceAtLeast(2) ?: 2 }
            readNavigation(el, m)
            for (v in el.all("voice") + el) for (b in v.all("BarLine")) when (b.text("subtype")) {
                "double", "end", "final" -> m.doubleBar = true
                "start-repeat" -> m.startRepeat = true
                "end-repeat" -> if (m.endRepeat == 0) m.endRepeat = 2
            }
            out.add(m)
            start += frame.length
        }
        if (out.isEmpty()) throw ScoreFormatException("曲谱里没有小节")
        numberMeasures(out)
        return out
    }

    private fun readNavigation(el: Element, m: Measure) {
        for (c in el.children) when (c.tagName) {
            "Marker" -> {
                val label = c.text("label").orEmpty()
                when {
                    label.startsWith("segno") || label == "varsegno" -> m.segno = true
                    label == "codab" || label == "varcoda" || label == "codetta" -> m.coda = true
                    label == "coda" || label.equals("toCoda", true) -> m.toCoda = true
                    label == "fine" -> m.fine = true
                }
            }
            "Jump" -> m.jump = Jump(
                text = c.text("text") ?: "D.C.",
                toSegno = c.text("jumpTo").orEmpty().startsWith("segno"),
                until = when (c.text("playUntil")) {
                    "fine" -> JumpUntil.FINE
                    "coda" -> JumpUntil.CODA
                    else -> JumpUntil.END
                },
                playRepeats = c.text("playRepeats") == "1",
            )
        }
    }

    // ---- 单行谱表 ----

    private fun readStaff(
        el: Element, staff: Int, measures: List<Measure>, spans: MutableList<RawSpan>, slurs: MutableList<Slur>,
    ) {
        val open = ArrayList<OpenSpan>()              // 3.x+：带相对终点，读完后统一换算
        val byId = HashMap<String, OpenSpan>()        // 2.x：按编号配对
        val slurStart = HashMap<String, String>()
        val slurEnd = HashMap<String, String>()
        class PendingSlur(val event: ScoreEvent, val dm: Int, val df: Int)
        val pendingSlurs = ArrayList<PendingSlur>()
        val beamPrefix = "s$staff-"

        el.all("Measure").forEachIndexed { mi, mEl ->
            val m = measures.getOrNull(mi) ?: return@forEachIndexed
            val streams = if (mEl.has("voice")) mEl.all("voice").map { it.children } else listOf(mEl.children)
            val legacyTuplets = HashMap<String, Pair<Tuplet, String?>>()

            streams.forEachIndexed { vi, stream ->
                var tick = 0
                val tupletStack = ArrayList<Tuplet>()
                val pendingArtics = HashSet<Artic>()
                var tremoloEnd: Tremolo? = null

                fun closeById(id: String?) {
                    val o = byId.remove(id ?: return) ?: return
                    spans.add(RawSpan(o.type, o.el, staff, measures[o.measure].start + o.rel, m.start + tick))
                }

                for (c in stream) when (c.tagName) {
                    "tick" -> c.textContent.trim().toIntOrNull()?.let {
                        tick = (it.toLong() * TPQ / division).toInt() - m.start
                    }
                    "location" -> tick += locationTicks(c)
                    "Tuplet" -> {
                        val t = Tuplet(c.int("actualNotes") ?: 3, c.int("normalNotes") ?: 2)
                        val id = c.attr("id")
                        if (id != null) legacyTuplets[id] = t to c.text("Tuplet") else tupletStack.add(t)
                    }
                    "endTuplet" -> tupletStack.removeLastOrNull()
                    "Chord", "Rest", "RepeatMeasure", "MeasureRepeat" -> {
                        val tuplets = if (legacy) resolveTuplets(c.text("Tuplet"), legacyTuplets) else tupletStack.toList()
                        val voice = if (mEl.has("voice")) vi else (c.int("track") ?: 0) % 4
                        val isGrace = graceOf(c) != null
                        val tremolo = if (isGrace) null else tremoloEnd ?: tremoloOf(c)
                        val ev = readEvent(c, staff, voice, m, tick, tuplets, pendingArtics, beamPrefix, tremolo)
                        if (!isGrace) tremoloEnd = tremolo?.takeIf { it.kind == TremoloKind.START }?.let { Tremolo(TremoloKind.STOP, it.marks) }
                        m.events.add(ev)
                        if (ev.grace == null) {
                            tick += ev.dur
                            pendingArtics.clear()
                        }
                        for (s in c.children) when {
                            s.tagName == "Slur" && s.attr("type") == "start" -> slurStart[s.attr("id") ?: ""] = ev.id
                            s.tagName == "Slur" && s.attr("type") == "stop" -> slurEnd[s.attr("id") ?: ""] = ev.id
                            s.tagName == "Spanner" && s.attr("type") == "Slur" -> s.child("next")?.child("location")?.let {
                                pendingSlurs.add(PendingSlur(ev, it.int("measures") ?: 0, fraction(it.text("fractions"))))
                            }
                            s.tagName == "endSpanner" -> closeById(s.attr("id"))
                        }
                    }
                    "Spanner" -> {
                        val type = c.attr("type").orEmpty()
                        if (c.has("next")) c.child(type)?.let { open.add(OpenSpan(type, c, staff, mi, tick)) }
                    }
                    "endSpanner" -> closeById(c.attr("id"))
                    "Volta", "Pedal", "HairPin", "Ottava" ->
                        c.attr("id")?.let { byId[it] = OpenSpan(c.tagName, c, staff, mi, tick) }
                    "Clef" -> {
                        val name = c.text("concertClefType") ?: c.text("subtype") ?: "G"
                        m.clefs.add(ClefChange(staff, tick.coerceIn(0, m.length), Clef.ofMuseScore(name)))
                    }
                    "Tempo" -> addTempo(c, m, tick)
                    "Dynamic" -> {
                        val name = c.text("subtype").orEmpty()
                        if (name.isNotEmpty() && name.all { it in "pmfszrn" }) {
                            m.dynamics.add(DynamicMark(staff, tick, name, c.int("velocity")?.takeIf { it > 0 } ?: velocityOf(name)))
                        }
                    }
                    "Fermata" -> pendingArtics.add(Artic.FERMATA)
                    "Harmony" -> readHarmony(c, staff, tick)?.let(m.harmonies::add)
                    "StaffText" -> c.text("text")?.takeIf { it.isNotBlank() && it.length <= 60 }
                        ?.let { m.texts.add(TextMark(staff, tick, it)) }
                }
            }
        }

        // 相对终点：小节差 + 小节内位置差
        fun resolve(measure: Int, rel: Int, dm: Int, df: Int): Int {
            val target = measure + dm
            return if (target >= measures.size) measures.last().end else measures[target].start + rel + df
        }
        for (o in open) {
            val loc = o.el.child("next")?.child("location") ?: continue
            val end = resolve(o.measure, o.rel, loc.int("measures") ?: 0, fraction(loc.text("fractions")))
            spans.add(RawSpan(o.type, o.el.child(o.type)!!, staff, measures[o.measure].start + o.rel, end))
        }
        // 没找到终点的 2.x 记号，按延续到曲末处理会很突兀，直接丢弃
        for ((id, start) in slurStart) slurEnd[id]?.let { slurs.add(Slur(start, it)) }
        if (pendingSlurs.isNotEmpty()) {
            val at = HashMap<Long, MutableList<ScoreEvent>>()
            for (m in measures) for (e in m.events) if (e.staff == staff && !e.isRest) {
                at.getOrPut((m.start + e.tick).toLong()) { ArrayList() }.add(e)
            }
            for (p in pendingSlurs) {
                val end = resolve(p.event.measure, p.event.tick, p.dm, p.df).toLong()
                val candidates = at[end].orEmpty().filter { it.id != p.event.id && it.grace == null }
                val target = candidates.firstOrNull { it.voice == p.event.voice } ?: candidates.firstOrNull() ?: continue
                slurs.add(Slur(p.event.id, target.id))
            }
        }
    }

    /** 选中的不是第一件乐器时，速度和房子仍写在整份曲谱的第一行。 */
    private fun readGlobalMarks(el: Element, measures: List<Measure>, spans: MutableList<RawSpan>) {
        el.all("Measure").forEachIndexed { mi, mEl ->
            val m = measures.getOrNull(mi) ?: return@forEachIndexed
            val stream = mEl.child("voice")?.children ?: mEl.children
            for (c in stream) when {
                c.tagName == "Tempo" && m.tempos.isEmpty() -> addTempo(c, m, 0)
                c.tagName == "Spanner" && c.attr("type") == "Volta" && c.has("next") -> {
                    val loc = c.child("next")!!.child("location")
                    val target = mi + (loc?.int("measures") ?: 0)
                    val end = (measures.getOrNull(target)?.start ?: measures.last().end) + fraction(loc?.text("fractions"))
                    c.child("Volta")?.let { spans.add(RawSpan("Volta", it, 0, m.start, end)) }
                }
            }
        }
    }

    private fun addTempo(c: Element, m: Measure, tick: Int) {
        val qps = c.text("tempo")?.toDoubleOrNull() ?: return
        if (qps <= 0) return
        val text = c.text("text")?.replace(Regex("\\s+"), " ")?.takeIf { t -> t.any { it.isLetter() } && '=' !in t }
        m.tempos.add(TempoMark(tick.coerceIn(0, m.length), qps * 60, text))
    }

    private fun readEvent(
        c: Element, staff: Int, voice: Int, m: Measure, tick: Int, tuplets: List<Tuplet>,
        pending: Set<Artic>, beamPrefix: String, tremolo: Tremolo?,
    ): ScoreEvent {
        val typeName = c.text("durationType")
        val dots = c.int("dots") ?: 0
        val whole = typeName == "measure" || c.tagName == "RepeatMeasure" || c.tagName == "MeasureRepeat"
        val type = NoteType.of(typeName) ?: NoteType.WHOLE
        val dur = if (whole) {
            measureDuration(c) ?: m.length
        } else {
            // 双音震音的两个音各写全长、各占一半，文件里另有实际时值
            val pair = tremolo != null && tremolo.kind != TremoloKind.SINGLE
            (if (pair) measureDuration(c) else null)
                ?: (tuplets.fold(type.withDots(dots)) { d, t -> d * t.normal / t.actual } / if (pair) 2 else 1)
        }
        val grace = graceOf(c)
        val artics = HashSet<Artic>()
        if (grace == null) artics.addAll(pending)
        c.all("Articulation").forEach { a -> articOf(a.text("subtype").orEmpty())?.let(artics::add) }
        c.all("Ornament").forEach { a -> articOf(a.text("subtype").orEmpty())?.let(artics::add) }
        return ScoreEvent(
            id = "e${nextEvent++}",
            staff = staff, voice = voice, measure = m.index, tick = tick,
            dur = if (grace != null) 0 else dur,
            type = type, dots = dots,
            notes = if (c.tagName == "Chord") c.all("Note").map(::readNote).sortedBy { it.midi } else emptyList(),
            grace = grace,
            tuplets = tuplets,
            beamMode = when (c.text("BeamMode")) {
                "no", "none" -> BeamMode.NONE
                "begin", "begin32", "begin64", "begin16" -> BeamMode.BEGIN
                "mid" -> BeamMode.MID
                "end" -> BeamMode.END
                else -> BeamMode.AUTO
            },
            beamGroup = c.text("Beam")?.takeIf { legacy && it.isNotEmpty() }?.let { "$beamPrefix${m.index}-$it" },
            stemUp = when (c.text("StemDirection")) { "up" -> true; "down" -> false; else -> null },
            artics = artics,
            staffMove = c.int("staffMove") ?: c.int("move") ?: 0,
            arpeggio = c.has("Arpeggio"),
            wholeMeasure = whole && c.tagName != "Chord",
            lyrics = c.all("Lyrics").mapNotNull { it.text("text")?.takeIf(String::isNotEmpty) },
            tremolo = tremolo,
        )
    }

    private fun graceOf(c: Element): Grace? = when {
        c.has("acciaccatura") -> Grace.ACCIACCATURA
        c.children.any { it.tagName == "appoggiatura" || it.tagName.startsWith("grace") } -> Grace.APPOGGIATURA
        else -> null
    }

    private fun tremoloOf(c: Element): Tremolo? {
        val el = c.child("Tremolo") ?: c.child("TremoloTwoChord") ?: c.child("TremoloSingleChord") ?: return null
        val sub = el.text("subtype").orEmpty()
        val marks = when (sub.drop(1)) { "8" -> 1; "16" -> 2; "32" -> 3; "64" -> 4; else -> 3 }
        return Tremolo(if (sub.startsWith("c")) TremoloKind.START else TremoloKind.SINGLE, marks)
    }

    private fun readNote(n: Element): ScoreNote {
        val midi = n.int("pitch") ?: 60
        val ties = n.all("Spanner").filter { it.attr("type") == "Tie" }
        return ScoreNote(
            id = "n${nextNote++}",
            midi = midi,
            tpc = n.int("tpc") ?: guessTpc(midi, 0),
            accidental = n.child("Accidental")?.text("subtype")?.let(::accidentalOf),
            tieStart = n.has("Tie") || ties.any { it.has("next") },
            // 2.x 里音符内的 endSpanner 只会是延音线的终点
            tieStop = n.has("endSpanner") || ties.any { it.has("prev") },
            finger = n.all("Fingering").mapNotNull { it.text("text") }.firstOrNull { it.length == 1 && it[0] in '1'..'5' },
            silent = n.text("play") == "0",
        )
    }

    private fun resolveTuplets(id: String?, defs: Map<String, Pair<Tuplet, String?>>): List<Tuplet> {
        val out = ArrayList<Tuplet>()
        var cur = id
        while (cur != null && out.size < 4) {
            val (t, parent) = defs[cur] ?: break
            out.add(0, t)
            cur = parent
        }
        return out
    }

    private fun readHarmony(c: Element, staff: Int, tick: Int): HarmonyMark? {
        val src = c.child("harmonyInfo") ?: c
        val root = src.int("root") ?: return null
        return HarmonyMark(staff, tick, root, src.int("base") ?: src.int("bass"), src.text("name").orEmpty())
    }

    // ---- 跨度记号 ----

    private fun toSpan(s: RawSpan): Span? {
        val sub = s.el.text("subtype").orEmpty()
        if (s.end <= s.start) return null
        return when (s.type) {
            "Pedal" -> Span(SpanKind.PEDAL, s.staff, s.start, s.end)
            "HairPin" -> Span(
                if (sub == "1" || sub == "3") SpanKind.DIMINUENDO else SpanKind.CRESCENDO, s.staff, s.start, s.end,
            )
            "Ottava" -> Span(SpanKind.OTTAVA, s.staff, s.start, s.end, octaves = when (sub) {
                "8va", "0", "" -> 1
                "8vb", "8ba", "2" -> -1
                "15ma", "1" -> 2
                "15mb", "15ba", "3" -> -2
                "22ma", "4" -> 3
                "22mb", "22ba", "5" -> -3
                else -> 1
            })
            else -> null
        }
    }

    private fun applyVoltas(spans: List<RawSpan>, measures: List<Measure>) {
        for (s in spans) if (s.type == "Volta") {
            val endings = s.el.text("endings").orEmpty().split(',', ' ', '.').mapNotNull { it.trim().toIntOrNull() }.toSet()
            if (endings.isEmpty()) continue
            for (m in measures) if (m.start >= s.start - m.length + 1 && m.start < s.end && m.end > s.start) {
                m.endings = endings
            }
        }
    }

    // ---- 取值 ----

    private fun measureDuration(c: Element): Int? {
        val d = c.child("duration") ?: return null
        val z = d.attr("z")?.toIntOrNull()
        val n = d.attr("n")?.toIntOrNull()
        return if (z != null && n != null) z * TPQ * 4 / n else fraction(d.textContent.trim()).takeIf { it > 0 }
    }

    private fun locationTicks(c: Element): Int = fraction(c.text("fractions"))

    private fun fraction(s: String?): Int {
        val p = s?.split('/') ?: return 0
        val a = p.getOrNull(0)?.trim()?.toLongOrNull() ?: return 0
        val b = p.getOrNull(1)?.trim()?.toLongOrNull() ?: 1
        return if (b == 0L) 0 else (a * TPQ * 4 / b).toInt()
    }

    private fun accidentalOf(s: String): String? {
        val k = s.lowercase()
        return when {
            "doublesharp" in k || "sharpsharp" in k || k == "sharp2" -> "double-sharp"
            "doubleflat" in k || k == "flat2" -> "flat-flat"
            "sharp" in k -> "sharp"
            "flat" in k -> "flat"
            "natural" in k -> "natural"
            else -> null
        }
    }

    private fun articOf(s: String): Artic? {
        val k = s.lowercase()
        return when {
            "staccatissimo" in k -> Artic.STACCATISSIMO
            "staccato" in k || "portato" in k -> Artic.STACCATO
            "tenuto" in k -> Artic.TENUTO
            "marcato" in k -> Artic.MARCATO
            "accent" in k || "sforzato" in k -> Artic.ACCENT
            "fermata" in k -> Artic.FERMATA
            "shorttrill" in k || k == "prall" -> Artic.SHORT_TRILL
            "mordent" in k -> Artic.MORDENT
            "turn" in k -> Artic.TURN
            "trill" in k -> Artic.TRILL
            else -> null
        }
    }
}

internal fun velocityOf(dynamic: String): Int = when (dynamic) {
    "pppp", "ppp" -> 20
    "pp" -> 33
    "p" -> 49
    "mp" -> 64
    "mf" -> 80
    "f" -> 96
    "ff" -> 112
    "fff", "ffff" -> 124
    "sf", "sfz", "fz", "sffz", "rfz", "rf" -> 112
    "fp" -> 96
    else -> 80
}

internal fun numberMeasures(measures: List<Measure>) {
    var n = 0
    measures.forEachIndexed { i, m ->
        val pickup = i == 0 && m.length < m.nominal
        if (!pickup && !m.irregular) n++
        m.number = n
    }
}
