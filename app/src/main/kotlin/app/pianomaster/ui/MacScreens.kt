package app.pianomaster.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.LinkState
import app.pianomaster.data.MacLink
import app.pianomaster.sync.Pairing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import app.pianomaster.score.t
import app.pianomaster.score.Lang
import java.util.Locale

fun macStatus(s: LinkState, lastSync: Long): String {
    val ago = (System.currentTimeMillis() - lastSync) / 60_000
    val last = when { lastSync == 0L -> ""; ago < 1 -> t("刚刚同步过"); ago < 60 -> t("{0} 分钟前同步过", ago); ago < 1440 -> t("{0} 小时前同步过", ago / 60); else -> t("{0} 天前同步过", ago / 1440) }
    return when (s) {
        LinkState.ONLINE -> t("已连接"); LinkState.SYNCING -> t("正在同步…"); LinkState.CONNECTING -> t("正在连接…")
        LinkState.SEARCHING -> t("没找到，正在等它上线"); LinkState.OFF -> t("未连接")
    } + if (last.isEmpty()) "" else " · $last"
}

@Composable
private fun Page(title: String, back: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(Icons.Rounded.Close, t("关闭")) }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally, content = content)
}

/** 连接 Mac：发现、核对数字、已配对后的状态。 */
@Composable
fun MacScreen(app: Container, back: () -> Unit) {
    val link by app.mac.data.collectAsStateWithLifecycle()
    val state by app.mac.state.collectAsStateWithLifecycle()
    val found by app.mac.found.collectAsStateWithLifecycle()
    val problem by app.mac.problem.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pairing by remember { mutableStateOf<Pairing?>(null) }
    var busy by remember { mutableStateOf<Job?>(null) }
    var waiting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    DisposableEffect(link.mac == null) {
        val on = link.mac == null
        if (on) app.mac.search(true)
        onDispose { if (on) app.mac.search(false) }
    }
    val open by rememberUpdatedState(pairing)
    // 核对到一半离开页面，要告诉 Mac 不配了；网络操作不能放在界面线程
    DisposableEffect(Unit) { onDispose { open?.let { p -> Thread { p.reject() }.start() } } }

    fun attempt(block: suspend () -> Unit) {
        error = null
        busy = scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MacScreen", "配对失败：${e.javaClass.simpleName}")
                error = (e as? app.pianomaster.sync.SyncException)?.message?.let { t(it) } ?: t("连不上这台 Mac，请确认两台设备在同一个无线网")
                pairing = null
            } finally { busy = null; waiting = false }
        }
    }

    Page(t("连接 Mac"), back) {
        val p = pairing; val mac = link.mac
        when {
            p != null -> Panel {
                Text(t("和“{0}”配对", p.peerName), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(p.code.take(3) + " " + p.code.drop(3), fontSize = 56.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp, modifier = Modifier.semantics { contentDescription = t("核对码 {0}", p.code.toList().joinToString(" ")) })
                if (waiting) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Text(t("请在 Mac 上也点“一致，配对”")) }
                else Text(t("Mac 上显示的数字和这里一样吗？不一样就不要继续，可能连错了设备。"), color = Palette.Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!waiting) Button({ waiting = true; attempt { app.mac.confirm(p); pairing = null } }) { Text(t("一致，配对")) }
                    OutlinedButton({ busy?.cancel(); pairing = null; waiting = false; scope.launch(Dispatchers.IO) { p.reject() } }) { Text(if (waiting) t("取消") else t("不一致")) }
                }
            }
            mac != null -> {
                Panel {
                    Text(mac.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(macStatus(state, link.lastSync), color = if (state == LinkState.ONLINE) Palette.Ok else Palette.Muted)
                    problem?.let { Text(t(it), color = Palette.Bad) }
                    if (state == LinkState.SEARCHING) Text(t("请确认 Mac 上的 Piano Master 开着，两台设备在同一个无线网。"), color = Palette.Muted, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button({ app.mac.syncNow() }, enabled = state == LinkState.ONLINE) { Text(t("立即同步")) }
                        OutlinedButton({ asking = true }) { Text(t("取消配对")) }
                    }
                }
                Text(t("自动同步：曲谱、练习时长、曲目和课程进度、今天的计划、学习设置。音量、延迟补偿和所用的琴只属于这台设备，不同步。"), Modifier.widthIn(max = 720.dp), color = Palette.Muted, style = MaterialTheme.typography.bodyMedium)
            }
            else -> {
                Panel {
                    Text(t("在 Mac 上打开 Piano Master，点“平板 › 配对新平板”"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(t("两台设备要在同一个无线网。配对后曲谱和练习记录自动同步，拍的谱子由 Mac 识别。数据只在局域网里加密传输，不经过服务器。"), color = Palette.Muted)
                }
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Text(if (found.isEmpty()) t("正在寻找附近的 Mac…") else t("找到的 Mac")) }
                    found.values.sortedBy { it.name }.forEach { m: MacLink.Found ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Button({ attempt { pairing = app.mac.pair(m) } }, enabled = busy == null) { Text(if (busy != null) t("连接中…") else t("配对")) }
                        }
                    }
                    error?.let { Text(it, color = Palette.Bad) }
                }
            }
        }
    }
    if (asking) AlertDialog({ asking = false }, title = { Text(t("取消和“{0}”的配对？", link.mac?.name)) }, text = { Text(t("两边已有的曲谱和记录都会保留，只是不再同步。")) },
        confirmButton = { TextButton({ asking = false; app.mac.forget() }) { Text(t("取消配对"), color = Palette.Bad) } }, dismissButton = { TextButton({ asking = false }) { Text(t("保留")) } })
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) = Card(Modifier.widthIn(max = 720.dp).fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

private val stageText get() = mapOf("upload" to t("正在发送照片…"), "queued" to t("Mac 正在准备…"), "prepare" to t("正在拉正照片…"), "clean" to t("正在去掉背面透字…"), "staffs" to t("正在找五线谱…"), "notes" to t("正在读音符…"), "details" to t("正在读指法…"), "done" to t("正在整理结果…"))

/** 曲库顶部：正在识别的、失败的、刚识别好的。 */
fun LazyGridScope.scanCards(app: Container, open: (String) -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) {
    val link by app.mac.data.collectAsStateWithLifecycle()
    val steps by app.mac.steps.collectAsStateWithLifecycle()
    val state by app.mac.state.collectAsStateWithLifecycle()
    val ready by app.mac.finished.collectAsStateWithLifecycle()
    val items by app.library.items.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.filter { it.id in ready }.forEach { i ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t("识别好了：{0}", i.title), fontWeight = FontWeight.SemiBold)
                        Text(t("{0} 小节。照片识别可能有错，弹着不对时，请在 Mac 上对照原图修改，改完会自动同步过来。", i.measures), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    }
                    TextButton({ app.mac.finished.update { it - i.id } }) { Text(t("知道了")) }
                    Button({ app.mac.finished.update { it - i.id }; open(i.id) }) { Text(t("打开")) }
                }
            }
        }
        link.jobs.forEach { j ->
            val s = steps[j.id]
            Card(colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(j.name, fontWeight = FontWeight.SemiBold)
                        Text(
                            j.error?.let { t(it) } ?: when {
                                s != null -> (stageText[s.stage] ?: t("正在识别…")).let { if (s.pages > 1 && s.stage != "upload") t("第 {0} / {1} 页 · {2}", s.page + 1, s.pages, it) else it }
                                link.mac == null -> t("照片已保存，连接 Mac 后开始识别")
                                state == LinkState.ONLINE || state == LinkState.SYNCING -> t("等待识别…")
                                else -> t("照片已保存，Mac 上线后自动开始识别")
                            }, style = MaterialTheme.typography.bodySmall, color = if (j.error != null) Palette.Bad else Palette.Muted)
                        if (s != null && j.error == null) LinearProgressIndicator({ s.value.toFloat() }, Modifier.fillMaxWidth().padding(top = 8.dp, end = 12.dp))
                    }
                    if (j.error != null) TextButton({ app.mac.retry(j.id) }) { Text(t("重试")) }
                    IconButton({ app.mac.cancelScan(j.id) }) { Icon(Icons.Rounded.Close, t("取消识别“{0}”", j.name), tint = Palette.Muted) }
                }
            }
        }
    }
}

/** 拍照或选照片，框好范围，交给 Mac 识别。 */
@Composable
fun ScanScreen(app: Container, back: () -> Unit, connect: () -> Unit, done: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link by app.mac.data.collectAsStateWithLifecycle()
    val state by app.mac.state.collectAsStateWithLifecycle()
    // 打开相机时本应用可能被系统收回，照片存成文件，只记路径
    val pages = rememberSaveable(saver = listSaver({ it.toList() }, { it.toMutableStateList() })) { mutableStateListOf<String>() }
    val quads = remember { mutableStateMapOf<String, List<Offset>>() }
    var shot by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf(t("拍谱 {0}", LocalDateTime.now().format(DateTimeFormatter.ofPattern(t("M月d日 HH:mm"), Locale.forLanguageTag(Lang.code))))) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val dir = remember { File(context.cacheDir, "camera").apply { mkdirs() } }

    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        loading = true; error = null
        scope.launch {
            for (u in uris) {
                val f = withContext(Dispatchers.IO) { runCatching { normalize(context, u, File(dir, "page-${System.nanoTime()}.jpg")) }.onFailure { android.util.Log.w("Scan", "照片读取失败", it) }.getOrNull() }
                if (f == null) error = t("有照片打不开") else pages.add(f.path)
            }
            loading = false
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> shot?.let { if (ok) add(listOf(Uri.fromFile(File(it)))) }; shot = null }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { add(it) }
    fun take() {
        val f = File(dir, "shot-${System.nanoTime()}.jpg"); shot = f.path; error = null
        runCatching { camera.launch(FileProvider.getUriForFile(context, context.packageName + ".files", f)) }.onFailure { shot = null; error = t("没有找到相机应用，请从相册选择照片") }
    }
    fun choose() = gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    Page(t("拍照识谱"), back) {
        if (link.mac == null) Panel {
            Text(t("识谱需要一台 Mac"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(t("照片由 Mac 上的 Piano Master 识别，结果自动回到平板。可以先拍好，连接 Mac 后会自动开始。"), color = Palette.Muted)
            OutlinedButton(connect) { Text(t("连接 Mac")) }
        }
        if (pages.isEmpty()) Panel {
            Text(t("拍下或选择曲谱照片"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(t("正对书页、光线均匀，让谱子占满画面。背面的谱子透过来时，在这一页后面垫一张深色纸会更准。一首曲子有几页就按顺序都加进来。"), color = Palette.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(::take) { Icon(Icons.Rounded.PhotoCamera, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(t("拍照")) }
                OutlinedButton(::choose) { Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(t("从相册选")) }
            }
        }
        pages.forEachIndexed { i, path ->
            PhotoPage(i + 1, path, quads[path], { q -> if (q == null) quads.remove(path) else quads[path] = q }, {
                scope.launch { val f = withContext(Dispatchers.IO) { rotate(path, File(dir, "page-${System.nanoTime()}.jpg")) }; val at = pages.indexOf(path); if (at >= 0) { quads.remove(path); pages[at] = f.path } }
            }) { pages.remove(path); quads.remove(path) }
        }
        if (loading) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Text(t("正在读取照片…")) }
        error?.let { Text(it, color = Palette.Bad) }
        if (pages.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(::take) { Text(t("再拍一页")) }
                OutlinedButton(::choose) { Text(t("再选几页")) }
            }
            OutlinedTextField(name, { name = it }, Modifier.widthIn(max = 480.dp).fillMaxWidth(), label = { Text(t("名称")) }, supportingText = { Text(t("照片上能认出曲名时会用照片上的")) }, singleLine = true)
            Button({
                loading = true
                val list = pages.map { it to quads[it]?.map { o -> listOf(o.x, o.y) } }
                scope.launch {
                    withContext(Dispatchers.IO) { app.mac.newScan(name.trim().ifEmpty { t("拍的曲谱") }, list.map { (p, q) -> File(p).readBytes() to q }); dir.deleteRecursively() }
                    done()
                }
            }, enabled = !loading) { Text(t("识别 {0} 页", pages.size)) }
            if (link.mac != null && state != LinkState.ONLINE && state != LinkState.SYNCING) Text(t("现在没有连上 Mac，照片会先保存，Mac 上线后自动开始。"), color = Palette.Muted)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PhotoPage(number: Int, path: String, quad: List<Offset>?, setQuad: (List<Offset>?) -> Unit, turn: () -> Unit, remove: () -> Unit) {
    var image by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(path) { image = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap() } }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("第 {0} 页", number), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Segments(listOf(false, true), quad != null, { if (it) t("框选一部分") else t("整页") }) { on -> setQuad(if (on) listOf(Offset(.02f, .02f), Offset(.98f, .02f), Offset(.98f, .98f), Offset(.02f, .98f)) else null) }
            IconButton(turn) { Icon(Icons.AutoMirrored.Rounded.RotateRight, t("旋转第 {0} 页", number)) }
            IconButton(remove) { Icon(Icons.Rounded.Delete, t("删除第 {0} 页", number)) }
        }
        val b = image ?: return@Panel
        Text(if (quad == null) t("整页识别时，Mac 会自动找纸的边缘。一页有几首时，选“框选一部分”只框要练的这一首。") else t("拖动四个角，框住这一首。"), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.Center) {
            val ratio = b.width.toFloat() / b.height
            val w = minOf(maxWidth, 620.dp * ratio)
            Box(Modifier.size(w, w / ratio)) {
                Image(b, t("第 {0} 页照片", number), Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                if (quad != null) QuadEditor(quad, setQuad)
            }
        }
    }
}

@Composable
private fun QuadEditor(quad: List<Offset>, change: (List<Offset>) -> Unit) {
    val now by rememberUpdatedState(quad)
    var held by remember { mutableStateOf(-1) }
    Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
        detectDragGestures(
            onDragStart = { at ->
                val d = now.map { (Offset(it.x * size.width, it.y * size.height) - at).getDistance() }
                held = d.indices.minBy { d[it] }.takeIf { d[it] < 48.dp.toPx() } ?: -1
            },
            onDragEnd = { held = -1 }, onDragCancel = { held = -1 },
        ) { e, by ->
            if (held < 0) return@detectDragGestures
            e.consume()
            val p = now[held]
            val next = now.toMutableList().also { it[held] = Offset((p.x + by.x / size.width).coerceIn(0f, 1f), (p.y + by.y / size.height).coerceIn(0f, 1f)) }
            if (convex(next)) change(next)
        }
    }) {
        val p = quad.map { Offset(it.x * size.width, it.y * size.height) }
        val line = Path().apply { moveTo(p[0].x, p[0].y); p.drop(1).forEach { lineTo(it.x, it.y) }; close() }
        drawPath(Path().apply { fillType = PathFillType.EvenOdd; addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size)); addPath(line) }, Color.Black.copy(alpha = .4f))
        drawPath(line, Palette.Right, style = Stroke(3.dp.toPx()))
        p.forEachIndexed { i, c -> drawCircle(Color.White, 13.dp.toPx(), c); drawCircle(Palette.Right, 13.dp.toPx(), c, style = if (i == held) androidx.compose.ui.graphics.drawscope.Fill else Stroke(4.dp.toPx())) }
    }
}

/** 四个角按左上、右上、右下、左下相连必须是凸的，否则没法拉正。 */
private fun convex(p: List<Offset>) = p.indices.all { i ->
    val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
    (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > 0.002f
}

/** 摆正方向、限制大小后另存。解码器会按照片里记录的方向旋转。 */
private fun normalize(context: android.content.Context, uri: Uri, out: File): File {
    val source = if (uri.scheme == "file") ImageDecoder.createSource(File(uri.path!!)) else ImageDecoder.createSource(context.contentResolver, uri)
    val b = ImageDecoder.decodeBitmap(source) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val k = 3200f / maxOf(info.size.width, info.size.height)
        if (k < 1) d.setTargetSize((info.size.width * k).toInt(), (info.size.height * k).toInt())
    }
    return save(b, out)
}

private fun rotate(path: String, out: File): File {
    val b = BitmapFactory.decodeFile(path)
    return save(Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(90f) }, true), out).also { File(path).delete() }
}

private fun save(b: Bitmap, out: File): File { out.parentFile?.mkdirs(); out.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }; return out }
