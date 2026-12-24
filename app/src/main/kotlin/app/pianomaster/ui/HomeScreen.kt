package app.pianomaster.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.SelfImprovement
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.UsbOff
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.Instrument
import app.pianomaster.data.ensurePlan
import app.pianomaster.data.minutesOn
import app.pianomaster.score.DailyPlan
import app.pianomaster.score.PlanItem
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.content.Songs
import app.pianomaster.score.content.recommended
import java.time.LocalDate
import java.time.LocalTime
import app.pianomaster.score.t

/** 点连接状态时打开连琴向导，由根界面提供。 */
val LocalOpenConnect = compositionLocalOf<() -> Unit> { {} }

@Composable
fun MidiChip(app: Container) {
    val devices by app.midi.devices.collectAsStateWithLifecycle()
    val none = app.settings.collectSettings().instrument == Instrument.NONE
    val on = devices.isNotEmpty()
    val open = LocalOpenConnect.current
    Surface(open, Modifier.minimumInteractiveComponentSize(), shape = MaterialTheme.shapes.large, color = if (on) Palette.OkSoft else if (none) MaterialTheme.colorScheme.surfaceVariant else Palette.AmberSoft) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (on) Icons.Rounded.Usb else Icons.Rounded.UsbOff, null, Modifier.size(18.dp), tint = if (on) Palette.Ok else if (none) Palette.Muted else Palette.Left)
            Spacer(Modifier.width(8.dp))
            Text(
                if (on) devices.joinToString(t("、")) { it.name } else if (none) t("屏幕键盘") else t("连接钢琴"),
                Modifier.widthIn(max = 180.dp), style = MaterialTheme.typography.labelLarge, color = if (on) Palette.OnOkSoft else if (none) Palette.Muted else Palette.OnAmberSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun iconOf(k: PlanItem.Kind): ImageVector = when (k) {
    PlanItem.Kind.WARMUP -> Icons.Rounded.SelfImprovement
    PlanItem.Kind.REVIEW -> Icons.Rounded.Refresh
    PlanItem.Kind.LESSON -> Icons.Rounded.School
    PlanItem.Kind.PIECE -> Icons.Rounded.MusicNote
    PlanItem.Kind.READING -> Icons.Rounded.Visibility
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(app: Container, start: (PlanItem) -> Unit, piece: (String) -> Unit, records: () -> Unit, library: () -> Unit, lessons: () -> Unit, import: () -> Unit) {
    val progress by app.progress.state.collectAsStateWithLifecycle()
    val items by app.library.items.collectAsStateWithLifecycle()
    val settings = app.settings.collectSettings()
    val levels = rememberSongLevels()
    fun titleOf(id: String) = items.firstOrNull { it.id == id }?.title ?: Songs.find(id)?.title ?: app.courses.pieceTitle(id)      // 会存进计划，用原文
    val packs by app.courses.packs.collectAsStateWithLifecycle()
    // 等课包读完再安排，否则会漏掉正在学的课包
    /** 自己导入的曲谱照原名显示，内置的和课包里的翻译。 */
    fun shown(id: String, title: String) = if (items.any { it.id == id }) title else t(title)
    LaunchedEffect(settings.level, settings.dailyGoalMinutes, LocalDate.now(), packs != null) { if (packs != null) app.progress.ensurePlan(settings, app.courses, ::titleOf) }
    val plan = progress.plan
    val todo = plan?.items?.firstOrNull { it.key !in plan.done }
    val minutes = progress.minutesOn(LocalDate.now())
    val goal = settings.dailyGoalMinutes
    // 计划做完但还没到目标时间，接着给下一课；到了再推荐去曲库随意弹
    val more = if (plan != null && todo == null && minutes < goal) DailyPlan.nextLessons(settings.level, progress.lessons.keys).firstOrNull() else null
    val recent = progress.pieces.entries.filter { it.value.lastPlayedAt > 0 }.sortedByDescending { it.value.lastPlayedAt }.mapNotNull { (id, p) -> titleOf(id)?.let { Triple(id, it, p) } }.take(4)
    val finished = progress.pieces.filter { it.value.learnedAll || it.value.bestPercent >= 90 }.keys
    val suggested = Songs.recommended(progress.lessons.keys, finished + recent.map { it.first }, settings.level).takeLast(4).reversed()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(when (LocalTime.now().hour) { in 5..10 -> t("早上好"); in 11..12 -> t("中午好"); in 13..17 -> t("下午好"); else -> t("晚上好") },
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            MidiChip(app)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Card(Modifier.widthIn(min = 340.dp).weight(1.7f), colors = CardDefaults.cardColors(containerColor = Palette.Night, contentColor = Color.White)) {
                Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (plan != null && todo == null) t("今天练完了") else t("今天练这些"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            if (plan != null) Text(if (more != null) t("还有时间的话，接着学：{0}", t(more.title)) else if (todo == null) t("想多弹一会儿，可以挑首喜欢的曲子") else t("大约 {0} 分钟", plan.items.filter { it.key !in plan.done }.sumOf { it.minutes }), color = Color.White.copy(alpha = 0.7f))
                        }
                        Button({ if (todo != null) start(todo) else if (more != null) start(PlanItem(PlanItem.Kind.LESSON, more.id, more.title, more.goal, 6)) else library() }, Modifier.height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = Palette.Amber, contentColor = Fixed.Ink)) {
                            Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp))
                            Text(if (more != null) t("接着学") else if (plan != null && todo == null) t("去曲库") else if (plan?.done.isNullOrEmpty()) t("开始") else t("继续"), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    plan?.items?.forEach { i ->
                        val done = i.key in plan.done
                        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(Color.White.copy(alpha = if (i == todo) 0.14f else 0.05f)).clickable { start(i) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (done) Icons.Rounded.CheckCircle else iconOf(i.kind), if (done) t("已完成") else null, Modifier.size(24.dp), tint = if (done) Color(0xFF6FD3A0) else Palette.Amber)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (i.kind == PlanItem.Kind.PIECE) shown(i.target, i.title) else t(i.title), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = if (done) 0.6f else 1f))
                                Text(t(i.reason), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.65f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(t("{0} 分钟", i.minutes), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.65f))
                        }
                    }
                }
            }
            Card(records, Modifier.widthIn(min = 240.dp).weight(1f), colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
                Column(Modifier.fillMaxWidth().padding(22.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator({ (minutes / goal.toFloat()).coerceIn(0f, 1f) }, Modifier.size(132.dp), strokeWidth = 12.dp, color = if (minutes >= goal) Palette.Ok else Palette.Amber, trackColor = Palette.Line, gapSize = 0.dp)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("$minutes", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                            Text(t("目标 {0} 分钟", goal), style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
                        }
                    }
                    val streak = progress.streak()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.LocalFireDepartment, null, Modifier.size(22.dp), tint = if (streak > 0) Palette.Left else Palette.Faint)
                        Spacer(Modifier.width(6.dp))
                        Text(if (streak > 0) t("连续 {0} 天", streak) else t("今天是第一天"), fontWeight = FontWeight.SemiBold)
                        Icon(Icons.Rounded.ChevronRight, t("查看练习记录"), tint = Palette.Muted)
                    }
                }
            }
        }
        if (recent.isNotEmpty()) PieceRow(t("最近在弹"), recent.map { (id, title, p) -> Triple(id, shown(id, title), if (p.nextStage.isNotEmpty()) t("下一步：{0}", t(p.nextStage)) else if (p.learnedAll) t("已学会") else if (p.bestPercent > 0) t("最好 {0}%", p.bestPercent) else t("练了 {0} 分钟", p.practiceMs / 60000)) }, piece)
        if (suggested.isNotEmpty()) PieceRow(t("适合你现在弹的"), suggested.map { Triple(it.id, t(it.title), "${t(it.composer)} · ${difficultyWord(levels[it.id] ?: (it.difficulty * 2))}") }, piece)
        Roadmap(progress.lessons.keys, lessons)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("有自己的曲谱？支持 MuseScore、MusicXML 和 MIDI。"), Modifier.weight(1f), color = Palette.Muted)
            OutlinedButton(import) { Icon(Icons.Rounded.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(t("导入曲谱")) }
        }
    }
}

/** 学习路线：每个单元学什么、学到哪了。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Roadmap(done: Set<String>, open: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(t("学习路线"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    val current = Lessons.units.firstOrNull { u -> u.lessons.any { it.id !in done } }
    // 八个单元：宽屏一行四个，窄屏一行两个，都能排满
    BoxWithConstraints { FlowRow(maxItemsInEachRow = if (maxWidth >= 760.dp) 4 else 2, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Lessons.units.forEachIndexed { i, u ->
            val n = u.lessons.count { it.id in done }
            val all = n == u.lessons.size
            Surface(open, Modifier.weight(1f), shape = MaterialTheme.shapes.medium, color = Palette.Card, border = if (u == current) BorderStroke(2.dp, Palette.Amber) else null) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (all) Icon(Icons.Rounded.CheckCircle, t("已学完"), Modifier.size(28.dp), tint = Palette.Ok)
                    else Box(Modifier.size(28.dp).clip(CircleShape).background(if (u == current) Palette.Amber else Palette.Line), Alignment.Center) { Text("${i + 1}", fontWeight = FontWeight.Bold, color = if (u == current) Fixed.Ink else Palette.Ink) }
                    Spacer(Modifier.width(10.dp))
                    Column { Text(t(u.title), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(t("{0} / {1} 课", n, u.lessons.size), style = MaterialTheme.typography.bodySmall, color = Palette.Muted) }
                }
            }
        }
    } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PieceRow(title: String, list: List<Triple<String, String, String>>, open: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        list.forEach { (id, t, note) ->
            Card({ open(id) }, Modifier.width(244.dp), colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) { Icon(Icons.Rounded.MusicNote, null, tint = Palette.Right) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(note, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
