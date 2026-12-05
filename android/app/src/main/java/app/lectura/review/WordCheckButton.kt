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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectura.LecturaApp
import app.lectura.R
import app.lectura.data.MacLink
import app.lectura.data.SavedWord
import app.lectura.data.WordCheck
import app.lectura.data.WordChecks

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
                val msg = if (app.prefs.macCode.isBlank()) R.string.review_check_sent_no_code else R.string.review_check_sent
                Toast.makeText(ctx, ctx.getString(msg), Toast.LENGTH_SHORT).show()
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
                        Icons.Outlined.ErrorOutline, stringResource(R.string.review_check_translation), tint = MaterialTheme.colorScheme.outline,
                    )
                    CheckView.WAITING -> Icon(Icons.Outlined.Schedule, stringResource(R.string.review_check_waiting), tint = MaterialTheme.colorScheme.outline)
                    CheckView.CHECKING -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    CheckView.OK -> Icon(Icons.Filled.CheckCircle, stringResource(R.string.review_check_ok), tint = Green)
                    CheckView.FIXED -> Icon(Icons.Outlined.AutoFixHigh, stringResource(R.string.review_check_fixed), tint = Amber)
                    CheckView.ERROR -> Icon(Icons.Outlined.SyncProblem, stringResource(R.string.review_check_failed), tint = Red)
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
    val title = stringResource(
        when (view) {
            CheckView.WAITING -> R.string.review_check_waiting
            CheckView.CHECKING -> R.string.review_check_checking
            CheckView.OK -> R.string.review_check_ok
            CheckView.FIXED -> R.string.review_check_fixed
            CheckView.REVERTED -> R.string.review_check_reverted
            CheckView.ERROR -> R.string.review_check_failed
            CheckView.IDLE -> R.string.review_check_title
        },
    )
    // One action besides «Закрыть», depending on the state.
    val action: Pair<String, () -> Unit>? = when (view) {
        CheckView.WAITING, CheckView.CHECKING -> stringResource(R.string.review_check_cancel) to { checks.cancel(card.key) }
        CheckView.FIXED -> stringResource(R.string.review_check_revert) to { checks.revert(card.key, undo = true) }
        CheckView.REVERTED -> stringResource(R.string.review_check_apply) to { checks.revert(card.key, undo = false) }
        CheckView.ERROR -> stringResource(R.string.review_check_retry) to { checks.retry(card.key) }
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
                    CheckView.WAITING -> Text(stringResource(R.string.review_check_waiting_body, check.sentRu))
                    CheckView.CHECKING -> Text(stringResource(R.string.review_check_checking_body, check.sentRu))
                    CheckView.OK -> Text(stringResource(R.string.review_check_ok_body, check.newRu))
                    CheckView.FIXED, CheckView.REVERTED -> {
                        Text(stringResource(R.string.review_check_was, check.oldRu), textDecoration = if (view == CheckView.FIXED) TextDecoration.LineThrough else null)
                        Text(stringResource(R.string.review_check_now, check.newRu), fontWeight = if (view == CheckView.FIXED) FontWeight.SemiBold else null)
                        if (check.note.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(check.note, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (view == CheckView.FIXED && check.verdict == WordCheck.WRONG) {
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.review_check_relearn), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    CheckView.ERROR -> Text(
                        when {
                            check.error.isBlank() -> stringResource(R.string.review_check_error_default)
                            check.error == WordChecks.OLD_SERVER_ERROR -> stringResource(R.string.review_check_error_old_server)
                            check.error == WordChecks.CHANGED_ERROR -> stringResource(R.string.data_check_changed)
                            else -> check.error
                        },
                    )
                    CheckView.IDLE -> Unit
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.review_close)) } },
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
            Text(stringResource(R.string.review_refined), style = MaterialTheme.typography.labelMedium, color = Amber)
        }
    }
}
