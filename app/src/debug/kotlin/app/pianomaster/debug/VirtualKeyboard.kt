package app.pianomaster.debug

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.midi.MidiDeviceService
import android.media.midi.MidiReceiver
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

/** 模拟一台 USB 电钢琴：按脚本送出按键，并统计应用发来的音符。 */
class VirtualKeyboard : MidiDeviceService() {
    override fun onCreate() { super.onCreate(); current = this }
    override fun onDestroy() { current = null; super.onDestroy() }

    override fun onGetInputPortReceivers(): Array<MidiReceiver> = arrayOf(object : MidiReceiver() {
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            if (count >= 3 && msg[offset].toInt() and 0xF0 == 0x90 && msg[offset + 2] > 0) received.incrementAndGet()
        }
    })

    fun send(bytes: ByteArray) = outputPortReceivers.forEach { it.send(bytes, 0, bytes.size) }

    companion object {
        @Volatile var current: VirtualKeyboard? = null
        val received = AtomicInteger()
    }
}

/**
 * adb shell am broadcast -n app.pianomaster.debug/app.pianomaster.debug.VirtualKeyboardControl --es do enable|disable|count
 * adb shell am broadcast -n app.pianomaster.debug/app.pianomaster.debug.VirtualKeyboardControl --es play "0:60+48,600:60,1200:67"
 * play 的格式为“毫秒:音+音”，每组默认按住 180 毫秒，可用 --ei hold 毫秒 修改。
 */
class VirtualKeyboardControl : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getStringExtra("do")) {
            "enable" -> set(context, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            "disable" -> set(context, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            "count" -> Log.i(TAG, "收到 ${VirtualKeyboard.received.getAndSet(0)} 个音符")
        }
        val script = intent.getStringExtra("play") ?: return
        val hold = intent.getIntExtra("hold", 180)
        val events = script.split(',').flatMap { group ->
            val (t, keys) = group.split(':')
            keys.split('+').flatMap { k -> listOf(Triple(t.toLong(), 0x90, k.toInt()), Triple(t.toLong() + hold, 0x80, k.toInt())) }
        }.sortedBy { it.first }
        Thread({
            val kb = VirtualKeyboard.current ?: return@Thread Unit.also { Log.w(TAG, "虚拟键盘未启用") }
            val start = System.nanoTime()
            for ((t, status, key) in events) {
                val wait = t - (System.nanoTime() - start) / 1_000_000
                if (wait > 0) Thread.sleep(wait)
                kb.send(byteArrayOf(status.toByte(), key.toByte(), 90))
            }
            Log.i(TAG, "已送出 ${events.size / 2} 个音")
        }, "virtual-keys").start()
    }

    private fun set(context: Context, state: Int) = context.packageManager.setComponentEnabledSetting(
        ComponentName(context, VirtualKeyboard::class.java), state, PackageManager.DONT_KILL_APP,
    )

    private companion object { const val TAG = "VirtualKeyboard" }
}
