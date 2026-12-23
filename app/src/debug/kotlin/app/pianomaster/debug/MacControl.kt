package app.pianomaster.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.pianomaster.PianoApp
import app.pianomaster.data.MacLink
import java.net.InetAddress

/**
 * 仅调试版：模拟器收不到局域网广播，用它直接指定 Mac。先 adb reverse tcp:18765 tcp:18765，再：
 * adb shell am broadcast -n app.pianomaster.debug/app.pianomaster.debug.MacControl --es id <设备编号> --es name 测试 --ei port 18765
 */
class MacControl : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val found = MacLink.Found(id, intent.getStringExtra("name") ?: "测试 Mac", InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), intent.getIntExtra("port", 18765))
        (context.applicationContext as PianoApp).container.mac.pin(found)
    }
}
