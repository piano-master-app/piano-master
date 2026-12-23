package app.pianomaster.score

import org.w3c.dom.Element

/** 读取 MusicXML（score-partwise）。原文直接交给排版引擎，只补上音符 id，保留原有排版细节。 */
class MusicXmlParser(private val fallbackTitle: String = "未命名曲谱") {

    fun parse(bytes: ByteArray, partIndex: Int? = null): Score {
        val root = Xml.parse(bytes).documentElement
        if (root.tagName == "score-timewise") throw ScoreFormatException("暂不支持按小节排列的 MusicXML，请在 MuseScore 里重新导出")
        if (root.tagName != "score-partwise") throw ScoreFormatException("不是 MusicXML 曲谱")
        val partEls = root.all("part")
        if (partEls.isEmpty()) throw ScoreFormatException("曲谱里没有内容")
        val names = root.child("part-list")?.all("score-part").orEmpty()
            .associate { (it.attr("id") ?: "") to (it.text("part-name") ?: "") }
        val partNames = partEls.map { names[it.attr("id") ?: ""].orEmpty().ifBlank { "乐器" } }
        val chosen = (partIndex ?: defaultPart(partEls, partNames)).coerceIn(partEls.indices)
        val part = partEls[chosen]

        for (other in partEls) if (other !== part) root.removeChild(other)
        root.child("part-list")?.let { list ->
            for (c in list.children) when {
                c.tagName != "score-part" || c.attr("id") != part.attr("id") -> list.removeChild(c)
                else -> { c.child("part-name")?.textContent = ""; c.child("part-abbreviation")?.let(c::removeChild) }
            }
        }

        val spans = ArrayList<Span>()
        val measures = readPart(part, spans)
        numberMeasures(measures)
        val staffCount = part.all("measure").firstNotNullOfOrNull { m -> m.all("attributes").firstNotNullOfOrNull { it.int("staves") } }
            ?: (measures.maxOfOrNull { m -> m.events.maxOfOrNull { it.staff } ?: 0 } ?: 0) + 1
        val title = root.child("work")?.text("work-title")?.takeIf { it.isNotBlank() }
            ?: root.text("movement-title")?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val composer = root.child("identification")?.all("creator")
            ?.firstOrNull { it.attr("type") == "composer" }?.textContent?.trim().orEmpty()
        return Score(
            title = title, composer = composer, staffCount = staffCount,
            initialClefs = List(staffCount) { if (it == 1) Clef.F else Clef.G },
            measures = measures, spans = spans, partNames = partNames, partIndex = chosen,
            sourceXml = Xml.serialize(root),
        )
    }

    private fun defaultPart(parts: List<Element>, names: List<String>): Int {
        fun staves(p: Element) = p.all("measure").firstOrNull()?.all("attributes")?.firstNotNullOfOrNull { it.int("staves") } ?: 1
        fun keyboard(i: Int) = listOf("piano", "钢琴", "keyboard", "klavier").any { it in names[i].lowercase() }
        parts.indices.firstOrNull { staves(parts[it]) >= 2 && keyboard(it) }?.let { return it }
        parts.indices.firstOrNull { staves(parts[it]) >= 2 }?.let { return it }
        return parts.indices.firstOrNull(::keyboard) ?: 0
    }

    /** 渐强渐弱、踏板这类有起有止的记号放进 [spans]。八度记号不用管，MusicXML 里写的就是实际音高。 */
    private fun readPart(part: Element, spans: MutableList<Span>): List<Measure> {
        val out = ArrayList<Measure>()
        val home = homeStaves(part)
        val open = HashMap<String, Triple<SpanKind, Int, Int>>()
        val growing = ArrayList<Triple<SpanKind, Int, Int>>()
        fun close(key: String, at: Int) { open.remove(key)?.let { (kind, staff, from) -> if (at > from) spans.add(Span(kind, staff, from, at)) } }
        var divisions = 1
        var beats = 4
        var beatType = 4
        var fifths = 0
        var start = 0
        var note = 0
        var event = 0
        // 文件里已有的音符 id 要保留：交换格式用它把音符和照片位置对应起来。不规范或重复的一律重新编号
        val kept = part.all("measure").flatMap { it.all("note") }.mapNotNull { it.attr("id") }.filter(ID::matches)
            .groupingBy { it }.eachCount().filterValues { it == 1 }.keys
        var endings: Set<Int> = emptySet()

        for ((mi, mEl) in part.all("measure").withIndex()) {
            var tick = 0
            var furthest = 0
            var chordStart = 0
            class Draft(val el: Element, val tick: Int, val dur: Int, val notes: MutableList<ScoreNote>)
            val drafts = ArrayList<Draft>()
            val tempos = ArrayList<TempoMark>()
            val dynamics = ArrayList<DynamicMark>()
            var startRepeat = false
            var endRepeat = 0
            var closeEnding = false
            var segno = false; var coda = false; var toCoda = false; var fine = false
            var jump: Jump? = null
            fun ticks(el: Element) = ((el.text("duration")?.toDoubleOrNull() ?: 0.0) * TPQ / divisions).toInt()

            fun sound(s: Element, at: Int) {
                s.attr("tempo")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { tempos.add(TempoMark(at, it)) }
                if (s.attr("segno") != null) segno = true
                if (s.attr("coda") != null) coda = true
                if (s.attr("tocoda") != null) toCoda = true
                if (s.attr("fine") != null) fine = true
                if (s.attr("dacapo") == "yes") jump = Jump("D.C.", false, JumpUntil.END, false)
                if (s.attr("dalsegno") != null) jump = Jump("D.S.", true, JumpUntil.END, false)
            }

            for (c in mEl.children) when (c.tagName) {
                "attributes" -> {
                    c.int("divisions")?.takeIf { it > 0 }?.let { divisions = it }
                    c.child("key")?.int("fifths")?.let { fifths = it }
                    c.child("time")?.let {
                        beats = it.text("beats")?.split('+')?.sumOf { b -> b.trim().toIntOrNull() ?: 0 }?.takeIf { b -> b > 0 } ?: beats
                        beatType = it.int("beat-type") ?: beatType
                    }
                }
                "backup" -> tick = (tick - ticks(c)).coerceAtLeast(0)
                "forward" -> tick += ticks(c)
                "note" -> {
                    val chord = c.has("chord")
                    val grace = c.has("grace")
                    val dur = if (grace) 0 else ticks(c)
                    val at = if (chord) chordStart else tick
                    val parsed = if (c.has("rest") || c.has("unpitched")) null else {
                        val id = c.attr("id")?.takeIf { it in kept } ?: run { while ("n$note" in kept) note++; "n${note++}" }
                        c.setAttribute("id", id)
                        readNote(c, id)
                    }
                    if (chord && drafts.isNotEmpty()) {
                        parsed?.let { drafts.last().notes.add(it) }
                    } else {
                        drafts.add(Draft(c, at, dur, listOfNotNull(parsed).toMutableList()))
                        chordStart = tick
                        tick += dur
                    }
                }
                "direction" -> {
                    c.child("sound")?.let { sound(it, tick) }
                    val staff = (c.int("staff") ?: 1) - 1
                    val at = start + (tick + ((c.text("offset")?.toDoubleOrNull() ?: 0.0) * TPQ / divisions).toInt()).coerceAtLeast(0)
                    for (t in c.all("direction-type")) {
                        if (t.has("segno")) segno = true
                        if (t.has("coda") && c.child("sound")?.attr("tocoda") == null) coda = true
                        t.child("dynamics")?.children?.firstOrNull()?.let {
                            val percent = c.child("sound")?.attr("dynamics")?.toDoubleOrNull()?.takeIf { v -> v > 0 }
                            dynamics.add(DynamicMark(staff, tick, it.tagName, percent?.let { v -> Math.round(v * 0.9).toInt().coerceIn(1, 127) } ?: velocityOf(it.tagName)))
                        }
                        t.child("wedge")?.let { w ->
                            val key = "wedge ${w.attr("number") ?: "1"}"
                            close(key, at)
                            when (w.attr("type")) {
                                "crescendo" -> open[key] = Triple(SpanKind.CRESCENDO, staff, at)
                                "diminuendo" -> open[key] = Triple(SpanKind.DIMINUENDO, staff, at)
                            }
                        }
                        t.child("pedal")?.let { p ->
                            val key = "pedal $staff"
                            when (p.attr("type")) {
                                "start", "sostenuto", "resume" -> { close(key, at); open[key] = Triple(SpanKind.PEDAL, staff, at) }
                                "change" -> { close(key, at); open[key] = Triple(SpanKind.PEDAL, staff, at) }
                                "stop", "discontinue" -> close(key, at)
                            }
                        }
                        for (w in t.all("words")) when {
                            GROW.containsMatchIn(w.textContent) -> growing.add(Triple(SpanKind.CRESCENDO, staff, at))
                            FADE.containsMatchIn(w.textContent) -> growing.add(Triple(SpanKind.DIMINUENDO, staff, at))
                        }
                        t.child("metronome")?.let { mt ->
                            val bpm = mt.text("per-minute")?.toDoubleOrNull()
                            if (bpm != null && c.child("sound")?.attr("tempo") == null) {
                                val unit = NoteType.of(mt.text("beat-unit")) ?: NoteType.QUARTER
                                tempos.add(TempoMark(tick, bpm * unit.withDots(mt.all("beat-unit-dot").size) / TPQ))
                            }
                        }
                    }
                }
                "sound" -> sound(c, tick)
                "barline" -> {
                    c.child("repeat")?.let {
                        if (it.attr("direction") == "forward") startRepeat = true
                        else endRepeat = it.attr("times")?.toIntOrNull()?.coerceAtLeast(2) ?: 2
                    }
                    c.child("ending")?.let { e ->
                        if (e.attr("type") == "start") {
                            endings = e.attr("number").orEmpty().split(',', ' ').mapNotNull { it.trim().toIntOrNull() }.toSet()
                        } else closeEnding = true
                    }
                }
            }
            for (d in drafts) furthest = maxOf(furthest, d.tick + d.dur)

            val nominal = beats * TPQ * 4 / beatType
            val implicit = mEl.attr("implicit") == "yes"
            // 弱起、反复处拆开的小节都会比拍号短，以实际内容为准
            val m = Measure(mi, start, if (furthest > 0) furthest else nominal, beats, beatType, fifths)
            m.irregular = implicit && mi > 0
            m.startRepeat = startRepeat; m.endRepeat = endRepeat; m.endings = endings
            m.segno = segno; m.coda = coda; m.toCoda = toCoda; m.fine = fine
            m.jump = jump
            m.tempos.addAll(tempos); m.dynamics.addAll(dynamics)
            for (d in drafts) m.events.add(toEvent("e${event++}", d.el, mi, d.tick, d.dur, d.notes, home))
            if (closeEnding) endings = emptySet()
            out.add(m)
            start += m.length
        }
        for (key in open.keys.sorted()) close(key, start)
        // 只写了 cresc.、dim. 几个字的，管到下一个力度记号为止，最多四小节
        for ((kind, staff, from) in growing) {
            val next = (out.flatMap { m -> m.dynamics.map { m.start + it.tick } } + spans.filter { it.kind != SpanKind.PEDAL }.map { it.start } + growing.map { it.third }).filter { it > from }.minOrNull() ?: start
            val far = out.filter { it.start > from }.getOrNull(3)?.start ?: start
            if (minOf(next, far) > from) spans.add(Span(kind, staff, from, minOf(next, far)))
        }
        // D.C. / D.S. 到哪里结束，取决于曲谱里有没有 Coda 或 Fine
        val until = when {
            out.any { it.toCoda } && out.any { it.coda } -> JumpUntil.CODA
            out.any { it.fine } -> JumpUntil.FINE
            else -> JumpUntil.END
        }
        for (m in out) m.jump = m.jump?.let { Jump(it.text, it.toSegno, until, false) }
        return out
    }

    /**
     * 每个声部属于哪只手（哪行谱表）。有的音为了好看画在另一行谱上，仍由原来那只手弹。
     * 声部号按“每行四个”编排时（MuseScore 和本应用都是）可以按号算；别的编法分不清，就按画的位置算。
     */
    private fun homeStaves(part: Element): Map<Int, Int> {
        val seen = HashMap<Int, HashMap<Int, Int>>()
        for (n in part.all("measure").flatMap { it.all("note") }) seen.getOrPut(n.int("voice") ?: 1) { HashMap() }.merge((n.int("staff") ?: 1) - 1, 1, Int::plus)
        val fits = seen.keys.any { it > 4 } && seen.all { (v, c) -> v >= 1 && 2 * (c[(v - 1) / 4] ?: 0) >= c.values.sum() }
        return if (fits) seen.keys.associateWith { (it - 1) / 4 } else emptyMap()
    }

    private fun toEvent(id: String, c: Element, measure: Int, tick: Int, dur: Int, notes: List<ScoreNote>, home: Map<Int, Int>): ScoreEvent {
        val artics = HashSet<Artic>()
        for (n in c.all("notations")) {
            for (g in n.all("articulations") + n.all("ornaments")) for (a in g.children) {
                Artic.entries.firstOrNull { it.xml == a.tagName }?.let(artics::add)
            }
            if (n.has("fermata")) artics.add(Artic.FERMATA)
        }
        val drawn = (c.int("staff") ?: 1) - 1
        val staff = home[c.int("voice") ?: 1] ?: drawn
        val sign = c.all("notations").flatMap { it.all("ornaments") }.firstNotNullOfOrNull { it.text("accidental-mark") }
        return ScoreEvent(
            id = id, staff = staff, staffMove = drawn - staff, voice = (c.int("voice") ?: 1) - 1,
            measure = measure, tick = tick, dur = dur,
            type = NoteType.of(c.text("type")) ?: NoteType.QUARTER, dots = c.all("dot").size,
            notes = notes,
            grace = c.child("grace")?.let { if (it.attr("slash") == "yes") Grace.ACCIACCATURA else Grace.APPOGGIATURA },
            artics = artics, ornamentAlter = when (sign) { "sharp" -> 1; "flat" -> -1; "natural" -> 0; else -> null },
        )
    }

    private fun readNote(c: Element, id: String): ScoreNote {
        val p = c.child("pitch") ?: throw ScoreFormatException("音符缺少音高")
        val step = p.text("step")?.firstOrNull() ?: 'C'
        val alter = p.text("alter")?.toDoubleOrNull()?.toInt() ?: 0
        val octave = p.int("octave") ?: 4
        val semis = intArrayOf(9, 11, 0, 2, 4, 5, 7)[(step - 'A').coerceIn(0, 6)]
        val ties = c.all("tie").map { it.attr("type") }
        val marked = c.all("notations").flatMap { it.all("technical") }.flatMap { it.all("fingering") }.map { it.textContent.trim() }
        return ScoreNote(
            id = id, midi = (octave + 1) * 12 + semis + alter, tpc = tpcOf(step, alter),
            tieStart = "start" in ties, tieStop = "stop" in ties,
            finger = c.all("notations").firstNotNullOfOrNull { it.child("technical")?.text("fingering") }
                ?.takeIf { it.length == 1 && it[0] in '1'..'5' },
            fingers = if (c.all("notations").any { it.has("ornaments") }) marked.mapNotNull { it.toIntOrNull()?.takeIf { f -> f in 1..5 } } else emptyList(),
        )
    }

    companion object {
        private val GROW = Regex("^\\s*(poco a poco )?cresc", RegexOption.IGNORE_CASE)
        private val FADE = Regex("^\\s*(poco a poco )?(dim|decresc|smorz|calando|morendo)", RegexOption.IGNORE_CASE)
        private val ID = Regex("[A-Za-z][A-Za-z0-9_-]{0,40}")

        /** 给没有标指法的音符补上推荐指法，其余内容原样保留。 */
        internal fun addFingers(xml: String, fingers: Map<String, Int>): String {
            val doc = Xml.parse(xml.toByteArray())
            for (part in doc.documentElement.all("part")) for (m in part.all("measure")) for (n in m.all("note")) {
                val f = fingers[n.attr("id") ?: continue] ?: continue
                if (n.all("notations").any { it.child("technical")?.has("fingering") == true }) continue
                val notations = n.child("notations") ?: doc.createElement("notations").also { e ->
                    // 规范要求 notations 位于 lyric 之前
                    n.insertBefore(e, n.child("lyric"))
                }
                val technical = notations.child("technical") ?: doc.createElement("technical").also(notations::appendChild)
                technical.appendChild(doc.createElement("fingering").apply { textContent = f.toString() })
            }
            return Xml.serialize(doc.documentElement)
        }
    }
}
