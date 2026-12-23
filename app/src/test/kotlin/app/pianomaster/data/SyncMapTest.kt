package app.pianomaster.data

import app.pianomaster.score.Level
import app.pianomaster.score.PlanItem
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncMapTest {
    private val pad = Progress(
        pieces = mapOf("p" to PieceProgress(80, 0.75, 90_000, 5, mapOf(0 to 90, 1 to 40), 0.8, mapOf("s0" to 100), "第 1 段 · 左手")),
        lessons = mapOf("a" to 1, "b" to 0), days = mapOf("2026-12-23" to 120_000L), lessonStep = mapOf("c" to 2),
        learned = mapOf("a" to LearnedLesson(20000, 1)), plan = TodayPlan(20000, "ZERO/15", listOf(PlanItem(PlanItem.Kind.LESSON, "a", "课", "新课", 5)), setOf("LESSON:a"), 9),
        lessonAt = mapOf("a" to 7L), stepAt = mapOf("c" to 8L),
    )

    @Test
    fun roundTripKeepsEverything() = assertEquals(pad, pad.toSync("pad").toLocal("pad"))

    @Test
    fun timesFromBothDevicesAddUpAndDoNotGrowOnRepeatedSync() {
        val mac = Progress(days = mapOf("2026-12-23" to 60_000L), pieces = mapOf("p" to PieceProgress(practiceMs = 30_000)))
        var a = pad; var b = mac
        repeat(3) {
            val m = a.toSync("pad").merge(b.toSync("mac"))
            a = m.toLocal("pad"); b = m.toLocal("mac")
        }
        assertEquals(180_000L, a.days["2026-12-23"]); assertEquals(a.days, b.days)
        assertEquals(120_000L, a.pieces["p"]!!.practiceMs); assertEquals(mapOf("mac" to 30_000L), a.pieces["p"]!!.elsewhereMs)
        // 同步之后在平板上继续练，只有平板自己的部分增加
        val more = a.copy(days = a.days + ("2026-12-23" to a.days["2026-12-23"]!! + 5_000))
        assertEquals(mapOf("pad" to 125_000L, "mac" to 60_000L), more.toSync("pad").days["2026-12-23"])
    }

    @Test
    fun lessonUnmarkedOnOneDeviceStaysUnmarked() {
        val before = Progress(lessons = mapOf("a" to 0), lessonAt = mapOf("a" to 5L))
        val after = Progress(lessonAt = mapOf("a" to 6L))
        assertEquals(emptyMap<String, Int>(), before.toSync("pad").merge(after.toSync("mac")).toLocal("pad").lessons)
    }

    @Test
    fun sharedSettingsIgnoreUnknownValues() {
        val s = Settings(level = Level.ZERO, latencyMs = 40, volume = .3f)
        val t = s.withShared(mapOf("level" to "将来才有的级别", "dailyGoalMinutes" to "30", "别的" to "1"))
        assertEquals(s.copy(dailyGoalMinutes = 30), t)
        assertEquals(s, s.withShared(s.shared()))
    }
}
