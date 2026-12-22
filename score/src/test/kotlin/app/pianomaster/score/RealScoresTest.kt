package app.pianomaster.score

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** 用本机真实曲谱检查导入，运行时加 -PscoreDir=<目录>；没有指定目录时跳过。 */
class RealScoresTest {
    @Test
    fun importsEveryScore() {
        val dir = System.getProperty("scoreDir")?.let(::File)
        assumeTrue("未指定曲谱目录", dir != null && dir.isDirectory)
        val problems = ArrayList<String>()
        for (f in dir!!.listFiles()!!.filter { it.extension in setOf("mscz", "mscx", "mxl", "musicxml", "mid") }.sorted()) {
            try {
                val s = ScoreImporter.import(f.readBytes(), f.name)
                val t = Timeline.of(s)
                var overflow = 0
                var overlap = 0
                for (m in s.measures) for ((_, ev) in m.events.filter { it.grace == null }.groupBy { it.staff to it.voice }) {
                    val sorted = ev.sortedBy { it.tick }
                    if (sorted.last().let { it.tick + it.dur } > m.length) overflow++
                    if (sorted.zipWithNext().any { (a, b) -> a.tick + a.dur > b.tick }) overlap++
                }
                System.getProperty("xmlOut")?.let { File(it).mkdirs(); File(it, f.nameWithoutExtension + ".musicxml").writeText(s.engravingXml) }
                val back = MusicXmlParser().parse(s.engravingXml.toByteArray())
                val roundTrip = back.noteCount == s.noteCount
                val sameTimeline = Timeline.of(back).let { b ->
                    b.steps.size == t.steps.size && b.steps.zip(t.steps).all { (x, y) -> x.tick == y.tick && x.notes.map { it.midi } == y.notes.map { it.midi } }
                }
                println("%-34s 小节 %3d→%3d 音 %4d 步 %4d %5.0fs 难度 %2d 连线 %3d %s".format(
                    f.name.take(34), s.measures.size, t.measures.size, s.noteCount, t.steps.size, t.durationMs / 1000,
                    Difficulty.of(s, t), s.slurs.size, s.partNames.takeIf { it.size > 1 }?.let { "$it → ${s.partIndex}" } ?: ""))
                if (overflow > 0) problems.add("${f.name}: $overflow 处超出小节")
                if (overlap > 0) problems.add("${f.name}: $overlap 处声部内重叠")
                if (!roundTrip) problems.add("${f.name}: 写出再读入后音符数不同 ${s.noteCount} / ${back.noteCount}")
                if (!sameTimeline) problems.add("${f.name}: 写出再读入后演奏内容不同")
            } catch (e: Exception) {
                problems.add("${f.name}: $e ${e.stackTrace.firstOrNull()}")
            }
        }
        problems.forEach { println("问题 $it") }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
