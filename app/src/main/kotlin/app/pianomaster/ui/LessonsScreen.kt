package app.pianomaster.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.skipLesson
import app.pianomaster.score.content.BuiltinCourse
import app.pianomaster.score.content.Lesson
import app.pianomaster.score.content.LessonUnit
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.t

/** 课程页要显示的一门课：内置的入门课程或一个课包。 */
private class Shown(val id: String, val title: String, val about: String, val units: List<LessonUnit>, val next: String?) { val lessons = units.flatMap { it.lessons } }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LessonsScreen(app: Container, open: (String) -> Unit, import: () -> Unit, edit: (String) -> Unit, reading: () -> Unit) {
    val progress by app.progress.state.collectAsStateWithLifecycle()
    val packs by app.courses.packs.collectAsStateWithLifecycle()
    val selected by app.courses.selected.collectAsStateWithLifecycle()
    val first = app.settings.collectSettings().level.firstLesson
    var exporting by remember { mutableStateOf<Shown?>(null) }
    var deleting by remember { mutableStateOf<Shown?>(null) }

    // 有基础的人从自己的起点往后学，前面的课随时可以回来看
    val next = (Lessons.all.dropWhile { it.id != first }.firstOrNull { it.id !in progress.lessons } ?: Lessons.all.firstOrNull { it.id !in progress.lessons })?.id
    val all = listOf(Shown(BuiltinCourse.ID, t(BuiltinCourse.TITLE), t("已经会的可以点右边的圆圈跳过。"), Lessons.units, next)) + packs.orEmpty().map { p ->
        Shown(p.id, t(p.title), listOf(t(p.info.about), p.info.author.takeIf { it.isNotBlank() }?.let { t("作者：{0}", t(it)) }, t(p.info.credits)).filterNot { it.isNullOrBlank() }.joinToString("\n"), p.units, app.courses.upNext(progress, p)?.id)
    }
    val course = all.firstOrNull { it.id == selected } ?: all[0]
    fun learned(s: Shown) = s.lessons.count { it.id in progress.lessons }

    LazyVerticalGrid(GridCells.Adaptive(340.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp)) {
                Text(t("课程"), Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.headlineMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tool(t("识谱练习"), Icons.Rounded.Visibility, reading)
                    Tool(t("导入课包"), Icons.Rounded.FileOpen, import)
                    Tool(t("做课包"), Icons.Rounded.Add) { edit("") }
                }
            }
        }
        if (all.size > 1) item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                all.forEach { c -> CourseCard(c.title, learned(c), c.lessons.size, c.id == course.id) { app.courses.selected.value = c.id } }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(course.title, style = MaterialTheme.typography.titleLarge)
                    Text(t("学会 {0} / {1} 课", learned(course), course.lessons.size) .let { if (course.id == BuiltinCourse.ID) t("{0}。{1}", it, course.about) else it }, color = Palette.Muted)
                    if (course.id != BuiltinCourse.ID && course.about.isNotEmpty()) Text(course.about, color = Palette.Muted)
                    if (all.size == 1) Text(t("还可以导入别人做好的课包，或者从曲库挑几首曲子、写上讲解，自己做一个。"), color = Palette.Muted)
                }
                CourseMenu(course.id != BuiltinCourse.ID, { exporting = course }, { edit(course.id) }) { deleting = course }
            }
        }
        course.units.forEachIndexed { i, u ->
            if (u.title.isNotBlank()) item(span = { GridItemSpan(maxLineSpan) }) { Text("${i + 1}. ${t(u.title)}", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleLarge) }
            items(u.lessons, key = { it.id }) { l -> LessonCard(l, l.id in progress.lessons, l.id == course.next, { open(l.id) }) { app.progress.skipLesson(l.id, it) } }
        }
    }

    exporting?.let { c -> CourseExportDialog(app, c.id, c.title) { exporting = null } }
    deleting?.let { c ->
        val paired = app.mac.data.collectAsStateWithLifecycle().value.mac != null
        AlertDialog({ deleting = null }, title = { Text(t("删除课包“{0}”？", c.title)) },
            text = { Text((if (paired) t("已配对的 Mac 上也会一起删除。") else "") + t("学习进度会保留，以后重新导入同一个课包，可以接着学。")) },
            confirmButton = { TextButton({ app.library.remove(c.id); app.courses.selected.value = BuiltinCourse.ID; deleting = null }) { Text(t("删除"), color = Palette.Bad) } },
            dismissButton = { TextButton({ deleting = null }) { Text(t("取消")) } })
    }
}

@Composable
private fun Tool(label: String, icon: ImageVector, run: () -> Unit) = OutlinedButton(run) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(label) }

@Composable
private fun CourseCard(title: String, done: Int, total: Int, on: Boolean, pick: () -> Unit) = Surface(
    pick, Modifier.width(232.dp).semantics { selected = on }, shape = MaterialTheme.shapes.medium, color = if (on) MaterialTheme.colorScheme.secondaryContainer else Palette.Card,
    border = if (on) BorderStroke(2.dp, Palette.Right) else null,
) {
    Column(Modifier.padding(14.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(t("{0} / {1} 课", done, total), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        LinearProgressIndicator({ if (total == 0) 0f else done / total.toFloat() }, Modifier.fillMaxWidth().padding(top = 8.dp).height(6.dp), color = Palette.Ok, trackColor = Palette.Line, gapSize = 0.dp, drawStopIndicator = {})
    }
}

@Composable
private fun CourseMenu(mine: Boolean, export: () -> Unit, edit: () -> Unit, delete: () -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, t("课包操作"), tint = Palette.Muted) }
    DropdownMenu(open, { open = false }) {
        DropdownMenuItem({ Text(t("导出课包")) }, { open = false; export() })
        if (mine) {
            DropdownMenuItem({ Text(t("编辑")) }, { open = false; edit() })
            DropdownMenuItem({ Text(t("删除"), color = Palette.Bad) }, { open = false; delete() })
        }
    }
}

@Composable
private fun LessonCard(l: Lesson, done: Boolean, current: Boolean, open: () -> Unit, skip: (Boolean) -> Unit) =
    Card(open, colors = CardDefaults.cardColors(containerColor = if (current) Palette.Night else Palette.Card, contentColor = if (current) Color.White else Palette.Ink)) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (current) Icons.Rounded.PlayCircle else Icons.Rounded.School, null, Modifier.size(28.dp), tint = if (current) Palette.Amber else if (done) Palette.Ok else Palette.Faint)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(t(l.title), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (l.goal.isNotBlank()) Text(t(l.goal), style = MaterialTheme.typography.bodySmall, color = if (current) Color.White.copy(alpha = 0.75f) else Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ skip(!done) }) {
                Icon(if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, if (done) t("取消已会") else t("标为已会"), tint = if (done) Palette.Ok else if (current) Color.White.copy(alpha = 0.6f) else Palette.Faint)
            }
        }
    }
