package app.pianomaster.practice

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.WebViewAssetLoader
import app.pianomaster.score.Score
import app.pianomaster.score.Timeline
import java.io.ByteArrayInputStream
import app.pianomaster.score.t

/**
 * 曲谱排版。引擎启动较慢（约 8 MB），所以整个应用只用一个 WebView，切换曲谱时重复使用。
 * 页面内容全部来自应用自身，不访问网络。
 */
class ScoreEngraver(context: Context) {
    sealed interface State {
        data object Loading : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    var state by mutableStateOf<State>(State.Loading)
        private set
    var onTapMeasure: ((Int) -> Unit)? = null

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var xml = ByteArray(0)
    @Volatile private var steps = ByteArray(0)
    private var pageReady = false
    private var scale = 45
    private var waiting: String? = null
    private var web: WebView? = null

    private val loader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
        .addPathHandler("/score/") { path ->
            when (path) {
                "current.xml" -> response("application/xml", xml)
                "steps.json" -> response("application/json", steps)
                else -> null
            }
        }
        .build()

    private fun response(mime: String, body: ByteArray) =
        WebResourceResponse(mime, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(body))

    fun view(): WebView = web ?: create().also { web = it }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create() = WebView(appContext).apply {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.textZoom = 100
        isVerticalScrollBarEnabled = false
        overScrollMode = WebView.OVER_SCROLL_NEVER
        setBackgroundColor(paper)
        addJavascriptInterface(Host(), "PianoHost")
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = loader.shouldInterceptRequest(request.url)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // 系统内存不足时网页进程可能被结束：丢弃旧视图，下次显示时重建
                Log.w(TAG, "曲谱网页进程已退出")
                web = null; pageReady = false
                state = State.Failed(t("曲谱显示被系统中断，请返回后重新打开"))
                return true
            }
        }
        loadUrl("https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/engraver/index.html")
    }

    /** 当前使用曲谱视图的一方。换页时新旧两页会短暂并存，旧的一方发来的指令一律忽略。 */
    @Volatile var owner: Any? = null
        private set

    /** 载入一份曲谱。在主线程调用。 */
    fun show(owner: Any, score: Score, timeline: Timeline, scale: Int, fingers: Map<String, Int> = emptyMap(), names: Map<String, String> = emptyMap()) {
        this.owner = owner
        state = State.Loading
        this.scale = scale
        xml = score.engravingXml(fingers).toByteArray()
        val stepIds = timeline.steps.joinToString(",", "[", "]") { s -> s.notes.joinToString(",", "[", "]") { "\"${it.ids[0]}\"" } }
        steps = "{\"steps\":$stepIds,\"suggested\":[${fingers.keys.joinToString(",") { "\"$it\"" }}],\"names\":{${names.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }}}}".toByteArray()
        view()
        run("pm.load($scale)")
    }

    private var dark = false
    private val paper get() = if (dark) 0xFF1B1D23.toInt() else 0xFFFFFDF8.toInt()

    /** 深色主题下曲谱改为深底浅字。 */
    fun setDark(on: Boolean) {
        if (dark == on) return
        dark = on
        web?.setBackgroundColor(paper)
        applyTheme()
    }
    private fun applyTheme() { if (pageReady) web?.evaluateJavascript("document.documentElement.classList.toggle('dark', $dark)", null) }

    fun zoom(value: Int) { scale = value; run("pm.zoom($value)") }

    /** 可在任意线程调用。 */
    fun run(js: String) {
        main.post {
            val w = web
            if (w != null && pageReady) w.evaluateJavascript(js, null) else if (js.startsWith("pm.load")) waiting = js
        }
    }

    private inner class Host {
        @JavascriptInterface fun ready() { main.post { pageReady = true; applyTheme(); waiting?.let { web?.evaluateJavascript(it, null) }; waiting = null } }
        @JavascriptInterface fun loaded(systems: Int, ms: Int) { Log.i(TAG, "$systems 行，$ms ms"); main.post { state = State.Ready } }
        @JavascriptInterface fun tapMeasure(i: Int) { main.post { onTapMeasure?.invoke(i) } }
        @JavascriptInterface fun error(message: String) { Log.e(TAG, message); main.post { state = State.Failed(message) } }
        @JavascriptInterface fun log(message: String) { Log.d(TAG, message) }
    }

    private companion object { const val TAG = "ScoreEngraver" }
}
