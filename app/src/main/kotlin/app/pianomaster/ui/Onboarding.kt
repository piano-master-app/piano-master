package app.pianomaster.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.Instrument
import app.pianomaster.data.JsonStore
import app.pianomaster.data.Settings
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.Level
import app.pianomaster.score.latencyFrom
import kotlinx.coroutines.delay
import app.pianomaster.score.t

/** 第一次打开：三个问题定下起点和练习方式，连好琴，直接开始第一课。 */
@Composable
fun Onboarding(app: Container, start: (String?) -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    var level by rememberSaveable { mutableStateOf(Level.ZERO) }
    var instrument by rememberSaveable { mutableStateOf(Instrument.DIGITAL) }
    var minutes by rememberSaveable { mutableIntStateOf(15) }
    BackHandler(page > 0) { page-- }
    fun save() = app.settings.update {
        it.copy(level = level, instrument = instrument, dailyGoalMinutes = minutes, onboarded = true, monitorMidi = it.monitorMidi || instrument == Instrument.CONTROLLER)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (page > 0) TextButton({ page-- }) { Text(t("上一步")) }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { repeat(4) { i -> Box(Modifier.size(if (i == page) 22.dp else 9.dp, 9.dp).clip(CircleShape).background(if (i <= page) Palette.Right else Palette.Line)) } }
            Spacer(Modifier.weight(1f))
            TextButton({ save(); start(null) }) { Text(t("跳过")) }
        }
        when (page) {
            0 -> Question(t("你弹过钢琴吗？"), t("用来决定从哪里开始，以后随时可以改。")) {
                Level.entries.forEach { l -> Choice(t(l.label), t(l.note), false) { level = l; page = 1 } }
            }
            1 -> Question(t("你用什么琴？"), null) {
                Instrument.entries.forEach { i -> Choice(i.label, i.note, false) { instrument = i; page = if (i == Instrument.NONE) 3 else 2 } }
            }
            2 -> Box(Modifier.weight(1f).fillMaxWidth()) { ConnectGuide(app, instrument, t("下一步")) { page = 3 } }
            else -> Question(t("每天想练多久？"), t("刚开始宁可短一点，天天练比一次练很久更有效。")) {
                listOf(5 to t("先养成习惯"), 10 to t("每天学一点新东西"), 15 to t("热身、复习、新课都有"), 30 to t("想学得快一些")).forEach { (m, note) -> Choice(t("{0} 分钟", m), note, m == minutes) { minutes = m } }
                Spacer(Modifier.height(10.dp))
                Button({ save(); start(level.firstLesson) }, Modifier.height(52.dp)) { Text(if (level == Level.ZERO) t("开始第一课") else t("从“{0}”开始", t(Lessons.find(level.firstLesson)!!.title)), style = MaterialTheme.typography.titleMedium) }
            }
        }
    }
}

@Composable
private fun ColumnScope.Question(title: String, note: String?, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.weight(1f).widthIn(max = 560.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    note?.let { Text(it, color = Palette.Muted, textAlign = TextAlign.Center) }
    Spacer(Modifier.height(6.dp))
    content()
}

@Composable
private fun Choice(title: String, note: String, selected: Boolean, onClick: () -> Unit) = Surface(
    onClick, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Palette.Card,
    border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) Palette.Right else Palette.Line),
) {
    Row(Modifier.padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(16.dp))
        Text(note, Modifier.weight(1f), color = Palette.Muted, textAlign = TextAlign.End)
    }
}

/** 连琴向导的独立页面，从右上角的连接状态或设置进入。 */
@Composable
fun ConnectScreen(app: Container, back: () -> Unit) = Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(Icons.Rounded.Close, t("关闭")) }
        Text(t("连接钢琴"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
    ConnectGuide(app, app.settings.collectSettings().instrument.takeIf { it != Instrument.NONE } ?: Instrument.DIGITAL, t("完成"), back)
}

@Composable
fun JsonStore<Settings>.collectSettings() = state.collectAsStateWithLifecycle().value

private enum class Sound { ASK, YES, FIXED }

/** 插线 → 自动识别 → 按键确认 → 确认由谁发声 → 可选的延迟校准。每一步都看得到进展。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectGuide(app: Container, instrument: Instrument, doneLabel: String, done: () -> Unit) {
    val devices by app.midi.devices.collectAsStateWithLifecycle()
    val settings = app.settings.collectSettings()
    var last by remember { mutableStateOf<Int?>(null) }
    var sound by remember { mutableStateOf(if (instrument == Instrument.CONTROLLER) Sound.FIXED else Sound.ASK) }
    var calibrating by remember { mutableStateOf(false) }
    val keys = rememberKeyInput(app) { k -> last = k; null }
    val connected = devices.isNotEmpty()
    LaunchedEffect(Unit) { if (instrument == Instrument.CONTROLLER) app.settings.update { it.copy(monitorMidi = true) } }
    LaunchedEffect(connected) { if (!connected) last = null }

    if (calibrating) { Calibrate(app) { calibrating = false }; return }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Step(1, t("用 USB 线把琴接到平板"), connected) {
                    Text(t("琴上通常是方形接口，旁边写着 USB TO HOST。\n平板这一头需要转接头（OTG），或者用两头都是 Type-C 的线。\n接好后把琴的电源打开。"), color = Palette.Muted)
                }
                Step(2, if (connected) t("已识别：{0}", devices.joinToString(t("、")) { it.name }) else t("等待识别"), connected) {
                    if (!connected) Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp); Spacer(Modifier.width(10.dp))
                        Text(if (app.midi.supported) t("插上后几秒内会自动出现。没反应就换一根能传数据的线，或者关掉琴的电源再打开。") else t("这台设备不支持 MIDI，可以先用屏幕键盘练习。"), color = Palette.Muted)
                    }
                }
                Step(3, if (last != null && connected) t("收到了，你按的是 {0}", settings.naming.of(last!!)) else t("在琴上随便按一个键"), last != null && connected) {}
                if (last != null && connected) Step(4, when (sound) { Sound.ASK -> t("刚才听到声音了吗？"); Sound.YES -> t("声音由琴发出"); Sound.FIXED -> t("声音由平板发出") }, sound != Sound.ASK) {
                    if (sound == Sound.ASK) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button({ sound = Sound.YES; app.settings.update { it.copy(monitorMidi = false) } }) { Text(t("听到了")) }
                        OutlinedButton({ sound = Sound.FIXED; app.settings.update { it.copy(monitorMidi = true) } }) { Text(t("没有声音")) }
                    } else if (sound == Sound.FIXED) Text(t("再按几个键试试，平板会发出琴声。还是没有的话，请调大平板的媒体音量。"), color = Palette.Muted)
                }
            }
        }
        FlowRow(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
            OutlinedButton({ calibrating = true }) { Text(if (settings.latencyMs > 0) t("校准延迟（现在 {0} 毫秒）", settings.latencyMs) else t("校准延迟（可选）")) }
            Button(done) { Text(if (connected) doneLabel else t("先用屏幕键盘，稍后再连")) }
        }
        QuizKeyboard(app, keys, remember { KeyLayout(36..96) })
    }
}

@Composable
private fun Step(n: Int, title: String, ok: Boolean, content: @Composable () -> Unit) = Row {
    if (ok) Icon(Icons.Rounded.CheckCircle, t("完成"), Modifier.size(32.dp), tint = Palette.Ok)
    else Box(Modifier.size(32.dp).clip(CircleShape).background(Palette.Night), Alignment.Center) { Text("$n", color = Color.White, fontWeight = FontWeight.Bold) }
    Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) { Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold); content() }
}

/** 跟着节拍敲键，量出从发声到收到按键的固定延迟，不需要懂什么是毫秒。 */
@Composable
private fun Calibrate(app: Container, close: () -> Unit) {
    val beats = 12
    val gap = 700L
    var round by remember { mutableIntStateOf(0) }
    var beat by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Int?>(null) }
    var failed by remember { mutableStateOf(false) }
    val clicks = remember { ArrayList<Long>() }
    val presses = remember { ArrayList<Long>() }
    val keys = rememberKeyInput(app) { synchronized(presses) { presses.add(System.nanoTime()) }; null }
    LaunchedEffect(round) {
        if (round == 0) return@LaunchedEffect
        clicks.clear(); synchronized(presses) { presses.clear() }; result = null; failed = false
        delay(600)
        val t0 = System.nanoTime()
        repeat(beats) { i ->
            val wait = (t0 + i * gap * 1_000_000 - System.nanoTime()) / 1_000_000
            if (wait > 0) delay(wait)
            app.synth.click(i % 4 == 0); clicks.add(System.nanoTime()); beat = i + 1
        }
        delay(gap)
        // 前三拍用来找感觉，不计入
        val deltas = synchronized(presses) { presses.toList() }.mapNotNull { p ->
            clicks.drop(3).minByOrNull { kotlin.math.abs(it - p) }?.let { (p - it) / 1e6 }?.takeIf { kotlin.math.abs(it) < gap / 2 }
        }
        val ms = latencyFrom(deltas)
        if (ms == null) failed = true else { result = ms; app.settings.update { it.copy(latencyMs = ms) } }
        beat = 0
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Text(t("跟着“嗒”声敲琴键"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(t("每听到一声就按一次键，哪个键都行，一共 {0} 下。应用会据此校正跟拍评分。", beats), color = Palette.Muted, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { repeat(beats) { i -> Box(Modifier.size(20.dp).clip(CircleShape).background(if (i < beat) Palette.Right else Palette.Line)) } }
            when {
                result != null -> Text(t("校准好了：{0} 毫秒", result), color = Palette.Ok, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                failed -> Text(t("这次节奏不太稳，再试一次。先听几声，找到节奏再敲。"), color = Palette.Bad)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (result != null) { OutlinedButton({ round++ }) { Text(t("再测一次")) }; Button(close) { Text(t("完成")) } }
                else { OutlinedButton(close) { Text(t("返回")) }; if (beat == 0) Button({ round++ }) { Text(if (round == 0) t("开始") else t("再测一次")) } }
            }
        }
        QuizKeyboard(app, keys, remember { KeyLayout(48..84) })
    }
}
