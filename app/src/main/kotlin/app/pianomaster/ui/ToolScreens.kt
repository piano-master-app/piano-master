package app.pianomaster.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.FingerMode
import app.pianomaster.data.Settings
import app.pianomaster.practice.KeyState
import app.pianomaster.score.ChordNames

private class ReadingLevel(val name: String, val note: String, val pool: List<Int>, val treble: Boolean)

private fun naturals(r: IntRange) = r.filter { !isBlack(it) }
private val readingLevels = listOf(
    ReadingLevel("高音谱号 · 初级", "中央 C 到高音 C", naturals(60..72), true),
    ReadingLevel("低音谱号 · 初级", "低音 C 到中央 C", naturals(48..60), false),
    ReadingLevel("高音谱号 · 全部", "包含上加线和下加线", naturals(57..84), true),
    ReadingLevel("低音谱号 · 全部", "包含上加线和下加线", naturals(36..64), false),
    ReadingLevel("高音谱号 · 升降号", "加入黑键", (57..84).toList(), true),
    ReadingLevel("低音谱号 · 升降号", "加入黑键", (36..64).toList(), false),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadingTrainer(app: Container, back: () -> Unit) {
    HideStatusBar()
    var level by remember { mutableStateOf<ReadingLevel?>(null) }
    var run by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    val l = level
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (l == null) back() else { level = null; result = null } }) { Icon(Icons.Rounded.Close, "关闭") }
            Text(l?.name ?: "识谱练习", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            MidiChip(app)
        }
        val r = result
        when {
            l == null -> FlowRow(Modifier.padding(24.dp).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                readingLevels.forEach { v ->
                    Card({ level = v; run++ }, Modifier.width(280.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.padding(18.dp)) { Text(v.name, fontWeight = FontWeight.SemiBold); Text(v.note, color = Palette.Muted, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            r != null -> Center {
                Stars(when { r.first >= 19 -> 3; r.first >= 16 -> 2; r.first >= 12 -> 1; else -> 0 }, 56)
                Text("一次答对 ${r.first} / 20", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("平均每个音 %.1f 秒".format(r.second / 20000.0), color = Palette.Muted)
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton({ level = null; result = null }) { Text("换个级别") }
                    Button({ result = null; run++ }) { Text("再来一组") }
                }
            }
            else -> key(run) { ReadNotes(app, "按下对应的琴键", l.pool, 20, false, {}, l.treble) { ok, ms -> result = ok to ms } }
        }
    }
}

@Composable
fun FreePlayScreen(app: Container) {
    val keys = rememberKeyInput(app) { null }
    keys.first.version
    val down = (21..108).filter { keys.first.keys[it] != KeyState.NONE }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("自由弹奏", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            MidiChip(app)
        }
        Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
            Column(Modifier.width(300.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(ChordNames.of(down) ?: down.joinToString(" ") { ChordNames.pitchName(it) }.ifEmpty { "弹几个音试试" },
                    style = if (down.isEmpty()) MaterialTheme.typography.titleLarge else MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold,
                    color = if (down.isEmpty()) Palette.Muted else Palette.Ink)
                if (ChordNames.of(down) != null) Text(down.joinToString(" ") { ChordNames.pitchName(it) }, color = Palette.Muted, style = MaterialTheme.typography.titleMedium)
            }
            Column(Modifier.widthIn(max = 360.dp)) {
                StaffView(down.filter { it >= 60 }, Modifier.fillMaxWidth().height(150.dp), chord = true, treble = true)
                StaffView(down.filter { it < 60 }, Modifier.fillMaxWidth().height(150.dp), chord = true, treble = false)
            }
        }
        PianoKeyboard(remember { KeyLayout(36..96) }, keys.first, Modifier.fillMaxWidth().height(200.dp), onDown = keys.second,
            onUp = { app.synth.noteOff(it); keys.first.set(it, KeyState.NONE) })
    }
}

@Composable
fun SettingsScreen(app: Container) {
    val s by app.settings.state.collectAsStateWithLifecycle()
    val devices by app.midi.devices.collectAsStateWithLifecycle()
    var licenses by remember { mutableStateOf(false) }
    fun set(f: (Settings) -> Settings) = app.settings.update(f)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("设置", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Group("MIDI 键盘") {
            Text(
                if (devices.isNotEmpty()) "已连接：" + devices.joinToString("、") { it.name }
                else "用 USB 线连接电钢琴或 MIDI 键盘，插上后自动识别。平板需要支持 OTG；电钢琴用 USB-B 口（标有 USB TO HOST）。",
                color = Palette.Muted,
            )
            Switcher("平板播放我弹的声音", "电钢琴自己会响，通常不用开；接无音源的 MIDI 键盘时打开。", s.monitorMidi) { v -> set { it.copy(monitorMidi = v) } }
            Switcher("伴奏由电钢琴发声", if (devices.any { it.canPlay }) "试听和伴奏的声音送到电钢琴。" else "连接支持双向 MIDI 的电钢琴后可用。", s.playOnInstrument && devices.any { it.canPlay }, devices.any { it.canPlay }) { v -> set { it.copy(playOnInstrument = v) } }
            Slide("延迟补偿", "${s.latencyMs} 毫秒", "跟拍模式总被判“偏晚”时调大。", s.latencyMs.toFloat(), 0f..150f) { v -> set { it.copy(latencyMs = Math.round(v / 5) * 5) } }
        }
        Group("声音") {
            Slide("钢琴音量", "${Math.round(s.volume * 100)}%", null, s.volume, 0f..1f) { v -> set { it.copy(volume = v) } }
            Slide("节拍器音量", "${Math.round(s.clickVolume * 100)}%", null, s.clickVolume, 0f..1f) { v -> set { it.copy(clickVolume = v) } }
        }
        Group("显示") {
            Switcher("键盘上显示音名", null, s.showNoteNames) { v -> set { it.copy(showNoteNames = v) } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("推荐指法"); Text("曲谱没有标指法时自动推荐，蓝灰色显示。曲谱自带的标注始终保留。", style = MaterialTheme.typography.bodySmall, color = Palette.Muted) }
                Spacer(Modifier.width(16.dp))
                Segments(FingerMode.entries, s.fingers, { it.label }) { v -> set { it.copy(fingers = v) } }
            }
        }
        Group("练习目标") {
            Slide("每天练习", "${s.dailyGoalMinutes} 分钟", null, s.dailyGoalMinutes.toFloat(), 5f..120f) { v -> set { it.copy(dailyGoalMinutes = Math.round(v / 5) * 5) } }
        }
        TextButton({ licenses = true }) { Text("开源许可") }
    }
    if (licenses) {
        val context = LocalContext.current
        val text = remember { context.assets.open("licenses/NOTICE.txt").bufferedReader().readText() }
        AlertDialog({ licenses = false }, confirmButton = { TextButton({ licenses = false }) { Text("关闭") } }, title = { Text("开源许可") }, text = { Text(text, Modifier.verticalScroll(rememberScrollState())) })
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) = Card(Modifier.widthIn(max = 720.dp).fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun Switcher(title: String, note: String?, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title); note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Muted) } }
    Spacer(Modifier.width(16.dp))
    Switch(on, change, enabled = enabled)
}

@Composable
private fun Slide(title: String, value: String, note: String?, v: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit) = Column {
    Row { Text(title, Modifier.weight(1f)); Text(value, color = Palette.Muted) }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Muted) }
    Slider(v, change, valueRange = range)
}
