package app.pianomaster.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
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
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.pianomaster.Container
import app.pianomaster.data.LibraryItem
import app.pianomaster.score.PlanItem
import app.pianomaster.score.ScoreFormatException
import app.pianomaster.score.ScoreImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import app.pianomaster.score.t

private enum class Tab(val route: String, private val zh: String, val icon: ImageVector) {
    HOME("home", "首页", Icons.Rounded.Home),
    LESSONS("lessons", "课程", Icons.Rounded.School),
    LIBRARY("library", "曲库", Icons.Rounded.LibraryMusic),
    FREE("free", "自由弹奏", Icons.Rounded.Piano),
    SETTINGS("settings", "设置", Icons.Rounded.Settings);

    val label get() = t(zh)
}

/** 页面的四种类型，决定带不带导航栏、怎么切换。 */
private enum class Kind {
    /** 五个栏目的首页。 */
    TAB,
    /** 从栏目里点进去、还在浏览的页面：宽屏上保留侧边栏。 */
    DETAIL,
    /** 要做完或关掉的事，整页盖上来。 */
    TASK,
    /** 弹琴的页面：整页盖上来，并隐藏状态栏。 */
    PLAY;

    fun hasBar(wide: Boolean) = this == TAB || this == DETAIL && wide

    companion object {
        fun of(route: String?) = when {
            route == null || Tab.entries.any { it.route == route } -> TAB
            route == "records" || route.startsWith("piece/") -> DETAIL
            listOf("lesson/", "stage/", "practice/", "reading", "connect").any(route::startsWith) -> PLAY
            else -> TASK
        }
    }
}

/** 页面到位时的减速：开头快，停得稳。 */
private val Arriving = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

@Composable
private fun isWide() = LocalConfiguration.current.screenWidthDp >= 600

@Composable
fun AppRoot(app: Container, incoming: Uri?, consumeIncoming: () -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val tab = Tab.entries.firstOrNull { it.route == route }
    val wide = isWide()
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
                        ?: throw ScoreFormatException(t("无法读取文件"))
                    done.add(app.library.import(bytes, name))
                } catch (e: ScoreFormatException) {
                    failed.add(t("{0}：{1}", name, t(e.message.orEmpty())))
                } catch (e: Exception) {
                    android.util.Log.e("Import", name, e)
                    failed.add(t("{0}：解析时出错（{1}）", name, e.javaClass.simpleName))
                }
            }
            failures = failed
            val course = done.lastOrNull { it.isCourse }
            if (course != null) {
                app.courses.selected.value = course.id
                nav.toTab(Tab.LESSONS); snackbar.showSnackbar(t("已导入课包“{0}”，共 {1} 课", t(course.title), course.measures))
            } else if (done.size == 1 && failed.isEmpty()) nav.navigate("piece/${done[0].id}")
            else if (done.isNotEmpty()) { nav.toTab(Tab.LIBRARY); snackbar.showSnackbar(t("已导入 {0} 首曲谱", done.size)) }
        }
    }

    // 系统文件选择器不认识 mscz 的类型，只能允许全部文件，由内容判断格式
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importAll(it) }
    val pick = { picker.launch(arrayOf("*/*")) }
    LaunchedEffect(incoming) { incoming?.let { consumeIncoming(); importAll(listOf(it)) } }

    // 识别好的曲谱：不打断练习，回到普通页面时再提示
    val arrived by app.mac.finished.collectAsStateWithLifecycle()
    LaunchedEffect(arrived, tab) {
        val item = arrived.firstNotNullOfOrNull { id -> app.library.items.value.firstOrNull { it.id == id } }
        if (item == null || tab == null || tab == Tab.LIBRARY) return@LaunchedEffect
        if (snackbar.showSnackbar(t("“{0}”识别好了", item.title), t("打开"), withDismissAction = true) == SnackbarResult.ActionPerformed) nav.navigate("piece/${item.id}")
        app.mac.finished.update { it - item.id }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val kind = Kind.of(route)
        HideStatusBar(kind == Kind.PLAY)
        // 导航栏垫在页面下面，位置不变；页面自己留出它的宽度（见 Frame）。只要还有带导航栏的页面看得见，它就在
        val visible by nav.visibleEntries.collectAsStateWithLifecycle()
        val thickness = remember { mutableStateOf(80.dp) }
        if (visible.any { Kind.of(it.destination.route).hasBar(wide) }) {
            val current = remember(entry) { nav.currentTab() }
            val density = LocalDensity.current
            Box(Modifier.fillMaxSize(), if (wide) Alignment.CenterStart else Alignment.BottomCenter) {
                if (wide) NavigationRail(
                    Modifier.windowInsetsPadding(steadyBars().only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)).onSizeChanged { thickness.value = with(density) { it.width.toDp() } },
                    containerColor = MaterialTheme.colorScheme.background, windowInsets = WindowInsets(0),
                ) {
                    Spacer(Modifier.height(12.dp))
                    Tab.entries.forEach { t ->
                        NavigationRailItem(selected = t == current, onClick = { nav.toTab(t) }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
                    }
                } else NavigationBar(
                    Modifier.windowInsetsPadding(steadyBars().only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).onSizeChanged { thickness.value = with(density) { it.height.toDp() } },
                    containerColor = MaterialTheme.colorScheme.background, windowInsets = WindowInsets(0),
                ) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(selected = t == current, onClick = { nav.toTab(t) }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
                    }
                }
            }
        }
        CompositionLocalProvider(LocalOpenConnect provides { if (route != "connect") nav.navigate("connect") }, LocalPages provides nav.visibleEntries) { Routes(app, nav, thickness, pick) }
        Box(Modifier.fillMaxSize().windowInsetsPadding(pageInsets(kind, wide, thickness.value)), Alignment.BottomCenter) { SnackbarHost(snackbar) }
    }
    if (failures.isNotEmpty()) AlertDialog(
        onDismissRequest = { failures = emptyList() },
        title = { Text(t("有 {0} 个文件没能导入", failures.size)) },
        text = { Text(failures.joinToString("\n\n")) },
        confirmButton = { TextButton({ failures = emptyList() }) { Text(t("知道了")) } },
    )
}

/** 看得见的页面，切换动画进行时不止一个。 */
private val LocalPages = staticCompositionLocalOf<StateFlow<List<NavBackStackEntry>>?> { null }

/** 页面切换停稳了没有。曲谱和 3D 手建起来费时间，等停稳了再建，免得动画停在半路。 */
@Composable
fun pageSettled(): Boolean {
    val pages = LocalPages.current ?: return true
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withTimeoutOrNull(1000) { pages.first { it.size <= 1 } }; settled = true }
    return settled
}

/** 状态栏、手势条和摄像头开孔的位置。状态栏收起时也照样留着，免得它一收，下面的页面跟着往上跳。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun steadyBars() = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)

@Composable
private fun pageInsets(kind: Kind, wide: Boolean, bar: Dp): WindowInsets = when {
    // 弹琴的页面占满顶部：状态栏已隐藏，小米平板的窗口控制条也不预留位置，只避开摄像头开孔
    kind == Kind.PLAY -> WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom).union(WindowInsets.displayCutout)
    !kind.hasBar(wide) -> steadyBars().union(WindowInsets.safeDrawing)
    // 键盘弹出时盖住底部导航栏，不用再给它留位置，所以取两者中大的
    else -> steadyBars().add(if (wide) WindowInsets(left = bar) else WindowInsets(bottom = bar)).union(WindowInsets.safeDrawing)
}

/** 页面的外框。带导航栏的页面底是透明的，露出下面的导航栏；其余页面用底色铺满，连导航栏一起盖住。 */
@Composable
private fun Frame(kind: Kind, bar: Dp, content: @Composable () -> Unit) {
    val wide = isWide()
    val inner = Modifier.fillMaxSize().windowInsetsPadding(pageInsets(kind, wide, bar))
    if (kind.hasBar(wide)) Box(inner) { content() }
    else Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, shadowElevation = 8.dp) { Box(inner) { content() } }
}

/** 弹琴的页面隐藏状态栏，把高度留给曲谱；从屏幕顶部下滑仍可临时调出。 */
@Composable
private fun HideStatusBar(hide: Boolean) {
    val window = LocalActivity.current?.window ?: return
    LaunchedEffect(window, hide) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hide) bars.hide(WindowInsetsCompat.Type.statusBars()) else bars.show(WindowInsetsCompat.Type.statusBars())
    }
}

@Composable
private fun Routes(app: Container, nav: NavHostController, bar: State<Dp>, pick: () -> Unit) {
    fun back() { if (!nav.popBackStack()) nav.navigate(Tab.HOME.route) }
    val piece: (String) -> Unit = { nav.navigate("piece/$it") }
    val lesson: (String) -> Unit = { nav.navigate("lesson/$it") }
    val start: (PlanItem) -> Unit = { i ->
        when (i.kind) {
            PlanItem.Kind.WARMUP -> nav.navigate("practice/${i.target}")
            PlanItem.Kind.REVIEW -> nav.navigate("lesson/${i.target}?review=true")
            PlanItem.Kind.LESSON -> lesson(i.target)
            PlanItem.Kind.PIECE -> piece(i.target)
            PlanItem.Kind.READING -> nav.navigate("reading?quick=true")
        }
    }
    fun NavGraphBuilder.page(route: String, arguments: List<NamedNavArgument> = emptyList(), content: @Composable (NavBackStackEntry) -> Unit) =
        composable(route, arguments) { e -> Frame(Kind.of(route), bar.value) { content(e) } }

    // 盖上来的页面不透明地整页推入、推出，下面的页面原地不动；不能用淡入淡出，3D 手势的画面不跟着变淡。
    // 带导航栏的页面之间先淡出再淡入，两页的字不叠在一起
    val wide = isWide()
    fun covers(e: NavBackStackEntry) = !Kind.of(e.destination.route).hasBar(wide)
    fun deeper(e: NavBackStackEntry) = Kind.of(e.destination.route) != Kind.TAB
    val gone = fadeOut(tween(80))
    val appear = fadeIn(tween(200, delayMillis = 80))
    NavHost(
        nav, startDestination = remember { if (app.settings.value.onboarded) Tab.HOME.route else "onboarding" }, Modifier.fillMaxSize(),
        enterTransition = {
            when {
                covers(targetState) -> slideInHorizontally(tween(350, easing = Arriving)) { it }
                deeper(targetState) && !covers(initialState) -> appear + slideInHorizontally(tween(300, easing = Arriving)) { it / 16 }
                else -> appear
            }
        },
        // 从盖着的页面直接去带导航栏的页面（比如上完课去看曲子）：盖着的那页马上移出屏幕，不和新页面叠在一起
        exitTransition = { if (covers(targetState)) ExitTransition.KeepUntilTransitionsFinished else if (covers(initialState)) slideOutHorizontally(snap()) { it } else gone },
        popEnterTransition = { if (covers(initialState)) EnterTransition.None else appear },
        popExitTransition = {
            when {
                covers(initialState) -> slideOutHorizontally(tween(250, easing = FastOutSlowInEasing)) { it }
                deeper(initialState) -> gone + slideOutHorizontally(tween(80)) { it / 32 }
                else -> gone
            }
        },
    ) {
        page("onboarding") {
            Onboarding(app) { first ->
                nav.navigate(Tab.HOME.route) { popUpTo("onboarding") { inclusive = true } }
                first?.let(lesson)
            }
        }
        page(Tab.HOME.route) { HomeScreen(app, start, piece, { nav.navigate("records") }, { nav.toTab(Tab.LIBRARY) }, { nav.toTab(Tab.LESSONS) }, pick) }
        page(Tab.LESSONS.route) { LessonsScreen(app, lesson, pick, { nav.navigate("course?id=$it") }) { nav.navigate("reading") } }
        page("course?id={id}", listOf(navArgument("id") { defaultValue = "" })) { CourseEditor(app, it.arguments?.getString("id").orEmpty(), ::back) }
        page(Tab.LIBRARY.route) { LibraryScreen(app, piece, pick) { nav.navigate("scan") } }
        page(Tab.FREE.route) { FreePlayScreen(app) }
        page(Tab.SETTINGS.route) { SettingsScreen(app) { nav.navigate("mac") } }
        page("records") { ProgressScreen(app, ::back) }
        page("mac") { MacScreen(app, ::back) }
        page("scan") { ScanScreen(app, ::back, { nav.navigate("mac") }) { nav.popBackStack(); nav.toTab(Tab.LIBRARY) } }
        page("connect") { ConnectScreen(app, ::back) }
        page("piece/{id}") { e ->
            val id = e.arguments?.getString("id").orEmpty()
            PieceScreen(app, id, ::back, { nav.navigate("stage/$id/$it") }) { nav.navigate("practice/$id") }
        }
        page("stage/{id}/{stage}") { e ->
            val id = e.arguments?.getString("id").orEmpty()
            StagePlayer(app, id, e.arguments?.getString("stage").orEmpty(), ::back) { next -> nav.navigate("stage/$id/$next") { popUpTo("piece/{id}") } }
        }
        page("practice/{id}") { PracticeRoute(app, it.arguments?.getString("id").orEmpty(), ::back) }
        page("lesson/{id}?review={review}", listOf(navArgument("review") { defaultValue = false; type = NavType.BoolType })) { e ->
            LessonPlayer(app, e.arguments?.getString("id").orEmpty(), e.arguments?.getBoolean("review") == true, ::back, { p -> nav.popBackStack(); piece(p) }) { next ->
                nav.popBackStack(); lesson(next)
            }
        }
        page("reading?quick={quick}", listOf(navArgument("quick") { defaultValue = false; type = NavType.BoolType })) { ReadingTrainer(app, it.arguments?.getBoolean("quick") == true, ::back) }
    }
}

/** 现在在哪个栏目里。首页垫在最底下，上面最多还有一个别的栏目。 */
private fun NavHostController.currentTab(): Tab? = Tab.entries.lastOrNull { t -> runCatching { getBackStackEntry(t.route) }.isSuccess }

/** 切到一个栏目的首页；已经在这个栏目里就退回它的首页。 */
private fun NavHostController.toTab(tab: Tab) {
    val current = currentTab()
    // 先退出栏目里打开的页面，下次切回来看到的是栏目首页
    if (current != null) popBackStack(current.route, inclusive = false)
    if (tab != current) navigate(tab.route) {
        popUpTo(Tab.HOME.route) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun fileName(context: Context, uri: Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: t("曲谱")

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (out.size() < max) { val n = read(buf); if (n < 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}
