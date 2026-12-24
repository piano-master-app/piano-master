package app.pianomaster.score

import app.pianomaster.score.content.CourseInfo
import app.pianomaster.score.content.CoursePack
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.content.PlayStep
import app.pianomaster.score.content.Songs
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 译文齐不齐：从源代码里找出每一句中文，和译文文件逐句对。缺了、多了都算不通过，并列出来。 */
class LangTest {
    @After fun back() { Lang.use(Lang.SOURCE); Lang.learn("a", emptyMap()) }

    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
    private fun table(path: String) = Json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), File(root, path).readText())
    private fun sources(dir: String) = File(root, dir).walk().filter { it.extension == "kt" && it.name != "Lang.kt" }.sortedBy { it.path }.toList()

    /** 拼出来的文字，源代码里没有整句。 */
    private val joined = setOf("跟拍 {0}%", "整首 {0}%", "第 {0} 段 · {1}")
    /** Mac 发过来的报错，是中文原文。 */
    private val fromMac = setOf(
        "Mac 上没有这个文件",
        "文件传输不完整",
        "这个版本的 Mac 端不支持此操作，请更新",
        "请求不完整",
        "照片没有传完整，请重试",
        "收到的数据太大",
        "对方取消了",
        "找不到识谱引擎，请重新安装 Piano Master",
        "识谱引擎意外退出，请再试一次",
        "这张照片里没有找到五线谱。检查框选的范围和照片方向，再试一次",
        "识别失败：{0}",
    )

    private fun check(name: String, keys: Set<String>, file: String) {
        for (l in Lang.all.keys - Lang.SOURCE) {
            val t = table(file.format(l))
            assertEquals("$name 缺 $l 译文", emptyList<String>(), (keys - t.keys).toList())
            assertEquals("$name 有多余的 $l 译文", emptyList<String>(), (t.keys - keys).toList())
            for ((zh, x) in t) {
                assertTrue("译文是空的：$zh", x.isNotBlank() || zh.isBlank())
                // 弯引号英文也用，不算
                assertTrue("译文里还有中文：$zh → $x", !Lang.hasHan(x.replace("“", "").replace("”", "")))
                val slots = Regex("""\{(\d)[|}]""")
                val a = slots.findAll(zh).map { it.groupValues[1] }.toSet(); val b = slots.findAll(x).map { it.groupValues[1] }.toSet()
                assertEquals("占位对不上：$zh → $x", a, b)
                val formats = Regex("""%[\d.]*[dfs]""")
                assertEquals("格式对不上：$zh → $x", formats.findAll(zh).map { it.value }.toList(), formats.findAll(x).map { it.value }.toList())
            }
        }
    }

    @Test fun contentIsTranslated() = check("课程和逻辑", (sources("score/src/main/kotlin") + sources("sync/src/main/kotlin")).flatMap { KotlinStrings(it.readText()).chinese(false) }.toSet() + joined + fromMac, "score/src/main/resources/lang/content.%s.json")

    @Test fun appIsTranslated() {
        val shared = table("score/src/main/resources/lang/content.en.json").keys
        check("安卓界面", sources("app/src/main/kotlin").flatMap { KotlinStrings(it.readText()).chinese(false) }.toSet() - shared, "app/src/main/resources/lang/app.%s.json")
    }

    /** 界面代码里的中文都要经过 t()；枚举的常量、日志和要存盘的除外。 */
    @Test fun nothingIsLeftUntranslated() {
        val stored = setOf("听一遍", "第 {0} 段 · ")
        val bare = sources("app/src/main/kotlin").flatMap { f -> KotlinStrings(f.readText()).chinese(true).filter { it !in stored }.map { "${f.name}：$it" } }
        assertEquals(emptyList<String>(), bare)
    }

    @Test fun lookup() {
        assertEquals("zh", Lang.pick(listOf("zh-Hans-CN", "en"))); assertEquals("en", Lang.pick(listOf("fr-FR", "de"))); assertEquals("zh", Lang.pick(listOf("ja", "zh_TW")))
        assertEquals("第 3 段 · 右手", t("第 {0} 段 · {1}", 3, "右手"))
        Lang.use("en")
        assertEquals("a\$b\\c", Lang.fill("a{0}c", arrayOf("\$b\\")))
        assertEquals("1 bar, 2 bars", Lang.fill("{0} {0|bar|bars}, {1} {1|bar|bars}", arrayOf(1, 2)))
        // 存盘的、模块抛出的整句，反过来也能翻
        val right = t("右手")
        assertEquals(t("第 {0} 段 · {1}", 3, right), t("第 3 段 · 右手"))
        assertTrue(t("跟拍 60%").let { "60%" in it && !Lang.hasHan(it) })
        assertEquals("My 曲子", t("My 曲子"))
        for (s in Songs.all) assertTrue(s.title, !Lang.hasHan(t(s.title)) && !Lang.hasHan(t(s.composer)))
        for (i in DailyPlan.build(Level.READER, 45, 100, setOf("start-1", "both-1"), listOf(Learned("start-1", 90, 0)), listOf(Triple("ode", "欢乐颂", "第 2 段 · 双手慢合")))) assertTrue("${i.title} / ${i.reason}", !Lang.hasHan(t(i.title)) && !Lang.hasHan(t(i.reason)))
        // 课包自带的译文
        Lang.learn("a", mapOf("en" to mapOf("我的课" to "My lesson")))
        assertEquals("My lesson", t("我的课")); Lang.learn("a", emptyMap()); assertEquals("我的课", t("我的课"))
    }

    /** 课包里的译文：读写都在；原文改掉后，那一句的译文不再写出去；旧版应用不认识这两个字段也能读。 */
    @Test fun packCarriesTranslations() {
        val full = CoursePack.read(CourseSamples.all[0].second)
        val title = full.info.title; val lesson = full.info.units[0].lessons[0]
        val info: CourseInfo = full.info.copy(language = "zh", translations = mapOf("en" to mapOf(title to "Pack", lesson.title to "One", "早就没有的句子" to "gone")))
        val again = CoursePack.read(full.edited(info).write())
        assertEquals("zh", again.info.language); assertEquals(mapOf(title to "Pack", lesson.title to "One"), again.info.translations["en"])
        val changed = again.info.copy(units = again.info.units.map { u -> u.copy(lessons = u.lessons.map { if (it.id == lesson.id) it.copy(title = "改了名") else it }) }, scores = again.info.scores.mapValues { it.value.copy(title = "改了名") })
        assertEquals(mapOf(title to "Pack"), CoursePack.read(again.edited(changed).write()).info.translations["en"])
        assertTrue("translations" !in String(CoursePack(full.info, emptyMap()).let { p -> CoursePack.pretty.encodeToString(CourseInfo.serializer(), p.info).toByteArray() }))
        assertTrue(Lessons.all.any { l -> l.steps.any { it is PlayStep } })
    }
}

/** 从 Kotlin 源代码里取出带中文的字符串；`${…}` 换成 {0}、{1}。跳过注释和写日志的。 */
internal class KotlinStrings(private val s: String) {
    private class Literal(val start: Int, val template: String)
    private val all = ArrayList<Literal>()
    init { code(0, false) }

    /** @param bare 只要没有经过 t() 的 */
    fun chinese(bare: Boolean): List<String> = all.filter { l ->
        val before = s.substring(maxOf(0, l.start - 400), l.start).substringAfterLast('\n')
        Lang.hasHan(l.template) && !LOG.containsMatchIn(before) && (!bare || !T.containsMatchIn(before) && !ENUM.containsMatchIn(before))
    }.map { it.template }

    private fun code(from: Int, nested: Boolean): Int {
        var i = from; var depth = 0
        while (i < s.length) {
            val c = s[i]
            when {
                s.startsWith("//", i) -> i = s.indexOf('\n', i).let { if (it < 0) s.length else it }
                s.startsWith("/*", i) -> i = s.indexOf("*/", i) + 2
                s.startsWith("\"\"\"", i) -> i = s.indexOf("\"\"\"", i + 3) + 3
                c == '"' -> i = string(i)
                c == '\'' -> i += if (s[i + 1] == '\\') 4 else 3
                nested && c == '{' -> { depth++; i++ }
                nested && c == '}' -> { if (depth == 0) return i; depth--; i++ }
                else -> i++
            }
        }
        return i
    }

    private fun string(start: Int): Int {
        val out = StringBuilder(); var i = start + 1; var n = 0
        while (s[i] != '"') when {
            s[i] == '\\' -> { out.append(when (s[i + 1]) { 'n' -> '\n'; else -> s[i + 1] }); i += 2 }
            s.startsWith("\${", i) -> { out.append("{${n++}}"); i = code(i + 2, true) + 1 }
            s[i] == '$' && s[i + 1].isLetter() -> { out.append("{${n++}}"); i++; while (s[i].isLetterOrDigit() || s[i] == '_') i++ }
            else -> out.append(s[i++])
        }
        all.add(Literal(start, out.toString()))
        return i + 1
    }

    private companion object {
        val LOG = Regex("""\bLog\.\w+\([^()]*(\([^()]*\)[^()]*)*$|\berror\($|\b(check|require)\(.*\{ $""")
        val T = Regex("""\bt\($|\bt\(.*(\?: |else )$""")
        /** 枚举常量，译文在取用时查；常量也是。 */
        val ENUM = Regex("""^\s*(private )?enum class |^    [A-Z_]+\(("[^"]*", )?$|^\s*const val |^    [A-Z]+\("""")
    }
}
