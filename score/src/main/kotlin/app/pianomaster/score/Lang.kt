package app.pianomaster.score

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * 界面文字的翻译。代码和数据里一律是中文原文，显示时用 [t] 查表换成别的语言，没有译文就显示原文。
 * 译文在 resources/lang/：`content.<语言>.json` 是课程、曲目和练习逻辑里的文字，与桌面端相同；`app.<语言>.json` 是安卓界面的。
 * 同一个词有两种意思时，在后面加“‖说明”分开，如 `关闭‖选项`；中文里不显示说明。
 * 存盘和同步的数据（每日计划等）不要存译文，否则换了语言、换了设备就对不上。
 */
object Lang {
    const val SOURCE = "zh"
    /** 能选的语言，和它们自己的叫法。加语言：在这里加一项，再加两个译文文件。 */
    val all: Map<String, String> = linkedMapOf(SOURCE to "中文", "en" to "English")

    @Volatile var code = SOURCE
        private set
    @Volatile private var table: Map<String, String> = emptyMap()
    /** 课包自带的译文，按课包编号。 */
    private val packs = ConcurrentHashMap<String, Map<String, Map<String, String>>>()
    @Volatile private var patterns: List<Pattern> = emptyList()
    private val guessed = ConcurrentHashMap<String, String>()

    /** [preferred] 是系统语言，按先后；都不支持时用英文。 */
    fun pick(preferred: List<String>): String = preferred.map { it.lowercase().substringBefore('-').substringBefore('_') }.firstOrNull { it in all } ?: "en"

    fun use(language: String) {
        val next = language.takeIf { it in all } ?: SOURCE
        if (next == code) return
        table = if (next == SOURCE) emptyMap() else read("content", next) + read("app", next)
        patterns = table.entries.filter { "{0}" in it.key }.map { Pattern(it.key, it.value) }.sortedByDescending { it.weight }
        guessed.clear()
        code = next
    }

    /** 登记一个课包的译文：语言 → 原文 → 译文。换成空表就是去掉。 */
    fun learn(pack: String, translations: Map<String, Map<String, String>>) {
        if (translations.isEmpty()) packs.remove(pack) else packs[pack] = translations
        guessed.clear()
    }

    /** 不带 app 的文件时（如单元测试里）当作没有。 */
    fun read(name: String, language: String): Map<String, String> =
        Lang::class.java.getResourceAsStream("/lang/$name.$language.json")?.use { Json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), String(it.readBytes(), Charsets.UTF_8)) } ?: emptyMap()

    internal fun find(text: String): String? = table[text] ?: packs.values.firstNotNullOfOrNull { it[code]?.get(text) }

    /** 已经填好数字和名字的整句（存盘的计划、模块抛出的错误），反过来对上带 {0} 的原文再翻译；填进去的部分也翻译。 */
    internal fun guess(text: String): String = guessed.getOrPut(text) {
        if (guessed.size > 2000) guessed.clear()
        patterns.firstNotNullOfOrNull { it.translate(text) } ?: text
    }

    private class Pattern(source: String, private val target: String) {
        /** 固定的字越多越先试，免得“{0}：{1}”抢在前面。 */
        val weight = SLOT.replace(source, "").length
        private val slots = SLOT.findAll(source).map { it.groupValues[1].toInt() }.toList()
        private val regex = Regex(SLOT.split(source).joinToString("(.+?)") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL)
        fun translate(text: String): String? {
            val m = regex.matchEntire(text) ?: return null
            val args = arrayOfNulls<String>(slots.max() + 1)
            slots.forEachIndexed { i, s -> args[s] = t(m.groupValues[i + 1]) }
            return fill(target, args)
        }
    }

    internal val SLOT = Regex("""\{(\d)\}""")
    private val PLURAL = Regex("""\{(\d)\|([^|}]*)\|([^}]*)\}""")
    /** 汉字和中文标点。 */
    private val HAN = Regex("[\\u4e00-\\u9fff、，。：；？！（）《》“”]")
    internal fun hasHan(s: String) = HAN.containsMatchIn(s)

    /** {0} 换成参数；{0|bar|bars} 按参数是不是 1 选一个。 */
    internal fun fill(text: String, args: Array<out Any?>): String {
        if (args.isEmpty()) return text
        // 用 lambda 的 replace 不处理 $ 和反斜杠，参数里有也没关系
        val chosen = PLURAL.replace(text) { m -> if (args.getOrNull(m.groupValues[1].toInt())?.toString() == "1") m.groupValues[2] else m.groupValues[3] }
        return SLOT.replace(chosen) { m -> args.getOrNull(m.groupValues[1].toInt()).toString() }
    }
}

/** 把中文原文换成当前语言。原文里用 {0}、{1} 代表 [args]，译文里还可以用 {0|单数|复数}。 */
fun t(text: String, vararg args: Any?): String {
    if (Lang.code == Lang.SOURCE) return if (args.isEmpty()) Lang.find(text) ?: text.substringBefore('‖') else Lang.fill(text.substringBefore('‖'), args)
    val found = Lang.find(text)
    return when {
        found != null -> Lang.fill(found, args)
        args.isNotEmpty() || !Lang.hasHan(text) -> Lang.fill(text, args)
        else -> Lang.guess(text)
    }
}
