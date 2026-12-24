package app.pianomaster.midi

import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import app.pianomaster.score.MidiStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CopyOnWriteArraySet
import app.pianomaster.score.t

interface KeyListener {
    fun onKeyDown(midi: Int, velocity: Int)
    fun onKeyUp(midi: Int)
    fun onPedal(down: Boolean) {}
}

/** 自动连接全部 MIDI 键盘，插上即用、拔掉自动断开。回调发生在 MIDI 线程。 */
class MidiHub(context: Context) {
    data class Device(val id: Int, val name: String, val canPlay: Boolean)

    private val manager: MidiManager? =
        if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)) context.getSystemService(MidiManager::class.java) else null
    private val thread = HandlerThread("midi").apply { start() }
    private val handler = Handler(thread.looper)
    private val listeners = CopyOnWriteArraySet<KeyListener>()
    private val open = HashMap<Int, MidiDevice>()
    @Volatile private var outputs: Map<Int, MidiInputPort> = emptyMap()

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices
    val supported get() = manager != null

    fun addListener(l: KeyListener) { listeners.add(l) }
    fun removeListener(l: KeyListener) { listeners.remove(l) }

    private val callback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) = connect(info)
        override fun onDeviceRemoved(info: MidiDeviceInfo) = disconnect(info.id)
    }

    @Suppress("DEPRECATION")
    fun start() {
        val m = manager ?: return
        m.registerDeviceCallback(callback, handler)
        handler.post { m.devices.forEach(::connect) }
    }

    private fun connect(info: MidiDeviceInfo) {
        // “输出端口”是设备发出按键数据的端口
        if (info.outputPortCount == 0 || open.containsKey(info.id)) return
        manager?.openDevice(info, { device ->
            if (device == null) { Log.w(TAG, "打不开设备 ${info.id}"); return@openDevice }
            open[info.id] = device
            for (p in 0 until info.outputPortCount) {
                val stream = MidiStream(sink)
                device.openOutputPort(p)?.connect(object : MidiReceiver() {
                    override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) = stream.feed(msg, offset, count)
                })
            }
            if (info.inputPortCount > 0) device.openInputPort(0)?.let { outputs = outputs + (info.id to it) }
            publish()
        }, handler)
    }

    private fun disconnect(id: Int) {
        outputs = outputs - id
        open.remove(id)?.let { runCatching { it.close() } }
        publish()
    }

    private fun publish() {
        _devices.value = open.values.map { d ->
            val p = d.info.properties
            val name = p.getString(MidiDeviceInfo.PROPERTY_PRODUCT)?.takeIf { it.isNotBlank() }
                ?: p.getString(MidiDeviceInfo.PROPERTY_NAME) ?: t("MIDI 键盘")
            Device(d.info.id, name, outputs.containsKey(d.info.id))
        }.sortedBy { it.id }
    }

    private val sink = object : MidiStream.Sink {
        override fun noteOn(midi: Int, velocity: Int) = listeners.forEach { it.onKeyDown(midi, velocity) }
        override fun noteOff(midi: Int) = listeners.forEach { it.onKeyUp(midi) }
        override fun sustain(down: Boolean) = listeners.forEach { it.onPedal(down) }
    }

    // ---- 让电钢琴发声 ----

    fun playNote(midi: Int, velocity: Int) = send(0x90, midi, velocity)
    fun stopNote(midi: Int) = send(0x80, midi, 0)
    fun playPedal(down: Boolean) = send(0xB0, 64, if (down) 127 else 0)
    fun allOff() { send(0xB0, 64, 0); send(0xB0, 123, 0) }

    private fun send(status: Int, a: Int, b: Int) {
        val msg = byteArrayOf(status.toByte(), a.toByte(), b.toByte())
        for (port in outputs.values) runCatching { port.send(msg, 0, 3) }
    }

    private companion object { const val TAG = "MidiHub" }
}
