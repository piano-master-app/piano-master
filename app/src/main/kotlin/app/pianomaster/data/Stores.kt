package app.pianomaster.data

import app.pianomaster.practice.HandAngle
import app.pianomaster.score.content.CoursePack
import app.pianomaster.score.content.BuiltinCourse
import app.pianomaster.score.ScoreFormatException
import android.util.AtomicFile
import android.util.Log
import app.pianomaster.score.DailyPlan
import app.pianomaster.score.Difficulty
import app.pianomaster.score.Learned
import app.pianomaster.score.Lang
import app.pianomaster.score.LearningPath
import app.pianomaster.score.Level
import app.pianomaster.score.Naming
import app.pianomaster.score.PlanItem
import app.pianomaster.score.RunResult
import app.pianomaster.score.Score
import app.pianomaster.score.ScoreImporter
import app.pianomaster.score.Timeline
import app.pianomaster.score.content.Songs
import app.pianomaster.score.content.recommended
import app.pianomaster.sync.Crypto
import app.pianomaster.sync.ItemRecord
import app.pianomaster.sync.SyncException
import app.pianomaster.sync.stamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.util.UUID
import app.pianomaster.score.t

/** 一个 JSON 文件对应一份状态，写入是原子的，中途断电不会损坏。 */
class JsonStore<T>(file: File, private val serializer: KSerializer<T>, default: T, private val scope: CoroutineScope) {
    private val atomic = AtomicFile(file)
    private val lock = Mutex()
    private val flow = MutableStateFlow(
        if (!file.exists()) default else runCatching { json.decodeFromString(serializer, String(atomic.readFully())) }
            .onFailure { Log.e("JsonStore", "${file.name} 读取失败，保留原文件并使用默认值", it); file.copyTo(File(file.path + ".bad"), overwrite = true) }
            .getOrDefault(default),
    )
    val state: StateFlow<T> = flow
    val value get() = flow.value

    fun update(change: (T) -> T) {
        flow.update(change)
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                val out = atomic.startWrite()
                try {
                    out.write(json.encodeToString(serializer, flow.value).toByteArray())
                    atomic.finishWrite(out)
                } catch (e: Exception) {
                    atomic.failWrite(out)
                    Log.e("JsonStore", "保存失败", e)
                }
            }
        }
    }

    private companion object { val json = Json { ignoreUnknownKeys = true; encodeDefaults = true } }
}

/** 推荐指法显示多少。曲谱原有的标注始终显示。 */
enum class FingerMode(private val zh: String) { OFF("关闭‖选项"), KEY("关键处"), ALL("全部"); val label get() = t(zh) }

enum class Instrument(private val zh: String, private val zhNote: String) {
    DIGITAL("电钢琴", "自己会出声，用 USB 线连接"),
    CONTROLLER("MIDI 键盘", "自己没有声音，由平板发声"),
    NONE("还没有琴", "先用屏幕上的键盘");

    val label get() = t(zh)
    val note get() = t(zhNote)
}

/** 深浅色。只属于这台设备，不同步。 */
enum class ThemeMode(private val zh: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色"); val label get() = t(zh) }

enum class HintMode(private val zh: String) { ALWAYS("一直"), STUCK("卡住时"), OFF("关闭‖选项"); val label get() = t(zh) }

@Serializable
data class Settings(
    /** 用平板发出你弹的声音。电钢琴自己会响，接上后默认关闭。 */
    val monitorMidi: Boolean = false,
    /** 伴奏和试听改由电钢琴发声。 */
    val playOnInstrument: Boolean = false,
    val volume: Float = 0.8f,
    val clickVolume: Float = 0.6f,
    val scoreScale: Int = 55,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** 界面语言，见 [app.pianomaster.score.Lang]；null 是跟随系统。只属于这台设备。 */
    val language: String? = null,
    /** 手势演示：试听和慢练时、跟拍时显不显示，从哪个角度看。只属于这台设备。 */
    val hands: Boolean = true,
    val handsInTempo: Boolean = false,
    val handAngle: HandAngle = HandAngle.PLAYER,
    val showNoteNames: Boolean = true,
    val fingers: FingerMode = FingerMode.KEY,
    val latencyMs: Int = 0,
    val dailyGoalMinutes: Int = 15,
    val onboarded: Boolean = false,
    val level: Level = Level.ZERO,
    val instrument: Instrument = Instrument.DIGITAL,
    val naming: Naming = Naming.LETTER,
    /** 在五线谱的音符旁标出音名。 */
    val namesOnScore: Boolean = false,
    val hints: HintMode = HintMode.STUCK,
    /** 每日提醒时间，从零点起的分钟数；null 为不提醒。 */
    val reminderAt: Int? = null,
)

@Serializable
data class LibraryItem(
    val id: String,
    val title: String,
    val composer: String,
    val file: String,
    val difficulty: Int,
    val seconds: Int,
    val measures: Int,
    val addedAt: Long,
    val partIndex: Int = 0,
    val partNames: List<String> = emptyList(),
    /** 文件内容的 SHA-256 和最后修改时间，同步用；旧版本留下的条目启动后补算。 */
    val sha: String = "",
    val updatedAt: Long = 0,
) {
    /** 课包也存在曲库里，[measures] 是课的节数。 */
    val isCourse get() = file.endsWith("." + CoursePack.EXTENSION)
}

@Serializable
data class PieceProgress(
    val bestPercent: Int = 0,
    /** 取得最好成绩时的速度。 */
    val bestSpeed: Double = 0.0,
    val practiceMs: Long = 0,
    val lastPlayedAt: Long = 0,
    /** 小节序号 → 最近一次准确率（百分比）。 */
    val measures: Map<Int, Int> = emptyMap(),
    val speed: Double = 1.0,
    /** 分步学习：台阶 id → 最好成绩；[nextStage] 是下一步的名称，全部完成后为空。 */
    val stages: Map<String, Int> = emptyMap(),
    val nextStage: String = "",
    val learnedAll: Boolean = false,
    /** 其中在别的设备上练的：设备 → 毫秒。[practiceMs] 是所有设备的合计。 */
    val elsewhereMs: Map<String, Long> = emptyMap(),
)

@Serializable
data class LearnedLesson(val day: Long, val round: Int = 0)

/** 当天的计划生成后就固定下来，练完一项打一个勾。 */
@Serializable
data class TodayPlan(val day: Long, val basis: String, val items: List<PlanItem>, val done: Set<String> = emptySet(), val madeAt: Long = 0)

@Serializable
data class Progress(
    val pieces: Map<String, PieceProgress> = emptyMap(),
    val lessons: Map<String, Int> = emptyMap(),
    /** 日期 → 练习毫秒数。 */
    val days: Map<String, Long> = emptyMap(),
    /** 课程退出时停在第几步。 */
    val lessonStep: Map<String, Int> = emptyMap(),
    val learned: Map<String, LearnedLesson> = emptyMap(),
    val plan: TodayPlan? = null,
    /** 其中在别的设备上练的：日期 → 设备 → 毫秒。[days] 是所有设备的合计。 */
    val elsewhere: Map<String, Map<String, Long>> = emptyMap(),
    /** 课程“学会 / 跳过 / 取消”和“停在第几步”各自的修改时间，同步时用来判断谁更新。 */
    val lessonAt: Map<String, Long> = emptyMap(),
    val stepAt: Map<String, Long> = emptyMap(),
) {
    fun streak(today: LocalDate = LocalDate.now()): Int {
        var d = if ((days[today.toString()] ?: 0) > 0) today else today.minusDays(1)
        var n = 0
        while ((days[d.toString()] ?: 0) > 0) { n++; d = d.minusDays(1) }
        return n
    }
}

fun JsonStore<Progress>.addPractice(pieceId: String?, ms: Long) = update { p ->
    val today = LocalDate.now().toString()
    val days = p.days + (today to (p.days[today] ?: 0) + ms)
    if (pieceId == null) p.copy(days = days) else {
        val old = p.pieces[pieceId] ?: PieceProgress()
        p.copy(days = days, pieces = p.pieces + (pieceId to old.copy(practiceMs = old.practiceMs + ms, lastPlayedAt = System.currentTimeMillis())))
    }
}

fun Progress.minutesOn(d: LocalDate) = ((days[d.toString()] ?: 0) / 60000).toInt()

fun JsonStore<Progress>.markPlan(kind: PlanItem.Kind, target: String) = update { p ->
    val plan = p.plan
    val key = "$kind:$target"
    if (plan == null || plan.items.none { it.key == key }) p else p.copy(plan = plan.copy(done = plan.done + key))
}

fun JsonStore<Progress>.finishLesson(id: String, review: Boolean) {
    update { p ->
        val today = LocalDate.now().toEpochDay()
        val old = p.learned[id]
        val state = when {
            old == null -> LearnedLesson(today)
            review && old.day < today -> LearnedLesson(today, old.round + 1)
            else -> old
        }
        p.copy(lessons = p.lessons + (id to 1), learned = p.learned + (id to state), lessonStep = p.lessonStep - id, lessonAt = p.lessonAt.touch(id))
    }
    markPlan(if (review) PlanItem.Kind.REVIEW else PlanItem.Kind.LESSON, id)
}

/** 标为已会：跳过课程，但不安排复习。 */
fun JsonStore<Progress>.skipLesson(id: String, skipped: Boolean) = update { p ->
    p.copy(lessons = if (skipped) p.lessons + (id to 0) else p.lessons - id, learned = p.learned - id, lessonAt = p.lessonAt.touch(id))
}

fun JsonStore<Progress>.saveStep(id: String, step: Int) = update { it.copy(lessonStep = it.lessonStep + (id to step), stepAt = it.stepAt.touch(id)) }

private fun Map<String, Long>.touch(id: String) = this + (id to stamp(this[id] ?: 0))

fun JsonStore<Progress>.finishStage(piece: String, stage: String, percent: Int, path: LearningPath) = update { p ->
    val old = p.pieces[piece] ?: PieceProgress()
    val stages = old.stages + (stage to maxOf(old.stages[stage] ?: 0, percent))
    val next = path.next(stages.keys)
    p.copy(pieces = p.pieces + (piece to old.copy(
        stages = stages, nextStage = next?.let { n -> (path.sections.firstOrNull { s -> n in s.stages }?.let { "第 ${it.index + 1} 段 · " } ?: "") + n.title }.orEmpty(),      // 会同步给别的设备，存原文
        learnedAll = next == null, lastPlayedAt = System.currentTimeMillis(),
    )))
}

/** 今天的计划；日期、起点或时长变了才重新生成。 */
fun JsonStore<Progress>.ensurePlan(s: Settings, courses: Courses, titleOf: (String) -> String?) = update { p ->
    val today = LocalDate.now().toEpochDay()
    val basis = "${s.level}/${s.dailyGoalMinutes}"
    if (p.plan?.day == today && p.plan.basis == basis) return@update p
    val active = p.pieces.entries.filter { it.value.nextStage.isNotEmpty() }.sortedByDescending { it.value.lastPlayedAt }
        .mapNotNull { (id, v) -> titleOf(id)?.let { Triple(id, it, v.nextStage) } }
    val pieces = active.ifEmpty {
        val finished = p.pieces.filter { it.value.learnedAll || it.value.bestPercent >= 90 }.keys
        Songs.recommended(p.lessons.keys, finished, s.level).take(1).map { Triple(it.id, it.title, "听一遍") }
    }
    val learned = p.learned.map { (id, l) -> Learned(id, l.day, l.round) }
    // 当天改了时长或起点：做完的留在前面，剩下的时间重新安排
    val kept = p.plan?.takeIf { it.day == today }?.let { old -> old.items.filter { it.key in old.done } } ?: emptyList()
    val fresh = DailyPlan.build(s.level, (s.dailyGoalMinutes - kept.sumOf { it.minutes }).coerceAtLeast(5), today, p.lessons.keys, learned, pieces, courses.studying(p)) { courses.lesson(it)?.title }
        .filter { i -> kept.none { it.key == i.key } }
    p.copy(plan = TodayPlan(today, basis, kept + fresh, kept.map { it.key }.toSet(), stamp(p.plan?.madeAt ?: 0)))
}

fun JsonStore<Progress>.saveResult(pieceId: String, r: RunResult, whole: Boolean) = update { p ->
    val old = p.pieces[pieceId] ?: PieceProgress()
    // 准确率乘以速度系数后更高，才算刷新成绩
    val better = whole && r.percent * minOf(r.speed, 1.0) > old.bestPercent * minOf(old.bestSpeed, 1.0)
    p.copy(pieces = p.pieces + (pieceId to old.copy(
        bestPercent = if (better) r.percent else old.bestPercent,
        bestSpeed = if (better) r.speed else old.bestSpeed,
        lastPlayedAt = System.currentTimeMillis(),
        measures = old.measures + r.measures.filter { it.expected > 0 }.associate { it.written to Math.round(it.accuracy * 100).toInt() },
    )))
}

/** macOS 等来源的文字常把 ü 拆成两个字符，曲名里也常有不间断空格，统一后才能正确搜索。 */
fun nfc(s: String): String = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC).replace(Regex("[\\s\\p{Z}]+"), " ").trim()

class Library(private val dir: File, private val scope: CoroutineScope) {
    private val store = JsonStore(File(dir, "index.json").also { dir.mkdirs() }, kotlinx.serialization.builtins.ListSerializer(LibraryItem.serializer()), emptyList(), scope)
    val items: StateFlow<List<LibraryItem>> = store.state

    /** 删除过的曲谱：编号 → 删除时间。没有这份记录，同步时会被另一台设备的旧数据带回来。 */
    private val gone = JsonStore(File(dir, "deleted.json"), kotlinx.serialization.builtins.MapSerializer(String.serializer(), Long.serializer()), emptyMap(), scope)

    init {
        if (items.value.any { it.sha.isEmpty() }) scope.launch(Dispatchers.IO) {
            val shas = items.value.filter { it.sha.isEmpty() }.associate { it.id to runCatching { hash(bytes(it)) }.getOrDefault("") }
            store.update { l -> l.map { i -> shas[i.id]?.let { i.copy(sha = it, updatedAt = i.updatedAt.takeIf { t -> t > 0 } ?: i.addedAt) } ?: i } }
        }
    }

    private fun hash(b: ByteArray) = Crypto.hex(Crypto.sha256(b))

    /** 解析成功才入库；失败抛出 ScoreFormatException，文字可直接给用户看。 */
    fun import(bytes: ByteArray, fileName: String): LibraryItem {
        if (CoursePack.matches(bytes)) return putCourse(CoursePack.read(bytes).also { it.verify() }, bytes)
        val ext = fileName.substringAfterLast('.', "bin").filter { it.isLetterOrDigit() }.take(10)
        val item = save(UUID.randomUUID().toString(), bytes, ext, fileName, System.currentTimeMillis())
        store.update { it + item }
        return item
    }

    /** 存入课包。编号相同就是更新，学习进度保留。 */
    fun putCourse(p: CoursePack, bytes: ByteArray = p.write()): LibraryItem {
        if (p.id == BuiltinCourse.ID) throw ScoreFormatException(t("这就是应用自带的入门课程，不用再导入"))
        val old = items.value.firstOrNull { it.id == p.id }
        if (old != null && !old.isCourse) throw ScoreFormatException(t("课包的编号和一份曲谱重复了"))
        val item = saveCourse(p, bytes, maxOf(stamp(old?.updatedAt ?: 0), (gone.value[p.id] ?: 0) + 1)).let { if (old == null) it else it.copy(addedAt = old.addedAt) }
        store.update { l -> if (l.any { it.id == item.id }) l.map { if (it.id == item.id) item else it } else l + item }
        if (item.id in gone.value) gone.update { it - item.id }
        Lang.learn(p.id, p.info.translations)      // 课程页稍后才读到新课包，导入后的提示先用上译文
        return item
    }

    private fun saveCourse(p: CoursePack, bytes: ByteArray, at: Long): LibraryItem {
        val file = "${p.id}.${CoursePack.EXTENSION}"
        write(file, bytes)
        return LibraryItem(id = p.id, title = nfc(p.title), composer = nfc(p.info.author), file = file, difficulty = 1, seconds = 0, measures = p.lessons.size, addedAt = at, sha = hash(bytes), updatedAt = at)
    }

    /** 先写到旁边再改名，正在读旧文件的页面不受影响。改名前确保已写进存储，否则突然断电会留下空文件。 */
    private fun write(file: String, bytes: ByteArray) {
        val fresh = File(dir, "$file.new")
        fresh.outputStream().use { it.write(bytes); it.fd.sync() }
        if (!fresh.renameTo(File(dir, file))) throw java.io.IOException(t("无法写入曲谱文件"))
    }

    private fun save(id: String, bytes: ByteArray, ext: String, name: String, at: Long, part: Int? = null): LibraryItem {
        if (ext == CoursePack.EXTENSION) return saveCourse(CoursePack.read(bytes).also { it.verify(); require(it.id == id) { "编号不一致" } }, bytes, at)
        val score = ScoreImporter.import(bytes, name, part)
        val timeline = Timeline.of(score)
        if (timeline.steps.isEmpty()) throw ScoreFormatException(t("这份曲谱里没有可以弹奏的音符"))
        val file = "$id.$ext"
        write(file, bytes)
        return describe(id, file, score, timeline, at).copy(sha = hash(bytes), updatedAt = at)
    }

    private fun describe(id: String, file: String, score: Score, t: Timeline, at: Long) = LibraryItem(
        id = id, title = nfc(score.title), composer = nfc(score.composer.lines().first()), file = file,
        difficulty = Difficulty.of(score, t), seconds = (t.durationMs / 1000).toInt(), measures = score.measures.size,
        addedAt = at, partIndex = score.partIndex, partNames = score.partNames,
    )

    fun load(item: LibraryItem): Score = ScoreImporter.import(File(dir, item.file).readBytes(), item.file, item.partIndex)

    fun bytes(item: LibraryItem): ByteArray = File(dir, item.file).readBytes()

    fun setPart(item: LibraryItem, part: Int) {
        val score = ScoreImporter.import(File(dir, item.file).readBytes(), item.file, part)
        val updated = describe(item.id, item.file, score, Timeline.of(score), item.addedAt)
            .copy(title = item.title, composer = item.composer, sha = item.sha, updatedAt = stamp(item.updatedAt))
        store.update { l -> l.map { if (it.id == item.id) updated else it } }
    }

    fun rename(id: String, title: String) = store.update { l -> l.map { if (it.id == id) it.copy(title = title, updatedAt = stamp(it.updatedAt)) else it } }

    fun remove(id: String) {
        val item = items.value.firstOrNull { it.id == id } ?: return
        gone.update { it + (id to stamp(item.updatedAt)) }
        drop(item)
    }

    private fun drop(item: LibraryItem) {
        store.update { l -> l.filter { it.id != item.id } }
        scope.launch(Dispatchers.IO) { File(dir, item.file).delete() }
    }

    // —— 同步 ——

    fun records(): Map<String, ItemRecord> = items.value.filter { it.sha.isNotEmpty() }.associate { i ->
        i.id to ItemRecord(i.title, i.composer, i.sha, i.file.substringAfterLast('.'), i.difficulty, i.seconds, i.measures, i.addedAt, i.partIndex, i.partNames, i.updatedAt)
    } + gone.value.mapValues { (_, at) -> ItemRecord(updatedAt = at, deleted = true) }

    /** 按校验值取文件；文件丢失或损坏时返回 null。 */
    fun bySha(sha: String): ByteArray? = items.value.firstOrNull { it.sha == sha }?.let { i -> runCatching { bytes(i) }.getOrNull()?.takeIf { hash(it) == sha } }
    fun titleOfSha(sha: String): String? = items.value.firstOrNull { it.sha == sha }?.title
    private fun intact(i: LibraryItem) = File(dir, i.file).length() > 0

    /** 按合并结果更新本机；[fetch] 从另一台设备取文件内容。单份曲谱出错不影响其他的，返回出错的曲名。 */
    fun apply(merged: Map<String, ItemRecord>, fetch: (String) -> ByteArray): List<String> {
        val failed = ArrayList<String>()
        for ((id, r) in merged) {
            val mine = items.value.firstOrNull { it.id == id }
            // 同步期间本机又改过的，下一轮再处理
            if (mine != null && mine.updatedAt > r.updatedAt) continue
            if (r.deleted) {
                if ((gone.value[id] ?: 0) < r.updatedAt) gone.update { it + (id to r.updatedAt) }
                mine?.let(::drop)
                continue
            }
            if (mine == null && id in gone.value) gone.update { it - id }
            fun LibraryItem.labelled() = copy(title = r.title, composer = r.composer, addedAt = r.addedAt, updatedAt = r.updatedAt)
            // 连接断开时抛出 IOException，整次同步中止、稍后重来；只有这一份取不到时跳过它
            // 本机的文件坏了，也重新取一份
            val fresh = if (mine != null && mine.sha == r.sha && intact(mine)) null else try { fetch(r.sha) } catch (e: SyncException) { failed += r.title; continue }
            try {
                if (fresh == null) {
                    val old = mine!!
                    val next = if (old.partIndex == r.partIndex) old else ScoreImporter.import(bytes(old), old.file, r.partIndex).let { describe(id, old.file, it, Timeline.of(it), r.addedAt).copy(sha = old.sha) }
                    if (next.labelled() != old) store.update { l -> l.map { if (it.id == id) next.labelled() else it } }
                } else {
                    val ext = r.ext.filter { it.isLetterOrDigit() }.take(10).ifEmpty { "mxl" }
                    val item = save(safeId(id), fresh, ext, "$id.$ext", r.addedAt, r.partIndex).labelled()
                        // Mac 不会算难度，由这边补上，再同步回去
                        .let { if (r.difficulty == 0 || r.measures == 0) it.copy(updatedAt = stamp(r.updatedAt)) else it }
                    store.update { l -> if (l.any { it.id == id }) l.map { if (it.id == id) item else it } else l + item }
                    if (mine != null && mine.file != item.file) File(dir, mine.file).delete()
                }
            } catch (e: Exception) {
                Log.e("Library", "同步“${r.title}”失败", e)
                failed += r.title
            }
        }
        return failed
    }

    /** 编号来自另一台设备，会用作文件名，只接受 UUID。 */
    private fun safeId(id: String): String = UUID.fromString(id).toString().also { require(it == id) { "编号不合法" } }
}
