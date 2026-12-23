package app.pianomaster.ui

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.GENERATOR
import app.pianomaster.data.courseSource
import app.pianomaster.data.nfc
import app.pianomaster.score.content.CourseInfo
import app.pianomaster.score.content.CourseLesson
import app.pianomaster.score.content.CourseMaker
import app.pianomaster.score.content.CoursePack
import app.pianomaster.score.content.CourseScore
import app.pianomaster.score.content.CourseUnit
import app.pianomaster.score.content.Songs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** 做课包或改课包：名称、简介，挑曲谱、写讲解、排先后。[id] 为空是新做一个。 */
@Composable
fun CourseEditor(app: Container, id: String, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<CourseInfo?>(null) }
    var info by remember { mutableStateOf<CourseInfo?>(null) }
    var base by remember { mutableStateOf<CoursePack?>(null) }
    val added = remember { HashMap<String, ByteArray>() }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    /** 正在改的课或章节：第几章、第几课（-1 为章节名）。 */
    var editing by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    LaunchedEffect(id) {
        val p = if (id.isEmpty()) null else { app.courses.packs.first { it != null }; app.courses.pack(id) }
        base = p
        original = p?.info ?: CourseInfo(id = UUID.randomUUID().toString(), title = "", units = listOf(CourseUnit()))
        info = original
    }
    val now = info ?: return Center { CircularProgressIndicator() }
    val dirty = now != original
    fun units(change: (MutableList<CourseUnit>) -> Unit) { info = now.copy(units = now.units.toMutableList().also(change)) }
    fun lessons(u: Int, change: (MutableList<CourseLesson>) -> Unit) = units { l -> l[u] = l[u].copy(lessons = l[u].lessons.toMutableList().also(change)) }
    fun leave() { if (dirty) leaving = true else back() }
    BackHandler(dirty) { leaving = true }

    fun save() {
        busy = true
        scope.launch {
            val failed = withContext(Dispatchers.Default) {
                try {
                    // 没有课的章节不留；读回来检查一遍再存
                    val clean = now.copy(title = now.title.trim(), generator = GENERATOR, units = now.units.filter { it.lessons.isNotEmpty() })
                    val bytes = (base?.edited(clean, added) ?: CoursePack(clean, added)).write()
                    app.library.putCourse(CoursePack.read(bytes).also { it.verify() }, bytes)
                    null
                } catch (e: Exception) { Log.e("Course", "保存失败", e); e.message ?: "保存失败" }
            }
            busy = false
            if (failed == null) { app.courses.selected.value = now.id; back() } else problem = failed
        }
    }

    fun add(ids: List<String>) {
        busy = true
        scope.launch {
            try {
                val keys = CourseMaker.freeKeys(now)
                val made = withContext(Dispatchers.Default) {
                    ids.map { i ->
                        val s = app.courseSource(i); val key = keys.next()
                        val score = CourseScore("scores/$key-${UUID.randomUUID().toString().take(8)}.${s.ext}", s.title, s.composer, s.part)
                        Triple(CourseMaker.lesson(key, s.title, "", "", s.score), score, s.bytes)
                    }
                }
                made.forEach { (_, s, b) -> added[s.file] = b }
                val list = now.units.ifEmpty { listOf(CourseUnit()) }.toMutableList()
                list[list.size - 1] = list.last().let { u -> u.copy(lessons = u.lessons + made.map { it.first }) }
                info = now.copy(units = list, scores = now.scores + made.associate { (l, s, _) -> l.id to s })
            } catch (e: Exception) { Log.e("Course", "加入失败", e); problem = e.message ?: "加入失败" }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(::leave) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") }
            Text(if (id.isEmpty()) "做课包" else "编辑课包", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            Button(::save, Modifier.padding(end = 12.dp), enabled = !busy && dirty && now.title.isNotBlank() && now.units.any { it.lessons.isNotEmpty() }) { Text(if (busy) "请稍等…" else "保存") }
        }
        LazyColumn(Modifier.weight(1f).widthIn(max = 860.dp).align(Alignment.CenterHorizontally), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
                    Column(Modifier.padding(18.dp), Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(now.title, { info = now.copy(title = it.take(100)) }, Modifier.weight(1.6f), label = { Text("课包名称") }, singleLine = true)
                            OutlinedTextField(now.author, { info = now.copy(author = it.take(100)) }, Modifier.weight(1f), label = { Text("作者") }, singleLine = true)
                        }
                        OutlinedTextField(now.about, { info = now.copy(about = it.take(2000)) }, Modifier.fillMaxWidth(), label = { Text("简介：适合谁、学完能做到什么") }, maxLines = 4)
                    }
                }
            }
            now.units.forEachIndexed { u, unit ->
                if (now.units.size > 1 || unit.title.isNotBlank()) item(key = "u$u") {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${u + 1}. ${unit.title.ifBlank { "未命名的章节" }}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton({ editing = u to -1 }) { Text("改名") }
                        if (unit.lessons.isEmpty()) TextButton({ units { it.removeAt(u) } }) { Text("去掉") }
                    }
                }
                items(unit.lessons.size, key = { "$u/${unit.lessons[it].id}" }) { i ->
                    val l = unit.lessons[i]
                    val canUp = i > 0 || u > 0; val canDown = i < unit.lessons.size - 1 || u < now.units.size - 1
                    /** 在章节的头尾再移动，就进入相邻的章节。 */
                    fun move(by: Int) = when {
                        i + by in unit.lessons.indices -> lessons(u) { it.add(i + by, it.removeAt(i)) }
                        else -> units { all -> all[u] = unit.copy(lessons = unit.lessons - l); val t = all[u + by]; all[u + by] = t.copy(lessons = if (by < 0) t.lessons + l else listOf(l) + t.lessons) }
                    }
                    Card({ editing = u to i }, colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
                        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(l.title.ifBlank { "未命名" }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(l.explanation.replace("\n", " ").ifBlank { "还没写讲解，点一下来写" }, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton({ move(-1) }, enabled = canUp) { Icon(Icons.Rounded.KeyboardArrowUp, "“${l.title}”往前移") }
                            IconButton({ move(1) }, enabled = canDown) { Icon(Icons.Rounded.KeyboardArrowDown, "“${l.title}”往后移") }
                            IconButton({ lessons(u) { it.removeAt(i) } }) { Icon(Icons.Rounded.Delete, "去掉“${l.title}”", tint = Palette.Muted) }
                        }
                    }
                }
            }
            item {
                Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(10.dp)) {
                    OutlinedButton({ picking = true }, enabled = !busy) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("从曲库添加") }
                    OutlinedButton({ units { it.add(CourseUnit("新的一章")) } }) { Text("添加章节") }
                }
                Text("每首曲子是一课，自动安排好：先看讲解、听一遍，再分手弹、双手慢合、跟拍。", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            }
        }
    }

    if (picking) PickScores(app, { picking = false }) { picking = false; add(it) }
    editing?.let { (u, i) ->
        if (i < 0) RenameUnit(now.units[u].title, { editing = null }) { t -> units { it[u] = it[u].copy(title = t) }; editing = null }
        else EditLesson(now.units[u].lessons[i], { editing = null }) { l -> lessons(u) { it[i] = l }; editing = null }
    }
    problem?.let { p -> AlertDialog({ problem = null }, title = { Text("没有保存成功") }, text = { Text(p) }, confirmButton = { TextButton({ problem = null }) { Text("知道了") } }) }
    if (leaving) AlertDialog({ leaving = false }, title = { Text("不保存就离开？") }, text = { Text("刚才的修改会丢掉。") },
        confirmButton = { TextButton({ leaving = false; back() }) { Text("不保存", color = Palette.Bad) } }, dismissButton = { TextButton({ leaving = false }) { Text("接着改") } })
}

@Composable
private fun RenameUnit(old: String, close: () -> Unit, done: (String) -> Unit) {
    var t by remember { mutableStateOf(old) }
    AlertDialog(close, title = { Text("章节名称") }, text = { OutlinedTextField(t, { t = it.take(100) }, singleLine = true) },
        confirmButton = { TextButton({ done(t.trim()) }) { Text("好") } }, dismissButton = { TextButton(close) { Text("取消") } })
}

@Composable
private fun EditLesson(l: CourseLesson, close: () -> Unit, done: (CourseLesson) -> Unit) {
    var title by remember { mutableStateOf(l.title) }
    var goal by remember { mutableStateOf(l.goal) }
    var text by remember { mutableStateOf(l.explanation) }
    fun result() = l.copy(title = title.trim().ifEmpty { l.title }, goal = goal.trim()).let { if (text.trim() == l.explanation) it else it.explained(text.trim()) }
    // 点到外面或按返回也留下写好的内容；整个课包不保存就离开时会再问
    AlertDialog({ done(result()) }, title = { Text("编辑这一课") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(title, { title = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("标题") }, singleLine = true)
            OutlinedTextField(goal, { goal = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("一句话目标，显示在课程列表里") }, singleLine = true)
            OutlinedTextField(text, { text = it.take(5000) }, Modifier.fillMaxWidth().heightIn(min = 160.dp), label = { Text("讲解，空一行分段") })
        }
    }, confirmButton = { TextButton({ done(result()) }) { Text("好") } }, dismissButton = { TextButton(close) { Text("取消") } })
}

/** 从曲库和内置曲目里挑几首，按勾选的先后加入。 */
@Composable
private fun PickScores(app: Container, close: () -> Unit, done: (List<String>) -> Unit) {
    val mine by app.library.items.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    val picked = remember { mutableStateListOf<String>() }
    val all = remember(mine) { mine.filter { !it.isCourse }.sortedByDescending { it.addedAt }.map { Triple(it.id, it.title, it.composer) } + Songs.all.map { Triple(it.id, it.title, it.composer) } }
    val shown = all.filter { (_, t, c) -> query.isBlank() || nfc(query).lowercase() in nfc("$t $c").lowercase() }
    AlertDialog(close, title = { Text("从曲库添加") }, text = {
        Column {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("搜索曲名或作者") }, singleLine = true)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(shown, key = { it.first }) { (id, t, c) ->
                    val on = id in picked
                    fun flip() { if (on) picked.remove(id) else picked.add(id) }
                    Row(Modifier.fillMaxWidth().clickable { flip() }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { flip() })
                        Column { Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis); if (c.isNotBlank()) Text(c, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }, confirmButton = { TextButton({ done(picked.toList()) }, enabled = picked.isNotEmpty()) { Text(if (picked.isEmpty()) "添加" else "添加 ${picked.size} 首") } }, dismissButton = { TextButton(close) { Text("取消") } })
}
