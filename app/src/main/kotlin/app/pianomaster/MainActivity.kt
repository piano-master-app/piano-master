package app.pianomaster

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.ui.AppRoot
import app.pianomaster.ui.PianoTheme
import app.pianomaster.ui.isDark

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
        container.useLanguage()      // 系统语言改过时，应用可能还在后台没退出
        setContent {
            val language = container.settings.state.collectAsStateWithLifecycle().value.language
            // 换语言时整页重建，记在变量里的文字也跟着换
            LaunchedEffect(language) { if (container.useLanguage()) recreate() }
            val dark = isDark(container.settings.state.collectAsStateWithLifecycle().value.theme)
            // 状态栏、导航栏的图标深浅跟着应用里选的主题走，不只看系统设置
            LaunchedEffect(dark) {
                enableEdgeToEdge(SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }, SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark })
                window.isNavigationBarContrastEnforced = false
                container.engraver.setDark(dark)
            }
            PianoTheme(dark) { AppRoot(container, incoming) { incoming = null } }
        }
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
