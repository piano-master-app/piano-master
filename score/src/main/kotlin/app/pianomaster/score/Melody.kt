package app.pianomaster.score

/**
 * 内置练习曲用的文字记法。
 *
 * `C4/4` 中央 C 四分音符；`F#4/8.` 附点八分；`C4+E4+G4/2` 和弦；`R/4` 休止；
 * `C4@1` 指法；结尾 `~` 延音线；省略时值则沿用前一个；`|` 分小节。
 */
object Melody {
    fun score(
        title: String, right: String, left: String? = null, composer: String = "",
        beats: Int = 4, beatType: Int = 4, fifths: Int = 0, qpm: Double = 80.0, pickup: Int = 0,
    ): Score {
        val hands = listOfNotNull(right, left)
        val bars = hands.map { h -> h.trim().trim('|').split('|').map(String::trim) }
        require(bars.all { it.size == bars[0].size }) { "$title：两只手的小节数不同 ${bars.map { it.size }}" }
        val measures = ArrayList<Measure>()
        var start = 0
        var note = 0
        var event = 0
        val full = beats * TPQ * 4 / beatType
        val lastType = Array(hands.size) { NoteType.QUARTER to 0 }
        val tied = Array(hands.size) { HashSet<Int>() }
        for (i in bars[0].indices) {
            val length = if (i == 0 && pickup > 0) pickup * TPQ * 4 / beatType else full
            val m = Measure(i, start, length, beats, beatType, fifths)
            for (staff in hands.indices) {
                var tick = 0
                for (token in bars[staff][i].split(Regex("\\s+")).filter(String::isNotEmpty)) {
                    val tie = token.endsWith("~")
                    val parts = token.trimEnd('~').split('/')
                    if (parts.size > 1) {
                        val d = parts[1]
                        val base = d.trimEnd('.')
                        val type = NoteType.entries.first { it.ticks == TPQ * 4 / base.toInt() }
                        lastType[staff] = type to d.length - base.length
                    }
                    val (type, dots) = lastType[staff]
                    val dur = type.withDots(dots)
                    val pitches = if (parts[0] == "R") emptyList() else parts[0].split('+').map(::pitch)
                    m.events.add(ScoreEvent(
                        id = "e${event++}", staff = staff, voice = 0, measure = i, tick = tick, dur = dur,
                        type = type, dots = dots, wholeMeasure = pitches.isEmpty() && dur == length && tick == 0,
                        notes = pitches.map { (midi, tpc, finger) ->
                            ScoreNote("n${note++}", midi, tpc, finger = finger, tieStart = tie, tieStop = midi in tied[staff])
                        }.sortedBy { it.midi },
                    ))
                    tied[staff].clear()
                    if (tie) tied[staff].addAll(pitches.map { it.first })
                    tick += dur
                }
                require(tick == length) { "$title 第 ${i + 1} 小节第 ${staff + 1} 行时值不对：$tick / $length" }
            }
            measures.add(m)
            start += length
        }
        measures[0].tempos.add(TempoMark(0, qpm))
        numberMeasures(measures)
        val clefs = if (left == null) {
            val avg = measures.flatMap { m -> m.events.flatMap { e -> e.notes.map { it.midi } } }.average()
            listOf(if (avg < 57) Clef.F else Clef.G)
        } else listOf(Clef.G, Clef.F)
        return Score(title, composer, hands.size, clefs, measures, partNames = listOf("Piano"))
    }

    private fun pitch(s: String): Triple<Int, Int, String?> {
        val finger = s.substringAfter('@', "").ifEmpty { null }
        val body = s.substringBefore('@')
        val step = body[0]
        val alter = body.count { it == '#' } - body.drop(1).count { it == 'b' }
        val octave = body.last().digitToInt()
        val semis = intArrayOf(9, 11, 0, 2, 4, 5, 7)[step - 'A']
        return Triple((octave + 1) * 12 + semis + alter, tpcOf(step, alter), finger)
    }
}
