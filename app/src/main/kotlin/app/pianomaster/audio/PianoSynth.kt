package app.pianomaster.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * 采样钢琴。所有混音在一条音频线程里完成，循环内不分配内存；
 * 其他线程通过无锁队列发指令，因此可以在 MIDI 回调里直接调用。
 */
class PianoSynth(private val context: Context) {

    private class Sample(val root: Int, val pcm: ShortArray)

    private class Voice {
        var sample: Sample? = null
        var midi = 0
        var channel = 0
        var pos = 0.0
        var step = 1.0
        var gain = 0f
        var level = 1f
        var releasing = false
        var sustained = false
        var lowpass = 1f
        var memory = 0f
        var left = 0.7f
        var right = 0.7f
        var age = 0L
    }

    @Volatile private var samples: Array<Sample?> = arrayOfNulls(128)
    @Volatile var ready = false
        private set
    @Volatile var volume = 0.8f
    @Volatile var clickVolume = 0.6f
    @Volatile private var running = false

    private val commands = ConcurrentLinkedQueue<Int>()
    private val voices = Array(MAX_VOICES) { Voice() }
    private val sustain = BooleanArray(CHANNELS)
    private var clock = 0L
    private var clickPos = -1
    private var clickHigh = false
    private var thread: Thread? = null

    // 指令打包成一个整数：类型 4 位 | 声道 4 位 | 音高 8 位 | 力度 8 位
    private fun send(type: Int, channel: Int, a: Int, b: Int) {
        if (running) commands.add((type shl 24) or (channel shl 16) or (a shl 8) or b)
    }

    fun noteOn(midi: Int, velocity: Int, channel: Int = USER) = send(1, channel, midi.coerceIn(0, 127), velocity.coerceIn(1, 127))
    fun noteOff(midi: Int, channel: Int = USER) = send(2, channel, midi.coerceIn(0, 127), 0)
    fun pedal(down: Boolean, channel: Int = USER) = send(3, channel, if (down) 1 else 0, 0)
    fun click(downbeat: Boolean) = send(4, 0, if (downbeat) 1 else 0, 0)
    fun allOff() = send(5, 0, 0, 0)

    @Synchronized
    fun start() {
        if (running) return
        running = true
        commands.clear()
        thread = Thread({ render() }, "piano-audio").also { it.start() }
        if (!ready) Executors.newSingleThreadExecutor().apply { execute(::loadSamples); shutdown() }
    }

    @Synchronized
    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    // ---- 混音 ----

    private fun render() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val burst = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()?.coerceIn(48, 1024) ?: 192
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(min, burst * 4 * FRAME_BYTES))
            .build()
        // 先用两个周期的缓冲，出现断音再逐级加大
        track.setBufferSizeInFrames(burst * 2)
        Log.i(TAG, "周期 $burst 帧，缓冲 ${track.bufferSizeInFrames} 帧，模式 ${track.performanceMode}")
        track.play()
        val out = FloatArray(burst * 2)
        var underruns = 0
        while (running) {
            drain()
            mix(out, burst)
            if (track.write(out, 0, out.size, AudioTrack.WRITE_BLOCKING) < 0) break
            val u = track.underrunCount
            if (u > underruns) {
                underruns = u
                track.setBufferSizeInFrames((track.bufferSizeInFrames + burst).coerceAtMost(track.bufferCapacityInFrames))
                Log.i(TAG, "断音 $u 次，缓冲加大到 ${track.bufferSizeInFrames} 帧")
            }
        }
        track.pause()
        track.flush()
        track.release()
    }

    private fun drain() {
        while (true) {
            val c = commands.poll() ?: return
            val channel = (c shr 16) and 0xF
            val a = (c shr 8) and 0xFF
            val b = c and 0xFF
            when (c shr 24) {
                1 -> begin(channel, a, b)
                2 -> for (v in voices) if (v.sample != null && v.midi == a && v.channel == channel && !v.releasing) {
                    if (sustain[channel]) v.sustained = true else v.releasing = true
                }
                3 -> {
                    sustain[channel] = a == 1
                    if (a == 0) for (v in voices) if (v.sustained && v.channel == channel) { v.sustained = false; v.releasing = true }
                }
                4 -> { clickPos = 0; clickHigh = a == 1 }
                5 -> { sustain.fill(false); for (v in voices) v.releasing = true }
            }
        }
    }

    private fun begin(channel: Int, midi: Int, velocity: Int) {
        val s = samples[midi] ?: return
        var slot = voices[0]
        var worst = Float.MAX_VALUE
        for (v in voices) {
            // 同一个键再次按下，前一次的余音快速收掉
            if (v.sample != null && v.midi == midi && v.channel == channel) { v.releasing = true; v.sustained = false }
            val score = if (v.sample == null) -1f else v.level * v.gain * (if (v.releasing) 0.2f else 1f) + 1f / (1 + clock - v.age)
            if (score < worst) { worst = score; slot = v }
        }
        val vel = velocity / 127f
        slot.apply {
            sample = s; this.midi = midi; this.channel = channel
            pos = 0.0; step = 2.0.pow((midi - s.root) / 12.0) * SAMPLE_RATE / RATE
            gain = vel.pow(1.6f) * 0.55f
            level = 1f; releasing = false; sustained = false
            lowpass = (0.18f + 0.82f * vel.pow(1.3f)).coerceAtMost(1f)
            memory = 0f; age = clock
            val pan = ((midi - 64) / 44f).coerceIn(-1f, 1f) * 0.35f
            left = 0.707f * (1 - pan); right = 0.707f * (1 + pan)
        }
    }

    private fun mix(out: FloatArray, frames: Int) {
        out.fill(0f)
        clock += frames
        for (v in voices) {
            val s = v.sample ?: continue
            val pcm = s.pcm
            // 高音区没有制音器，松键后自然衰减
            val release = if (v.midi >= 89) RELEASE_FREE else RELEASE
            var level = v.level
            var mem = v.memory
            var pos = v.pos
            val gl = v.gain * v.left / 32768f
            val gr = v.gain * v.right / 32768f
            var i = 0
            while (i < frames) {
                val p = pos.toInt()
                if (p + 1 >= pcm.size) { level = 0f; break }
                val f = (pos - p).toFloat()
                val x = pcm[p] + (pcm[p + 1] - pcm[p]) * f
                mem += (x - mem) * v.lowpass
                if (v.releasing) level *= release
                val y = mem * level
                out[i * 2] += y * gl
                out[i * 2 + 1] += y * gr
                pos += v.step
                i++
            }
            v.pos = pos; v.memory = mem; v.level = level
            if (level < 0.0006f) v.sample = null
        }
        val vol = volume * 1.5f
        for (i in out.indices) {
            val x = out[i] * vol
            out[i] = x / (1f + abs(x) * 0.35f)      // 柔和限幅，和弦密集时不爆音
        }
        if (clickPos >= 0) {
            val freq = if (clickHigh) 1760.0 else 1175.0
            for (i in 0 until frames) {
                val t = clickPos++ / RATE.toDouble()
                val y = (sin(2 * PI * freq * t) * exp(-t * 70) * clickVolume * 0.55).toFloat()
                out[i * 2] += y; out[i * 2 + 1] += y
                if (t > 0.08) { clickPos = -1; break }
            }
        }
        for (i in out.indices) out[i] = out[i].coerceIn(-1f, 1f)
    }

    // ---- 采样加载 ----

    /** 从中音区开始逐个解码，每好一个就立即可用，不必等全部加载完。 */
    private fun loadSamples() {
        val t0 = System.currentTimeMillis()
        val names = context.assets.list("piano").orEmpty().filter { it.endsWith(".wav") }
            .map { it to midiOf(it.removeSuffix(".wav")) }.sortedBy { abs(it.second - 62) }
        val loaded = ArrayList<Sample>()
        val pool = Executors.newFixedThreadPool(4)
        names.map { (name, root) ->
            pool.submit {
                val sample = runCatching { Sample(root, decode("piano/$name")) }.onFailure { Log.e(TAG, "采样 $name 解码失败", it) }.getOrNull()
                if (sample != null && sample.pcm.isNotEmpty()) synchronized(loaded) {
                    loaded.add(sample)
                    samples = Array(128) { m -> loaded.minBy { abs(it.root - m) } }
                    if (loaded.size == 1) Log.i(TAG, "首个采样 ${System.currentTimeMillis() - t0} ms")
                }
            }
        }.forEach { it.get() }
        pool.shutdown()
        ready = loaded.isNotEmpty()
        Log.i(TAG, "${loaded.size} 个采样，用时 ${System.currentTimeMillis() - t0} ms")
    }

    private fun midiOf(name: String): Int {
        val semis = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)
        return (name.last().digitToInt() + 1) * 12 + semis.getValue(name[0]) + if ('s' in name) 1 else 0
    }

    /** 解开单声道 IMA ADPCM 的 WAV。自己解码，避免系统解码器逐包通信拖慢启动，也没有编码延迟。 */
    private fun decode(path: String): ShortArray {
        val b = context.assets.open(path).use { it.readBytes() }
        fun u16(i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
        fun u32(i: Int) = u16(i) or (u16(i + 2) shl 16)
        var block = 1024
        var at = 12
        while (at + 8 <= b.size) {
            val id = String(b, at, 4, Charsets.US_ASCII)
            val size = u32(at + 4)
            at += 8
            if (id == "fmt ") {
                require(u16(at) == 0x11 && u16(at + 2) == 1 && u32(at + 4) == SAMPLE_RATE) { "采样格式不对：$path" }
                block = u16(at + 12)
            }
            if (id == "data") {
                val end = minOf(at + size, b.size)
                val out = ShortArray(((end - at + block - 1) / block) * ((block - 4) * 2 + 1))
                var n = 0
                var p = at
                while (p + 4 <= end) {
                    var value = u16(p).toShort().toInt()
                    var index = b[p + 2].toInt().coerceIn(0, 88)
                    out[n++] = value.toShort()
                    val stop = minOf(p + block, end)
                    for (k in 0 until (stop - p - 4) * 2) {
                        val code = (b[p + 4 + (k shr 1)].toInt() shr ((k and 1) shl 2)) and 0xF
                        val step = STEPS[index]
                        var diff = step shr 3
                        if (code and 1 != 0) diff += step shr 2
                        if (code and 2 != 0) diff += step shr 1
                        if (code and 4 != 0) diff += step
                        value = (if (code and 8 != 0) value - diff else value + diff).coerceIn(-32768, 32767)
                        index = (index + INDEX[code and 7]).coerceIn(0, 88)
                        out[n++] = value.toShort()
                    }
                    p += block
                }
                return if (n == out.size) out else out.copyOf(n)
            }
            at += size + (size and 1)
        }
        error("采样没有数据：$path")
    }

    companion object {
        const val USER = 0
        const val AUTO = 1
        private const val CHANNELS = 16
        private const val TAG = "PianoSynth"
        private const val RATE = 48000
        private const val SAMPLE_RATE = 44100
        private val INDEX = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)
        private val STEPS = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
            157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552,
            1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487,
            12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
        )
        private const val FRAME_BYTES = 8
        private const val MAX_VOICES = 56
        private val RELEASE = exp(-1.0 / (RATE * 0.085)).toFloat()
        private val RELEASE_FREE = exp(-1.0 / (RATE * 0.9)).toFloat()
    }
}
