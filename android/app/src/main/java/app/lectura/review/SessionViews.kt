package app.lectura.review

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lectura.R
import app.lectura.pairs.PairsDeck
import app.lectura.ui.MemoryCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Текущее упражнение сессии + обратная связь + «Дальше». */
@Composable
fun ColumnScope.SessionView(vm: ReviewViewModel, task: Task) {
    key(task.id) {
        when (val ex = task.exercise) {
            is Exercise.Flash -> FlashCardView(vm, ex)
            else -> AutoCheckedView(vm, ex)
        }
    }
}

@Composable
private fun ColumnScope.AutoCheckedView(vm: ReviewViewModel, ex: Exercise) {
    val answer = vm.answer
    val answered = answer != null
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
        when (ex) {
            is Exercise.SayEs -> SayEsView(ex, answered, onShowAnswer = { vm.onAnswerShown(ex) }, onAnswer = vm::submit)
            is Exercise.ListenRepeat -> ListenRepeatView(ex, answered, onShowAnswer = { vm.onAnswerShown(ex) }, onAnswer = vm::submit)
            is Exercise.PatternSay -> PatternSayView(ex, answered, onShowAnswer = { vm.onAnswerShown(ex) }, onAnswer = vm::submit)
            is Exercise.ClozeChoice -> ClozeChoiceView(ex, answered, vm::submit)
            is Exercise.ClozeInput -> ClozeInputView(ex, answered, vm::submit)
            is Exercise.ListenChoice -> ListenChoiceView(ex, answered, vm::submit)
            is Exercise.BuildSentence -> BuildSentenceView(ex, answered, vm::submit)
            is Exercise.DialogReply -> DialogReplyView(ex, vm::submit)
            is Exercise.Flash -> Unit
        }
        if (answer != null) FeedbackPanel(ex, answer)
    }
    if (answered) {
        Button(onClick = { vm.next() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(60.dp)) {
            Text(stringResource(R.string.review_next), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/**
 * Параметры подхода: режим, сторона карточек, озвучка. [practice] — параметры дополнительной практики
 * (открываются кнопкой «Дополнительная практика», когда плановых нет или подход закончен).
 */
@Composable
fun SetupPanel(vm: ReviewViewModel, practice: Boolean = false, onPairs: () -> Unit = {}) {
    // How many of each kind the session could take: planned ones now, or extra practice.
    val counts = ReviewItems.entries.associateWith { k -> if (practice) vm.practiceCount(k) else vm.due.count(k::accepts) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
    if (!practice) MemoryCard(vm.allWords, Modifier.padding(bottom = 12.dp))
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            if (practice) {
                Text(stringResource(R.string.review_extra_practice_title, countText(vm.practiceAvailable)), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.review_practice_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            } else {
                Text(stringResource(R.string.review_due_title, countText(vm.due.size)), style = MaterialTheme.typography.titleLarge)
                if (vm.due.size > SessionBatch.SIZE) {
                    Text(
                        stringResource(R.string.review_batch_hint, SessionBatch.SIZE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            ItemsChoice(vm, counts)
            Spacer(Modifier.height(16.dp))
            SessionSettings(vm)

            Spacer(Modifier.height(20.dp))
            if (practice) {
                Button(
                    onClick = { vm.startPractice() },
                    enabled = vm.practiceAvailable > 0,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(stringResource(R.string.review_start_practice, vm.practiceAvailable))
                }
                OutlinedButton(onClick = { vm.closePracticeSetup() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(stringResource(R.string.back))
                }
            } else {
                Button(
                    onClick = { vm.start() },
                    enabled = vm.dueChosen.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(stringResource(R.string.review_start, minOf(vm.dueChosen.size, SessionBatch.SIZE)))
                }
                if (vm.practiceAvailable > 0) {
                    OutlinedButton(onClick = { vm.startPractice() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(stringResource(R.string.review_extra_practice_n, vm.practiceAvailable))
                    }
                }
                PairsButton(vm, onPairs, Modifier.padding(top = 8.dp))
            }
        }
    }
    }
}

/**
 * «Что повторять»: all (words and phrases, phrases ≤ 40 % of a batch while words wait), only words or only phrases.
 * The numbers are what the session could take now; the choice is remembered.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemsChoice(vm: ReviewViewModel, counts: Map<ReviewItems, Int>) {
    Text(stringResource(R.string.review_what), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReviewItems.entries.forEach { k ->
            FilterChip(
                selected = vm.items == k,
                onClick = { vm.items = k },
                label = { Text(stringResource(R.string.review_items_count, stringResource(k.label), counts[k] ?: 0)) },
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
    if (vm.items == ReviewItems.ALL && (counts[ReviewItems.PHRASES] ?: 0) > SessionBatch.MAX_PHRASES) {
        Text(
            stringResource(R.string.review_phrases_cap, SessionBatch.MAX_PHRASES, SessionBatch.SIZE),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Общие параметры плановых повторений и дополнительной практики. */
@Composable
private fun SessionSettings(vm: ReviewViewModel) {
    Text(stringResource(R.string.review_mode), style = MaterialTheme.typography.titleSmall)
    ReviewMode.entries.forEach { m ->
        FilterChip(
            selected = vm.mode == m,
            onClick = { vm.mode = m },
            label = { Text(stringResource(m.label)) },
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    if (vm.mode == ReviewMode.MIXED) {
        val hint = stringResource(R.string.review_mixed_hint)
        val dialogs = stringResource(R.string.review_mixed_hint_dialogs, ReviewViewModel.MAX_DIALOGS)
        val noSpeech = stringResource(R.string.review_mixed_hint_no_speech)
        Text(
            buildString {
                append(hint)
                if (vm.dialogsAvailable > 0) append(" ").append(dialogs)
                if (!vm.speechAvailable) append(" ").append(noSpeech)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }

    Spacer(Modifier.height(16.dp))
    Text(stringResource(R.string.review_card_side), style = MaterialTheme.typography.titleSmall)
    Direction.entries.forEach { d ->
        FilterChip(
            selected = vm.direction == d,
            onClick = { vm.direction = d },
            label = { Text(stringResource(d.label)) },
            modifier = Modifier.padding(top = 4.dp),
        )
    }

    Spacer(Modifier.height(16.dp))
    Text(stringResource(R.string.review_voice), style = MaterialTheme.typography.titleSmall)
    SwitchRow(stringResource(R.string.review_auto_word), vm.autoWord) { vm.autoWord = it }
    SwitchRow(stringResource(R.string.review_auto_example), vm.autoExample) { vm.autoExample = it }
    Text(
        stringResource(R.string.review_voice_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * Кнопка «ещё потренироваться». Первая практика открывает параметры; «Ещё практика» сразу после
 * практики начинается с теми же параметрами, их можно поменять ссылкой ниже.
 */
@Composable
private fun PracticeButton(vm: ReviewViewModel) {
    if (vm.practiceAvailable == 0) return
    if (vm.practice) {
        Button(onClick = { vm.startPractice() }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(56.dp)) {
            Text(stringResource(R.string.review_more_practice, vm.practiceAvailable), style = MaterialTheme.typography.titleMedium)
        }
        TextButton(onClick = { vm.openPracticeSetup() }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.review_params, stringResource(vm.mode.shortLabel)))
        }
    } else {
        Button(onClick = { vm.openPracticeSetup() }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(56.dp)) {
            Text(stringResource(R.string.review_extra_practice_n, vm.practiceAvailable), style = MaterialTheme.typography.titleMedium)
        }
        Text(
            stringResource(R.string.review_practice_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** «Пары на время» (app.lectura.pairs): a timed warm-up on the saved words. */
@Composable
private fun PairsButton(vm: ReviewViewModel, onPairs: () -> Unit, modifier: Modifier = Modifier) {
    if (PairsDeck.eligible(vm.allWords).size < PairsDeck.MIN_WORDS) return
    OutlinedButton(onClick = onPairs, modifier = modifier.fillMaxWidth()) {
        Text(stringResource(R.string.review_pairs))
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun FinishedView(vm: ReviewViewModel, onAgain: () -> Unit, onPairs: () -> Unit = {}) {
    val results = vm.results
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 32.dp)) {
        if (results.isEmpty()) {
            Text(stringResource(R.string.review_nothing_due), style = MaterialTheme.typography.titleLarge)
        } else {
            val correct = results.count { it.correct }
            val pct = (correct * 100f / results.size).roundToInt()
            Text(stringResource(if (vm.practice) R.string.review_practice_done else R.string.review_done), style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.review_exercises_n, results.size), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.review_correct_n, correct, pct), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.review_by_type), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 8.dp))
                    results.groupBy { it.type }.toSortedMap().forEach { (type, list) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(stringResource(type.label), Modifier.weight(1f))
                            Text("${list.count { it.correct }} / ${list.size}", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        if (vm.dueLeft > 0 && results.isNotEmpty()) {
            Button(onClick = { vm.continueReview() }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(56.dp)) {
                Text(stringResource(R.string.review_another_session, minOf(vm.dueLeft, SessionBatch.SIZE)), style = MaterialTheme.typography.titleMedium)
            }
            Text(
                stringResource(R.string.review_still_waiting, countText(vm.dueLeft)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        val locale: Locale = LocalConfiguration.current.locales[0]
        val duePattern = stringResource(R.string.review_next_due_pattern)
        vm.nextDue?.takeIf { vm.dueLeft == 0 }?.let {
            Text(
                stringResource(R.string.review_next_due, SimpleDateFormat(duePattern, locale).format(Date(it))),
                modifier = Modifier.padding(top = 16.dp),
            )
        }
        PracticeButton(vm)
        PairsButton(vm, onPairs, Modifier.padding(top = 12.dp))
        if (results.isNotEmpty()) {
            OutlinedButton(onClick = onAgain, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Text(stringResource(R.string.review_check_planned))
            }
        }
        MemoryCard(vm.allWords, Modifier.padding(top = 16.dp))
    }
}

/** Плановые выбираются из БД не больше 200 за раз. */
private fun countText(n: Int) = if (n >= 200) "200+" else n.toString()
