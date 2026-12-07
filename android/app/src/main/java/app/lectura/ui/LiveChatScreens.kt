package app.lectura.ui

import app.lectura.model.spliceDictation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import android.Manifest
import android.content.pm.PackageManager
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectura.LecturaApp
import app.lectura.R
import app.lectura.data.ChatAsk
import app.lectura.data.ChatMsg
import app.lectura.data.ChatState
import app.lectura.data.MacLink
import app.lectura.data.SaveResult
import app.lectura.data.today
import app.lectura.model.BriefWord
import app.lectura.model.CHAT_LEVELS
import app.lectura.model.CHAT_TOPICS
import app.lectura.model.ChatGoal
import app.lectura.model.ChatPair
import app.lectura.model.ChatTopic
import app.lectura.model.ChatVoice
import app.lectura.model.StoryChain
import app.lectura.model.StoryEpisode
import app.lectura.model.TopicStat
import app.lectura.model.VocabEntry
import app.lectura.model.WordInfo
import app.lectura.model.customChatTopic
import app.lectura.model.dropNumberGloss
import app.lectura.speech.SpeechInput
import app.lectura.speech.SpeechTts
import app.lectura.str
import java.util.Locale
import kotlinx.coroutines.launch

/** Карточка во вкладке «Говорить». */
@Composable
fun LiveChatCard(onOpen: () -> Unit) {
    val st by LecturaApp.instance.chat.state.collectAsStateWithLifecycle()
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.chat_card_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            val s = st
            Text(
                if (s != null) stringResource(R.string.chat_card_ongoing, s.topic.emoji, topicTitle(s.topic), s.level)
                else stringResource(R.string.chat_card_desc),
                style = MaterialTheme.typography.bodySmall,
            )
            MacStatusRow(0, clickable = false)
        }
    }
}

/** «Живой разговор»: выбор темы или сам разговор, если он уже идёт. */
@Composable
fun LiveChatScreen(onBack: () -> Unit) {
    val app = LecturaApp.instance
    MacLinkWhileVisible()
    val st by app.chat.state.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { app.chat.stopAudio() } }
    val s = st
    if (s == null) ChatSetup(onBack) else ChatRoom(s, onBack)
}

// -------------------------------------------------------------------- выбор темы

/**
 * A story chain: the path of episodes (✓ done, ▶ current, 🔒 locked), the current episode with its teaser and new
 * words, «Играть». A finished story says so; done episodes can be replayed from the path.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StoryCard(c: StoryChain, enabled: Boolean, onPlay: (StoryEpisode) -> Unit, onDelete: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${c.emoji} ${c.title}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = onDelete) { Text("✕") }
            }
            if (c.premise_ru.isNotBlank()) Text(c.premise_ru, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                c.episodes.forEachIndexed { i, e ->
                    val mark = when {
                        e.done -> "✓"
                        i == c.current -> "▶"
                        else -> "🔒"
                    }
                    Surface(
                        onClick = { if (enabled && e.unlocked) onPlay(e) },
                        enabled = e.unlocked,
                        shape = RoundedCornerShape(12.dp),
                        color = if (i == c.current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    ) { Text("${i + 1} $mark", Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium) }
                }
            }
            val e = c.episodes.getOrNull(c.current)
            if (e == null) {
                Text(stringResource(R.string.chat_story_finished), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(stringResource(R.string.chat_story_episode, c.current + 1, e.emoji, e.title), style = MaterialTheme.typography.titleSmall)
                if (e.teaser.isNotBlank()) Text(e.teaser, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, modifier = Modifier.padding(end = 12.dp))
                if (e.targets.isNotEmpty()) {
                    Text(
                        stringResource(R.string.chat_new_words, e.targets.joinToString(", ") { it.es }),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                }
                Button(onClick = { onPlay(e) }, enabled = enabled) { Text(stringResource(R.string.chat_play)) }
            }
        }
    }
}

/** A «Для вас» topic: why it is suggested, the words it teaches, how it went; ✕ removes it. */
@Composable
private fun SuggestedCard(t: ChatTopic, stat: TopicStat?, enabled: Boolean, onStart: () -> Unit, onDismiss: () -> Unit) {
    Card(
        onClick = { if (enabled) onStart() },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 12.dp)) {
            Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${t.emoji} ${t.title}", style = MaterialTheme.typography.titleSmall)
                if (t.why.isNotBlank()) Text(t.why, style = MaterialTheme.typography.bodySmall)
                if (t.targets.isNotEmpty()) {
                    Text(
                        stringResource(R.string.chat_new_words, t.targets.joinToString(", ") { it.es }),
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                    )
                }
                stat?.let { Text(topicStatText(it), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            }
            IconButton(onClick = onDismiss) { Text("✕") }
        }
    }
}

/** What [topicStatText] shows: times practised, whole days since the last time (null — never), best goals reached. */
internal data class TopicStatParts(val count: Int, val days: Int?, val best: Int, val goals: Int)

internal fun topicStatParts(s: TopicStat, now: Long = System.currentTimeMillis()) = TopicStatParts(
    count = s.count,
    days = if (s.last <= 0) null else ((now - s.last) / 86_400_000L).toInt(),
    best = s.best,
    goals = s.goals,
)

/** «✓ 3 раза · вчера · цели 3/3»: a repeated topic is a new situation and one step harder (the Mac remembers). */
@Composable
private fun topicStatText(s: TopicStat): String {
    val p = topicStatParts(s)
    val d = p.days
    val ago = when {
        d == null -> null
        d < 1 -> stringResource(R.string.chat_stat_today)
        d < 2 -> stringResource(R.string.chat_stat_yesterday)
        else -> stringResource(R.string.chat_stat_days_ago, d)
    }
    val goals = if (p.goals > 0) stringResource(R.string.chat_stat_goals, p.best, p.goals) else null
    return listOfNotNull(pluralStringResource(R.plurals.chat_stat_times, p.count, p.count), ago, goals).joinToString(" · ")
}

/*
 * Built-in topics (CHAT_TOPICS) keep their Russian title and goals as wire values (they go to the Mac and match
 * web/src/lib/topics.json); the interface shows them from resources. Topics from the Mac and custom ones are content.
 */
private val TOPIC_TITLES = mapOf(
    "cafe" to R.string.chat_topic_cafe,
    "neighbour" to R.string.chat_topic_neighbour,
    "market" to R.string.chat_topic_market,
    "pharmacy" to R.string.chat_topic_pharmacy,
    "doctor" to R.string.chat_topic_doctor,
    "flat" to R.string.chat_topic_flat,
    "repair" to R.string.chat_topic_repair,
    "directions" to R.string.chat_topic_directions,
    "train" to R.string.chat_topic_train,
    "restaurant" to R.string.chat_topic_restaurant,
    "colleague" to R.string.chat_topic_colleague,
    "meetup" to R.string.chat_topic_meetup,
    "padron" to R.string.chat_topic_padron,
)

private val GOAL_TEXTS = mapOf(
    "cafe/drink" to R.string.chat_goal_cafe_drink,
    "cafe/food" to R.string.chat_goal_cafe_food,
    "cafe/pay" to R.string.chat_goal_cafe_pay,
    "neighbour/name" to R.string.chat_goal_neighbour_name,
    "neighbour/from" to R.string.chat_goal_neighbour_from,
    "neighbour/job" to R.string.chat_goal_neighbour_job,
    "neighbour/bye" to R.string.chat_goal_neighbour_bye,
    "market/ask" to R.string.chat_goal_market_ask,
    "market/price" to R.string.chat_goal_market_price,
    "market/pay" to R.string.chat_goal_market_pay,
    "pharmacy/symptom" to R.string.chat_goal_pharmacy_symptom,
    "pharmacy/how" to R.string.chat_goal_pharmacy_how,
    "pharmacy/pay" to R.string.chat_goal_pharmacy_pay,
    "doctor/symptom" to R.string.chat_goal_doctor_symptom,
    "doctor/since" to R.string.chat_goal_doctor_since,
    "doctor/allergy" to R.string.chat_goal_doctor_allergy,
    "doctor/advice" to R.string.chat_goal_doctor_advice,
    "flat/free" to R.string.chat_goal_flat_free,
    "flat/price" to R.string.chat_goal_flat_price,
    "flat/visit" to R.string.chat_goal_flat_visit,
    "repair/problem" to R.string.chat_goal_repair_problem,
    "repair/address" to R.string.chat_goal_repair_address,
    "repair/when" to R.string.chat_goal_repair_when,
    "repair/price" to R.string.chat_goal_repair_price,
    "directions/ask" to R.string.chat_goal_directions_ask,
    "directions/check" to R.string.chat_goal_directions_check,
    "directions/thanks" to R.string.chat_goal_directions_thanks,
    "train/ticket" to R.string.chat_goal_train_ticket,
    "train/time" to R.string.chat_goal_train_time,
    "train/pay" to R.string.chat_goal_train_pay,
    "restaurant/first" to R.string.chat_goal_restaurant_first,
    "restaurant/drink" to R.string.chat_goal_restaurant_drink,
    "restaurant/bill" to R.string.chat_goal_restaurant_bill,
    "colleague/weekend" to R.string.chat_goal_colleague_weekend,
    "colleague/ask" to R.string.chat_goal_colleague_ask,
    "colleague/plan" to R.string.chat_goal_colleague_plan,
    "meetup/propose" to R.string.chat_goal_meetup_propose,
    "meetup/when" to R.string.chat_goal_meetup_when,
    "meetup/where" to R.string.chat_goal_meetup_where,
    "padron/what" to R.string.chat_goal_padron_what,
    "padron/docs" to R.string.chat_goal_padron_docs,
    "padron/data" to R.string.chat_goal_padron_data,
)

/** A topic's title in the interface language (built-in topics only; others as they came). */
@Composable
private fun topicTitle(t: ChatTopic): String = TOPIC_TITLES[t.id]?.let { stringResource(it) } ?: t.title

/** A goal of [t] in the interface language (built-in topics only; others as they came). */
@Composable
private fun goalText(t: ChatTopic, g: ChatGoal): String = GOAL_TEXTS["${t.id}/${g.id}"]?.let { stringResource(it) } ?: g.ru

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ChatSetup(onBack: () -> Unit) {
    val app = LecturaApp.instance
    val mac by app.mac.state.collectAsStateWithLifecycle()
    var level by rememberSaveable { mutableStateOf(app.prefs.chatLevel) }
    var custom by rememberSaveable { mutableStateOf(app.prefs.chatCustomTopic) }
    val online = mac.status == MacLink.Status.IDLE || mac.status == MacLink.Status.BUSY
    val ready = online && mac.chat
    val stats by app.chat.stats.collectAsStateWithLifecycle()
    val suggested by app.chat.suggested.collectAsStateWithLifecycle()
    val suggesting by app.chat.suggesting.collectAsStateWithLifecycle()
    val suggestError by app.chat.suggestError.collectAsStateWithLifecycle()
    val chains by app.chat.chains.collectAsStateWithLifecycle()
    val chainBusy by app.chat.chainBusy.collectAsStateWithLifecycle()
    val chainError by app.chat.chainError.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<StoryChain?>(null) }
    val scope = rememberCoroutineScope()

    fun start(topic: ChatTopic) {
        app.prefs.chatLevel = level
        app.chat.start(topic, level)
    }

    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        // «Тема дня» opened from Home: start it as soon as the Mac is here.
        app.chat.pendingTopic?.let {
            app.chat.pendingTopic = null
            start(it)
            return@LaunchedEffect
        }
        app.chat.refreshStats()
        app.chat.refreshChains()
        // Once a day new topics come by themselves (the newest is «Тема дня» on Home).
        if (app.chat.suggested.value.none { it.day == today() }) app.chat.suggest(level)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.chat_screen_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.chat_setup_intro),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            item {
                MacStatusRow(0)
                if (online && !mac.chat) {
                    Text(
                        stringResource(R.string.chat_server_old),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            item {
                Text(stringResource(R.string.chat_level), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CHAT_LEVELS.forEach { l ->
                        FilterChip(selected = level == l, onClick = { level = l }, label = { Text(l) })
                    }
                }
            }
            item { VoiceSettings(mac) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text(stringResource(R.string.chat_stories), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = { scope.launch { app.chat.newChain(level) } },
                        enabled = ready && !chainBusy,
                    ) { Text(stringResource(R.string.chat_new_story)) }
                }
                when {
                    chainBusy -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("  " + stringResource(R.string.chat_story_busy), style = MaterialTheme.typography.bodySmall)
                    }
                    chainError.isNotBlank() -> Text(chainError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    chains.isEmpty() -> Text(
                        stringResource(R.string.chat_stories_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(chains, key = { "c:" + it.id }) { c ->
                StoryCard(c, enabled = ready, onPlay = { start(it.topic()) }, onDelete = { deleting = c })
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text(stringResource(R.string.chat_for_you), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = { scope.launch { app.chat.suggest(level) } },
                        enabled = ready && !suggesting,
                    ) { Text(stringResource(if (suggested.isEmpty()) R.string.chat_suggest else R.string.chat_suggest_more)) }
                }
                when {
                    suggesting -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            "  " + stringResource(R.string.chat_suggest_busy),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    suggestError.isNotBlank() -> Text(suggestError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    suggested.isEmpty() -> Text(
                        stringResource(R.string.chat_suggest_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(suggested, key = { "s:" + it.id }) { t ->
                SuggestedCard(t, stats[t.id], enabled = ready, onStart = { start(t) }, onDismiss = { app.chat.dismiss(t.id) })
            }
            item {
                Text(stringResource(R.string.chat_topics), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            }
            items(CHAT_TOPICS, key = { it.id }) { t ->
                Card(onClick = { if (ready) start(t) }, modifier = Modifier.fillMaxWidth(), enabled = ready) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${t.emoji} ${topicTitle(t)}", style = MaterialTheme.typography.titleSmall)
                        Text(
                            t.goals.map { goalText(t, it) }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        stats[t.id]?.let { s ->
                            Text(
                                topicStatText(s),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.chat_custom_topic), style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(
                            value = custom,
                            onValueChange = { custom = it.take(300) },
                            placeholder = { Text(stringResource(R.string.chat_custom_hint)) },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 3,
                        )
                        Button(
                            onClick = {
                                app.prefs.chatCustomTopic = custom
                                start(customChatTopic(custom))
                            },
                            enabled = ready && custom.isNotBlank(),
                        ) { Text(stringResource(R.string.chat_start)) }
                    }
                }
            }
            if (!ready) {
                item {
                    Text(
                        stringResource(R.string.chat_needs_mac),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.chat_delete_story_title)) },
            text = { Text(stringResource(R.string.chat_delete_story_text, c.title)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch { app.chat.deleteChain(c.id) }
                }) { Text(stringResource(R.string.chat_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.chat_cancel)) } },
        )
    }
}

/** Голос собеседника и проверка Whisper; меняется и прямо в разговоре. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceSettings(mac: MacLink.State, compact: Boolean = false) {
    val chat = LecturaApp.instance.chat
    val prefs = LecturaApp.instance.prefs
    var voice by remember { mutableStateOf(chat.voice) }
    var whisper by remember { mutableStateOf(chat.whisper) }
    var autoSend by remember { mutableStateOf(prefs.chatAutoSend) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (!compact) Text(stringResource(R.string.chat_voice_title), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChatVoice.entries.forEach { v ->
                FilterChip(
                    selected = voice == v,
                    onClick = {
                        voice = v
                        chat.voice = v
                    },
                    label = { Text(stringResource(v.title)) },
                )
            }
        }
        if (!compact) {
            Text(
                stringResource(
                    when (voice) {
                        ChatVoice.NONE -> R.string.chat_voice_none_desc
                        ChatVoice.PHONE -> R.string.chat_voice_phone_desc
                        ChatVoice.MAC -> R.string.chat_voice_mac_desc
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (voice == ChatVoice.MAC) {
            if (mac.status in setOf(MacLink.Status.IDLE, MacLink.Status.BUSY) && !mac.macAudio) {
                Text(
                    stringResource(R.string.chat_mac_no_voice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            CheckRow(
                checked = whisper,
                text = stringResource(R.string.chat_whisper),
            ) {
                whisper = it
                chat.whisper = it
            }
        }
        if (!compact) {
            CheckRow(checked = autoSend, text = stringResource(R.string.chat_auto_send)) {
                autoSend = it
                prefs.chatAutoSend = it
            }
        }
    }
}

@Composable
private fun CheckRow(checked: Boolean, text: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

// -------------------------------------------------------------------- разговор

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ChatRoom(st: ChatState, onBack: () -> Unit) {
    val app = LecturaApp.instance
    val mac by app.mac.state.collectAsStateWithLifecycle()
    var input by rememberSaveable(st.id, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    /** The text around the cursor (or selection) when the mic started: dictation goes in between. */
    var dictateAround by remember { mutableStateOf("" to "") }
    var hintLevel by rememberSaveable(st.id) { mutableIntStateOf(0) }
    var summary by rememberSaveable(st.id) { mutableStateOf(false) }
    var asking by rememberSaveable(st.id) { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    /** Bumped on every send: the mic stops, and the next answer needs a new tap. */
    var sent by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    val lastText = st.messages.lastOrNull()?.text.orEmpty()
    LaunchedEffect(st.messages.size, lastText.length, st.busy) {
        if (st.messages.isNotEmpty()) list.animateScrollToItem(st.messages.size)
    }
    // Новый ход — подсказка снова свёрнута.
    LaunchedEffect(st.messages.size) { if (!st.busy) hintLevel = 0 }

    fun send(spoken: Boolean) {
        if (input.text.isBlank() || st.busy) return
        app.chat.say(input.text, spoken)
        input = TextFieldValue()
        hintLevel = 0
        sent++
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    // Tap the title (📋) to reopen «Перед разговором».
                    Column(Modifier.clickable { app.chat.showBrief(true) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${st.topic.emoji} ${topicTitle(st.topic)}",
                                maxLines = 1,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(" 📋", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            "${st.level} · ${stringResource(app.chat.voice.title)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    TextButton(onClick = { showSettings = !showSettings }) { Text(stringResource(if (showSettings) R.string.chat_done else R.string.chat_sound)) }
                    TextButton(onClick = { summary = true }) { Text(stringResource(R.string.chat_summary)) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).navigationBarsPadding().imePadding()) {
            if (showSettings) {
                Box(Modifier.padding(horizontal = 16.dp)) { VoiceSettings(mac, compact = true) }
                HorizontalDivider()
            }
            if (st.topic.goals.isNotEmpty()) {
                FlowRow(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    st.topic.goals.forEach { g ->
                        val done = g.id in st.goalsDone
                        Text(
                            (if (done) "✓ " else "○ ") + goalText(st.topic, g),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = list,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(st.messages, key = { it.key }) { m ->
                    if (m.mine) MyBubble(m, st.saved) else PartnerBubble(m, st.saved)
                }
                item {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (st.error.isNotBlank()) {
                            Text(st.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { app.chat.retry() }, enabled = !st.busy) { Text(stringResource(R.string.chat_retry)) }
                        }
                        if (st.ended) {
                            Text(stringResource(R.string.chat_scene_over), style = MaterialTheme.typography.titleSmall)
                            TextButton(onClick = { summary = true }) { Text(stringResource(R.string.chat_summary_title)) }
                        }
                    }
                }
            }
            val insert: (String) -> Unit = { w ->
                val text = (input.text.trimEnd() + " " + dropNumberGloss(w)).trimStart()
                input = TextFieldValue(text, TextRange(text.length))
            }
            fun dictated(piece: String) {
                val d = spliceDictation(dictateAround.first, dictateAround.second, piece)
                val text = d.text.take(1000)
                input = TextFieldValue(text, TextRange(d.caret.coerceAtMost(text.length)))
            }
            HintPanel(st, hintLevel, onInsert = insert)
            if (asking) AskSheet(st, onInsert = insert) { asking = false }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { asking = true }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("❓") }
                TextButton(
                    onClick = { hintLevel = nextHintLevel(st, hintLevel) },
                    enabled = st.hints.isNotEmpty() || st.chunks.isNotEmpty() || st.sample != null || st.topic.vocab.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Text(
                        when {
                            hintLevel == 0 -> "💡"
                            nextHintLevel(st, hintLevel) == 0 -> "✕"
                            else -> "💡+"
                        },
                    )
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = if (it.text.length <= 1000) it else TextFieldValue(it.text.take(1000), TextRange(1000))
                    },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.chat_answer_hint)) },
                    maxLines = 4,
                )
                ChatMic(
                    bias = st.hints.map { it.es } + st.chunks.map { it.es } + listOfNotNull(st.sample?.es),
                    enabled = !st.busy,
                    stopKey = sent,
                    onStart = {
                        val sel = input.selection
                        dictateAround = input.text.substring(0, sel.min) to input.text.substring(sel.max)
                    },
                    onPartial = { dictated(it) },
                    onFinal = { text ->
                        dictated(text)
                        if (app.prefs.chatAutoSend) send(spoken = true)
                    },
                )
                FilledIconButton(onClick = { send(spoken = false) }, enabled = input.text.isNotBlank() && !st.busy) {
                    Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.chat_send))
                }
            }
        }
    }
    if (summary) SummaryDialog(st) { summary = false }
    if (st.briefOpen) BriefSheet(st) { app.chat.showBrief(false) }
}

/**
 * «Перед разговором»: the scene's goals, key words (the ones you are forgetting and new frequent ones are marked)
 * and reusable patterns, picked by the Mac with the first turn. Opens at the start (the opening line waits until
 * it is closed) and again from 📋 next to the topic title.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BriefSheet(st: ChatState, onClose: () -> Unit) {
    val app = LecturaApp.instance
    val started = st.messages.any { it.mine }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("${st.topic.emoji} ${topicTitle(st.topic)}", style = MaterialTheme.typography.titleLarge)
            if (st.topic.goals.isNotEmpty()) {
                Text(stringResource(R.string.chat_brief_goals), style = MaterialTheme.typography.labelLarge)
                st.topic.goals.forEach { g ->
                    Text((if (g.id in st.goalsDone) "✓ " else "○ ") + goalText(st.topic, g), style = MaterialTheme.typography.bodyMedium)
                }
            }
            val brief = st.brief
            when {
                brief != null -> {
                    if (brief.words.isNotEmpty()) {
                        Text(stringResource(R.string.chat_brief_words), style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            brief.words.forEach { w -> BriefChip(w, savedKey(w.es) in st.saved) { app.chat.speak(w.es) } }
                        }
                    }
                    if (brief.phrases.isNotEmpty()) {
                        Text(stringResource(R.string.chat_brief_phrases), style = MaterialTheme.typography.labelLarge)
                        brief.phrases.forEach { p ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.es, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                    if (p.ru.isNotBlank()) Text(p.ru, style = MaterialTheme.typography.bodySmall)
                                }
                                IconButton(onClick = { app.chat.speak(p.es.replace("…", "")) }) {
                                    Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.chat_listen))
                                }
                            }
                        }
                    }
                }
                st.busy -> {
                    Text(stringResource(R.string.chat_brief_busy), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                st.error.isNotBlank() -> Text(st.error, color = MaterialTheme.colorScheme.error)
                else -> Text(
                    stringResource(R.string.chat_brief_old),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(stringResource(if (started) R.string.chat_back_to_chat else R.string.chat_start_chat))
            }
        }
    }
}

@Composable
private fun BriefChip(w: BriefWord, saved: Boolean, onClick: () -> Unit) {
    val (label, color) = when (w.tag) {
        "review" -> stringResource(R.string.chat_tag_review) to MaterialTheme.colorScheme.tertiaryContainer
        "new" -> stringResource(R.string.chat_tag_new) to MaterialTheme.colorScheme.primaryContainer
        else -> "" to MaterialTheme.colorScheme.surfaceVariant
    }
    Surface(onClick = onClick, shape = RoundedCornerShape(8.dp), color = color) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.padding(start = 10.dp, top = 4.dp, bottom = 4.dp)) {
                Text(w.es, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                if (w.ru.isNotBlank()) Text(w.ru, style = MaterialTheme.typography.labelSmall)
                if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            }
            SaveButton(saved) { savedText(LecturaApp.instance.chat.saveWord(w.es, w.ru), w.es) }
        }
    }
}

@Composable
private fun PartnerBubble(m: ChatMsg, saved: Set<String>) {
    val chat = LecturaApp.instance.chat
    var open by rememberSaveable(m.key) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp),
            modifier = Modifier.widthIn(max = 320.dp).clickable(enabled = !m.pending) { open = !open },
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    m.text.ifBlank { "…" },
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (open && m.ru.isNotBlank()) {
                    Text(m.ru, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    m.words.forEach { w ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${w.es} — ${w.ru}",
                                style = MaterialTheme.typography.bodySmall,
                                fontStyle = FontStyle.Italic,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            SaveButton(savedKey(w.es) in saved) {
                                savedText(chat.saveWord(w.es, w.ru, w.form, m.text, m.ru), w.es)
                            }
                        }
                    }
                }
                if (open && !m.pending) LineTools(m, saved)
                if (!m.pending) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { chat.replay(m) }, modifier = Modifier.padding(0.dp)) {
                            Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.chat_listen))
                        }
                        Text(
                            timing(m) + if (!open && m.ru.isNotBlank()) " · " + stringResource(R.string.chat_tap_translation) else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** «＋» → saves (the lambda returns the toast text); «✓» once the word or phrase is in review. */
@Composable
private fun SaveButton(saved: Boolean, onSave: suspend () -> String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    TextButton(
        onClick = {
            busy = true
            scope.launch {
                val msg = runCatching { onSave() }.getOrElse { context.getString(R.string.chat_save_failed, it.message.orEmpty()) }
                busy = false
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        },
        enabled = !saved && !busy,
        contentPadding = PaddingValues(horizontal = 6.dp),
        modifier = Modifier.heightIn(min = 32.dp),
    ) { Text(if (saved) "✓" else stringResource(R.string.chat_learn), style = MaterialTheme.typography.labelMedium) }
}

/** Key of a word or phrase in review, as [ChatState.saved] holds it (numbers without the «(25)» gloss). */
private fun savedKey(es: String) = dropNumberGloss(es).trim().lowercase()

private fun savedText(r: SaveResult, what: String) = when (r) {
    SaveResult.ADDED -> str(R.string.chat_saved_to_review, what)
    SaveResult.EXAMPLE_ADDED -> str(R.string.chat_already_example)
    SaveResult.ALREADY -> str(R.string.chat_already)
}

/** Toast text after saving a phrase: [added] false means it was already in review. */
private fun phraseSavedText(added: Boolean, what: String? = null) = when {
    !added -> str(R.string.chat_already)
    what == null -> str(R.string.chat_phrase_saved)
    else -> str(R.string.chat_saved_to_review, what)
}

/**
 * An opened partner line: tap any word to see what it is (offline dictionary, else the Mac) and save it,
 * or save the whole line as a phrase.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LineTools(m: ChatMsg, saved: Set<String>) {
    val chat = LecturaApp.instance.chat
    val scope = rememberCoroutineScope()
    var picked by remember(m.key) { mutableStateOf<String?>(null) }
    var info by remember(m.key) { mutableStateOf<WordInfo?>(null) }
    var looking by remember(m.key) { mutableStateOf(false) }
    val tokens = remember(m.text) {
        m.text.split(Regex("\\s+")).map { it.trim { c -> !c.isLetterOrDigit() } }.filter { it.isNotEmpty() }.distinct()
    }
    Text(stringResource(R.string.chat_tap_word), style = MaterialTheme.typography.labelSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        tokens.forEach { t ->
            Surface(
                onClick = {
                    picked = t
                    info = null
                    looking = true
                    scope.launch {
                        info = chat.lookupWord(t, m.text)
                        looking = false
                    }
                },
                shape = RoundedCornerShape(6.dp),
                color = if (t == picked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            ) { Text(t, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall) }
        }
    }
    picked?.let { t ->
        val i = info
        when {
            looking -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text("  " + stringResource(R.string.chat_word_asking, t), style = MaterialTheme.typography.bodySmall)
            }
            i == null -> Text(stringResource(R.string.chat_word_failed, t), style = MaterialTheme.typography.bodySmall)
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text("${i.es} — ${i.ru}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    val more = listOf(i.form_ru.takeIf { it.isNotBlank() && t.lowercase() != i.es }?.let { "«$t» = $it" }, i.note_ru)
                        .filter { !it.isNullOrBlank() }.joinToString(" · ")
                    if (more.isNotBlank()) Text(more, style = MaterialTheme.typography.bodySmall)
                }
                SaveButton(savedKey(i.es) in saved) { savedText(chat.saveWord(i.es, i.ru, t, m.text, m.ru), i.es) }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.chat_whole_phrase), style = MaterialTheme.typography.labelMedium)
        SaveButton(savedKey(m.text) in saved) {
            phraseSavedText(chat.savePhrase(m.text, m.ru))
        }
    }
}

/**
 * ❓ «Как сказать…»: ask the Mac mid-chat in Russian or mixed. The answer knows the dialogue; tap an option to put
 * it into the reply, 🔊 to hear it, «＋ учить» to keep it. The questions of this conversation stay here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AskSheet(st: ChatState, onInsert: (String) -> Unit, onClose: () -> Unit) {
    val chat = LecturaApp.instance.chat
    var q by rememberSaveable { mutableStateOf("") }
    val scroll = rememberScrollState()
    // A new question or a fresh answer: show the end of the list.
    LaunchedEffect(st.asks.size, st.asks.count { it.answer != null || it.error.isNotBlank() }) {
        scroll.animateScrollTo(scroll.maxValue)
    }
    // The sheet itself keeps clear of the keyboard (contentWindowInsets handles the IME by default), so no imePadding
    // here: a second one squeezed the question field to a sliver while the keyboard was open.
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.chat_ask_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.chat_ask_desc),
                style = MaterialTheme.typography.bodySmall,
            )
            // The answers shrink and scroll; the question field below always keeps its own height.
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                st.asks.forEachIndexed { i, a ->
                    if (i > 0) HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    AskItem(a, st.saved, onUse = { onInsert(it); onClose() })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = q,
                    onValueChange = { q = it.take(500) },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.chat_ask_hint)) },
                    maxLines = 3,
                )
                TextButton(
                    onClick = {
                        chat.ask(q)
                        q = ""
                    },
                    enabled = q.isNotBlank(),
                ) { Text(stringResource(R.string.chat_ask)) }
            }
        }
    }
}

@Composable
private fun AskItem(a: ChatAsk, saved: Set<String>, onUse: (String) -> Unit) {
    val chat = LecturaApp.instance.chat
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // The question on its own tinted strip: where one answer ends and the next question starts is obvious.
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(8.dp)) {
            Text(
                "❓ ${a.q}",
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        val ans = a.answer
        when {
            ans != null -> {
                ans.options.forEach { o -> AskLine(o, savedKey(o.es) in saved, onUse) }
                if (ans.note_ru.isNotBlank()) Text(ans.note_ru, style = MaterialTheme.typography.bodySmall)
                ans.example?.let { e ->
                    Text(stringResource(R.string.chat_example), style = MaterialTheme.typography.labelMedium)
                    AskLine(e, savedKey(e.es) in saved, onUse)
                }
            }
            a.error.isNotBlank() -> Text(a.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text("  " + stringResource(R.string.chat_mac_thinking), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** One Spanish line of a ❓ answer: tap → into the reply field; 🔊; «＋ учить». */
@Composable
private fun AskLine(p: ChatPair, saved: Boolean, onUse: (String) -> Unit) {
    val chat = LecturaApp.instance.chat
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable { onUse(p.es) }) {
            Text(p.es, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            if (p.ru.isNotBlank()) Text(p.ru, style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = { chat.speak(p.es) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.chat_listen)) }
        SaveButton(saved) { phraseSavedText(chat.savePhrase(p.es, p.ru), p.es) }
    }
}

/** Сколько ждали: текст (первый токен) и озвучка Mac по фразам — для сравнения режимов. */
@Composable
private fun timing(m: ChatMsg): String {
    fun sec(ms: Int) = String.format(Locale.US, "%.1f", ms / 1000f)
    val parts = mutableListOf<String>()
    if (m.firstMs > 0) parts += stringResource(R.string.chat_timing_text, sec(m.firstMs))
    if (m.audioMs.isNotEmpty()) {
        parts += stringResource(R.string.chat_timing_voice, m.audioMs.joinToString(" + ") { sec(it) }) +
            if (m.whisper) " (Whisper)" else ""
    }
    return parts.joinToString(" · ")
}

@Composable
private fun MyBubble(m: ChatMsg, saved: Set<String>) {
    val chat = LecturaApp.instance.chat
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Text(m.text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyLarge)
        }
        if (m.failed) {
            Text(stringResource(R.string.chat_not_delivered), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
        m.fix?.let { f ->
            Row(
                Modifier.widthIn(max = 320.dp).clickable { chat.speak(f.es) }.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text("✏️ ${f.es}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    if (f.ru.isNotBlank()) {
                        Text(f.ru, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.chat_listen), Modifier.padding(start = 6.dp))
                SaveButton(savedKey(f.es) in saved) {
                    phraseSavedText(chat.savePhrase(f.es, f.ru), f.es)
                }
            }
        }
    }
}

/**
 * Hint steps, one per 💡 tap: 1 — single words for the answer (the learner builds the sentence),
 * 2 — + phrase pieces, 3 — + a sample answer, 4 — + all words of the topic at the level.
 * Steps with nothing to show are skipped (e.g. no phrase pieces from an older Mac server); after the last one — closed.
 */
internal fun nextHintLevel(st: ChatState, level: Int): Int =
    (level + 1..4).firstOrNull { l ->
        when (l) {
            1 -> true
            2 -> st.chunks.isNotEmpty()
            3 -> st.sample != null
            else -> st.topic.vocab.isNotEmpty()
        }
    } ?: 0

/** Tap inserts the word, a long press puts it into review (single words as words, pieces as phrases). */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun HintChips(items: List<ChatPair>, onInsert: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chat = LecturaApp.instance.chat
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { h ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    Modifier.combinedClickable(
                        onClick = { onInsert(h.es) },
                        onLongClick = {
                            scope.launch {
                                val msg = if (h.es.trim().contains(' ')) {
                                    phraseSavedText(chat.savePhrase(h.es, h.ru), h.es)
                                } else savedText(chat.saveWord(h.es, h.ru), h.es)
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                    ).padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(h.es, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    if (h.ru.isNotBlank()) Text(h.ru, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HintPanel(st: ChatState, level: Int, onInsert: (String) -> Unit) {
    if (level == 0) return
    val app = LecturaApp.instance
    val vocab by produceState<List<VocabEntry>>(emptyList(), st.topic.id, st.level, level >= 4) {
        if (level < 4) return@produceState
        val levels = when (st.level) {
            "A0", "A1" -> listOf("A1")
            "A2" -> listOf("A1", "A2")
            else -> listOf("A1", "A2", "B1")
        }
        val themes = st.topic.vocab.ifEmpty { listOf("basic") }
        val all = app.curriculum.vocab()
        value = levels.flatMap { l -> all[l]?.themes.orEmpty().filter { it.id in themes }.flatMap { it.words } }
            .distinctBy { it.l }
    }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (st.hints.isNotEmpty()) {
                Text(stringResource(R.string.chat_hint_words), style = MaterialTheme.typography.labelMedium)
                HintChips(st.hints, onInsert)
            } else if (st.busy) {
                Text(stringResource(R.string.chat_hint_wait), style = MaterialTheme.typography.bodySmall)
            }
            if (level >= 2 && st.chunks.isNotEmpty()) {
                Text(stringResource(R.string.chat_hint_chunks), style = MaterialTheme.typography.labelMedium)
                HintChips(st.chunks, onInsert)
            }
            if (level >= 3) {
                st.sample?.let { s ->
                    Text(stringResource(R.string.chat_hint_sample), style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { onInsert(s.es) }) {
                            Text(s.es, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(s.ru, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { app.chat.speak(s.es) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.chat_listen)) }
                    }
                }
            }
            if (level >= 4 && vocab.isNotEmpty()) {
                Text(stringResource(R.string.chat_hint_vocab, st.level), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    vocab.forEach { w ->
                        Text(
                            "${w.l} — ${w.ru}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.clickable { onInsert(w.l) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Микрофон: распознанный текст попадает в поле ввода (его можно поправить перед отправкой).
 * It always listens until the stop tap (pauses to think don't end it, up to [CHAT_MIC_MAX_MS]); [onStart] lets
 * the screen remember the cursor, so the dictation is added there instead of replacing the field.
 * A change of [stopKey] (a message was sent) ends the recording without a result: it must not keep writing
 * into the cleared field or record the partner's reply. The next answer starts with a new tap.
 */
/** How long one answer can be recorded in the chat: time to think included. */
private const val CHAT_MIC_MAX_MS = 180_000L

@Composable
private fun ChatMic(
    bias: List<String>,
    enabled: Boolean,
    stopKey: Int,
    onStart: () -> Unit,
    onPartial: (String) -> Unit,
    onFinal: (String) -> Unit,
) {
    val context = LocalContext.current
    val app = LecturaApp.instance
    val input = remember { SpeechInput(context) }
    var listening by remember { mutableStateOf(false) }
    var level by remember { mutableFloatStateOf(0f) }
    val view = LocalView.current
    DisposableEffect(input) {
        input.onLevel = { level = it }
        onDispose { input.destroy() }
    }
    LaunchedEffect(stopKey) {
        if (listening) {
            input.cancel()
            listening = false
            level = 0f
        }
    }

    fun listen() {
        app.chat.stopAudio()
        SpeechTts.stopAll()
        listening = true
        onStart()
        input.manualStop = true
        input.maxManualMs = CHAT_MIC_MAX_MS
        var buzzed = false
        input.offline = app.prefs.speechOffline
        input.bias = bias.distinct().take(20)
        input.start { ev ->
            when (ev) {
                // Once per answer: after a long pause the recognizer restarts and says «ready» again.
                SpeechInput.Event.Ready -> if (!buzzed) {
                    buzzed = true
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                }
                is SpeechInput.Event.Partial -> onPartial(ev.text)
                is SpeechInput.Event.Final -> {
                    listening = false
                    ev.alternatives.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onFinal)
                }
                is SpeechInput.Event.Error -> {
                    listening = false
                    Toast.makeText(context, ev.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else Toast.makeText(context, context.getString(R.string.chat_mic_permission), Toast.LENGTH_LONG).show()
    }
    IconButton(
        onClick = {
            when {
                listening -> input.stop()
                !input.isAvailable() -> Toast.makeText(context, context.getString(R.string.chat_speech_unavailable), Toast.LENGTH_SHORT).show()
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> listen()
                else -> permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        enabled = enabled || listening,
        colors = if (listening) {
            IconButtonDefaults.iconButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f + (level.coerceIn(0f, 10f) / 20f)),
            )
        } else IconButtonDefaults.iconButtonColors(),
    ) {
        Icon(if (listening) Icons.Filled.Stop else Icons.Filled.Mic, stringResource(if (listening) R.string.chat_mic_stop else R.string.chat_mic_speak))
    }
}

@Composable
private fun SummaryDialog(st: ChatState, onClose: () -> Unit) {
    val app = LecturaApp.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fixes = st.messages.mapNotNull { it.fix }.distinctBy { it.es.lowercase() }
    var saved by remember { mutableStateOf(false) }
    val said = st.messages.count { it.mine && !it.failed }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.chat_summary_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.chat_summary_lines, said))
                if (st.topic.goals.isNotEmpty()) {
                    Text(stringResource(R.string.chat_summary_goals, st.goalsDone.count { g -> st.topic.goals.any { it.id == g } }, st.topic.goals.size))
                    st.topic.goals.forEach { g -> Text((if (g.id in st.goalsDone) "✓ " else "○ ") + goalText(st.topic, g)) }
                }
                if (fixes.isNotEmpty()) {
                    Text(stringResource(R.string.chat_summary_better), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                    fixes.forEach { f -> FixLine(f) }
                }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (fixes.isNotEmpty()) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                val n = app.chat.saveFixes()
                                saved = true
                                Toast.makeText(context, context.getString(R.string.chat_review_added, n), Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = !saved,
                    ) { Text(if (saved) stringResource(R.string.chat_added) else stringResource(R.string.chat_fixes_to_review, fixes.size)) }
                }
                Row {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.chat_continue)) }
                    OutlinedButton(onClick = {
                        onClose()
                        app.chat.end()
                    }) { Text(stringResource(R.string.chat_end)) }
                }
            }
        },
    )
}

@Composable
private fun FixLine(f: ChatPair) {
    val chat = LecturaApp.instance.chat
    Column(Modifier.fillMaxWidth().clickable { chat.speak(f.es) }) {
        Text("• ${f.es}", style = MaterialTheme.typography.bodyMedium)
        if (f.ru.isNotBlank()) Text(f.ru, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
