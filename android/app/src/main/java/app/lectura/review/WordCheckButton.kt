package app.lectura.review

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SyncProblem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectura.LecturaApp
import app.lectura.data.MacLink
import app.lectura.data.SavedWord
import app.lectura.data.WordCheck

/** What the (!) on a card shows. */
enum class CheckView { IDLE, WAITING, CHECKING, OK, FIXED, REVERTED, ERROR }

/**
 * The state for [card] from its [check]. A finished check is about one translation: once the card has another one
 * (a dictionary update), it can be checked again.
 */
fun checkView(card: SavedWord, check: WordCheck?, inFlight: Boolean, macOnline: Boolean): CheckView = when (check?.status) {
    null -> CheckView.IDLE
    WordCheck.PENDING -> if (inFlight || macOnline) CheckView.CHECKING else CheckView.WAITING
    WordCheck.OK -> if (card.ru == check.newRu) CheckView.OK else CheckView.IDLE
    WordCheck.FIXED -> if (card.ru == check.newRu) CheckView.FIXED else CheckView.IDLE
    WordCheck.REVERTED -> if (card.ru == check.oldRu) CheckView.REVERTED else CheckView.IDLE
    WordCheck.ERROR -> CheckView.ERROR
    else -> CheckView.IDLE
}

private val Green = Color(0xFF43A047)
private val Amber = Color(0xFFFFA000)
private val Red = Color(0xFFE53935)

/** The live state of the check for [card] (also used for the «уточнено» caption). */
@Composable
fun rememberCheckView(card: SavedWord): Pair<CheckView, WordCheck?> {
    val app = LecturaApp.instance
    val checks by app.wordChecks.all.collectAsStateWithLifecycle(emptyMap())
    val inFlight by app.wordChecks.inFlight.collectAsStateWithLifecycle()
    val mac by app.mac.state.collectAsStateWithLifecycle()
    val check = checks[card.key]
    val online = mac.status == MacLink.Status.IDLE || mac.status == MacLink.Status.BUSY
    return checkView(card, check, card.key in inFlight, online) to check
}

/**
 * «Проверить перевод»: the (!) sends the card to the Mac; while it is checked a spinner turns, then a tick
 * (the translation is right) or a magic wand (fixed). Tapping a state explains it.
 */
@Composable
fun WordCheckButton(card: SavedWord, modifier: Modifier = Modifier) {
    val app = LecturaApp.instance
    val ctx = LocalContext.current
    val (view, check) = rememberCheckView(card)
    var dialog by remember { mutableStateOf(false) }

    IconButton(
        onClick = {
            if (view == CheckView.IDLE) {
                app.wordChecks.request(card)
                val hint = if (app.prefs.macCode.isBlank()) " — проверит Mac, когда будет задан код в «Говорить»" else ""
                Toast.makeText(ctx, "Перевод отправлен на проверку$hint", Toast.LENGTH_SHORT).show()
            } else {
                dialog = true
            }
        },
        modifier = modifier,
    ) {
        AnimatedContent(view, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "check") { v ->
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                when (v) {
                    CheckView.IDLE, CheckView.REVERTED -> Icon(
                        Icons.Outlined.ErrorOutline, "Проверить перевод", tint = MaterialTheme.colorScheme.outline,
                    )
                    CheckView.WAITING -> Icon(Icons.Outlined.Schedule, "Ждёт Mac", tint = MaterialTheme.colorScheme.outline)
                    CheckView.CHECKING -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    CheckView.OK -> Icon(Icons.Filled.CheckCircle, "Перевод верный", tint = Green)
                    CheckView.FIXED -> Icon(Icons.Outlined.AutoFixHigh, "Перевод исправлен", tint = Amber)
                    CheckView.ERROR -> Icon(Icons.Outlined.SyncProblem, "Не удалось проверить", tint = Red)
                }
            }
        }
    }

    if (dialog && check != null) {
        CheckDialog(card, view, check, onDismiss = { dialog = false })
    }
}

@Composable
private fun CheckDialog(card: SavedWord, view: CheckView, check: WordCheck, onDismiss: () -> Unit) {
    val checks = LecturaApp.instance.wordChecks
    val title = when (view) {
        CheckView.WAITING -> "Ждёт Mac"
        CheckView.CHECKING -> "Проверяю перевод…"
        CheckView.OK -> "Перевод верный"
        CheckView.FIXED -> "Перевод исправлен"
        CheckView.REVERTED -> "Исправление отменено"
        CheckView.ERROR -> "Не удалось проверить"
        CheckView.IDLE -> "Проверка перевода"
    }
    // One action besides «Закрыть», depending on the state.
    val action: Pair<String, () -> Unit>? = when (view) {
        CheckView.WAITING, CheckView.CHECKING -> "Отменить проверку" to { checks.cancel(card.key) }
        CheckView.FIXED -> "Вернуть как было" to { checks.revert(card.key, undo = true) }
        CheckView.REVERTED -> "Применить исправление" to { checks.revert(card.key, undo = false) }
        CheckView.ERROR -> "Повторить" to { checks.retry(card.key) }
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(card.word, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                when (view) {
                    CheckView.WAITING -> Text(
                        "Перевод «${check.sentRu}» проверит Mac, когда он будет на связи: дома, с запущенным сервером. " +
                            "Можно заниматься дальше — исправление появится само.",
                    )
                    CheckView.CHECKING -> Text("Mac проверяет перевод «${check.sentRu}». Можно заниматься дальше — исправление появится само.")
                    CheckView.OK -> Text("«${check.newRu}» — верно, и первым идёт самое частое значение.")
                    CheckView.FIXED, CheckView.REVERTED -> {
                        Text("Было: ${check.oldRu}", textDecoration = if (view == CheckView.FIXED) TextDecoration.LineThrough else null)
                        Text("Стало: ${check.newRu}", fontWeight = if (view == CheckView.FIXED) FontWeight.SemiBold else null)
                        if (check.note.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(check.note, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (view == CheckView.FIXED && check.verdict == WordCheck.WRONG) {
                            Spacer(Modifier.height(8.dp))
                            Text("Слово скоро придёт в повторение снова — с верным значением.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    CheckView.ERROR -> Text(check.error.ifBlank { "Mac не смог проверить перевод." })
                    CheckView.IDLE -> Unit
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
        dismissButton = action?.let { (label, run) ->
            { TextButton(onClick = { run(); onDismiss() }) { Text(label) } }
        },
    )
}

/** The card's translation; it fades to the new one when a fix arrives, with «уточнено» under it. */
@Composable
fun CheckedTranslation(card: SavedWord) {
    val (view, _) = rememberCheckView(card)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedContent(card.ru, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "ru") { ru ->
            Text(
                ru,
                style = MaterialTheme.typography.headlineMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        if (view == CheckView.FIXED) {
            Text("✨ уточнено", style = MaterialTheme.typography.labelMedium, color = Amber)
        }
    }
}
