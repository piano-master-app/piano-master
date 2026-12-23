package app.pianomaster.data

import app.pianomaster.score.Level
import app.pianomaster.score.Naming
import app.pianomaster.score.PlanItem
import app.pianomaster.sync.LessonState
import app.pianomaster.sync.PieceState
import app.pianomaster.sync.PlanState
import app.pianomaster.sync.ProgressState
import app.pianomaster.sync.syncJson
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

/** 本机的数据结构与同步用的结构互相转换。[me] 是本机的设备编号。 */
fun Progress.toSync(me: String) = ProgressState(
    days = days.mapValues { (d, total) -> split(me, total, elsewhere[d].orEmpty()) },
    pieces = pieces.mapValues { (_, p) ->
        PieceState(p.bestPercent, p.bestSpeed, split(me, p.practiceMs, p.elsewhereMs), p.lastPlayedAt, p.measures.mapKeys { it.key.toString() }, p.speed, p.stages, p.nextStage, p.learnedAll)
    },
    lessons = (lessons.keys + lessonAt.keys + lessonStep.keys).associateWith { id ->
        LessonState(lessons[id], learned[id]?.day, learned[id]?.round ?: 0, lessonAt[id] ?: 0, lessonStep[id] ?: 0, stepAt[id] ?: 0)
    },
    plan = plan?.let { p -> PlanState(p.day, p.basis, p.madeAt, p.items.map { syncJson.encodeToJsonElement(it) }, p.done.sorted()) },
)

private fun split(me: String, total: Long, others: Map<String, Long>): Map<String, Long> {
    val mine = total - others.values.sum()
    return if (mine > 0) others + (me to mine) else others
}

fun ProgressState.toLocal(me: String) = Progress(
    pieces = pieces.mapValues { (_, p) ->
        PieceProgress(p.bestPercent, p.bestSpeed, p.practice.values.sum(), p.lastPlayedAt, p.measures.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }.toMap(), p.speed, p.stages, p.nextStage, p.learnedAll, p.practice - me)
    },
    lessons = lessons.mapNotNull { (id, l) -> l.value?.let { id to it } }.toMap(),
    days = days.mapValues { it.value.values.sum() },
    lessonStep = lessons.filter { it.value.currentStep > 0 }.mapValues { it.value.currentStep },
    learned = lessons.mapNotNull { (id, l) -> l.day?.let { id to LearnedLesson(it, l.round) } }.toMap(),
    // 另一台设备版本较新、有不认识的项目时，今天的计划由本机重新安排
    plan = plan?.let { p -> runCatching { TodayPlan(p.day, p.basis, p.items.map { syncJson.decodeFromJsonElement<PlanItem>(it) }, p.done.toSet(), p.madeAt) }.getOrNull() },
    elsewhere = days.mapValues { it.value - me }.filterValues { it.isNotEmpty() },
    lessonAt = lessons.filter { it.value.markedAt > 0 }.mapValues { it.value.markedAt },
    stepAt = lessons.filter { it.value.stepAt > 0 }.mapValues { it.value.stepAt },
)

/** 两台设备共用的设置。延迟、音量、所用的琴等和具体设备有关，不同步。 */
fun Settings.shared(): Map<String, String> = mapOf(
    "level" to level.name, "dailyGoalMinutes" to dailyGoalMinutes.toString(), "naming" to naming.name,
    "fingers" to fingers.name, "hints" to hints.name, "namesOnScore" to namesOnScore.toString(), "showNoteNames" to showNoteNames.toString(),
)

fun Settings.withShared(v: Map<String, String>) = copy(
    level = pick(v["level"], level), dailyGoalMinutes = v["dailyGoalMinutes"]?.toIntOrNull()?.coerceIn(5, 60) ?: dailyGoalMinutes, naming = pick(v["naming"], naming),
    fingers = pick(v["fingers"], fingers), hints = pick(v["hints"], hints), namesOnScore = v["namesOnScore"]?.toBooleanStrictOrNull() ?: namesOnScore,
    showNoteNames = v["showNoteNames"]?.toBooleanStrictOrNull() ?: showNoteNames,
)

private inline fun <reified T : Enum<T>> pick(name: String?, old: T): T = enumValues<T>().firstOrNull { it.name == name } ?: old
