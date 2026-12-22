package app.pianomaster.ui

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.UsbOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.content.Songs
import java.time.LocalDate
import java.time.LocalTime

@Composable
fun MidiChip(app: Container) {
    val devices by app.midi.devices.collectAsStateWithLifecycle()
    val on = devices.isNotEmpty()
    Surface(shape = MaterialTheme.shapes.large, color = if (on) Color(0xFFDDF3E6) else MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (on) Icons.Rounded.Usb else Icons.Rounded.UsbOff, null, Modifier.size(18.dp), tint = if (on) Palette.Ok else Palette.Muted)
            Spacer(Modifier.width(8.dp))
            Text(
                if (on) devices.joinToString("、") { it.name } else if (app.midi.supported) "未连接 MIDI 键盘" else "本设备不支持 MIDI",
                style = MaterialTheme.typography.labelLarge, color = if (on) Color(0xFF14613C) else Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(app: Container, open: (String) -> Unit, lesson: (String) -> Unit, reading: () -> Unit, import: () -> Unit) {
    val progress by app.progress.state.collectAsStateWithLifecycle()
    val items by app.library.items.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val minutes = ((progress.days[LocalDate.now().toString()] ?: 0) / 60000).toInt()
    val next = Lessons.all.firstOrNull { it.id !in progress.lessons }
    val recent = progress.pieces.entries.sortedByDescending { it.value.lastPlayedAt }.mapNotNull { (id, p) ->
        val title = items.firstOrNull { it.id == id }?.let { it.title to it.composer } ?: Songs.find(id)?.let { it.title to it.composer }
        title?.let { Triple(id, it, p) }
    }.take(6)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(when (LocalTime.now().hour) { in 5..10 -> "早上好"; in 11..12 -> "中午好"; in 13..17 -> "下午好"; else -> "晚上好" },
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            MidiChip(app)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Card(Modifier.widthIn(min = 260.dp).weight(1f).height(168.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Row(Modifier.fillMaxSize().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator({ (minutes / settings.dailyGoalMinutes.toFloat()).coerceIn(0f, 1f) }, Modifier.size(104.dp), strokeWidth = 10.dp,
                            color = if (minutes >= settings.dailyGoalMinutes) Palette.Ok else Palette.Amber, trackColor = Palette.Line, gapSize = 0.dp)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("$minutes", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("分钟", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                        }
                    }
                    Spacer(Modifier.width(20.dp))
                    Column {
                        Text("今日练习", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("目标 ${settings.dailyGoalMinutes} 分钟", color = Palette.Muted, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(8.dp))
                        val streak = progress.streak()
                        Text(if (streak > 0) "已连续练习 $streak 天" else "弹起来就开始计时", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Card(Modifier.widthIn(min = 300.dp).weight(1.3f).height(168.dp), colors = CardDefaults.cardColors(containerColor = Palette.Ink, contentColor = Color.White)) {
                Column(Modifier.fillMaxSize().padding(20.dp)) {
                    Text(if (next == null) "课程已全部完成" else "继续课程", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.7f))
                    Text(next?.title ?: "识谱练习", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(next?.goal ?: "随机出题，提高看谱速度", color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.weight(1f))
                    Button({ if (next != null) lesson(next.id) else reading() }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Palette.Amber, contentColor = Palette.Ink)) {
                        Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("开始")
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("最近练习", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            OutlinedButton(import) { Icon(Icons.Rounded.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("导入曲谱") }
        }
        if (recent.isEmpty()) Text("还没有练过曲子。可以从曲库里挑一首，或者导入自己的 MuseScore 曲谱。", color = Palette.Muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            recent.forEach { (id, t, p) ->
                Card({ open(id) }, Modifier.width(250.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.MusicNote, null, tint = Palette.Right)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.first, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (p.bestPercent > 0) "最好 ${p.bestPercent}% · 练了 ${p.practiceMs / 60000} 分钟" else "练了 ${p.practiceMs / 60000} 分钟",
                                style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
