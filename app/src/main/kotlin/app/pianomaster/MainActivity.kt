package app.pianomaster

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import app.pianomaster.ui.AppRoot
import app.pianomaster.ui.PianoTheme

class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 部分系统会在手势条后面强行垫一层白底
        window.isNavigationBarContrastEnforced = false
        // 练琴时手不碰屏幕，不能自动熄屏
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (savedInstanceState == null) accept(intent)
        val container = (application as PianoApp).container
        setContent { PianoTheme { AppRoot(container, incoming) { incoming = null } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        accept(intent)
    }

    private fun accept(intent: Intent?) {
        incoming = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
    }

    override fun onStart() {
        super.onStart()
        (application as PianoApp).container.run { synth.start(); mac.start() }
    }

    override fun onStop() {
        (application as PianoApp).container.run { synth.stop(); mac.stop() }
        super.onStop()
    }
}
