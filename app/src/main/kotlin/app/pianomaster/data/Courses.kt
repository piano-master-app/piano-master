package app.pianomaster.data

import android.util.Log
import app.pianomaster.Container
import app.pianomaster.score.CourseNext
import app.pianomaster.score.PackageManifest
import app.pianomaster.score.PackageSource
import app.pianomaster.score.Score
import app.pianomaster.score.ScorePackage
import app.pianomaster.score.content.BuiltinCourse
import app.pianomaster.score.content.CoursePack
import app.pianomaster.score.content.Lesson
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.content.Songs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import app.pianomaster.score.t
import app.pianomaster.score.Lang

/** 内置的入门课程和曲库里的课包，合在一起查。课包内容一直放在内存里，曲谱用到时才解析。 */
class Courses(library: Library, scope: CoroutineScope) {
    private val flow = MutableStateFlow<List<CoursePack>?>(null)
    /** 按加入的先后；还没读完时为 null。 */
    val packs: StateFlow<List<CoursePack>?> = flow
    /** 课程页正在看哪个课包。 */
    val selected = MutableStateFlow(BuiltinCourse.ID)

    init {
        scope.launch(Dispatchers.IO) {
            var cache = emptyMap<String, CoursePack>()
            library.items.map { l -> l.filter { it.isCourse }.sortedBy { it.addedAt } }.distinctUntilChanged().collect { list ->
                cache = list.mapNotNull { i ->
                    (cache[i.sha] ?: runCatching { CoursePack.read(library.bytes(i)) }.onFailure { Log.e("Courses", "“${i.title}”读不了", it) }.getOrNull())?.let { i.sha to it }
                }.toMap()
                val now = cache.values.toList()
                for (gone in flow.value.orEmpty().map { it.id } - now.map { it.id }.toSet()) Lang.learn(gone, emptyMap())
                now.forEach { Lang.learn(it.id, it.info.translations) }
                flow.value = now
            }
        }
    }

    fun pack(id: String): CoursePack? = packs.value?.firstOrNull { it.id == id }
    private fun of(key: String) = pack(key.substringBefore(':'))

    fun lesson(id: String): Lesson? = Lessons.find(id) ?: of(id)?.find(id)
    fun next(id: String): Lesson? = if (Lessons.find(id) != null) Lessons.next(id) else of(id)?.next(id)

    /** 课包里的一首曲子：编号是“课包:曲谱键”。 */
    fun score(piece: String): Score? = of(piece)?.takeIf { piece.substringAfter(':') in it.info.scores }?.sheet(piece.substringAfter(':'))
    fun pieceTitle(piece: String): String? = of(piece)?.let { p -> p.info.scores[piece.substringAfter(':')]?.title?.ifBlank { p.title } }

    /** 正在学的课包各自的下一课，最近学的在前。 */
    fun studying(p: Progress): List<CourseNext> = packs.value.orEmpty().mapNotNull { c ->
        val at = touched(p, c)
        val last = at.values.maxOrNull() ?: return@mapNotNull null
        c.upNext(p.lessons.keys, at)?.let { last to CourseNext(it.id, it.title, c.title) }
    }.sortedByDescending { it.first }.map { it.second }

    fun upNext(p: Progress, c: CoursePack): Lesson? = c.upNext(p.lessons.keys, touched(p, c))

    private fun touched(p: Progress, c: CoursePack): Map<String, Long> =
        c.lessons.mapNotNull { l -> maxOf(p.lessonAt[l.id] ?: 0, p.stepAt[l.id] ?: 0).takeIf { it > 0 }?.let { l.id to it } }.toMap()
}

/** 导出课包，内置的入门课程也可以。较慢，放在后台线程调用。 */
fun Container.exportCourse(id: String): ExportedScore {
    val item = library.items.value.firstOrNull { it.id == id && it.isCourse }
    val title = item?.title ?: BuiltinCourse.TITLE
    return ExportedScore(safeName(title, t("课包")) + "." + CoursePack.EXTENSION, if (item != null) library.bytes(item) else BuiltinCourse.pack(GENERATOR).write())
}

/** 做课包时要放进去的一份曲谱。 */
class CourseSource(val title: String, val composer: String, val ext: String, val part: Int, val bytes: ByteArray, val score: Score)

/** 从曲库或内置曲目取一份；照片不带进去。 */
fun Container.courseSource(id: String): CourseSource {
    library.items.value.firstOrNull { it.id == id }?.let { i ->
        return CourseSource(i.title, i.composer, i.file.substringAfterLast('.'), i.partIndex, ScorePackage.withoutPhotos(library.bytes(i)), library.load(i))
    }
    val s = Songs.find(id) ?: error("找不到这首曲子")
    val score = s.build()
    return CourseSource(t(s.title), t(s.composer), ScorePackage.EXTENSION, 0, ScorePackage.write(score, PackageManifest(generator = GENERATOR, title = s.title, composer = s.composer, source = PackageSource("builtin", s.id))), score)
}
