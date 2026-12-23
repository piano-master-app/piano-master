package app.pianomaster.score

/** 每个四分音符的 tick 数。10080 = 2^5·3^2·5·7，常见的三、五、六、七、九连音都能整除。 */
const val TPQ = 10080

enum class NoteType(val xml: String, val ticks: Int, val flags: Int) {
    LONG("long", TPQ * 16, 0),
    BREVE("breve", TPQ * 8, 0),
    WHOLE("whole", TPQ * 4, 0),
    HALF("half", TPQ * 2, 0),
    QUARTER("quarter", TPQ, 0),
    EIGHTH("eighth", TPQ / 2, 1),
    N16("16th", TPQ / 4, 2),
    N32("32nd", TPQ / 8, 3),
    N64("64th", TPQ / 16, 4),
    N128("128th", TPQ / 32, 5);

    fun withDots(dots: Int): Int {
        var total = ticks
        var add = ticks
        repeat(dots) { add /= 2; total += add }
        return total
    }

    companion object {
        fun of(name: String?): NoteType? = entries.firstOrNull { it.xml == name }
    }
}

enum class Artic(val xml: String, val group: String) {
    STACCATO("staccato", "articulations"),
    STACCATISSIMO("staccatissimo", "articulations"),
    TENUTO("tenuto", "articulations"),
    ACCENT("accent", "articulations"),
    MARCATO("strong-accent", "articulations"),
    TRILL("trill-mark", "ornaments"),
    TURN("turn", "ornaments"),
    MORDENT("mordent", "ornaments"),
    SHORT_TRILL("inverted-mordent", "ornaments"),
    FERMATA("fermata", ""),
}

enum class Grace { ACCIACCATURA, APPOGGIATURA }

enum class BeamMode { AUTO, NONE, BEGIN, MID, END }

class Tuplet(val actual: Int, val normal: Int)

enum class TremoloKind { SINGLE, START, STOP }

/** @param marks 斜杠条数 */
class Tremolo(val kind: TremoloKind, val marks: Int)

/** @param tpc 五度圈音名编号（14 = C，每加 1 升一个五度），用来区分升 C 与降 D。 */
class ScoreNote(
    val id: String,
    val midi: Int,
    val tpc: Int,
    val accidental: String? = null,
    var tieStart: Boolean = false,
    var tieStop: Boolean = false,
    val finger: String? = null,
    val silent: Boolean = false,
    /** 颤音、波音标了几根手指时，按弹的先后排列。 */
    val fingers: List<Int> = emptyList(),
)

/** 一个和弦或休止符。[tick] 相对所在小节开头；[notes] 为空表示休止符。 */
class ScoreEvent(
    val id: String,
    val staff: Int,
    val voice: Int,
    val measure: Int,
    val tick: Int,
    val dur: Int,
    val type: NoteType,
    val dots: Int = 0,
    val notes: List<ScoreNote> = emptyList(),
    val grace: Grace? = null,
    val tuplets: List<Tuplet> = emptyList(),
    val beamMode: BeamMode = BeamMode.AUTO,
    val beamGroup: String? = null,
    val stemUp: Boolean? = null,
    val artics: Set<Artic> = emptySet(),
    val staffMove: Int = 0,
    val arpeggio: Boolean = false,
    val wholeMeasure: Boolean = false,
    val lyrics: List<String> = emptyList(),
    val tremolo: Tremolo? = null,
    /** 颤音上方的升降号：1 升、-1 降、0 还原；没写为 null。 */
    val ornamentAlter: Int? = null,
) {
    val isRest get() = notes.isEmpty()
    val displayStaff get() = staff + staffMove
}

class ClefChange(val staff: Int, val tick: Int, val clef: Clef)

enum class Clef(val sign: String, val line: Int, val octave: Int) {
    G("G", 2, 0), G8VA("G", 2, 1), G8VB("G", 2, -1), G15MA("G", 2, 2), G15MB("G", 2, -2),
    F("F", 4, 0), F8VA("F", 4, 1), F8VB("F", 4, -1), F15MB("F", 4, -2),
    C3("C", 3, 0), C4("C", 4, 0), C1("C", 1, 0);

    companion object {
        fun ofMuseScore(s: String): Clef = when (s) {
            "G", "0" -> G
            "G8va" -> G8VA
            "G8vb", "G8vbp", "G8vbo", "G8vbc" -> G8VB
            "G15ma" -> G15MA
            "G15mb" -> G15MB
            "F", "4" -> F
            "F8va", "F_8va" -> F8VA
            "F8vb" -> F8VB
            "F15mb" -> F15MB
            "C1" -> C1
            "C3" -> C3
            "C4" -> C4
            else -> if (s.startsWith("F")) F else G
        }
    }
}

class TempoMark(val tick: Int, val qpm: Double, val text: String? = null)
class DynamicMark(val staff: Int, val tick: Int, val name: String, val velocity: Int)
class HarmonyMark(val staff: Int, val tick: Int, val rootTpc: Int?, val bassTpc: Int?, val kind: String)
class TextMark(val staff: Int, val tick: Int, val text: String)

enum class JumpUntil { END, FINE, CODA }
class Jump(val text: String, val toSegno: Boolean, val until: JumpUntil, val playRepeats: Boolean)

class Measure(
    val index: Int,
    val start: Int,
    val length: Int,
    val beats: Int,
    val beatType: Int,
    val fifths: Int,
) {
    val events = ArrayList<ScoreEvent>()
    val clefs = ArrayList<ClefChange>()
    val tempos = ArrayList<TempoMark>()
    val dynamics = ArrayList<DynamicMark>()
    val harmonies = ArrayList<HarmonyMark>()
    val texts = ArrayList<TextMark>()
    var startRepeat = false
    /** 0 表示没有反复；否则为总演奏次数。 */
    var endRepeat = 0
    var endings: Set<Int> = emptySet()
    var segno = false
    var coda = false
    var toCoda = false
    var fine = false
    var jump: Jump? = null
    var doubleBar = false
    /** 弱起或被拆分的小节，不占小节号。 */
    var irregular = false
    /** 显示用的小节号；弱起小节为 0。 */
    var number = 0
    val end get() = start + length
    val nominal get() = beats * TPQ * 4 / beatType
    /** 一拍（按拍号分母，复拍子按附点）的长度。 */
    val beatTicks get() = if (beatType >= 8 && beats % 3 == 0) TPQ * 4 / beatType * 3 else TPQ * 4 / beatType
}

enum class SpanKind { PEDAL, CRESCENDO, DIMINUENDO, OTTAVA }

/** 跨越一段范围的记号，起止都是曲谱绝对 tick（未展开反复）。 */
class Span(val kind: SpanKind, val staff: Int, val start: Int, val end: Int, val octaves: Int = 0)

class Slur(val startEvent: String, val endEvent: String)

class Score(
    val title: String,
    val composer: String,
    val staffCount: Int,
    val initialClefs: List<Clef>,
    val measures: List<Measure>,
    val spans: List<Span> = emptyList(),
    val slurs: List<Slur> = emptyList(),
    /** 原始文件里全部乐器的名称，以及当前用的是哪一个。 */
    val partNames: List<String> = emptyList(),
    val partIndex: Int = 0,
    private val sourceXml: String? = null,
) {
    /** 交给排版引擎的 MusicXML，其中每个音符的 id 与 [ScoreNote.id] 一致。 */
    val engravingXml: String by lazy { sourceXml ?: MusicXmlWriter(this).write() }

    /** 附上推荐指法的版本。[fingers] 为音符 id → 手指。 */
    fun engravingXml(fingers: Map<String, Int>): String = when {
        fingers.isEmpty() -> engravingXml
        sourceXml == null -> MusicXmlWriter(this, fingers).write()
        else -> MusicXmlParser.addFingers(sourceXml, fingers)
    }

    /** 换掉曲名和作者，其余不变。 */
    fun withInfo(title: String, composer: String) =
        Score(title, composer, staffCount, initialClefs, measures, spans, slurs, partNames, partIndex, sourceXml)

    val noteCount get() = measures.sumOf { m -> m.events.sumOf { it.notes.size } }

    /** 踏板的起止，按先后排好。换踩时前后两段常有重叠，前一段在后一段踩下时就结束，否则会把新踩的踏板松开；同一处标了两遍的只留长的。 */
    val pedals: List<Span> by lazy {
        spans.filter { it.kind == SpanKind.PEDAL }.sortedWith(compareBy({ it.start }, { -it.end })).distinctBy { it.start }
            .let { l -> l.mapIndexed { i, s -> Span(s.kind, s.staff, s.start, minOf(s.end, l.getOrNull(i + 1)?.start ?: s.end)) } }
    }

    /** 八度记号带来的实际音高偏移（半音）。 */
    fun ottavaShift(staff: Int, absTick: Int): Int =
        12 * spans.filter { it.kind == SpanKind.OTTAVA && it.staff == staff && absTick >= it.start && absTick < it.end }
            .sumOf { it.octaves }
}

class ScoreFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

private const val FIFTHS = "FCGDAEB"

/** 音名、升降（半音）、八度。 */
class Spelling(val step: Char, val alter: Int, val octave: Int)

fun spell(midi: Int, tpc: Int): Spelling {
    val step = FIFTHS[Math.floorMod(tpc + 1, 7)]
    val alter = Math.floorDiv(tpc + 1, 7) - 2
    return Spelling(step, alter, Math.floorDiv(midi - alter, 12) - 1)
}

fun tpcOf(step: Char, alter: Int): Int = FIFTHS.indexOf(step) - 1 + (alter + 2) * 7

/** 调号给某个音名带来的升降。 */
fun keyAlter(fifths: Int, step: Char): Int = when {
    fifths > 0 && FIFTHS.indexOf(step) < fifths -> 1
    fifths < 0 && FIFTHS.reversed().indexOf(step) < -fifths -> -1
    else -> 0
}

/** 按调号给一个 MIDI 音高选最自然的写法。 */
fun guessTpc(midi: Int, fifths: Int): Int {
    // 以调的主音为中心，在五度圈上取 [-5, +6] 范围内的写法
    val center = 14 + fifths
    val base = 14 + Math.floorMod(midi * 7, 12)
    var t = base
    while (t > center + 6) t -= 12
    while (t < center - 5) t += 12
    return t
}
