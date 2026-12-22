package app.pianomaster.score

import app.pianomaster.score.content.Songs
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.stream.IntStream

/** 权重搜索，只在指定 -Ptune=<秒> 时运行。 */
class FingeringTune {
    private class Case(val name: String, val t: Timeline, val weight: Double) { val marks = t.notes.filter { it.finger != null } }

    private val songs = Songs.all.filter { !it.id.startsWith("scale") }.map { Timeline.of(it.build()) }

    /** 快速连奏里，同一手指连弹两个不同音的次数。 */
    private fun sameFinger(t: Timeline, w: Fingering.Weights): Int {
        val r = Fingering.recommend(t, true, w)
        return Hand.entries.sumOf { h ->
            t.steps.map { s -> s.notes.filter { it.hand == h } }.filter { it.isNotEmpty() }.zipWithNext().count { (a, b) ->
                a.size == 1 && b.size == 1 && b[0].finger == null && a[0].midi != b[0].midi && b[0].startMs - a[0].startMs < 500 && b[0].startMs - a[0].endMs < 50 && r[a[0].index] == r[b[0].index]
            }
        }
    }

    private fun score(cases: List<Case>, w: Fingering.Weights): Double {
        var sum = 0.0; var total = 0.0
        for (c in cases) { val r = Fingering.recommend(c.t, false, w); sum += c.weight * c.marks.count { r[it.index].toString() == it.finger } / c.marks.size; total += c.weight }
        return sum / total - 0.006 * songs.sumOf { sameFinger(it, w) }
    }

    /** 比较几组手工取整的权重，运行条件：-Pvariants=1 */
    @Test fun variants() {
        assumeTrue(System.getProperty("variants") != null)
        val scales = Songs.all.filter { it.id.startsWith("scale") || it.id == "hanon1" }.map { Case(it.title, Timeline.of(it.build()), 1.0) }
        val real = File(System.getProperty("scoreDir")).listFiles()!!.filter { it.extension == "mscz" }.sorted()
            .map { Case(it.name, Timeline.of(ScoreImporter.import(it.readBytes(), it.name)), 1.0) }.filter { it.marks.size >= 14 }
        val extra = Timeline.of(Melody.score("t", "C4@1/8 D4 E4 F4 G4 A4 B4 C5 | D5/1"))
        fun show(name: String, vararg change: Pair<Int, Double>) {
            val w = Fingering.Weights(Fingering.DEFAULT.v.copyOf().also { v -> change.forEach { (i, x) -> v[i] = x } })
            val hits = real.map { c -> val r = Fingering.recommend(c.t, false, w); c.marks.count { r[it.index].toString() == it.finger } }
            println("%-22s 音阶 %.3f 真实 %d/%d 同指 %d 例 %s  %s".format(name, scales.map { c -> val r = Fingering.recommend(c.t, false, w); c.marks.count { r[it.index].toString() == it.finger }.toDouble() / c.marks.size }.average(),
                hits.sum(), real.sumOf { it.marks.size }, songs.sumOf { sameFinger(it, w) }, Fingering.recommend(extra, false, w).toSortedMap().values.joinToString(""), hits.zip(real).joinToString(" ") { (h, c) -> "${h * 100 / c.marks.size}" }))
        }
        show("现值")
        for (x in listOf(0.0, 1.0, 2.0, 4.0)) show("五度双音 $x", 28 to x)
    }

    @Test fun tune() {
        val seconds = System.getProperty("tune")?.toLongOrNull(); assumeTrue(seconds != null)
        val scales = Songs.all.filter { it.id.startsWith("scale") || it.id == "hanon1" }.map { Case(it.title, Timeline.of(it.build()), 1.0) }
        val real = File(System.getProperty("scoreDir")).listFiles()!!.filter { it.extension == "mscz" }.sorted()
            .map { Case(it.name, Timeline.of(ScoreImporter.import(it.readBytes(), it.name)), 1.0) }.filter { it.marks.size >= 14 }
            // 一致率低于一成的，标的多半是音级而不是手指
            .filter { c -> val r = Fingering.recommend(c.t, false); c.marks.count { r[it.index].toString() == it.finger } * 10 > c.marks.size }
        val train = scales + real.filterIndexed { i, _ -> i % 2 == 0 }
        val hold = real.filterIndexed { i, _ -> i % 2 == 1 }
        println("训练 ${real.filterIndexed { i, _ -> i % 2 == 0 }.map { it.name.take(8) }} 检验 ${hold.map { it.name.take(8) }}")
        val end = System.nanoTime() + seconds!! * 1_000_000_000
        val results = IntStream.range(0, 5).parallel().mapToObj { seed ->
            val rnd = Random(seed.toLong()); var best = Fingering.DEFAULT.v.copyOf(); var bs = score(train, Fingering.Weights(best))
            while (System.nanoTime() < end) {
                val v = best.copyOf()
                repeat(1 + rnd.nextInt(3)) { val k = rnd.nextInt(v.size); v[k] = (v[k] * Math.exp(rnd.nextGaussian() * 0.45)).coerceIn(0.02, if (k == 22 || k == 24) 2000.0 else 40.0) }
                val s = score(train, Fingering.Weights(v)); if (s >= bs) { bs = s; best = v }
            }
            Triple(bs, best, seed)
        }.toList().sortedByDescending { it.first }
        println("初始 训练 %.3f 检验 %.3f".format(score(train, Fingering.DEFAULT), score(hold, Fingering.DEFAULT)))
        for ((s, v, seed) in results) println("种子 $seed 训练 %.3f 音阶 %.3f 检验 %.3f 同指 %d [%s]".format(s, score(scales, Fingering.Weights(v)), score(hold, Fingering.Weights(v)), songs.sumOf { sameFinger(it, Fingering.Weights(v)) }, v.joinToString(", ") { "%.2f".format(it) }))
    }
}
