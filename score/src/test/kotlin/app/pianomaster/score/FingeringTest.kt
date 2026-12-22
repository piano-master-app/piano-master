package app.pianomaster.score

import app.pianomaster.score.content.Songs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FingeringTest {
    private fun fingers(t: Timeline, hand: Hand, marked: Boolean = false): String {
        val r = Fingering.recommend(t, marked)
        return t.notes.filter { it.hand == hand }.joinToString("") { (r[it.index] ?: 0).toString() }
    }
    private fun marked(t: Timeline, hand: Hand) = t.notes.filter { it.hand == hand }.joinToString("") { it.finger ?: "-" }

    /** 六个大调音阶，两只手都要与教材指法完全一致。 */
    @Test fun scalesMatchTextbook() {
        for (p in Songs.all.filter { it.id.startsWith("scale") }) {
            val t = Timeline.of(p.build())
            for (h in Hand.entries) assertEquals("${p.title} $h", marked(t, h), fingers(t, h))
        }
    }

    @Test fun fiveFingerPositionStaysPut() {
        val t = Timeline.of(Melody.score("t", "C4/4 D4 E4 F4 | G4 F4 E4 D4 | C4 E4 G4 E4 | C4/1", "C3/4 D3 E3 F3 | G3 F3 E3 D3 | C3 E3 G3 E3 | C3/1", qpm = 100.0))
        assertEquals("1234543213531", fingers(t, Hand.RIGHT))
        assertEquals("5432123453135", fingers(t, Hand.LEFT))
    }

    @Test fun chordsUseNaturalFingers() {
        val t = Timeline.of(Melody.score("t", "C4+E4+G4/2 C4+E4+G4 | C4+E4+G4+C5/1", "C3+E3+G3/2 C3+E3+G3 | C3+C4/1", qpm = 80.0))
        assertEquals("1351351235", fingers(t, Hand.RIGHT))
        assertEquals("53153151", fingers(t, Hand.LEFT))
    }

    @Test fun slowRepeatedNotesKeepTheFinger() {
        val t = Timeline.of(Melody.score("t", "G4/4 G4 F4 F4 | E4 E4 D4/2 | C4/1", qpm = 96.0))
        val f = fingers(t, Hand.RIGHT)
        assertEquals("$f", f[0], f[1]); assertEquals("$f", f[2], f[3]); assertEquals("$f", f[4], f[5])
    }

    @Test fun fifthsUseThumbAndLittleFinger() {
        val t = Timeline.of(Songs.find("ode")!!.build())
        val f = Fingering.recommend(t)
        for (s in t.steps.take(8)) s.notes.filter { it.hand == Hand.LEFT }.takeIf { it.size == 2 }?.let { (low, high) ->
            assertEquals(5, f[low.index]); assertEquals(1, f[high.index])
        }
    }

    @Test fun marksInScoreAreKept() {
        val t = Timeline.of(Melody.score("t", "C4@2/4 D4 E4 F4@1 | G4/1", qpm = 100.0))
        fingers(t, Hand.RIGHT, marked = true).let { assertEquals('2', it[0]); assertEquals('1', it[3]) }
    }

    /** 内置曲目里，连贯的相邻两个不同的音不应该用同一个手指，和弦里手指不重复且顺序正确。 */
    @Test fun builtinPiecesArePlayable() {
        for (p in Songs.all) {
            val t = Timeline.of(p.build())
            val r = Fingering.recommend(t)
            for (h in Hand.entries) {
                val groups = t.steps.map { s -> s.notes.filter { it.hand == h } }.filter { it.isNotEmpty() }
                for (g in groups) {
                    val f = g.map { r.getValue(it.index) }
                    assertEquals("${p.title} 和弦 $f", if (h == Hand.RIGHT) f.sorted() else f.sortedDescending(), f)
                    assertEquals(f.size, f.distinct().size)
                }
                // 标注过的音是有意换位，长音之后换乐句也可以同指，都不算
                val bad = groups.zipWithNext().count { (a, b) -> a.size == 1 && b.size == 1 && b[0].finger == null && a[0].midi != b[0].midi && b[0].startMs - a[0].startMs < 500 && b[0].startMs - a[0].endMs < 50 && r[a[0].index] == r[b[0].index] }
                assertTrue("${p.title} $h 有 $bad 处同指连弹", bad == 0)
            }
        }
    }

    @Test fun suggestionsReachTheScore() {
        val s = Melody.score("t", "C4@1/8 D4 E4 F4 G4 A4 B4 C5 | D5/1")
        val t = Timeline.of(s)
        val r = Fingering.recommend(t)
        val byId = r.entries.associate { t.notes[it.key].ids[0] to it.value }
        assertEquals("123123412", fingers(t, Hand.RIGHT))
        // 起手的 C、拇指穿过来的 F 和高音 C 需要标出，中间顺着弹的不用
        assertEquals(setOf(0, 3, 7), Fingering.keyPoints(t, r))
        val own = s.engravingXml(byId)
        assertEquals(9, Regex("<fingering>").findAll(own).count())
        // 从 MusicXML 导入的曲谱走另一条路，结果应当相同
        val again = MusicXmlParser().parse(s.engravingXml.toByteArray()).engravingXml(byId)
        assertEquals(9, Regex("<fingering>").findAll(again).count())
        assertEquals(s.noteCount, MusicXmlParser().parse(again.toByteArray()).noteCount)
        System.getProperty("xmlOut")?.let { File(it, "fingers.musicxml").writeText(own) }
    }

    @Test fun report() {
        for (p in Songs.all.filter { it.id.startsWith("scale") || it.id == "hanon1" }) {
            val t = Timeline.of(p.build())
            for (h in Hand.entries) println("%-18s %-5s 标准 %s\n%24s 推荐 %s".format(p.title, h, marked(t, h).take(64), "", fingers(t, h).take(64)))
        }
        var same = 0; var total = 0
        val files = System.getProperty("scoreDir")?.let { File(it).listFiles()!!.filter { f -> f.extension == "mscz" }.sorted() }.orEmpty()
        for ((name, t) in Songs.all.filter { !it.id.startsWith("scale") }.map { it.title to Timeline.of(it.build()) } +
            files.map { it.name to Timeline.of(ScoreImporter.import(it.readBytes(), it.name)) }) {
            val m = t.notes.filter { it.finger != null }
            val t0 = System.nanoTime()
            val r = Fingering.recommend(t, false)
            val ms = (System.nanoTime() - t0) / 1_000_000
            if (m.isEmpty()) continue
            val ok = m.count { r[it.index]?.toString() == it.finger }
            same += ok; total += m.size
            println("%-30s 标注 %3d 一致 %3d%%  %d 音 %d ms".format(name.take(30), m.size, ok * 100 / m.size, t.notes.size, ms))
        }
        println("合计 $same / $total")
    }
}
