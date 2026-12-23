package app.pianomaster.score

/** 学一小段或整首时的一个台阶。 */
class Stage(
    val id: String,
    val kind: Kind,
    val mode: PracticeMode,
    val hands: Set<Hand>,
    /** 曲谱上的小节范围，含两端。 */
    val measures: IntRange,
    val speed: Double = 1.0,
    val passPercent: Int = 0,
) {
    enum class Kind(val label: String, val tip: String) {
        LISTEN("听一遍", "先听熟旋律，眼睛跟着音符走。"),
        RIGHT("右手", "应用会等你弹对再往下走，另一只手由应用伴奏。"),
        LEFT("左手", "应用会等你弹对再往下走，另一只手由应用伴奏。"),
        SINGLE("弹对音", "应用会等你弹对再往下走，不用着急。"),
        TOGETHER("双手慢合", "两手同时落下的音要一起按。慢一点没关系，应用会等你。"),
        SLOW("跟拍", "这次节拍不会停下来等你。弹错了也别停，继续往下走。"),
        WHOLE("整首", "从头到尾连起来弹。"),
    }
    val title get() = if (kind == Kind.SLOW || (kind == Kind.WHOLE && mode == PracticeMode.TEMPO)) "${kind.label} ${Math.round(speed * 100)}%" else kind.label
}

/** @param sameAs 与前面第几段完全一样（从 0 起），学过就不用再学 */
class Section(val index: Int, val measures: IntRange, val stages: List<Stage>, val sameAs: Int? = null)

/** 把一首曲子拆成小段，逐段按固定台阶学会，再连成整首。 */
class LearningPath(val sections: List<Section>, val whole: List<Stage>) {
    /** 需要实际去做的台阶，按学习顺序。 */
    val stages: List<Stage> = sections.filter { it.sameAs == null }.flatMap { it.stages } + whole

    /** 已经会弹这一段的人，跳过的"听一遍"也算过了，不再带他回去听。 */
    private val sectionOf = sections.flatMap { sec -> sec.stages.map { it.id to sec } }.toMap()
    private fun settled(s: Stage, done: Set<String>) =
        s.id in done || (s.kind == Stage.Kind.LISTEN && sectionOf[s.id]?.stages.orEmpty().any { it.id in done })

    fun next(done: Set<String>): Stage? = stages.firstOrNull { !settled(it, done) }
    fun progress(done: Set<String>): Float = if (stages.isEmpty()) 0f else stages.count { settled(it, done) } / stages.size.toFloat()

    companion object {
        fun of(score: Score, timeline: Timeline): LearningPath {
            val hands = timeline.notes.filter { !it.grace }.map { it.hand }.toSet()
            val ranges = split(score)
            val prints = ranges.map { fingerprint(score, it) }
            val sections = ranges.mapIndexed { i, r ->
                val same = prints.indexOf(prints[i]).takeIf { it < i }
                Section(i, r, steps("s$i", r, handsIn(score, r).ifEmpty { hands }), same)
            }
            val all = 0 until score.measures.size
            // 只有一段的短曲，分段练完再从头弹到位即可
            val speeds = if (sections.size == 1) listOf(0.8, 1.0) else listOf(0.7, 0.85, 1.0)
            val whole = (if (sections.size > 1) listOf(Stage("w-wait", Stage.Kind.WHOLE, PracticeMode.WAIT, hands, all, passPercent = 80)) else emptyList()) +
                speeds.map { Stage("w-${Math.round(it * 100)}", Stage.Kind.WHOLE, PracticeMode.TEMPO, hands, all, it, 80) }
            return LearningPath(sections, whole)
        }

        private fun steps(id: String, r: IntRange, hands: Set<Hand>): List<Stage> = buildList {
            add(Stage("$id-listen", Stage.Kind.LISTEN, PracticeMode.LISTEN, hands, r))
            if (hands.size == 2) {
                add(Stage("$id-right", Stage.Kind.RIGHT, PracticeMode.WAIT, setOf(Hand.RIGHT), r, passPercent = 85))
                add(Stage("$id-left", Stage.Kind.LEFT, PracticeMode.WAIT, setOf(Hand.LEFT), r, passPercent = 85))
                add(Stage("$id-both", Stage.Kind.TOGETHER, PracticeMode.WAIT, hands, r, passPercent = 80))
            } else add(Stage("$id-one", Stage.Kind.SINGLE, PracticeMode.WAIT, hands, r, passPercent = 85))
            add(Stage("$id-slow", Stage.Kind.SLOW, PracticeMode.TEMPO, hands, r, 0.6, 75))
        }

        private fun handsIn(score: Score, r: IntRange): Set<Hand> =
            r.flatMap { score.measures[it].events }.filter { !it.isRest }.map { if (it.staff == 0) Hand.RIGHT else Hand.LEFT }.toSet()

        /** 每段约四小节，优先在反复记号、双小节线、长音或休止处断开。 */
        internal fun split(score: Score): List<IntRange> {
            val n = score.measures.size
            val out = ArrayList<IntRange>()
            var a = 0
            while (a < n) {
                val left = n - a
                if (left <= 5) { out.add(a until n); break }
                val best = (3..5).maxBy { len -> closing(score, a + len - 1) + (if (len == 4) 1.5 else 0.0) - (if (left - len in 1..2) 3.0 else 0.0) }
                out.add(a until a + best)
                a += best
            }
            return out
        }

        /** 第 [i] 小节作为乐句结尾有多合适。 */
        private fun closing(score: Score, i: Int): Double {
            val m = score.measures[i]
            val next = score.measures.getOrNull(i + 1) ?: return 5.0
            var s = 0.0
            if (m.endRepeat > 0 || next.startRepeat || m.doubleBar) s += 3.0
            if (next.fifths != m.fifths || next.beats != m.beats) s += 2.0
            val melody = m.events.filter { it.staff == 0 && it.grace == null }.maxByOrNull { it.tick }
            if (melody != null && (melody.isRest || melody.dur * 2 >= m.length)) s += 1.5
            // 延音线或连线跨过去说明乐句没断
            if (m.events.any { e -> e.notes.any { it.tieStart } && e.tick + e.dur >= m.length }) s -= 3.0
            return s
        }

        private fun fingerprint(score: Score, r: IntRange): String = r.joinToString("|") { i ->
            score.measures[i].events.filter { !it.isRest }.sortedWith(compareBy({ it.staff }, { it.tick }))
                .joinToString(",") { e -> "${e.staff}:${e.tick}:${e.dur}:" + e.notes.joinToString("+") { it.midi.toString() } }
        }
    }
}

/** 弹完一遍之后，对学习者最有用的下一步。 */
sealed interface NextStep {
    val advice: String

    class SlowDown(val speed: Double, override val advice: String) : NextStep
    class SpeedUp(val speed: Double, override val advice: String) : NextStep
    class FixMeasures(val written: IntRange, override val advice: String) : NextStep
    class TryTempo(val speed: Double, override val advice: String) : NextStep
    /** 跟拍还太早，先回到不计时间的方式。 */
    class BackToWait(override val advice: String) : NextStep
    /** 一个音都没收到，多半是没连上琴或没赶上开头。 */
    class NothingHeard(override val advice: String) : NextStep
    class Done(override val advice: String) : NextStep

    companion object {
        fun after(r: RunResult, mode: PracticeMode, numberOf: (Int) -> Int): NextStep {
            val pct = Math.round(r.speed * 100).toInt()
            fun fix(): NextStep? = r.weakest()?.let { w ->
                val last = r.measures.maxOf { it.written }
                val range = w.first..minOf(w.last, last)
                val names = if (range.first == range.last) "第 ${numberOf(range.first)} 小节" else "第 ${numberOf(range.first)}–${numberOf(range.last)} 小节"
                FixMeasures(range, "${names}错得最多，单独练几遍最见效。")
            }
            if (mode == PracticeMode.WAIT) {
                if (r.percent < 90) fix()?.let { return it }
                return TryTempo(0.6, "音都弹对了。接下来放慢到 60%，跟着节拍弹。")
            }
            val slower = Math.round((r.speed - 0.2) * 20) / 20.0
            return when {
                r.hit == 0 && r.wrong == 0 -> NothingHeard("没有收到你弹的音。看看右上角琴有没有连上，听完预备拍就可以弹了。")
                r.percent < 60 && slower >= 0.4 -> SlowDown(slower, "速度有点快。放慢到 ${Math.round(slower * 100)}%，先求弹稳。")
                r.percent < 60 -> BackToWait("跟节拍还有点早。先回到不计时间的方式，把音弹熟。")
                r.percent < 85 -> fix() ?: SlowDown(maxOf(slower, 0.4), "再放慢一点，把节奏弹稳。")
                r.early > r.late * 2 && r.early > r.expected / 5 -> SlowDown(r.speed, "音很准，只是整体偏早。打开节拍器，等拍点到了再落键。")
                r.late > r.early * 2 && r.late > r.expected / 5 -> SlowDown(r.speed, "音很准，只是整体偏晚。眼睛比手多看一拍，提前准备。")
                r.speed < 0.995 -> minOf(1.0, Math.round((r.speed + 0.1) * 20) / 20.0).let { SpeedUp(it, "$pct% 已经弹稳了，试试 ${Math.round(it * 100)}%。") }
                else -> Done("原速弹下来了，可以学下一首了。")
            }
        }
    }
}
