package app.pianomaster.score

import kotlin.math.abs
import kotlin.math.roundToInt

/** 读取标准 MIDI 文件，量化后生成两行谱表的曲谱。 */
object MidiFile {
    private class Raw(val midi: Int, val track: Int, val start: Double, val end: Double)

    fun parse(b: ByteArray, title: String): Score {
        var p = 0
        fun u8(): Int = b.getOrNull(p++)?.toInt()?.and(0xFF) ?: throw ScoreFormatException("MIDI 文件不完整")
        fun u16() = (u8() shl 8) or u8()
        fun u32() = (u16() shl 16) or u16()
        fun varLen(): Int { var v = 0; while (true) { val c = u8(); v = (v shl 7) or (c and 0x7F); if (c < 0x80) return v } }

        if (b.size < 14 || String(b, 0, 4, Charsets.US_ASCII) != "MThd") throw ScoreFormatException("不是 MIDI 文件")
        p = 8
        u16()
        val tracks = u16()
        val div = u16()
        if (div and 0x8000 != 0) throw ScoreFormatException("暂不支持按时间码计时的 MIDI 文件")
        p = 8 + ((b[4].toInt() and 0xFF shl 24) or (b[5].toInt() and 0xFF shl 16) or (b[6].toInt() and 0xFF shl 8) or (b[7].toInt() and 0xFF))

        val raws = ArrayList<Raw>()
        val tempos = ArrayList<Pair<Int, Double>>()
        val times = ArrayList<Triple<Int, Int, Int>>()
        var fifths = 0
        for (t in 0 until tracks) {
            if (p + 8 > b.size) break
            val id = String(b, p, 4, Charsets.US_ASCII); p += 4
            val len = u32()
            val end = (p + len).coerceAtMost(b.size)
            if (id != "MTrk") { p = end; continue }
            var tick = 0
            var status = 0
            val on = HashMap<Int, Int>()
            while (p < end) {
                tick += varLen()
                val c = u8()
                if (c >= 0x80) status = c else p--
                when {
                    status == 0xFF -> {
                        val type = u8(); val n = varLen(); val at = p
                        when (type) {
                            0x51 -> { val us = (u8() shl 16) or (u8() shl 8) or u8(); if (us > 0) tempos.add(ticksOf(tick, div) to 60_000_000.0 / us) }
                            0x58 -> { val num = u8(); val den = 1 shl u8(); if (num > 0) times.add(Triple(ticksOf(tick, div), num, den)) }
                            0x59 -> fifths = b[p].toInt().coerceIn(-7, 7)
                        }
                        p = at + n
                    }
                    status == 0xF0 || status == 0xF7 -> { val n = varLen(); p += n }
                    status and 0xF0 == 0xC0 || status and 0xF0 == 0xD0 -> u8()
                    else -> {
                        val d1 = u8(); val d2 = u8()
                        val cmd = status and 0xF0
                        val drum = status and 0x0F == 9
                        if (cmd == 0x90 && d2 > 0 && !drum) on[d1] = tick
                        else if ((cmd == 0x80 || cmd == 0x90) && !drum) on.remove(d1)?.let {
                            raws.add(Raw(d1, t, it.toDouble() * TPQ / div, tick.toDouble() * TPQ / div))
                        }
                    }
                }
            }
            p = end
        }
        if (raws.isEmpty()) throw ScoreFormatException("这个 MIDI 文件里没有音符")
        return build(raws, tempos, times, fifths, title)
    }

    private fun ticksOf(t: Int, div: Int) = (t.toLong() * TPQ / div).toInt()

    private fun build(raws: List<Raw>, tempos: List<Pair<Int, Double>>, times: List<Triple<Int, Int, Int>>, fifths: Int, title: String): Score {
        val byTrack = raws.groupBy { it.track }
        val hand: (Raw) -> Int = if (byTrack.size == 2) {
            val upper = byTrack.maxBy { (_, v) -> v.sumOf { it.midi }.toDouble() / v.size }.key
            { r -> if (r.track == upper) 0 else 1 }
        } else { r -> if (r.midi >= 60) 0 else 1 }

        // 逐拍判断用十六分还是三连音网格
        val triplet = HashMap<Int, Boolean>()
        for ((beat, group) in raws.groupBy { ((it.start + TPQ / 16.0) / TPQ).toInt() }) {
            fun error(grid: Int) = group.sumOf { r -> val x = r.start / grid; abs(x - x.roundToInt()) * grid }
            triplet[beat] = error(TPQ / 3) < error(TPQ / 4) * 0.6
        }
        fun quantize(x: Double): Int {
            val beat = ((x + TPQ / 16.0) / TPQ).toInt()
            val grid = if (triplet[beat] == true) TPQ / 3 else TPQ / 4
            return (x / grid).roundToInt() * grid
        }

        val total = raws.maxOf { it.end }.roundToInt()
        val measures = ArrayList<Measure>()
        var start = 0
        while (start < total) {
            val (_, n, d) = times.lastOrNull { it.first <= start } ?: Triple(0, 4, 4)
            measures.add(Measure(measures.size, start, n * TPQ * 4 / d, n, d, fifths))
            start = measures.last().end
        }
        numberMeasures(measures)
        for ((t, q) in tempos) measures.lastOrNull { it.start <= t }?.let { it.tempos.add(TempoMark((t - it.start).coerceIn(0, it.length), q)) }

        var noteId = 0
        var eventId = 0
        val beatTuplets = HashMap<Int, Tuplet>()
        for (staff in 0..1) {
            val onsets = raws.filter { hand(it) == staff }.groupBy { quantize(it.start) }.toSortedMap()
            val keys = onsets.keys.toList()
            var cursor = 0
            fun emit(from: Int, to: Int, chord: List<Raw>?) {
                var pos = from
                while (pos < to) {
                    val m = measures.lastOrNull { it.start <= pos } ?: return
                    if (pos >= m.end) return
                    val beat = pos / TPQ
                    val tri = triplet[beat] == true
                    val limit = minOf(to, m.end)
                    val piece: Triple<Int, NoteType, Int>
                    var tup: Tuplet? = null
                    if (tri && (pos % TPQ != 0 || limit < (beat + 1) * TPQ)) {
                        val len = minOf(limit, (beat + 1) * TPQ) - pos
                        tup = beatTuplets.getOrPut(beat * 2 + staff) { Tuplet(3, 2) }
                        piece = if (len >= TPQ * 2 / 3) Triple(TPQ * 2 / 3, NoteType.QUARTER, 0) else Triple(TPQ / 3, NoteType.EIGHTH, 0)
                    } else {
                        // 不跨进下一个三连音拍的中间
                        val nextTri = (beat + 1..(limit - 1) / TPQ).firstOrNull { triplet[it] == true && limit < (it + 1) * TPQ }
                        val cap = (nextTri?.let { it * TPQ } ?: limit).coerceAtLeast(pos + 1)
                        piece = largestPiece(pos - m.start, cap - pos)
                    }
                    val end = pos + piece.first
                    m.events.add(ScoreEvent(
                        id = "e${eventId++}", staff = staff, voice = 0, measure = m.index, tick = pos - m.start,
                        dur = piece.first, type = piece.second, dots = piece.third,
                        notes = chord.orEmpty().distinctBy { it.midi }.sortedBy { it.midi }.map {
                            ScoreNote("n${noteId++}", it.midi, guessTpc(it.midi, fifths), tieStart = end < to, tieStop = pos > from)
                        },
                        tuplets = listOfNotNull(tup),
                    ))
                    pos = end
                }
            }
            for ((i, at) in keys.withIndex()) {
                if (at > cursor) emit(cursor, at, null)
                val chord = onsets[at]!!
                val next = keys.getOrNull(i + 1) ?: Int.MAX_VALUE
                val grid = if (triplet[at / TPQ] == true) TPQ / 3 else TPQ / 4
                val wanted = quantize(chord.maxOf { it.end }).coerceAtLeast(at + grid)
                // 不足一拍的小空隙直接连上，避免满谱都是休止符
                val end = if (next != Int.MAX_VALUE && next - wanted < TPQ) next else minOf(wanted, next, measures.last().end)
                emit(at, end, chord)
                cursor = maxOf(end, at)
            }
            if (cursor < measures.last().end) emit(cursor, measures.last().end, null)
        }
        return Score(title, "", 2, listOf(Clef.G, Clef.F), measures, partNames = listOf("Piano"))
    }

    private val PIECES = listOf(
        Triple(TPQ * 4, NoteType.WHOLE, 0), Triple(TPQ * 3, NoteType.HALF, 1), Triple(TPQ * 2, NoteType.HALF, 0),
        Triple(TPQ * 3 / 2, NoteType.QUARTER, 1), Triple(TPQ, NoteType.QUARTER, 0),
        Triple(TPQ * 3 / 4, NoteType.EIGHTH, 1), Triple(TPQ / 2, NoteType.EIGHTH, 0), Triple(TPQ / 4, NoteType.N16, 0),
    )

    private fun largestPiece(pos: Int, room: Int): Triple<Int, NoteType, Int> =
        PIECES.firstOrNull { (len, type, _) -> len <= room && pos % (if (len >= TPQ) TPQ else type.ticks) == 0 }
            ?: Triple(room, NoteType.N16, 0)
}
