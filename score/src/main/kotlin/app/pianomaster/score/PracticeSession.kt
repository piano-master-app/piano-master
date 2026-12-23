package app.pianomaster.score

import kotlin.math.abs

enum class PracticeMode { LISTEN, WAIT, TEMPO }

enum class Judgement { PERFECT, GOOD, EARLY, LATE, MISSED }

data class PracticeConfig(
    val mode: PracticeMode = PracticeMode.WAIT,
    val hands: Set<Hand> = setOf(Hand.RIGHT, Hand.LEFT),
    val speed: Double = 1.0,
    /** 循环范围，演奏顺序中的小节序号，含两端。 */
    val loop: IntRange? = null,
    /** 只弹一遍 [loop] 范围就结束，不循环。 */
    val once: Boolean = false,
    /** 从演奏顺序中的第几个小节开始；设了循环时以循环为准。 */
    val from: Int = 0,
    val accompany: Boolean = true,
    val countInBeats: Int = 0,
    /** 每遍准确率达标后自动提速。 */
    val autoSpeedUp: Boolean = false,
    val targetSpeed: Double = 1.0,
    /** 节奏练习：只看按下的时机，不看音高。 */
    val anyPitch: Boolean = false,
    /** 声音和按键的固定延迟补偿。 */
    val latencyMs: Double = 0.0,
)

sealed interface SessionEvent {
    class PlayNote(val note: PerfNote) : SessionEvent
    class StopNote(val note: PerfNote) : SessionEvent
    class Pedal(val down: Boolean) : SessionEvent
    class Click(val downbeat: Boolean) : SessionEvent
    class Judged(val note: PerfNote, val judgement: Judgement, val deltaMs: Double) : SessionEvent
    class Wrong(val midi: Int, val expected: List<Int>) : SessionEvent
    class StepChanged(val step: Int) : SessionEvent
    class LoopRestarted(val result: RunResult, val newSpeed: Double) : SessionEvent
    class Finished(val result: RunResult) : SessionEvent
}

class MeasureResult(val written: Int, val number: Int, val expected: Int, val hit: Int, val wrong: Int) {
    val accuracy get() = if (expected == 0) 1.0 else (hit / (expected + wrong * 0.5)).coerceIn(0.0, 1.0)
}

class RunResult(
    val expected: Int, val hit: Int, val perfect: Int, val wrong: Int,
    val early: Int, val late: Int, val measures: List<MeasureResult>, val speed: Double,
) {
    val accuracy get() = if (expected == 0) 0.0 else (hit / (expected + wrong * 0.5)).coerceIn(0.0, 1.0)
    val percent get() = Math.round(accuracy * 100).toInt()
    val stars get() = when { percent >= 95 -> 3; percent >= 80 -> 2; percent >= 60 -> 1; else -> 0 }

    /** 最需要重练的一段：准确率最低的小节，连同前后各一小节。 */
    fun weakest(): IntRange? {
        val w = measures.filter { it.expected > 0 }.minByOrNull { it.accuracy } ?: return null
        if (w.accuracy >= 0.95) return null
        return (w.written - 1).coerceAtLeast(0)..(w.written + 1)
    }
}

/**
 * 一次练习的全部判定逻辑。不碰线程、声音和界面：外部按时钟调用 [advance]，按键时调用 [press]，
 * 产生的结果通过返回的事件列表交出去。
 *
 * - 等待：走到下一组音之前停住，全部按对才继续。
 * - 跟拍：时间照常走，按下时与最近的目标音比较时机。
 * - 试听：全部由应用演奏。
 */
class PracticeSession(val timeline: Timeline, config: PracticeConfig) {
    var config = config
        private set
    var position = 0.0
        private set
    var finished = false
        private set
    /** 当前高亮的步，用于光标。 */
    var currentStep = -1
        private set

    private val startMs: Double
    private val endMs: Double
    private val required: List<Step>
    private var nextRequired = 0
    private val remaining = HashSet<PerfNote>()
    private var stepClean = true
    /** 等待模式里，当前这一组音已经弹错几次。用来决定要不要给提示。 */
    var missesOnStep = 0
        private set

    // 应用负责发声的音，按时间推进
    private val auto: List<PerfNote>
    private var autoPtr = 0
    private val sounding = ArrayList<PerfNote>()
    private val pedals: List<PedalMark>
    private var pedalPtr = 0
    private val beats: List<Beat>
    private var beatPtr = 0

    // 跟拍模式里还没有结果的目标音
    private val targets: List<PerfNote>
    private var missPtr = 0
    private val done = HashSet<PerfNote>()

    private val expectedBy = HashMap<Int, Int>()
    private val hitBy = HashMap<Int, Int>()
    private val wrongBy = HashMap<Int, Int>()
    private var perfect = 0
    private var early = 0
    private var late = 0

    init {
        val first = (config.loop?.first ?: config.from).coerceIn(timeline.measures.indices)
        val last = config.loop?.last?.coerceIn(first, timeline.measures.size - 1) ?: (timeline.measures.size - 1)
        val range = first..last
        startMs = timeline.measures[first].startMs
        endMs = timeline.measures[last].endMs
        val mine: (PerfNote) -> Boolean = { it.hand in config.hands && it.measure in range }
        targets = if (config.mode == PracticeMode.LISTEN) emptyList()
        else timeline.notes.filter { mine(it) && !it.grace }.sortedBy { it.startMs }
        required = timeline.steps.mapNotNull { s ->
            if (s.measure !in range) null
            else s.notes.filter(mine).takeIf { it.isNotEmpty() }?.let { Step(s.index, s.tick, s.timeMs, s.measure, it) }
        }
        auto = timeline.notes.filter {
            it.measure in range && (config.mode == PracticeMode.LISTEN || (config.accompany && it.hand !in config.hands))
        }.flatMap { it.strokes.ifEmpty { listOf(it) } }.sortedBy { it.startMs }
        pedals = if (auto.isEmpty()) emptyList() else timeline.pedals.filter { it.timeMs >= startMs - 1 && it.timeMs <= endMs }
        beats = timeline.beats.filter { it.timeMs >= startMs - 0.01 && it.timeMs < endMs - 0.01 }
        reset()
    }

    /** 一拍的长度（曲谱时间），用于预备拍。 */
    private val beatMs: Double
        get() = if (beats.size >= 2) beats[1].timeMs - beats[0].timeMs else 600.0

    /** 等待模式停在第一组音之前一点，伴奏要等按对了才响。 */
    private val origin: Double
        get() = if (config.mode == PracticeMode.WAIT) startMs - HOLD_MS else startMs - config.countInBeats * beatMs

    private fun reset() {
        position = origin
        countInLeft = if (config.mode == PracticeMode.WAIT) 0 else config.countInBeats
        nextRequired = 0
        autoPtr = 0; pedalPtr = 0; beatPtr = 0; missPtr = 0
        done.clear()
        expectedBy.clear(); hitBy.clear(); wrongBy.clear()
        perfect = 0; early = 0; late = 0
        finished = false
        loadStep()
        for (n in targets) expectedBy.merge(written(n.measure), 1, Int::plus)
        currentStep = timeline.steps.firstOrNull { it.timeMs >= startMs - 0.01 }?.index ?: -1
    }

    private var countInLeft = 0

    private fun loadStep() {
        remaining.clear()
        required.getOrNull(nextRequired)?.notes?.let(remaining::addAll)
        stepClean = true
        missesOnStep = 0
    }

    private fun written(played: Int) = timeline.measures[played].written.index

    /** 光标应该停在哪一步：等待模式指向正在等的那一组。 */
    val cursorStep: Int
        get() = if (config.mode == PracticeMode.WAIT) required.getOrNull(nextRequired)?.index ?: currentStep else currentStep

    /** 预备拍还剩几拍；0 表示已经开始。 */
    val countInRemaining: Int
        get() = if (position >= startMs || config.countInBeats == 0) 0 else kotlin.math.ceil((startMs - position) / beatMs - 1e-6).toInt()

    /** 当前应该按下的音（等待模式是整组，跟拍模式是下一组）。 */
    fun expected(): List<PerfNote> = when (config.mode) {
        PracticeMode.LISTEN -> emptyList()
        PracticeMode.WAIT -> remaining.sortedBy { it.midi }
        PracticeMode.TEMPO -> targets.firstOrNull { it !in done && it.startMs >= position - windowMs }
            ?.let { f -> targets.filter { it.tick == f.tick && it !in done } }.orEmpty()
    }

    fun setSpeed(speed: Double) { config = config.copy(speed = speed.coerceIn(0.1, 2.0)) }

    /** 真实时间过去 [realMs] 毫秒。 */
    fun advance(realMs: Double): List<SessionEvent> {
        if (finished) return emptyList()
        val out = ArrayList<SessionEvent>()
        var target = position + realMs * config.speed
        if (config.mode == PracticeMode.WAIT) {
            required.getOrNull(nextRequired)?.let { target = minOf(target, maxOf(position, it.timeMs - HOLD_MS)) }
        }
        moveTo(target, out)
        if (config.mode == PracticeMode.TEMPO) collectMisses(out)
        // 循环不等最后一个音的判定窗口，否则节拍会断开
        if (position >= endMs) complete(out)
        return out
    }

    fun press(midi: Int): List<SessionEvent> {
        if (finished) return emptyList()
        val out = ArrayList<SessionEvent>()
        when (config.mode) {
            PracticeMode.LISTEN -> Unit
            PracticeMode.WAIT -> pressWait(midi, out)
            PracticeMode.TEMPO -> pressTempo(midi, out)
        }
        return out
    }

    private fun pressWait(midi: Int, out: MutableList<SessionEvent>) {
        val step = required.getOrNull(nextRequired) ?: return
        val hit = remaining.firstOrNull { config.anyPitch || it.midi == midi }
        if (hit == null) {
            // 重按本组已经按对的音、弹倚音，都不算错
            if (step.notes.any { it.midi == midi }) return
            if (timeline.notes.any { it.grace && it.midi == midi && abs(it.startMs - step.timeMs) < 500 }) return
            if (ornament(midi, step.timeMs, 500.0)) return
            stepClean = false
            missesOnStep++
            wrongBy.merge(written(step.measure), 1, Int::plus)
            out.add(SessionEvent.Wrong(midi, remaining.map { it.midi }))
            return
        }
        remaining.remove(hit)
        // 两手同音只需按一次
        remaining.filter { it.midi == hit.midi }.forEach { remaining.remove(it); judge(it, Judgement.PERFECT, 0.0, out) }
        judge(hit, if (stepClean) Judgement.PERFECT else Judgement.GOOD, 0.0, out)
        if (remaining.isEmpty()) {
            nextRequired++
            moveTo(maxOf(position, step.timeMs), out)
            loadStep()
        }
    }

    /** 正在弹颤音、波音时，来回弹到的音不算错。 */
    private fun ornament(midi: Int, ms: Double, slack: Double) =
        timeline.notes.any { n -> n.startMs - slack < ms && ms < n.endMs + slack && n.strokes.any { it.midi == midi } }

    private val windowMs get() = WINDOW * config.speed

    private fun pressTempo(midi: Int, out: MutableList<SessionEvent>) {
        val now = position - config.latencyMs * config.speed
        val near = targets.filter { it !in done && (config.anyPitch || it.midi == midi) && abs(it.startMs - now) <= windowMs }
            .minByOrNull { abs(it.startMs - now) }
        if (near == null) {
            if (position < startMs - windowMs) return           // 预备拍里试音
            if (timeline.notes.any { it.grace && it.midi == midi && abs(it.startMs - now) < windowMs * 2 }) return
            if (ornament(midi, now, windowMs)) return
            if (targets.any { it in done && it.midi == midi && abs(it.startMs - now) <= windowMs }) return
            val at = timeline.measures.lastOrNull { it.startMs <= now } ?: timeline.measures.first()
            wrongBy.merge(at.written.index, 1, Int::plus)
            out.add(SessionEvent.Wrong(midi, expected().map { it.midi }))
            return
        }
        val delta = (now - near.startMs) / config.speed
        val j = when {
            abs(delta) <= PERFECT -> Judgement.PERFECT
            abs(delta) <= GOOD -> Judgement.GOOD
            delta < 0 -> Judgement.EARLY
            else -> Judgement.LATE
        }
        val same = if (config.anyPitch) targets.filter { it !in done && it.tick == near.tick }
        else targets.filter { it !in done && it.tick == near.tick && it.midi == near.midi }
        same.forEach { judge(it, j, delta, out) }
    }

    private fun judge(n: PerfNote, j: Judgement, delta: Double, out: MutableList<SessionEvent>) {
        done.add(n)
        if (j != Judgement.MISSED) hitBy.merge(written(n.measure), 1, Int::plus)
        when (j) {
            Judgement.PERFECT -> perfect++
            Judgement.EARLY -> early++
            Judgement.LATE -> late++
            else -> Unit
        }
        out.add(SessionEvent.Judged(n, j, delta))
    }

    private fun collectMisses(out: MutableList<SessionEvent>, all: Boolean = false) {
        val limit = position - (WINDOW + config.latencyMs) * config.speed
        while (missPtr < targets.size && (all || targets[missPtr].startMs < limit)) {
            val n = targets[missPtr++]
            if (n !in done) judge(n, Judgement.MISSED, 0.0, out)
        }
    }

    private fun moveTo(target: Double, out: MutableList<SessionEvent>) {
        position = target
        while (countInLeft > 0 && target >= startMs - countInLeft * beatMs) {
            out.add(SessionEvent.Click(countInLeft == config.countInBeats)); countInLeft--
        }
        while (beatPtr < beats.size && beats[beatPtr].timeMs <= target) out.add(SessionEvent.Click(beats[beatPtr++].downbeat))
        while (pedalPtr < pedals.size && pedals[pedalPtr].timeMs <= target) out.add(SessionEvent.Pedal(pedals[pedalPtr++].down))
        val it = sounding.iterator()
        while (it.hasNext()) { val n = it.next(); if (n.endMs - RELEASE_GAP <= target) { out.add(SessionEvent.StopNote(n)); it.remove() } }
        while (autoPtr < auto.size && auto[autoPtr].startMs <= target) {
            val n = auto[autoPtr++]
            out.add(SessionEvent.PlayNote(n)); sounding.add(n)
        }
        val step = timeline.stepAt(target + 0.01)
        if (step > currentStep || (step >= 0 && step < currentStep && target >= startMs)) {
            currentStep = step
            out.add(SessionEvent.StepChanged(step))
        }
    }

    private fun complete(out: MutableList<SessionEvent>) {
        sounding.forEach { out.add(SessionEvent.StopNote(it)) }
        sounding.clear()
        if (pedals.isNotEmpty()) out.add(SessionEvent.Pedal(false))
        collectMissesAtEnd(out)
        val result = result()
        if (config.loop != null && !config.once) {
            if (config.autoSpeedUp && config.mode == PracticeMode.TEMPO && result.percent >= 90) {
                config = config.copy(speed = minOf(config.speed + 0.05, maxOf(config.targetSpeed, config.speed)))
            }
            reset()
            // 循环衔接处不再数预备拍
            position = if (config.mode == PracticeMode.WAIT) origin else startMs
            countInLeft = 0
            out.add(SessionEvent.LoopRestarted(result, config.speed))
            out.add(SessionEvent.StepChanged(currentStep))
        } else {
            finished = true
            out.add(SessionEvent.Finished(result))
        }
    }

    private fun collectMissesAtEnd(out: MutableList<SessionEvent>) {
        if (config.mode == PracticeMode.TEMPO) collectMisses(out, all = true)
    }

    fun result(): RunResult {
        val measures = expectedBy.keys.plus(wrongBy.keys).toSortedSet().map { w ->
            val number = timeline.measures.first { it.written.index == w }.written.number
            MeasureResult(w, number, expectedBy[w] ?: 0, hitBy[w] ?: 0, wrongBy[w] ?: 0)
        }
        return RunResult(
            expected = targets.size, hit = hitBy.values.sum(), perfect = perfect, wrong = wrongBy.values.sum(),
            early = early, late = late, measures = measures, speed = config.speed,
        )
    }

    companion object {
        const val PERFECT = 70.0
        const val GOOD = 140.0
        const val WINDOW = 220.0
        private const val HOLD_MS = 1.0
        private const val RELEASE_GAP = 12.0
    }
}
