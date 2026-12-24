package app.pianomaster.score

import app.pianomaster.score.content.rangeOf
import app.pianomaster.score.content.FindKeysStep
import app.pianomaster.score.content.InfoStep
import app.pianomaster.score.content.LessonStep
import app.pianomaster.score.content.BuiltinCourse
import app.pianomaster.score.content.CourseInfo
import app.pianomaster.score.content.CourseMaker
import app.pianomaster.score.content.CoursePack
import app.pianomaster.score.content.Lesson
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.content.PlayStep
import app.pianomaster.score.content.ReadNotesStep
import app.pianomaster.score.content.Songs
import app.pianomaster.score.content.TryKeysStep
import app.pianomaster.score.content.recommended
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 给桌面端（Swift）导出课程、内置曲目，以及核对两端逻辑是否一致用的数据。平时跳过，运行时加
 * -PexportDesktop=<桌面端仓库路径>；再加 -PscoreDir=<目录> 时，另把真实曲谱的结果写到桌面端的 build/real-vectors（不进仓库）。
 */
class DesktopExportTest {
    private lateinit var out: File

    @Before fun onlyWhenAsked() {
        val dir = System.getProperty("exportDesktop")
        assumeTrue("未指定 -PexportDesktop", dir != null)
        out = File(dir!!)
        assumeTrue("找不到桌面端仓库 $out", File(out, "project.yml").isFile)
    }

    // ---- JSON 小工具 ----

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Enum<*> -> JsonPrimitive(v.name)
        is IntRange -> arr(v.first, v.last)
        is Pair<*, *> -> arr(v.first, v.second)
        is Map<*, *> -> buildJsonObject { v.forEach { (k, x) -> put(k.toString(), json(x)) } }
        is Iterable<*> -> buildJsonArray { v.forEach { add(json(it)) } }
        else -> error("不支持 $v")
    }
    private fun arr(vararg v: Any?): JsonArray = buildJsonArray { v.forEach { add(json(it)) } }
    private fun obj(vararg v: Pair<String, Any?>): JsonObject = buildJsonObject { v.forEach { (k, x) -> put(k, json(x)) } }
    private fun flag(b: Boolean) = if (b) 1 else 0

    private val pretty = Json { prettyPrint = true }
    private fun write(path: String, text: String) = File(out, path).let { it.parentFile.mkdirs(); it.writeText(text) }
    /** 每个元素占一行，重新导出后容易看出改了哪里。 */
    private fun lines(items: List<JsonElement>) = items.joinToString(",\n", "[\n", "\n]\n")

    // ---- 课程与曲目 ----

    private fun scores() = BuiltinCourse.Scores().also { all ->
        for (p in Songs.all) all.add(p.id, p.build())
        for (l in Lessons.all) l.steps.forEachIndexed { i, s -> if (s is PlayStep) all.add("${l.id}-${i + 1}", s.score()) }
    }

    @Test fun content() {
        val all = scores()
        val songs = Songs.all.map {
            obj("id" to it.id, "title" to it.title, "composer" to it.composer, "difficulty" to it.difficulty, "shelf" to it.shelf, "score" to all.add(it.id, it.build()))
        }
        val units = Lessons.units.map { u ->
            obj("title" to u.title, "lessons" to u.lessons.map { l -> obj("id" to l.id, "title" to l.title, "goal" to l.goal, "steps" to l.steps.mapIndexed { i, s -> BuiltinCourse.step(s, "${l.id}-${i + 1}", all) }) })
        }
        write("Resources/content/lessons.json", pretty.encodeToString(JsonElement.serializer(), json(units)) + "\n")
        write("Resources/content/songs.json", pretty.encodeToString(JsonElement.serializer(), json(songs)) + "\n")
        File(out, "Resources/content/scores").listFiles { f -> f.extension == "musicxml" }?.forEach { it.delete() }
        for ((xml, name) in all.names) write("Resources/content/scores/$name.musicxml", xml)
        for (l in Lang.all.keys - Lang.SOURCE) DesktopExportTest::class.java.getResource("/lang/content.$l.json")!!.let { write("Resources/lang/content.$l.json", it.readText()) }
        println("导出 ${units.size} 个单元、${Lessons.all.size} 课、${songs.size} 首曲目、${all.names.size} 份曲谱")
    }

    // ---- 核对数据：曲谱、时间轴、指法、难度、学习路径 ----

    private fun timeline(t: Timeline) = obj(
        "notes" to t.notes.map { n ->
            check(n.index == t.notes.indexOf(n))
            arr(n.midi, n.hand.ordinal, n.tick, n.endTick, n.startMs, n.endMs, n.velocity, flag(n.grace), n.finger, n.measure, n.ids, n.strokes.map { arr(it.midi, it.startMs, it.endMs, it.velocity, it.finger) })
        },
        "steps" to t.steps.map { s -> arr(s.tick, s.timeMs, s.measure, s.notes.map { it.index }) },
        "measures" to t.measures.map { arr(it.written.index, it.startTick, it.startMs, it.endMs) },
        "pedals" to t.pedals.map { arr(it.timeMs, flag(it.down)) },
        "beats" to t.beats.map { arr(it.timeMs, flag(it.downbeat)) },
    )

    private fun fingers(t: Timeline): JsonObject {
        val marked = Fingering.recommend(t)
        val free = Fingering.recommend(t, useMarked = false)
        return obj(
            "marked" to t.notes.joinToString("") { (marked[it.index] ?: 0).toString() },
            "free" to t.notes.joinToString("") { (free[it.index] ?: 0).toString() },
            "key" to Fingering.keyPoints(t, marked).sorted(),
        )
    }

    private fun path(s: Score, t: Timeline): JsonObject {
        val l = LearningPath.of(s, t)
        fun stage(x: Stage) = arr(x.id, x.kind, x.title, x.mode, x.hands.sorted(), x.measures, x.speed, x.passPercent)
        val ids = l.stages.map { it.id }
        val done = listOf(emptyList(), ids.take(1), ids.take(2), ids.drop(1).take(1), ids.take(ids.size / 2), ids.filterIndexed { i, _ -> i % 3 == 1 }, ids.drop(1), l.stages.filter { it.kind != Stage.Kind.LISTEN }.map { it.id }, ids)
        return obj(
            "sections" to l.sections.map { arr(it.measures, it.sameAs, it.stages.map(::stage)) }, "whole" to l.whole.map(::stage),
            "done" to done.map { d -> arr(d, l.next(d.toSet())?.id, l.progress(d.toSet())) },
        )
    }

    /** 同一个音上的几个装饰记号在安卓端先后不固定，比较前先排好。 */
    private fun steady(xml: String) = Regex("<(ornaments|articulations)>(.*?)</\\1>").replace(xml) { m ->
        "<${m.groupValues[1]}>" + m.groupValues[2].split(Regex("(?<=>)(?=<(?!/))")).sorted().joinToString("") + "</${m.groupValues[1]}>"
    }

    private fun score(s: Score) = obj(
        "title" to s.title, "composer" to s.composer, "staffCount" to s.staffCount, "clefs" to s.initialClefs, "parts" to s.partNames, "part" to s.partIndex, "noteCount" to s.noteCount,
        "spans" to s.spans.map { arr(it.kind, it.staff, it.start, it.end, it.octaves) }, "slurs" to s.slurs.map { arr(it.startEvent, it.endEvent) },
        "measures" to s.measures.map { m ->
            obj(
                "head" to arr(m.index, m.start, m.length, m.beats, m.beatType, m.fifths, m.number, flag(m.startRepeat), m.endRepeat, m.endings.sorted(), flag(m.segno), flag(m.coda), flag(m.toCoda),
                    flag(m.fine), flag(m.doubleBar), flag(m.irregular), m.jump?.let { arr(it.text, flag(it.toSegno), it.until, flag(it.playRepeats)) }),
                "clefs" to m.clefs.map { arr(it.staff, it.tick, it.clef) }, "tempos" to m.tempos.map { arr(it.tick, it.qpm, it.text) },
                "dynamics" to m.dynamics.map { arr(it.staff, it.tick, it.name, it.velocity) }, "harmonies" to m.harmonies.map { arr(it.staff, it.tick, it.rootTpc, it.bassTpc, it.kind) },
                "texts" to m.texts.map { arr(it.staff, it.tick, it.text) },
                "events" to m.events.map { e ->
                    arr(e.id, e.staff, e.voice, e.measure, e.tick, e.dur, e.type.xml, e.dots, e.grace, e.tuplets.map { arr(it.actual, it.normal) }, e.beamMode, e.beamGroup, e.stemUp, e.artics.sorted(),
                        e.staffMove, flag(e.arpeggio), flag(e.wholeMeasure), e.lyrics, e.tremolo?.let { arr(it.kind, it.marks) },
                        e.notes.map { n -> arr(n.id, n.midi, n.tpc, n.accidental, flag(n.tieStart), flag(n.tieStop), n.finger, flag(n.silent), n.fingers) }, e.ornamentAlter)
                },
            )
        },
    )

    /** 推荐指法按音符 id 写进曲谱；反复时同一个音会有几个推荐，取最后一个。 */
    private fun withFingers(s: Score, t: Timeline): String {
        val f = Fingering.recommend(t)
        return s.engravingXml(f.entries.sortedBy { it.key }.filter { t.notes[it.key].finger == null }.associate { t.notes[it.key].ids[0] to it.value })
    }

    @Test fun pieces() {
        val rows = scores().built.map { (name, s) ->
            val t = Timeline.of(s)
            obj("name" to name, "title" to s.title, "composer" to s.composer, "timeline" to timeline(t), "fingers" to fingers(t), "difficulty" to Difficulty.of(s, t), "path" to path(s, t))
        }
        write("docs/practice-vectors/pieces.json", lines(rows))
    }

    @Test fun realScores() {
        val dir = System.getProperty("scoreDir")?.let(::File)
        assumeTrue("未指定曲谱目录", dir != null && dir.isDirectory)
        val target = File(out, "build/real-vectors")
        target.deleteRecursively()
        val files = dir!!.listFiles()!!.filter { it.extension in setOf("mscz", "mscx", "mxl", "musicxml", "mid") }.sorted()
        files.forEachIndexed { i, f ->
            val s = ScoreImporter.import(f.readBytes(), f.name)
            val t = Timeline.of(s)
            val name = "%03d".format(i)
            write("build/real-vectors/$name.json", json(obj("file" to f.name, "score" to score(s), "timeline" to timeline(t), "fingers" to fingers(t), "difficulty" to Difficulty.of(s, t), "path" to path(s, t))).toString())
            write("build/real-vectors/$name.xml", steady(s.engravingXml))
            write("build/real-vectors/$name.fingers.xml", steady(withFingers(s, t)))
            // 再走一遍“从 MusicXML 导入”的路
            val back = MusicXmlParser().parse(s.engravingXml.toByteArray())
            write("build/real-vectors/$name.back.json", json(obj("score" to score(back), "timeline" to timeline(Timeline.of(back)))).toString())
            write("build/real-vectors/$name.back.xml", steady(withFingers(back, Timeline.of(back))))
        }
        println("真实曲谱 ${files.size} 份")
    }

    // ---- 核对数据：导入 ----

    private class Input(val name: String, val file: String, val bytes: ByteArray, val part: Int? = null)

    private fun zip(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, t) in files) { z.putNextEntry(ZipEntry(n).apply { time = 1_000_000_000_000 }); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    private fun inputs(): List<Input> {
        val plain = Melody.score("压缩测试", "C4@1/4 D4 E4 F4 | G4/1", "C3/2 G3 | C3+E3/1", qpm = 61.5)
        val container = "<?xml version=\"1.0\"?><container><rootfiles><rootfile full-path=\"music/main.xml\"/></rootfiles></container>"
        val simple = DesktopSamples.minimal("甲")
        return listOf(
            Input("mscx4", "新格式.mscx", DesktopSamples.modern.toByteArray()),
            Input("mscx4-part1", "新格式.mscx", DesktopSamples.modern.toByteArray(), 0),
            Input("mscx2", "旧_格式.mscx", DesktopSamples.legacy.toByteArray()),
            Input("musicxml", "记谱.musicxml", DesktopSamples.musicXml.toByteArray()),
            Input("musicxml-expression", "表情.musicxml", DesktopSamples.expression.toByteArray()),
            Input("musicxml-part1", "记谱.musicxml", DesktopSamples.musicXml.toByteArray(), 0),
            Input("musicxml-utf16", "记谱.xml", plain.engravingXml.replace("UTF-8", "UTF-16").toByteArray(Charsets.UTF_16)),
            Input("mxl", "压缩.mxl", zip("other.xml" to simple, "META-INF/container.xml" to container, "music/main.xml" to plain.engravingXml)),
            Input("mxl-own", "交换.mxl", zip("META-INF/container.xml" to container.replace("music/main.xml", "score.musicxml"), "score.musicxml" to plain.engravingXml,
                "pianomaster/manifest.json" to "{\"format\":1,\"title\":\"自己的曲名\",\"composer\":\"某人\",\"unknown\":[1]}")),
            Input("mscz", "整份.mscz", zip("Excerpts/分谱.mscx" to simple, "score_style.mss" to "<x/>", "整份.mscx" to DesktopSamples.minimal("主谱"))),
            Input("title-path", "某目录/A_b.c.mscx", DesktopSamples.minimal("").toByteArray()),
            Input("title-nfd", "Poe\u0301sie.mscx", DesktopSamples.minimal("").toByteArray()),
            Input("title-none", "_.mscx", DesktopSamples.minimal(" ").toByteArray()),
            Input("entity", "a.mscx", DesktopSamples.minimal("a&amp;b &lt;c&gt; &#x4e2d;").toByteArray()),
            Input("midi-triplet", "测试_曲.mid", DesktopSamples.midiSimple()),
            Input("midi-two", "two.mid", DesktopSamples.midiTwoTracks()),
            Input("midi-random", "random.mid", DesktopSamples.midiRandom(7)),
            Input("bad-text", "a.txt", "hello".toByteArray()),
            Input("bad-xml", "a.mscx", "<museScore><Score>".toByteArray()),
            Input("bad-empty", "a.mscx", "<museScore version=\"3.02\"><Score></Score></museScore>".toByteArray()),
            Input("bad-nomeasure", "a.mscx", "<museScore version=\"3.02\"><Score><Staff id=\"1\"/></Score></museScore>".toByteArray()),
            Input("bad-timewise", "a.xml", "<score-timewise/>".toByteArray()),
            Input("bad-nopart", "a.xml", "<score-partwise/>".toByteArray()),
            Input("bad-nopitch", "a.xml", "<score-partwise><part id=\"P1\"><measure><note><duration>1</duration></note></measure></part></score-partwise>".toByteArray()),
            Input("bad-midi", "a.mid", "MThd".toByteArray()),
            Input("bad-midi-cut", "a.mid", DesktopSamples.midiSimple().copyOf(30)),
            Input("bad-midi-silent", "a.mid", DesktopSamples.midi(480, listOf(DesktopSamples.bytes(0, 0xFF, 0x2F, 0)))),
            Input("bad-zip", "a.mxl", zip("readme.txt" to "x")),
        )
    }

    @Test fun importers() {
        val rows = inputs().map { i ->
            val head = arrayOf<Pair<String, Any?>>("name" to i.name, "file" to i.file, "part" to i.part, "data" to Base64.getEncoder().encodeToString(i.bytes))
            val s = try { ScoreImporter.import(i.bytes, i.file, i.part) } catch (e: ScoreFormatException) { return@map obj(*head, "error" to e.message) }
            val t = Timeline.of(s)
            val back = MusicXmlParser().parse(s.engravingXml.toByteArray())
            obj(*head, "score" to score(s), "timeline" to timeline(t), "fingers" to fingers(t), "difficulty" to Difficulty.of(s, t), "path" to path(s, t),
                "xml" to steady(s.engravingXml), "fingersXml" to steady(withFingers(s, t)), "back" to score(back), "backTimeline" to timeline(Timeline.of(back)))
        }
        assertEquals(inputs().count { it.name.startsWith("bad") }, rows.count { "error" in it })
        write("docs/practice-vectors/importers.json", lines(rows))
    }

    // ---- 核对数据：课包 ----

    private fun lesson(l: Lesson) = obj("id" to l.id, "title" to l.title, "goal" to l.goal, "piece" to l.piece, "review" to l.reviewSteps.map { it.title }, "steps" to l.steps.map { s ->
        when (s) {
            is InfoStep -> arr("info", s.title, s.text, s.keys.map { arr(it.midi, it.label, it.hand) }, s.staff, s.picture, s.checks, s.score?.invoke()?.let { arr(it.title, it.rangeOf(s.measures)) }, s.measures)
            is TryKeysStep -> arr("tryKeys", s.title, s.text, s.count)
            is FindKeysStep -> arr("findKeys", s.title, s.prompts.map { arr(it.text, it.midi, flag(it.anyOctave)) })
            is ReadNotesStep -> arr("readNotes", s.title, s.pool, s.count, flag(s.hints))
            is PlayStep -> arr("play", s.title, s.text, s.hands.sorted(), s.mode, flag(s.anyPitch), s.passPercent, s.view, s.speed, s.measures, s.score().let { arr(it.title, it.composer, it.noteCount, it.rangeOf(s.measures)) })
        }
    })

    @Test fun courses() {
        val packs = CourseSamples.all.map { (name, bytes) ->
            val data = Base64.getEncoder().encodeToString(bytes)
            try {
                val p = CoursePack.read(bytes); p.verify()
                val i = p.info
                obj("name" to name, "data" to data, "info" to arr(i.id, i.title, i.author, i.about, i.credits, i.units.map { it.title }), "lessons" to p.lessons.map(::lesson), "next" to p.next(p.lessons[0].id)?.id,
                    "explanations" to i.units.flatMap { u -> u.lessons.map { it.explanation } },
                    // 改讲解：写新的、清空
                    "explained" to listOf("新的讲解", "").map { t -> i.units.flatMap { u -> u.lessons.map { l -> l.explained(t).steps } } })
            } catch (e: ScoreFormatException) { obj("name" to name, "data" to data, "error" to e.message) }
        }
        val made = listOf("twinkle", "buns").map { id ->
            val song = Songs.find(id)!!
            obj("score" to id, "lesson" to Json.encodeToJsonElement(app.pianomaster.score.content.CourseLesson.serializer(), CourseMaker.lesson("7", song.title, "目标", if (id == "buns") "" else "先看右手。", song.build())))
        }
        write("docs/practice-vectors/courses.json", pretty.encodeToString(JsonElement.serializer(), obj("packs" to packs, "made" to made)) + "\n")
    }

    // ---- 核对数据：练习过程 ----

    /** 按给定动作推进一次练习，记下每次调用产生的事件和状态。动作：[0, 毫秒, 次数] 前进、[1, 音] 按键、[2, 速度]。 */
    private inner class Driver(val t: Timeline, val config: PracticeConfig) {
        val s = PracticeSession(t, config)
        val actions = ArrayList<JsonElement>()
        val log = ArrayList<JsonElement>()
        var loops = 0
        private var calls = 0
        private var lastMs = -1.0
        private var times = 0

        init { note(emptyList(), true) }

        fun advance(ms: Double, n: Int = 1) = repeat(n) {
            if (s.finished) return
            if (ms != lastMs) { flush(); lastMs = ms }
            times++
            val e = s.advance(ms)
            calls++
            note(e, calls % 40 == 0)
        }
        fun press(midi: Int) { flush(); actions.add(arr(1, midi)); val e = s.press(midi); calls++; note(e, true) }
        fun speed(v: Double) { flush(); actions.add(arr(2, v)); s.setSpeed(v); calls++; note(emptyList(), true) }
        private fun flush() { if (times > 0) actions.add(arr(0, lastMs, times)); times = 0; lastMs = -1.0 }

        private fun result(r: RunResult) = arr(r.expected, r.hit, r.perfect, r.wrong, r.early, r.late, r.speed, r.accuracy, r.percent, r.stars, r.weakest(),
            r.measures.map { arr(it.written, it.number, it.expected, it.hit, it.wrong, it.accuracy) })

        private fun note(events: List<SessionEvent>, state: Boolean) {
            if (events.isEmpty() && !state) return
            val wait = config.mode == PracticeMode.WAIT
            var rows = events.map { e ->
                when (e) {
                    is SessionEvent.PlayNote -> arr("on", e.note.index)
                    is SessionEvent.StopNote -> arr("off", e.note.index)
                    is SessionEvent.Pedal -> arr("pedal", flag(e.down))
                    is SessionEvent.Click -> arr("click", flag(e.downbeat))
                    is SessionEvent.Judged -> arr("judged", e.note.index, e.judgement, e.deltaMs)
                    // 等待模式里还没按对的音放在 HashSet 里，先后不固定，排好再存
                    is SessionEvent.Wrong -> arr("wrong", e.midi, if (wait) e.expected.sorted() else e.expected)
                    is SessionEvent.StepChanged -> arr("step", e.step)
                    is SessionEvent.LoopRestarted -> { loops++; arr("loop", result(e.result), e.newSpeed) }
                    is SessionEvent.Finished -> arr("end", result(e.result))
                }
            }
            if (wait) {
                val (judged, rest) = rows.partition { it[0] == JsonPrimitive("judged") }
                rows = judged.sortedBy { it[1].toString().toInt() } + rest
            }
            val now = if (state || events.any { it is SessionEvent.LoopRestarted || it is SessionEvent.Finished })
                listOf(arr("state", s.position, s.currentStep, s.cursorStep, s.countInRemaining, s.missesOnStep, s.config.speed, s.expected().map { it.index }.let { if (wait) it.sorted() else it }, flag(s.finished))) else emptyList()
            log.add(arr(calls, rows + now))
        }

        fun row(name: String, source: Pair<String, String>): JsonObject {
            flush()
            return obj("name" to name, source, "config" to obj(
                "mode" to config.mode, "hands" to config.hands.sorted(), "speed" to config.speed, "loop" to config.loop, "once" to config.once, "from" to config.from, "accompany" to config.accompany,
                "countIn" to config.countInBeats, "autoSpeedUp" to config.autoSpeedUp, "targetSpeed" to config.targetSpeed, "anyPitch" to config.anyPitch, "latency" to config.latencyMs,
            ), "actions" to actions, "log" to log)
        }
    }

    /** 模拟一个会弹早弹晚、漏弹、弹错的人。seed 固定，动作会完整写进数据，桌面端只管照着重放。 */
    private fun Driver.play(seed: Long, step: Double, spread: Double, miss: Double, wrong: Double, loopsWanted: Int = 1, limit: Int = 6000) {
        val r = Random(seed)
        val start = t.measures[config.loop?.first ?: config.from].startMs
        val end = t.measures[config.loop?.last ?: (t.measures.size - 1)].endMs
        fun plan(): MutableList<Pair<Double, Int>> {
            val out = ArrayList<Pair<Double, Int>>()
            for (n in t.notes) if (n.hand in config.hands && n.startMs >= start && n.startMs < end) {
                val at = n.startMs + (r.nextDouble() * 2 - 1) * spread * config.speed + config.latencyMs * config.speed
                if (r.nextDouble() >= miss) out.add(at to n.midi)
                if (r.nextDouble() < wrong) out.add(at + r.nextInt(200) - 100 to n.midi + r.nextInt(5) - 2)
            }
            out.sortBy { it.first }
            return out
        }
        var todo = plan()
        var seen = 0
        var n = 0
        while (!s.finished && loops < loopsWanted && n++ < limit) {
            when (config.mode) {
                PracticeMode.LISTEN -> if (n % 97 == 0) press(60)
                PracticeMode.WAIT -> {
                    if (r.nextDouble() < wrong) press(40 + r.nextInt(48))
                    s.expected().map { it.midi }.sorted().takeIf { it.isNotEmpty() && r.nextDouble() < 0.25 }?.let { press(it[r.nextInt(it.size)]) }
                }
                PracticeMode.TEMPO -> while (todo.isNotEmpty() && s.position >= todo[0].first) press(todo.removeAt(0).second)
            }
            advance(step)
            if (loops != seen) { seen = loops; todo = plan() }
        }
    }

    @Test fun sessions() {
        val content = scores().built
        val byInput = inputs().filter { it.name in setOf("mscx4", "mscx2") }.associate { it.name to ScoreImporter.import(it.bytes, it.file, it.part) }
        val R = setOf(Hand.RIGHT); val L = setOf(Hand.LEFT)
        val rows = ArrayList<JsonElement>()
        fun run(name: String, source: String, c: PracticeConfig, block: Driver.() -> Unit) {
            val s = byInput[source] ?: content.getValue(source)
            val d = Driver(Timeline.of(s), c)
            d.block()
            rows.add(d.row(name, (if (source in byInput) "input" else "score") to source))
        }
        val wait = PracticeMode.WAIT; val tempo = PracticeMode.TEMPO; val listen = PracticeMode.LISTEN

        run("等待：两手", "both-1-1", PracticeConfig(wait)) { play(1, 40.0, 0.0, 0.0, 0.08) }
        run("等待：只练右手，左手伴奏", "twinkle", PracticeConfig(wait, R, loop = 0..3, once = true)) { play(2, 33.0, 0.0, 0.0, 0.05) }
        run("等待：只练左手，不要伴奏", "jingle", PracticeConfig(wait, L, accompany = false, from = 10)) { play(3, 50.0, 0.0, 0.0, 0.1) }
        run("等待：循环", "buns", PracticeConfig(wait, loop = 2..3)) { play(4, 40.0, 0.0, 0.0, 0.1, loopsWanted = 2) }
        run("等待：任意音高", "buns", PracticeConfig(wait, anyPitch = true, loop = 0..1, once = true)) { for (m in listOf(70, 40, 41, 90, 60)) { press(m); advance(100.0, 8) }; advance(100.0, 60) }
        run("等待：倚音、踏板、延音线", "mscx4", PracticeConfig(wait)) { play(5, 25.0, 0.0, 0.0, 0.1) }
        run("等待：只练左手，有踏板", "mscx4", PracticeConfig(wait, L, speed = 0.5)) { play(6, 25.0, 0.0, 0.0, 0.05) }
        run("等待：重按已经按对的音", "chord-1-4", PracticeConfig(wait)) {
            advance(100.0, 5); press(48); press(48); press(50); press(55); press(48); press(52); press(52); advance(100.0, 3); for (m in listOf(55, 52, 48)) press(m); advance(100.0, 40)
        }
        run("等待：预备拍不起作用", "mary", PracticeConfig(wait, countInBeats = 4, from = 4)) { play(7, 60.0, 0.0, 0.0, 0.0) }

        run("跟拍：两手，早晚都有", "twinkle", PracticeConfig(tempo, countInBeats = 4)) { play(11, 16.0, 260.0, 0.1, 0.1) }
        run("跟拍：弹得很准", "ode", PracticeConfig(tempo, speed = 0.8, from = 8)) { play(12, 16.0, 60.0, 0.0, 0.0) }
        run("跟拍：只练右手", "minuet", PracticeConfig(tempo, R, speed = 0.7, countInBeats = 3, loop = 0..7, once = true)) { play(13, 16.0, 200.0, 0.1, 0.05) }
        run("跟拍：只练左手，不要伴奏", "canon", PracticeConfig(tempo, L, speed = 1.2, accompany = false)) { play(14, 16.0, 150.0, 0.2, 0.05) }
        run("跟拍：什么都不弹", "mary", PracticeConfig(tempo, countInBeats = 4)) { advance(20.0, 2000) }
        run("跟拍：循环提速", "mary", PracticeConfig(tempo, loop = 1..2, speed = 0.85, autoSpeedUp = true, targetSpeed = 0.95, countInBeats = 4)) { play(15, 16.0, 60.0, 0.0, 0.0, loopsWanted = 4) }
        run("跟拍：循环，不达标不提速", "mary", PracticeConfig(tempo, loop = 0..1, speed = 0.9, autoSpeedUp = true)) { play(16, 16.0, 300.0, 0.3, 0.2, loopsWanted = 2) }
        run("跟拍：起始速度高于目标", "buns", PracticeConfig(tempo, loop = 0..1, speed = 1.3, autoSpeedUp = true, targetSpeed = 1.0)) { play(17, 16.0, 30.0, 0.0, 0.0, loopsWanted = 2) }
        run("跟拍：延迟补偿", "both-1-1", PracticeConfig(tempo, latencyMs = 85.0, speed = 0.9)) { play(18, 11.0, 220.0, 0.1, 0.1) }
        run("跟拍：任意音高", "rhythm-2-2", PracticeConfig(tempo, anyPitch = true, countInBeats = 4)) {
            var at = 0
            val beat = t.beats[1].timeMs - t.beats[0].timeMs
            while (!s.finished) { advance(12.5); if (s.position >= at * beat + (at % 5 - 2) * 40) { press(50 + at % 7); at++ } }
        }
        run("跟拍：任意音高，有和弦", "chord-1-4", PracticeConfig(tempo, anyPitch = true)) { play(19, 16.0, 200.0, 0.4, 0.2) }
        run("跟拍：中途换速度", "london", PracticeConfig(tempo, R)) {
            advance(16.0, 100); speed(0.5); press(67); advance(16.0, 60); press(69); press(67); speed(3.0); advance(16.0, 80); speed(0.01); advance(16.0, 30); speed(1.0); advance(16.0, 1600)
        }
        run("跟拍：倚音、踏板、反复", "mscx4", PracticeConfig(tempo, countInBeats = 2)) { play(20, 16.0, 200.0, 0.1, 0.1) }
        run("跟拍：弱起", "birthday", PracticeConfig(tempo, countInBeats = 3)) { play(21, 16.0, 200.0, 0.1, 0.1) }
        run("跟拍：六八拍", "row", PracticeConfig(tempo, countInBeats = 2, speed = 1.1)) { play(22, 16.0, 200.0, 0.1, 0.1) }
        run("跟拍：反复与倚音，旧格式", "mscx2", PracticeConfig(tempo)) { play(23, 16.0, 200.0, 0.1, 0.1) }
        run("跟拍：预备拍里试音", "five", PracticeConfig(tempo, countInBeats = 4, from = 1)) { advance(16.0, 20); press(60); press(33); advance(16.0, 180); press(60); play(24, 16.0, 100.0, 0.1, 0.0) }
        run("跟拍：循环范围超出曲子", "buns", PracticeConfig(tempo, loop = 6..40, once = true)) { advance(16.0, 600) }

        run("试听：有踏板", "mscx4", PracticeConfig(listen)) { play(31, 16.0, 0.0, 0.0, 0.0) }
        run("试听：预备拍、换速度", "elise", PracticeConfig(listen, countInBeats = 3, speed = 1.5)) { advance(16.0, 200); speed(0.8); advance(16.0, 2000) }
        run("试听：循环", "hanon1", PracticeConfig(listen, loop = 3..4)) { play(32, 16.0, 0.0, 0.0, 0.0, loopsWanted = 2) }
        write("docs/practice-vectors/sessions.json", lines(rows))
    }

    // ---- 核对数据：建议、每日计划、名称 ----

    private fun advice(): List<JsonElement> {
        val out = ArrayList<JsonElement>()
        fun one(mode: PracticeMode, speed: Double, hits: List<Triple<Int, Int, Int>>, early: Int = 0, late: Int = 0, first: Int = 0) {
            val m = hits.mapIndexed { i, (h, e, w) -> MeasureResult(first + i, first + i + 1, e, h, w) }
            val r = RunResult(m.sumOf { it.expected }, m.sumOf { it.hit }, m.sumOf { it.hit }, m.sumOf { it.wrong }, early, late, m, speed)
            val n = NextStep.after(r, mode) { it + 1 }
            val value = when (n) {
                is NextStep.SlowDown -> json(n.speed); is NextStep.SpeedUp -> json(n.speed); is NextStep.TryTempo -> json(n.speed); is NextStep.FixMeasures -> json(n.written); else -> JsonNull
            }
            out.add(obj("mode" to mode, "speed" to speed, "early" to early, "late" to late, "measures" to m.map { arr(it.written, it.number, it.expected, it.hit, it.wrong) },
                "percent" to r.percent, "stars" to r.stars, "weakest" to r.weakest(), "kind" to n::class.simpleName, "value" to value, "advice" to n.advice))
        }
        fun even(h: Int, e: Int, n: Int = 4, w: Int = 0) = List(n) { Triple(h, e, w) }
        for (speed in listOf(0.4, 0.45, 0.55, 0.6, 0.7, 0.85, 0.9, 0.95, 0.99, 0.996, 1.0, 1.25)) for (mode in listOf(PracticeMode.TEMPO, PracticeMode.WAIT)) {
            one(mode, speed, even(0, 4)); one(mode, speed, even(1, 4)); one(mode, speed, even(3, 4)); one(mode, speed, even(4, 4))
            one(mode, speed, even(4, 4) + Triple(1, 4, 0) + even(4, 4)); one(mode, speed, listOf(Triple(1, 4, 2), Triple(4, 4, 0)), first = 3)
            one(mode, speed, listOf(Triple(3, 4, 1)))
        }
        for ((e, l) in listOf(5 to 0, 0 to 5, 5 to 3, 3 to 5, 3 to 0, 0 to 3, 4 to 1, 1 to 4)) one(PracticeMode.TEMPO, 0.9, even(4, 4), e, l)
        one(PracticeMode.TEMPO, 1.0, even(4, 4, w = 1)); one(PracticeMode.TEMPO, 1.0, even(0, 4, w = 1)); one(PracticeMode.TEMPO, 1.0, emptyList()); one(PracticeMode.WAIT, 1.0, emptyList())
        one(PracticeMode.TEMPO, 1.0, listOf(Triple(0, 0, 3), Triple(4, 4, 0), Triple(3, 4, 0)))
        // 弹错的音都落在没有音要弹的小节里：没有哪个小节值得单独练
        for (speed in listOf(0.5, 0.9)) for (mode in listOf(PracticeMode.TEMPO, PracticeMode.WAIT)) one(mode, speed, listOf(Triple(0, 0, 2), Triple(4, 4, 0)))
        return out
    }

    private fun plans(): List<JsonElement> {
        val ids = Lessons.all.map { it.id }
        val dones = listOf(emptyList(), listOf("start-1"), ids.take(5), ids.take(8), ids.drop(ids.indexOf("staff-1")), ids.dropLast(1), ids)
        val learneds = listOf(
            emptyList(), listOf(Learned("right-3", 90, 0), Learned("staff-1", 99, 0), Learned("keys-1", 99, 1)), listOf(Learned("start-1", 60, 4), Learned("keys-2", 97, 1), Learned("keys-3", 84, 3)),
            listOf(Learned("不存在", 1, 0), Learned("both-1", 98, 0), Learned("both-2", 100, 0), Learned("left-1", 0, 5)),
        )
        val pieces = listOf(Triple("mary", "玛丽有只小羊羔", "跟拍 60%"), Triple("own-1", "自己的曲子", "第 2 段 · 右手"), Triple("ode", "欢乐颂", "整首 70%"))
        val out = ArrayList<JsonElement>()
        var k = 0
        for (level in Level.entries) for (minutes in listOf(5, 9, 10, 15, 20, 30, 60)) for (done in dones) {
            val today = 98L + k % 7
            val learned = learneds[k % learneds.size]
            val p = pieces.take((k / 2) % 4)
            k++
            // 每三组里有一组在学课包
            val courses = if (k % 3 == 0) listOf(CourseNext("c:1", "第 1 条", "课包甲"), CourseNext("d:2", "第 2 条", "课包乙")) else emptyList()
            val plan = DailyPlan.build(level, minutes, today, done.toSet(), learned, p, courses) { id -> if (id == "不存在") null else Lessons.find(id)?.title }
            out.add(obj("courses" to courses.map { arr(it.lesson, it.title, it.course) }, "level" to level, "minutes" to minutes, "today" to today, "done" to done.size.let { n -> if (done == ids.take(n)) n else -n }, "learned" to learned.map { arr(it.lesson, it.day, it.round) },
                "pieces" to p.map { arr(it.first, it.second, it.third) }, "plan" to plan.map { arr(it.kind, it.target, it.title, it.reason, it.minutes, it.key) },
                "next" to DailyPlan.nextLessons(level, done.toSet()).take(3).map { it.id }))
        }
        return out
    }

    @Test fun logic() {
        val ids = Lessons.all.map { it.id }
        val chords = ArrayList<JsonElement>()
        for (mask in 0 until 4096) if (mask and 1 == 1 && Integer.bitCount(mask) in 2..6) for (bass in listOf(48, 55, 70)) {
            val keys = (0 until 12).filter { mask shr it and 1 == 1 }.map { bass + it }
            ChordNames.of(keys)?.let { chords.add(arr(bass, mask, it)) }
        }
        val streams = listOf(
            listOf(listOf(0xFE, 0x90, 60, 0xF8, 100, 64, 90), listOf(60, 0), listOf(0xF0, 1, 2, 3, 0xF7, 0xB0, 64, 127, 64, 0, 0xC0, 5, 0x80, 64, 0)),
            listOf(listOf(1, 2, 0x91, 60), listOf(10, 61, 0, 0xD3, 5, 6, 0xE0, 1, 2, 0xB1, 7, 100, 64, 63, 64, 64), listOf(0xF1, 60, 60, 0x95, 0xF0, 60, 60, 0x82, 60, 64)),
        ).map { packets ->
            val log = ArrayList<JsonElement>()
            val m = MidiStream(object : MidiStream.Sink {
                override fun noteOn(midi: Int, velocity: Int) { log.add(arr("on", midi, velocity)) }
                override fun noteOff(midi: Int) { log.add(arr("off", midi)) }
                override fun sustain(down: Boolean) { log.add(arr("pedal", flag(down))) }
            })
            for (p in packets) ByteArray(p.size) { p[it].toByte() }.let { m.feed(it, 0, it.size) }
            obj("packets" to packets, "log" to log)
        }
        val deltas = listOf(
            listOf(38.0, 45.0, 41.0, 36.0, 44.0, 39.0, 42.0, 300.0), listOf(-30.0, -25.0, -28.0, -31.0, -27.0, -29.0), listOf(-150.0, 180.0, 20.0, -90.0, 130.0, 60.0), listOf(20.0, 22.0),
            listOf(190.0, 200.0, 210.0, 205.0, 195.0, 230.0), listOf(42.5, 42.5, 42.5, 42.5, 42.5, 42.5), listOf(10.0, 12.0, 95.0, 11.0, 90.0, 13.0, 14.0),
        )
        // 展开次序：小节数和要改的字段
        fun order(n: Int, edit: (List<Measure>) -> Unit): JsonElement {
            val ms = List(n) { Measure(it, it * TPQ * 4, TPQ * 4, 4, 4, 0) }
            edit(ms)
            return obj("measures" to ms.map { m -> arr(flag(m.startRepeat), m.endRepeat, m.endings.sorted(), flag(m.segno), flag(m.coda), flag(m.toCoda), flag(m.fine), m.jump?.let { arr(flag(it.toSegno), it.until, flag(it.playRepeats)) }) },
                "order" to RepeatExpander.expand(ms))
        }
        val r = Random(99)
        val orders = listOf(
            order(3) { it[1].endRepeat = 2 }, order(4) { it[1].startRepeat = true; it[2].endRepeat = 2 }, order(2) { it[0].endRepeat = 3 },
            order(4) { it[1].endings = setOf(1); it[1].endRepeat = 2; it[2].endings = setOf(2) },
            order(3) { it[1].fine = true; it[2].jump = Jump("", false, JumpUntil.FINE, false) },
            order(5) { it[1].segno = true; it[2].toCoda = true; it[4].coda = true; it[3].jump = Jump("", true, JumpUntil.CODA, false) },
        ) + List(300) {
            order(3 + r.nextInt(8)) { ms ->
                for (m in ms) {
                    if (r.nextInt(6) == 0) m.startRepeat = true
                    if (r.nextInt(4) == 0) m.endRepeat = 2 + r.nextInt(2)
                    if (r.nextInt(4) == 0) m.endings = setOf(1 + r.nextInt(2)) + if (r.nextInt(4) == 0) setOf(3) else emptySet()
                    if (r.nextInt(10) == 0) m.segno = true
                    if (r.nextInt(10) == 0) m.coda = true
                    if (r.nextInt(10) == 0) m.toCoda = true
                    if (r.nextInt(10) == 0) m.fine = true
                    if (r.nextInt(8) == 0) m.jump = Jump("", r.nextBoolean(), JumpUntil.entries[r.nextInt(3)], r.nextBoolean())
                }
            }
        }
        val sets = listOf(emptyList(), ids.take(5), ids.take(ids.indexOf("both-1") + 1), ids.take(ids.indexOf("both-2") + 1), ids)
        write("docs/practice-vectors/logic.json", buildString {
            append("{\n")
            listOf(
                "advice" to advice(), "plans" to plans(), "orders" to orders, "chords" to chords, "streams" to streams,
                "latency" to deltas.map { obj("deltas" to it, "value" to latencyFrom(it)) },
                "due" to (0..5).flatMap { round -> (0..40).map { arr(round, it, flag(DailyPlan.due(Learned("x", 10, round), 10L + it))) } },
                "names" to (0..127).map { arr(it, ChordNames.pitchName(it), Naming.LETTER.of(it), Naming.SOLFEGE.of(it)) },
                "spelling" to (-7..7).flatMap { f -> (21..108 step 1).map { m -> guessTpc(m, f).let { t -> spell(m, t).let { arr(f, m, t, it.step.toString(), it.alter, it.octave) } } } },
                "recommended" to Level.entries.flatMap { l -> sets.map { d -> obj("level" to l, "done" to d.size, "songs" to Songs.recommended(d.toSet(), setOf("mary", "ode"), l).map { it.id }) } },
                "levels" to Level.entries.map { arr(it, it.label, it.note, it.firstLesson) }, "namings" to Naming.entries.map { arr(it, it.label) },
                "stages" to Stage.Kind.entries.map { arr(it, it.label, it.tip) }, "nextLesson" to (ids + "没有").map { arr(it, Lessons.next(it)?.id) },
                "clefs" to listOf("G", "0", "G8va", "G8vbo", "G15ma", "G15mb", "F", "4", "F_8va", "F8vb", "F15mb", "C1", "C3", "C4", "F_B", "PERC").map { Clef.ofMuseScore(it).let { c -> arr(it, c, c.sign, c.line, c.octave) } },
            ).joinTo(this, ",\n") { (k, v) -> "\"$k\": " + if (k in setOf("advice", "plans", "streams")) lines(v).trimEnd() else json(v).toString() }
            append("\n}\n")
        })
    }
}

/** 自己编的小样，尽量把各种记号都用上一遍；不含任何真实曲谱。 */
private object DesktopSamples {
    fun minimal(title: String) = """<?xml version="1.0" encoding="UTF-8"?>
<museScore version="3.02"><Score><Division>480</Division><metaTag name="workTitle">$title</metaTag><metaTag name="composer">乙</metaTag><Part><Staff id="1"/><trackName>Piano</trackName></Part>
<Staff id="1"><Measure><voice><TimeSig><sigN>2</sigN><sigD>4</sigD></TimeSig><Chord><durationType>quarter</durationType><Note><pitch>60</pitch><tpc>14</tpc></Note></Chord><Rest><durationType>quarter</durationType></Rest></voice></Measure></Staff></Score></museScore>"""

    private fun note(midi: Int, extra: String = "") = "<Note>$extra<pitch>$midi</pitch>${if (midi % 5 == 0) "" else "<tpc>${guessTpc(midi, 2)}</tpc>"}</Note>"
    private fun chord(type: String, vararg midi: Int, extra: String = "", dots: Int = 0) =
        "<Chord>${if (dots > 0) "<dots>$dots</dots>" else ""}<durationType>$type</durationType>$extra${midi.joinToString("") { note(it) }}</Chord>"
    private fun rest(type: String, extra: String = "") = "<Rest>$extra<durationType>$type</durationType></Rest>"
    private const val WHOLE = "<Rest><durationType>measure</durationType><duration>4/4</duration></Rest>"
    private const val WHOLE3 = "<Rest><durationType>measure</durationType><duration>3/4</duration></Rest>"
    private fun next(type: String, body: String, measures: Int = 0, fractions: String? = null) =
        "<Spanner type=\"$type\"><$type>$body</$type><next><location>${if (measures != 0) "<measures>$measures</measures>" else ""}${fractions?.let { "<fractions>$it</fractions>" } ?: ""}</location></next></Spanner>"
    private fun prev(type: String, measures: Int = 0) = "<Spanner type=\"$type\"><prev><location><measures>${-measures}</measures></location></prev></Spanner>"

    /** 4.x：两件乐器，钢琴在后；弱起、两个房子、D.S. al Coda、连音套连音、震音、倚音、八度记号、踏板重叠、换拍号。 */
    val modern: String = run {
        val violin = listOf(
            "<Measure len=\"1/4\"><irregular/><voice><KeySig><concertKey>2</concertKey></KeySig><TimeSig><sigN>4</sigN><sigD>4</sigD></TimeSig><Tempo><tempo>1.6</tempo><text>Allegro  <sym>x</sym>\n moderato</text></Tempo>${rest("quarter")}</voice></Measure>",
            "<Measure><startRepeat/><voice>$WHOLE</voice></Measure>",
            "<Measure><endRepeat>2</endRepeat><voice>${next("Volta", "<endings>1</endings>", 1)}$WHOLE<BarLine><subtype>end-repeat</subtype></BarLine></voice></Measure>",
            "<Measure><voice>${prev("Volta", 1)}${next("Volta", "<endings>2, 3</endings>", 1)}<Tempo><tempo>1.3333335</tempo><text>♩ = 80</text></Tempo>$WHOLE<BarLine><subtype>double</subtype></BarLine></voice></Measure>",
            "<Measure><Marker><label>segno</label></Marker><voice><TimeSig><sigN>3</sigN><sigD>4</sigD></TimeSig><KeySig><concertKey>-3</concertKey></KeySig>${chord("half", 74, dots = 1)}</voice></Measure>",
            "<Measure><Marker><label>coda</label></Marker><voice><location><fractions>1/4</fractions></location><Tempo><tempo>2.0500012</tempo></Tempo>$WHOLE3</voice></Measure>",
            "<Measure><Jump><text>D.S. al Coda</text><jumpTo>segno</jumpTo><playUntil>coda</playUntil><continueAt>codab</continueAt></Jump><voice>$WHOLE3</voice></Measure>",
            "<Measure><Marker><label>codab</label></Marker><voice>$WHOLE3</voice></Measure>",
            "<Measure><voice><TimeSig><sigN>6</sigN><sigD>8</sigD></TimeSig>${rest("half", "<dots>1</dots>")}</voice></Measure>",
        )
        val right = listOf(
            "<Measure len=\"1/4\"><irregular/><voice><Dynamic><subtype>mf</subtype></Dynamic><Chord><durationType>quarter</durationType><Lyrics><text>啦&lt;</text></Lyrics><Lyrics><no>1</no><text>la</text></Lyrics>${note(71, "<Fingering><text>x</text></Fingering><Fingering><text>3</text></Fingering>")}</Chord></voice></Measure>",
            "<Measure><voice>${next("HairPin", "<subtype>0</subtype>", 0, "1/2")}<Tuplet><normalNotes>2</normalNotes><actualNotes>3</actualNotes></Tuplet>" +
                chord("eighth", 74, extra = "<Articulation><subtype>articStaccatoAbove</subtype></Articulation>" + next("Slur", "", 1, "-1/4")) + chord("eighth", 76) + "<Tuplet><normalNotes>2</normalNotes><actualNotes>3</actualNotes></Tuplet>" +
                chord("16th", 78) + chord("16th", 79) + chord("16th", 81) + "<endTuplet/><endTuplet/>" + chord("eighth", 80, extra = "<acciaccatura/>") + chord("16th", 82, extra = "<grace16/>") +
                chord("quarter", 81, 86, extra = "<Articulation><subtype>articAccentAbove</subtype></Articulation><Articulation><subtype>articTenutoAbove</subtype></Articulation><Ornament><subtype>ornamentTrill</subtype></Ornament>") +
                chord("quarter", 79, extra = "<Articulation><subtype>staccatissimo</subtype></Articulation><StemDirection>down</StemDirection>") + chord("quarter", 78, extra = "<Arpeggio><subtype>0</subtype></Arpeggio>") + "</voice>" +
                "<voice><location><fractions>1/2</fractions></location><StaffText><text>轻声</text></StaffText>" + chord("half", 69, 62) + "</voice></Measure>",
            "<Measure><voice><Harmony><root>16</root><name>m7</name><base>21</base></Harmony>" + next("Ottava", "<subtype>8va</subtype>", 1) +
                "<Chord><durationType>half</durationType><Tremolo><subtype>c16</subtype></Tremolo>${note(74)}</Chord><Chord><durationType>half</durationType>${note(78)}</Chord>" +
                "<Chord><durationType>quarter</durationType><Tremolo><subtype>r32</subtype></Tremolo>${note(76)}</Chord><Fermata><subtype>fermataAbove</subtype></Fermata>" +
                "<Chord><durationType>quarter</durationType>${note(77, "<Accidental><subtype>accidentalNatural</subtype></Accidental><Spanner type=\"Tie\"><Tie/><next><location><measures>1</measures><fractions>-3/4</fractions></location></next></Spanner>")}</Chord></voice></Measure>",
            "<Measure><voice><Chord><durationType>eighth</durationType>${note(77, "<Spanner type=\"Tie\"><prev><location/></prev></Spanner>")}</Chord>" + chord("eighth", 74) + chord("16th", 75, extra = "<BeamMode>begin</BeamMode>") + chord("16th", 76, extra = "<BeamMode>mid</BeamMode>") +
                chord("16th", 78) + chord("16th", 79, extra = "<BeamMode>end</BeamMode>") + "<Clef><concertClefType>F</concertClefType><transposingClefType>F</transposingClefType></Clef>" +
                chord("eighth", 60, extra = "<BeamMode>no</BeamMode>") + chord("eighth", 62, extra = "<StemDirection>up</StemDirection><staffMove>1</staffMove>") + "<Clef><concertClefType>G8va</concertClefType></Clef>" + chord("quarter", 61, 66, 70) + "</voice></Measure>",
            "<Measure><voice><Dynamic><subtype>sfz</subtype><velocity>101</velocity></Dynamic><Dynamic><subtype>Unknown</subtype></Dynamic>${chord("eighth", 75)}${chord("eighth", 77)}${chord("eighth", 79)}${chord("eighth", 80)}${chord("quarter", 82)}</voice></Measure>",
            "<Measure><voice>" + chord("quarter", 82, extra = "<Articulation><subtype>articMarcatoAbove</subtype></Articulation>", dots = 1) + chord("eighth", 80) +
                "<Chord><durationType>quarter</durationType>${note(79, "<play>0</play>")}${note(75)}</Chord></voice></Measure>",
            "<Measure><voice><MeasureRepeat><durationType>measure</durationType><duration>3/4</duration><subtype>1</subtype></MeasureRepeat></voice></Measure>",
            "<Measure><voice><Dynamic><subtype>pp</subtype></Dynamic>${next("HairPin", "<subtype>1</subtype>", 1)}${chord("half", 72, 75, 79, 84, dots = 1)}</voice></Measure>",
            "<Measure><voice>${chord("eighth", 75)}${chord("eighth", 77)}${chord("eighth", 79)}${chord("quarter", 80, dots = 1)}</voice></Measure>",
        )
        val left = listOf(
            "<Measure len=\"1/4\"><irregular/><voice>${rest("quarter")}</voice></Measure>",
            "<Measure><voice>${next("Pedal", "", 1, "1/8")}" + chord("eighth", 38) + chord("eighth", 45) + chord("eighth", 50) + chord("eighth", 54) + "<Dynamic><subtype>p</subtype></Dynamic>" + chord("half", 38, 50) + "</voice></Measure>",
            "<Measure><voice>${prev("Pedal", 1)}${next("Pedal", "", 1)}" + chord("whole", 40, 47, 52) + "</voice></Measure>",
            "<Measure><voice>" + chord("half", 43, 50) + chord("quarter", 45) + rest("quarter") + "</voice></Measure>",
            "<Measure><voice>" + next("Ottava", "<subtype>8vb</subtype>", 1) + chord("quarter", 51) + chord("quarter", 55, 58) + chord("quarter", 55, 58) + "</voice></Measure>",
            "<Measure><voice>" + chord("quarter", 48) + chord("quarter", 56, 60) + chord("quarter", 56, 60) + "</voice></Measure>",
            "<Measure><voice>" + chord("half", 46, dots = 1) + "</voice></Measure>",
            "<Measure><voice>" + chord("half", 36, 48, dots = 1) + "</voice></Measure>",
            "<Measure><voice>" + chord("quarter", 39, dots = 1) + chord("quarter", 46, dots = 1) + "</voice></Measure>",
        )
        """<?xml version="1.0" encoding="UTF-8"?>
<museScore version="4.20">
  <Score>
    <Division>480</Division>
    <metaTag name="composer"></metaTag>
    <metaTag name="workTitle"> </metaTag>
    <Part id="1"><Staff id="1"/><trackName>Violin</trackName><Instrument id="violin"><longName>小提琴</longName><instrumentId>strings.violin</instrumentId></Instrument></Part>
    <Part id="2"><Staff id="2"/><Staff id="3"><defaultClef>F</defaultClef></Staff><trackName> </trackName><Instrument id="piano"><longName>Piano</longName><clef staff="2">F</clef></Instrument></Part>
    <Staff id="1"><VBox><Text><style>title</style><text>新格式 &amp; 测试</text></Text><Text><style>Composer</style><text>作者<b>甲</b></text></Text></VBox>${violin.joinToString("\n")}</Staff>
    <Staff id="2">${right.joinToString("\n")}</Staff>
    <Staff id="3">${left.joinToString("\n")}</Staff>
  </Score>
</museScore>"""
    }

    /** 2.x：绝对位置、声部编号、按编号配对的连音和连线，同一个音上起好几条连线。 */
    val legacy: String = run {
        fun c(type: String, midi: Int, extra: String = "", inner: String = "", track: Int = 0) =
            "<Chord>${if (track > 0) "<track>$track</track>" else ""}$extra<durationType>$type</durationType>${note(midi, inner)}</Chord>"
        val right = listOf(
            "<Measure number=\"1\"><KeySig><accidental>-1</accidental></KeySig><TimeSig><sigN>4</sigN><sigD>4</sigD></TimeSig><Tempo><tempo>1.5</tempo><text>慢板</text></Tempo><HairPin id=\"9\"><subtype>1</subtype></HairPin>" +
                "<Tuplet id=\"1\"><normalNotes>2</normalNotes><actualNotes>3</actualNotes><baseNote>eighth</baseNote></Tuplet>" +
                c("eighth", 72, "<Tuplet>1</Tuplet><Beam>1</Beam><Slur type=\"start\" id=\"2\"/><Slur type=\"start\" id=\"17\"/><Slur type=\"start\" id=\"100\"/><Slur type=\"start\" id=\"BB\"/><Slur type=\"start\" id=\"Aa\"/>") +
                c("eighth", 74, "<Tuplet>1</Tuplet><Beam>1</Beam>") + c("eighth", 76, "<Tuplet>1</Tuplet><Beam>1</Beam><Slur type=\"stop\" id=\"100\"/>") +
                c("quarter", 77, "<Slur type=\"stop\" id=\"2\"/><Slur type=\"start\" id=\"3\"/>") + "<endSpanner id=\"9\"/>" + c("eighth", 79, "<Beam>2</Beam><Slur type=\"stop\" id=\"17\"/>") + c("eighth", 81, "<Beam>2</Beam>", "<Tie id=\"5\"/>") + c("quarter", 81, "<Slur type=\"stop\" id=\"BB\"/>", "<endSpanner id=\"5\"/>") +
                "<tick>0</tick>" + "<Rest><track>1</track><durationType>half</durationType></Rest>" + c("half", 65, "<Slur type=\"stop\" id=\"Aa\"/>", track = 1) + "</Measure>",
            "<Measure number=\"2\"><Volta id=\"7\"><endings>1</endings></Volta><Dynamic><subtype>ff</subtype></Dynamic>" + c("half", 70, "<Slur type=\"stop\" id=\"3\"/>") + "<Ottava id=\"11\"><subtype>2</subtype></Ottava>" + c("quarter", 69, "<appoggiatura/>") + c("half", 67) +
                "<endSpanner id=\"11\"/><endSpanner id=\"7\"/><BarLine><subtype>end-repeat</subtype></BarLine></Measure>",
            "<Measure number=\"3\"><Volta id=\"8\"><endings>2</endings></Volta>" + "<RepeatMeasure><durationType>measure</durationType></RepeatMeasure>" + "<endSpanner id=\"8\"/></Measure>",
            "<Measure number=\"4\"><Clef><subtype>F8vb</subtype></Clef>" + c("quarter", 41, "<Articulation><subtype>fermata</subtype></Articulation><Articulation><subtype>portato</subtype></Articulation>") + "<Rest><dots>1</dots><durationType>half</durationType></Rest><BarLine><subtype>end</subtype></BarLine></Measure>",
        )
        val left = listOf(
            "<Measure number=\"1\"><Pedal id=\"20\"/>" + c("whole", 41) + "</Measure>",
            "<Measure number=\"2\"><endSpanner id=\"20\"/><Pedal id=\"21\"/>" + c("half", 46) + c("half", 48) + "</Measure>",
            "<Measure number=\"3\"><endSpanner id=\"21\"/>" + c("whole", 48) + "</Measure>",
            "<Measure number=\"4\">" + c("quarter", 41, "<Tremolo><subtype>r8</subtype></Tremolo>") + "<Rest><dots>1</dots><durationType>half</durationType></Rest></Measure>",
        )
        """<?xml version="1.0" encoding="UTF-8"?>
<museScore version="2.06"><Score><Division>480</Division><Part><Staff id="1"/><Staff id="2"/><trackName></trackName><Instrument><trackName>大键琴 Harpsichord</trackName><clef staff="2">F</clef></Instrument></Part>
<Staff id="1">${right.joinToString("")}</Staff><Staff id="2">${left.joinToString("")}</Staff></Score></museScore>"""
    }

    /** 各种装饰音（带多根手指、自带升降号、后面跟倚音、跨小节）、渐强渐弱（有终点、没终点、只写字）、踏板、偏移、画在另一行谱上的音。 */
    val expression: String get() {
        fun n(p: String, dur: Int, type: String, more: String = "", staff: Int = 1, voice: Int = 1, pre: String = "", mid: String = "") =
            "<note>$pre<pitch><step>${p[0]}</step>${when { '#' in p -> "<alter>1</alter>"; 'b' in p -> "<alter>-1</alter>"; else -> "" }}<octave>${p.last()}</octave></pitch>${if (dur > 0) "<duration>$dur</duration>" else ""}$mid<voice>$voice</voice><type>$type</type><staff>$staff</staff>$more</note>"
        fun dir(body: String, staff: Int = 1, more: String = "") = "<direction><direction-type>$body</direction-type>$more<staff>$staff</staff></direction>"
        fun o(mark: String, fingers: String = "") = "<notations><ornaments>$mark</ornaments>${if (fingers.isEmpty()) "" else "<technical>${fingers.map { "<fingering>$it</fingering>" }.joinToString("")}</technical>"}</notations>"
        val back = "<backup><duration>16</duration></backup>"; val g = "<grace/>"
        val low = n("C3", 8, "half", staff = 2, voice = 5) + n("G4", 8, "half", voice = 5)
        val bars = listOf(
            dir("<dynamics><p/></dynamics>") + dir("<wedge type=\"crescendo\" number=\"1\"/>") + n("F5", 4, "quarter") + n("E5", 4, "quarter", o("<trill-mark/>", "23")) + n("C5", 4, "quarter", o("<inverted-mordent/>", "342")) + n("B4", 4, "quarter", o("<mordent/>")) + dir("<wedge type=\"stop\" number=\"1\"/>") + back + dir("<pedal type=\"start\"/>", 2) + low,
            dir("<dynamics><f/></dynamics>") + n("G5", 8, "half", o("<turn/>")) + n("B5", 8, "half", o("<trill-mark/><accidental-mark>sharp</accidental-mark>")) + back + dir("<pedal type=\"change\"/>", 2) + low,
            n("A5", 0, "16th", pre = g) + n("B5", 0, "16th", pre = g) + n("C6", 8, "half") + n("D5", 8, "half", o("<trill-mark/>"), mid = "<tie type=\"start\"/>") + back + n("C3", 16, "whole", o("<trill-mark/>", "5"), staff = 2, voice = 5),
            n("D5", 8, "half", mid = "<tie type=\"stop\"/>") + dir("<wedge type=\"diminuendo\"/>", more = "<offset>-2</offset>") + n("E5", 8, "half", "<notations><ornaments><trill-mark/></ornaments><articulations><staccato/></articulations></notations>") + dir("<wedge type=\"stop\"/>") + back + low + dir("<pedal type=\"stop\"/>", 2),
            dir("<words>Poco a poco cresc.</words>") + (1..4).joinToString("") { n("C5", 4, "quarter") } + back + low,
            (1..4).joinToString("") { n("D5", 4, "quarter") } + dir("<dynamics><mf/></dynamics>", 2) + back + low,
            dir("<words>dim.</words>", 2) + n("E5", 4, "quarter") + "<note><chord/><pitch><step>G</step><octave>5</octave></pitch><duration>4</duration><voice>1</voice><type>quarter</type><staff>1</staff>${o("<trill-mark/>")}</note>" + n("C5", 12, "half") + back + n("C3", 16, "whole", staff = 2, voice = 5),
        )
        return "<score-partwise version=\"4.0\"><part-list><score-part id=\"P1\"><part-name>Piano</part-name></score-part></part-list><part id=\"P1\">" + bars.mapIndexed { i, b ->
            "<measure number=\"${i + 1}\">${if (i == 0) "<attributes><divisions>4</divisions><key><fifths>1</fifths></key><time><beats>4</beats><beat-type>4</beat-type></time><staves>2</staves></attributes><sound tempo=\"72\"/>" else ""}$b</measure>" }.joinToString("") + "</part></score-partwise>"
    }

    /** 两件乐器；和弦、倒退与前进、房子、重复或不规范的 id、注释、CDATA、文档类型声明、只有节拍器记号没有速度值。 */
    val musicXml = """<?xml version="1.0" encoding="UTF-8" standalone="no"?>
<!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd" [<!ENTITY who "丙">]>
<!-- 开头的注释 -->
<score-partwise version="4.0">
  <movement-title>记谱 &amp; <![CDATA[<测试>]]></movement-title>
  <identification><creator type="lyricist">词</creator><creator type="composer">作者 &who; </creator></identification>
  <credit page="1"><credit-words default-x="1" align="left">&#9;页眉"引号"</credit-words></credit>
  <part-list>
    <score-part id="P1"><part-name>Flute</part-name></score-part>
    <part-group type="start" number="1"/>
    <score-part id="P2"><part-name>Klavier</part-name><part-abbreviation>Kl.</part-abbreviation><!-- 说明 --></score-part>
  </part-list>
  <part id="P1"><measure number="1"><attributes><divisions>2</divisions><time><beats>3+2</beats><beat-type>8</beat-type></time></attributes><note id="x1"><pitch><step>C</step><octave>5</octave></pitch><duration>5</duration></note></measure></part>
  <part id="P2">
    <measure number="0" implicit="yes">
      <attributes><divisions>6</divisions><key><fifths>-2</fifths></key><time><beats>4</beats><beat-type>4</beat-type></time><staves>2</staves><clef number="1"><sign>G</sign><line>2</line></clef><clef number="2"><sign>F</sign><line>4</line></clef></attributes>
      <direction placement="above"><direction-type><metronome><beat-unit>eighth</beat-unit><beat-unit-dot/><per-minute>120.5</per-minute></metronome></direction-type></direction>
      <direction><direction-type><dynamics><p/></dynamics></direction-type><staff>2</staff></direction>
      <note id="n0" default-x="10"><pitch><step>B</step><alter>-1</alter><octave>4</octave></pitch><duration>6</duration><voice>1</voice><type>quarter</type><staff>1</staff></note>
    </measure>
    <measure number="1">
      <barline location="left"><repeat direction="forward"/></barline>
      <note id="n0"><pitch><step>D</step><octave>5</octave></pitch><duration>6</duration><voice>1</voice><type>quarter</type><staff>1</staff><notations><technical><fingering>2</fingering></technical><articulations><staccato/><accent/></articulations></notations><lyric><text>词</text></lyric></note>
      <note id="keep-1"><chord/><pitch><step>F</step><octave>5</octave></pitch><duration>6</duration><voice>1</voice><type>quarter</type><staff>1</staff></note>
      <note id="7bad"><grace slash="yes"/><pitch><step>E</step><alter>-1</alter><octave>5</octave></pitch><voice>1</voice><type>eighth</type><staff>1</staff></note>
      <note><pitch><step>G</step><octave>5</octave></pitch><duration>12</duration><tie type="start"/><voice>1</voice><type>half</type><staff>1</staff><lyric><text>长</text></lyric></note>
      <note><rest/><duration>2</duration><voice>1</voice><type>eighth</type><staff>1</staff></note>
      <note><unpitched/><duration>2</duration><voice>1</voice><type>eighth</type><staff>1</staff></note>
      <note><pitch><step>A</step><octave>5</octave></pitch><duration>2</duration><voice>1</voice><type>eighth</type><staff>1</staff><notations><fermata/></notations></note>
      <backup><duration>24</duration></backup>
      <note id="keep-1"><pitch><step>B</step><alter>-1</alter><octave>2</octave></pitch><duration>12</duration><voice>5</voice><type>half</type><staff>2</staff></note>
      <forward><duration>6</duration></forward>
      <direction><direction-type><words>rit.</words></direction-type><sound tempo="66"/></direction>
      <note id="low"><pitch><step>F</step><octave>3</octave></pitch><duration>6</duration><voice>5</voice><type>quarter</type><staff>2</staff></note>
    </measure>
    <measure number="2">
      <barline location="left"><ending number="1" type="start"/></barline>
      <note><pitch><step>G</step><octave>5</octave></pitch><duration>24</duration><tie type="stop"/><voice>1</voice><type>whole</type><staff>1</staff></note>
      <barline location="right"><ending number="1" type="stop"/><repeat direction="backward" times="3"/></barline>
    </measure>
    <measure number="3">
      <barline location="left"><ending number="2, 3" type="start"/></barline>
      <direction><direction-type><segno/></direction-type></direction>
      <note><pitch><step>C</step><alter>1</alter><octave>4</octave></pitch><duration>18</duration><voice>1</voice><type>half</type><dot/><staff>1</staff></note>
      <direction><direction-type><words>To Coda</words></direction-type><sound tocoda="coda"/></direction>
      <barline location="right"><ending number="2, 3" type="discontinue"/></barline>
    </measure>
    <measure number="X1" implicit="yes">
      <note><pitch><step>E</step><octave>4</octave></pitch><duration>12</duration><voice>1</voice><type>half</type><staff>1</staff></note>
      <direction><direction-type><words>D.S.</words></direction-type><sound dalsegno="segno"/></direction>
    </measure>
    <measure number="4">
      <direction><direction-type><coda/></direction-type></direction>
      <note><pitch><step>H</step><octave>4</octave></pitch><duration>24</duration><voice>1</voice><type>whole</type><staff>1</staff></note>
    </measure>
  </part>
</score-partwise>"""

    // ---- MIDI ----

    fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun u32(v: Int) = bytes(v ushr 24, v ushr 16 and 255, v ushr 8 and 255, v and 255)
    private fun len(v: Int): ByteArray = if (v < 128) bytes(v) else len(v shr 7).also { it[it.size - 1] = (it.last().toInt() or 0x80).toByte() } + bytes(v and 127)
    fun midi(div: Int, tracks: List<ByteArray>) = "MThd".toByteArray() + bytes(0, 0, 0, 6, 0, 1, 0, tracks.size, div shr 8, div and 255) +
        tracks.map { "MTrk".toByteArray() + u32(it.size) + it }.fold(ByteArray(0)) { a, b -> a + b }

    /** 音符：[起点, 长度, 音高]，按时间排好写成一轨。 */
    private fun track(notes: List<Triple<Int, Int, Int>>, head: ByteArray = ByteArray(0), channel: Int = 0): ByteArray {
        val ev = notes.flatMap { (at, long, m) -> listOf(Triple(at, 1, m), Triple(at + long, 0, m)) }.sortedWith(compareBy({ it.first }, { it.second }))
        var out = head
        var now = 0
        for ((at, on, m) in ev) { out += len(at - now) + bytes(0x90 or channel, m, if (on == 1) 70 else 0); now = at }
        return out + bytes(0, 0xFF, 0x2F, 0)
    }

    fun midiSimple() = midi(480, listOf(track(listOf(Triple(0, 480, 60), Triple(480, 160, 64), Triple(640, 160, 65), Triple(800, 160, 67), Triple(0, 960, 48)), bytes(0, 0xFF, 0x51, 3, 0x0F, 0x42, 0x40))))

    /** 两轨，各归一只手；三拍子、中途换速度和拍号，另有一轨打击乐要忽略，还有控制消息和系统消息。 */
    fun midiTwoTracks(): ByteArray {
        val head = bytes(0, 0xFF, 0x58, 4, 3, 2, 24, 8, 0, 0xFF, 0x59, 2, 0xFE, 0, 0, 0xFF, 0x51, 3, 0x07, 0xA1, 0x20, 0, 0xF0, 3, 1, 2, 0xF7, 0, 0xC0, 1, 0, 0xB0, 64, 127)
        val a = (0 until 24).map { Triple(it * 96 + it % 3 * 2, 80 + it % 5 * 20, 72 + it * 7 % 12) } + listOf(Triple(2304, 700, 74), Triple(2304, 700, 77), Triple(3072, 64, 79), Triple(3136, 64, 81), Triple(3200, 64, 83))
        val b = (0 until 9).map { Triple(it * 384 + it % 2 * 5, 300, 50 - it * 5 % 9) } + listOf(Triple(0, 1152, 62))
        val changes = len(1152) + bytes(0xFF, 0x51, 3, 0x05, 0x16, 0x15) + len(1152) + bytes(0xFF, 0x58, 4, 6, 3, 24, 8, 0, 0xFF, 0x2F, 0)
        return midi(192, listOf(changes, track(b, channel = 1), track(a, head), track(listOf(Triple(0, 90, 36)), channel = 9)))
    }

    fun midiRandom(seed: Long): ByteArray {
        val r = Random(seed)
        var at = 0
        val notes = ArrayList<Triple<Int, Int, Int>>()
        repeat(120) {
            at += listOf(0, 40, 80, 120, 120, 240, 240, 480, 700)[r.nextInt(9)] + r.nextInt(9)
            notes.add(Triple(at, 60 + r.nextInt(600), 40 + r.nextInt(45)))
        }
        return midi(480, listOf(track(notes)))
    }
}
