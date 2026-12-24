package app.pianomaster.ui

import app.pianomaster.score.content.rangeOf
import app.pianomaster.score.PracticeMode
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.foundation.layout.heightIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.material3.CircularProgressIndicator
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.draw.clip
import app.pianomaster.data.HintMode
import app.pianomaster.data.JsonStore
import app.pianomaster.data.Settings
import app.pianomaster.data.finishLesson
import app.pianomaster.data.saveStep
import app.pianomaster.score.Naming
import app.pianomaster.score.content.PlayView
import app.pianomaster.score.content.TryKeysStep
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
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.addPractice
import app.pianomaster.midi.KeyListener
import app.pianomaster.practice.KeyBoardState
import app.pianomaster.practice.KeyState
import app.pianomaster.score.Hand
import app.pianomaster.score.PerfNote
import app.pianomaster.score.PracticeConfig
import app.pianomaster.score.Timeline
import app.pianomaster.score.content.FindKeysStep
import app.pianomaster.score.content.InfoStep
import app.pianomaster.score.content.PlayStep
import app.pianomaster.score.content.ReadNotesStep
import kotlinx.coroutines.delay
import app.pianomaster.score.t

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

@Composable
fun JsonStore<Settings>.collectNaming(): Naming = state.collectAsStateWithLifecycle().value.naming

private fun hintNote(midi: Int, hand: Hand = Hand.RIGHT) = PerfNote(0, midi, hand, 0, 0, 80, false, null, 0, ArrayList())

@Composable
fun QuizKeyboard(app: Container, keys: Pair<KeyBoardState, (Int) -> Unit>, layout: KeyLayout, labels: Map<Int, String> = emptyMap(), names: Boolean = true) =
    PianoKeyboard(layout, keys.first, Modifier.fillMaxWidth().height(keyboardHeight()), names, true, labels, app.settings.collectNaming(), onDown = keys.second,
        onUp = { app.synth.noteOff(it); keys.first.set(it, KeyState.NONE) })

/** 把停留在这一页的时间算作练习。切到后台或离开时存下来，后台的时间不算；一次最多算二十分钟，防止放着不动。 */
@Composable
fun CountPractice(app: Container, key: Any?) = LifecycleResumeEffect(key) {
    val from = SystemClock.elapsedRealtime()
    onPauseOrDispose { app.progress.addPractice(null, (SystemClock.elapsedRealtime() - from).coerceAtMost(20 * 60_000L)) }
}

@Composable
fun LessonPlayer(app: Container, id: String, review: Boolean, back: () -> Unit, piece: (String) -> Unit, open: (String) -> Unit) {
    val packs by app.courses.packs.collectAsStateWithLifecycle()
    // 学到一半时课包被另一台设备更新，也继续用打开时的内容
    val lesson = remember(id, packs != null) { app.courses.lesson(id) }
    if (lesson == null) return Center { if (packs == null) CircularProgressIndicator() else { Text(t("找不到这一课，课包可能已经删除")); Spacer(Modifier.height(12.dp)); Button(back) { Text(t("返回")) } } }
    val steps = remember(id, review) { if (review) lesson.reviewSteps else lesson.steps }
    // 课包里的曲谱用到时才解析，先在后台准备好
    LaunchedEffect(id) { withContext(Dispatchers.Default) { steps.forEach { runCatching { (it as? PlayStep)?.score() ?: (it as? InfoStep)?.score?.invoke() } } } }
    var index by rememberSaveable(id) { mutableIntStateOf(if (review) 0 else (app.progress.value.lessonStep[id] ?: 0).coerceIn(0, steps.size - 1)) }
    CountPractice(app, id)
    val finished = index >= steps.size
    LaunchedEffect(index) {
        if (finished) app.progress.finishLesson(id, review)
        else if (!review) app.progress.saveStep(id, index)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.Rounded.Close, t("退出课程")) }
            if (index in 1 until steps.size) IconButton({ index-- }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("上一步")) }
            Text(if (review) t("复习：{0}", t(lesson.title)) else t(lesson.title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(20.dp))
            LinearProgressIndicator({ index / steps.size.toFloat() }, Modifier.weight(1f).height(8.dp), color = Palette.Ok, trackColor = Palette.Line, gapSize = 0.dp, drawStopIndicator = {})
            Text("${(index + 1).coerceAtMost(steps.size)} / ${steps.size}", Modifier.padding(horizontal = 14.dp), color = Palette.Muted)
            MidiChip(app)
        }
        if (finished) {
            val next = app.courses.next(id)
            Center {
                Icon(Icons.Rounded.CheckCircle, null, Modifier.size(88.dp), tint = Palette.Ok)
                Spacer(Modifier.height(12.dp))
                Text(if (review) t("复习完成") else t("学会了：{0}", t(lesson.title)), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(if (review) t("隔几天会再提醒你复习一次。") else t("明天会安排一次简短的复习，帮你记牢。"), color = Palette.Muted)
                // 第一次学完时，正是愿意养成习惯的时候
                if (!review && app.progress.value.learned.size <= 1 && app.settings.value.reminderAt == null) {
                    Spacer(Modifier.height(20.dp))
                    Card(Modifier.widthIn(max = 560.dp), colors = CardDefaults.cardColors(containerColor = Palette.Card)) { Column(Modifier.padding(18.dp)) { ReminderRow(app) } }
                }
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    lesson.piece?.let { p -> OutlinedButton({ piece(p) }) { Text(t("分段细练")) } }
                    if (next != null && !review) OutlinedButton({ open(next.id) }) { Text(t("接着学：{0}", t(next.title))) }
                    Button(back) { Text(t("完成")) }
                }
            }
        } else key(id, index) {
            val done = { index++; Unit }
            when (val s = steps[index]) {
                is InfoStep -> if (s.score != null) ScoreInfo(app, s, done) else Info(app, s, done)
                is TryKeysStep -> TryKeys(app, s, done)
                is FindKeysStep -> FindKeys(app, s, done)
                is ReadNotesStep -> ReadNotes(app, t(s.title), s.pool, s.count, s.hints, done)
                is PlayStep -> {
                    val score = remember { s.score() }
                    val timeline = remember { Timeline.of(score) }
                    GuidedPlay(app, score, timeline, null, t(s.title), t(s.text), PracticeConfig(s.mode, s.hands, s.speed, anyPitch = s.anyPitch), s.view,
                        // 学识谱的阶段不一直亮键，否则会只看键盘不看谱
                        hints = if (s.view == PlayView.STAFF) HintMode.STUCK else HintMode.ALWAYS, passPercent = s.passPercent, range = score.rangeOf(s.measures), onDone = done)
                }
            }
        }
    }
}

@Composable
private fun TryKeys(app: Container, s: TryKeysStep, done: () -> Unit) {
    var pressed by remember { mutableStateOf<List<Int>>(emptyList()) }
    val keys = rememberKeyInput(app) { k -> pressed = pressed + k; null }
    val enough = pressed.size >= s.count
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(if (shortScreen()) 8.dp else 24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(t(s.title), style = if (shortScreen()) MaterialTheme.typography.titleLarge else MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(t(s.text), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Normal, textAlign = TextAlign.Center)
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(s.count) { i -> Box(Modifier.size(18.dp).clip(CircleShape).background(if (i < pressed.size) Palette.Ok else Palette.Line)) }
            }
            Spacer(Modifier.height(14.dp))
            val last = pressed.lastOrNull()
            Text(when { last == null -> " "; last < 55 -> t("低沉的声音"); last > 72 -> t("明亮的声音"); else -> t("中间的声音") }, color = Palette.Muted, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(14.dp))
            Button(done, enabled = enough) { Text(t("继续")) }
        }
        QuizKeyboard(app, keys, remember { KeyLayout(36..95) }, names = false)
    }
}

@Composable
private fun Info(app: Container, s: InfoStep, done: () -> Unit) {
    val keys = rememberKeyInput(app) { null }
    val layout = rememberLayout(s.keys.minOfOrNull { it.midi } ?: 60, s.keys.maxOfOrNull { it.midi } ?: 72, 24)
    val checked = remember { mutableStateListOf<Int>() }
    LaunchedEffect(s) { keys.first.setHints(s.keys.map { hintNote(it.midi, it.hand) }) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sideBySide = maxWidth >= 700.dp
        val visual = s.picture != null || s.staff.isNotEmpty()
        val words: @Composable (Modifier) -> Unit = { m ->
            Column(m.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                Text(t(s.title), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                t(s.text).split("\n\n").forEach { Text(it, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Normal) }
                Checks(s.checks, checked)
                Spacer(Modifier.height(16.dp))
                Button(done) { Text(if (s.checks.isNotEmpty() && checked.size < s.checks.size) t("知道了") else t("继续"), style = MaterialTheme.typography.titleMedium) }
            }
        }
        val picture: @Composable (Modifier) -> Unit = { m ->
            if (s.picture != null) LessonPicture(s.picture!!, m) else StaffView(s.staff, m, names = true)
        }
        Column(Modifier.fillMaxSize()) {
            if (sideBySide) Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 48.dp, vertical = 12.dp), Arrangement.spacedBy(40.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                words(Modifier.widthIn(max = 520.dp).weight(1f, fill = false))
                if (visual) picture(Modifier.weight(1.1f, fill = false).fillMaxWidth().fillMaxHeight(if (s.picture != null) 0.96f else 0.55f))
            } else Column(Modifier.weight(1f).fillMaxWidth().padding(20.dp)) {
                if (visual) picture(Modifier.fillMaxWidth().weight(1f))
                words(Modifier.weight(1.2f))
            }
            // 讲坐姿手型时不需要键盘，把地方留给图
            if (s.keys.isNotEmpty() || s.picture == null) QuizKeyboard(app, keys, layout, s.keys.associate { it.midi to t(it.label) })
        }
    }
}

@Composable
private fun Checks(all: List<String>, checked: SnapshotStateList<Int>) = all.forEachIndexed { i, c ->
    val on = i in checked
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { if (on) checked.remove(i) else checked.add(i) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, { if (on) checked.remove(i) else checked.add(i) })
        Text(t(c), style = MaterialTheme.typography.titleMedium)
    }
}

/** 对着曲谱讲：宽屏左边讲解、右边曲谱，窄屏上下排；可以先听一听。 */
@Composable
private fun ScoreInfo(app: Container, s: InfoStep, done: () -> Unit) {
    val score = remember { s.score!!() }
    val c = rememberController(app, score, remember { Timeline.of(score) }, null, PracticeConfig(PracticeMode.LISTEN), score.rangeOf(s.measures), HintMode.OFF)
    val checked = remember { mutableStateListOf<Int>() }
    val words: @Composable (Modifier) -> Unit = { m ->
        Column(m.padding(horizontal = 28.dp, vertical = 12.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(t(s.title), style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(12.dp))
                t(s.text).split("\n\n").forEach { Text(it, Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Normal) }
                Checks(s.checks, checked)
            }
            Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ c.toggle() }) { Icon(if (c.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text(if (c.playing) t("停下") else t("听一听")) }
                Button(done) { Text(t("继续")) }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth; val h = maxHeight
        if (w >= 840.dp) Row(Modifier.fillMaxSize()) {
            words(Modifier.width(w * 0.36f).fillMaxHeight())
            ScorePane(app, c, Modifier.weight(1f).fillMaxHeight()) { }
        } else Column(Modifier.fillMaxSize()) {
            words(Modifier.fillMaxWidth().heightIn(max = h * 0.45f))
            ScorePane(app, c, Modifier.weight(1f).fillMaxWidth()) { }
        }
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
            Text("${t(s.title)}　${i + 1} / ${s.prompts.size}", color = Palette.Muted)
            Text(t(prompt.text), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = if (solved) Palette.Ok else Palette.Ink)
            Text(if (solved) t("对了") else if (miss >= 2) t("看键盘上的提示") else if (miss == 1) t("不对，再找找") else " ", color = if (solved) Palette.Ok else Palette.Bad)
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
    val name = app.settings.collectNaming().of(target)
    val layout = remember { KeyLayout.fitting(pool.min(), pool.max(), 36) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("$title　${i + 1} / $count", color = Palette.Muted)
            StaffView(listOf(target), Modifier.width(320.dp).weight(1f, fill = false).height(260.dp), if (solved) mapOf(target to Palette.Ok) else emptyMap(), treble = treble ?: (pool.average() > 56))
            Text(if (hints || solved || miss >= 2) name else if (miss == 1) t("不对，再看看") else " ", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                color = if (solved) Palette.Ok else if (miss == 1 && !hints) Palette.Bad else Palette.Ink)
        }
        QuizKeyboard(app, keys, layout, names = hints)
    }
}
