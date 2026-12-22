package app.pianomaster.score

/** 由按下的键推断和弦名，自由弹奏时显示。 */
object ChordNames {
    private val SHAPES = listOf(
        setOf(0, 4, 7) to "", setOf(0, 3, 7) to "m", setOf(0, 3, 6) to "dim", setOf(0, 4, 8) to "aug",
        setOf(0, 2, 7) to "sus2", setOf(0, 5, 7) to "sus4",
        setOf(0, 4, 7, 10) to "7", setOf(0, 4, 7, 11) to "maj7", setOf(0, 3, 7, 10) to "m7", setOf(0, 3, 7, 11) to "m(maj7)",
        setOf(0, 3, 6, 10) to "m7♭5", setOf(0, 3, 6, 9) to "dim7", setOf(0, 4, 7, 9) to "6", setOf(0, 3, 7, 9) to "m6",
        setOf(0, 2, 4, 7) to "add9", setOf(0, 2, 4, 7, 10) to "9", setOf(0, 2, 4, 7, 11) to "maj9", setOf(0, 2, 3, 7, 10) to "m9",
        setOf(0, 4, 10) to "7", setOf(0, 4, 11) to "maj7", setOf(0, 3, 10) to "m7",
    )
    private val NAMES = arrayOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")

    fun pitchName(midi: Int) = NAMES[midi % 12]

    fun of(keys: Collection<Int>): String? {
        if (keys.size < 3) return null
        val bass = keys.min() % 12
        val classes = keys.map { it % 12 }.toSet()
        // 优先把最低音当根音，其次再考虑转位
        for (root in listOf(bass) + (classes - bass).sorted()) {
            val shape = classes.map { Math.floorMod(it - root, 12) }.toSet()
            val suffix = SHAPES.firstOrNull { it.first == shape }?.second ?: continue
            return NAMES[root] + suffix + if (root != bass) "/" + NAMES[bass] else ""
        }
        return null
    }
}
