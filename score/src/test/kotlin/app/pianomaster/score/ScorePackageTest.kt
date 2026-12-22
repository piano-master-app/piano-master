package app.pianomaster.score

import app.pianomaster.score.content.Songs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

class ScorePackageTest {
    private fun played(s: Score) = Timeline.of(s).let { t -> t.steps.map { st -> st.tick to st.notes.map { it.midi } } to Math.round(t.durationMs) }
    private fun names(b: ByteArray) = ZipInputStream(ByteArrayInputStream(b)).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }

    @Test fun roundTripKeepsMusicAndInfo() {
        for (p in Songs.all) {
            val s = p.build()
            val b = ScorePackage.write(s, PackageManifest(title = "《${p.title}》 & <改>", composer = p.composer))
            val back = ScoreImporter.import(b, "随便什么名字.mxl")
            assertEquals("《${p.title}》 & <改>", back.title); assertEquals(p.composer, back.composer)
            assertEquals(p.title, played(s), played(back))
            assertEquals(p.title, s.measures.flatMap { m -> m.events.flatMap { e -> e.notes.map { it.finger } } }.count { it != null },
                back.measures.flatMap { m -> m.events.flatMap { e -> e.notes.map { it.finger } } }.count { it != null })
        }
    }

    @Test fun photosAndPositionsSurvive() {
        val s = Songs.find("buns")!!.build()
        val photo = ByteArray(5000) { (it * 7).toByte() }
        val m = PackageManifest(title = "原名", source = PackageSource("photo", "IMG_1.jpg"),
            pages = listOf(PackagePage("pianomaster/pages/1.jpg", 1276, 957, reviewed = true)), positions = mapOf("n3" to listOf(0.0, 0.25, 0.5)))
        val b = ScorePackage.write(s, m, files = mapOf("pianomaster/pages/1.jpg" to photo))
        assertEquals("mimetype", names(b).first())
        // 应用里改名后再导出，照片和位置不能丢
        val again = ScorePackage.retitle(b, "新名", "作者")
        assertEquals(m.copy(title = "新名", composer = "作者"), ScorePackage.manifest(again))
        ZipInputStream(ByteArrayInputStream(again)).use { z ->
            while (z.nextEntry!!.name != "pianomaster/pages/1.jpg") Unit
            assertArrayEquals(photo, z.readBytes())
        }
        // 其他软件只看 MusicXML，曲名和作者也要写进去
        ZipInputStream(ByteArrayInputStream(again)).use { z ->
            while (z.nextEntry!!.name != "score.musicxml") Unit
            val xml = String(z.readBytes())
            assertTrue("<work-title>新名</work-title>" in xml && "type=\"composer\">作者<" in xml)
        }
        // 位置表里的 id 在读入后仍指向同一个音
        val back = ScoreImporter.import(again, "x.mxl")
        val before = s.measures.flatMap { it.events }.flatMap { it.notes }.first { it.id == "n3" }
        assertEquals(before.midi, back.measures.flatMap { it.events }.flatMap { it.notes }.first { it.id == "n3" }.midi)
    }

    @Test fun oddNoteIdsAreReplaced() {
        val xml = Songs.find("buns")!!.build().engravingXml.replace("id=\"n0\"", "id=\"a');alert(1)//\"").replace("id=\"n2\"", "id=\"n1\"")
        val ids = MusicXmlParser().parse(xml.toByteArray()).measures.flatMap { it.events }.flatMap { it.notes }.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it.matches(Regex("[A-Za-z0-9_-]+")) })
    }

    @Test fun plainMxlHasNoManifest() = assertNull(ScorePackage.manifest("PK".toByteArray()))

    /** 识谱引擎 homr 对车尔尼 599 第 36 条照片的实际输出，应能直接导入。 */
    @Test fun importsRecognizedPhoto() {
        val s = ScoreImporter.import(javaClass.getResource("/homr-czerny599-36.musicxml")!!.readBytes(), "车尔尼 36.musicxml")
        val truth = Melody.score("车尔尼 599 第 36 条",
            "F#5@2/8 G5 A5 G5 F5@2/4 E5 | D#5@2/8 E5 F5 E5 D5@2/4 C5 | C#5@2/4 D5@3 C#5@2 D5@3 | D#5@2 E5@3 E5@1/2 | A5@4/8 G5 F#5 G5@1 C6@5/4 G5@2 | F5@4/8 E5 D#5 E5@1 G5@4/4 E5@2 | D5@1 B5@5 A5 F#5 | A5 G5 G5/2",
            "C3@5/8 G3 E3 G3 C3 G3 E3 G3 | C3 G3 E3 G3 C3 G3 E3 G3 | B2 G3 F3 G3 B2 G3 F3 G3 | C3 G3 E3 G3 C3 G3 E3 G3 | C3 G3 E3 G3 C3 G3 E3 G3 | C3 G3 E3 G3 C3 G3 E3 G3 | D3@5 B3@1 G3@3 B3 D3 C4 A3@2 C4 | G3@4 D4 B3 D4 G3/2")
        assertEquals(2, s.staffCount); assertEquals(99, s.noteCount)
        assertEquals(16, Timeline.of(s).measures.size)                       // 结尾有反复记号
        assertEquals(Timeline.of(truth).steps.map { it.tick to it.notes.map { n -> n.midi } }, Timeline.of(s).steps.take(Timeline.of(truth).steps.size).map { it.tick to it.notes.map { n -> n.midi } })
        val t = Timeline.of(truth); val r = Fingering.recommend(t, false); val m = t.notes.filter { it.finger != null }
        println("书上指法 ${m.size} 处，推荐一致 ${m.count { r[it.index].toString() == it.finger }}：" + m.joinToString(" ") { "${it.finger}/${r[it.index]}" })
    }

    @Test fun realScoresRoundTrip() {
        val dir = System.getProperty("scoreDir")?.let(::File); assumeTrue(dir != null)
        val out = System.getProperty("xmlOut")?.let { File(it, "mxl").apply { mkdirs() } }
        for (p in Songs.all) out?.let { File(it, p.id + ".mxl").writeBytes(ScorePackage.write(p.build(), PackageManifest(title = p.title, composer = p.composer))) }
        for (f in dir!!.listFiles()!!.filter { it.extension == "mscz" }) {
            val s = ScoreImporter.import(f.readBytes(), f.name)
            val b = ScorePackage.write(s, PackageManifest(title = s.title, composer = s.composer))
            out?.let { File(it, f.nameWithoutExtension + ".mxl").writeBytes(b) }
            val (steps, ms) = played(s); val (steps2, ms2) = played(ScoreImporter.import(b, "x.mxl"))
            assertTrue("${f.name} 演奏内容不同", steps == steps2)
            assertTrue("${f.name} 时长 $ms / $ms2", kotlin.math.abs(ms - ms2) <= 2)
        }
    }
}
