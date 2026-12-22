package app.pianomaster.ui

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BackHand
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.FingerMode
import app.pianomaster.data.PieceProgress
import app.pianomaster.practice.PracticeController
import app.pianomaster.practice.ScoreEngraver
import app.pianomaster.score.Hand
import app.pianomaster.score.Judgement
import app.pianomaster.score.PracticeConfig
import app.pianomaster.score.PracticeMode
import app.pianomaster.score.RunResult
import app.pianomaster.score.Score
import app.pianomaster.score.Timeline
import app.pianomaster.score.content.Songs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class ScoreViewMode(val label: String) { STAFF("五线谱"), FALL("下落"), BOTH("两者") }

private sealed interface Load {
    data object Busy : Load
    class Done(val title: String, val score: Score, val timeline: Timeline) : Load
    class Failed(val message: String) : Load
}

@Composable
fun PracticeRoute(app: Container, id: String, back: () -> Unit) {
    val load by produceState<Load>(Load.Busy, id) {
        value = withContext(Dispatchers.Default) {
            try {
                val item = app.library.items.value.firstOrNull { it.id == id }
                val builtin = Songs.find(id)
                val score = when {
                    item != null -> app.library.load(item)
                    builtin != null -> builtin.build()
                    else -> return@withContext Load.Failed("找不到这首曲子")
                }
                score.engravingXml                                  // 提前在后台生成
                Load.Done(item?.title ?: builtin!!.title, score, Timeline.of(score))
            } catch (e: Exception) {
                android.util.Log.e("Practice", "打开失败", e)
                Load.Failed(e.message ?: "打开失败")
            }
        }
    }
    when (val l = load) {
        Load.Busy -> Center { CircularProgressIndicator() }
        is Load.Failed -> Center { Text(l.message); Spacer(Modifier.height(12.dp)); Button(back) { Text("返回") } }
        is Load.Done -> {
            val speed = app.progress.value.pieces[id]?.speed ?: 1.0
            val c = rememberController(app, l.score, l.timeline, id, PracticeConfig(PracticeMode.WAIT, speed = speed))
            DisposableEffect(c) {
                onDispose { app.progress.update { p -> p.copy(pieces = p.pieces + (id to (p.pieces[id] ?: PieceProgress()).copy(speed = c.speed))) } }
            }
            PracticeScreen(app, c, l.title, back)
        }
    }
}

@Composable
fun Center(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally, content)

@Composable
fun rememberController(app: Container, score: Score, timeline: Timeline, pieceId: String?, config: PracticeConfig): PracticeController {
    val c = remember(score) { PracticeController(app, score, timeline, pieceId, config) }
    DisposableEffect(c) { onDispose { c.close() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { c.pause() }
    return c
}

/** 曲谱区域。整个应用共用一个 WebView，换页面时把它移过来。 */
@Composable
fun ScorePane(app: Container, c: PracticeController, modifier: Modifier = Modifier, onTap: (Int) -> Unit) {
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val scale = settings.scoreScale
    LaunchedEffect(c, settings.fingers) { app.engraver.show(c.score, c.timeline, scale, c.fingersFor(settings.fingers)) }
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

/** 练习时隐藏状态栏，把高度留给曲谱；从屏幕顶部下滑仍可临时调出。 */
@Composable
fun HideStatusBar() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.statusBars())
        onDispose { bars.show(WindowInsetsCompat.Type.statusBars()) }
    }
}

@Composable
private fun PracticeScreen(app: Container, c: PracticeController, title: String, back: () -> Unit) {
    val settings by app.settings.state.collectAsStateWithLifecycle()
    var view by rememberSaveable { mutableStateOf(ScoreViewMode.STAFF) }
    var picking by remember { mutableStateOf(false) }
    var pickStart by remember { mutableStateOf<Int?>(null) }
    val notes = c.timeline.notes
    val layout = rememberLayout(notes.minOf { it.midi }, notes.maxOf { it.midi })
    BackHandler { back() }
    HideStatusBar()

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
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (short) 0.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") }
                // 平板顶部正中是系统的窗口控制条，会截走触摸，所以宽屏时中间不放任何按钮
                Column(if (wide) Modifier.widthIn(max = 220.dp) else Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!short && c.score.composer.isNotEmpty()) Text(c.score.composer.lines().first(), style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1)
                }
                if (wide) Spacer(Modifier.width(16.dp))
                Segments(PracticeMode.entries, c.mode, { when (it) { PracticeMode.LISTEN -> "试听"; PracticeMode.WAIT -> "等待"; PracticeMode.TEMPO -> "跟拍" } }) { c.changeMode(it) }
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
                        c, picking, settings.fingers, { f -> app.settings.update { it.copy(fingers = f) } },
                        zoom = if (view == ScoreViewMode.FALL) null else { d -> app.settings.update { it.copy(scoreScale = (it.scoreScale + d).coerceIn(30, 100)) } },
                        onLoop = {
                            if (picking) endPick() else if (c.loop != null) c.changeLoop(null)
                            else { c.pause(); if (view == ScoreViewMode.FALL) view = ScoreViewMode.STAFF; picking = true }
                        },
                    )
                    // 下落区紧贴键盘，音符正好落在对应的琴键上
                    if (view != ScoreViewMode.STAFF) NoteFall(c, layout, Modifier.weight(if (view == ScoreViewMode.BOTH) 0.8f else 1f).fillMaxWidth(), settings.fingers != FingerMode.OFF)
                }
                Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (picking) Banner(if (pickStart == null) "点选循环的第一个小节" else "再点选最后一个小节", Modifier) { endPick() }
                    else if (c.loop != null) LoopBanner(c, Modifier)
                    if (view == ScoreViewMode.FALL) FeedbackLabel(c, Modifier.padding(top = 72.dp))
                }
                if (c.countdown > 0 && c.playing) Text("${c.countdown}", Modifier.align(Alignment.Center), style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold, color = Palette.Right)
                c.result?.let { ResultCard(it, c, Modifier.align(Alignment.Center)) { c.result = null } }
            }
            PianoKeyboard(layout, c.keys, Modifier.fillMaxWidth().height(if (short) 92.dp else 148.dp), settings.showNoteNames, settings.fingers != FingerMode.OFF, onDown = c::touchDown, onUp = c::touchUp)
        }
    }
}

@Composable
fun <T> Segments(items: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) = SingleChoiceSegmentedButtonRow {
    items.forEachIndexed { i, t ->
        SegmentedButton(t == selected, { if (t != selected) onSelect(t) }, SegmentedButtonDefaults.itemShape(i, items.size), icon = {}) { Text(label(t), maxLines = 1, softWrap = false) }
    }
}

@Composable
private fun Banner(text: String, modifier: Modifier, cancel: () -> Unit) = Surface(modifier.padding(10.dp), RoundedCornerShape(24.dp), Palette.Ink, Color.White, shadowElevation = 4.dp) {
    Row(Modifier.padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text); TextButton(cancel) { Text("取消", color = Palette.Amber) }
    }
}

@Composable
private fun LoopBanner(c: PracticeController, modifier: Modifier) {
    val l = c.loop ?: return
    val a = c.score.measures[l.first].number
    val b = c.score.measures[l.last].number
    Surface(modifier.padding(10.dp), RoundedCornerShape(24.dp), Color(0xFFFFF3DF), Palette.Ink, shadowElevation = 2.dp) {
        Text(
            "循环第 $a–$b 小节" + (if (c.loopCount > 0) " · 已完成 ${c.loopCount} 遍" else "") + (c.lastLoop?.takeIf { it.expected > 0 }?.let { " · 上一遍 ${it.percent}%" } ?: ""),
            Modifier.padding(horizontal = 18.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun FeedbackLabel(c: PracticeController, modifier: Modifier) {
    if (c.mode != PracticeMode.TEMPO || !c.playing) return
    val (text, color) = when (c.feedback) {
        Judgement.PERFECT -> "准时" to Palette.Ok
        Judgement.GOOD -> "良好" to Palette.Ok
        Judgement.EARLY -> "偏早" to Palette.Amber
        Judgement.LATE -> "偏晚" to Palette.Amber
        Judgement.MISSED -> "漏弹" to Palette.Bad
        null -> return
    }
    Surface(modifier, RoundedCornerShape(16.dp), color, Color.White) { Text(text, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontWeight = FontWeight.Bold) }
}

@Composable
private fun Controls(c: PracticeController, picking: Boolean, fingers: FingerMode, onFingers: (FingerMode) -> Unit, zoom: ((Int) -> Unit)?, onLoop: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton({ c.restart() }) { Icon(Icons.Rounded.SkipPrevious, "从头开始") }
        FilledIconButton({ c.toggle() }, Modifier.size(52.dp)) { Icon(if (c.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (c.playing) "暂停" else "播放", Modifier.size(30.dp)) }
        Row(Modifier.clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceVariant), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ c.changeSpeed(c.speed - 0.05) }) { Icon(Icons.Rounded.Remove, "减慢") }
            Text("${Math.round(c.speed * 100)}%", Modifier.width(52.dp).clickable { c.changeSpeed(1.0) }, textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = FontWeight.SemiBold)
            IconButton({ c.changeSpeed(c.speed + 0.05) }) { Icon(Icons.Rounded.Add, "加快") }
        }
        if (c.usedHands.size == 2) Segments(listOf(setOf(Hand.LEFT), setOf(Hand.LEFT, Hand.RIGHT), setOf(Hand.RIGHT)), if (c.hands.size == 2) setOf(Hand.LEFT, Hand.RIGHT) else c.hands,
            { if (it.size == 2) "双手" else if (Hand.LEFT in it) "左手" else "右手" }) { c.changeHands(it) }
        Toggle(picking || c.loop != null, "循环", Icons.Rounded.Repeat, onLoop)
        if (c.loop != null && c.mode == PracticeMode.TEMPO) Toggle(c.autoSpeedUp, "达标提速", Icons.Rounded.TrendingUp) { c.toggleAutoSpeedUp() }
        Toggle(c.metronome, "节拍器", Icons.Rounded.Timer) { c.toggleMetronome() }
        if (c.mode == PracticeMode.WAIT) Toggle(c.showHints, "琴键提示", Icons.Rounded.Lightbulb) { c.toggleHints() }
        FilterChip(fingers != FingerMode.OFF, { onFingers(FingerMode.entries[(fingers.ordinal + 1) % 3]) }, { Text("指法：${fingers.label}") }, leadingIcon = { Icon(Icons.Rounded.BackHand, null, Modifier.size(18.dp)) }, modifier = Modifier.height(40.dp))
        if (zoom != null) Row {
            IconButton({ zoom(-6) }) { Icon(Icons.Rounded.ZoomOut, "缩小曲谱", tint = Palette.Muted) }
            IconButton({ zoom(6) }) { Icon(Icons.Rounded.ZoomIn, "放大曲谱", tint = Palette.Muted) }
        }
    }
}

@Composable
private fun Toggle(on: Boolean, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) =
    FilterChip(on, onClick, { Text(label) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) }, modifier = Modifier.height(40.dp))

@Composable
fun Stars(n: Int, size: Int = 36) = Row {
    repeat(3) { i -> Icon(if (i < n) Icons.Rounded.Star else Icons.Rounded.StarBorder, null, Modifier.size(size.dp), tint = if (i < n) Palette.Amber else Color(0xFFCFCABD)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultCard(r: RunResult, c: PracticeController, modifier: Modifier, dismiss: () -> Unit) {
    Surface(modifier.padding(16.dp).widthIn(max = 620.dp), MaterialTheme.shapes.large, Color.White, shadowElevation = 12.dp) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.percent}%", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(16.dp))
                Stars(r.stars)
            }
            val timing = if (c.mode == PracticeMode.TEMPO) when {
                r.early > r.late * 2 && r.early > r.expected / 10 -> "整体偏早，试着多听节拍器"
                r.late > r.early * 2 && r.late > r.expected / 10 -> "整体偏晚，可以先降低速度"
                else -> null
            } else null
            Text(buildList {
                add("弹对 ${r.hit}/${r.expected}")
                if (r.wrong > 0) add("错音 ${r.wrong}")
                if (c.mode == PracticeMode.TEMPO) { add("准时 ${r.perfect}"); add("偏早 ${r.early}"); add("偏晚 ${r.late}") }
                add("速度 ${Math.round(r.speed * 100)}%")
            }.joinToString("　"), color = Palette.Muted)
            timing?.let { Text(it, fontWeight = FontWeight.Medium) }
            if (r.measures.size > 1) {
                Text("各小节准确率，点一下可以单独练", style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp), maxLines = 5) {
                    r.measures.forEach { m ->
                        val color = when { m.expected == 0 -> Palette.Line; m.accuracy >= 0.95 -> Palette.Ok; m.accuracy >= 0.8 -> Color(0xFF9CCB6B); m.accuracy >= 0.6 -> Palette.Amber; else -> Palette.Bad }
                        Box(Modifier.size(26.dp).clip(RoundedCornerShape(5.dp)).background(color).clickable { c.practiceWeakSpot(m.written..m.written) }, Alignment.Center) {
                            Text("${m.number}", color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(dismiss) { Text("关闭") }
                OutlinedButton({ dismiss(); c.restart(); c.play() }) { Text("再来一遍") }
                r.weakest()?.let { w -> Button({ c.practiceWeakSpot(w) }) { Text("练薄弱小节") } }
            }
        }
    }
}
