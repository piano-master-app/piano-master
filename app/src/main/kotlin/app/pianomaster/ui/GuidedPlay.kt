package app.pianomaster.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.FingerMode
import app.pianomaster.data.HintMode
import app.pianomaster.practice.PracticeController
import app.pianomaster.score.NextStep
import app.pianomaster.score.PracticeConfig
import app.pianomaster.score.PracticeMode
import app.pianomaster.score.RunResult
import app.pianomaster.score.Score
import app.pianomaster.score.Timeline
import app.pianomaster.score.content.PlayView
import app.pianomaster.score.t

/** 一步一步带着弹：课程和分步学习共用。界面上只有这一步要做的事，没有其他开关。 */
@Composable
fun GuidedPlay(
    app: Container, score: Score, timeline: Timeline, pieceId: String?, title: String, text: String, config: PracticeConfig, view: PlayView, hints: HintMode,
    passPercent: Int, range: IntRange? = null, doneLabel: String = t("继续"), onRun: (RunResult?) -> Unit = {}, onDone: () -> Unit,
) {
    val short = shortScreen()
    // 矮屏放不下两样，留下初学者看得懂的色块
    @Suppress("NAME_SHADOWING") val view = if (short && view == PlayView.BOTH) PlayView.FALL else view
    val c = rememberController(app, score, timeline, pieceId, config, range, hints)
    val settings by app.settings.state.collectAsStateWithLifecycle()
    // 矮屏放不下手势
    val canHands = canShowHands() && !short
    val hands = canHands && settings.handsOn(c.mode)
    val shown = remember(range) { timeline.notes.filter { n -> range == null || timeline.measures[n.measure].written.index in range }.ifEmpty { timeline.notes } }
    val layout = rememberLayout(shown.minOf { it.midi }, shown.maxOf { it.midi }, 24)
    var touched by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf(false) }
    LaunchedEffect(c.playing) { if (c.playing) touched = true }
    LaunchedEffect(c.listened) { if (c.listened > 0) { heard = true; onRun(null) } }
    LaunchedEffect(c.result) { c.result?.let(onRun) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = if (short) 0.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (short) Row(Modifier.weight(1f), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(text, color = Palette.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(text, color = Palette.Muted)
            }
            if (c.mode != PracticeMode.WAIT) BeatDots(c)
            if (touched && c.mode != PracticeMode.WAIT) FilledIconButton({ c.toggle() }, Modifier.padding(start = 12.dp).size(48.dp)) { Icon(if (c.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (c.playing) t("暂停") else t("播放")) }
            if (canHands) HandToggle(hands, Modifier.padding(start = 12.dp)) { app.settings.update { it.withHands(c.mode, !hands) } }
            TextButton(onDone, Modifier.padding(start = 8.dp)) { Text(t("跳过")) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize()) {
                if (view != PlayView.FALL) ScorePane(app, c, Modifier.weight(1f).fillMaxWidth()) { }
                if (hands) HandDemo(app, c, Modifier.weight(1.15f).fillMaxWidth())
                // 开着手势时，“两者”里的下落音符让位给手
                if (view == PlayView.FALL || (view == PlayView.BOTH && !hands)) NoteFall(c, layout, Modifier.weight(if (view == PlayView.BOTH) 0.8f else 1f).fillMaxWidth(), settings.fingers != FingerMode.OFF)
            }
            if (c.countdown > 0 && c.playing) CountIn(c.countdown, Modifier.align(Alignment.Center))
            val r = c.result
            when {
                r != null -> Overlay {
                    val ok = r.percent >= passPercent
                    val next = remember(r) { NextStep.after(r, c.mode) { score.measures[it].number } }
                    val silent = next is NextStep.NothingHeard
                    if (!silent) Stars(r.stars, if (short) 28 else 48)
                    Text(if (silent) t("没听到你弹琴") else t("准确率 {0}%", r.percent), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text(if (ok) t("过关了") else t(next.advice), color = if (ok) Palette.Ok else Palette.Ink, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 460.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        fun again() { c.restart(); if (c.mode == PracticeMode.TEMPO) c.play() }
                        if (ok) { OutlinedButton({ again() }) { Text(t("再来一遍")) }; Button(onDone) { Text(doneLabel) } }
                        else {
                            val connect = LocalOpenConnect.current
                            if (silent) OutlinedButton(connect) { Text(t("检查连接")) } else OutlinedButton(onDone) { Text(t("先往下学")) }
                            val slower = (next as? NextStep.SlowDown)?.speed
                            if (next is NextStep.BackToWait) Button({ c.changeMode(PracticeMode.WAIT) }) { Text(t("先不计时间弹")) }
                            else Button({ if (slower != null) c.changeSpeed(slower); again() }) { Text(if (slower != null && slower < r.speed) t("放慢到 {0}% 再来", Math.round(slower * 100)) else t("再来一遍")) }
                        }
                    }
                }
                heard && !c.playing -> Overlay {
                    Text(t("听完了"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text(t("心里能跟着哼出来，弹起来会容易很多。"), color = Palette.Muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { OutlinedButton({ c.play() }) { Text(t("再听一遍")) }; Button(onDone) { Text(doneLabel) } }
                }
                !touched && c.mode != PracticeMode.WAIT -> Overlay {
                    FilledIconButton({ c.play() }, Modifier.size(if (short) 60.dp else 88.dp)) { Icon(Icons.Rounded.PlayArrow, t("开始"), Modifier.size(if (short) 36.dp else 52.dp)) }
                    Text(if (c.mode == PracticeMode.LISTEN) t("点一下开始听") else t("手放好再点开始，会先数一小节预备拍"), color = Palette.Ink, fontWeight = FontWeight.Medium)
                }
                !touched -> Surface(Modifier.align(if (view == PlayView.STAFF) Alignment.BottomCenter else Alignment.TopCenter).padding(12.dp), RoundedCornerShape(24.dp), if (view == PlayView.FALL) Color.White else Palette.Night, if (view == PlayView.FALL) Palette.Ink else Color.White) {
                    Text(t("按下键盘上亮起的琴键，就开始了"), Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
                }
            }
        }
        PianoKeyboard(layout, c.keys, Modifier.fillMaxWidth().height(keyboardHeight()), settings.showNoteNames, settings.fingers != FingerMode.OFF, naming = settings.naming, onDown = c::touchDown, onUp = c::touchUp)
    }
}

@Composable
private fun Overlay(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().background(Palette.Paper.copy(alpha = 0.55f)).clickable(enabled = false) { }, Alignment.Center) {
    Surface(shape = MaterialTheme.shapes.large, color = Palette.Card, shadowElevation = 10.dp) {
        Column(Modifier.padding(horizontal = 40.dp, vertical = if (shortScreen()) 10.dp else 26.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (shortScreen()) 4.dp else 14.dp)) { content() }
    }
}

/** 预备拍倒数，放在圆底上，深浅背景都看得清。 */
@Composable
fun CountIn(n: Int, modifier: Modifier = Modifier) = Surface(modifier.size(if (shortScreen()) 96.dp else 132.dp), CircleShape, Palette.Night.copy(alpha = 0.92f), Color.White) {
    Box(contentAlignment = Alignment.Center) { Text("$n", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold) }
}

/** 拍点：亮起的是现在这一拍，第一拍颜色更重。 */
@Composable
fun BeatDots(c: PracticeController) = Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
    repeat(c.beatsPerMeasure.coerceIn(1, 12)) { i ->
        val on = c.playing && c.beat == i + 1
        Box(Modifier.size(if (on) 18.dp else 12.dp).clip(CircleShape).background(if (on) (if (i == 0) Palette.Left else Palette.Right) else Palette.Line))
    }
}
