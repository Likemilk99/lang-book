package app.lectura

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.annotation.StringRes
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.lectura.ui.BookStatsScreen
import app.lectura.ui.AboutTrainScreen
import app.lectura.ui.HomeScreen
import app.lectura.ui.LessonsScreen
import app.lectura.ui.ListenScreen
import app.lectura.ui.LiveChatScreen
import app.lectura.ui.MyPhrasesScreen
import app.lectura.ui.PhraseThemeScreen
import app.lectura.ui.PhraseTrainScreen
import app.lectura.ui.PhrasebookScreen
import app.lectura.ui.ScenarioScreen
import app.lectura.ui.ScenarioStepScreen
import app.lectura.ui.SettingsScreen
import app.lectura.ui.LibraryScreen
import app.lectura.ui.ProgressScreen
import app.lectura.ui.QuestionsScreen
import app.lectura.ui.ShadowingScreen
import app.lectura.ui.TalkScreen
import app.lectura.ui.TimeStatsScreen
import app.lectura.ui.ReaderScreen
import app.lectura.pairs.PairsScreen
import app.lectura.ui.ReviewScreen
import app.lectura.ui.VocabScreen
import app.lectura.ui.grammar.GrammarPracticeScreen
import app.lectura.ui.grammar.GrammarScreen
import app.lectura.ui.grammar.GrammarTopicScreen

private data class Tab(val route: String, @StringRes val label: Int, val icon: ImageVector)

// Библиотека и грамматика — разделы главной (с кнопкой «Назад»), а не вкладки.
private val tabs = listOf(
    Tab("home", R.string.tab_home, Icons.Filled.Home),
    Tab("talk", R.string.tab_talk, Icons.Filled.RecordVoiceOver),
    Tab("review", R.string.tab_review, Icons.Filled.School),
    Tab("vocab", R.string.tab_vocab, Icons.Filled.Style),
    Tab("stats", R.string.tab_stats, Icons.Filled.BarChart),
)

/** Переход на вкладку: без накопления стека, с сохранением состояния вкладок. */
private fun NavHostController.openTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

/** Маршрут из плана «Сегодня» и плиток главной: вкладка или обычный экран поверх. */
private fun NavHostController.openRoute(route: String) =
    if (tabs.any { it.route == route }) openTab(route) else navigate(route)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        LecturaApp.createNotificationChannels(this) // channel names follow the interface language
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent { LecturaTheme { AppNav() } }
    }

    override fun onResume() {
        super.onResume()
        // Opened or back from another app: take what was done in the web version, send the fresh state.
        LecturaApp.instance.progressSync.request()
        LecturaApp.instance.studyTimer.onResume()
    }

    override fun onPause() {
        LecturaApp.instance.studyTimer.onPause()
        super.onPause()
    }

    // Any touch or key means the learner is here: the study time keeps counting (StudyTimer.IDLE_MS).
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        LecturaApp.instance.studyTimer.onInteraction()
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        LecturaApp.instance.studyTimer.onInteraction()
        return super.dispatchKeyEvent(event)
    }
}

@Composable
fun LecturaTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun AppNav() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    // Сколько слов ждёт повторения — бейдж на вкладке; пересчитываем при каждой смене экрана.
    val now = remember(route) { System.currentTimeMillis() }
    val due by LecturaApp.instance.db.words().dueCount(now).collectAsState(initial = 0)
    LaunchedEffect(route) { LecturaApp.instance.studyTimer.onRoute(route) }
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (tabs.any { it.route == route }) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = route == tab.route,
                            onClick = { nav.openTab(tab.route) },
                            icon = {
                                if (tab.route == "review" && due > 0) {
                                    BadgedBox(badge = { Badge { Text(if (due > 99) "99+" else "$due") } }) { Icon(tab.icon, null) }
                                } else {
                                    Icon(tab.icon, null)
                                }
                            },
                            label = { Text(stringResource(tab.label)) },
                        )
                    }
                }
            }
        },
    ) { pad ->
        NavHost(nav, startDestination = "home", modifier = Modifier.padding(pad)) {
            composable("home") {
                HomeScreen(onRoute = { nav.openRoute(it) }, onProgress = { nav.navigate("progress") })
            }
            composable("talk") { TalkScreen(onRoute = { nav.openRoute(it) }) }
            composable("lessons") { LessonsScreen(onBack = { nav.popBackStack() }) }
            composable("listen") { ListenScreen(onBack = { nav.popBackStack() }) }
            composable("chat") { LiveChatScreen(onBack = { nav.popBackStack() }) }
            composable("mine") { MyPhrasesScreen(onBack = { nav.popBackStack() }, onTrain = { nav.navigate("mine/train") }) }
            composable("mine/train") { AboutTrainScreen(onBack = { nav.popBackStack() }) }
            composable("scenario/{id}") { e ->
                val id = e.arguments?.getString("id").orEmpty()
                ScenarioScreen(id, onBack = { nav.popBackStack() }, onStep = { nav.navigate("scenario/$id/${it.key}") })
            }
            composable("scenario/{id}/{step}") { e ->
                ScenarioStepScreen(
                    e.arguments?.getString("id").orEmpty(),
                    e.arguments?.getString("step").orEmpty(),
                    onBack = { nav.popBackStack() },
                )
            }
            composable("phrasebook/{level}") { e ->
                val level = e.arguments?.getString("level").orEmpty()
                PhrasebookScreen(level, onBack = { nav.popBackStack() }, onTheme = { nav.navigate("phrasebook/$level/$it") })
            }
            composable("phrasebook/{level}/{theme}") { e ->
                val level = e.arguments?.getString("level").orEmpty()
                val theme = e.arguments?.getString("theme").orEmpty()
                PhraseThemeScreen(
                    level, theme,
                    onBack = { nav.popBackStack() },
                    onTrain = { nav.navigate("phrasebook/$level/$theme/train") },
                )
            }
            composable("phrasebook/{level}/{theme}/train") { e ->
                PhraseTrainScreen(
                    e.arguments?.getString("level").orEmpty(),
                    e.arguments?.getString("theme").orEmpty(),
                    onBack = { nav.popBackStack() },
                )
            }
            composable("library") {
                LibraryScreen(
                    onOpen = { nav.navigate("reader/$it") },
                    onBack = { nav.popBackStack() },
                    onBookStats = { nav.navigate("bookstats/$it") },
                )
            }
            composable("progress") { ProgressScreen(onBack = { nav.popBackStack() }) }
            composable("stats") { TimeStatsScreen() }
            composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
            composable("bookstats/{id}") { e ->
                val id = e.arguments?.getString("id").orEmpty()
                val scope = rememberCoroutineScope()
                BookStatsScreen(
                    bookId = id,
                    onBack = { nav.popBackStack() },
                    onOpenChapter = { ch ->
                        scope.launch {
                            val app = LecturaApp.instance
                            val b = app.books.load(id)
                            app.player.open(b, ch, 0)
                            app.player.seekChapter(ch)
                            nav.navigate("reader/$id")
                        }
                    },
                )
            }
            composable("reader/{id}") { e ->
                ReaderScreen(
                    bookId = e.arguments?.getString("id").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onNavigate = { nav.navigate(it) },
                )
            }
            composable("questions/{id}/{ch}") { e ->
                QuestionsScreen(
                    bookId = e.arguments?.getString("id").orEmpty(),
                    chapter = e.arguments?.getString("ch")?.toIntOrNull() ?: 0,
                    onBack = { nav.popBackStack() },
                )
            }
            composable("speak/{id}/{ch}/{mode}") { e ->
                ShadowingScreen(
                    bookId = e.arguments?.getString("id").orEmpty(),
                    chapter = e.arguments?.getString("ch")?.toIntOrNull() ?: 0,
                    mode = e.arguments?.getString("mode") ?: "shadow",
                    onBack = { nav.popBackStack() },
                )
            }
            composable("vocab") { VocabScreen(onReview = { nav.openTab("review") }) }
            composable("grammar") {
                GrammarScreen(onTopic = { nav.navigate("grammar/$it") }, onBack = { nav.popBackStack() })
            }
            composable("grammar/{id}") { e ->
                val id = e.arguments?.getString("id").orEmpty()
                GrammarTopicScreen(
                    id,
                    onBack = { nav.popBackStack() },
                    onPractice = { nav.navigate("grammar/$id/practice") },
                    onOpenTopic = { nav.navigate("grammar/$it") },
                )
            }
            composable("grammar/{id}/practice") { e ->
                GrammarPracticeScreen(e.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
            }
            composable("review") { ReviewScreen(onPairs = { nav.navigate("pairs") }) }
            composable("pairs") { PairsScreen(onBack = { nav.popBackStack() }) }
        }
    }
}
