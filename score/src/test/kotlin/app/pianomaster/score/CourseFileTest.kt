package app.pianomaster.score

import app.pianomaster.score.content.CoursePack
import app.pianomaster.score.content.PlayStep
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** 检查一个现成的课包文件，运行时加 -PcourseFile=<路径>；没有指定时跳过。 */
class CourseFileTest {
    @Test fun everyLessonIsPlayable() {
        val file = System.getProperty("courseFile")?.let(::File)
        assumeTrue("未指定课包", file != null && file.isFile)
        val pack = CoursePack.read(file!!.readBytes()).also { it.verify() }
        val problems = ArrayList<String>(); val played = StringBuilder()
        for (l in pack.lessons) {
            val s = l.steps.filterIsInstance<PlayStep>().first().score(); val t = Timeline.of(s)
            for (m in s.measures) for ((k, ev) in m.events.filter { it.grace == null }.groupBy { it.staff to it.voice }) {
                val sorted = ev.sortedBy { it.tick }
                if (sorted.last().let { it.tick + it.dur } > m.length) problems.add("${l.title} 第 ${m.number} 小节超出小节 $k")
                if (sorted.zipWithNext().any { (a, b) -> a.tick + a.dur > b.tick }) problems.add("${l.title} 第 ${m.number} 小节声部内重叠 $k")
            }
            val numbers = Regex("<measure [^>]*number=\"X?(\\d+)\"").findAll(s.engravingXml).map { it.groupValues[1].toInt() }.toList()
            if (numbers != s.measures.map { it.number }) problems.add("${l.title} 小节号不同 $numbers ${s.measures.map { it.number }}")
            // 两端各写一份演奏内容，直接比较文件就知道是否一致
            for (n in t.notes) played.append("${l.id.substringAfter(':')} ${n.tick} ${n.midi} ${n.hand} ${Math.round(n.startMs)} ${Math.round(n.endMs)} ${n.velocity} ${n.shownFinger ?: "-"} ${n.measure}${n.strokes.joinToString("") { " ${it.midi}@${Math.round(it.startMs)}-${Math.round(it.endMs)}/${it.finger ?: "-"}" }}\n")
            val fingers = s.measures.sumOf { m -> m.events.sumOf { e -> e.notes.count { it.finger != null } } }
            println("%-26s 小节 %3d→%3d 音 %4d 指法 %3d 步 %4d %4.0f 秒 难度 %2d".format(l.title, s.measures.size, t.measures.size, s.noteCount, fingers, t.steps.size, t.durationMs / 1000, Difficulty.of(s, t)))
        }
        File(file.parentFile, "played-android.txt").writeText(played.toString())
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
