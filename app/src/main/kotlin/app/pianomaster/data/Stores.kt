package app.pianomaster.data

import android.util.AtomicFile
import android.util.Log
import app.pianomaster.score.Difficulty
import app.pianomaster.score.RunResult
import app.pianomaster.score.Score
import app.pianomaster.score.ScoreImporter
import app.pianomaster.score.Timeline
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
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.util.UUID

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
enum class FingerMode(val label: String) { OFF("关闭"), KEY("关键处"), ALL("全部") }

@Serializable
data class Settings(
    /** 用平板发出你弹的声音。电钢琴自己会响，接上后默认关闭。 */
    val monitorMidi: Boolean = false,
    /** 伴奏和试听改由电钢琴发声。 */
    val playOnInstrument: Boolean = false,
    val volume: Float = 0.8f,
    val clickVolume: Float = 0.6f,
    val scoreScale: Int = 55,
    val showNoteNames: Boolean = true,
    val fingers: FingerMode = FingerMode.KEY,
    val latencyMs: Int = 0,
    val dailyGoalMinutes: Int = 20,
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
)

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
)

@Serializable
data class Progress(
    val pieces: Map<String, PieceProgress> = emptyMap(),
    val lessons: Map<String, Int> = emptyMap(),
    /** 日期 → 练习毫秒数。 */
    val days: Map<String, Long> = emptyMap(),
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

    /** 解析成功才入库；失败抛出 ScoreFormatException，文字可直接给用户看。 */
    fun import(bytes: ByteArray, fileName: String): LibraryItem {
        val score = ScoreImporter.import(bytes, fileName)
        val timeline = Timeline.of(score)
        if (timeline.steps.isEmpty()) throw app.pianomaster.score.ScoreFormatException("这份曲谱里没有可以弹奏的音符")
        val id = UUID.randomUUID().toString()
        val ext = fileName.substringAfterLast('.', "bin").filter { it.isLetterOrDigit() }.take(10)
        val file = "$id.$ext"
        File(dir, file).writeBytes(bytes)
        val item = describe(id, file, score, timeline, System.currentTimeMillis())
        store.update { it + item }
        return item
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
        val updated = describe(item.id, item.file, score, Timeline.of(score), item.addedAt).copy(title = item.title, composer = item.composer)
        store.update { l -> l.map { if (it.id == item.id) updated else it } }
    }

    fun rename(id: String, title: String) = store.update { l -> l.map { if (it.id == id) it.copy(title = title) else it } }

    fun remove(id: String) {
        val item = items.value.firstOrNull { it.id == id } ?: return
        store.update { l -> l.filter { it.id != id } }
        scope.launch(Dispatchers.IO) { File(dir, item.file).delete() }
    }
}
