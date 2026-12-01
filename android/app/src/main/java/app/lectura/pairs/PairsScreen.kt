package app.lectura.pairs

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lectura.LecturaApp
import app.lectura.data.SavedWord
import app.lectura.playback.speakEs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What a finished game shows. */
data class PairsResult(
    val mode: PairsMode,
    val matched: Int,
    val mistakes: Int,
    val best: Int,
    val record: Boolean,
    val missed: List<PairItem>,
    /** false — ended with «Назад» before the time ran out. */
    val timeUp: Boolean,
)

class PairsViewModel(private val app: LecturaApp) : ViewModel() {
    /** Words a game can take (null — still loading). */
    var words by mutableStateOf<List<SavedWord>?>(null)
        private set
    var mode by mutableStateOf(PairsMode.of(app.prefs.pairsMode))
        private set
    var speak by mutableStateOf(app.prefs.pairsSpeak)
        private set
    var state by mutableStateOf<PairsState?>(null)
        private set
    /** The two cells of a wrong match, red for a moment. */
    var wrong by mutableStateOf<List<Pick>>(emptyList())
        private set
    var result by mutableStateOf<PairsResult?>(null)
        private set
    var sending by mutableStateOf(false)
        private set
    var sent by mutableStateOf(false)
        private set

    private var game: PairsGame? = null
    private var loop: Job? = null
    private var wrongJob: Job? = null
    private var paused = false

    val playing: Boolean get() = state?.over == false

    init {
        viewModelScope.launch { words = PairsDeck.eligible(app.db.words().allOnce()) }
    }

    fun best(m: PairsMode) = app.prefs.pairsBest(m.key)

    fun chooseMode(m: PairsMode) {
        mode = m
        app.prefs.pairsMode = m.key
    }

    fun chooseSpeak(v: Boolean) {
        speak = v
        app.prefs.pairsSpeak = v
    }

    fun start() {
        val all = words ?: return
        if (all.size < PairsDeck.MIN_WORDS) return
        val g = PairsGame(all, mode)
        game = g
        state = g.state
        result = null
        sent = false
        wrong = emptyList()
        paused = false
        loop?.cancel()
        loop = viewModelScope.launch {
            var last = SystemClock.elapsedRealtime()
            while (isActive && !g.state.over) {
                delay(TICK_MS)
                val t = SystemClock.elapsedRealtime()
                if (!paused) g.tick(t - last)
                last = t
                state = g.state
            }
            finish(g)
        }
    }

    fun tap(side: Side, index: Int) {
        val g = game ?: return
        val before = g.state
        val item = (if (side == Side.ES) before.left else before.right).getOrNull(index)
        val r = g.tap(side, index)
        if (r != TapResult.NONE) wrong = emptyList() // the red marks are by position: a new tap makes them stale
        when (r) {
            TapResult.NONE -> return
            TapResult.SELECT -> if (mode == PairsMode.AUDIO && side == Side.ES && item != null) say(item)
            TapResult.MATCH -> if (item != null && (speak || (mode == PairsMode.AUDIO && side == Side.ES))) say(item)
            TapResult.MISS -> {
                if (mode == PairsMode.AUDIO && side == Side.ES && item != null) say(item)
                wrong = listOfNotNull(before.selected, Pick(side, index))
                wrongJob?.cancel()
                wrongJob = viewModelScope.launch {
                    delay(WRONG_MS)
                    wrong = emptyList()
                }
            }
        }
        state = g.state
    }

    private fun say(item: PairItem) = speakEs(item.es, item.card.ref)

    /** Back pressed during a game: it ends with what was matched so far. */
    fun quit() {
        game?.finish()
        state = game?.state
    }

    fun pause() { paused = true }
    fun resume() { paused = false }

    /** Back to the mode choice. */
    fun toSetup() {
        result = null
        state = null
        game = null
    }

    private fun finish(g: PairsGame) {
        val s = g.state
        val best = app.prefs.pairsBest(g.mode.key)
        val record = s.matched > best
        if (record) app.prefs.setPairsBest(g.mode.key, s.matched)
        result = PairsResult(g.mode, s.matched, s.mistakes, maxOf(best, s.matched), record, g.missed.values.toList(), s.remainingMs <= 0)
    }

    /** The missed words go back into regular review, as a mistake in extra practice does. */
    fun sendMissed() {
        val missed = result?.missed ?: return
        if (sending || sent) return
        sending = true
        viewModelScope.launch {
            runCatching {
                for (p in missed) {
                    val w = app.db.words().byKey(p.card.key) ?: continue
                    app.userData.recordPractice(w, correct = false)
                }
            }
            sending = false
            sent = true
        }
    }

    override fun onCleared() {
        app.player.stopSpeech()
    }

    companion object {
        private const val TICK_MS = 100L
        private const val WRONG_MS = 450L
    }
}

/** «Пары на время»: opened from the review tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairsScreen(onBack: () -> Unit) {
    val app = LecturaApp.instance
    val vm: PairsViewModel = viewModel { PairsViewModel(app) }
    DisposableEffect(Unit) { onDispose { app.player.stopSpeech() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.resume() }
    BackHandler(enabled = vm.playing) { vm.quit() }
    BackHandler(enabled = !vm.playing && vm.result != null) { vm.toSetup() }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Пары на время") },
                navigationIcon = {
                    IconButton(onClick = {
                        when {
                            vm.playing -> vm.quit()
                            vm.result != null -> vm.toSetup()
                            else -> onBack()
                        }
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp)) {
            val result = vm.result
            val state = vm.state
            when {
                result != null -> ResultView(vm, result)
                state != null -> GameView(vm, state)
                else -> SetupView(vm)
            }
        }
    }
}

@Composable
private fun SetupView(vm: PairsViewModel) {
    val words = vm.words ?: return
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp)) {
                Text(
                    "Слева испанские слова, справа переводы: соберите как можно больше пар, пока идёт время. " +
                        "С каждыми ${PairsGame.GROW_EVERY} парами строк становится больше.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Ошибка — минус ${PairsGame.MISS_PENALTY_MS / 1000} с, ${PairsGame.STREAK} пар подряд без ошибок — " +
                        "плюс ${PairsGame.STREAK_BONUS_MS / 1000} с. Это разминка: расписание повторений не меняется, " +
                        "слова с ошибками в конце можно отправить в повторение.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text("Режим", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PairsMode.entries.forEach { m ->
                        FilterChip(
                            selected = vm.mode == m,
                            onClick = { vm.chooseMode(m) },
                            label = { Text("${m.label} · ${m.seconds / 60}:${"%02d".format(m.seconds % 60)}") },
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                Text(
                    when (vm.mode) {
                        PairsMode.TEXT -> "Узнать слово глазами — быстро."
                        PairsMode.AUDIO -> "Слева кнопки с динамиком: нажмите — услышите слово, найдите его перевод. " +
                            "Понимать речь на слух."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (vm.mode == PairsMode.TEXT) {
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.chooseSpeak(!vm.speak) }.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Произносить слово собранной пары", Modifier.weight(1f))
                        Switch(checked = vm.speak, onCheckedChange = vm::chooseSpeak)
                    }
                }
                val best = vm.best(vm.mode)
                if (best > 0) Text("Рекорд: $best", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                Spacer(Modifier.height(16.dp))
                if (words.size < PairsDeck.MIN_WORDS) {
                    Text(
                        "Нужно хотя бы ${PairsDeck.MIN_WORDS} сохранённых слов, сейчас ${words.size}.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = vm::start,
                    enabled = words.size >= PairsDeck.MIN_WORDS,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Начать") }
            }
        }
    }
}

@Composable
private fun GameView(vm: PairsViewModel, s: PairsState) {
    val total = vm.mode.seconds * 1000f
    val secs = ((s.remainingMs + 999) / 1000).toInt()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "%d:%02d".format(secs / 60, secs % 60),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (secs <= 10) MaterialTheme.colorScheme.error else Color.Unspecified,
            modifier = Modifier.weight(1f),
        )
        Text("Пар: ${s.matched}", style = MaterialTheme.typography.titleMedium)
        Text(
            "Ошибок: ${s.mistakes}",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
    LinearProgressIndicator(
        progress = { (s.remainingMs / total).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(6.dp),
    )
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BoardColumn(vm, s, Side.ES, s.left)
        BoardColumn(vm, s, Side.RU, s.right)
    }
    val last = s.last
    Text(
        if (last != null) "${last.es} — ${last.card.ru}" else " ",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BoardColumn(
    vm: PairsViewModel,
    s: PairsState,
    side: Side,
    items: List<PairItem?>,
) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { i, item ->
            val pick = Pick(side, i)
            Cell(
                item = item,
                side = side,
                audio = vm.mode == PairsMode.AUDIO,
                selected = s.selected == pick,
                wrong = pick in vm.wrong,
                onClick = { vm.tap(side, i) },
            )
        }
    }
}

@Composable
private fun Cell(item: PairItem?, side: Side, audio: Boolean, selected: Boolean, wrong: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        when {
            item == null -> Color.Transparent
            wrong -> scheme.errorContainer
            selected -> scheme.primaryContainer
            else -> scheme.surfaceVariant
        },
        label = "cell",
    )
    val shape = RoundedCornerShape(14.dp)
    if (item == null) {
        Spacer(Modifier.fillMaxWidth().height(CELL_HEIGHT))
        return
    }
    Surface(onClick = onClick, shape = shape, color = bg, modifier = Modifier.fillMaxWidth().height(CELL_HEIGHT)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            if (side == Side.ES && audio) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, "Послушать", tint = if (selected) scheme.primary else scheme.onSurfaceVariant)
            } else {
                Text(
                    if (side == Side.ES) item.es else item.ru,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val CELL_HEIGHT = 56.dp

@Composable
private fun ResultView(vm: PairsViewModel, r: PairsResult) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 16.dp)) {
        Text(if (r.record) "Новый рекорд! 🎉" else if (r.timeUp) "Время вышло ⏱" else "Игра окончена", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text("Пар: ${r.matched}", style = MaterialTheme.typography.titleLarge)
        Text("Ошибок: ${r.mistakes}", style = MaterialTheme.typography.titleMedium)
        Text("Рекорд (${r.mode.label.lowercase()}): ${r.best}", style = MaterialTheme.typography.titleMedium)
        if (r.missed.isNotEmpty()) {
            Card(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("С ошибками", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 8.dp))
                    r.missed.forEach { p ->
                        Row(Modifier.fillMaxWidth().clickable { speakEs(p.es, p.card.ref) }.padding(vertical = 4.dp)) {
                            Text(p.es, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(p.card.ru, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (vm.sent) {
                        Text("Отправлены в повторение", color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        OutlinedButton(
                            onClick = vm::sendMissed,
                            enabled = !vm.sending,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        ) { Text("В повторение (${r.missed.size})") }
                    }
                }
            }
        }
        Button(onClick = vm::start, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(56.dp)) {
            Text("Ещё раз", style = MaterialTheme.typography.titleMedium)
        }
        OutlinedButton(onClick = vm::toSetup, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("Режим и настройки")
        }
    }
}
