package app.pianomaster.score

import app.pianomaster.score.content.Lesson
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.content.Songs
import kotlinx.serialization.Serializable

enum class Level(val label: String, val note: String, val firstLesson: String) {
    ZERO("完全没学过", "从坐姿和找琴键开始", "start-1"),
    SOME("会一点", "认得琴键，想学看五线谱", "staff-1"),
    READER("能看谱慢慢弹", "想练双手配合和和弦", "both-1"),
}

@Serializable
data class PlanItem(val kind: Kind, val target: String, val title: String, val reason: String, val minutes: Int) {
    enum class Kind { WARMUP, REVIEW, LESSON, PIECE, READING }
    val key get() = "$kind:$target"
}

/** @param day 学会或上次复习的日期（从某天起的天数） @param round 已复习几轮 */
class Learned(val lesson: String, val day: Long, val round: Int)

/** 正在学的课包里的下一课。 */
class CourseNext(val lesson: String, val title: String, val course: String)

/** 安排每天练什么：热身、到期的复习、新课、正在学的曲子、识谱，按可用时间取舍。 */
object DailyPlan {
    /** 间隔复习：学会后第 1、3、7、16、35 天各复习一次。 */
    val INTERVALS = longArrayOf(1, 3, 7, 16, 35)

    fun due(l: Learned, today: Long): Boolean = l.round < INTERVALS.size && today - l.day >= INTERVALS[l.round]

    /** 下一课：从起点往后找；后面的都学完了，再回头补前面的。 */
    fun nextLessons(level: Level, done: Set<String>): List<Lesson> {
        val start = Lessons.all.indexOfFirst { it.id == level.firstLesson }.coerceAtLeast(0)
        return (Lessons.all.drop(start) + Lessons.all.take(start)).filter { it.id !in done }
    }

    /**
     * @param pieces 正在学的曲子，最近练的在前：id、曲名、下一步
     * @param courses 正在学的课包，最近学的在前
     * @param titleOf 课名，用来找要复习的课；找不到的（课包已删除）不安排
     */
    fun build(
        level: Level, minutes: Int, today: Long, lessonsDone: Set<String>, learned: List<Learned>, pieces: List<Triple<String, String, String>>,
        courses: List<CourseNext> = emptyList(), titleOf: (String) -> String? = { Lessons.find(it)?.title },
    ): List<PlanItem> {
        val out = ArrayList<PlanItem>()
        val lessons = nextLessons(level, lessonsDone)
        val next = lessons.firstOrNull()
        val knowsFingers = level != Level.ZERO || "right-1" in lessonsDone
        val knowsStaff = level != Level.ZERO || "staff-1" in lessonsDone
        // 刚入门、还没有东西可热身和复习时，直接上课
        if (knowsFingers && minutes >= 10) {
            val list = if ("chord-3" in lessonsDone || level == Level.READER) listOf("scale-C", "hanon1", "scale-G", "scale-F") else listOf("five")
            val id = list[Math.floorMod(today, list.size.toLong()).toInt()]
            Songs.find(id)?.let { out.add(PlanItem(PlanItem.Kind.WARMUP, id, it.title, "热身，让手指先活动开", 3)) }
        }
        learned.filter { due(it, today) && titleOf(it.lesson) != null }.sortedBy { it.day + INTERVALS[it.round] }.take(if (minutes >= 20) 2 else 1).forEach { l ->
            titleOf(l.lesson)?.let { out.add(PlanItem(PlanItem.Kind.REVIEW, l.lesson, "复习：$it", if (today - l.day <= 1) "昨天学的，趁热巩固" else "${today - l.day} 天没练了，防止忘记", 3)) }
        }
        // 入门课程和课包都在学：时间够就各一课，不够就隔天轮换
        val course = courses.firstOrNull()
        val both = next != null && course != null && minutes >= 20
        if (next != null && (course == null || both || Math.floorMod(today, 2L) == 0L)) out.add(PlanItem(PlanItem.Kind.LESSON, next.id, next.title, next.goal, 6))
        if (course != null && (next == null || both || Math.floorMod(today, 2L) == 1L)) out.add(PlanItem(PlanItem.Kind.LESSON, course.lesson, course.title, course.course, 8))
        pieces.take(if (minutes >= 30) 2 else 1).forEach { (id, title, step) -> out.add(PlanItem(PlanItem.Kind.PIECE, id, title, "接着学：$step", 6)) }
        if (knowsStaff && minutes >= 15) out.add(PlanItem(PlanItem.Kind.READING, "quick", "识谱 20 题", "看谱越快，学新曲子越轻松", 2))
        // 时间不够时按重要性去掉：识谱、热身、第二个复习
        val drop = ArrayDeque(listOf(PlanItem.Kind.READING, PlanItem.Kind.WARMUP, PlanItem.Kind.REVIEW))
        while (out.sumOf { it.minutes } > minutes + 3 && drop.isNotEmpty() && out.size > 1) {
            val i = out.indexOfLast { it.kind == drop.first() }
            if (i >= 0) out.removeAt(i) else drop.removeFirst()
        }
        // 时间还有富余（多半是刚入门，没什么可复习的）就多上一课
        if (course == null) lessons.getOrNull(1)?.let { l ->
            if (out.sumOf { it.minutes } + 6 <= minutes) out.add(out.indexOfFirst { it.kind == PlanItem.Kind.LESSON } + 1, PlanItem(PlanItem.Kind.LESSON, l.id, l.title, l.goal, 6))
        }
        return out
    }
}

/** 用平板测出来的一组提前 / 延后量，求固定延迟。去掉明显打错的，取中位数。 */
fun latencyFrom(deltas: List<Double>): Int? {
    if (deltas.size < 6) return null
    val s = deltas.sorted()
    val mid = s[s.size / 2]
    val near = s.filter { kotlin.math.abs(it - mid) <= 80 }
    // 忽快忽慢说明没跟上节拍，结果不可信
    if (near.size < deltas.size * 0.7) return null
    return near.average().coerceIn(0.0, 180.0).let { Math.round(it / 5).toInt() * 5 }
}

enum class Naming(val label: String) {
    LETTER("C D E"), SOLFEGE("哆 来 咪");

    /** 白键名；黑键带升降号。 */
    fun of(midi: Int): String {
        val s = spell(midi, guessTpc(midi, 0))
        return of(s.step) + when { s.alter > 0 -> "♯"; s.alter < 0 -> "♭"; else -> "" }
    }

    fun of(step: Char): String = if (this == LETTER) step.toString() else t(when (step) {
        'C' -> "哆"; 'D' -> "来"; 'E' -> "咪"; 'F' -> "发"; 'G' -> "唆"; 'A' -> "拉"; else -> "西"
    })
}
