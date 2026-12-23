package app.pianomaster.score.content

import app.pianomaster.score.Melody
import app.pianomaster.score.Score
import app.pianomaster.score.guessTpc
import app.pianomaster.score.spell

enum class Shelf(val label: String) { SONG("曲目"), TECHNIQUE("基本功") }

class BuiltinPiece(
    val id: String, val title: String, val composer: String, val difficulty: Int, val shelf: Shelf, val build: () -> Score,
)

/** 内置曲目，全部是民歌或作者已去世超过 70 年的作品，编配为本应用自写。 */
object Songs {
    val all: List<BuiltinPiece> = listOf(
        song("buns", "热十字面包", "英国童谣", 1, "E4@3/2 D4@2 | C4@1/1 | E4/2 D4 | C4/1 | C4/4 C4 C4 C4 | D4 D4 D4 D4 | E4/2 D4 | C4/1", qpm = 90.0),
        song("mary", "玛丽有只小羊羔", "美国童谣", 1,
            "E4@3/4 D4 C4 D4 | E4 E4 E4/2 | D4/4 D4 D4/2 | E4/4 G4@5 G4/2 | E4/4 D4 C4 D4 | E4 E4 E4 E4 | D4 D4 E4 D4 | C4/1", qpm = 96.0),
        song("tigers", "两只老虎", "法国童谣", 2,
            "C4@1/4 D4 E4 C4 | C4 D4 E4 C4 | E4@2/4 F4 G4/2 | E4/4 F4 G4/2 | G4@3/8 A4 G4 F4 E4/4 C4 | G4/8 A4 G4 F4 E4/4 C4 | C4@2/4 G3@1 C4/2 | C4/4 G3 C4/2",
            "C3/1 | C3 | C3/2 G3 | C3 G3 | C3/1 | C3 | C3/4 G2 C3/2 | C3/4 G2 C3/2", qpm = 100.0),
        song("london", "伦敦桥", "英国童谣", 2,
            "G4@4/4. A4/8 G4/4 F4 | E4 F4 G4/2 | D4/4 E4 F4/2 | E4/4 F4 G4/2 | G4/4. A4/8 G4/4 F4 | E4 F4 G4/2 | D4 G4 | E4/4 C4/2.",
            "C3+G3/1 | C3+G3 | B2+G3 | C3+G3 | C3+G3 | C3+G3 | B2+G3 | C3+G3", qpm = 104.0),
        song("bee", "小蜜蜂", "德国童谣", 1,
            "G4@5/4 E4@3 E4/2 | F4@4/4 D4@2 D4/2 | C4@1/4 D4 E4 F4 | G4 G4 G4/2 | G4/4 E4 E4/2 | F4/4 D4 D4/2 | C4/4 E4 G4 G4 | E4/1 | " +
                "D4/4 D4 D4 D4 | D4 E4 F4/2 | E4/4 E4 E4 E4 | E4 F4 G4/2 | G4/4 E4 E4/2 | F4/4 D4 D4/2 | C4/4 E4 G4 G4 | C4/1",
            "C3@5/1 | G3@1 | C3 | C3 | C3 | G3 | C3 | C3 | G3 | G3 | C3 | C3 | C3 | G3 | C3 | C3", qpm = 100.0),
        song("moonlight", "在月光下", "法国民歌", 2,
            "C4@1/4 C4 C4 D4 | E4/2 D4 | C4/4 E4 D4 D4 | C4/1 | C4/4 C4 C4 D4 | E4/2 D4 | C4/4 E4 D4 D4 | C4/1 | " +
                "D4@4/4 D4 D4 D4 | A3@1/2 A3 | D4/4 C4 B3 A3 | G3/1 | C4@1/4 C4 C4 D4 | E4/2 D4 | C4/4 E4 D4 D4 | C4/1", qpm = 100.0),
        song("row", "划船歌", "美国童谣", 2,
            "C4@1/4. C4 | C4/4 D4/8 E4/4. | E4/4 D4/8 E4/4 F4/8 | G4/2. | C5@5/8 C5 C5 G4 G4 G4 | E4 E4 E4 C4 C4 C4 | G4/4 F4/8 E4/4 D4/8 | C4/2.",
            "C3/2. | C3 | C3 | C3 | C3+G3 | C3+G3 | B2+G3 | C3+G3", beats = 6, beatType = 8, qpm = 90.0),
        song("saints", "圣者的行进", "美国民歌", 2,
            "R/4 C4@1 E4@3 F4@4 | G4@5/1 | R/4 C4 E4 F4 | G4/1 | R/4 C4 E4 F4 | G4/2 E4 | C4 E4 | D4/1 | " +
                "R/4 E4 E4 D4 | C4/2. C4/4 | E4/2 G4 | G4/4 F4/2. | R/2 E4/4 F4 | G4/2 E4 | C4 D4 | C4/1",
            "R/1 | C3@5+G3@1 | R | C3+G3 | R | C3+G3 | C3+G3 | B2+G3 | R | C3+G3 | C3+G3 | A2+F3 | R | C3+G3 | B2+G3 | C3+G3", qpm = 120.0),
        song("twinkle", "小星星", "法国民歌", 2,
            "C4@1/4 C4 G4@4 G4 | A4@5 A4 G4/2 | F4@4/4 F4 E4 E4 | D4 D4 C4/2 | G4@5/4 G4 F4 F4 | E4 E4 D4/2 | G4/4 G4 F4 F4 | E4 E4 D4/2 | C4/4 C4 G4@4 G4 | A4 A4 G4/2 | F4/4 F4 E4 E4 | D4 D4 C4/2",
            "C3@5/1 | F3@2/2 C3 | F3 C3 | G3@1 C3 | C3 F3 | C3 G3 | C3 F3 | C3 G3 | C3/1 | F3/2 C3 | F3 C3 | G3 C3", qpm = 96.0),
        song("ode", "欢乐颂", "贝多芬", 3,
            "E4@3/4 E4 F4 G4 | G4 F4 E4 D4 | C4 C4 D4 E4 | E4/4. D4/8 D4/2 | E4/4 E4 F4 G4 | G4 F4 E4 D4 | C4 C4 D4 E4 | D4/4. C4/8 C4/2 | " +
                "D4/4 D4 E4 C4 | D4 E4/8 F4 E4/4 C4 | D4 E4/8 F4 E4/4 D4 | C4 D4 G3/2 | E4/4 E4 F4 G4 | G4 F4 E4 D4 | C4 C4 D4 E4 | D4/4. C4/8 C4/2",
            "C3+G3/1 | B2+G3 | C3+G3 | B2+G3 | C3+G3 | B2+G3 | C3+G3 | B2+G3/2 C3+G3 | B2+G3/1 | C3+G3 | B2+G3 | A2+F3/2 B2+D3 | C3+G3/1 | B2+G3 | C3+G3 | B2+G3/2 C3+G3", qpm = 108.0),
        song("jingle", "铃儿响叮当", "皮尔彭特", 3,
            "E4@3/4 E4 E4/2 | E4/4 E4 E4/2 | E4/4 G4 C4/4. D4/8 | E4/1 | F4/4 F4 F4/4. F4/8 | F4/4 E4 E4 E4/8 E4 | E4/4 D4 D4 E4 | D4/2 G4 | " +
                "E4/4 E4 E4/2 | E4/4 E4 E4/2 | E4/4 G4 C4/4. D4/8 | E4/1 | F4/4 F4 F4/4. F4/8 | F4/4 E4 E4 E4/8 E4 | G4/4 G4 F4 D4 | C4/1",
            "C3+E3+G3/1 | C3+E3+G3 | C3+E3+G3 | C3+E3+G3 | C3+F3+A3 | C3+E3+G3 | A2+D3+F#3 | B2+D3+G3 | C3+E3+G3 | C3+E3+G3 | C3+E3+G3 | C3+E3+G3 | C3+F3+A3 | C3+E3+G3 | B2+F3+G3 | C3+E3+G3", qpm = 132.0),
        song("silent", "平安夜", "格鲁伯", 3,
            "G4@3/4. A4/8 G4/4 | E4/2. | G4/4. A4/8 G4/4 | E4/2. | D5@5/2 D5/4 | B4/2. | C5/2 C5/4 | G4/2. | A4@2/2 A4/4 | C5/4. B4/8 A4/4 | G4/4. A4/8 G4/4 | E4/2. | " +
                "A4/2 A4/4 | C5/4. B4/8 A4/4 | G4/4. A4/8 G4/4 | E4/2. | D5@4/2 D5/4 | F5/4. D5/8 B4/4 | C5/2. | E5 | C5@5/4 G4 E4 | G4/4. F4/8 D4/4 | C4/2. | C4",
            "C3+G3/2. | C3+G3 | C3+G3 | C3+G3 | B2+G3 | B2+G3 | C3+G3 | C3+G3 | A2+F3 | A2+F3 | C3+G3 | C3+G3 | A2+F3 | A2+F3 | C3+G3 | C3+G3 | B2+G3 | B2+G3 | C3+G3 | C3+G3 | C3+G3 | B2+G3 | C3+G3 | C3+G3",
            beats = 3, qpm = 84.0),
        song("auld", "友谊地久天长", "苏格兰民歌", 3,
            "C4@1/4 | F4@2/4. F4/8 F4/4 A4 | G4/4. F4/8 G4/4 A4 | F4/4. F4/8 A4/4 C5 | D5/2. D5/4 | C5/4. A4/8 A4/4 F4 | G4/4. F4/8 G4/4 A4 | F4/4. D4/8 D4/4 C4 | F4/2. D5/4 | " +
                "C5/4. A4/8 A4/4 F4 | G4/4. F4/8 G4/4 D5 | C5/4. A4/8 A4/4 C5 | D5/2. D5/4 | C5/4. A4/8 A4/4 F4 | G4/4. F4/8 G4/4 A4 | F4/4. D4/8 D4/4 C4 | F4/1",
            "R/4 | F2+C3/1 | C3+G3 | F2+C3 | Bb2+F3 | F2+C3 | C3+G3 | Bb2+F3/2 C3+G3 | F2+C3/1 | F2+C3 | C3+G3 | F2+C3 | Bb2+F3 | F2+C3 | C3+G3 | Bb2+F3/2 C3+G3 | F2+C3/1",
            fifths = -1, pickup = 1, qpm = 92.0),
        song("birthday", "生日快乐", "希尔姐妹", 3,
            "G4@1/8. G4/16 | A4/4 G4 C5 | B4/2 G4/8. G4/16 | A4/4 G4 D5 | C5/2 G4/8. G4/16 | G5/4 E5 C5 | B4 A4 F5/8. F5/16 | E5/4 C5 D5 | C5/2.",
            "R/4 | C3+E3+G3/2. | B2+F3+G3 | B2+F3+G3 | C3+E3+G3 | C3+E3+G3 | C3+F3+A3 | C3+E3+G3/2 B2+F3+G3/4 | C3+E3+G3/2.", beats = 3, pickup = 1, qpm = 100.0),
        song("farewell", "送别", "奥德威", 3,
            "G4@4/4 E4/8 G4 C5/2 | A4/4 C5 G4/2 | G4/4 C4/8 D4 E4/4 D4/8 C4 | D4/1 | G4/4 E4/8 G4 C5/4. B4/8 | A4/4 C5 G4/2 | G4/4 D4/8 E4 F4/4. B3/8 | C4/1 | " +
                "A4/4 C5 C5/2 | B4/4 A4/8 B4 C5/2 | A4/8 B4 C5 A4 A4 G4 E4 C4 | D4/1 | G4/4 E4/8 G4 C5/4. B4/8 | A4/4 C5 G4/2 | G4/4 D4/8 E4 F4/4. B3/8 | C4/1",
            "C3/2 G3 | F3 C3 | C3 E3 | G3/1 | C3/2 G3 | F3 C3 | G3 B2 | C3/1 | F3 | G3/2 C3 | F3 C3 | G3/1 | C3/2 G3 | F3 C3 | G3 B2 | C3/1", qpm = 84.0),
        song("jasmine", "茉莉花", "江苏民歌", 4,
            "E4@3/4 E4/8 G4 A4 C5 C5 A4 | G4/4 G4/8 A4 G4/2 | E4/4 E4/8 G4 A4 C5 C5 A4 | G4/4 G4/8 A4 G4/2 | G4/4 G4 G4 E4/8 G4 | A4/4 A4 G4/2 | E4/4 D4/8 E4 G4/4 E4/8 D4 | C4/4 C4/8 D4 C4/2 | " +
                "E4/8 D4 C4 E4 D4/4. E4/8 | G4/4 A4/8 C5 G4/2 | D4/4 E4/8 G4 D4 E4 C4 A3 | G3/2 A3/4 C4 | D4/4. E4/8 C4 D4 C4 A3 | G3/1",
            "C3+G3/2 A2+E3 | C3+G3/1 | C3+G3/2 A2+E3 | C3+G3/1 | C3+G3 | F2+C3/2 C3+G3 | C3+G3 G2+D3 | C3+G3/1 | C3+G3/2 G2+D3 | C3+G3/1 | G2+D3/2 A2+E3 | C3/1 | G2+D3/2 A2+E3 | G2+D3/1", qpm = 76.0),
        song("canon", "卡农（简化）", "帕赫贝尔", 4,
            "E5@5/2 D5 | C5 B4 | A4@3 G4 | A4 B4 | C5@1/4 E5 G5 F5 | E5 C5 E5 D5 | C5 A4 C5 G5 | F5 A5 G5 F5 | E5+C5/1",
            "C3/8 E3 G3 E3 G2 B2 D3 B2 | A2 C3 E3 C3 E2 G2 B2 G2 | F2 A2 C3 A2 C3 E3 G3 E3 | F2 A2 C3 A2 G2 B2 D3 B2 | " +
                "C3 E3 G3 E3 G2 B2 D3 B2 | A2 C3 E3 C3 E2 G2 B2 G2 | F2 A2 C3 A2 C3 E3 G3 E3 | F2 A2 C3 A2 G2 B2 D3 B2 | C3+G3/1", qpm = 72.0),
        song("minuet", "G 大调小步舞曲（选段）", "佩措尔德", 5,
            "D5@5/4 G4@1/8 A4 B4 C5 | D5/4 G4 G4 | E5/4 C5/8 D5 E5 F#5 | G5/4 G4 G4 | C5/4 D5/8 C5 B4 A4 | B4/4 C5/8 B4 A4 G4 | F#4/4 G4/8 A4 B4 G4 | A4/2. | " +
                "D5/4 G4/8 A4 B4 C5 | D5/4 G4 G4 | E5/4 C5/8 D5 E5 F#5 | G5/4 G4 G4 | C5/4 D5/8 C5 B4 A4 | B4/4 C5/8 B4 A4 G4 | A4/4 B4/8 A4 G4 F#4 | G4/2.",
            "G3+B3+D4/2 A3/4 | B3/2. | C4 | B3 | A3 | G3 | D4/4 B3 G3 | D4 D3/8 C4 B3 A3 | B3/2 A3/4 | G3 B3 G3 | C4/2. | B3/4 C4/8 B3 A3 G3 | A3/2 F#3/4 | G3/2 B3/4 | C4 D4 D3 | G3/2 G2/4",
            beats = 3, fifths = 1, qpm = 112.0),
        song("elise", "致爱丽丝（主题）", "贝多芬", 5,
            "E5@5/16 D#5@4 | E5 D#5 E5 B4 D5 C5 | A4/8 R/16 C4 E4 A4 | B4/8 R/16 E4 G#4 B4 | C5/8 R/16 E4 E5 D#5 | E5 D#5 E5 B4 D5 C5 | A4/8 R/16 C4 E4 A4 | B4/8 R/16 D4 C5 B4 | A4/4.",
            "R/8 | R/4. | A2@5/16 E3@2 A3@1 R R/8 | E2/16 E3 G#3 R R/8 | A2/16 E3 A3 R R/8 | R/4. | A2/16 E3 A3 R R/8 | E2/16 E3 G#3 R R/8 | A2/16 E3 A3 R R/8",
            beats = 3, beatType = 8, pickup = 1, qpm = 66.0),
        BuiltinPiece("prelude", "C 大调前奏曲（选段）", "巴赫", 6, Shelf.SONG, ::prelude),
        BuiltinPiece("five", "五指热身", "", 1, Shelf.TECHNIQUE) {
            Melody.score("五指热身", "C4@1/4 D4@2 E4@3 F4@4 | G4@5 F4 E4 D4 | C4 E4 D4 F4 | E4 G4 F4 D4 | C4 E4 G4 E4 | C4/1",
                "C3@5/4 D3@4 E3@3 F3@2 | G3@1 F3 E3 D3 | C3 E3 D3 F3 | E3 G3 F3 D3 | C3 E3 G3 E3 | C3/1", qpm = 72.0)
        },
        BuiltinPiece("czerny599-36", "车尔尼 599 第 36 条", "车尔尼", 4, Shelf.TECHNIQUE) {
            Melody.score("车尔尼 599 第 36 条",
                "F#5@2/8 G5 A5 G5 F5@2/4 E5 | D#5@2/8 E5 F5 E5 D5@2/4 C5 | C#5@2/4 D5@3 C#5@2 D5@3 | D#5@2 E5@3 E5@1/2 | A5@4/8 G5 F#5 G5@1 C6@5/4 G5@2 | F5@4/8 E5 D#5 E5@1 G5@4/4 E5@2 | D5@1 B5@5 A5 F#5 | A5 G5 G5/2",
                "C3@5/8 G3 E3 G3 C3 G3 E3 G3 | C3 G3 E3 G3 C3 G3 E3 G3 | B2 G3 F3 G3 B2 G3 F3 G3 | C3 G3 E3 G3 C3 G3 E3 G3 | C3 G3 E3 G3 C3 G3 E3 G3 | C3 G3 E3 G3 C3 G3 E3 G3 | D3@5 B3@1 G3@3 B3 D3 C4 A3@2 C4 | G3@4 D4 B3 D4 G3/2",
                "车尔尼", qpm = 96.0).also { it.measures.last().endRepeat = 2 }
        },
        BuiltinPiece("hanon1", "哈农练习 第 1 条", "哈农", 4, Shelf.TECHNIQUE, ::hanon),
        scale("C", 60, 0), scale("G", 55, 1), scale("D", 62, 2), scale("A", 57, 3), scale("E", 64, 4), scale("F", 65, -1),
    )

    fun find(id: String): BuiltinPiece? = all.firstOrNull { it.id == id }

    private fun song(
        id: String, title: String, composer: String, difficulty: Int, right: String, left: String? = null,
        beats: Int = 4, beatType: Int = 4, fifths: Int = 0, qpm: Double, pickup: Int = 0,
    ) = BuiltinPiece(id, title, composer, difficulty, Shelf.SONG) {
        Melody.score(title, right, left, composer, beats, beatType, fifths, qpm, pickup)
    }

    /** 每小节五个音，前两个归左手，后三个反复分解。 */
    private fun prelude(): Score {
        val bars = listOf(
            "C4 E4 G4 C5 E5", "C4 D4 A4 D5 F5", "B3 D4 G4 D5 F5", "C4 E4 G4 C5 E5", "C4 E4 A4 E5 A5", "C4 D4 F#4 A4 D5",
            "B3 D4 G4 D5 G5", "B3 C4 E4 G4 C5", "A3 C4 E4 G4 C5", "D3 A3 D4 F#4 C5", "G3 B3 D4 G4 B4", "G3 Bb3 E4 G4 C#5",
            "F3 A3 D4 A4 D5", "F3 Ab3 D4 F4 B4", "E3 G3 C4 G4 C5", "E3 F3 A3 C4 F4", "D3 F3 A3 C4 F4", "G2 D3 G3 B3 F4", "C3 E3 G3 C4 E4",
        ).map { it.split(' ') }
        val right = bars.joinToString(" | ") { (_, _, c, d, e) -> "R/8 $c/16 $d $e $c $d $e R/8 $c/16 $d $e $c $d $e" } + " | E4+G4+C5/1"
        val left = bars.joinToString(" | ") { (a, b) -> "$a/16 $b/8.~ $b/4 $a/16 $b/8.~ $b/4" } + " | C3+G3/1"
        return Melody.score("C 大调前奏曲（选段）", right, left, "巴赫", qpm = 66.0)
    }

    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private fun degree(root: Int, d: Int) = root + 12 * Math.floorDiv(d, 7) + MAJOR[Math.floorMod(d, 7)]
    private fun name(midi: Int, fifths: Int) = spell(midi, guessTpc(midi, fifths)).let {
        it.step + (if (it.alter > 0) "#".repeat(it.alter) else "b".repeat(-it.alter)) + it.octave
    }

    private fun scale(key: String, root: Int, fifths: Int) = BuiltinPiece("scale-$key", "$key 大调音阶（两个八度）", "", 3, Shelf.TECHNIQUE) {
        val rh = if (key == "F") "123412312341234" else "123123412312345"
        val lh = "543213214321321"
        fun line(base: Int, fingers: String): String {
            val up = (0..14).map { name(degree(base, it), fifths) + "@" + fingers[it] }
            val all = up + up.dropLast(1).reversed()
            return all.dropLast(1).chunked(8).mapIndexed { i, bar ->
                bar.mapIndexed { j, n -> if (i == 0 && j == 0 || j == 0) "$n/8" else n }.joinToString(" ")
            }.joinToString(" | ") + " " + all.last() + "/2"
        }
        Melody.score("$key 大调音阶", line(root, rh), line(root - 12, lh), fifths = fifths, qpm = 72.0)
    }

    private fun hanon(): Score {
        val up = intArrayOf(0, 2, 3, 4, 5, 4, 3, 2)
        fun line(base: Int, upF: String, downF: String): String {
            val bars = (0..7).map { s -> up.mapIndexed { i, d -> name(degree(base, s + d), 0) + "@" + upF[i] } } +
                (11 downTo 4).map { s -> up.mapIndexed { i, d -> name(degree(base, s - d), 0) + "@" + downF[i] } }
            return bars.joinToString(" | ") { b -> b.mapIndexed { i, n -> if (i == 0) "$n/16" else n }.joinToString(" ") } + " | " + name(base, 0) + "/2"
        }
        return Melody.score("哈农练习 第 1 条", line(60, "12345432", "54321234"), line(48, "54321234", "12345432"), composer = "哈农", beats = 2, qpm = 60.0)
    }
}

/** 按学到的程度推荐还没学会的曲目，由易到难。 */
fun Songs.recommended(lessonsDone: Set<String>, finished: Set<String>, level: app.pianomaster.score.Level): List<BuiltinPiece> {
    val max = when {
        "chord-2" in lessonsDone -> 5
        "both-2" in lessonsDone || level == app.pianomaster.score.Level.READER -> 3
        "both-1" in lessonsDone -> 2
        "right-2" in lessonsDone || level == app.pianomaster.score.Level.SOME -> 1
        else -> 0
    }
    return all.filter { it.shelf == Shelf.SONG && it.difficulty <= max && it.id !in finished }
}
