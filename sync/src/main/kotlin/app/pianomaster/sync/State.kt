package app.pianomaster.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** 两端交换的全部内容。合并规则见 docs/sync-protocol.md，Mac 端 SyncKit/State.swift 必须一致。 */
@Serializable
data class SyncState(
    val items: Map<String, ItemRecord> = emptyMap(),
    val progress: ProgressState = ProgressState(),
    val settings: SharedSettings = SharedSettings(),
) {
    fun merge(o: SyncState) = SyncState(both(items, o.items, ::newerItem), progress.merge(o.progress), settings.merge(o.settings))
}

@Serializable
data class ItemRecord(
    val title: String = "",
    val composer: String = "",
    /** 文件内容的 SHA-256；删除后为空。 */
    val sha: String = "",
    val ext: String = "",
    val difficulty: Int = 0,
    val seconds: Int = 0,
    val measures: Int = 0,
    val addedAt: Long = 0,
    val partIndex: Int = 0,
    val partNames: List<String> = emptyList(),
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
)

private fun newerItem(a: ItemRecord, b: ItemRecord): ItemRecord =
    maxOf(a, b, compareBy<ItemRecord> { it.updatedAt }.thenBy { it.deleted }.thenBy { it.sha }.thenBy { it.title }.thenBy { it.composer }.thenBy { it.partIndex })

@Serializable
data class ProgressState(
    /** 日期 → 设备 → 练习毫秒数。 */
    val days: Map<String, Map<String, Long>> = emptyMap(),
    val pieces: Map<String, PieceState> = emptyMap(),
    val lessons: Map<String, LessonState> = emptyMap(),
    val plan: PlanState? = null,
) {
    fun merge(o: ProgressState) = ProgressState(
        both(days, o.days) { a, b -> both(a, b, ::maxOf) },
        both(pieces, o.pieces, PieceState::merge),
        both(lessons, o.lessons, LessonState::merge),
        if (plan == null) o.plan else if (o.plan == null) plan else plan.merge(o.plan),
    )
}

@Serializable
data class PieceState(
    val bestPercent: Int = 0,
    val bestSpeed: Double = 0.0,
    /** 设备 → 累计练习毫秒数。 */
    val practice: Map<String, Long> = emptyMap(),
    val lastPlayedAt: Long = 0,
    val measures: Map<String, Int> = emptyMap(),
    val speed: Double = 1.0,
    val stages: Map<String, Int> = emptyMap(),
    val nextStage: String = "",
    val learnedAll: Boolean = false,
) {
    private val quality get() = bestPercent * minOf(bestSpeed, 1.0)

    fun merge(o: PieceState): PieceState {
        val best = maxOf(this, o, compareBy<PieceState> { it.quality }.thenBy { it.bestPercent }.thenBy { it.bestSpeed })
        val order = lastPlayedAt.compareTo(o.lastPlayedAt)
        val ahead = maxOf(this, o, compareBy<PieceState> { it.stages.size }.thenBy { it.lastPlayedAt }.thenBy { it.nextStage })
        val all = learnedAll || o.learnedAll
        return PieceState(
            best.bestPercent, best.bestSpeed, both(practice, o.practice, ::maxOf), maxOf(lastPlayedAt, o.lastPlayedAt),
            both(measures, o.measures) { a, b -> if (order > 0) a else if (order < 0) b else maxOf(a, b) },
            if (order > 0) speed else if (order < 0) o.speed else maxOf(speed, o.speed),
            both(stages, o.stages, ::maxOf), if (all) "" else ahead.nextStage, all,
        )
    }
}

@Serializable
data class LessonState(
    /** 1 学会，0 跳过，null 没学过。 */
    val value: Int? = null,
    val day: Long? = null,
    val round: Int = 0,
    val markedAt: Long = 0,
    val step: Int = 0,
    val stepAt: Long = 0,
) {
    fun merge(o: LessonState): LessonState {
        val mark = maxOf(this, o, compareBy<LessonState> { it.markedAt }.thenBy { it.value ?: -1 }.thenBy { it.round }.thenBy { it.day ?: -1L })
        val at = maxOf(this, o, compareBy<LessonState> { it.stepAt }.thenBy { it.step })
        return LessonState(mark.value, mark.day, mark.round, mark.markedAt, at.step, at.stepAt)
    }

    /** 学完以后，之前停在第几步就没有意义了。 */
    val currentStep get() = if (markedAt > stepAt) 0 else step
}

/** 条目内容两端原样传递，只有“哪些做完了”需要合并。 */
@Serializable
data class PlanState(val day: Long, val basis: String, val madeAt: Long, val items: List<JsonElement>, val done: List<String> = emptyList()) {
    fun merge(o: PlanState): PlanState {
        val last = maxOf(this, o, compareBy<PlanState> { it.day }.thenBy { it.madeAt }.thenBy { it.basis }.thenBy { it.items.size })
        return if (day != o.day) last else last.copy(done = (done + o.done).distinct().sorted())
    }
}

@Serializable
data class SharedSettings(val values: Map<String, String> = emptyMap(), val at: Long = 0) {
    fun merge(o: SharedSettings) = maxOf(this, o, compareBy<SharedSettings> { it.at }.thenBy { it.values.size }.thenBy { s -> s.values.toSortedMap().entries.joinToString("\n") { "${it.key}=${it.value}" } })
}

private fun <V> both(a: Map<String, V>, b: Map<String, V>, join: (V, V) -> V): Map<String, V> {
    if (a.isEmpty()) return b
    if (b.isEmpty()) return a
    val out = LinkedHashMap(a)
    for ((k, v) in b) { val mine = out[k]; out[k] = if (mine == null) v else join(mine, v) }
    return out
}

/** 修改时间：保证比旧值新，不受时钟回拨影响。 */
fun stamp(old: Long, now: Long = System.currentTimeMillis()) = maxOf(now, old + 1)

val syncJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
