package app.pianomaster.score

import app.pianomaster.score.content.BuiltinCourse
import app.pianomaster.score.content.CourseInfo
import app.pianomaster.score.content.CourseMaker
import app.pianomaster.score.content.CourseScore
import app.pianomaster.score.content.CourseUnit
import app.pianomaster.score.content.CoursePack
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.content.PlayStep
import app.pianomaster.score.content.Songs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoursePackTest {
    @Test fun readsGoodAndRejectsBad() {
        for ((name, bytes) in CourseSamples.all) {
            val error = try { CoursePack.read(bytes).verify(); null } catch (e: ScoreFormatException) { e.message }
            if (name == "完整") assertNull(error) else assertTrue("$name 应该被拒绝", error != null)
        }
        assertTrue(CoursePack.matches(CourseSamples.all[0].second))
        assertFalse(CoursePack.matches("PK".toByteArray()))
        assertFalse(CoursePack.matches(ScorePackage.write(Songs.find("buns")!!.build(), PackageManifest(title = "a"))))
    }

    /** 从曲库做一个、写出、读回、再改：内容和编号都要保住，不用的曲谱去掉。 */
    @Test fun makeWriteReadEdit() {
        val songs = listOf("twinkle", "buns")
        val info = CourseInfo(id = CourseSamples.ID, title = "我的课包", units = listOf(CourseUnit(lessons = songs.map { id -> Songs.find(id)!!.let { CourseMaker.lesson(id, it.title, "", "讲 $id", it.build()) } })),
            scores = songs.associateWith { CourseScore("scores/$it.mxl", Songs.find(it)!!.title) })
        val files = songs.associate { "scores/$it.mxl" to ScorePackage.write(Songs.find(it)!!.build(), PackageManifest(title = "x")) }
        val p = CoursePack.read(CoursePack(info, files).write()).also { it.verify() }
        assertEquals(info, p.info)
        assertEquals(listOf(6, 4), p.lessons.map { it.steps.size })
        assertEquals("${CourseSamples.ID}:twinkle", p.lessons[0].piece)
        val (a, z) = p.lessons.map { it.id }
        assertEquals(listOf(a, z, a, null), listOf(p.upNext(emptySet(), emptyMap()), p.upNext(setOf(a), mapOf(a to 5L)), p.upNext(setOf(z), mapOf(z to 9L, a to 5L)), p.upNext(setOf(a, z), mapOf(a to 5L))).map { it?.id })
        assertEquals("小星星", (p.lessons[0].steps[1] as PlayStep).score().title)
        val only = p.info.copy(units = listOf(CourseUnit(lessons = p.info.units[0].lessons.drop(1))))
        val q = CoursePack.read(p.edited(only).write())
        assertEquals(setOf("buns"), q.info.scores.keys)
        assertEquals(listOf("1", "2"), CourseMaker.freeKeys(q.info).let { listOf(it.next(), it.next()) })
        // 不认识的步骤和字段编辑后还在
        val full = CoursePack.read(CourseSamples.all[0].second)
        val steps = CoursePack.read(full.edited(full.info).write()).info.units[0].lessons[0].steps
        assertTrue("url" in steps[1] && "note" in steps[0])
    }

    @Test fun builtinCourseIsAValidPack() {
        val p = CoursePack.read(BuiltinCourse.pack("测试").write()).also { it.verify() }
        assertEquals(Lessons.all.size, p.lessons.size)
        for ((a, b) in Lessons.all.zip(p.lessons)) {
            assertEquals(a.title, b.title)
            assertEquals(a.steps.map { it.title }, b.steps.map { it.title })
            for ((x, y) in a.steps.zip(b.steps)) if (x is PlayStep) assertEquals(x.score().noteCount, (y as PlayStep).score().noteCount)
        }
    }

    @Test fun photosAreLeftOut() {
        val m = PackageManifest(title = "谱", source = PackageSource("photo", "IMG_1.jpg"), pages = listOf(PackagePage("pianomaster/pages/1.jpg")), positions = mapOf("n0" to listOf(0.0, 0.1, 0.2)))
        val b = ScorePackage.withoutPhotos(ScorePackage.write(Songs.find("buns")!!.build(), m, files = mapOf("pianomaster/pages/1.jpg" to ByteArray(9))))
        assertTrue(ScorePackage.extras(b).isEmpty())
        val n = ScorePackage.manifest(b)!!
        assertEquals("谱" to "", n.title to n.source.name)
        assertTrue(n.pages.isEmpty() && n.positions.isEmpty())
        assertEquals("谱", ScoreImporter.import(b, "x.mxl").title)
    }

    @Test fun planMixesCourses() {
        val c = listOf(CourseNext("p:1", "第 1 条", "车尔尼 599"))
        fun lessons(minutes: Int, day: Long, done: Set<String> = emptySet()) =
            DailyPlan.build(Level.ZERO, minutes, day, done, emptyList(), emptyList(), c).filter { it.kind == PlanItem.Kind.LESSON }.map { it.target }
        assertEquals(listOf("start-1", "p:1"), lessons(20, 100))
        assertEquals(listOf("start-1"), lessons(15, 100))
        assertEquals(listOf("p:1"), lessons(15, 101))
        assertEquals(listOf("p:1"), lessons(15, 100, Lessons.all.map { it.id }.toSet()))
        // 删掉的课包不再安排复习
        val learned = listOf(Learned("gone:1", 99, 0))
        assertTrue(DailyPlan.build(Level.ZERO, 30, 100, emptySet(), learned, emptyList()).none { it.kind == PlanItem.Kind.REVIEW })
    }
}
