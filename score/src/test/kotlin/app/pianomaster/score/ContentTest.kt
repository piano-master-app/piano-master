package app.pianomaster.score

import app.pianomaster.score.content.Lessons
import app.pianomaster.score.content.PlayStep
import app.pianomaster.score.content.FindKeysStep
import app.pianomaster.score.content.ReadNotesStep
import app.pianomaster.score.content.Songs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentTest {
    /** 每首内置曲目都能生成、能转成曲谱，并且等待模式可以从头弹到尾。 */
    @Test fun everyPieceIsPlayable() {
        assertEquals(Songs.all.size, Songs.all.map { it.id }.toSet().size)
        for (p in Songs.all) check(p.title, p.build())
    }

    @Test fun everyLessonIsPlayable() {
        assertEquals(Lessons.all.size, Lessons.all.map { it.id }.toSet().size)
        for (l in Lessons.all) for (s in l.steps) when (s) {
            is PlayStep -> check("${l.title}/${s.title}", s.score(), s.hands)
            is FindKeysStep -> assertTrue(s.prompts.all { it.midi in 36..96 })
            is ReadNotesStep -> assertTrue(s.pool.size >= 5 && s.pool.all { it in 36..84 })
            else -> Unit
        }
    }

    private fun check(name: String, score: Score, hands: Set<Hand> = setOf(Hand.RIGHT, Hand.LEFT)) {
        val t = Timeline.of(score)
        assertTrue("$name 音域", t.notes.all { it.midi in 36..96 })
        assertEquals(name, score.noteCount, MusicXmlParser().parse(score.engravingXml.toByteArray()).noteCount)
        val s = PracticeSession(t, PracticeConfig(PracticeMode.WAIT, hands = hands))
        var guard = 0
        while (!s.finished && guard++ < 100_000) { s.expected().toList().forEach { s.press(it.midi) }; s.advance(50.0) }
        assertTrue("$name 弹不到结尾", s.finished)
        assertEquals("$name 准确率", 100, s.result().percent)
        // 单手一次要按的音不超过一只手的跨度
        for (st in t.steps) for (h in Hand.entries) st.notes.filter { it.hand == h }.map { it.midi }.let { n ->
            if (n.isNotEmpty()) assertTrue("$name 跨度过大 $n", n.max() - n.min() <= 12)
        }
    }

    @Test fun chordNames() {
        assertEquals("C", ChordNames.of(listOf(60, 64, 67)))
        assertEquals("C/E", ChordNames.of(listOf(52, 60, 67)))
        assertEquals("Am7", ChordNames.of(listOf(57, 60, 64, 67)))
        assertEquals("G7", ChordNames.of(listOf(55, 59, 62, 65)))
        assertNull(ChordNames.of(listOf(60, 61, 62)))
        assertNull(ChordNames.of(listOf(60, 64)))
    }
}
