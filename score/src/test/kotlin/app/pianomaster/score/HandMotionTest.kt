package app.pianomaster.score

import app.pianomaster.score.content.Songs
import app.pianomaster.score.hand.HandNote
import app.pianomaster.score.hand.HandPerformer
import app.pianomaster.score.hand.HandPose
import app.pianomaster.score.hand.HandShape
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** 手势动作与 Mac 端一致：同样的音，同一时刻，每个关节都在同样的位置。 */
class HandMotionTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "docs/hand-vectors.json").isFile }
    private val shape = HandShape(File(root, "app/src/main/assets/hand/shape.json").readText())
    private fun JsonArray.numbers() = map { it.jsonPrimitive.double }

    private fun pose(h: HandPose) = buildList {
        for (v in listOf(h.origin, h.elbow) + h.joints.flatMap { it.toList() }) { add(v.x); add(v.y); add(v.z) }
        for (b in h.bones) { val s = if (b.q.w < 0) -1 else 1; add(b.q.x * s); add(b.q.y * s); add(b.q.z * s); add(b.q.w * s) }
    }

    @Test fun matchesMac() {
        var worst = 0.0; var spent = 0L; var count = 0
        for (row in Json.parseToJsonElement(File(root, "docs/hand-vectors.json").readText()).jsonArray) {
            val song = row.jsonObject.getValue("song").jsonPrimitive.content
            val expected = row.jsonObject.getValue("notes").jsonArray.map { it.jsonArray }.map { HandNote(it[0].jsonPrimitive.double.toInt(), it[1].jsonPrimitive.double, it[2].jsonPrimitive.double, it[3].jsonPrimitive.double, it[4].jsonPrimitive.double == 1.0, it[5].jsonPrimitive.double.toInt()) }
            val notes = shape.notes(Timeline.of(Songs.find(song)!!.build()))
            assertEquals("$song 音数", expected.size, notes.size)
            for ((a, b) in expected.zip(notes)) assertTrue("$song $a / $b", a.pitch == b.pitch && a.finger == b.finger && a.right == b.right && abs(a.time - b.time) < 2e-6 && abs(a.release - b.release) < 2e-6)
            val p = HandPerformer(notes, shape)
            for (f in row.jsonObject.getValue("frames").jsonArray) {
                val t = f.jsonArray[0].jsonPrimitive.double
                val start = System.nanoTime(); p.at(t); spent += System.nanoTime() - start; count++
                for ((k, h) in listOf(p.left, p.right).withIndex()) f.jsonArray[k + 1].jsonArray.numbers().zip(pose(h)).forEachIndexed { i, (a, b) ->
                    worst = maxOf(worst, abs(a - b)); assertTrue("$song 第 $t 秒，${if (k == 0) "左" else "右"}手第 $i 个数：应为 $a，实为 $b", abs(a - b) < 1e-3)
                }
                val keys = p.keys(t)
                for (x in f.jsonArray[3].jsonArray) assertEquals(x.jsonArray[1].jsonPrimitive.double, keys[x.jsonArray[0].jsonPrimitive.double.toInt()], 1e-5)
            }
        }
        println("手势核对：最大差 $worst，跳着算每个时刻 ${spent / count / 1000} 微秒")
    }
}
