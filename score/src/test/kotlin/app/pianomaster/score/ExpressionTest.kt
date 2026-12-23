package app.pianomaster.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 装饰音、渐强渐弱、踏板和跨行的音：读进来，弹出来。 */
class ExpressionTest {
    private fun note(step: String, octave: Int, type: String, dur: Int, extra: String = "", staff: Int = 1, voice: Int = 1, alter: Int = 0, grace: Boolean = false) =
        "<note>${if (grace) "<grace/>" else ""}<pitch><step>$step</step>${if (alter != 0) "<alter>$alter</alter>" else ""}<octave>$octave</octave></pitch>${if (grace) "" else "<duration>$dur</duration>"}<voice>$voice</voice><type>$type</type><staff>$staff</staff>$extra</note>"
    private fun dir(body: String, staff: Int = 1) = "<direction><direction-type>$body</direction-type><staff>$staff</staff></direction>"
    private fun score(fifths: Int, vararg measures: String) = MusicXmlParser().parse(("""<score-partwise version="4.0"><part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list><part id="P1">""" +
        measures.mapIndexed { i, m -> "<measure number=\"${i + 1}\">${if (i == 0) "<attributes><divisions>4</divisions><key><fifths>$fifths</fifths></key><time><beats>4</beats><beat-type>4</beat-type></time><staves>2</staves></attributes><sound tempo=\"60\"/>" else ""}$m</measure>" }.joinToString("") + "</part></score-partwise>").toByteArray())
    private fun ornament(o: String, fingers: String = "") = "<notations><ornaments>$o</ornaments>${if (fingers.isEmpty()) "" else "<technical>$fingers</technical>"}</notations>"
    private fun played(s: Score, i: Int = 0) = Timeline.of(s).notes[i].strokes.map { it.midi }

    @Test fun ornamentsUseTheRightNeighbours() {
        // 一个升号：E 的上方是 F#；本小节前面写过还原 F 就用还原的；颤音自带升降号最优先
        val trill = ornament("<trill-mark/>")
        assertEquals(setOf(76, 78), played(score(1, note("E", 5, "whole", 16, trill))).toSet())
        assertEquals(setOf(76, 77), played(score(1, note("F", 5, "half", 8) + note("E", 5, "half", 8, trill)), 1).toSet())
        assertEquals(setOf(83, 85), played(score(0, note("B", 5, "whole", 16, ornament("<trill-mark/><accidental-mark>sharp</accidental-mark>")))).toSet())
        assertEquals(listOf(72, 74, 72), played(score(0, note("C", 5, "quarter", 4, ornament("<inverted-mordent/>")) + note("C", 5, "half", 8))))
        assertEquals(listOf(72, 71, 72), played(score(0, note("C", 5, "quarter", 4, ornament("<mordent/>")))))
        assertEquals(listOf(74, 72, 71, 72), played(score(0, note("C", 5, "quarter", 4, ornament("<turn/>")))))
    }

    @Test fun trillStartsAndEndsOnTheMainNoteBeforeTheClosingGraces() {
        val s = score(0, note("C", 5, "whole", 16, ornament("<trill-mark/>", "<fingering>2</fingering><fingering>3</fingering>")), note("B", 4, "16th", 0, grace = true) + note("C", 5, "16th", 0, grace = true) + note("D", 5, "whole", 16))
        val t = Timeline.of(s); val n = t.notes[0]; val graces = t.notes.filter { it.grace }
        assertEquals(72, n.strokes.first().midi); assertEquals(72, n.strokes.last().midi)
        assertEquals(graces.minOf { it.startMs }, n.strokes.last().endMs, 1e-6)
        assertTrue(n.strokes.zipWithNext().all { (a, b) -> a.midi != b.midi && a.endMs <= b.startMs + 1e-6 })
        assertEquals(listOf("2", "3", "2"), n.strokes.take(3).map { it.finger })
        assertEquals("谱上仍是一个音", 2, t.steps.size)
    }

    @Test fun playingTheOrnamentIsNotWrong() {
        val s = score(0, note("C", 5, "half", 8, ornament("<trill-mark/>")) + note("G", 5, "half", 8))
        for (mode in listOf(PracticeMode.WAIT, PracticeMode.TEMPO)) {
            val p = PracticeSession(Timeline.of(s), PracticeConfig(mode, countInBeats = 0))
            p.advance(10.0)
            val events = p.press(72) + p.press(74) + p.press(72) + p.press(74)
            assertEquals("$mode", 0, events.count { it is SessionEvent.Wrong })
            assertEquals(1, events.count { it is SessionEvent.Judged })
            assertEquals("别的音照样算错", 1, p.press(65).count { it is SessionEvent.Wrong })
        }
        // 应用示范时真的来回弹，每一下都有始有终
        val p = PracticeSession(Timeline.of(s), PracticeConfig(PracticeMode.LISTEN, countInBeats = 0)); val events = ArrayList<SessionEvent>()
        while (!p.finished) events += p.advance(5.0)
        assertTrue(events.count { it is SessionEvent.PlayNote } > 10)
        assertEquals(events.count { it is SessionEvent.PlayNote }, events.count { it is SessionEvent.StopNote })
    }

    @Test fun hairpinsChangeTheLoudness() {
        val bar = (1..4).joinToString("") { note("C", 5, "quarter", 4) }
        fun loud(s: Score) = Timeline.of(s).notes.map { it.velocity }
        val p = velocityOf("p"); val f = velocityOf("f")
        val up = loud(score(0, dir("<dynamics><p/></dynamics>") + dir("<wedge type=\"crescendo\"/>") + bar + dir("<wedge type=\"stop\"/>"), dir("<dynamics><f/></dynamics>") + bar))
        assertEquals(p, up[0]); assertTrue(up.take(5).zipWithNext().all { (a, b) -> a < b }); assertEquals(List(4) { f }, up.drop(4))
        val down = loud(score(0, dir("<dynamics><f/></dynamics>") + dir("<wedge type=\"diminuendo\"/>") + bar + dir("<wedge type=\"stop\"/>"), bar))
        assertTrue(down.take(5).zipWithNext().all { (a, b) -> a > b }); assertEquals("停在弱下来的地方", 1, down.drop(4).toSet().size)
        val hit = loud(score(0, dir("<dynamics><p/></dynamics>") + note("C", 5, "quarter", 4) + dir("<dynamics><sfz/></dynamics>") + (1..3).joinToString("") { note("C", 5, "quarter", 4) }, dir("<dynamics><fp/></dynamics>") + bar))
        assertEquals("sfz 只管一个音，fp 之后变轻", listOf(p, velocityOf("sfz"), p, p, velocityOf("fp"), p, p, p), hit)
        val words = loud(score(0, dir("<dynamics><p/></dynamics>") + dir("<words>cresc.</words>") + bar, dir("<dynamics><f/></dynamics>") + bar))
        assertTrue(words.take(5).zipWithNext().all { (a, b) -> a < b })
    }

    @Test fun pedalAndCrossStaffNotesSurviveMusicXml() {
        val s = score(0, dir("<pedal type=\"start\"/>", 2) + note("C", 5, "whole", 16) + "<backup><duration>16</duration></backup>" + note("C", 3, "half", 8, staff = 2, voice = 5) + note("G", 4, "half", 8, staff = 1, voice = 5) + dir("<pedal type=\"stop\"/>", 2))
        val t = Timeline.of(s)
        assertEquals(listOf(true, false), t.pedals.map { it.down })
        assertEquals(listOf(Hand.RIGHT, Hand.LEFT, Hand.LEFT), t.notes.map { it.hand })
        // 两行谱共用声部 1 的文件，按画的位置算
        val shared = score(0, note("C", 5, "whole", 16) + "<backup><duration>16</duration></backup>" + note("C", 3, "whole", 16, staff = 2))
        assertEquals(listOf(Hand.RIGHT, Hand.LEFT), Timeline.of(shared).notes.map { it.hand })
    }
}
