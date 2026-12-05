package app.lectura.ui

import app.lectura.R
import androidx.compose.ui.res.stringResource
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectura.LecturaApp
import app.lectura.data.BookInfo
import app.lectura.data.BookStat
import app.lectura.data.BookStats
import app.lectura.data.Difficulty
import app.lectura.data.ProgressService
import app.lectura.data.TextCoverage
import app.lectura.data.vocabIndex
import app.lectura.model.CURRICULUM_LEVELS
import app.lectura.model.Tags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(onOpen: (String) -> Unit, onBack: () -> Unit, onBookStats: (String) -> Unit = {}) {
    val app = LecturaApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val books by app.books.books.collectAsStateWithLifecycle()
    val progress by app.db.progress().all().collectAsState(initial = emptyList())
    val words by app.db.words().all().collectAsState(initial = emptyList())
    val activity by app.db.activity().all().collectAsState(initial = emptyList())
    var toDelete by remember { mutableStateOf<BookInfo?>(null) }
    var showData by remember { mutableStateOf(false) }
    var showTopics by remember { mutableStateOf(false) }
    var levels by rememberSaveable { mutableStateOf(setOf<String>()) }
    var tags by rememberSaveable { mutableStateOf(setOf<String>()) }
    var kind by rememberSaveable { mutableStateOf("all") }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { scope.launch { app.books.refresh() } }

    // Статистика всех книг (книги кэшируются в репозитории, расчёт — в фоне).
    val stats by produceState(emptyMap<String, BookStat>(), books, words, activity, progress) {
        value = withContext(Dispatchers.Default) {
            books.mapNotNull { info ->
                runCatching {
                    val b = app.books.load(info.id)
                    info.id to BookStats.compute(b, words, activity, progress.firstOrNull { it.bookId == info.id })
                }.getOrNull()
            }.toMap()
        }
    }

    // Сколько слов каждой книги вы, скорее всего, знаете → метка сложности.
    val coverage by produceState(emptyMap<String, Int>(), books, words) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val covered = ProgressService.compute().coveredLevel
                val below = if (covered == null) emptyList() else CURRICULUM_LEVELS.takeWhile { it != covered } + covered
                val known = TextCoverage.knownLemmas(vocabIndex(words), app.curriculum.vocab(), below)
                books.associate { it.id to TextCoverage.percent(app.books.load(it.id), known) }
            }.getOrDefault(emptyMap())
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { app.books.import(uri) }
                .onSuccess { Toast.makeText(ctx, ctx.getString(R.string.book_added, it), Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(ctx, ctx.getString(R.string.book_failed, it.message ?: it.toString()), Toast.LENGTH_LONG).show() }
        }
    }

    // Фильтр: уровни — любой из выбранных; темы — внутри группы «или», между группами «и».
    val shown = books.filter { b ->
        (kind == "all" || (kind == "original") == b.isOriginal) &&
            (levels.isEmpty() || b.level in levels) &&
            tags.groupBy { Tags.groupOf(it)?.title }.all { (_, group) -> group.any { it in b.tags } }
    }
    val presentLevels = Tags.levels.filter { l -> books.any { it.level == l } }
    val presentTags = books.flatMap { it.tags }.toSet()

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.book_library)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = { showData = true }) { Icon(Icons.Filled.Storage, stringResource(R.string.book_data_backup)) }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { importer.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(stringResource(R.string.book_import)) },
            )
        },
    ) { pad ->
        if (books.isEmpty()) {
            Column(Modifier.padding(pad).padding(24.dp)) {
                Text(stringResource(R.string.book_empty_title), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.book_empty_hint))
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Рекомендации: книги в «зоне роста» (90–97% знакомых слов), которые ещё не пройдены.
            val recommended = books.filter { b ->
                val c = coverage[b.id] ?: return@filter false
                c in 90..97 && (stats[b.id]?.overallPct ?: 0) < 90
            }.sortedByDescending { coverage[it.id] }.take(2)
            if (recommended.isNotEmpty() && tags.isEmpty() && levels.isEmpty() && kind == "all") {
                item { Text(stringResource(R.string.book_recommended), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
                items(recommended, key = { "rec-" + it.id }) { b ->
                    BookCard(
                        b, stats[b.id], progress.firstOrNull { it.bookId == b.id }?.chapter, coverage[b.id],
                        versions = books.filter { it.workId.isNotBlank() && it.workId == b.workId && it.id != b.id },
                        onOpen = { onOpen(b.id) }, onOpenOther = onOpen,
                        onStats = { onBookStats(b.id) }, onLongClick = { toDelete = b },
                    )
                }
                item { Text(stringResource(R.string.book_all_books), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
                    items(listOf("all" to R.string.book_kind_all, "adapted" to R.string.book_kind_adapted, "original" to R.string.book_kind_original)) { (k, label) ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(stringResource(label)) })
                    }
                }
            }
            item {
                // Уровни + кнопка «Темы»
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = tags.isNotEmpty(),
                            onClick = { showTopics = true },
                            leadingIcon = { Icon(Icons.Filled.FilterList, null) },
                            label = { Text(if (tags.isEmpty()) stringResource(R.string.book_topics) else stringResource(R.string.book_topics_n, tags.size)) },
                        )
                    }
                    items(presentLevels) { l ->
                        FilterChip(
                            selected = l in levels,
                            onClick = { levels = if (l in levels) levels - l else levels + l },
                            label = { Text(l) },
                        )
                    }
                }
                if (tags.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        tags.forEach { t ->
                            InputChip(selected = true, onClick = { tags = tags - t }, label = { Text("${Tags.label(t)} ✕") })
                        }
                        TextButton(onClick = { tags = emptySet() }) { Text(stringResource(R.string.book_reset)) }
                    }
                }
            }
            if (shown.isEmpty()) item {
                Text(stringResource(R.string.book_no_match), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(shown, key = { it.id }) { b ->
                BookCard(
                    b, stats[b.id], progress.firstOrNull { it.bookId == b.id }?.chapter, coverage[b.id],
                    versions = books.filter { it.workId.isNotBlank() && it.workId == b.workId && it.id != b.id },
                    onOpen = { onOpen(b.id) },
                    onOpenOther = onOpen,
                    onStats = { onBookStats(b.id) },
                    onLongClick = { toDelete = b },
                )
            }
        }
    }

    if (showTopics) {
        ModalBottomSheet(
            onDismissRequest = { showTopics = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.book_topics), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    if (tags.isNotEmpty()) TextButton(onClick = { tags = emptySet() }) { Text(stringResource(R.string.book_reset)) }
                }
                Tags.groups.forEach { g ->
                    // Показываем только теги, которые есть хотя бы у одной книги.
                    val available = g.tags.filter { it.id in presentTags }
                    if (available.isEmpty()) return@forEach
                    Text(g.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        available.forEach { t ->
                            val n = books.count { t.id in it.tags }
                            FilterChip(
                                selected = t.id in tags,
                                onClick = { tags = if (t.id in tags) tags - t.id else tags + t.id },
                                label = { Text("${t.label} · $n") },
                            )
                        }
                    }
                }
                if (presentTags.isEmpty()) Text(stringResource(R.string.book_no_tags))
                Text(
                    stringResource(R.string.book_topics_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }

    if (showData) DataDialog(onDismiss = { showData = false })

    toDelete?.let { b ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.book_delete_title, b.title)) },
            text = { Text(stringResource(R.string.book_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    scope.launch {
                        app.books.delete(b)
                        app.db.progress().delete(b.id)
                    }
                }) { Text(stringResource(R.string.book_delete)) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.book_cancel)) } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun BookCard(
    b: BookInfo,
    st: BookStat?,
    chapter: Int?,
    coverage: Int?,
    versions: List<BookInfo>,
    onOpen: () -> Unit,
    onOpenOther: (String) -> Unit,
    onStats: () -> Unit,
    onLongClick: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = onLongClick)) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(b.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    val meta = listOf(
                        stringResource(if (b.isOriginal) R.string.book_original else R.string.book_adapted),
                        b.author, b.level, stringResource(R.string.book_chapters_short, b.chapters),
                    ).filter { it.isNotBlank() }
                    Text(meta.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                    if (coverage != null) {
                        val d = Difficulty.of(coverage)
                        Text(
                            stringResource(R.string.book_coverage, d.emoji, stringResource(d.label), coverage),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                IconButton(onClick = onStats) { Icon(Icons.Filled.BarChart, stringResource(R.string.book_stats)) }
            }
            if (b.tags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp, end = 12.dp)) {
                    b.tags.take(5).forEach { t ->
                        AssistChip(onClick = {}, label = { Text(Tags.label(t), style = MaterialTheme.typography.labelSmall) }, modifier = Modifier.height(28.dp))
                    }
                }
            }
            if (versions.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(top = 4.dp, end = 12.dp),
                ) {
                    Text(stringResource(R.string.book_other_versions), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
                    versions.sortedBy { if (it.isOriginal) "Z" else it.level }.forEach { v ->
                        AssistChip(
                            onClick = { onOpenOther(v.id) },
                            label = { Text(if (v.isOriginal) stringResource(R.string.book_original) else v.level, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.height(28.dp),
                        )
                    }
                }
            }
            if (st != null) {
                Spacer(Modifier.height(8.dp))
                Column(Modifier.padding(end = 12.dp)) {
                    LinearProgressIndicator(progress = { st.overallPct / 100f }, modifier = Modifier.fillMaxWidth())
                    Text(
                        if (chapter != null) stringResource(R.string.book_progress_now, st.overallPct, chapter + 1)
                        else stringResource(R.string.book_progress, st.overallPct),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        stringResource(R.string.book_card_stats, st.chaptersRead, st.chapters.size, st.vocabPct, st.exercisesDone, st.exercisesTotal),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
