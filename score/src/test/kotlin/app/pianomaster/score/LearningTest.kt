package app.pianomaster.score

import app.pianomaster.score.content.InfoStep
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.content.PlayStep
import app.pianomaster.score.content.PlayView
import app.pianomaster.score.content.ReadNotesStep
import app.pianomaster.score.content.Songs
import app.pianomaster.score.content.TryKeysStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class LearningTest {
    private fun path(id: String) = Songs.find(id)!!.build().let { it to LearningPath.of(it, Timeline.of(it)) }

    // ---- 分段学习 ----

    @Test fun sectionsCoverEveryMeasureOnce() {
        for (p in Songs.all) {
            val s = p.build()
            val l = LearningPath.of(s, Timeline.of(s))
            assertEquals(p.title, (0 until s.measures.size).toList(), l.sections.flatMap { it.measures })
            assertTrue(p.title, l.sections.all { it.measures.count() in 1..5 })
            assertEquals(p.title, l.stages.size, l.stages.map { it.id }.toSet().size)
        }
    }

    @Test fun skippedListeningIsNotRequiredAgain() {
        val l = path("buns").second
        val (listen, play) = l.sections[0].stages
        assertEquals(listen, l.next(emptySet()))
        assertEquals(l.sections[0].stages[2], l.next(setOf(play.id)))
        assertEquals(null, l.next(l.stages.filter { it.kind != Stage.Kind.LISTEN }.map { it.id }.toSet()))
    }

    @Test fun twinkleSkipsRepeatedPhrase() {
        val (_, l) = path("twinkle")
        assertEquals(listOf(0..3, 4..7, 8..11), l.sections.map { it.measures })
        assertEquals(0, l.sections[2].sameAs)
        assertTrue(l.stages.none { it.id.startsWith("s2-") })
        assertEquals(listOf("听一遍", "右手", "左手", "双手慢合", "跟拍 60%"), l.sections[0].stages.map { it.title })
    }

    @Test fun oneHandedSongsHaveNoHandStages() = assertEquals(listOf("听一遍", "弹对音", "跟拍 60%"), path("mary").second.sections[0].stages.map { it.title })

    /** 每个台阶都真的弹得完，全对时能过关，并且只弹自己的范围。 */
    @Test fun everyStageCanBePassed() {
        for (id in listOf("buns", "twinkle", "row", "czerny599-36", "minuet")) {
            val (s, l) = path(id)
            val t = Timeline.of(s)
            for (st in l.stages) {
                val a = t.measures.indexOfFirst { it.written.index == st.measures.first }
                val b = (a until t.measures.size).first { t.measures[it].written.index == st.measures.last }
                val p = PracticeSession(t, PracticeConfig(st.mode, st.hands, st.speed, loop = a..b, once = true))
                var guard = 0
                while (!p.finished && guard++ < 200_000) {
                    if (st.mode == PracticeMode.WAIT) p.expected().toList().forEach { p.press(it.midi) }
                    if (st.mode == PracticeMode.TEMPO) p.expected().filter { it.startMs <= p.position }.forEach { p.press(it.midi) }
                    p.advance(5.0)
                }
                assertTrue("$id ${st.id} 弹不到结尾", p.finished)
                if (st.mode != PracticeMode.LISTEN) assertTrue("$id ${st.id} ${p.result().percent}", p.result().percent >= st.passPercent)
                assertTrue(p.result().measures.all { it.written in st.measures })
            }
        }
    }

    @Test fun realScoresSplitSensibly() {
        val dir = System.getProperty("scoreDir")?.let(::File); assumeTrue(dir != null)
        for (f in dir!!.listFiles()!!.filter { it.extension == "mscz" }) {
            val s = ScoreImporter.import(f.readBytes(), f.name)
            val l = LearningPath.of(s, Timeline.of(s))
            assertEquals(f.name, (0 until s.measures.size).toList(), l.sections.flatMap { it.measures })
        }
    }

    // ---- 下一步建议 ----

    private fun result(speed: Double, vararg hits: Pair<Int, Int>, early: Int = 0, late: Int = 0): RunResult {
        val m = hits.mapIndexed { i, (h, e) -> MeasureResult(i, i + 1, e, h, 0) }
        return RunResult(m.sumOf { it.expected }, m.sumOf { it.hit }, m.sumOf { it.hit }, 0, early, late, m, speed)
    }

    @Test fun adviceMatchesTheProblem() {
        fun after(r: RunResult, mode: PracticeMode = PracticeMode.TEMPO) = NextStep.after(r, mode) { it + 1 }
        assertTrue(after(result(1.0, 1 to 4, 2 to 4)) is NextStep.SlowDown)
        assertEquals(0.4, (after(result(0.6, 1 to 4, 2 to 4)) as NextStep.SlowDown).speed, 1e-9)
        assertTrue(after(result(0.4, 1 to 4, 2 to 4)) is NextStep.BackToWait)
        assertTrue(after(result(0.6, 0 to 4, 0 to 4)) is NextStep.NothingHeard)
        (after(result(1.0, 4 to 4, 4 to 4, 1 to 4, 4 to 4)) as NextStep.FixMeasures).let { assertEquals(1..3, it.written); assertTrue("第 2–4 小节" in it.advice) }
        assertEquals(0.8, (after(result(0.7, 4 to 4, 4 to 4)) as NextStep.SpeedUp).speed, 1e-9)
        assertEquals(1.0, (after(result(0.95, 4 to 4)) as NextStep.SpeedUp).speed, 1e-9)
        assertTrue(after(result(1.0, 4 to 4, 4 to 4)) is NextStep.Done)
        assertTrue("偏晚" in after(result(1.0, 8 to 8, late = 5)).advice)
        assertTrue(after(result(1.0, 4 to 4), PracticeMode.WAIT) is NextStep.TryTempo)
    }

    // ---- 每日计划 ----

    private fun kinds(l: List<PlanItem>) = l.map { it.kind }

    @Test fun firstDayIsJustTheFirstLesson() {
        val p = DailyPlan.build(Level.ZERO, 10, 100, emptySet(), emptyList(), emptyList())
        assertEquals(listOf(PlanItem.Kind.LESSON), kinds(p)); assertEquals("start-1", p[0].target)
        // 时间够就排两课，不会刚做完就没事可干
        assertEquals(listOf("start-1", "keys-1"), DailyPlan.build(Level.ZERO, 15, 100, emptySet(), emptyList(), emptyList()).map { it.target })
    }

    @Test fun levelDecidesWhereToStart() {
        assertEquals("staff-1", DailyPlan.build(Level.SOME, 5, 100, emptySet(), emptyList(), emptyList()).single { it.kind == PlanItem.Kind.LESSON }.target)
        assertEquals("both-1", DailyPlan.build(Level.READER, 5, 100, emptySet(), emptyList(), emptyList()).single { it.kind == PlanItem.Kind.LESSON }.target)
        // 从中间开始的人学完后面的课，再回头补前面的
        val later = Lessons.all.map { it.id }.let { it.drop(it.indexOf("staff-1")) }.toSet()
        assertEquals("start-1", DailyPlan.build(Level.SOME, 5, 100, later, emptyList(), emptyList()).single { it.kind == PlanItem.Kind.LESSON }.target)
    }

    @Test fun planFitsTheTimeAndIncludesReview() {
        val done = setOf("start-1", "keys-1", "keys-2", "keys-3", "right-1", "right-2", "right-3", "staff-1")
        val learned = listOf(Learned("right-3", 90, 0), Learned("staff-1", 99, 0), Learned("keys-1", 99, 1))
        val pieces = listOf(Triple("mary", "玛丽有只小羊羔", "跟拍 60%"))
        val p20 = DailyPlan.build(Level.ZERO, 20, 100, done, learned, pieces)
        assertEquals(listOf(PlanItem.Kind.WARMUP, PlanItem.Kind.REVIEW, PlanItem.Kind.REVIEW, PlanItem.Kind.LESSON, PlanItem.Kind.PIECE, PlanItem.Kind.READING), kinds(p20))
        for (m in listOf(5, 10, 15, 20, 30, 60)) DailyPlan.build(Level.ZERO, m, 100, done, learned, pieces).let { p ->
            assertTrue("$m 分钟安排了 ${p.sumOf { it.minutes }}", p.sumOf { it.minutes } <= maxOf(m + 3, 12))
            assertTrue(PlanItem.Kind.LESSON in kinds(p)); assertEquals(p.size, p.map { it.key }.toSet().size)
        }
    }

    @Test fun reviewsAreSpacedOut() {
        assertFalse(DailyPlan.due(Learned("x", 10, 0), 10)); assertTrue(DailyPlan.due(Learned("x", 10, 0), 11))
        assertFalse(DailyPlan.due(Learned("x", 11, 1), 13)); assertTrue(DailyPlan.due(Learned("x", 11, 1), 14))
        assertFalse(DailyPlan.due(Learned("x", 0, 5), 1000))
    }

    // ---- 延迟校准 ----

    @Test fun latencyIsMeasuredOnlyWhenSteady() {
        assertEquals(40, latencyFrom(listOf(38.0, 45.0, 41.0, 36.0, 44.0, 39.0, 42.0, 300.0)))
        assertEquals(0, latencyFrom(listOf(-30.0, -25.0, -28.0, -31.0, -27.0, -29.0)))
        assertNull(latencyFrom(listOf(-150.0, 180.0, 20.0, -90.0, 130.0, 60.0)))
        assertNull(latencyFrom(listOf(20.0, 22.0)))
    }

    // ---- 课程编排 ----

    /** 教五线谱之前，不能要求看五线谱弹；第一课必须能弹出旋律。 */
    @Test fun staffIsNotUsedBeforeItIsTaught() {
        val taught = Lessons.all.indexOfFirst { l -> l.steps.any { it is ReadNotesStep } }
        Lessons.all.take(taught).forEach { l -> l.steps.filterIsInstance<PlayStep>().forEach { assertEquals("${l.title}/${it.title}", PlayView.FALL, it.view) } }
        assertTrue(Lessons.all.first().steps.first() is TryKeysStep)
        assertTrue(Lessons.all.first().steps.any { it is PlayStep })
        assertTrue(Lessons.all.first().steps.any { it is InfoStep && it.checks.isNotEmpty() })
        for (l in Level.entries) assertTrue(Lessons.find(l.firstLesson) != null)
    }

    @Test fun naming() {
        assertEquals("哆 来 咪 发 唆 拉 西", listOf(60, 62, 64, 65, 67, 69, 71).joinToString(" ") { Naming.SOLFEGE.of(it) })
        assertEquals("F♯", Naming.LETTER.of(66))
    }
}
