package app.pianomaster.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.FingerMode
import app.pianomaster.data.addPractice
import app.pianomaster.midi.KeyListener
import app.pianomaster.practice.KeyBoardState
import app.pianomaster.practice.KeyState
import app.pianomaster.score.Hand
import app.pianomaster.score.PerfNote
import app.pianomaster.score.PracticeConfig
import app.pianomaster.score.PracticeMode
import app.pianomaster.score.Timeline
import app.pianomaster.score.guessTpc
import app.pianomaster.score.spell
import app.pianomaster.score.content.FindKeysStep
import app.pianomaster.score.content.InfoStep
import app.pianomaster.score.content.Lessons
import app.pianomaster.score.content.PlayStep
import app.pianomaster.score.content.ReadNotesStep
import kotlinx.coroutines.delay

/** 讲解、答题类页面的按键处理：发声、显示按下状态，并把按键交给 [onKey] 判断对错。 */
@Composable
fun rememberKeyInput(app: Container, onKey: (Int) -> Boolean?): Pair<KeyBoardState, (Int) -> Unit> {
    val state = remember { KeyBoardState() }
    val handler by rememberUpdatedState(onKey)
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    fun press(midi: Int) {
        state.set(midi, KeyState.USER)
        main.post { handler(midi)?.let { ok -> if (state.keys[midi] != KeyState.NONE) state.set(midi, if (ok) KeyState.OK else KeyState.BAD) } }
    }
    DisposableEffect(Unit) {
        val l = object : KeyListener {
            override fun onKeyDown(midi: Int, velocity: Int) { if (app.settings.value.monitorMidi) app.synth.noteOn(midi, velocity); press(midi) }
            override fun onKeyUp(midi: Int) { if (app.settings.value.monitorMidi) app.synth.noteOff(midi); state.set(midi, KeyState.NONE) }
            override fun onPedal(down: Boolean) { if (app.settings.value.monitorMidi) app.synth.pedal(down) }
        }
        app.midi.addListener(l)
        onDispose { app.midi.removeListener(l); app.synth.allOff() }
    }
    return state to { midi -> app.synth.noteOn(midi, 88); press(midi) }
}

private fun hintNote(midi: Int, hand: Hand = Hand.RIGHT) = PerfNote(0, midi, hand, 0, 0, 80, false, null, 0, ArrayList())

@Composable
fun QuizKeyboard(app: Container, keys: Pair<KeyBoardState, (Int) -> Unit>, layout: KeyLayout, labels: Map<Int, String> = emptyMap(), names: Boolean = true) =
    PianoKeyboard(layout, keys.first, Modifier.fillMaxWidth().height(168.dp), names, true, labels, onDown = keys.second,
        onUp = { app.synth.noteOff(it); keys.first.set(it, KeyState.NONE) })

@Composable
fun LessonPlayer(app: Container, id: String, back: () -> Unit, open: (String) -> Unit) {
    val lesson = Lessons.find(id) ?: return Center { Text("找不到这一课") }
    var index by rememberSaveable(id) { mutableIntStateOf(0) }
    val startedAt = remember(id) { System.currentTimeMillis() }
    DisposableEffect(id) { onDispose { app.progress.addPractice(null, (System.currentTimeMillis() - startedAt).coerceAtMost(20 * 60_000L)) } }
    val finished = index >= lesson.steps.size
    HideStatusBar()
    LaunchedEffect(finished) { if (finished) app.progress.update { it.copy(lessons = it.lessons + (id to maxOf(it.lessons[id] ?: 0, 1))) } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.Rounded.Close, "退出课程") }
            Text(lesson.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(20.dp))
            LinearProgressIndicator({ index / lesson.steps.size.toFloat() }, Modifier.weight(1f).height(8.dp), color = Palette.Ok, trackColor = Palette.Line, gapSize = 0.dp, drawStopIndicator = {})
            Spacer(Modifier.width(20.dp))
            MidiChip(app)
        }
        if (finished) {
            val next = Lessons.next(id)
            Center {
                Stars(3, 56)
                Spacer(Modifier.height(12.dp))
                Text("完成：${lesson.title}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(lesson.goal, color = Palette.Muted)
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(back) { Text("回到课程") }
                    if (next != null) Button({ open(next.id) }) { Text("下一课：${next.title}") }
                }
            }
        } else key(id, index) {
            val done = { index++; Unit }
            when (val s = lesson.steps[index]) {
                is InfoStep -> Info(app, s, done)
                is FindKeysStep -> FindKeys(app, s, done)
                is ReadNotesStep -> ReadNotes(app, s.title, s.pool, s.count, s.hints, done)
                is PlayStep -> Play(app, s, done)
            }
        }
    }
}

@Composable
private fun Info(app: Container, s: InfoStep, done: () -> Unit) {
    val keys = rememberKeyInput(app) { null }
    val layout = rememberLayout(s.keys.minOfOrNull { it.midi } ?: 60, s.keys.maxOfOrNull { it.midi } ?: 72, 24)
    LaunchedEffect(s) {
        keys.first.setHints(s.keys.map { hintNote(it.midi, it.hand) })
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 40.dp), Arrangement.Center, Alignment.CenterVertically) {
            Column(Modifier.widthIn(max = 520.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(s.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Text(s.text, style = MaterialTheme.typography.titleMedium, lineHeight = MaterialTheme.typography.headlineSmall.lineHeight, fontWeight = FontWeight.Normal)
                Spacer(Modifier.height(20.dp))
                Button(done) { Text("继续") }
            }
            if (s.staff.isNotEmpty()) {
                Spacer(Modifier.width(32.dp))
                StaffView(s.staff, Modifier.width(400.dp).height(220.dp), names = true)
            }
        }
        QuizKeyboard(app, keys, layout, s.keys.associate { it.midi to it.label })
    }
}

@Composable
private fun FindKeys(app: Container, s: FindKeysStep, done: () -> Unit) {
    var i by remember { mutableIntStateOf(0) }
    var miss by remember { mutableIntStateOf(0) }
    var solved by remember { mutableStateOf(false) }
    val prompt = s.prompts[i.coerceAtMost(s.prompts.size - 1)]
    val keys = rememberKeyInput(app) { k ->
        if (solved) null else {
            val ok = if (prompt.anyOctave) k % 12 == prompt.midi % 12 else k == prompt.midi
            if (ok) solved = true else miss++
            ok
        }
    }
    LaunchedEffect(solved) { if (solved) { delay(550); keys.first.setHints(emptyList()); if (i + 1 >= s.prompts.size) done() else { i++; miss = 0; solved = false } } }
    // 连错两次后亮出答案
    LaunchedEffect(miss) { if (miss >= 2) keys.first.setHints(listOf(hintNote(prompt.midi))) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("${s.title}　${i + 1} / ${s.prompts.size}", color = Palette.Muted)
            Text(prompt.text, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = if (solved) Palette.Ok else Palette.Ink)
            Text(if (solved) "对了" else if (miss >= 2) "看键盘上的提示" else if (miss == 1) "不对，再找找" else " ", color = if (solved) Palette.Ok else Palette.Bad)
        }
        QuizKeyboard(app, keys, remember { KeyLayout(48..83) }, names = false)
    }
}

/** 看谱找键，课程和独立的识谱练习共用。 */
@Composable
fun ReadNotes(app: Container, title: String, pool: List<Int>, count: Int, hints: Boolean, done: () -> Unit, treble: Boolean? = null, onScore: ((Int, Long) -> Unit)? = null) {
    val quiz = remember { buildList { repeat(count) { add(pool.filter { p -> p != lastOrNull() }.random()) } } }
    var i by remember { mutableIntStateOf(0) }
    var firstTry by remember { mutableIntStateOf(0) }
    var miss by remember { mutableIntStateOf(0) }
    var solved by remember { mutableStateOf(false) }
    val t0 = remember { System.currentTimeMillis() }
    val target = quiz[i.coerceAtMost(count - 1)]
    val keys = rememberKeyInput(app) { k ->
        if (solved) null else { val ok = k == target; if (ok) { solved = true; if (miss == 0) firstTry++ } else miss++; ok }
    }
    LaunchedEffect(solved) {
        if (solved) { delay(380); keys.first.setHints(emptyList()); if (i + 1 >= count) { onScore?.invoke(firstTry, System.currentTimeMillis() - t0); done() } else { i++; miss = 0; solved = false } }
    }
    LaunchedEffect(miss) { if (miss >= 2) keys.first.setHints(listOf(hintNote(target))) }
    val name = spell(target, guessTpc(target, 0)).let { "${it.step}" + if (it.alter > 0) "♯" else if (it.alter < 0) "♭" else "" }
    val layout = remember { KeyLayout.fitting(pool.min(), pool.max(), 36) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("$title　${i + 1} / $count", color = Palette.Muted)
            StaffView(listOf(target), Modifier.width(320.dp).weight(1f, fill = false).height(260.dp), if (solved) mapOf(target to Palette.Ok) else emptyMap(), treble = treble ?: (pool.average() > 56))
            Text(if (hints || solved || miss >= 2) name else if (miss == 1) "不对，再看看" else " ", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                color = if (solved) Palette.Ok else if (miss == 1 && !hints) Palette.Bad else Palette.Ink)
        }
        QuizKeyboard(app, keys, layout, names = hints)
    }
}

@Composable
private fun Play(app: Container, s: PlayStep, done: () -> Unit) {
    val score = remember { s.score() }
    val timeline = remember { Timeline.of(score) }
    val c = rememberController(app, score, timeline, null, PracticeConfig(s.mode, s.hands, anyPitch = s.anyPitch))
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val layout = rememberLayout(timeline.notes.minOf { it.midi }, timeline.notes.maxOf { it.midi })
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(s.text, color = Palette.Muted)
            }
            if (s.mode == PracticeMode.TEMPO) FilledIconButton({ c.toggle() }, Modifier.size(52.dp)) { Icon(if (c.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "开始", Modifier.size(30.dp)) }
            Spacer(Modifier.width(12.dp))
            TextButton(done) { Text("跳过") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ScorePane(app, c, Modifier.fillMaxSize()) { }
            if (c.countdown > 0 && c.playing) Text("${c.countdown}", Modifier.align(Alignment.Center), style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold, color = Palette.Right)
            c.result?.let { r ->
                val ok = r.percent >= s.passPercent
                Box(Modifier.fillMaxSize().background(Palette.Paper.copy(alpha = 0.92f)), Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Stars(r.stars, 48)
                        Text("准确率 ${r.percent}%", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(if (ok) "可以继续了" else "达到 ${s.passPercent}% 就能继续，再试一次", color = Palette.Muted, textAlign = TextAlign.Center)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton({ c.restart(); if (s.mode == PracticeMode.TEMPO) c.play() }) { Text("再来一遍") }
                            if (ok) Button(done) { Text("继续") }
                        }
                    }
                }
            }
        }
        PianoKeyboard(layout, c.keys, Modifier.fillMaxWidth().height(156.dp), settings.showNoteNames, settings.fingers != FingerMode.OFF, onDown = c::touchDown, onUp = c::touchUp)
    }
}
