package app.pianomaster.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreLogicTest {
    private val twoBars = Melody.score("t", "C4/4 D4 E4 F4 | G4/1", "C3/2 G3 | C3+E3/1", qpm = 60.0)

    // ---- 音名 ----
    @Test fun spelling() {
        fun s(m: Int, t: Int) = spell(m, t).let { "${it.step}${it.alter}${it.octave}" }
        assertEquals("C04", s(60, 14)); assertEquals("C14", s(61, 21)); assertEquals("D-14", s(61, 9))
        assertEquals("C-14", s(59, 7)); assertEquals("B13", s(60, 26)); assertEquals("F24", s(67, 27))
        for (f in -7..7) for (m in 21..108) assertEquals(m % 12, spell(m, guessTpc(m, f)).let {
            Math.floorMod(intArrayOf(9, 11, 0, 2, 4, 5, 7)[it.step - 'A'] + it.alter, 12) })
    }

    // ---- 时间轴 ----
    @Test fun timelineTimesFollowTempo() {
        val t = Timeline.of(twoBars)
        assertEquals(listOf(0.0, 1000.0, 2000.0, 3000.0, 4000.0), t.steps.map { it.timeMs })
        assertEquals(listOf(48, 60), t.steps[0].notes.map { it.midi })
        assertEquals(8000.0, t.durationMs, 0.01)
        assertEquals(8, t.beats.size)
        assertEquals(2, t.beats.count { it.downbeat })
    }

    @Test fun tiedNotesAreOnePress() {
        val t = Timeline.of(Melody.score("t", "C4/2 D4/2~ | D4/1", qpm = 60.0))
        assertEquals(2, t.notes.size)
        assertEquals(8000.0, t.notes[1].endMs, 0.01)
        assertEquals(2, t.notes[1].ids.size)
    }

    private fun bars(n: Int, edit: (List<Measure>) -> Unit): List<Int> {
        val ms = List(n) { Measure(it, it * TPQ * 4, TPQ * 4, 4, 4, 0) }
        edit(ms)
        return RepeatExpander.expand(ms)
    }

    @Test fun repeats() {
        assertEquals(listOf(0, 1, 0, 1, 2), bars(3) { it[1].endRepeat = 2 })
        assertEquals(listOf(0, 1, 2, 1, 2, 3), bars(4) { it[1].startRepeat = true; it[2].endRepeat = 2 })
        assertEquals(listOf(0, 0, 0, 1), bars(2) { it[0].endRepeat = 3 })
    }

    @Test fun endings() {
        assertEquals(listOf(0, 1, 0, 2, 3), bars(4) { it[1].endings = setOf(1); it[1].endRepeat = 2; it[2].endings = setOf(2) })
        // 两组房子前后相接，第二组要重新从第一遍开始
        assertEquals(listOf(0, 1, 0, 2, 3, 4, 3, 5), bars(6) {
            it[1].endings = setOf(1); it[1].endRepeat = 2; it[2].endings = setOf(2)
            it[3].startRepeat = true; it[4].endings = setOf(1); it[4].endRepeat = 2; it[5].endings = setOf(2)
        })
    }

    @Test fun jumps() {
        assertEquals(listOf(0, 1, 2, 0, 1), bars(3) { it[1].fine = true; it[2].jump = Jump("D.C. al Fine", false, JumpUntil.FINE, false) })
        assertEquals(listOf(0, 1, 2, 3, 1, 2, 4), bars(5) {
            it[1].segno = true; it[2].toCoda = true; it[4].coda = true
            it[3].jump = Jump("D.S. al Coda", true, JumpUntil.CODA, false)
        })
        // 跳回后不再反复，直接走最后一个房子
        assertEquals(listOf(0, 1, 0, 2, 0, 2), bars(3) {
            it[1].endings = setOf(1); it[1].endRepeat = 2; it[2].endings = setOf(2)
            it[2].jump = Jump("D.C.", false, JumpUntil.END, false)
        })
    }

    @Test fun ottavaChangesPlayedPitchOnly() {
        val s = Score("t", "", 1, listOf(Clef.G), Melody.score("t", "C5/4 D5 E5 F5").measures,
            spans = listOf(Span(SpanKind.OTTAVA, 0, TPQ, TPQ * 3, 1)))
        assertEquals(listOf(72, 86, 88, 77), Timeline.of(s).notes.map { it.midi })
        assertTrue("<octave>6</octave>" in s.engravingXml)
    }

    @Test fun overlappingPedalsDoNotReleaseTheNewOne() {
        val s = Score("t", "", 1, listOf(Clef.G), Melody.score("t", "C4/1 | D4/1", qpm = 60.0).measures, spans = listOf(
            Span(SpanKind.PEDAL, 0, 0, TPQ * 4 + TPQ / 2), Span(SpanKind.PEDAL, 0, TPQ * 4, TPQ * 8)))
        assertEquals(listOf(0.0 to true, 3999.0 to false, 4000.0 to true, 7999.0 to false), Timeline.of(s).pedals.map { it.timeMs to it.down })
    }

    // ---- 等待模式 ----
    @Test fun waitModeStopsUntilAllPressed() {
        val s = PracticeSession(Timeline.of(twoBars), PracticeConfig(PracticeMode.WAIT))
        repeat(50) { s.advance(100.0) }
        assertTrue(s.position < 1.0)
        assertTrue(s.press(61).single() is SessionEvent.Wrong)
        s.press(60)
        assertEquals(listOf(48), s.expected().map { it.midi })
        s.press(48)
        assertEquals(listOf(62), s.expected().map { it.midi })
        repeat(50) { s.advance(100.0) }
        assertEquals(1000.0, s.position, 2.0)
        listOf(62, 64, 55, 65).forEach { s.press(it) }
        listOf(67, 48, 52).forEach { s.press(it) }
        var end: List<SessionEvent> = emptyList()
        repeat(60) { s.advance(100.0).let { e -> if (e.isNotEmpty()) end = end + e } }
        val r = end.filterIsInstance<SessionEvent.Finished>().single().result
        assertEquals(9, r.expected); assertEquals(9, r.hit); assertEquals(1, r.wrong)
        assertEquals(1, r.measures[0].wrong); assertEquals(0, r.measures[1].wrong)
    }

    @Test fun waitModeAccompaniesOtherHandInTime() {
        val s = PracticeSession(Timeline.of(twoBars), PracticeConfig(PracticeMode.WAIT, hands = setOf(Hand.RIGHT)))
        val before = (1..20).flatMap { s.advance(100.0) }
        assertTrue("没按键之前左手不该出声", before.none { it is SessionEvent.PlayNote })
        val now = s.press(60)
        assertEquals(listOf(48), now.filterIsInstance<SessionEvent.PlayNote>().map { it.note.midi })
    }

    // ---- 跟拍模式 ----
    private fun tempo(vararg presses: Pair<Double, Int>, speed: Double = 1.0, loop: IntRange? = null): List<SessionEvent> {
        val s = PracticeSession(Timeline.of(Melody.score("t", "C4/4 D4 E4 F4 | G4/1", qpm = 60.0)),
            PracticeConfig(PracticeMode.TEMPO, speed = speed, loop = loop))
        val out = ArrayList<SessionEvent>()
        val queue = presses.toMutableList()
        var t = 0.0
        while (!s.finished && t < 30000 && out.none { it is SessionEvent.LoopRestarted }) {
            while (queue.isNotEmpty() && queue[0].first <= t) out += s.press(queue.removeAt(0).second)
            out += s.advance(5.0); t += 5.0
        }
        return out
    }

    @Test fun tempoModeJudgesTiming() {
        val e = tempo(0.0 to 60, 1100.0 to 62, 2200.0 to 64, 2830.0 to 65)
        assertEquals(
            listOf(Judgement.PERFECT, Judgement.GOOD, Judgement.LATE, Judgement.EARLY, Judgement.MISSED),
            e.filterIsInstance<SessionEvent.Judged>().map { it.judgement },
        )
        val r = e.filterIsInstance<SessionEvent.Finished>().single().result
        assertEquals(5, r.expected); assertEquals(4, r.hit); assertEquals(1, r.late); assertEquals(1, r.early)
    }

    @Test fun tempoWindowIsRealTimeAtSlowSpeed() {
        // 半速时第二个音在真实时间 2000ms，晚 100ms 仍应是“良好”
        val e = tempo(0.0 to 60, 2100.0 to 62, speed = 0.5)
        assertEquals(Judgement.GOOD, e.filterIsInstance<SessionEvent.Judged>()[1].judgement)
        assertEquals(100.0, e.filterIsInstance<SessionEvent.Judged>()[1].deltaMs, 6.0)
    }

    @Test fun wrongNotesAndWeakSpot() {
        val e = tempo(0.0 to 60, 500.0 to 61, 1000.0 to 62, 2000.0 to 64, 3000.0 to 65)
        assertEquals(1, e.count { it is SessionEvent.Wrong })
        assertEquals(0..2, e.filterIsInstance<SessionEvent.Finished>().single().result.weakest())
    }

    @Test fun loopRestartsAndSpeedsUp() {
        val t = Timeline.of(Melody.score("t", "C4/4 D4 E4 F4 | G4/1", qpm = 60.0))
        val s = PracticeSession(t, PracticeConfig(PracticeMode.TEMPO, speed = 0.6, loop = 1..1, autoSpeedUp = true, targetSpeed = 1.0))
        assertEquals(4000.0, s.position, 0.01)
        val out = ArrayList<SessionEvent>(s.press(67))
        while (out.none { it is SessionEvent.LoopRestarted }) out += s.advance(10.0)
        assertEquals(0.65, out.filterIsInstance<SessionEvent.LoopRestarted>().single().newSpeed, 1e-6)
        assertEquals(4000.0, s.position, 0.01)
        assertFalse(s.finished)
        assertEquals(listOf(67), s.expected().map { it.midi })
    }

    @Test fun countInClicksBeforeStart() {
        val s = PracticeSession(Timeline.of(twoBars), PracticeConfig(PracticeMode.TEMPO, countInBeats = 4))
        assertEquals(-4000.0, s.position, 0.01)
        val clicks = (1..399).flatMap { s.advance(10.0) }.count { it is SessionEvent.Click }
        assertEquals(4, clicks)
    }

    // ---- MIDI ----
    @Test fun midiStreamHandlesRunningStatusAndRealtime() {
        val log = ArrayList<String>()
        val m = MidiStream(object : MidiStream.Sink {
            override fun noteOn(midi: Int, velocity: Int) { log += "+$midi/$velocity" }
            override fun noteOff(midi: Int) { log += "-$midi" }
            override fun sustain(down: Boolean) { log += "ped$down" }
        })
        fun feed(vararg b: Int) = m.feed(ByteArray(b.size) { b[it].toByte() }, 0, b.size)
        feed(0xFE, 0x90, 60, 0xF8, 100, 64, 90)      // 夹着时钟消息，第二个音省略状态字节
        feed(60, 0)                                  // 力度 0 等于松键，且跨数据包
        feed(0xF0, 1, 2, 3, 0xF7, 0xB0, 64, 127, 64, 0, 0xC0, 5, 0x80, 64, 0)
        assertEquals(listOf("+60/100", "+64/90", "-60", "pedtrue", "pedfalse", "-64"), log)
    }

    @Test fun midiFileBecomesTwoStaves() {
        fun ev(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
        // 480 分辨率：C4 四分、三连音 E4 F4 G4、左手 C3 二分
        val body = ev(0, 0xFF, 0x51, 3, 0x0F, 0x42, 0x40) + ev(0, 0x90, 60, 80, 0, 0x90, 48, 80) +
            ev(0x83, 0x60, 0x80, 60, 0, 0, 0x90, 64, 80, 0x81, 0x20, 0x80, 64, 0, 0, 0x90, 65, 80, 0x81, 0x20, 0x80, 65, 0, 0, 0x90, 67, 80) +
            ev(0x81, 0x20, 0x80, 67, 0, 0, 0x80, 48, 0, 0, 0xFF, 0x2F, 0)
        val head = "MThd".toByteArray() + ev(0, 0, 0, 6, 0, 0, 0, 1, 1, 0xE0) + "MTrk".toByteArray() + ev(0, 0, 0, body.size)
        val s = ScoreImporter.import(head + body, "测试_曲.mid")
        assertEquals("测试 曲", s.title)
        val t = Timeline.of(s)
        assertEquals(listOf(0, TPQ, TPQ * 4 / 3, TPQ * 5 / 3), t.steps.map { it.tick })
        assertEquals(listOf(48, 60), t.steps[0].notes.map { it.midi })
        assertEquals(1000.0, t.steps[1].timeMs, 0.5)
        for (m in s.measures) for (staff in 0..1) assertEquals(m.length, m.events.filter { it.staff == staff }.sumOf { it.dur })
    }

    @Test fun badFilesGiveReadableErrors() {
        assertThrows(ScoreFormatException::class.java) { ScoreImporter.import("hello".toByteArray(), "a.txt") }
        assertThrows(ScoreFormatException::class.java) { ScoreImporter.import("<museScore><Score>".toByteArray(), "a.mscx") }
        assertThrows(ScoreFormatException::class.java) { ScoreImporter.import("MThd".toByteArray(), "a.mid") }
    }

    @Test fun externalEntitiesAreNotLoaded() {
        val xml = """<?xml version="1.0"?><!DOCTYPE museScore [<!ENTITY x SYSTEM "file:///etc/hosts">]>
            <museScore version="3.02"><Score><Division>480</Division><metaTag name="workTitle">a&x;b</metaTag><Part><Staff id="1"/></Part>
            <Staff id="1"><Measure><voice><Chord><durationType>whole</durationType><Note><pitch>60</pitch><tpc>14</tpc></Note></Chord></voice></Measure></Staff></Score></museScore>"""
        val title = runCatching { ScoreImporter.import(xml.toByteArray(), "a.mscx").title }.getOrDefault("ab")
        assertEquals("ab", title)
    }
}
