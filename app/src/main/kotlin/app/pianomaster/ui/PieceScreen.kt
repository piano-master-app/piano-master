package app.pianomaster.ui

import app.pianomaster.data.LibraryItem
import app.pianomaster.score.content.Lessons
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.HintMode
import app.pianomaster.data.finishStage
import app.pianomaster.data.markPlan
import app.pianomaster.score.Difficulty
import app.pianomaster.score.LearningPath
import app.pianomaster.score.Level
import app.pianomaster.score.PlanItem
import app.pianomaster.score.PracticeConfig
import app.pianomaster.score.PracticeMode
import app.pianomaster.score.Score
import app.pianomaster.score.Stage
import app.pianomaster.score.Timeline
import app.pianomaster.score.content.PlayView
import app.pianomaster.score.content.Songs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.pianomaster.score.t
import app.pianomaster.score.Lang

class Piece(val id: String, val title: String, val composer: String, val difficulty: Int, val score: Score, val timeline: Timeline) {
    val path = LearningPath.of(score, timeline)
}

sealed interface PieceLoad {
    data object Busy : PieceLoad
    class Done(val piece: Piece) : PieceLoad
    class Failed(val message: String) : PieceLoad
}

/** 最近读入的一首，连同它的来源。从曲目页进去练、练完返回时直接用，不再读一遍；曲谱改过，来源就对不上，会重新读。 */
@Volatile private var recent: Pair<Any, Piece>? = null

/** 在后台读入一首曲子，曲目页、分步学习和自由练习共用。 */
@Composable
fun loadPiece(app: Container, id: String): PieceLoad {
    val item = remember(id) { app.library.items.value.firstOrNull { it.id == id } }
    val source = remember(id) { listOf(Lang.code, id, item, if (item == null) app.courses.pack(id.substringBefore(':')) else null) }
    val known = remember(id) { recent?.takeIf { it.first == source }?.second }
    return produceState(known?.let { PieceLoad.Done(it) } ?: PieceLoad.Busy, id) {
        if (known == null) value = readPiece(app, id, item).also { if (it is PieceLoad.Done) recent = source to it.piece }
    }.value
}

private suspend fun readPiece(app: Container, id: String, item: LibraryItem?): PieceLoad =
    withContext(Dispatchers.Default) {
        try {
            val builtin = Songs.find(id)
            val course = if (item == null && builtin == null) app.courses.score(id) else null
            val score = when {
                item != null -> app.library.load(item)
                builtin != null -> builtin.build()
                course != null -> course
                else -> return@withContext PieceLoad.Failed(t("找不到这首曲子"))
            }
            score.engravingXml                                  // 提前在后台生成
            val t = Timeline.of(score)
            PieceLoad.Done(Piece(id, item?.title ?: t(builtin?.title ?: score.title), item?.composer ?: t(builtin?.composer ?: score.composer), item?.difficulty ?: Difficulty.of(score, t).coerceAtMost(builtin?.let { it.difficulty * 2 } ?: 10), score, t))
        } catch (e: Exception) {
            android.util.Log.e("Piece", "打开失败", e)
            PieceLoad.Failed(t(e.message ?: "打开失败"))
        }
    }

@Composable
fun WithPiece(app: Container, id: String, back: () -> Unit, content: @Composable (Piece) -> Unit) = when (val l = loadPiece(app, id)) {
    PieceLoad.Busy -> Center { CircularProgressIndicator() }
    is PieceLoad.Failed -> Center { Text(l.message); Spacer(Modifier.height(12.dp)); Button(back) { Text(t("返回")) } }
    is PieceLoad.Done -> content(l.piece)
}

/** 按学过的课，估计现在弹到几级难度不吃力。 */
private fun comfortable(app: Container): Int {
    val n = Lessons.all.count { it.id in app.progress.value.lessons } + when (app.settings.value.level) { Level.ZERO -> 0; Level.SOME -> 7; Level.READER -> 16 }
    return when { n < 8 -> 2; n < 16 -> 3; n < 23 -> 4; else -> 6 }
}

fun difficultyWord(d: Int) = when { d <= 2 -> t("入门"); d <= 4 -> t("初级"); d <= 6 -> t("中级"); d <= 8 -> t("较难"); else -> t("高级") }

/** 一首曲子的主页：分几段、学到哪了、下一步是什么。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PieceScreen(app: Container, id: String, back: () -> Unit, stage: (String) -> Unit, free: () -> Unit) = WithPiece(app, id, back) { p ->
    val progress by app.progress.state.collectAsStateWithLifecycle()
    val mine = progress.pieces[id]
    val done = mine?.stages?.keys.orEmpty()
    val next = p.path.next(done)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("返回")) }
            Column(Modifier.weight(1f)) {
                Text(p.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val secs = (p.timeline.durationMs / 1000).toInt()
                Text(listOf(p.composer.lines().first(), difficultyWord(p.difficulty), t("{0} 小节", p.score.measures.size), "%d:%02d".format(secs / 60, secs % 60)).filter { it.isNotBlank() }.joinToString(" · "), color = Palette.Muted, maxLines = 2)
            }
            OutlinedButton(free) { Text(t("自由练习")) }
            Spacer(Modifier.width(12.dp))
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Palette.Night, contentColor = Color.White)) {
                    Row(Modifier.padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (done.isEmpty()) t("一段一段学会它") else if (next == null) t("已经学会了") else t("接着学"), color = Color.White.copy(alpha = 0.75f))
                            Text(next?.let { nameOf(p.path, it) } ?: t("可以换原速以上，或者换一首"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            if (done.isEmpty() && p.difficulty > comfortable(app)) Text(t("对现在的你偏难。先学首页推荐的曲子会更轻松；想挑战它，就一段一段、单手慢慢来。"), color = Palette.Amber, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator({ p.path.progress(done) }, Modifier.fillMaxWidth(0.8f).height(8.dp), color = Palette.Amber, trackColor = Color.White.copy(alpha = 0.2f), gapSize = 0.dp, drawStopIndicator = {})
                        }
                        Button({ if (next != null) stage(next.id) else free() }, Modifier.height(52.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Palette.Amber, contentColor = Fixed.Ink)) {
                            Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text(if (done.isEmpty()) t("开始学") else if (next == null) t("再弹一遍") else t("继续"))
                        }
                    }
                }
            }
            items(p.path.sections, key = { it.index }) { s ->
                Card(colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val a = p.score.measures[s.measures.first].number; val b = p.score.measures[s.measures.last].number
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(t("第 {0} 段", s.index + 1), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(10.dp))
                            Text(if (a == b) t("第 {0} 小节", a) else t("第 {0}–{1} 小节", a, b), color = Palette.Muted)
                        }
                        val same = s.sameAs
                        if (same != null) Text(t("和第 {0} 段一模一样，不用再学", same + 1), color = Palette.Muted) else StageRow(s.stages, done, mine?.stages.orEmpty(), next, stage)
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(t("连起来弹整首"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        StageRow(p.path.whole, done, mine?.stages.orEmpty(), next, stage)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private fun nameOf(path: LearningPath, s: Stage) = (path.sections.firstOrNull { s in it.stages }?.let { t("第 {0} 段 · {1}", it.index + 1, t(s.title)) } ?: t(s.title))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StageRow(stages: List<Stage>, done: Set<String>, best: Map<String, Int>, next: Stage?, open: (String) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        stages.forEach { s ->
            val ok = s.id in done
            val now = s.id == next?.id
            Surface({ open(s.id) }, shape = MaterialTheme.shapes.small, color = if (ok) Palette.OkSoft else if (now) MaterialTheme.colorScheme.secondaryContainer else Palette.Background,
                border = BorderStroke(if (now) 2.dp else 1.dp, if (now) Palette.Right else Palette.Line)) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (ok) { Icon(Icons.Rounded.Check, t("已完成"), Modifier.size(18.dp), tint = Palette.Ok); Spacer(Modifier.width(6.dp)) }
                    Text(t(s.title), fontWeight = if (now) FontWeight.Bold else FontWeight.Medium)
                    if (ok && s.passPercent > 0) Text("  ${best[s.id]}%", color = Palette.Muted, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }

/** 分步学习里的一个台阶，过关后直接接到下一个。 */
@Composable
fun StagePlayer(app: Container, id: String, stageId: String, back: () -> Unit, open: (String) -> Unit) = WithPiece(app, id, back) { p ->
    val stage = p.path.stages.firstOrNull { it.id == stageId } ?: return@WithPiece Center { Text(t("找不到这一步")); Button(back) { Text(t("返回")) } }
    val all = p.path.stages
    val at = all.indexOf(stage)
    val following = all.getOrNull(at + 1)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("返回")) }
            Text(p.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.4f))
            LinearProgressIndicator({ at / all.size.toFloat() }, Modifier.weight(1f).height(8.dp), color = Palette.Ok, trackColor = Palette.Line, gapSize = 0.dp, drawStopIndicator = {})
            Text("${at + 1} / ${all.size}", Modifier.padding(horizontal = 14.dp), color = Palette.Muted)
            MidiChip(app)
        }
        val s = app.settings.collectSettings()
        val part = p.path.sections.firstOrNull { stage in it.stages }
        // 还没学过五线谱的人，同时给出下落音符
        val reads = s.level != Level.ZERO || "staff-1" in app.progress.value.lessons
        GuidedPlay(
            app, remember(stageId) { p.score.withInfo(p.title, p.composer) }, p.timeline, id, nameOf(p.path, stage), t(stage.kind.tip),
            PracticeConfig(stage.mode, stage.hands, stage.speed), if (reads) PlayView.STAFF else PlayView.BOTH, if (reads) s.hints else HintMode.ALWAYS, stage.passPercent,
            range = if (part == null) null else stage.measures,
            doneLabel = following?.let { t("下一步：{0}", t(it.title)) } ?: t("完成"),
            onRun = { r ->
                if (r == null || r.percent >= stage.passPercent) {
                    app.progress.finishStage(id, stage.id, r?.percent ?: 100, p.path)
                    app.progress.markPlan(PlanItem.Kind.PIECE, id)
                }
            },
            onDone = { if (following != null) open(following.id) else back() },
        )
    }
}
