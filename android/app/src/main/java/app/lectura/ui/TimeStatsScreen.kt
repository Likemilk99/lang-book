package app.lectura.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lectura.LecturaApp
import app.lectura.R
import app.lectura.data.StudyKind
import app.lectura.data.StudyStats
import app.lectura.data.hoursMinutes
import app.lectura.data.today
import kotlinx.coroutines.launch

/** «35 мин», «1 ч 05 мин», «меньше минуты». */
@Composable
fun durationText(ms: Long): String {
    val (h, m) = hoursMinutes(ms)
    return when {
        h > 0 -> stringResource(R.string.time_h_min, h, m)
        m > 0 -> stringResource(R.string.time_min, m)
        else -> stringResource(R.string.time_less_min)
    }
}

/** The study time as it is in Room now (updates as the timer writes). */
@Composable
fun rememberStudyStats(): StudyStats {
    val rows by LecturaApp.instance.db.studyTime().all().collectAsState(initial = emptyList())
    val day = today()
    return remember(rows, day) { StudyStats.of(rows, day) }
}

/** «Статистика» tab: today's study time by kind, all time with averages per study day, and «Сбросить». */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeStatsScreen() {
    val app = LecturaApp.instance
    val stats = rememberStudyStats()
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.time_title)) }) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.time_today), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    TodayBreakdown(stats)
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.time_all), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    if (stats.days == 0) {
                        Text(stringResource(R.string.time_all_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text(stringResource(R.string.time_total, durationText(stats.totalMs)), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.time_days, stats.days))
                        Text(stringResource(R.string.time_avg, durationText(stats.averageMs)), fontWeight = FontWeight.SemiBold)
                        stats.byKind.forEach { k ->
                            Column(Modifier.padding(top = 6.dp)) {
                                Text("${k.kind.emoji}  ${stringResource(k.kind.label)}", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    stringResource(R.string.time_kind_avg, durationText(k.totalMs), durationText(k.averageMs)),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.time_how),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = { confirm = true },
                enabled = stats.days > 0,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text(stringResource(R.string.time_reset)) }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.time_reset_title)) },
            text = { Text(stringResource(R.string.time_reset_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        scope.launch { app.userData.resetStudyTime() }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.time_yes)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.time_no)) } },
        )
    }
}

/** Today: the total and each kind of study, longest first. */
@Composable
fun TodayBreakdown(stats: StudyStats) {
    if (stats.today.isEmpty()) {
        Text(stringResource(R.string.time_today_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Text(stringResource(R.string.time_total, durationText(stats.todayMs)), style = MaterialTheme.typography.titleMedium)
    stats.today.forEach { (kind, ms) -> KindRow(kind, ms) }
}

@Composable
private fun KindRow(kind: StudyKind, ms: Long) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${kind.emoji}  ${stringResource(kind.label)}", modifier = Modifier.weight(1f))
        Text(durationText(ms), fontWeight = FontWeight.SemiBold)
    }
}

/** «Подробнее» on the Home card: today's time by kind, and a way to the «Статистика» tab. */
@Composable
fun TodayTimeDialog(onDismiss: () -> Unit, onAll: () -> Unit) {
    val stats = rememberStudyStats()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.time_today)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { TodayBreakdown(stats) } },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.time_close)) } },
        dismissButton = {
            TextButton(onClick = {
                onDismiss()
                onAll()
            }) { Text(stringResource(R.string.time_all_stats)) }
        },
    )
}
