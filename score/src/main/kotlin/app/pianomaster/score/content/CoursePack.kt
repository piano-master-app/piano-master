package app.pianomaster.score.content

import app.pianomaster.score.Hand
import app.pianomaster.score.PracticeMode
import app.pianomaster.score.Score
import app.pianomaster.score.ScoreFormatException
import app.pianomaster.score.ScoreImporter
import app.pianomaster.score.Stage
import app.pianomaster.score.Timeline
import app.pianomaster.score.Xml
import app.pianomaster.score.ZipFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import app.pianomaster.score.Lang
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi

/** 课包的内容（course.json）。字段说明见 docs/course-format.md；读取时忽略不认识的字段。 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CourseInfo(
    val format: Int = 1, val id: String, val title: String, val author: String = "", val about: String = "",
    /** 曲谱来源和授权。 */
    val credits: String = "", val generator: String = "",
    val units: List<CourseUnit> = emptyList(), val scores: Map<String, CourseScore> = emptyMap(),
    /** 原文是什么语言，如 zh。 */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val language: String = "",
    /** 译文：语言 → 原文 → 译文。显示时按原文查，见 [app.pianomaster.score.Lang]。 */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val translations: Map<String, Map<String, String>> = emptyMap(),
) {
    /** 会显示出来的全部文字。 */
    fun texts(): Set<String> = buildSet {
        add(title); add(author); add(about); add(credits)
        scores.values.forEach { add(it.title); add(it.composer) }
        fun walk(e: JsonElement) { when (e) { is JsonPrimitive -> if (e.isString) add(e.content); is JsonArray -> e.forEach(::walk); is JsonObject -> e.values.forEach(::walk) } }
        units.forEach { u -> add(u.title); u.lessons.forEach { l -> add(l.title); add(l.goal); l.steps.forEach(::walk) } }
    }
}

@Serializable data class CourseUnit(val title: String = "", val lessons: List<CourseLesson> = emptyList())

/** 步骤保留原始 JSON：编辑时不认识的步骤和字段才不会丢。 */
@Serializable data class CourseLesson(val id: String, val title: String, val goal: String = "", val steps: List<JsonObject> = emptyList()) {
    /** 第一段讲解的文字，编辑用。 */
    val explanation: String get() = steps.firstOrNull { it.text("type") == "info" }?.text("text").orEmpty()

    fun explained(text: String): CourseLesson {
        val i = steps.indexOfFirst { it.text("type") == "info" }
        val key = steps.firstOrNull { it.text("type") == "play" }?.text("score")
        val rest = steps.toMutableList()
        when {
            i < 0 -> if (text.isNotBlank()) rest.add(0, CourseMaker.info(text, key))
            text.isBlank() && listOf("keys", "staff", "checks").all { (steps[i][it] as? JsonArray).isNullOrEmpty() } && steps[i].text("picture") == null -> rest.removeAt(i)
            else -> rest[i] = JsonObject(steps[i] + ("text" to JsonPrimitive(text)))
        }
        return copy(steps = rest)
    }
}

/** @param part 曲谱里的第几个声部 */
@Serializable data class CourseScore(val file: String, val title: String = "", val composer: String = "", val part: Int = 0)

private fun JsonObject.text(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.flag(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
private fun JsonObject.list(k: String): List<JsonElement> = (this[k] as? JsonArray).orEmpty()
private inline fun <reified T : Enum<T>> named(v: String?): T? = enumValues<T>().firstOrNull { it.name == v }

/** 一个课包：课程内容和曲谱。可以在多个线程里同时读取。 */
class CoursePack(val info: CourseInfo, private val files: Map<String, ByteArray>) {
    val id get() = info.id
    val title get() = info.title
    val units: List<LessonUnit> = info.units.map { u -> LessonUnit(u.title, u.lessons.map(::lesson)) }
    val lessons: List<Lesson> = units.flatMap { it.lessons }

    private val sheets = HashMap<String, Score>()

    /** 按曲谱键取曲谱，读过的会留在内存里。 */
    fun sheet(key: String): Score = synchronized(sheets) {
        sheets.getOrPut(key) {
            val s = info.scores[key] ?: bad("找不到曲谱“$key”")
            val data = files[s.file] ?: bad("找不到曲谱“$key”")
            ScoreImporter.import(data, s.file, s.part).let { it.withInfo(s.title.ifBlank { it.title }, s.composer.ifBlank { it.composer }) }
        }
    }

    fun find(lesson: String) = lessons.firstOrNull { it.id == lesson }
    /** 下一课：从最近学的那课往后找没学过的；后面都学完了，再回头补前面的。[touched] 是各课最近学的时间。 */
    fun upNext(done: Set<String>, touched: Map<String, Long>): Lesson? {
        val last = lessons.indices.filter { (touched[lessons[it].id] ?: 0) > 0 }.maxByOrNull { touched.getValue(lessons[it].id) } ?: 0
        return (lessons.drop(last) + lessons.take(last)).firstOrNull { it.id !in done }
    }
    fun next(lesson: String): Lesson? = lessons.getOrNull(lessons.indexOfFirst { it.id == lesson } + 1)

    /** 没有用到的曲谱、原文已经改掉的译文不写。 */
    fun write(): ByteArray {
        val used = info.units.flatMap { it.lessons }.flatMap { l -> l.steps.mapNotNull { it.text("score") } }.toSet()
        val scores = info.scores.filterKeys { it in used }
        val all = linkedMapOf(COURSE to pretty.encodeToString(CourseInfo.serializer(), info.copy(scores = scores).let { i -> i.copy(translations = i.texts().let { all -> i.translations.mapValues { (_, m) -> m.filterKeys { it in all } }.filterValues { it.isNotEmpty() } }) }).toByteArray())
        for (s in scores.values) all[s.file] = files[s.file] ?: bad("找不到曲谱“${s.title}”")
        return ZipFiles.write(MIME, all)
    }

    /** 换成改过的内容；[added] 是新加的曲谱文件。 */
    fun edited(info: CourseInfo, added: Map<String, ByteArray> = emptyMap()) = CoursePack(info, files + added)

    private fun lesson(l: CourseLesson): Lesson {
        val steps = l.steps.mapNotNull(::step)
        val main = l.steps.firstOrNull { it.text("type") == "play" && it.text("score") in info.scores }?.text("score")
        return Lesson("$id:${l.id}", l.title, l.goal, steps, main?.let { "$id:$it" })
    }

    private fun step(o: JsonObject): LessonStep? {
        val key = o.text("score")?.takeIf { it in info.scores }
        val range = o.list("measures").mapNotNull { (it as? JsonPrimitive)?.intOrNull }.takeIf { it.size == 2 && it[0] <= it[1] }?.let { it[0]..it[1] }
        val title = o.text("title").orEmpty(); val text = o.text("text").orEmpty()
        fun notes(k: String) = o.list(k).mapNotNull { (it as? JsonPrimitive)?.intOrNull }.filter { it in KEYS }
        return when (o.text("type")) {
            "info" -> InfoStep(title, text, o.list("keys").mapNotNull { k -> (k as? JsonObject)?.let { KeyHint(it.int("midi")?.takeIf { m -> m in KEYS } ?: return@mapNotNull null, it.text("label").orEmpty(), named<Hand>(it.text("hand")) ?: Hand.RIGHT) } },
                notes("staff"), named<Picture>(o.text("picture")), o.list("checks").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, key?.let { k -> { sheet(k) } }, range)
            "tryKeys" -> TryKeysStep(title, text, (o.int("count") ?: 6).coerceIn(1, 50))
            "findKeys" -> FindKeysStep(title, o.list("prompts").mapNotNull { p -> (p as? JsonObject)?.let { FindKeysStep.Prompt(it.text("text").orEmpty(), it.int("midi")?.takeIf { m -> m in KEYS } ?: return@mapNotNull null, it.flag("anyOctave")) } }).takeIf { it.prompts.isNotEmpty() }
            "readNotes" -> ReadNotesStep(title, notes("pool"), (o.int("count") ?: 10).coerceIn(1, 100), o.flag("hints")).takeIf { it.pool.distinct().size >= 2 }
            "play" -> {
                if (key == null) return null
                PlayStep(title, text, o.list("hands").mapNotNull { named<Hand>((it as? JsonPrimitive)?.contentOrNull) }.toSet().ifEmpty { Hand.entries.toSet() },
                    named<PracticeMode>(o.text("mode")) ?: PracticeMode.WAIT, o.flag("anyPitch"), (o.int("passPercent") ?: 80).coerceIn(0, 100), named<PlayView>(o.text("view")) ?: PlayView.STAFF,
                    ((o["speed"] as? JsonPrimitive)?.doubleOrNull ?: 1.0).takeIf { it.isFinite() }?.coerceIn(0.25, 2.0) ?: 1.0, range) { sheet(key) }
            }
            else -> null
        }
    }

    /** 导入时把每份曲谱读一遍，确认每一步都弹得了。 */
    fun verify() {
        for ((key, s) in info.scores) {
            val name = s.title.ifBlank { key }
            try { sheet(key) } catch (e: ScoreFormatException) { bad("“$name”读不了：${e.message}") } catch (e: Exception) { bad("“$name”读不了") }
        }
        for (l in lessons) for (i in l.steps.filterIsInstance<InfoStep>()) if (i.score != null && i.measures != null && i.score!!().rangeOf(i.measures) == null) bad("“${l.title}”里要讲的小节，曲谱里没有")
        for (l in lessons) for (p in l.steps.filterIsInstance<PlayStep>()) {
            val s = p.score()
            val range = s.rangeOf(p.measures)
            if (p.measures != null && range == null) bad("“${l.title}”里要弹的小节，曲谱里没有")
            val t = Timeline.of(s)
            if (t.notes.none { it.hand in p.hands && (range == null || t.measures[it.measure].written.index in range) }) bad("“${l.title}”的“${p.title}”里没有可以弹的音")
        }
    }

    companion object {
        const val EXTENSION = "pmcourse"
        const val MIME = "application/vnd.pianomaster.course+zip"
        private const val COURSE = "course.json"
        private const val FORMAT = 1
        private const val MAX_LESSONS = 1000
        private val KEYS = 21..108
        private val NAME = Regex("[A-Za-z0-9._-]{1,40}")
        private val UUID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        private val json = Json { ignoreUnknownKeys = true }
        internal val pretty = Json { prettyPrint = true; encodeDefaults = true }

        private fun bad(message: String): Nothing = throw ScoreFormatException(message)

        /** 是不是课包：看内容，不看扩展名。 */
        fun matches(bytes: ByteArray): Boolean {
            if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return false
            var found = false
            runCatching { ZipFiles.each(bytes) { name, _ -> if (name == COURSE) found = true } }
            return found
        }

        fun read(bytes: ByteArray): CoursePack {
            if (bytes.size > ScoreImporter.MAX_BYTES) bad("文件太大")
            val files = HashMap<String, ByteArray>()
            try { ZipFiles.each(bytes) { name, data -> if (name == COURSE || name.startsWith("scores/")) files[name] = data() } }
            catch (e: ScoreFormatException) { throw e } catch (e: Exception) { bad("课包文件不完整") }
            val text = files.remove(COURSE) ?: bad("这不是课包文件")
            val info = try { json.decodeFromString(CourseInfo.serializer(), String(text, Charsets.UTF_8)) } catch (e: Exception) { bad("课包内容读不了") }
            if (info.format > FORMAT) bad("这个课包是用更新的版本做的，请先升级应用")
            if (!UUID.matches(info.id)) bad("课包的编号不对")
            if (info.title.isBlank()) bad("课包没有名称")
            val lessons = info.units.flatMap { it.lessons }
            if (lessons.isEmpty()) bad("课包里没有课")
            if (lessons.size > MAX_LESSONS) bad("课包里的课太多了，最多 $MAX_LESSONS 节")
            if (lessons.any { !NAME.matches(it.id) } || lessons.map { it.id }.toSet().size != lessons.size) bad("课的编号不对或有重复")
            for ((key, s) in info.scores) if (!NAME.matches(key) || s.file !in files) bad("缺少曲谱“${s.title.ifBlank { key }}”")
            return CoursePack(info, files).also { p -> p.lessons.firstOrNull { it.steps.isEmpty() }?.let { bad("“${it.title}”里没有内容") } }
        }
    }
}

/** 由曲谱生成一课：讲解、听、分手、双手、跟拍。 */
object CourseMaker {
    private fun obj(vararg v: Pair<String, JsonElement>) = JsonObject(linkedMapOf(*v))
    private fun s(v: String) = JsonPrimitive(v)

    /** @param key 旁边显示的曲谱 */
    fun info(text: String, key: String?) = JsonObject(obj("type" to s("info"), "title" to s("讲解"), "text" to s(text)) + (if (key == null) emptyMap() else mapOf("score" to s(key))))

    /** @param key 曲谱键，同时用作课的编号 */
    fun lesson(key: String, title: String, goal: String, text: String, score: Score): CourseLesson {
        fun play(kind: Stage.Kind, mode: PracticeMode, hands: Set<Hand>, pass: Int, speed: Double = 1.0) = obj(
            "type" to s("play"), "title" to s(if (mode == PracticeMode.TEMPO) "${kind.label} ${Math.round(speed * 100)}%" else kind.label), "text" to s(kind.tip), "score" to s(key),
            "hands" to JsonArray(hands.sorted().map { s(it.name) }), "mode" to s(mode.name), "speed" to JsonPrimitive(speed), "passPercent" to JsonPrimitive(pass),
        )
        val used = Timeline.of(score).notes.map { it.hand }.toSet()
        val steps = buildList {
            if (text.isNotBlank()) add(info(text, key))
            add(play(Stage.Kind.LISTEN, PracticeMode.LISTEN, used, 0))
            if (used.size == 2) {
                add(play(Stage.Kind.RIGHT, PracticeMode.WAIT, setOf(Hand.RIGHT), 85))
                add(play(Stage.Kind.LEFT, PracticeMode.WAIT, setOf(Hand.LEFT), 85))
                add(play(Stage.Kind.TOGETHER, PracticeMode.WAIT, used, 80))
            } else add(play(Stage.Kind.SINGLE, PracticeMode.WAIT, used, 85))
            add(play(Stage.Kind.SLOW, PracticeMode.TEMPO, used, 75, 0.7))
        }
        return CourseLesson(key, title, goal, steps)
    }

    /** 还没用过的编号：1、2、3…… */
    fun freeKeys(info: CourseInfo): Iterator<String> {
        val used = info.units.flatMap { u -> u.lessons.map { it.id } }.toSet() + info.scores.keys
        return generateSequence(1) { it + 1 }.map(Int::toString).filter { it !in used }.iterator()
    }
}

/** 内置的入门课程，写成课包的样子：导出给别人，也导出给桌面端。 */
object BuiltinCourse {
    const val ID = "3f6b1d52-8a47-4c0e-9d15-7e2c4b9a6f01"
    const val TITLE = "入门课程"

    /** 曲谱键与内容；内容相同的只存一份。 */
    class Scores {
        val names = LinkedHashMap<String, String>()
        val built = LinkedHashMap<String, Score>()

        fun add(name: String, s: Score): String {
            // 排版用的 MusicXML 里没有曲名和作者，补上
            val info = "<work><work-title>${Xml.escape(s.title)}</work-title></work>" +
                if (s.composer.isEmpty()) "" else "<identification><creator type=\"composer\">${Xml.escape(s.composer)}</creator></identification>"
            val head = "<score-partwise version=\"4.0\">"
            check(head in s.engravingXml)
            val xml = s.engravingXml.replaceFirst(head, head + info)
            return names.getOrPut(xml) { check(name !in built); built[name] = s; name }
        }
    }

    fun step(s: LessonStep, name: String, scores: Scores): JsonObject = when (s) {
        is InfoStep -> obj("type" to "info", "title" to s.title, "text" to s.text,
            "keys" to s.keys.map { obj("midi" to it.midi, "label" to it.label, "hand" to it.hand) }, "staff" to s.staff, "picture" to s.picture, "checks" to s.checks)
        is TryKeysStep -> obj("type" to "tryKeys", "title" to s.title, "text" to s.text, "count" to s.count)
        is FindKeysStep -> obj("type" to "findKeys", "title" to s.title, "prompts" to s.prompts.map { obj("text" to it.text, "midi" to it.midi, "anyOctave" to it.anyOctave) })
        is ReadNotesStep -> obj("type" to "readNotes", "title" to s.title, "pool" to s.pool, "count" to s.count, "hints" to s.hints)
        is PlayStep -> obj("type" to "play", "title" to s.title, "text" to s.text, "hands" to s.hands.sorted(), "mode" to s.mode, "anyPitch" to s.anyPitch,
            "passPercent" to s.passPercent, "view" to s.view, "speed" to s.speed, "score" to scores.add(name, s.score()))
    }

    /** 较慢，放在后台线程调用。 */
    fun pack(generator: String): CoursePack {
        val scores = Scores()
        val units = Lessons.units.map { u ->
            CourseUnit(u.title, u.lessons.map { l -> CourseLesson(l.id, l.title, l.goal, l.steps.mapIndexed { i, s -> step(s, "${l.id}-${i + 1}", scores) }) })
        }
        val files = scores.names.entries.associate { (xml, name) -> "scores/$name.musicxml" to xml.toByteArray() }
        val info = CourseInfo(id = ID, title = TITLE, author = "Piano Master", about = "从坐姿和找琴键开始，学到双手合奏、和弦与调。", generator = generator, units = units,
            scores = scores.built.entries.associate { (name, s) -> name to CourseScore("scores/$name.musicxml", s.title, s.composer) })
        val texts = info.texts()
        return CoursePack(info.copy(language = Lang.SOURCE, translations = (Lang.all.keys - Lang.SOURCE).associateWith { l -> Lang.read("content", l).filterKeys { it in texts } }.filterValues { it.isNotEmpty() }), files)
    }

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Enum<*> -> JsonPrimitive(v.name)
        is Iterable<*> -> buildJsonArray { v.forEach { add(json(it)) } }
        else -> error("不支持 $v")
    }
    private fun obj(vararg v: Pair<String, Any?>): JsonObject = buildJsonObject { v.forEach { (k, x) -> put(k, json(x)) } }
}
