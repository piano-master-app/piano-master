package app.pianomaster.data

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import app.pianomaster.sync.Crypto
import app.pianomaster.sync.Paired
import app.pianomaster.sync.Pairing
import app.pianomaster.sync.Session
import app.pianomaster.sync.SharedSettings
import app.pianomaster.sync.SyncException
import app.pianomaster.sync.SyncState
import app.pianomaster.sync.Wire
import app.pianomaster.sync.stamp
import app.pianomaster.sync.tidyName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.UUID
import app.pianomaster.score.t

@Serializable
data class PairedMac(val id: String, val name: String, val key: String)

/** 一次拍照识谱。照片先存在本机，连上 Mac 后自动发送；结果的曲谱编号就是 [id]。 */
@Serializable
data class ScanJob(val id: String, val name: String, val pages: List<ScanPage>, val createdAt: Long, val error: String? = null)

/** @param quad 框选的四个角（左上、右上、右下、左下，占照片宽高的比例），null 为整页 */
@Serializable
data class ScanPage(val file: String, val quad: List<List<Float>>? = null)

@Serializable
data class LinkData(
    val device: String = UUID.randomUUID().toString(),
    val mac: PairedMac? = null,
    val lastSync: Long = 0,
    val shared: SharedSettings = SharedSettings(),
    val jobs: List<ScanJob> = emptyList(),
)

enum class LinkState { OFF, SEARCHING, CONNECTING, ONLINE, SYNCING }

/** 与已配对的 Mac 保持连接：发现、同步、把照片交给它识别。只在应用打开时工作。 */
@OptIn(FlowPreview::class)
class MacLink(private val context: Context, private val scope: CoroutineScope, private val library: Library, private val progress: JsonStore<Progress>, private val settings: JsonStore<Settings>) {
    data class Found(val id: String, val name: String, val host: InetAddress, val port: Int)
    data class Step(val page: Int, val pages: Int, val stage: String, val value: Double)

    // 放在不参与系统备份的目录：配对密钥不应随备份到别的设备
    private val store = JsonStore(File(context.noBackupFilesDir, "mac.json"), LinkData.serializer(), LinkData(), scope)
    val data: StateFlow<LinkData> = store.state
    private val _state = MutableStateFlow(LinkState.OFF)
    val state: StateFlow<LinkState> = _state
    private val _found = MutableStateFlow<Map<String, Found>>(emptyMap())
    val found: StateFlow<Map<String, Found>> = _found
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem
    /** 正在识别的进度。 */
    private val _steps = MutableStateFlow<Map<String, Step>>(emptyMap())
    val steps: StateFlow<Map<String, Step>> = _steps
    /** 刚识别好的曲谱编号，界面显示后清掉。 */
    val finished = MutableStateFlow<Set<String>>(emptySet())

    private val scans = File(context.filesDir, "scans")
    private var active: Job? = null
    private var stopping: Job? = null
    @Volatile private var session: Session? = null
    private val nudge = Channel<Unit>(Channel.CONFLATED)
    private var searching = 0

    init {
        // 本机有改动，停手三秒后同步
        scope.launch { combine(library.items, progress.state, settings.state) { _, _, _ -> }.debounce(3000).collect { nudge.trySend(Unit) } }
        store.update { d -> if (d.shared.at == 0L && d.shared.values.isEmpty()) d.copy(shared = SharedSettings(settings.value.shared(), 0)) else d }
    }

    fun start() {
        stopping?.cancel(); stopping = null
        if (active?.isActive != true && data.value.mac != null) active = scope.launch { run() }
    }

    /** 离开应用后再留半分钟：拍照、选照片时会短暂切到别的应用。 */
    fun stop() { stopping = scope.launch { delay(30_000); active?.cancel(); active = null; close(); _state.value = LinkState.OFF } }

    private fun close() { session?.close(); session = null }

    fun syncNow() { remote = true; nudge.trySend(Unit) }

    // —— 发现 ——

    /** 打开配对页面或等待连接时搜索；可以嵌套调用，最后一个停下才真正停止。 */
    fun search(on: Boolean) {
        searching += if (on) 1 else -1
        if (on && searching == 1) finder.start() else if (!on && searching == 0) finder.stop()
    }

    /** 直接指定一台 Mac，不经过搜索。目前只有调试版使用。 */
    fun pin(m: Found) { pinned = m; _found.update { it + (m.id to m) } }
    private var pinned: Found? = null

    private val finder = object {
        private val nsd = context.getSystemService(NsdManager::class.java)
        private var listener: NsdManager.DiscoveryListener? = null
        private val queue = ArrayDeque<NsdServiceInfo>()
        private var resolving = false

        fun start() {
            _found.value = listOfNotNull(pinned).associateBy { it.id }; queue.clear(); resolving = false
            val l = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(t: String) {}
                override fun onDiscoveryStopped(t: String) {}
                override fun onStartDiscoveryFailed(type: String, e: Int) { Log.w(TAG, "搜索启动失败 $e"); _problem.value = t("没法在局域网里搜索，请检查无线网是否打开") }
                override fun onStopDiscoveryFailed(t: String, e: Int) {}
                override fun onServiceFound(s: NsdServiceInfo) { scope.launch { queue.addLast(s); next() } }
                override fun onServiceLost(s: NsdServiceInfo) { _found.update { m -> m.filterValues { it.name != s.serviceName } } }
            }
            listener = l
            runCatching { nsd.discoverServices("_pianomaster._tcp", NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { Log.w(TAG, "搜索启动失败", it) }
        }

        fun stop() { listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }; listener = null }

        /** 系统一次只能解析一个服务，排队进行。日志里不写地址。 */
        @Suppress("DEPRECATION")
        private fun next() {
            if (resolving) return
            val s = queue.removeFirstOrNull() ?: return
            resolving = true
            val done = { scope.launch { resolving = false; next() } }
            runCatching {
                nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, e: Int) { Log.w(TAG, "解析失败 $e"); done() }
                    override fun onServiceResolved(i: NsdServiceInfo) {
                        val id = i.attributes["id"]?.let { String(it) }
                        val host = i.host
                        if (id != null && host != null) _found.update { it + (id to Found(id, tidyName(i.serviceName), host, i.port)) }
                        done()
                    }
                })
            }.onFailure { done() }
        }
    }

    // —— 配对 ——

    private val deviceName: String get() = android.provider.Settings.Global.getString(context.contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL

    suspend fun pair(mac: Found): Pairing = runInterruptible(Dispatchers.IO) { Pairing.start(connect(mac), data.value.device, deviceName) }

    suspend fun confirm(p: Pairing) {
        val r = runInterruptible(Dispatchers.IO) { p.confirm() }
        store.update { it.copy(mac = PairedMac(r.id, r.name, Base64.getEncoder().encodeToString(r.key)), lastSync = 0) }
        start()
    }

    fun forget() {
        active?.cancel(); active = null; close()
        _state.value = LinkState.OFF; _problem.value = null
        store.update { it.copy(mac = null, lastSync = 0) }
    }

    private fun connect(m: Found) = Wire(Socket().apply { connect(InetSocketAddress(m.host, m.port), 5000) })

    // —— 连接与同步 ——

    private suspend fun run() {
        var pause = 2_000L
        var looking = false
        fun look(on: Boolean) { if (looking != on) { looking = on; search(on) } }
        try {
            while (true) {
                val mac = data.value.mac ?: return
                look(true)
                _state.value = LinkState.SEARCHING
                val target = found.first { mac.id in it }.getValue(mac.id)
                _state.value = LinkState.CONNECTING
                try {
                    val s = runInterruptible(Dispatchers.IO) { Session.open(connect(target), data.value.device, Paired(mac.id, mac.name, Base64.getDecoder().decode(mac.key)), ::onEvent) }
                    session = s
                    s.onClose = { nudge.trySend(Unit) }
                    s.start()
                    look(false) // 连上以后不用再搜索，省电
                    _problem.value = null; pause = 2_000
                    var known: SyncState? = null
                    while (!s.closed) {
                        known = sync(s, known)
                        submit(s)
                        _state.value = LinkState.ONLINE
                        nudge.receive()
                    }
                } catch (e: SyncException) {
                    Log.w(TAG, "连接失败：${e.code}，${e.message}")
                    _problem.value = e.message
                    pause = 15_000
                } catch (e: java.io.IOException) {
                    Log.w(TAG, "连接断开：${e.javaClass.simpleName}")
                } finally { close() }
                _steps.value = emptyMap()
                // 地址或端口可能变了，重新找一遍
                look(false); delay(pause)
                pause = (pause * 2).coerceAtMost(30_000)
            }
        } finally { look(false) }
    }

    private fun snapshot(): SyncState {
        val now = settings.value.shared(); val old = data.value.shared
        val shared = if (now == old.values) old else SharedSettings(now, stamp(old.at)).also { s -> store.update { it.copy(shared = s) } }
        return SyncState(library.records(), progress.value.toSync(data.value.device), shared)
    }

    /** [known] 是上次交换后 Mac 手里的状态，本机与它相同就不再发送。返回新的 known。 */
    private suspend fun sync(s: Session, known: SyncState?): SyncState = withContext(Dispatchers.IO) {
        val mine = snapshot()
        if (known != null && mine == known && !remote) return@withContext known
        remote = false
        _state.value = LinkState.SYNCING
        val me = data.value.device
        val (merged, want) = s.sync(mine)
        // 一份出问题不影响其他的
        val failed = ArrayList<String>()
        for (sha in want) {
            val title = library.titleOfSha(sha) ?: continue
            val data = library.bySha(sha)
            if (data == null) failed += title else try { s.put(sha, data) } catch (e: SyncException) { Log.w(TAG, "“$title”没传过去：${e.message}"); failed += title }
        }
        failed += library.apply(merged.items, s::get)
        _problem.value = if (failed.isEmpty()) null else t("有 {0} 份曲谱没能同步：{1}", failed.distinct().size, failed.distinct().take(3).joinToString(t("、")))
        // 同步期间本机可能又有新的练习记录，合并而不是覆盖
        progress.update { it.toSync(me).merge(merged.progress).toLocal(me) }
        if (merged.settings != data.value.shared) {
            settings.update { it.withShared(merged.settings.values) }
            store.update { it.copy(shared = SharedSettings(settings.value.shared(), merged.settings.at)) }
        }
        store.update { it.copy(lastSync = System.currentTimeMillis()) }
        arrived()
        merged
    }

    @Volatile private var remote = true

    private fun onEvent(event: String, body: JsonObject) {
        when (event) {
            "changed" -> { remote = true; nudge.trySend(Unit) }
            "job" -> {
                val id = body["job"]?.jsonPrimitive?.contentOrNull ?: return
                if (data.value.jobs.none { it.id == id }) return
                when (body["state"]?.jsonPrimitive?.contentOrNull) {
                    "working" -> _steps.update { it + (id to Step(body["page"]?.jsonPrimitive?.intOrNull ?: 0, body["pages"]?.jsonPrimitive?.intOrNull ?: 1, body["stage"]?.jsonPrimitive?.contentOrNull.orEmpty(), body["value"]?.jsonPrimitive?.doubleOrNull ?: 0.0)) }
                    "done" -> { remote = true; nudge.trySend(Unit) }
                    "failed" -> { _steps.update { it - id }; fail(id, body["error"]?.jsonPrimitive?.contentOrNull ?: t("识别失败")) }
                }
            }
        }
    }

    // —— 拍照识谱 ——

    fun newScan(name: String, pages: List<Pair<ByteArray, List<List<Float>>?>>) {
        val id = UUID.randomUUID().toString()
        val dir = File(scans, id).apply { mkdirs() }
        val saved = pages.mapIndexed { i, (bytes, quad) -> File(dir, "$i.jpg").writeBytes(bytes); ScanPage("$id/$i.jpg", quad) }
        store.update { it.copy(jobs = it.jobs + ScanJob(id, name, saved, System.currentTimeMillis())) }
        nudge.trySend(Unit)
    }

    fun retry(id: String) { store.update { d -> d.copy(jobs = d.jobs.map { if (it.id == id) it.copy(error = null) else it }) }; sent -= id; nudge.trySend(Unit) }

    fun cancelScan(id: String) {
        val s = session
        if (s != null) scope.launch(Dispatchers.IO) { runCatching { s.call("cancel", buildJsonObject { put("job", id) }) } }
        remove(id)
    }

    private fun remove(id: String) {
        store.update { d -> d.copy(jobs = d.jobs.filter { it.id != id }) }
        _steps.update { it - id }; sent -= id
        scope.launch(Dispatchers.IO) { File(scans, id).deleteRecursively() }
    }

    private fun fail(id: String, message: String) = store.update { d -> d.copy(jobs = d.jobs.map { if (it.id == id) it.copy(error = message) else it }) }

    private var sent = emptySet<String>()

    /** 把还没识别的发给 Mac。重复发送没有关系，Mac 只会回报进度。 */
    private suspend fun submit(s: Session) = withContext(Dispatchers.IO) {
        for (j in data.value.jobs) {
            if (j.error != null || (j.id in sent && s === sentTo)) continue
            if (s !== sentTo) { sentTo = s; sent = emptySet() }
            try {
                _steps.update { it + (j.id to Step(0, j.pages.size, "upload", 0.0)) }
                val shas = j.pages.map { p -> File(scans, p.file).readBytes().let { b -> Crypto.hex(Crypto.sha256(b)).also { s.put(it, b) } } }
                s.call("recognize", buildJsonObject {
                    put("job", j.id); put("name", j.name)
                    putJsonArray("pages") {
                        j.pages.forEachIndexed { i, p -> addJsonObject { put("sha", shas[i]); p.quad?.let { q -> putJsonArray("quad") { q.forEach { c -> addJsonArray { c.forEach { add(it) } } } } } } }
                    }
                })
                sent = sent + j.id
            } catch (e: SyncException) { _steps.update { it - j.id }; fail(j.id, e.message ?: t("识别失败")) }
        }
    }
    private var sentTo: Session? = null

    /** 结果随同步到达后，任务就完成了。 */
    private fun arrived() {
        val have = library.items.value.map { it.id }.toSet()
        for (j in data.value.jobs) if (j.id in have) { finished.update { it + j.id }; remove(j.id) }
    }

    private companion object { const val TAG = "MacLink" }
}
