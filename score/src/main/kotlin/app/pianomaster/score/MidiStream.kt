package app.pianomaster.score

/** 解析 MIDI 键盘发来的实时数据，支持省略状态字节、力度为 0 的松键、插在中间的实时消息。 */
class MidiStream(private val sink: Sink) {
    interface Sink {
        fun noteOn(midi: Int, velocity: Int)
        fun noteOff(midi: Int)
        fun sustain(down: Boolean)
    }

    private var status = 0
    private var d1 = -1
    private var sysex = false

    fun feed(data: ByteArray, offset: Int, count: Int) {
        for (i in offset until offset + count) {
            val b = data[i].toInt() and 0xFF
            when {
                b >= 0xF8 -> Unit
                b == 0xF0 -> { sysex = true; status = 0; d1 = -1 }
                b >= 0xF1 -> { sysex = false; status = 0; d1 = -1 }
                b >= 0x80 -> { sysex = false; status = b; d1 = -1 }
                sysex || status == 0 -> Unit
                else -> data(b)
            }
        }
    }

    private fun data(b: Int) {
        val cmd = status and 0xF0
        if (cmd == 0xC0 || cmd == 0xD0) return
        if (d1 < 0) { d1 = b; return }
        val first = d1
        d1 = -1
        when (cmd) {
            0x90 -> if (b > 0) sink.noteOn(first, b) else sink.noteOff(first)
            0x80 -> sink.noteOff(first)
            0xB0 -> if (first == 64) sink.sustain(b >= 64)
        }
    }
}
