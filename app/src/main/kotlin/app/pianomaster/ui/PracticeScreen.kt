package app.pianomaster.ui

import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.minimumInteractiveComponentSize
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Switch
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.FingerMode
import app.pianomaster.data.HintMode
import app.pianomaster.data.PieceProgress
import app.pianomaster.practice.PracticeController
import app.pianomaster.practice.ScoreEngraver
import app.pianomaster.score.Hand
import app.pianomaster.score.Judgement
import app.pianomaster.score.NextStep
import app.pianomaster.score.PracticeConfig
import app.pianomaster.score.PracticeMode
import app.pianomaster.score.RunResult
import app.pianomaster.score.Score
import app.pianomaster.score.Timeline
import kotlinx.coroutines.delay
import app.pianomaster.score.t

enum class ScoreViewMode(private val zh: String) { STAFF("五线谱"), FALL("下落"), BOTH("两者"); val label get() = t(zh) }

/** 自由练习：全部开关都在手边。 */
@Composable
fun PracticeRoute(app: Container, id: String, back: () -> Unit) = WithPiece(app, id, back) { p ->
    val hints = app.settings.value.hints
    val c = rememberController(app, p.score, p.timeline, id, PracticeConfig(PracticeMode.WAIT, speed = app.progress.value.pieces[id]?.speed ?: 1.0), hints = hints)
    DisposableEffect(c) {
        onDispose { app.progress.update { s -> s.copy(pieces = s.pieces + (id to (s.pieces[id] ?: PieceProgress()).copy(speed = c.speed))) } }
    }
    PracticeScreen(app, c, p.title, p.composer, back)
}

@Composable
fun Center(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally, content)

@Composable
fun rememberController(
    app: Container, score: Score, timeline: Timeline, pieceId: String?, config: PracticeConfig, range: IntRange? = null, hints: HintMode = HintMode.ALWAYS,
): PracticeController {
    val c = remember(score) { PracticeController(app, score, timeline, pieceId, config, range, hints) }
    DisposableEffect(c) { onDispose { c.close() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { c.pause() }
    return c
}

/** 曲谱区域。整个应用共用一个 WebView，换页面时把它移过来。 */
@Composable
fun ScorePane(app: Container, c: PracticeController, modifier: Modifier = Modifier, onTap: (Int) -> Unit) {
    if (!pageSettled()) return Box(modifier.background(Palette.Paper), Alignment.Center) { CircularProgressIndicator() }
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val scale = settings.scoreScale
    LaunchedEffect(c, settings.fingers, settings.namesOnScore, settings.naming) {
        app.engraver.show(c, c.score, c.timeline, scale, c.fingersFor(settings.fingers), if (settings.namesOnScore) c.namesFor(settings.naming) else emptyMap())
    }
    LaunchedEffect(scale) { app.engraver.zoom(scale) }
    DisposableEffect(c, onTap) { app.engraver.onTapMeasure = onTap; onDispose { app.engraver.onTapMeasure = null } }
    val state = app.engraver.state
    LaunchedEffect(state) { if (state == ScoreEngraver.State.Ready) c.onScoreReady() }
    Box(modifier.background(Palette.Paper)) {
        AndroidView(factory = { app.engraver.view().also { (it.parent as? ViewGroup)?.removeView(it) } }, modifier = Modifier.fillMaxSize(), onRelease = {})
        when (state) {
            ScoreEngraver.State.Loading -> Box(Modifier.fillMaxSize().background(Palette.Paper), Alignment.Center) { CircularProgressIndicator() }
            is ScoreEngraver.State.Failed -> Box(Modifier.fillMaxSize().background(Palette.Paper), Alignment.Center) { Text(state.message, color = Palette.Bad) }
            else -> Unit
        }
    }
}

@Composable
private fun PracticeScreen(app: Container, c: PracticeController, title: String, composer: String, back: () -> Unit) {
    val settings by app.settings.state.collectAsStateWithLifecycle()
    var view by rememberSaveable { mutableStateOf(ScoreViewMode.STAFF) }
    var picking by remember { mutableStateOf(false) }
    var pickStart by remember { mutableStateOf<Int?>(null) }
    val notes = c.timeline.notes
    val layout = rememberLayout(notes.minOf { it.midi }, notes.maxOf { it.midi })
    BackHandler { back() }
    // 刚进来或换了方式时，用一句话说明现在是怎么回事
    var tip by remember { mutableStateOf(false) }
    LaunchedEffect(c.mode) { tip = true; delay(3500); tip = false }

    fun endPick() { picking = false; pickStart = null; app.engraver.run("pm.setPick(null)") }
    val tap: (Int) -> Unit = { m ->
        val a = pickStart
        when {
            !picking -> c.startFrom(m)
            a == null -> { pickStart = m; app.engraver.run("pm.setPick($m)") }
            else -> { endPick(); c.changeLoop(minOf(a, m)..maxOf(a, m)) }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val short = maxHeight < 520.dp
        val wide = maxWidth >= 840.dp
        val hands = canShowHands() && !short && settings.handsOn(c.mode)
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (short) 0.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("返回")) }
                // 平板顶部正中是系统的窗口控制条，会截走触摸，所以宽屏时中间不放任何按钮
                Column(if (wide) Modifier.widthIn(max = 220.dp) else Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!short && composer.isNotEmpty()) Text(composer.lines().first(), style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1)
                }
                if (wide) Spacer(Modifier.width(16.dp))
                Segments(PracticeMode.entries, c.mode, ::modeName) { c.changeMode(it) }
                if (wide) Spacer(Modifier.weight(1f)) else Spacer(Modifier.width(12.dp))
                if (wide) Segments(ScoreViewMode.entries, view, { it.label }) { view = it }
                if (wide) { Spacer(Modifier.width(12.dp)); MidiChip(app) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize()) {
                    if (view != ScoreViewMode.FALL) Box(Modifier.weight(1f).fillMaxWidth()) {
                        ScorePane(app, c, Modifier.fillMaxSize(), tap)
                        FeedbackLabel(c, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp))
                    }
                    Controls(
                        app, c, picking, onScore = view != ScoreViewMode.FALL,
                        onLoop = {
                            if (picking) endPick() else if (c.loop != null) c.changeLoop(null)
                            else { c.pause(); if (view == ScoreViewMode.FALL) view = ScoreViewMode.STAFF; picking = true }
                        },
                    )
                    if (hands) HandDemo(app, c, Modifier.weight(1.15f).fillMaxWidth())
                    // 下落区紧贴键盘，音符正好落在对应的琴键上
                    if (view == ScoreViewMode.FALL || (view == ScoreViewMode.BOTH && !hands)) NoteFall(c, layout, Modifier.weight(if (view == ScoreViewMode.BOTH) 0.8f else 1f).fillMaxWidth(), settings.fingers != FingerMode.OFF)
                }
                Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (picking) Banner(if (pickStart == null) t("点选循环的第一个小节") else t("再点选最后一个小节"), Modifier) { endPick() }
                    else if (c.loop != null) LoopBanner(c, Modifier)
                    else if (tip && c.result == null) Surface(Modifier.padding(10.dp), RoundedCornerShape(24.dp), Palette.Night.copy(alpha = 0.94f), Color.White) { Text(modeTip(c.mode), Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) }
                    if (view == ScoreViewMode.FALL) FeedbackLabel(c, Modifier.padding(top = 72.dp))
                }
                if (c.countdown > 0 && c.playing) CountIn(c.countdown, Modifier.align(Alignment.Center))
                c.result?.let { ResultCard(it, c, Modifier.align(Alignment.Center)) { c.result = null } }
            }
            PianoKeyboard(layout, c.keys, Modifier.fillMaxWidth().height(if (short) 92.dp else 148.dp), settings.showNoteNames, settings.fingers != FingerMode.OFF, naming = settings.naming, onDown = c::touchDown, onUp = c::touchUp)
        }
    }
}

fun modeName(m: PracticeMode) = when (m) { PracticeMode.LISTEN -> t("试听"); PracticeMode.WAIT -> t("等待"); PracticeMode.TEMPO -> t("跟拍") }

private fun modeTip(m: PracticeMode) = when (m) {
    PracticeMode.LISTEN -> t("试听：应用弹给你听")
    PracticeMode.WAIT -> t("等待：弹对了才往下走，不计时间")
    PracticeMode.TEMPO -> t("跟拍：节拍不停，按准确度和时机评分")
}

/** 分段选择。每段按文字宽度排，不像系统组件那样强制等宽而截断文字。[shrink]：放不下时折成两行，不能放在横向滚动的地方。 */
@Composable
fun <T> Segments(items: List<T>, selected: T, label: (T) -> String, shrink: Boolean = false, onSelect: (T) -> Unit) = Surface(
    Modifier.selectableGroup(), shape = CircleShape, color = Palette.Card, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
) {
    Row(Modifier.height(48.dp)) {
        items.forEachIndexed { i, t ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
            val on = t == selected
            Box(
                (if (shrink) Modifier.weight(1f, fill = false) else Modifier).fillMaxHeight().background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { if (!on) onSelect(t) }.padding(horizontal = 14.dp),
                Alignment.Center,
            ) { Text(label(t), maxLines = if (shrink) 2 else 1, softWrap = shrink, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium) }
        }
    }
}

@Composable
private fun Banner(text: String, modifier: Modifier, cancel: () -> Unit) = Surface(modifier.padding(10.dp), RoundedCornerShape(24.dp), Palette.Night, Color.White, shadowElevation = 4.dp) {
    Row(Modifier.padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text); TextButton(cancel) { Text(t("取消"), color = Palette.Amber) }
    }
}

@Composable
private fun LoopBanner(c: PracticeController, modifier: Modifier) {
    val l = c.loop ?: return
    val a = c.score.measures[l.first].number
    val b = c.score.measures[l.last].number
    Surface(modifier.padding(10.dp), RoundedCornerShape(24.dp), Palette.AmberSoft, Palette.Ink, shadowElevation = 2.dp) {
        Text(
            t("循环第 {0}–{1} 小节", a, b) + (if (c.loopCount > 0) t(" · 已完成 {0} 遍", c.loopCount) else "") + (c.lastLoop?.takeIf { it.expected > 0 }?.let { t(" · 上一遍 {0}%", it.percent) } ?: ""),
            Modifier.padding(horizontal = 18.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun FeedbackLabel(c: PracticeController, modifier: Modifier) {
    if (c.mode != PracticeMode.TEMPO || !c.playing) return
    val (text, color) = when (c.feedback) {
        Judgement.PERFECT -> t("准时") to Palette.Ok
        Judgement.GOOD -> t("良好") to Palette.Ok
        Judgement.EARLY -> t("偏早") to Palette.Amber
        Judgement.LATE -> t("偏晚") to Palette.Amber
        Judgement.MISSED -> t("漏弹") to Palette.Bad
        null -> return
    }
    Surface(modifier, RoundedCornerShape(16.dp), color, if (Palette.dark) Fixed.Ink else Color.White) { Text(text, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontWeight = FontWeight.Bold) }
}

@Composable
private fun Controls(app: Container, c: PracticeController, picking: Boolean, onScore: Boolean, onLoop: () -> Unit) {
    val s = app.settings.collectSettings()
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton({ c.restart() }) { Icon(Icons.Rounded.SkipPrevious, t("从头开始")) }
        FilledIconButton({ c.toggle() }, Modifier.size(52.dp)) { Icon(if (c.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (c.playing) t("暂停") else t("播放"), Modifier.size(30.dp)) }
        Row(Modifier.clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceVariant), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ c.changeSpeed(c.speed - 0.05) }) { Icon(Icons.Rounded.Remove, t("减慢")) }
            Text("${Math.round(c.speed * 100)}%", Modifier.width(52.dp).minimumInteractiveComponentSize().clickable(onClickLabel = t("恢复原速")) { c.changeSpeed(1.0) }, textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = FontWeight.SemiBold)
            IconButton({ c.changeSpeed(c.speed + 0.05) }) { Icon(Icons.Rounded.Add, t("加快")) }
        }
        if (c.usedHands.size == 2) Segments(listOf(setOf(Hand.LEFT), setOf(Hand.LEFT, Hand.RIGHT), setOf(Hand.RIGHT)), if (c.hands.size == 2) setOf(Hand.LEFT, Hand.RIGHT) else c.hands,
            { if (it.size == 2) t("双手") else if (Hand.LEFT in it) t("左手") else t("右手") }) { c.changeHands(it) }
        Toggle(picking || c.loop != null, t("循环"), Icons.Rounded.Repeat, onLoop)
        if (c.loop != null && c.mode == PracticeMode.TEMPO) Toggle(c.autoSpeedUp, t("达标提速"), Icons.Rounded.TrendingUp) { c.toggleAutoSpeedUp() }
        Toggle(c.metronome, t("节拍器"), Icons.Rounded.Timer) { c.toggleMetronome() }
        if (canShowHands() && !shortScreen()) s.handsOn(c.mode).let { on -> HandToggle(on) { app.settings.update { it.withHands(c.mode, !on) } } }
        Box {
            Toggle(false, t("显示"), Icons.Rounded.Tune) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                Column(Modifier.width(390.dp).padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Option(t("琴键提示"), t("等待方式下亮出该按的键")) { Segments(HintMode.entries, s.hints, { it.label }) { v -> app.settings.update { it.copy(hints = v) }; c.changeHints(v) } }
                    Option(t("推荐指法"), null) { Segments(FingerMode.entries, s.fingers, { it.label }) { v -> app.settings.update { it.copy(fingers = v) } } }
                    if (onScore) Option(t("音符旁标音名"), null) { Switch(s.namesOnScore, { v -> app.settings.update { it.copy(namesOnScore = v) } }) }
                    if (onScore) Option(t("曲谱大小"), null) {
                        IconButton({ app.settings.update { it.copy(scoreScale = (it.scoreScale - 6).coerceAtLeast(30)) } }) { Icon(Icons.Rounded.ZoomOut, t("缩小曲谱")) }
                        IconButton({ app.settings.update { it.copy(scoreScale = (it.scoreScale + 6).coerceAtMost(100)) } }) { Icon(Icons.Rounded.ZoomIn, t("放大曲谱")) }
                    }
                }
            }
        }
        if (c.mode != PracticeMode.WAIT) BeatDots(c)
    }
}

@Composable
private fun Option(title: String, note: String?, control: @Composable () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title); note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Muted) } }
    control()
}

@Composable
private fun Toggle(on: Boolean, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) =
    FilterChip(on, onClick, { Text(label) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) }, modifier = Modifier.minimumInteractiveComponentSize().height(40.dp))

/** 开关手势演示。 */
@Composable
fun HandToggle(on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) =
    FilterChip(on, onClick, { Text(t("手势")) }, leadingIcon = { Icon(Icons.Rounded.PanTool, null, Modifier.size(18.dp)) }, modifier = modifier.minimumInteractiveComponentSize().height(40.dp))

@Composable
fun Stars(n: Int, size: Int = 36) = Row {
    repeat(3) { i -> Icon(if (i < n) Icons.Rounded.Star else Icons.Rounded.StarBorder, null, Modifier.size(size.dp), tint = if (i < n) Palette.Amber else Palette.Faint) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultCard(r: RunResult, c: PracticeController, modifier: Modifier, dismiss: () -> Unit) {
    Surface(modifier.padding(16.dp).widthIn(max = 620.dp), MaterialTheme.shapes.large, Palette.Card, shadowElevation = 12.dp) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.percent}%", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(16.dp))
                Stars(r.stars)
            }
            Text(buildList {
                add(t("弹对 {0}/{1}", r.hit, r.expected))
                if (r.wrong > 0) add(t("错音 {0}", r.wrong))
                if (c.mode == PracticeMode.TEMPO) { add(t("准时 {0}", r.perfect)); add(t("偏早 {0}", r.early)); add(t("偏晚 {0}", r.late)) }
                add(t("速度 {0}%", Math.round(r.speed * 100)))
            }.joinToString("　"), color = Palette.Muted)
            val next = remember(r) { NextStep.after(r, c.mode) { c.score.measures[it].number } }
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) { Text(t(next.advice), Modifier.padding(horizontal = 16.dp, vertical = 10.dp), fontWeight = FontWeight.Medium) }
            if (r.measures.size > 1) {
                Text(t("各小节准确率，点一下可以单独练"), style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
                FlowRow(Modifier.heightIn(max = 216.dp).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    r.measures.forEach { m ->
                        val color = when { m.expected == 0 -> Palette.Line; m.accuracy >= 0.95 -> Palette.Ok; m.accuracy >= 0.8 -> Color(0xFF9CCB6B); m.accuracy >= 0.6 -> Palette.Amber; else -> Palette.Bad }
                        val label = t("第 {0} 小节", m.number) + if (m.expected == 0) t("，没有要弹的音") else t("，准确率 {0}%", Math.round(m.accuracy * 100))
                        // 浅底用深字，深底用白字
                        val ink = Palette.dark || m.expected == 0 || m.accuracy >= 0.6 && m.accuracy < 0.95
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(color).clickable(onClickLabel = t("单独练")) { c.practiceWeakSpot(m.written..m.written) }.semantics { contentDescription = label }, Alignment.Center) {
                            Text("${m.number}", color = if (m.expected == 0) Palette.Ink else if (ink) Fixed.Ink else Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(dismiss) { Text(t("关闭")) }
                OutlinedButton({ dismiss(); c.restart(); c.play() }) { Text(t("再来一遍")) }
                when (next) {
                    is NextStep.FixMeasures -> Button({ c.practiceWeakSpot(next.written) }) { Text(t("练这几小节")) }
                    is NextStep.SlowDown -> Button({ dismiss(); c.restart(); c.changeSpeed(next.speed); c.play() }) { Text(if (next.speed < r.speed) t("放慢到 {0}%", Math.round(next.speed * 100)) else t("再试一次")) }
                    is NextStep.SpeedUp -> Button({ dismiss(); c.restart(); c.changeSpeed(next.speed); c.play() }) { Text(t("试试 {0}%", Math.round(next.speed * 100))) }
                    is NextStep.TryTempo -> Button({ dismiss(); c.changeMode(PracticeMode.TEMPO); c.changeSpeed(next.speed); c.play() }) { Text(t("跟拍 {0}%", Math.round(next.speed * 100))) }
                    is NextStep.BackToWait -> Button({ dismiss(); c.changeMode(PracticeMode.WAIT) }) { Text(t("回到等待方式")) }
                    is NextStep.NothingHeard -> LocalOpenConnect.current.let { open -> Button(open) { Text(t("检查连接")) } }
                    is NextStep.Done -> Unit
                }
            }
        }
    }
}
