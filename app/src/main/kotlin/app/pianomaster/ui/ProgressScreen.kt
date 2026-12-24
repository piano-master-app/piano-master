package app.pianomaster.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.Progress
import app.pianomaster.data.minutesOn
import app.pianomaster.score.content.Lessons
import java.time.LocalDate
import app.pianomaster.score.t
import app.pianomaster.score.Lang
import java.time.format.DateTimeFormatter
import java.util.Locale

private class Milestone(val title: String, val reached: Boolean)

private fun milestones(p: Progress): List<Milestone> {
    val total = p.days.values.sum() / 60000
    val learned = p.pieces.count { it.value.learnedAll }
    var best = 0; var run = 0; var prev: LocalDate? = null
    p.days.filter { it.value > 0 }.keys.map(LocalDate::parse).sorted().forEach { d -> run = if (prev?.plusDays(1) == d) run + 1 else 1; best = maxOf(best, run); prev = d }
    return listOf(
        Milestone(t("弹响第一段旋律"), "start-1" in p.lessons && p.learned.containsKey("start-1")), Milestone(t("学会看五线谱"), "staff-2" in p.learned),
        Milestone(t("第一次双手合奏"), "both-1" in p.learned), Milestone(t("完整学会一首曲子"), learned >= 1), Milestone(t("学会五首曲子"), learned >= 5),
        Milestone(t("连续练习 3 天"), best >= 3), Milestone(t("连续练习 7 天"), best >= 7), Milestone(t("连续练习 30 天"), best >= 30),
        Milestone(t("累计练习 1 小时"), total >= 60), Milestone(t("累计练习 10 小时"), total >= 600), Milestone(t("有一首弹到满分"), p.pieces.any { it.value.bestPercent >= 100 && it.value.bestSpeed >= 1.0 }),
        Milestone(t("学完全部课程"), Lessons.all.all { it.id in p.learned }),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProgressScreen(app: Container, back: () -> Unit) {
    val p by app.progress.state.collectAsStateWithLifecycle()
    val goal = app.settings.collectSettings().dailyGoalMinutes
    val total = (p.days.values.sum() / 60000).toInt()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("返回")) }
            Text(t("练习记录"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            BoxWithConstraints {
                // 四个数字：宽屏一行，窄屏两行，都排满
                FlowRow(maxItemsInEachRow = if (maxWidth >= 760.dp) 4 else 2, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val w = Modifier.weight(1f)
                    Tile(t("{0} 天", p.streak()), t("连续练习"), w); Tile(if (total >= 60) t("{0} 小时 {1} 分", total / 60, total % 60) else t("{0} 分钟", total), t("累计练习"), w)
                    Tile("${Lessons.all.count { it.id in p.learned }} / ${Lessons.all.size}", t("入门课程"), w); Tile(t("{0} 首", p.pieces.count { it.value.learnedAll }), t("完整学会的曲子"), w)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Panel(t("最近 14 天"), Modifier.widthIn(min = 320.dp).weight(1.4f).fillMaxRowHeight()) { DailyBars(p, goal) }
                Panel(t("最近 5 周"), Modifier.widthIn(min = 320.dp).weight(1f).fillMaxRowHeight()) { Weeks(p, goal) }
            }
            Panel(t("里程碑"), Modifier.fillMaxWidth()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    milestones(p).forEach { m ->
                        Row(Modifier.clip(MaterialTheme.shapes.small).background(if (m.reached) Palette.AmberSoft else Palette.Background).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.EmojiEvents, if (m.reached) t("已达成") else t("未达成"), Modifier.size(20.dp), tint = if (m.reached) Palette.Amber else Palette.Faint)
                            Spacer(Modifier.width(8.dp))
                            Text(m.title, color = if (m.reached) Palette.Ink else Palette.Muted, fontWeight = if (m.reached) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun Tile(value: String, label: String, modifier: Modifier) = Card(modifier, colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
    Column(Modifier.fillMaxWidth().height(104.dp).padding(horizontal = 18.dp), Arrangement.Center) { Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold); Text(label, color = Palette.Muted) }
}

@Composable
private fun Panel(title: String, modifier: Modifier, content: @Composable () -> Unit) = Card(modifier, colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold); content() }
}

/** 每天练习分钟数，点一根柱子看具体数值；虚线是每日目标。 */
@Composable
private fun DailyBars(p: Progress, goal: Int) {
    val today = LocalDate.now()
    val days = (13 downTo 0).map { today.minusDays(it.toLong()) }
    val minutes = days.map { p.minutesOn(it) }
    var picked by remember { mutableIntStateOf(13) }
    val measurer = rememberTextMeasurer()
    val top = maxOf(goal * 1.25f, minutes.max() * 1.1f, 10f)
    val d = days[picked]
    Text(t("{0}　{1} 分钟", shortDay(d), minutes[picked]), color = Palette.Ink)
    Canvas(Modifier.fillMaxWidth().height(170.dp).pointerInput(Unit) { detectTapGestures { picked = (it.x / size.width * 14).toInt().coerceIn(0, 13) } }
        .semantics { contentDescription = t("最近 14 天每天练习分钟数：") + days.zip(minutes).joinToString(t("，")) { (a, b) -> t("{0}　{1} 分钟", shortDay(a), b) } }) {
        val foot = 22.dp.toPx()
        val h = size.height - foot
        val slot = size.width / 14
        val w = minOf(slot * 0.55f, 22.dp.toPx())
        val small = TextStyle(color = Palette.Muted, fontSize = 11.sp)
        drawLine(Palette.Line, Offset(0f, h), Offset(size.width, h), 1.dp.toPx())
        minutes.forEachIndexed { i, m ->
            val x = slot * i + (slot - w) / 2
            val bar = m / top * h
            if (m > 0) {
                val r = minOf(4.dp.toPx(), bar)
                // 只有顶端是圆角，底端贴着基线
                drawRoundRect(if (i == picked) Palette.Right else Palette.Right.copy(alpha = 0.55f), Offset(x, h - bar), Size(w, bar), CornerRadius(r))
                drawRect(if (i == picked) Palette.Right else lerp(Palette.Card, Palette.Right, 0.55f), Offset(x, h - bar + r), Size(w, bar - r))
            }
            if (i % 3 == 1) measurer.measure(t("{0}日", days[i].dayOfMonth), small).let { t -> drawText(t, topLeft = Offset(slot * i + (slot - t.size.width) / 2, h + 4.dp.toPx())) }
        }
        val y = h - goal / top * h
        drawLine(Palette.Muted, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        measurer.measure(t("目标 {0} 分钟", goal), small).let { t -> drawText(t, topLeft = Offset(0f, y - t.size.height - 2.dp.toPx())) }
    }
}

/** 日历：颜色越深练得越久，今天有描边。 */
@Composable
private fun Weeks(p: Progress, goal: Int) {
    val today = LocalDate.now()
    val monday = today.minusDays((today.dayOfWeek.value - 1).toLong()).minusWeeks(4)
    var picked by remember { mutableIntStateOf(-1) }
    Text(if (picked < 0) t("颜色越深，练得越久") else monday.plusDays(picked.toLong()).let { t("{0}　{1} 分钟", shortDay(it), p.minutesOn(it)) }, color = if (picked < 0) Palette.Muted else Palette.Ink)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) { listOf(t("一‖星期"), t("二‖星期"), t("三‖星期"), t("四‖星期"), t("五‖星期"), t("六‖星期"), t("日‖星期")).forEach { Box(Modifier.weight(1f), Alignment.Center) { Text(it, style = MaterialTheme.typography.labelSmall, color = Palette.Muted) } } }
        repeat(5) { w ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                repeat(7) { i ->
                    val n = w * 7 + i
                    val day = monday.plusDays(n.toLong())
                    val m = p.minutesOn(day)
                    val color = when { day > today -> Color.Transparent; m == 0 -> MaterialTheme.colorScheme.surfaceVariant; else -> lerp(Palette.RightSoft, Palette.Right, (m / goal.toFloat()).coerceIn(0f, 1f)) }
                    Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(6.dp)).background(color).clickable(enabled = day <= today) { picked = n }
                        .semantics { contentDescription = t("{0}　{1} 分钟", shortDay(day), m) }, Alignment.Center) {
                        if (day == today) Text(t("今"), style = MaterialTheme.typography.labelSmall, color = if (m >= goal * 0.6f) (if (Palette.dark) Fixed.Ink else Color.White) else Palette.Ink)
                    }
                }
            }
        }
    }
}

/** 12 月 24 日 / Dec 24。 */
private fun shortDay(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern(t("M 月 d 日"), Locale.forLanguageTag(Lang.code)))
