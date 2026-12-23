package app.pianomaster.score

/** 把 [Score] 写成 MusicXML，供排版引擎使用。音符 id 原样保留，用于着色和光标定位。 */
class MusicXmlWriter(private val score: Score, private val fingers: Map<String, Int> = emptyMap()) {
    private val sb = StringBuilder(1 shl 16)
    private val slurStarts = HashMap<String, MutableList<Int>>()
    private val slurStops = HashMap<String, MutableList<Int>>()

    fun write(): String {
        assignSlurNumbers()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<score-partwise version=\"4.0\">")
        sb.append("<part-list><score-part id=\"P1\"><part-name></part-name></score-part></part-list><part id=\"P1\">")
        score.measures.forEach(::measure)
        sb.append("</part></score-partwise>")
        return sb.toString()
    }

    /** 连线编号按书写顺序配对。同一声部内可以立即复用，跨声部要等到下一小节，否则会连错音。 */
    private fun assignSlurNumbers() {
        class Use(val lane: Int, val end: Int, val endMeasure: Int)
        val at = HashMap<String, ScoreEvent>()
        for (m in score.measures) for (e in m.events) at[e.id] = e
        fun abs(e: ScoreEvent) = score.measures[e.measure].start + e.tick
        val uses = arrayOfNulls<Use>(17)
        for (s in score.slurs.sortedBy { s -> at[s.startEvent]?.let(::abs) ?: 0 }) {
            val a = at[s.startEvent] ?: continue
            val b = at[s.endEvent] ?: continue
            if (abs(b) < abs(a)) continue
            val lane = a.staff * 8 + a.voice
            val sameLane = b.staff == a.staff && b.voice == a.voice
            val n = (1..16).firstOrNull { i ->
                val u = uses[i] ?: return@firstOrNull true
                (u.lane == lane && sameLane && u.end <= abs(a)) || u.endMeasure < a.measure
            } ?: continue
            uses[n] = Use(if (sameLane) lane else -1, abs(b), b.measure)
            slurStarts.getOrPut(s.startEvent) { ArrayList() }.add(n)
            slurStops.getOrPut(s.endEvent) { ArrayList() }.add(n)
        }
    }

    private fun measure(m: Measure) {
        val prev = score.measures.getOrNull(m.index - 1)
        val next = score.measures.getOrNull(m.index + 1)
        sb.append("<measure number=\"").append(m.number).append('"')
        if (m.length < m.nominal && (m.index == 0 || m.irregular)) sb.append(" implicit=\"yes\"")
        sb.append('>')

        if (m.startRepeat || (m.endings.isNotEmpty() && prev?.endings != m.endings)) {
            sb.append("<barline location=\"left\">")
            if (m.startRepeat) sb.append("<bar-style>heavy-light</bar-style>")
            if (m.endings.isNotEmpty() && prev?.endings != m.endings) {
                val label = m.endings.sorted().joinToString(",")
                sb.append("<ending number=\"$label\" type=\"start\">$label.</ending>")
            }
            if (m.startRepeat) sb.append("<repeat direction=\"forward\"/>")
            sb.append("</barline>")
        }
        attributes(m, prev)
        if (m.segno) sb.append("<direction placement=\"above\"><direction-type><segno/></direction-type></direction>")
        if (m.coda) sb.append("<direction placement=\"above\"><direction-type><coda/></direction-type></direction>")

        var cursor = 0
        for (staff in 0 until score.staffCount) {
            val mine = m.events.filter { it.staff == staff }
            val voices = mine.groupBy { it.voice }.toSortedMap()
            val directions = directions(m, staff)
            if (voices.isEmpty()) {
                cursor = moveTo(cursor, 0)
                directions.forEach { cursor = moveTo(cursor, it.first); sb.append(it.second) }
                cursor = moveTo(cursor, 0)
                sb.append("<note><rest measure=\"yes\"/><duration>${m.length}</duration><voice>${staff * 4 + 1}</voice><staff>${staff + 1}</staff></note>")
                cursor = m.length
                continue
            }
            var first = true
            for ((_, events) in voices) {
                cursor = moveTo(cursor, 0)
                val sorted = events.sortedBy { it.tick }          // 稳定排序，倚音仍在主音之前
                val beams = Beaming.compute(m, sorted)
                val tupletMarks = tupletMarks(sorted)
                val pendingDirs = if (first) ArrayDeque(directions) else ArrayDeque()
                for (e in sorted) {
                    while (pendingDirs.isNotEmpty() && pendingDirs.first().first <= e.tick) {
                        val (t, xml) = pendingDirs.removeFirst()
                        cursor = moveTo(cursor, t); sb.append(xml)
                    }
                    clefsAt(m, staff, e, first).forEach { cursor = moveTo(cursor, it.tick); clef(it) }
                    cursor = moveTo(cursor, e.tick)
                    event(e, beams[e.id], tupletMarks[e.id].orEmpty())
                    cursor += e.dur
                }
                while (pendingDirs.isNotEmpty()) {
                    val (t, xml) = pendingDirs.removeFirst()
                    cursor = moveTo(cursor, t); sb.append(xml)
                }
                if (first) m.clefs.filter { it.staff == staff && it.tick > 0 && it !in written }.forEach {
                    cursor = moveTo(cursor, it.tick); clef(it)
                }
                first = false
            }
        }
        moveTo(cursor, m.length)

        if (m.fine) words("Fine", "fine=\"yes\"")
        if (m.toCoda) words("To Coda", "tocoda=\"coda\"")
        m.jump?.let { words(it.text, if (it.toSegno) "dalsegno=\"segno\"" else "dacapo=\"yes\"") }
        val endingStops = m.endings.isNotEmpty() && next?.endings != m.endings
        if (m.endRepeat > 0 || endingStops || m.doubleBar || next == null) {
            sb.append("<barline location=\"right\">")
            val last = next == null
            sb.append("<bar-style>").append(if (m.endRepeat > 0 || last) "light-heavy" else if (m.doubleBar) "light-light" else "regular").append("</bar-style>")
            if (endingStops) {
                val label = m.endings.sorted().joinToString(",")
                sb.append("<ending number=\"$label\" type=\"${if (m.endRepeat > 0) "stop" else "discontinue"}\"/>")
            }
            if (m.endRepeat > 0) sb.append("<repeat direction=\"backward\"${if (m.endRepeat > 2) " times=\"${m.endRepeat}\"" else ""}/>")
            sb.append("</barline>")
        }
        sb.append("</measure>\n")
    }

    private val written = HashSet<ClefChange>()

    private fun clefsAt(m: Measure, staff: Int, e: ScoreEvent, first: Boolean): List<ClefChange> {
        if (!first) return emptyList()
        return m.clefs.filter { it.staff == staff && it.tick in 1..e.tick && written.add(it) }
    }

    private fun attributes(m: Measure, prev: Measure?) {
        val key = prev == null || prev.fifths != m.fifths
        val time = prev == null || prev.beats != m.beats || prev.beatType != m.beatType
        val startClefs = m.clefs.filter { it.tick == 0 }
        if (!key && !time && startClefs.isEmpty()) return
        sb.append("<attributes>")
        if (prev == null) sb.append("<divisions>$TPQ</divisions>")
        if (key) sb.append("<key><fifths>${m.fifths}</fifths></key>")
        if (time) sb.append("<time><beats>${m.beats}</beats><beat-type>${m.beatType}</beat-type></time>")
        if (prev == null) sb.append("<staves>${score.staffCount}</staves>")
        for (staff in 0 until score.staffCount) {
            val c = startClefs.lastOrNull { it.staff == staff }?.clef ?: if (prev == null) score.initialClefs[staff] else null
            if (c != null) clefBody(staff, c)
        }
        sb.append("</attributes>")
    }

    private fun clef(c: ClefChange) {
        sb.append("<attributes>"); clefBody(c.staff, c.clef); sb.append("</attributes>")
    }

    private fun clefBody(staff: Int, c: Clef) {
        sb.append("<clef number=\"${staff + 1}\"><sign>${c.sign}</sign><line>${c.line}</line>")
        if (c.octave != 0) sb.append("<clef-octave-change>${c.octave}</clef-octave-change>")
        sb.append("</clef>")
    }

    private fun moveTo(from: Int, to: Int): Int {
        if (to > from) sb.append("<forward><duration>${to - from}</duration></forward>")
        if (to < from) sb.append("<backup><duration>${from - to}</duration></backup>")
        return to
    }

    private fun words(text: String, sound: String) {
        sb.append("<direction placement=\"above\"><direction-type><words>${Xml.escape(text)}</words></direction-type><staff>1</staff><sound $sound/></direction>")
    }

    /** 某行谱表在本小节内的力度、踏板、速度等记号，按位置排序。 */
    private fun directions(m: Measure, staff: Int): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        val st = "<staff>${staff + 1}</staff>"
        fun dir(tick: Int, place: String, body: String, extra: String = "") {
            out.add(tick.coerceIn(0, m.length) to "<direction placement=\"$place\"><direction-type>$body</direction-type>$st$extra</direction>")
        }
        if (staff == 0) for (t in m.tempos) {
            val sound = "<sound tempo=\"${fmt(t.qpm)}\"/>"
            t.text?.let { dir(t.tick, "above", "<words font-weight=\"bold\">${Xml.escape(it)}</words>") }
            val compound = m.beatType >= 8 && m.beats % 3 == 0
            val shown = Math.round(if (compound) t.qpm / 1.5 else t.qpm)
            dir(t.tick, "above", "<metronome><beat-unit>quarter</beat-unit>${if (compound) "<beat-unit-dot/>" else ""}<per-minute>$shown</per-minute></metronome>", sound)
        }
        for (h in m.harmonies) if (h.staff == staff && h.rootTpc != null) out.add(h.tick.coerceIn(0, m.length) to harmony(h))
        for (t in m.texts) if (t.staff == staff) dir(t.tick, "above", "<words>${Xml.escape(t.text)}</words>")
        for (d in m.dynamics) if (d.staff == staff) dir(d.tick, "below", "<dynamics><${d.name}/></dynamics>", if (d.velocity == velocityOf(d.name)) "" else "<sound dynamics=\"${fmt(d.velocity / 0.9)}\"/>")
        for (s in score.spans.filter { it.kind != SpanKind.PEDAL } + score.pedals) if (s.staff == staff) {
            val starts = s.start >= m.start && s.start < m.end
            val ends = s.end > m.start && s.end <= m.end
            when (s.kind) {
                SpanKind.PEDAL -> {
                    if (starts) dir(s.start - m.start, "below", "<pedal type=\"start\" line=\"no\" sign=\"yes\"/>")
                    if (ends) dir(s.end - m.start, "below", "<pedal type=\"stop\" line=\"no\" sign=\"yes\"/>")
                }
                SpanKind.CRESCENDO, SpanKind.DIMINUENDO -> {
                    val n = if (staff == 0) 1 else 2
                    if (starts) dir(s.start - m.start, "below", "<wedge number=\"$n\" type=\"${if (s.kind == SpanKind.CRESCENDO) "crescendo" else "diminuendo"}\"/>")
                    if (ends) dir(s.end - m.start, "below", "<wedge number=\"$n\" type=\"stop\"/>")
                }
                SpanKind.OTTAVA -> {
                    val size = if (kotlin.math.abs(s.octaves) >= 2) 15 else 8
                    if (starts) dir(s.start - m.start, if (s.octaves > 0) "above" else "below",
                        "<octave-shift number=\"${staff + 1}\" size=\"$size\" type=\"${if (s.octaves > 0) "down" else "up"}\"/>")
                    if (ends) dir(s.end - m.start, if (s.octaves > 0) "above" else "below",
                        "<octave-shift number=\"${staff + 1}\" size=\"$size\" type=\"stop\"/>")
                }
            }
        }
        // 同一位置先收尾再开始，避免前一段吞掉后一段
        return out.sortedWith(compareBy({ it.first }, { if ("type=\"stop\"" in it.second) 0 else 1 }))
    }

    private fun harmony(h: HarmonyMark): String {
        fun part(tag: String, tpc: Int): String {
            val s = spell(60, tpc)
            return "<$tag-step>${s.step}</$tag-step>" + if (s.alter != 0) "<$tag-alter>${s.alter}</$tag-alter>" else ""
        }
        val kind = when (h.kind) {
            "" -> "major"
            "m", "mi", "min", "-" -> "minor"
            "7" -> "dominant"
            "maj7", "Maj7", "M7" -> "major-seventh"
            "m7", "min7" -> "minor-seventh"
            else -> "other"
        }
        return "<harmony><root>${part("root", h.rootTpc!!)}</root><kind text=\"${Xml.escape(h.kind)}\">$kind</kind>" +
            (h.bassTpc?.let { "<bass>${part("bass", it)}</bass>" } ?: "") + "<staff>${h.staff + 1}</staff></harmony>"
    }

    private fun tupletMarks(events: List<ScoreEvent>): Map<String, List<String>> {
        val out = HashMap<String, MutableList<String>>()
        var open: List<Tuplet> = emptyList()
        var last: ScoreEvent? = null
        for (e in events.filter { it.grace == null }) {
            val common = open.zip(e.tuplets).takeWhile { (a, b) -> a === b }.size
            for (i in open.size downTo common + 1) out.getOrPut(last!!.id) { ArrayList() }.add("<tuplet type=\"stop\" number=\"$i\"/>")
            for (i in common until e.tuplets.size) {
                val t = e.tuplets[i]
                out.getOrPut(e.id) { ArrayList() }.add(
                    "<tuplet type=\"start\" number=\"${i + 1}\" bracket=\"${if (e.isRest) "yes" else "no"}\">" +
                        "<tuplet-actual><tuplet-number>${t.actual}</tuplet-number></tuplet-actual>" +
                        "<tuplet-normal><tuplet-number>${t.normal}</tuplet-number></tuplet-normal></tuplet>",
                )
            }
            open = e.tuplets
            last = e
        }
        for (i in open.size downTo 1) out.getOrPut(last!!.id) { ArrayList() }.add("<tuplet type=\"stop\" number=\"$i\"/>")
        return out
    }

    private fun event(e: ScoreEvent, beam: String?, tuplets: List<String>) {
        if (e.isRest) {
            sb.append("<note id=\"${e.id}\">")
            sb.append(if (e.wholeMeasure) "<rest measure=\"yes\"/>" else "<rest/>")
            sb.append("<duration>${e.dur}</duration><voice>${e.staff * 4 + e.voice + 1}</voice>")
            if (!e.wholeMeasure) typeAndDots(e)
            sb.append("<staff>${staffOf(e)}</staff>")
            if (tuplets.isNotEmpty()) sb.append("<notations>").append(tuplets.joinToString("")).append("</notations>")
            sb.append("</note>")
            return
        }
        e.notes.forEachIndexed { i, n ->
            sb.append("<note id=\"${n.id}\">")
            e.grace?.let { sb.append(if (it == Grace.ACCIACCATURA) "<grace slash=\"yes\"/>" else "<grace/>") }
            if (i > 0) sb.append("<chord/>")
            val s = spell(n.midi, n.tpc)
            // MusicXML 里八度记号范围内写实际音高
            val octave = s.octave + score.ottavaShift(e.staff, score.measures[e.measure].start + e.tick) / 12
            sb.append("<pitch><step>${s.step}</step>")
            if (s.alter != 0) sb.append("<alter>${s.alter}</alter>")
            sb.append("<octave>$octave</octave></pitch>")
            if (e.grace == null) sb.append("<duration>${e.dur}</duration>")
            if (n.tieStop) sb.append("<tie type=\"stop\"/>")
            if (n.tieStart) sb.append("<tie type=\"start\"/>")
            sb.append("<voice>${e.staff * 4 + e.voice + 1}</voice>")
            typeAndDots(e)
            n.accidental?.let { sb.append("<accidental>$it</accidental>") }
            if (e.tremolo != null && e.tremolo.kind != TremoloKind.SINGLE) {
                sb.append("<time-modification><actual-notes>2</actual-notes><normal-notes>1</normal-notes></time-modification>")
            } else if (e.tuplets.isNotEmpty() && e.grace == null) {
                sb.append("<time-modification><actual-notes>${e.tuplets.fold(1) { a, t -> a * t.actual }}</actual-notes>")
                sb.append("<normal-notes>${e.tuplets.fold(1) { a, t -> a * t.normal }}</normal-notes></time-modification>")
            }
            e.stemUp?.let { sb.append("<stem>${if (it) "up" else "down"}</stem>") }
            sb.append("<staff>${staffOf(e)}</staff>")
            if (i == 0 && beam != null) sb.append("<beam number=\"1\">$beam</beam>")
            notations(e, n, i, tuplets)
            if (i == 0) e.lyrics.forEachIndexed { v, t ->
                sb.append("<lyric number=\"${v + 1}\"><syllabic>single</syllabic><text>${Xml.escape(t)}</text></lyric>")
            }
            sb.append("</note>")
        }
    }

    private fun staffOf(e: ScoreEvent) = e.displayStaff.coerceIn(0, score.staffCount - 1) + 1

    private fun typeAndDots(e: ScoreEvent) {
        sb.append("<type>${e.type.xml}</type>")
        repeat(e.dots) { sb.append("<dot/>") }
    }

    private fun notations(e: ScoreEvent, n: ScoreNote, index: Int, tuplets: List<String>) {
        val body = StringBuilder()
        if (n.tieStop) body.append("<tied type=\"stop\"/>")
        if (n.tieStart) body.append("<tied type=\"start\"/>")
        if (index == 0) {
            slurStops[e.id]?.forEach { body.append("<slur number=\"$it\" type=\"stop\"/>") }
            slurStarts[e.id]?.forEach { body.append("<slur number=\"$it\" type=\"start\"/>") }
            tuplets.forEach { body.append(it) }
            for (group in listOf("ornaments", "articulations")) {
                val items = e.artics.filter { it.group == group }.map { "<${it.xml}/>" }.toMutableList()
                if (group == "ornaments") e.tremolo?.let { items.add("<tremolo type=\"${it.kind.name.lowercase()}\">${it.marks}</tremolo>") }
                if (items.isNotEmpty()) body.append("<$group>").append(items.joinToString("")).append("</$group>")
            }
            if (Artic.FERMATA in e.artics) body.append("<fermata/>")
        }
        val suggested = fingers[n.id]
        if (n.finger != null) body.append("<technical><fingering>${n.finger}</fingering></technical>")
        else if (suggested != null) body.append("<technical><fingering>$suggested</fingering></technical>")
        if (e.arpeggio) body.append("<arpeggiate/>")
        if (body.isNotEmpty()) sb.append("<notations>").append(body).append("</notations>")
    }

    private fun fmt(d: Double) = String.format(java.util.Locale.ROOT, "%.5f", d)
}

/** 计算符杠分组。旧格式直接用文件里的分组，否则按拍号的常规习惯分。 */
internal object Beaming {
    fun compute(m: Measure, events: List<ScoreEvent>): Map<String, String> {
        val out = HashMap<String, String>()
        val group = ArrayList<ScoreEvent>()
        fun flush() {
            if (group.size > 1) group.forEachIndexed { i, e ->
                out[e.id] = when (i) { 0 -> "begin"; group.lastIndex -> "end"; else -> "continue" }
            }
            group.clear()
        }
        for (graces in events.runs { it.grace != null }) if (graces.size > 1 && graces.all { it.type.flags > 0 }) {
            group.addAll(graces); flush()
        }
        val main = events.filter { it.grace == null }
        val unit = groupTicks(m, main)
        var prevEnd = -1
        for (e in main) {
            if (e.isRest || e.type.flags == 0 || e.beamMode == BeamMode.NONE) { flush(); prevEnd = -1; continue }
            val last = group.lastOrNull()
            val joins = last != null && prevEnd == e.tick && when {
                last.beamGroup != null || e.beamGroup != null -> last.beamGroup == e.beamGroup
                e.beamMode == BeamMode.BEGIN || last.beamMode == BeamMode.END -> false
                e.beamMode == BeamMode.MID || e.beamMode == BeamMode.END -> true
                else -> last.tick / unit == e.tick / unit
            }
            if (!joins) flush()
            group.add(e)
            prevEnd = e.tick + e.dur
        }
        flush()
        return out
    }

    private fun groupTicks(m: Measure, events: List<ScoreEvent>): Int {
        if (m.beatType >= 8) return if (m.beats % 3 == 0) m.beatTicks else TPQ * 4 / m.beatType * 2
        // 4/4、2/4 里只有八分音符时四个一组
        val onlyEighths = events.none { !it.isRest && (it.type.flags > 1 || it.tuplets.isNotEmpty()) }
        return if (onlyEighths && m.beatType == 4 && m.beats % 2 == 0) TPQ * 2 else m.beatTicks
    }

    private fun <T> List<T>.runs(test: (T) -> Boolean): List<List<T>> {
        val out = ArrayList<List<T>>()
        var cur = ArrayList<T>()
        for (x in this) if (test(x)) cur.add(x) else if (cur.isNotEmpty()) { out.add(cur); cur = ArrayList() }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }
}
