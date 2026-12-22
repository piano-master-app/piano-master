package app.pianomaster.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.pianomaster.Container
import app.pianomaster.data.LibraryItem
import app.pianomaster.score.ScoreFormatException
import app.pianomaster.score.ScoreImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    HOME("home", "首页", Icons.Rounded.Home),
    LESSONS("lessons", "课程", Icons.Rounded.School),
    LIBRARY("library", "曲库", Icons.Rounded.LibraryMusic),
    FREE("free", "自由弹奏", Icons.Rounded.Piano),
    SETTINGS("settings", "设置", Icons.Rounded.Settings),
}

@Composable
fun AppRoot(app: Container, incoming: Uri?, consumeIncoming: () -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val tab = Tab.entries.firstOrNull { it.route == route }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var failures by remember { mutableStateOf<List<String>>(emptyList()) }

    fun importAll(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val done = ArrayList<LibraryItem>()
            val failed = ArrayList<String>()
            for (uri in uris) withContext(Dispatchers.IO) {
                val name = fileName(context, uri)
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { s -> s.readNBytesCompat(ScoreImporter.MAX_BYTES + 1) }
                        ?: throw ScoreFormatException("无法读取文件")
                    done.add(app.library.import(bytes, name))
                } catch (e: ScoreFormatException) {
                    failed.add("$name：${e.message}")
                } catch (e: Exception) {
                    android.util.Log.e("Import", name, e)
                    failed.add("$name：解析时出错（${e.javaClass.simpleName}）")
                }
            }
            failures = failed
            if (done.size == 1 && failed.isEmpty()) nav.navigate("practice/${done[0].id}")
            else if (done.isNotEmpty()) { nav.toTab(Tab.LIBRARY.route); snackbar.showSnackbar("已导入 ${done.size} 首曲谱") }
        }
    }

    // 系统文件选择器不认识 mscz 的类型，只能允许全部文件，由内容判断格式
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importAll(it) }
    val pick = { picker.launch(arrayOf("*/*")) }
    LaunchedEffect(incoming) { incoming?.let { consumeIncoming(); importAll(listOf(it)) } }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // 练习和课程页占满顶部：状态栏已隐藏，小米平板的窗口控制条也不预留位置，只避开摄像头开孔
        val insets = if (tab != null || route == null) WindowInsets.safeDrawing
        else WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom).union(WindowInsets.displayCutout)
        Box(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
            Row(Modifier.fillMaxSize()) {
                if (tab != null && wide) NavigationRail(containerColor = MaterialTheme.colorScheme.background) {
                    Spacer(Modifier.height(12.dp))
                    Tab.entries.forEach { t ->
                        NavigationRailItem(selected = t == tab, onClick = { nav.toTab(t.route) }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
                    }
                }
                Column(Modifier.weight(1f)) {
                    Box(Modifier.weight(1f)) { Routes(app, nav, pick) }
                    if (tab != null && !wide) NavigationBar(containerColor = MaterialTheme.colorScheme.background) {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(selected = t == tab, onClick = { nav.toTab(t.route) }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
                        }
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
    if (failures.isNotEmpty()) AlertDialog(
        onDismissRequest = { failures = emptyList() },
        title = { Text("有 ${failures.size} 个文件没能导入") },
        text = { Text(failures.joinToString("\n\n")) },
        confirmButton = { TextButton({ failures = emptyList() }) { Text("知道了") } },
    )
}

@Composable
private fun Routes(app: Container, nav: NavHostController, pick: () -> Unit) {
    fun back() { if (!nav.popBackStack()) nav.navigate(Tab.HOME.route) }
    val open: (String) -> Unit = { nav.navigate("practice/$it") }
    val lesson: (String) -> Unit = { nav.navigate("lesson/$it") }
    NavHost(nav, startDestination = Tab.HOME.route) {
        composable(Tab.HOME.route) { HomeScreen(app, open, lesson, { nav.navigate("reading") }, pick) }
        composable(Tab.LESSONS.route) { LessonsScreen(app, lesson) { nav.navigate("reading") } }
        composable(Tab.LIBRARY.route) { LibraryScreen(app, open, pick) }
        composable(Tab.FREE.route) { FreePlayScreen(app) }
        composable(Tab.SETTINGS.route) { SettingsScreen(app) }
        composable("practice/{id}") { PracticeRoute(app, it.arguments?.getString("id").orEmpty(), ::back) }
        composable("lesson/{id}") { e ->
            LessonPlayer(app, e.arguments?.getString("id").orEmpty(), ::back) { next ->
                nav.navigate("lesson/$next") { popUpTo(Tab.LESSONS.route) }
            }
        }
        composable("reading") { ReadingTrainer(app, ::back) }
    }
}

private fun NavHostController.toTab(route: String) = navigate(route) {
    popUpTo(Tab.HOME.route) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

private fun fileName(context: Context, uri: Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "曲谱"

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (out.size() < max) { val n = read(buf); if (n < 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}
