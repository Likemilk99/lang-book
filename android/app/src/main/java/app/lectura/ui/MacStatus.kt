package app.lectura.ui

import android.widget.Toast
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectura.LecturaApp
import app.lectura.R
import app.lectura.data.MacLink
import app.lectura.data.MacLink.Status
import app.lectura.data.PersonalRepository

/** Держит связь с Mac, пока экран виден, и сообщает о пришедших переводах. */
@Composable
fun MacLinkWhileVisible() {
    val mac = LecturaApp.instance.mac
    val ctx = LocalContext.current
    LifecycleResumeEffect(Unit) {
        mac.acquire()
        onPauseOrDispose { mac.release() }
    }
    LaunchedEffect(Unit) {
        mac.arrived.collect { n -> Toast.makeText(ctx, ctx.getString(R.string.mac_translations_arrived, n), Toast.LENGTH_LONG).show() }
    }
}

private val Green = Color(0xFF43A047)
private val Yellow = Color(0xFFFFB300)
private val Red = Color(0xFFE53935)
private val Grey = Color(0xFF9E9E9E)

/** Кружок: зелёный — Mac на связи, жёлтый — переводит, красный — не найден или нужен код, серый — ищу. */
@Composable
fun MacStatusDot(status: Status, size: Dp = 10.dp) {
    val color = when (status) {
        Status.IDLE -> Green
        Status.BUSY -> Yellow
        Status.OFFLINE, Status.NEED_CODE -> Red
        Status.SEARCHING -> Grey
    }
    val pulse = if (status == Status.BUSY || status == Status.SEARCHING) {
        rememberInfiniteTransition(label = "mac").animateFloat(
            1f, 0.35f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse",
        ).value
    } else 1f
    Box(Modifier.size(size).alpha(pulse).background(color, CircleShape))
}

/** Короткая подпись к кружку. */
@Composable
fun macStatusText(s: MacLink.State, pending: Int = 0): String =
    macStatusParts(s, pending).map { (id, arg) -> if (arg == null) stringResource(id) else stringResource(id, arg) }
        .joinToString(" · ")

/** The status line as (string id, count argument) parts joined with " · "; pure, so unit tests can check it. */
internal fun macStatusParts(s: MacLink.State, pending: Int = 0): List<Pair<Int, Int?>> = when (s.status) {
    Status.SEARCHING -> listOf(R.string.mac_searching to null)
    Status.OFFLINE -> listOf(R.string.mac_offline to null) +
        if (pending > 0) listOf(R.string.mac_waiting_translation to pending) else emptyList()
    Status.NEED_CODE -> listOf((if (s.wrongCode) R.string.mac_wrong_code else R.string.mac_need_code) to null)
    Status.IDLE -> listOf(R.string.mac_online to null) +
        if (pending > 0) listOf(R.string.mac_waiting to pending) else emptyList()
    // The phase is a wire value from pipeline/server.py (Russian); it is only matched here.
    Status.BUSY -> listOf(
        when (s.phase) {
            "готовлю голос" -> R.string.mac_preparing
            "озвучиваю" -> R.string.mac_voicing
            "жду конца разговора" -> R.string.mac_waiting_chat
            else -> R.string.mac_translating
        } to null,
    ) + if (s.queue > 0) listOf(R.string.mac_in_work to s.queue) else emptyList()
}

/** The server's phase (a Russian wire value, see pipeline/server.py set_phase) in the interface language. */
@Composable
private fun macPhaseText(phase: String): String = when (phase) {
    "", "перевожу" -> stringResource(R.string.mac_phase_translating)
    "готовлю голос" -> stringResource(R.string.mac_phase_voice)
    "загружаю модель" -> stringResource(R.string.mac_phase_model)
    "жду конца разговора" -> stringResource(R.string.mac_phase_waiting)
    "озвучиваю" -> stringResource(R.string.mac_phase_voicing)
    else -> phase
}

/** Кружок с подписью; по нажатию — подробности и код. */
@Composable
fun MacStatusRow(pending: Int, modifier: Modifier = Modifier, clickable: Boolean = true) {
    val s by LecturaApp.instance.mac.state.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier.then(if (clickable) Modifier.clickable { open = true } else Modifier).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MacStatusDot(s.status)
        Text(macStatusText(s, pending), style = MaterialTheme.typography.labelLarge)
    }
    if (open) MacDialog(s) { open = false }
}

@Composable
private fun MacDialog(s: MacLink.State, onClose: () -> Unit) {
    val app = LecturaApp.instance
    var code by remember { mutableStateOf(app.prefs.macCode) }
    var address by remember { mutableStateOf(app.prefs.macAddress) }
    val addressOk = address.isBlank() || MacLink.parseAddress(address) != null
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MacStatusDot(s.status, 14.dp)
                Text(stringResource(R.string.mac_dialog_title))
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when (s.status) {
                        Status.SEARCHING -> stringResource(R.string.mac_d_searching)
                        Status.OFFLINE -> stringResource(R.string.mac_d_offline)
                        Status.NEED_CODE -> stringResource(if (s.wrongCode) R.string.mac_d_wrong_code else R.string.mac_d_need_code)
                        Status.IDLE -> stringResource(R.string.mac_d_online, s.host)
                        Status.BUSY -> stringResource(R.string.mac_d_busy, macPhaseText(s.phase)) +
                            (if (s.current.isNotBlank()) " — «${s.current}»" else "") +
                            (if (s.queue > 1) ". " + stringResource(R.string.mac_d_queue, s.queue - 1) + "." else ".")
                    },
                )
                if (s.status == Status.OFFLINE || s.status == Status.SEARCHING) {
                    Text(PersonalRepository.MAC_COMMAND, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.mac_d_later),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (s.error.isNotBlank()) {
                    Text(stringResource(R.string.mac_d_error, s.error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                OutlinedTextField(
                    value = code,
                    onValueChange = { v -> code = v.filter { it.isDigit() }.take(6) },
                    label = { Text(stringResource(R.string.mac_code)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it.trim() },
                    label = { Text(stringResource(R.string.mac_address)) },
                    placeholder = { Text("192.168.1.5:8765") },
                    supportingText = { Text(stringResource(if (addressOk) R.string.mac_address_auto else R.string.mac_address_example)) },
                    isError = !addressOk,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                app.prefs.macCode = code
                app.prefs.macAddress = address
                app.mac.reconnect()
                onClose()
            }, enabled = addressOk) { Text(stringResource(R.string.mac_save)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.mac_close)) } },
    )
}
