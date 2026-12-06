package app.lectura.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lectura.LecturaApp
import app.lectura.R
import app.lectura.data.DailyStats
import app.lectura.data.isActive
import app.lectura.data.today
import java.time.LocalDate

/** Сегодняшняя активность + серия дней подряд; время занятий и «Подробнее» (по видам, [TodayTimeDialog]). */
@Composable
fun StatsCard(modifier: Modifier = Modifier, onClick: () -> Unit = {}, onStats: () -> Unit = {}) {
    val time = rememberStudyStats()
    var details by remember { mutableStateOf(false) }
    val stats by LecturaApp.instance.db.stats().recent(400).collectAsState(initial = emptyList())
    val t = stats.firstOrNull { it.day == today() } ?: DailyStats(today())
    val streak = streak(stats)
    val level by androidx.compose.runtime.produceState<app.lectura.data.LevelProgress?>(null, stats) {
        value = runCatching { app.lectura.data.ProgressService.compute().current }.getOrNull()
    }
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.stats_today), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (t.reviews > 0) stringResource(R.string.stats_exercises_correct, t.reviews, t.correct * 100 / t.reviews)
                    else stringResource(R.string.stats_exercises, t.reviews),
                )
                Text(stringResource(R.string.stats_new_words_listened, t.newWords, t.sentencesRead))
                if (t.speaking > 0) Text(stringResource(R.string.stats_spoken, t.speaking))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.stats_time_today, durationText(time.todayMs)),
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    TextButton(onClick = { details = true }) { Text(stringResource(R.string.stats_more)) }
                }
                level?.let {
                    Text(
                        stringResource(R.string.stats_level, it.level, it.percent),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🔥 $streak", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(pluralStringResource(R.plurals.stats_days_in_a_row, streak), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    if (details) TodayTimeDialog(onDismiss = { details = false }, onAll = onStats)
}

/** Дней подряд с активностью; сегодняшний день ещё может быть пустым — серия от этого не рвётся. */
fun streak(stats: List<DailyStats>): Int {
    val active = stats.filter { it.isActive() }.map { it.day }.toSet()
    var day = LocalDate.now()
    if (day.toString() !in active) day = day.minusDays(1)
    var n = 0
    while (day.toString() in active) {
        n++
        day = day.minusDays(1)
    }
    return n
}
