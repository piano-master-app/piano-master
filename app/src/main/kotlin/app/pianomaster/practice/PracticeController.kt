package app.pianomaster.practice

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.pianomaster.Container
import app.pianomaster.audio.PianoSynth
import app.pianomaster.data.FingerMode
import app.pianomaster.data.addPractice
import app.pianomaster.data.saveResult
import app.pianomaster.midi.KeyListener
import app.pianomaster.score.Fingering
import app.pianomaster.score.Hand
import app.pianomaster.score.Judgement
import app.pianomaster.score.PerfNote
import app.pianomaster.score.PracticeConfig
import app.pianomaster.score.PracticeMode
import app.pianomaster.score.PracticeSession
import app.pianomaster.score.RunResult
import app.pianomaster.score.Score
import app.pianomaster.score.SessionEvent
import app.pianomaster.score.Timeline

enum class KeyState { NONE, USER, OK, BAD, AUTO_RIGHT, AUTO_LEFT }

/** 键盘每个键的显示状态。在练习线程和 MIDI 线程写，在绘制时读，用版本号触发重绘。 */
class KeyBoardState {
    val keys = Array(128) { KeyState.NONE }
    val hints = arrayOfNulls<PerfNote>(128)
    var version by mutableIntStateOf(0)
        private set

    fun set(midi: Int, s: KeyState) { if (keys[midi] != s) { keys[midi] = s; version++ } }
    fun setHints(notes: List<PerfNote>) {
        hints.fill(null)
        for (n in notes) hints[n.midi] = n
        version++
    }
    fun clear() { keys.fill(KeyState.NONE); hints.fill(null); version++ }
}

/**
 * 把判定逻辑、声音、键盘和曲谱显示接在一起。
 * 判定在独立的高优先级线程里按约 4 毫秒的间隔推进，不受界面卡顿影响。
 */
class PracticeController(
    private val app: Container,
    val score: Score,
    val timeline: Timeline,
    private val pieceId: String?,
    initial: PracticeConfig,
) : KeyListener {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("practice", Process.THREAD_PRIORITY_URGENT_AUDIO).apply { start() }
    private val worker = Handler(thread.looper)
    private val lock = Any()

    var mode by mutableStateOf(initial.mode); private set
    var hands by mutableStateOf(initial.hands); private set
    var speed by mutableStateOf(initial.speed); private set
    /** 循环范围，曲谱上的小节序号。 */
    var loop by mutableStateOf<IntRange?>(null); private set
    var metronome by mutableStateOf(false); private set
    var autoSpeedUp by mutableStateOf(false); private set
    var showHints by mutableStateOf(true); private set
    var playing by mutableStateOf(false); private set
    var countdown by mutableIntStateOf(0); private set
    var result by mutableStateOf<RunResult?>(null)
    var lastLoop by mutableStateOf<RunResult?>(null); private set
    var loopCount by mutableIntStateOf(0); private set
    var feedback by mutableStateOf<Judgement?>(null); private set
    val keys = KeyBoardState()

    @Volatile var position = 0.0; private set
    private val anyPitch = initial.anyPitch
    private var startMeasure = 0
    private var session = PracticeSession(timeline, config())
    private var lastNanos = 0L
    private var shownCursor = -2
    private var shownMeasure = -1
    private var shownExpect = ""
    private var shownHints: List<PerfNote> = emptyList()
    @Volatile private var running = false
    private val visited = HashSet<Int>()
    private var practiced = 0.0
    private var lastInputAt = 0L
    private val js = StringBuilder()
    val usedHands: Set<Hand> = timeline.notes.map { it.hand }.toSet()
    private val fingering: Map<Int, Int> = Fingering.recommend(timeline).also { r -> timeline.notes.forEach { it.suggested = r[it.index] } }
    private val keyPoints: Set<Int> = Fingering.keyPoints(timeline, fingering)
    /** 已判定音符的颜色，曲谱重新载入后要补画。 */
    private val marks = LinkedHashMap<String, String>()

    init {
        app.midi.addListener(this)
        position = session.position
    }

    private fun config() = PracticeConfig(
        mode = mode, hands = hands, speed = speed, loop = loop?.let(::playedRange), from = startMeasure,
        countInBeats = if (mode == PracticeMode.TEMPO) timeline.measures[startMeasure].written.let { (it.nominal / it.beatTicks).coerceIn(2, 4) } else 0,
        autoSpeedUp = autoSpeedUp, targetSpeed = 1.0, anyPitch = anyPitch,
        latencyMs = app.settings.value.latencyMs.toDouble(),
    )

    /** 曲谱小节 → 演奏顺序中第一次出现的位置。 */
    private fun playedRange(r: IntRange): IntRange {
        val a = timeline.measures.indexOfFirst { it.written.index == r.first }.coerceAtLeast(0)
        val b = (a until timeline.measures.size).firstOrNull { timeline.measures[it].written.index == r.last } ?: a
        return a..b
    }

    /** 要画到曲谱上的推荐指法：音符 id → 手指。反复演奏的同一个音只取第一次。 */
    fun fingersFor(mode: FingerMode): Map<String, Int> {
        if (mode == FingerMode.OFF) return emptyMap()
        val out = HashMap<String, Int>()
        for (n in timeline.notes) if (n.finger == null && (mode == FingerMode.ALL || n.index in keyPoints)) n.suggested?.let { out.putIfAbsent(n.ids[0], it) }
        return out
    }

    // ---- 设置，均在主线程调用 ----

    private fun rebuild(change: () -> Unit) {
        pause()
        change()
        synchronized(lock) {
            session = PracticeSession(timeline, config())
            position = session.position
            shownCursor = -2; shownMeasure = -1; shownExpect = ""; shownHints = emptyList(); visited.clear(); marks.clear()
            keys.clear()
        }
        result = null; lastLoop = null; loopCount = 0; feedback = null
        app.engraver.run("pm.clearMarks();pm.expect([],[]);pm.setWeak([]);")
        refresh()
    }

    fun changeMode(m: PracticeMode) = rebuild { mode = m }
    fun changeHands(h: Set<Hand>) = rebuild { hands = h; app.engraver.run("pm.setDim(${dimIndex(h)})") }
    private fun dimIndex(h: Set<Hand>) = when { h.size == 2 || usedHands.size < 2 -> "null"; Hand.RIGHT in h -> "1"; else -> "0" }

    fun changeLoop(r: IntRange?) = rebuild {
        loop = r; startMeasure = 0
        app.engraver.run(if (r == null) "pm.setLoop(null)" else "pm.setLoop(${r.first},${r.last});pm.toMeasure(${r.first})")
    }

    fun startFrom(written: Int) = rebuild {
        startMeasure = timeline.measures.indexOfFirst { it.written.index == written }.coerceAtLeast(0)
    }

    fun restart() = rebuild { startMeasure = 0; app.engraver.run("pm.toMeasure(${loop?.first ?: 0})") }

    fun changeSpeed(s: Double) {
        speed = (Math.round(s * 100) / 100.0).coerceIn(0.2, 1.5)
        synchronized(lock) { session.setSpeed(speed); shownCursor = -2 }
    }

    fun toggleMetronome() { metronome = !metronome }
    fun toggleHints() { showHints = !showHints; refresh() }
    fun toggleAutoSpeedUp() = rebuild { autoSpeedUp = !autoSpeedUp }

    fun practiceWeakSpot(r: IntRange) {
        mode = PracticeMode.WAIT
        changeLoop(r.first.coerceAtLeast(0)..r.last.coerceAtMost(score.measures.size - 1))
        play()
    }

    /** 曲谱排好版之后调用，补上光标和选区。 */
    fun onScoreReady() {
        synchronized(lock) {
            shownCursor = -2; shownExpect = ""
            for ((cls, ids) in marks.entries.groupBy({ it.value }, { it.key })) js.append("pm.mark([${ids.joinToString(",") { "'$it'" }}],'$cls');")
        }
        app.engraver.run("pm.setDim(${dimIndex(hands)});" + (loop?.let { "pm.setLoop(${it.first},${it.last});" } ?: ""))
        refresh()
    }

    fun toggle() = if (playing) pause() else play()

    fun play() {
        if (playing) return
        if (synchronized(lock) { session.finished }) rebuild { startMeasure = 0 }
        result = null
        playing = true
        running = true
        lastNanos = System.nanoTime()
        synchronized(lock) { shownCursor = -2 }
        worker.post(ticker)
    }

    fun pause() {
        if (!playing) return
        playing = false
        running = false
        worker.removeCallbacks(ticker)
        silence()
        app.engraver.run("pm.freeze()")
        flushPracticeTime()
    }

    fun close() {
        pause()
        app.midi.removeListener(this)
        thread.quitSafely()
        silence()
    }

    private fun silence() {
        app.synth.allOff()
        if (app.settings.value.playOnInstrument) app.midi.allOff()
        for (i in 0..127) if (keys.keys[i] == KeyState.AUTO_LEFT || keys.keys[i] == KeyState.AUTO_RIGHT) keys.set(i, KeyState.NONE)
    }

    private fun flushPracticeTime() {
        val ms = practiced.toLong()
        practiced = 0.0
        if (ms > 1000) app.progress.addPractice(pieceId, ms)
    }

    // ---- 练习线程 ----

    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            val now = System.nanoTime()
            // 应用被系统暂停后恢复时，不一次跳过很长一段
            val dt = ((now - lastNanos) / 1e6).coerceIn(0.0, 100.0)
            lastNanos = now
            synchronized(lock) {
                handle(session.advance(dt))
                position = session.position
                val c = session.countInRemaining
                if (c != countdown) main.post { countdown = c }
            }
            if (mode != PracticeMode.LISTEN && now - lastInputAt < 15_000_000_000L) practiced += dt
            worker.postDelayed(this, 4)
        }
    }

    private fun handle(events: List<SessionEvent>) {
        val s = app.settings.value
        for (e in events) when (e) {
            is SessionEvent.PlayNote -> {
                val vel = (e.note.velocity * 0.9).toInt().coerceIn(1, 127)
                if (s.playOnInstrument) app.midi.playNote(e.note.midi, vel) else app.synth.noteOn(e.note.midi, vel, PianoSynth.AUTO)
                keys.set(e.note.midi, if (e.note.hand == Hand.RIGHT) KeyState.AUTO_RIGHT else KeyState.AUTO_LEFT)
            }
            is SessionEvent.StopNote -> {
                if (s.playOnInstrument) app.midi.stopNote(e.note.midi) else app.synth.noteOff(e.note.midi, PianoSynth.AUTO)
                if (keys.keys[e.note.midi].let { it == KeyState.AUTO_LEFT || it == KeyState.AUTO_RIGHT }) keys.set(e.note.midi, KeyState.NONE)
            }
            is SessionEvent.Pedal -> if (s.playOnInstrument) app.midi.playPedal(e.down) else app.synth.pedal(e.down, PianoSynth.AUTO)
            is SessionEvent.Click -> if (metronome || session.countInRemaining > 0) app.synth.click(e.downbeat)
            is SessionEvent.Judged -> {
                val cls = if (e.judgement == Judgement.MISSED) "bad" else "ok"
                e.note.ids.forEach { marks[it] = cls }
                js.append("pm.mark([").append(e.note.ids.joinToString(",") { "'$it'" }).append("],'").append(cls).append("');")
                if (mode == PracticeMode.TEMPO) {
                    Log.d(TAG, "${e.note.midi} ${e.judgement} %.1f".format(e.deltaMs))
                    main.post { feedback = e.judgement }
                }
            }
            is SessionEvent.Wrong -> Unit
            is SessionEvent.StepChanged -> Unit
            is SessionEvent.LoopRestarted -> {
                js.append("pm.clearMarks();"); marks.clear()
                shownCursor = -2; visited.clear()
                val r = e.result; val v = e.newSpeed
                main.post {
                    lastLoop = r; loopCount++; speed = v
                    if (mode != PracticeMode.LISTEN && r.hit > 0) pieceId?.let { app.progress.saveResult(it, r, whole = false) }
                }
            }
            is SessionEvent.Finished -> main.post { finish(e.result) }
        }
        updateScore()
    }

    private fun finish(r: RunResult) {
        pause()
        synchronized(lock) { shownHints = emptyList(); shownExpect = ""; keys.setHints(emptyList()) }
        app.engraver.run("pm.hideCursor();pm.expect([],[])")
        if (mode == PracticeMode.LISTEN) { rebuild { startMeasure = 0 }; return }
        val whole = startMeasure == 0 && hands.containsAll(usedHands)
        if (r.hit > 0) pieceId?.let { app.progress.saveResult(it, r, whole) }
        val weak = r.measures.filter { it.expected > 0 && it.accuracy < 0.8 }.joinToString(",") { it.written.toString() }
        app.engraver.run("pm.setWeak([$weak])")
        result = r
    }

    private fun refresh() = synchronized(lock) { updateScore() }

    /** 同步光标、提示音和琴键提示。持有锁时调用。 */
    private fun updateScore() {
        val step = session.cursorStep
        val expected = session.expected()
        if (step != shownCursor && step in timeline.steps.indices) {
            shownCursor = step
            val st = timeline.steps[step]
            if (st.measure != shownMeasure) {
                shownMeasure = st.measure
                val w = timeline.measures[st.measure].written.index
                // 反复到同一小节时，擦掉上一遍留下的颜色
                if (!visited.add(w)) {
                    val ids = timeline.notes.filter { timeline.measures[it.measure].written.index == w }.flatMap { it.ids }.distinct()
                    marks.keys.removeAll(ids.toSet())
                    js.append("pm.clearMarks([").append(ids.joinToString(",") { "'$it'" }).append("]);")
                }
            }
            val moving = running && mode != PracticeMode.WAIT
            val next = timeline.steps.getOrNull(step + 1)?.timeMs ?: timeline.durationMs
            val ms = if (moving) ((next - maxOf(session.position, st.timeMs)) / speed).coerceAtLeast(0.0).toInt() else 0
            js.append("pm.place(").append(step).append(',').append(ms).append(");")
        }
        if (mode == PracticeMode.WAIT) {
            fun ids(h: Hand) = expected.filter { it.hand == h }.joinToString(",", "[", "]") { "'${it.ids[0]}'" }
            val call = "pm.expect(${ids(Hand.RIGHT)},${ids(Hand.LEFT)});"
            if (call != shownExpect) { js.append(call); shownExpect = call }
        }
        val hints = if (showHints && mode == PracticeMode.WAIT) expected else emptyList()
        if (hints != shownHints) { keys.setHints(hints); shownHints = hints }
        if (js.isNotEmpty()) { app.engraver.run(js.toString()); js.setLength(0) }
    }

    // ---- 按键输入 ----

    override fun onKeyDown(midi: Int, velocity: Int) {
        if (app.settings.value.monitorMidi) app.synth.noteOn(midi, velocity)
        press(midi)
    }

    override fun onKeyUp(midi: Int) {
        if (app.settings.value.monitorMidi) app.synth.noteOff(midi)
        release(midi)
    }

    override fun onPedal(down: Boolean) { if (app.settings.value.monitorMidi) app.synth.pedal(down) }

    /** 屏幕键盘：平板必须自己发声。 */
    fun touchDown(midi: Int) { app.synth.noteOn(midi, 88); press(midi) }
    fun touchUp(midi: Int) { app.synth.noteOff(midi); release(midi) }

    private fun press(midi: Int) {
        lastInputAt = System.nanoTime()
        // 等待模式下直接弹就开始，不用先去点播放
        if (!running && mode == PracticeMode.WAIT && result == null) {
            if (synchronized(lock) { session.expected().any { anyPitch || it.midi == midi } }) main.post { play() }
        }
        val events = synchronized(lock) {
            val ev = if (running || mode == PracticeMode.WAIT) session.press(midi) else emptyList()
            handle(ev)
            position = session.position
            ev
        }
        keys.set(midi, when {
            events.any { it is SessionEvent.Judged && it.judgement != Judgement.MISSED } -> KeyState.OK
            events.any { it is SessionEvent.Wrong } -> KeyState.BAD
            else -> KeyState.USER
        })
    }

    private fun release(midi: Int) = keys.set(midi, KeyState.NONE)

    private companion object { const val TAG = "Practice" }
}
