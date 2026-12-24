package app.pianomaster.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pianomaster.Container
import app.pianomaster.data.LibraryItem
import app.pianomaster.data.PieceProgress
import app.pianomaster.data.nfc
import app.pianomaster.score.Difficulty
import app.pianomaster.score.Timeline
import app.pianomaster.score.content.Shelf
import app.pianomaster.score.content.Songs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.pianomaster.score.t

private class Entry(val id: String, val title: String, val sub: String, val difficulty: Int, val item: LibraryItem?)

private enum class Filter(private val zh: String) { ALL("全部"), MINE("我的曲谱"), SONG("内置曲目"), TECHNIQUE("基本功"); val label get() = t(zh) }

@Composable
fun LibraryScreen(app: Container, open: (String) -> Unit, import: () -> Unit, scan: () -> Unit) {
    val mine by app.library.items.collectAsStateWithLifecycle()
    val progress by app.progress.state.collectAsStateWithLifecycle()
    val pairing by app.mac.data.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var byDifficulty by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<LibraryItem?>(null) }
    var renaming by remember { mutableStateOf<LibraryItem?>(null) }
    var exporting by remember { mutableStateOf<Entry?>(null) }

    val imported = mine.filter { !it.isCourse }.sortedByDescending { it.addedAt }.map {
        Entry(it.id, it.title, listOf(it.composer, t("{0} 小节", it.measures), "%d:%02d".format(it.seconds / 60, it.seconds % 60)).filter(String::isNotEmpty).joinToString(" · "), it.difficulty, it)
    }
    val levels = rememberSongLevels()
    fun builtin(s: Shelf) = Songs.all.filter { it.shelf == s }.map { Entry(it.id, t(it.title), t(it.composer), levels[it.id] ?: (it.difficulty * 2), null) }
    val shown = when (filter) {
        Filter.ALL -> imported + builtin(Shelf.SONG) + builtin(Shelf.TECHNIQUE)
        Filter.MINE -> imported
        Filter.SONG -> builtin(Shelf.SONG)
        Filter.TECHNIQUE -> builtin(Shelf.TECHNIQUE)
    }.filter { query.isBlank() || nfc(query).lowercase() in nfc(it.title + " " + it.sub).lowercase() }
        .let { l -> if (byDifficulty) l.sortedBy { it.difficulty } else l }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        // 放不下时按钮换到标题下面
        FlowRow(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 12.dp), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(t("曲库"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(scan) { Icon(Icons.Rounded.PhotoCamera, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(t("拍照识谱")) }
                Button(import) { Icon(Icons.Rounded.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(t("导入曲谱")) }
            }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(t("搜索曲名或作者")) }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = MaterialTheme.shapes.large)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Filter.entries.forEach { f -> FilterChip(filter == f, { filter = f }, { Text(f.label) }) }
            FilterChip(byDifficulty, { byDifficulty = !byDifficulty }, { Text(t("按难度排序")) })
        }
        LazyVerticalGrid(GridCells.Adaptive(280.dp), Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            scanCards(app, open)
            if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (query.isNotBlank()) t("没有找到“{0}”", query) else t("还没有导入曲谱"), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(t("支持 MuseScore（mscz、mscx）、MusicXML（mxl、musicxml）和 MIDI（mid），可以一次选多个。"), color = Palette.Muted)
                }
            }
            items(shown, key = { it.id }) { e ->
                PieceCard(e, progress.pieces[e.id], { open(e.id) }, { renaming = e.item }, { deleting = e.item }, { exporting = e }) { part ->
                    scope.launch(Dispatchers.IO) { app.library.setPart(e.item!!, part) }
                }
            }
        }
    }
    exporting?.let { e -> ScoreExportDialog(app, e.id, e.title) { exporting = null } }
    deleting?.let { d ->
        AlertDialog({ deleting = null }, title = { Text(t("删除“{0}”？", d.title)) }, text = { Text(if (pairing.mac == null) t("只删除应用里的这一份，原文件不受影响。练习记录会保留。") else t("已配对的 Mac 上也会一起删除（文件在 Mac 的废纸篓里）。练习记录会保留。")) },
            confirmButton = { TextButton({ app.library.remove(d.id); deleting = null }) { Text(t("删除"), color = Palette.Bad) } },
            dismissButton = { TextButton({ deleting = null }) { Text(t("取消")) } })
    }
    renaming?.let { r ->
        var name by remember(r.id) { mutableStateOf(r.title) }
        AlertDialog({ renaming = null }, title = { Text(t("重命名")) }, text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton({ app.library.rename(r.id, name.trim()); renaming = null }, enabled = name.isNotBlank()) { Text(t("保存")) } },
            dismissButton = { TextButton({ renaming = null }) { Text(t("取消")) } })
    }
}

/** 内置曲目的难度，按曲谱实际算，和曲目主页一致。在后台算一次，之后一直留着。 */
@Composable
fun rememberSongLevels(): Map<String, Int> {
    var levels by remember { mutableStateOf(songLevels) }
    LaunchedEffect(Unit) { if (levels.isEmpty()) levels = withContext(Dispatchers.Default) { Songs.all.associate { s -> s.id to s.build().let { Difficulty.of(it, Timeline.of(it)) }.coerceAtMost(s.difficulty * 2) } }.also { songLevels = it } }
    return levels
}
private var songLevels: Map<String, Int> = emptyMap()

@Composable
fun DifficultyDots(level: Int) = Row(Modifier.semantics { contentDescription = t("难度：{0}", difficultyWord(level)) }, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
    val filled = (level + 1) / 2
    repeat(5) { i -> Canvas(Modifier.size(7.dp)) { drawCircle(if (i < filled) Palette.Amber else Palette.Line) } }
}

@Composable
private fun PieceCard(e: Entry, p: PieceProgress?, open: () -> Unit, rename: () -> Unit, delete: () -> Unit, export: () -> Unit, part: (Int) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Card(open, colors = CardDefaults.cardColors(containerColor = Palette.Card)) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 14.dp, end = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text(e.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(e.sub.ifEmpty { " " }, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DifficultyDots(e.difficulty)
                    Spacer(Modifier.weight(1f))
                    if (p != null && p.bestPercent > 0) Text(t("最好 {0}%", p.bestPercent), style = MaterialTheme.typography.labelMedium, color = Palette.Ok)
                }
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, t("更多"), tint = Palette.Muted) }
                DropdownMenu(menu, { menu = false }) {
                    val item = e.item
                    if (item != null && item.partNames.size > 1) item.partNames.forEachIndexed { i, n ->
                        DropdownMenuItem({ Text((if (i == item.partIndex) "✓ " else "　") + t("练习声部：{0}", n)) }, { menu = false; part(i) })
                    }
                    DropdownMenuItem({ Text(t("导出")) }, { menu = false; export() })
                    if (item != null) {
                        DropdownMenuItem({ Text(t("重命名")) }, { menu = false; rename() })
                        DropdownMenuItem({ Text(t("删除"), color = Palette.Bad) }, { menu = false; delete() })
                    }
                }
            }
        }
    }
}
