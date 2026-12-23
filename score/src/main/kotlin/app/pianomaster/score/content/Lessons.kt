package app.pianomaster.score.content

import app.pianomaster.score.Hand
import app.pianomaster.score.Melody
import app.pianomaster.score.PracticeMode
import app.pianomaster.score.Score

class KeyHint(val midi: Int, val label: String = "", val hand: Hand = Hand.RIGHT)

sealed interface LessonStep { val title: String }

enum class Picture { POSTURE, HAND_SHAPE, RIGHT_FINGERS, LEFT_FINGERS, BOTH_HANDS, NOTE_VALUES, EIGHTHS, DOTTED, GRAND_STAFF }

/** 曲谱上标的小节号 → 小节序号。[numbers] 为 null 是整首，返回 null；一个都对不上也返回 null。 */
fun Score.rangeOf(numbers: IntRange?): IntRange? = numbers?.let { n -> measures.filter { it.number in n }.takeIf { it.isNotEmpty() }?.let { it.first().index..it.last().index } }

/** 讲解页，可附插图、键盘图和五线谱图；课包里还可以附曲谱，标出 [measures] 那几小节。[checks] 是需要学习者自己确认的动作，应用看不到姿势，只能提醒。 */
class InfoStep(
    override val title: String, val text: String, val keys: List<KeyHint> = emptyList(), val staff: List<Int> = emptyList(),
    val picture: Picture? = null, val checks: List<String> = emptyList(), val score: (() -> Score)? = null, val measures: IntRange? = null,
) : LessonStep

/** 随便按几个键，听听高低。第一次打开就能弹响，比先读说明重要。 */
class TryKeysStep(override val title: String, val text: String, val count: Int) : LessonStep

/** 找琴键：依次提示，按对进入下一个。 */
class FindKeysStep(override val title: String, val prompts: List<Prompt>) : LessonStep {
    /** @param anyOctave 任意八度的同名键都算对 */
    class Prompt(val text: String, val midi: Int, val anyOctave: Boolean = false)
}

/** 识谱：看五线谱上的音，按对应琴键。 */
class ReadNotesStep(override val title: String, val pool: List<Int>, val count: Int, val hints: Boolean = false) : LessonStep

enum class PlayView { FALL, BOTH, STAFF }

/** 弹一小段。[view]：还没学五线谱时用下落音符，学过之后逐步换成只看五线谱。 */
class PlayStep(
    override val title: String, val text: String, val hands: Set<Hand> = setOf(Hand.RIGHT, Hand.LEFT),
    val mode: PracticeMode = PracticeMode.WAIT, val anyPitch: Boolean = false, val passPercent: Int = 80, val view: PlayView = PlayView.STAFF,
    val speed: Double = 1.0,
    /** 只弹其中几小节：曲谱上标的小节号，含两端；null 为整首。 */
    val measures: IntRange? = null,
    val score: () -> Score,
) : LessonStep

/** @param piece 课包里这一课主要弹的曲子，可以打开它的主页分段细练；内置课程没有 */
class Lesson(val id: String, val title: String, val goal: String, val steps: List<LessonStep>, val piece: String? = null) {
    /** 复习时做的部分：只动手，不重看讲解。课包一课的步骤多，只做最后两步。 */
    val reviewSteps: List<LessonStep> by lazy {
        val hands = steps.filter { it !is InfoStep && it !is TryKeysStep && (it as? PlayStep)?.mode != PracticeMode.LISTEN }
        (if (piece != null) hands.takeLast(2) else hands).ifEmpty { steps }
    }
}
class LessonUnit(val title: String, val lessons: List<Lesson>)

object Lessons {
    private val R = setOf(Hand.RIGHT)
    private val L = setOf(Hand.LEFT)

    private fun p(name: String, midi: Int, any: Boolean = false) = FindKeysStep.Prompt(name, midi, any)
    private fun right(vararg k: Pair<Int, String>) = k.map { KeyHint(it.first, it.second) }
    private fun left(vararg k: Pair<Int, String>) = k.map { KeyHint(it.first, it.second, Hand.LEFT) }
    private fun song(id: String) = Songs.find(id)!!.build

    val units: List<LessonUnit> = listOf(
        LessonUnit("第一次坐到琴前", listOf(
            Lesson("start-1", "弹响第一段旋律", "坐好，放好手，用三个黑键弹出旋律", listOf(
                TryKeysStep("先弹响它", "随便按几个键，用什么手指都行。\n\n留意声音：越往左越低沉，越往右越明亮。", 6),
                InfoStep("坐姿", "姿势舒服，才弹得久、不受伤。照着图调整一下，做到了就勾上。", picture = Picture.POSTURE,
                    checks = listOf("坐在琴凳前半部分，背自然挺直", "双脚平放在地上", "手肘和琴键差不多高", "肩膀放松，没有耸起来")),
                InfoStep("手型", "想象手心里轻轻握着一个小球。用指尖触键，不要用指腹平拍。", picture = Picture.HAND_SHAPE,
                    checks = listOf("手指自然弯曲", "手腕放平，不塌下去", "拇指用侧面触键")),
                InfoStep("手指有编号", "从拇指到小指是 1 到 5，两只手都一样。\n\n以后看到数字，就知道该用哪个手指。", picture = Picture.BOTH_HANDS),
                InfoStep("找到三个黑键", "黑键总是两个一组、三个一组交替排列。\n\n右手的 2、3、4 指放在三个一组的黑键上。", keys = listOf(KeyHint(66, "2"), KeyHint(68, "3"), KeyHint(70, "4"))),
                PlayStep("弹出旋律", "色块落到琴键上时按下去。弹错没关系，应用会等你。", R, view = PlayView.FALL) {
                    Melody.score("黑键上的旋律", "A#4@4/2 G#4@3 | F#4@2/1 | A#4/2 G#4 | F#4/1 | F#4/4 F#4 G#4 G#4 | A#4/2 G#4 | F#4/1", fifths = 6, qpm = 84.0)
                },
            )),
        )),
        LessonUnit("认识键盘", listOf(
            Lesson("keys-1", "黑键和白键", "能在键盘上找到所有的 C", listOf(
                InfoStep("看黑键的分组", "黑键总是两个一组、三个一组交替排列。\n\n找音的时候先看黑键：两个一组的黑键，左边紧挨着的白键就是 C。", right(60 to "C", 72 to "C")),
                InfoStep("中央 C", "离键盘正中间最近的那个 C 叫中央 C。它是我们的出发点，两只手的位置都从它算起。", right(60 to "中央 C")),
                FindKeysStep("找出 C", listOf(p("按任意一个 C", 60, true), p("按中央 C", 60), p("按中央 C 右边的下一个 C", 72), p("按中央 C 左边的下一个 C", 48))),
            )),
            Lesson("keys-2", "C、D、E", "认识两个黑键旁边的三个白键", listOf(
                InfoStep("两个黑键周围", "两个一组的黑键旁边有三个白键，从左到右是 C、D、E。D 正好夹在两个黑键中间。", right(60 to "C", 62 to "D", 64 to "E")),
                FindKeysStep("找一找", listOf(p("D", 62, true), p("E", 64, true), p("C", 60, true), p("E", 64, true), p("D", 62, true), p("C", 60, true))),
            )),
            Lesson("keys-3", "F、G、A、B", "认识全部七个白键", listOf(
                InfoStep("三个黑键周围", "三个一组的黑键旁边有四个白键：F、G、A、B。\n\n七个音名 C D E F G A B 走完一遍，又从 C 开始。", right(65 to "F", 67 to "G", 69 to "A", 71 to "B")),
                FindKeysStep("找一找", listOf(p("F", 65, true), p("B", 71, true), p("G", 67, true), p("A", 69, true), p("F", 65, true), p("A", 69, true))),
                FindKeysStep("混合练习", listOf(p("C", 60, true), p("G", 67, true), p("E", 64, true), p("B", 71, true), p("D", 62, true), p("A", 69, true), p("F", 65, true))),
            )),
        )),
        LessonUnit("右手的五个手指", listOf(
            Lesson("right-1", "手指编号与手型", "右手五指放在 C 到 G 上，依次弹响", listOf(
                InfoStep("手指编号", "拇指是 1，食指 2，中指 3，无名指 4，小指 5。左右手都一样。", picture = Picture.RIGHT_FINGERS),
                InfoStep("放好右手", "拇指放在中央 C，其余四指依次放在 D、E、F、G。每个手指管一个键，弹的时候手不用移动。", right(60 to "1", 62 to "2", 64 to "3", 65 to "4", 67 to "5")),
                PlayStep("上行和下行", "每个手指弹一下，从拇指到小指，再回来。", R, view = PlayView.FALL) {
                    Melody.score("五指练习", "C4@1/4 D4@2 E4@3 F4@4 | G4@5/1 | G4@5/4 F4@4 E4@3 D4@2 | C4@1/1", qpm = 72.0)
                },
            )),
            Lesson("right-2", "第一首曲子", "用三个手指弹《热十字面包》", listOf(
                InfoStep("只用三个音", "这首曲子只有 E、D、C 三个音，用 3、2、1 指。\n\n眼睛尽量看屏幕，手放好后不用一直低头找键。", right(60 to "1", 62 to "2", 64 to "3")),
                PlayStep("热十字面包", "应用会等你弹对才往下走，不用着急。", R, view = PlayView.FALL, score = song("buns")),
                PlayStep("跟着节拍弹", "这次节拍不会停下来等你。先听一小节预备拍，再开始。", R, PracticeMode.TEMPO, passPercent = 70, view = PlayView.FALL, speed = 0.8, score = song("buns")),
            )),
            Lesson("right-3", "玛丽有只小羊羔", "用到小指，弹完一首完整的旋律", listOf(
                PlayStep("慢慢弹对", "第 4 小节要用小指弹 G，手的位置不用移动。", R, view = PlayView.FALL, score = song("mary")),
                PlayStep("跟着节拍弹", "保持均匀，弹错了也不要停。", R, PracticeMode.TEMPO, passPercent = 70, view = PlayView.FALL, speed = 0.8, score = song("mary")),
            )),
        )),
        LessonUnit("认识五线谱", listOf(
            Lesson("staff-1", "高音谱号", "认出中央 C 到 G", listOf(
                InfoStep("五条线和四个间", "音符写在线上或间里，位置越高，声音越高。\n\n高音谱号的弯钩绕着第二条线，这条线上的音是 G。", staff = listOf(67)),
                InfoStep("从中央 C 往上", "中央 C 在五线谱下面，自己带一条短线。往上依次是 D、E、F、G。", right(60 to "C", 62 to "D", 64 to "E", 65 to "F", 67 to "G"), listOf(60, 62, 64, 65, 67)),
                ReadNotesStep("看谱找键", listOf(60, 62, 64, 65, 67), 10, hints = true),
                ReadNotesStep("不看提示", listOf(60, 62, 64, 65, 67), 12),
                PlayStep("老朋友，新样子", "这是你弹过的《热十字面包》。上面是五线谱，下面是下落的色块，对照着看。", R, view = PlayView.BOTH, score = song("buns")),
                PlayStep("只看五线谱", "这次去掉色块，只看五线谱弹同一首曲子。", R, score = song("buns")),
            )),
            Lesson("staff-2", "高音谱表的更多音", "认出中央 C 到高音 C", listOf(
                InfoStep("继续往上", "G 上面依次是 A、B、C。\n\n记忆方法：四个间从下往上是 F、A、C、E。", staff = listOf(65, 69, 72, 76)),
                ReadNotesStep("F 到 C", listOf(65, 67, 69, 71, 72), 10, hints = true),
                ReadNotesStep("整个八度", listOf(60, 62, 64, 65, 67, 69, 71, 72), 16),
                PlayStep("看谱弹：小蜜蜂", "没弹过的曲子，试着直接看五线谱。先找到第一个音 G，用小指。", R, score = song("bee")),
            )),
            Lesson("staff-3", "低音谱号", "认出 C 到中央 C", listOf(
                InfoStep("左手的谱表", "低音谱号的两个点夹着第四条线，这条线上的音是 F。\n\n中央 C 在低音谱表上面，同样带一条短线。", staff = listOf(53, 60)),
                ReadNotesStep("看谱找键", listOf(48, 50, 52, 53, 55), 10, hints = true),
                ReadNotesStep("更多低音", listOf(48, 50, 52, 53, 55, 57, 59), 14),
            )),
        )),
        LessonUnit("节奏", listOf(
            Lesson("rhythm-1", "四分、二分和全音符", "按正确的长短弹奏", listOf(
                InfoStep("音符的长短", "以四分音符为一拍：\n\n• 四分音符，实心带杆：1 拍\n• 二分音符，空心带杆：2 拍\n• 全音符，空心无杆：4 拍", picture = Picture.NOTE_VALUES),
                PlayStep("敲节奏", "这一步只看时机。用任意一个键跟着节拍敲。", R, PracticeMode.TEMPO, anyPitch = true, passPercent = 75) {
                    Melody.score("节奏练习", "C4/4 C4 C4 C4 | C4/2 C4 | C4/4 C4 C4/2 | C4/1 | C4/2 C4/4 C4 | C4/1", qpm = 76.0)
                },
            )),
            Lesson("rhythm-2", "八分音符", "一拍弹两下", listOf(
                InfoStep("一拍分两半", "八分音符是半拍，两个连在一起时用一条横杠相连。\n\n数拍子时念“一 和 二 和”，八分音符落在每个字上。", picture = Picture.EIGHTHS),
                PlayStep("敲节奏", "用任意一个键跟着敲。", R, PracticeMode.TEMPO, anyPitch = true, passPercent = 75) {
                    Melody.score("节奏练习", "C4/4 C4 C4/8 C4 C4/4 | C4/8 C4 C4 C4 C4/2 | C4/4 C4/8 C4 C4/4 C4/8 C4 | C4/1", qpm = 76.0)
                },
                PlayStep("两只老虎", "第 5、6 小节是八分音符，第 7 小节拇指要伸到低音 G。", R, score = song("tigers")),
            )),
            Lesson("rhythm-3", "附点与三拍子", "掌握附点四分音符", listOf(
                InfoStep("附点", "音符右边的小圆点让它延长一半。附点四分音符是一拍半，后面常跟一个八分音符，正好凑满两拍。", picture = Picture.DOTTED),
                PlayStep("敲节奏", "第一个音要撑满一拍半。", R, PracticeMode.TEMPO, anyPitch = true, passPercent = 75) {
                    Melody.score("节奏练习", "C4/4. C4/8 C4/2 | C4/4. C4/8 C4/4 C4 | C4/4 C4 C4/4. C4/8 | C4/1", qpm = 72.0)
                },
                PlayStep("三拍子", "每小节三拍，第一拍稍重。", R, PracticeMode.TEMPO, anyPitch = true, passPercent = 75) {
                    Melody.score("三拍子", "C4/4 C4 C4 | C4/2 C4/4 | C4/4. C4/8 C4/4 | C4/2.", beats = 3, qpm = 84.0)
                },
            )),
        )),
        LessonUnit("左手", listOf(
            Lesson("left-1", "左手的五个手指", "左手五指放在 C 到 G 上", listOf(
                InfoStep("左手的编号", "左右手是镜像的：左手的 1 指在右边，5 指在左边。", picture = Picture.LEFT_FINGERS),
                InfoStep("放好左手", "左手小指放在中央 C 往左数的第一个 C 上，拇指落在 G。", left(48 to "5", 50 to "4", 52 to "3", 53 to "2", 55 to "1")),
                PlayStep("上行和下行", "从小指到拇指，再回来。", R) {
                    Melody.score("左手五指练习", "C3@5/4 D3@4 E3@3 F3@2 | G3@1/1 | G3@1/4 F3@2 E3@3 D3@4 | C3@5/1", qpm = 72.0)
                },
            )),
            Lesson("left-2", "左手弹旋律", "左手独立弹一段旋律", listOf(
                PlayStep("左手的小羊羔", "同一首曲子换到左手。低音谱号上的位置和右手不同，留意看谱。", R) {
                    Melody.score("玛丽有只小羊羔（左手）", "E3@3/4 D3@4 C3@5 D3@4 | E3 E3 E3/2 | D3/4 D3 D3/2 | E3/4 G3@1 G3/2 | E3/4 D3 C3 D3 | E3 E3 E3 E3 | D3 D3 E3 D3 | C3/1", qpm = 84.0)
                },
            )),
            Lesson("left-3", "两手轮流", "看两行谱表，两手交替弹", listOf(
                InfoStep("大谱表", "钢琴曲谱由两行组成，用大括号连在一起。上面一行通常用右手，下面一行用左手。\n\n蓝色表示右手，橙色表示左手。", left(48 to "左") + right(60 to "右"), picture = Picture.GRAND_STAFF),
                PlayStep("一问一答", "右手弹两小节，左手接着弹两小节。") {
                    Melody.score("一问一答", "C4@1/4 D4 E4 F4 | G4/1 | R/1 | R/1 | G4/4 F4 E4 D4 | C4/1 | R/1 | R/1",
                        "R/1 | R/1 | C3@5/4 D3 E3 F3 | G3/1 | R/1 | R/1 | G3/4 F3 E3 D3 | C3/1", qpm = 76.0)
                },
            )),
        )),
        LessonUnit("双手合奏", listOf(
            Lesson("both-1", "左手长音", "右手弹旋律，左手保持长音", listOf(
                PlayStep("先练左手", "应用会替你弹右手。", L, score = { easyOde() }),
                PlayStep("两手一起", "左手的长音要按住，直到下一个音。", score = { easyOde() }),
            )),
            Lesson("both-bee", "小蜜蜂", "左手换音时，右手不停", listOf(
                PlayStep("左手", "只有两个音，用小指和拇指。应用会替你弹右手。", L, score = song("bee")),
                PlayStep("两手一起", "左手每小节弹一次，和右手第一个音同时落下。", score = song("bee")),
                PlayStep("跟着节拍弹", "放慢到 70%，保持不停。", mode = PracticeMode.TEMPO, passPercent = 70, speed = 0.7, score = song("bee")),
            )),
            Lesson("both-2", "小星星", "两手配合完成一首曲子", listOf(
                PlayStep("右手", "第 1 小节从 C 跳到 G，用 4 指，这样后面的 A 才够得到。", R, score = song("twinkle")),
                PlayStep("左手", "应用会替你弹右手。", L, score = song("twinkle")),
                PlayStep("两手一起", "先慢慢弹对。", score = song("twinkle")),
                PlayStep("跟着节拍弹", "左手每次落下都和右手对齐。", mode = PracticeMode.TEMPO, passPercent = 70, speed = 0.7, score = song("twinkle")),
            )),
            Lesson("both-3", "欢乐颂", "左手弹双音，注意附点节奏", listOf(
                PlayStep("右手", "第 4 小节是附点节奏。", R, score = song("ode")),
                PlayStep("两手一起", "左手两个音要同时按下、同时抬起。", score = song("ode")),
            )),
        )),
        LessonUnit("和弦与调", listOf(
            Lesson("chord-1", "三个基本和弦", "弹出 C、F、G 三个和弦", listOf(
                InfoStep("什么是和弦", "三个或更多的音一起响，就是和弦。C 和弦由 C、E、G 组成，每隔一个白键取一个音。", left(48 to "5", 52 to "3", 55 to "1")),
                InfoStep("F 和弦", "手的位置基本不动，换成 C、F、A，就是 F 和弦。", left(48 to "5", 53 to "2", 57 to "1")),
                InfoStep("G 和弦", "小指向左移到 B，加上 D 和 G，就是 G 和弦。", left(47 to "5", 50 to "3", 55 to "1")),
                PlayStep("连起来", "三个音同时按下。", R) {
                    Melody.score("C、F、G 和弦", "C3@5+E3@3+G3@1/2 C3+E3+G3 | C3@5+F3@2+A3@1 C3+F3+A3 | B2@5+D3@3+G3@1 B2+D3+G3 | C3+E3+G3/1", qpm = 66.0)
                },
            )),
            Lesson("chord-2", "用和弦伴奏", "左手和弦，右手旋律", listOf(
                PlayStep("铃儿响叮当：左手", "应用会替你弹右手。", L, score = song("jingle")),
                PlayStep("铃儿响叮当：两手", "右手旋律要比左手和弦更响一些。", score = song("jingle")),
            )),
            Lesson("chord-3", "升号与 G 大调", "认识调号，弹 G 大调音阶", listOf(
                InfoStep("升号与降号", "升号 ♯ 表示弹右边紧挨着的键，降号 ♭ 表示弹左边紧挨着的键，多数时候是黑键。", right(65 to "F", 66 to "F♯", 67 to "G")),
                InfoStep("调号", "写在谱号后面的升降号对整首曲子有效。G 大调有一个升号，所有的 F 都弹成 F♯。"),
                PlayStep("G 大调音阶", "右手弹到第四个音时，拇指从手掌下面穿过去。", R) {
                    Melody.score("G 大调音阶", "G4@1/4 A4@2 B4@3 C5@1 | D5@2 E5@3 F#5@4 G5@5 | G5@5 F#5@4 E5@3 D5@2 | C5@1 B4@3 A4@2 G4@1", fifths = 1, qpm = 72.0)
                },
            )),
        )),
    )

    val all: List<Lesson> = units.flatMap { it.lessons }
    fun find(id: String) = all.firstOrNull { it.id == id }
    fun next(id: String): Lesson? = all.getOrNull(all.indexOfFirst { it.id == id } + 1)

    private fun easyOde() = Melody.score(
        "欢乐颂（开头）", "E4@3/4 E4 F4 G4 | G4 F4 E4 D4 | C4 C4 D4 E4 | D4/4. C4/8 C4/2",
        "C3@5/1 | G3@1/1 | C3/1 | G3/2 C3", "贝多芬", qpm = 76.0,
    )
}
