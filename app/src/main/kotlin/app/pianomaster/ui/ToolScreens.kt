package app.pianomaster.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.selection.toggleable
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.FingerMode
import app.pianomaster.data.Instrument
import app.pianomaster.data.Settings
import app.pianomaster.data.ThemeMode
import app.pianomaster.data.markPlan
import app.pianomaster.reminder.Reminder
import app.pianomaster.score.Level
import app.pianomaster.score.Naming
import app.pianomaster.score.PlanItem
import app.pianomaster.practice.KeyState
import app.pianomaster.score.ChordNames
import app.pianomaster.score.t
import app.pianomaster.score.Lang

private class ReadingLevel(val name: String, val note: String, val pool: List<Int>, val treble: Boolean)

private fun naturals(r: IntRange) = r.filter { !isBlack(it) }
private val readingLevels get() = listOf(
    ReadingLevel(t("高音谱号 · 初级"), t("中央 C 到高音 C"), naturals(60..72), true),
    ReadingLevel(t("低音谱号 · 初级"), t("低音 C 到中央 C"), naturals(48..60), false),
    ReadingLevel(t("高音谱号 · 全部"), t("包含上加线和下加线"), naturals(57..84), true),
    ReadingLevel(t("低音谱号 · 全部"), t("包含上加线和下加线"), naturals(36..64), false),
    ReadingLevel(t("高音谱号 · 升降号"), t("加入黑键"), (57..84).toList(), true),
    ReadingLevel(t("低音谱号 · 升降号"), t("加入黑键"), (36..64).toList(), false),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadingTrainer(app: Container, quick: Boolean, back: () -> Unit) {
    CountPractice(app, Unit)
    // 每日计划里的识谱直接开始，难度跟着课程走
    val lessons = app.progress.value.lessons
    var level by remember { mutableStateOf(if (!quick) null else readingLevels[if ("staff-3" in lessons && System.currentTimeMillis() / 86_400_000 % 2 == 0L) 1 else 0]) }
    var run by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    val l = level
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (l == null || quick) back() else { level = null; result = null } }) { Icon(Icons.Rounded.Close, t("关闭")) }
            Text(l?.name ?: t("识谱练习"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            MidiChip(app)
        }
        val r = result
        when {
            l == null -> FlowRow(Modifier.padding(24.dp).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                readingLevels.forEach { v ->
                    Card({ level = v; run++ }, Modifier.width(280.dp), colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
                        Column(Modifier.padding(18.dp)) { Text(v.name, fontWeight = FontWeight.SemiBold); Text(v.note, color = Palette.Muted, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            r != null -> Center {
                Stars(when { r.first >= 19 -> 3; r.first >= 16 -> 2; r.first >= 12 -> 1; else -> 0 }, 56)
                Text(t("一次答对 {0} / 20", r.first), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(t("平均每个音 %.1f 秒").format(r.second / 20000.0), color = Palette.Muted)
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (quick) { OutlinedButton({ result = null; run++ }) { Text(t("再来一组")) }; Button(back) { Text(t("完成")) } }
                    else { OutlinedButton({ level = null; result = null }) { Text(t("换个级别")) }; Button({ result = null; run++ }) { Text(t("再来一组")) } }
                }
            }
            else -> key(run) { ReadNotes(app, t("按下对应的琴键"), l.pool, 20, false, {}, l.treble) { ok, ms -> result = ok to ms; app.progress.markPlan(PlanItem.Kind.READING, "quick") } }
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
            Text(t("自由弹奏"), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            MidiChip(app)
        }
        Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
            Column(Modifier.width(300.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(ChordNames.of(down) ?: down.joinToString(" ") { ChordNames.pitchName(it) }.ifEmpty { t("弹几个音试试") },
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
fun SettingsScreen(app: Container, openMac: () -> Unit) {
    val s by app.settings.state.collectAsStateWithLifecycle()
    val devices by app.midi.devices.collectAsStateWithLifecycle()
    var licenses by remember { mutableStateOf(false) }
    fun set(f: (Settings) -> Settings) = app.settings.update(f)
    val groups: Map<String, @Composable () -> Unit> = mapOf(
        t("学习") to {
            Group(t("学习")) {
                Pick(t("起点"), Level.entries, s.level, { t(it.label) }) { v -> set { it.copy(level = v) } }
                Slide(t("每天练习"), t("{0} 分钟", s.dailyGoalMinutes), null, s.dailyGoalMinutes.toFloat(), 5f..60f) { v -> set { it.copy(dailyGoalMinutes = Math.round(v / 5) * 5) } }
                ReminderRow(app)
            }
        },
        t("钢琴") to {
            Group(t("钢琴")) {
                Pick(t("我用的琴"), Instrument.entries, s.instrument, { it.label }) { v -> set { it.copy(instrument = v, monitorMidi = if (v == Instrument.CONTROLLER) true else it.monitorMidi) } }
                val open = LocalOpenConnect.current
                OutlinedButton(open) { Text(t("打开连接向导")) }
                Text(
                    if (devices.isNotEmpty()) t("已连接：{0}", devices.joinToString(t("、")) { it.name })
                    else t("用 USB 线连接电钢琴或 MIDI 键盘，插上后自动识别。平板需要支持 OTG；电钢琴用 USB-B 口（标有 USB TO HOST）。"),
                    color = Palette.Muted,
                )
                Switcher(t("平板播放我弹的声音"), t("电钢琴自己会响，通常不用开；接无音源的 MIDI 键盘时打开。"), s.monitorMidi) { v -> set { it.copy(monitorMidi = v) } }
                Switcher(t("伴奏由电钢琴发声"), if (devices.any { it.canPlay }) t("试听和伴奏的声音送到电钢琴。") else t("连接支持双向 MIDI 的电钢琴后可用。"), s.playOnInstrument && devices.any { it.canPlay }, devices.any { it.canPlay }) { v -> set { it.copy(playOnInstrument = v) } }
                Slide(t("延迟补偿"), t("{0} 毫秒", s.latencyMs), t("跟拍模式总被判“偏晚”时调大。"), s.latencyMs.toFloat(), 0f..150f) { v -> set { it.copy(latencyMs = Math.round(v / 5) * 5) } }
            }
        },
        "Mac" to {
            Group("Mac") {
                val link by app.mac.data.collectAsStateWithLifecycle()
                val state by app.mac.state.collectAsStateWithLifecycle()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(link.mac?.name ?: t("还没有连接 Mac"))
                        Text(if (link.mac == null) t("曲谱和练习记录自动同步，拍的谱子交给 Mac 识别。") else macStatus(state, link.lastSync), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    }
                    OutlinedButton(openMac) { Text(if (link.mac == null) t("连接 Mac") else t("管理")) }
                }
            }
        },
        t("声音") to {
            Group(t("声音")) {
                Slide(t("钢琴音量"), "${Math.round(s.volume * 100)}%", null, s.volume, 0f..1f) { v -> set { it.copy(volume = v) } }
                Slide(t("节拍器音量"), "${Math.round(s.clickVolume * 100)}%", null, s.clickVolume, 0f..1f) { v -> set { it.copy(clickVolume = v) } }
            }
        },
        t("显示") to {
            Group(t("显示")) {
                Pick(t("语言"), listOf(null) + Lang.all.keys, s.language, { if (it == null) t("跟随系统") else Lang.all.getValue(it) }) { v -> set { it.copy(language = v) } }
                Pick(t("主题"), ThemeMode.entries, s.theme, { it.label }) { v -> set { it.copy(theme = v) } }
                Pick(t("音名写法"), Naming.entries, s.naming, { t(it.label) }) { v -> set { it.copy(naming = v) } }
                Switcher(t("键盘上显示音名"), null, s.showNoteNames) { v -> set { it.copy(showNoteNames = v) } }
                Switcher(t("五线谱音符旁标音名"), t("刚学识谱时可以打开，熟练后关掉。"), s.namesOnScore) { v -> set { it.copy(namesOnScore = v) } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(t("推荐指法")); Text(t("曲谱没有标指法时自动推荐，蓝灰色显示。曲谱自带的标注始终保留。"), style = MaterialTheme.typography.bodySmall, color = Palette.Muted) }
                    Spacer(Modifier.width(16.dp))
                    Segments(FingerMode.entries, s.fingers, { it.label }) { v -> set { it.copy(fingers = v) } }
                }
            }
        },
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 宽屏分两栏，少滚动；窄屏一栏
        val two = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(t("设置"), style = MaterialTheme.typography.headlineMedium)
            if (two) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for (side in listOf(listOf(t("学习"), t("显示"), "Mac"), listOf(t("钢琴"), t("声音")))) Column(Modifier.weight(1f), Arrangement.spacedBy(16.dp)) { side.forEach { groups.getValue(it)() } }
            } else groups.values.forEach { it() }
            TextButton({ licenses = true }) { Text(t("开源许可")) }
        }
    }
    if (licenses) Licenses { licenses = false }
}

/** 声明和各许可证全文，内容来自 assets/licenses。 */
@Composable
private fun Licenses(close: () -> Unit) {
    val context = LocalContext.current
    val files = remember { context.assets.list("licenses").orEmpty().filter { it.endsWith(".txt") && !it.startsWith("NOTICE.en") }.sortedBy { if (it == "NOTICE.txt") "" else it } }
    var file by rememberSaveable { mutableStateOf("NOTICE.txt") }
    val text = remember(file) { context.assets.open("licenses/" + if (file == "NOTICE.txt" && Lang.code != Lang.SOURCE) "NOTICE.en.txt" else file).bufferedReader().readText() }
    AlertDialog(close, confirmButton = { TextButton(close) { Text(t("关闭")) } }, title = { Text(t("开源许可")) }, modifier = Modifier.widthIn(max = 720.dp), properties = DialogProperties(usePlatformDefaultWidth = false), text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                for (f in files) FilterChip(f == file, { file = f }, { Text(if (f == "NOTICE.txt") t("声明") else f.removeSuffix(".txt")) })
            }
            key(file) { SelectionContainer(Modifier.verticalScroll(rememberScrollState())) { Text(text) } }
        }
    })
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) = Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}

/** 名称在左、选项在右；放不下时选项换到下一行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Pick(title: String, items: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) = FlowRow(
    Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(6.dp),
) {
    Text(title, Modifier.align(Alignment.CenterVertically).padding(end = 12.dp)); Segments(items, selected, label, shrink = true, onSelect)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderRow(app: Container) {
    val context = LocalContext.current
    val at = app.settings.collectSettings().reminderAt
    var choosing by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    fun set(v: Int?) { app.settings.update { it.copy(reminderAt = v) }; Reminder.schedule(context, v) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) choosing = true else denied = true }
    fun turnOn() { denied = false; if (Reminder.allowed(context)) choosing = true else ask.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    Row(Modifier.toggleable(at != null, role = Role.Switch) { if (it) turnOn() else set(null) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(t("每日提醒"))
            Text(if (denied) t("没有通知权限，请到系统设置里允许本应用发通知。") else if (at == null) t("到点没练够时提醒一次。") else t("每天 %02d:%02d 左右，当天已经练够就不提醒。").format(at / 60, at % 60), style = MaterialTheme.typography.bodySmall, color = if (denied) Palette.Bad else Palette.Muted)
        }
        if (at != null) TextButton({ turnOn() }) { Text(t("改时间")) }
        Switch(at != null, null)
    }
    if (choosing) {
        val state = rememberTimePickerState((at ?: (19 * 60 + 30)) / 60, (at ?: (19 * 60 + 30)) % 60, true)
        AlertDialog({ choosing = false }, title = { Text(t("每天几点提醒？")) }, text = { TimeInput(state) },
            confirmButton = { TextButton({ choosing = false; set(state.hour * 60 + state.minute) }) { Text(t("确定")) } }, dismissButton = { TextButton({ choosing = false }) { Text(t("取消")) } })
    }
}

@Composable
private fun Switcher(title: String, note: String?, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) = Row(Modifier.toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title); note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Muted) } }
    Spacer(Modifier.width(16.dp))
    Switch(on, null, enabled = enabled)
}

@Composable
private fun Slide(title: String, value: String, note: String?, v: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit) = Column {
    Row { Text(title, Modifier.weight(1f)); Text(value, color = Palette.Muted) }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Muted) }
    Slider(v, change, valueRange = range)
}
