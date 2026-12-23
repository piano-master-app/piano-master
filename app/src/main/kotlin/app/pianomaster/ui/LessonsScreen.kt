package app.pianomaster.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.skipLesson
import app.pianomaster.score.content.Lessons

@Composable
fun LessonsScreen(app: Container, open: (String) -> Unit, reading: () -> Unit) {
    val progress by app.progress.state.collectAsStateWithLifecycle()
    val first = app.settings.collectSettings().level.firstLesson
    // 有基础的人从自己的起点往后学，前面的课随时可以回来看
    val next = (Lessons.all.dropWhile { it.id != first }.firstOrNull { it.id !in progress.lessons } ?: Lessons.all.firstOrNull { it.id !in progress.lessons })?.id
    LazyVerticalGrid(GridCells.Adaptive(300.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("入门课程", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("学会 ${progress.learned.size} / ${Lessons.all.size} 课。已经会的可以点右边的勾跳过。", color = Palette.Muted)
                }
                OutlinedButton(reading) { Icon(Icons.Rounded.Visibility, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("识谱练习") }
            }
        }
        Lessons.units.forEachIndexed { i, u ->
            item(span = { GridItemSpan(maxLineSpan) }) { Text("${i + 1}. ${u.title}", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
            items(u.lessons, key = { it.id }) { l ->
                val done = l.id in progress.lessons
                val current = l.id == next
                Card({ open(l.id) }, colors = CardDefaults.cardColors(containerColor = if (current) Palette.Ink else Color.White, contentColor = if (current) Color.White else Palette.Ink)) {
                    Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (current) Icons.Rounded.PlayCircle else Icons.Rounded.School, null, Modifier.size(28.dp), tint = if (current) Palette.Amber else if (done) Palette.Ok else Color(0xFFC9C4B7))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(l.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(l.goal, style = MaterialTheme.typography.bodySmall, color = if (current) Color.White.copy(alpha = 0.75f) else Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton({ app.progress.skipLesson(l.id, !done) }) {
                            Icon(if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, if (done) "取消已会" else "标为已会", tint = if (done) Palette.Ok else if (current) Color.White.copy(alpha = 0.6f) else Color(0xFFC9C4B7))
                        }
                    }
                }
            }
        }
    }
}
