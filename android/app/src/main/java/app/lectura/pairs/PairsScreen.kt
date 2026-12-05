package app.lectura.pairs

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.lectura.LecturaApp
import app.lectura.R
import app.lectura.data.SavedWord
import app.lectura.playback.speakEs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What a finished game shows. */
data class PairsResult(
    val mode: PairsMode,
    val points: Int,
    val matched: Int,
    val mistakes: Int,
    /** Rounds fully done. */
    val roundsDone: Int,
    val rounds: Int,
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

    val playing: Boolean get() = state?.let { !it.over } == true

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
        val g = PairsGame.create(all, mode, recent = app.prefs.pairsRecent)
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

    fun roundSize(round: Int) = game?.roundSize(round) ?: 0

    fun nextRound() {
        val g = game ?: return
        g.nextRound()
        wrong = emptyList()
        state = g.state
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
        val record = s.points > best
        if (record) app.prefs.setPairsBest(g.mode.key, s.points)
        rememberClean(g)
        val roundsDone = if (s.won) s.rounds else s.round
        result = PairsResult(
            g.mode, s.points, s.matched, s.mistakes, roundsDone, s.rounds, maxOf(best, s.points), record,
            g.missed.values.toList(), timeUp = s.remainingMs <= 0,
        )
    }

    /** Words matched without a mistake wait a day before the next games take them; missed ones come back first. */
    private fun rememberClean(g: PairsGame) {
        val now = System.currentTimeMillis()
        val recent = app.prefs.pairsRecent.filterValues { it > now - PairsDeck.RECENT_MS }.toMutableMap()
        g.matchedKeys.filter { it !in g.missed }.forEach { recent[it] = now }
        g.missed.keys.forEach { recent.remove(it) }
        app.prefs.pairsRecent = recent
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
                title = { Text(stringResource(R.string.pairs_title)) },
                navigationIcon = {
                    IconButton(onClick = {
                        when {
                            vm.playing -> vm.quit()
                            vm.result != null -> vm.toSetup()
                            else -> onBack()
                        }
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).navigationBarsPadding().padding(16.dp)) {
            val result = vm.result
            val state = vm.state
            when {
                result != null -> ResultView(vm, result)
                state != null && state.phase == Phase.BREAK -> BreakView(vm, state)
                state != null -> GameView(vm, state)
                else -> SetupView(vm)
            }
        }
    }
}

private fun clock(ms: Long): String {
    val secs = ((ms + 999) / 1000).toInt()
    return "%d:%02d".format(secs / 60, secs % 60)
}

@Composable
private fun SetupView(vm: PairsViewModel) {
    val words = vm.words ?: return
    val sizes = PairsDeck.ROUND_SIZES
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp)) {
                Text(
                    stringResource(R.string.pairs_setup_intro, sizes.size, sizes.joinToString(", ")),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(
                        R.string.pairs_setup_rules,
                        (PairsGame.MISS_PENALTY_MS / 1000).toInt(),
                        PairsGame.STREAK,
                        (PairsGame.STREAK_BONUS_MS / 1000).toInt(),
                        PairsGame.POINTS_PER_PAIR,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.pairs_mode), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PairsMode.entries.forEach { m ->
                        FilterChip(
                            selected = vm.mode == m,
                            onClick = { vm.chooseMode(m) },
                            label = { Text(stringResource(m.label)) },
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                Text(
                    stringResource(
                        when (vm.mode) {
                            PairsMode.TEXT -> R.string.pairs_hint_text
                            PairsMode.AUDIO -> R.string.pairs_hint_audio
                        },
                    ) + " " + stringResource(
                        R.string.pairs_round_times,
                        vm.mode.roundSeconds.joinToString(" · ") { clock(it * 1000L) },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (vm.mode == PairsMode.TEXT) {
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.chooseSpeak(!vm.speak) }.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.pairs_speak_matched), Modifier.weight(1f))
                        Switch(checked = vm.speak, onCheckedChange = vm::chooseSpeak)
                    }
                }
                val best = vm.best(vm.mode)
                if (best > 0) Text(stringResource(R.string.pairs_best, best), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                Spacer(Modifier.height(16.dp))
                if (words.size < PairsDeck.MIN_WORDS) {
                    Text(
                        stringResource(R.string.pairs_need_words, PairsDeck.MIN_WORDS, words.size),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = vm::start,
                    enabled = words.size >= PairsDeck.MIN_WORDS,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text(stringResource(R.string.pairs_start)) }
            }
        }
    }
}

@Composable
private fun ColumnScope.GameView(vm: PairsViewModel, s: PairsState) {
    val secs = ((s.remainingMs + 999) / 1000).toInt()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                clock(s.remainingMs),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (secs <= 10) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
            Text(
                stringResource(R.string.pairs_round_of, s.round + 1, s.rounds),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(stringResource(R.string.pairs_pairs_count, s.roundMatched, s.roundSize), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.pairs_mistakes, s.mistakes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    LinearProgressIndicator(
        progress = { (s.remainingMs.toFloat() / s.roundMs).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(6.dp),
    )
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
    // The board sits at the bottom, in reach of the thumb on a big phone.
    Spacer(Modifier.weight(1f))
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BoardColumn(vm, s, Side.ES, s.left)
        BoardColumn(vm, s, Side.RU, s.right)
    }
}

@Composable
private fun RowScope.BoardColumn(vm: PairsViewModel, s: PairsState, side: Side, items: List<PairItem?>) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { i, item ->
            val pick = Pick(side, i)
            if (item == null) {
                Spacer(Modifier.fillMaxWidth().height(CELL_HEIGHT))
            } else {
                // Keyed by the pair: a new word in this row is a new cell, so it plays its appearing.
                key(item.id) {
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
    }
}

/**
 * A cell that came in during the round fades in. The new Spanish word is also tinted for a moment and turns to
 * the usual colour; its translation isn't (two tinted cells would give the pair away).
 */
@Composable
private fun Cell(item: PairItem, side: Side, audio: Boolean, selected: Boolean, wrong: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val appear = remember { Animatable(if (item.fresh) 0f else 1f) }
    val tint = remember { Animatable(if (item.fresh && side == Side.ES) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (item.fresh) {
            launch { appear.animateTo(1f, tween(APPEAR_MS)) }
            if (side == Side.ES) tint.animateTo(0f, tween(TINT_MS))
        }
    }
    val bg = when {
        wrong -> scheme.errorContainer
        selected -> scheme.primaryContainer
        else -> lerp(scheme.surfaceVariant, scheme.tertiaryContainer, tint.value)
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = bg,
        modifier = Modifier.fillMaxWidth().height(CELL_HEIGHT).alpha(appear.value),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            if (side == Side.ES && audio) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.pairs_listen), tint = if (selected) scheme.primary else scheme.onSurfaceVariant)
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
private const val APPEAR_MS = 250
private const val TINT_MS = 900

@Composable
private fun BreakView(vm: PairsViewModel, s: PairsState) {
    val next = s.round + 1
    Column(Modifier.fillMaxWidth().padding(top = 24.dp)) {
        Text(stringResource(R.string.pairs_round_done, s.round + 1), style = MaterialTheme.typography.headlineMedium)
        Text(
            pluralStringResource(R.plurals.pairs_round_bonus, s.roundBonus, s.roundBonus, s.points),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 8.dp),
        )
        Card(Modifier.fillMaxWidth().padding(top = 24.dp)) {
            Column(Modifier.padding(20.dp)) {
                Text(stringResource(R.string.pairs_round_of, next + 1, s.rounds), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(
                        R.string.pairs_next_round,
                        vm.roundSize(next),
                        clock(vm.mode.roundSeconds.getOrElse(next) { vm.mode.roundSeconds.last() } * 1000L),
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Button(onClick = vm::nextRound, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(56.dp)) {
                    Text(stringResource(R.string.pairs_start_round, next + 1), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun ResultView(vm: PairsViewModel, r: PairsResult) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 16.dp)) {
        val title = when {
            r.record -> stringResource(R.string.pairs_result_record)
            r.roundsDone == r.rounds -> stringResource(R.string.pairs_result_all_rounds)
            r.timeUp -> stringResource(R.string.pairs_result_time_up)
            else -> stringResource(R.string.pairs_result_over)
        }
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.pairs_points, r.points), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.pairs_rounds_done, r.roundsDone, r.rounds, r.matched), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.pairs_mistakes, r.mistakes), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.pairs_best_mode, stringResource(r.mode.label).lowercase(), r.best), style = MaterialTheme.typography.titleMedium)
        if (r.missed.isNotEmpty()) {
            Card(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.pairs_missed), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 8.dp))
                    r.missed.forEach { p ->
                        Row(Modifier.fillMaxWidth().clickable { speakEs(p.es, p.card.ref) }.padding(vertical = 4.dp)) {
                            Text(p.es, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(p.card.ru, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (vm.sent) {
                        Text(stringResource(R.string.pairs_sent), color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        OutlinedButton(
                            onClick = vm::sendMissed,
                            enabled = !vm.sending,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        ) { Text(stringResource(R.string.pairs_send_missed, r.missed.size)) }
                    }
                }
            }
        }
        Button(onClick = vm::start, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(56.dp)) {
            Text(stringResource(R.string.pairs_again), style = MaterialTheme.typography.titleMedium)
        }
        OutlinedButton(onClick = vm::toSetup, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text(stringResource(R.string.pairs_mode_settings))
        }
    }
}
