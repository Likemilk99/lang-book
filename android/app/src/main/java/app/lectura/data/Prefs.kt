package app.lectura.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    private val _fontSize = MutableStateFlow(sp.getFloat("fontSize", 21f))
    val fontSize: StateFlow<Float> = _fontSize.asStateFlow()
    fun setFontSize(v: Float) {
        val c = v.coerceIn(14f, 34f)
        _fontSize.value = c
        sp.edit().putFloat("fontSize", c).apply()
    }

    private val _showRu = MutableStateFlow(sp.getBoolean("showRu", false))
    val showRu: StateFlow<Boolean> = _showRu.asStateFlow()
    fun setShowRu(v: Boolean) {
        _showRu.value = v
        sp.edit().putBoolean("showRu", v).apply()
    }

    // Настройки тренировки
    var reviewAutoWord: Boolean
        get() = sp.getBoolean("reviewAutoWord", true)
        set(v) = sp.edit().putBoolean("reviewAutoWord", v).apply()
    /** Грамматика: читать предложение упражнения вслух при показе и правильный ответ после. */
    var grammarAutoSpeak: Boolean
        get() = sp.getBoolean("grammarAutoSpeak", true)
        set(v) = sp.edit().putBoolean("grammarAutoSpeak", v).apply()
    var reviewAutoExample: Boolean
        get() = sp.getBoolean("reviewAutoExample", false)
        set(v) = sp.edit().putBoolean("reviewAutoExample", v).apply()
    /** "es_ru" — испанское слово спереди, "ru_es" — русское спереди, "mixed" — вперемешку. */
    var reviewDirection: String
        get() = sp.getString("reviewDirection", "mixed") ?: "mixed"
        set(v) = sp.edit().putString("reviewDirection", v).apply()
    /** What review sessions take: "all" (words and phrases, balanced), "words" or "phrases" (ReviewItems). */
    var reviewItems: String
        get() = sp.getString("reviewItems", "all") ?: "all"
        set(v) = sp.edit().putString("reviewItems", v).apply()

    /** "mixed" — смешанные упражнения, "cards" — только карточки. */
    var reviewMode: String
        get() = sp.getString("reviewMode", "mixed") ?: "mixed"
        set(v) = sp.edit().putString("reviewMode", v).apply()

    /** Запись речи заканчивается по кнопке (true) или сама на паузе (false). */
    var speechManualStop: Boolean
        get() = sp.getBoolean("speechManualStop", true)
        set(v) = sp.edit().putBoolean("speechManualStop", v).apply()

    /** Распознавать речь на телефоне (офлайн) вместо Google онлайн. */
    var speechOffline: Boolean
        get() = sp.getBoolean("speechOffline", false)
        set(v) = sp.edit().putBoolean("speechOffline", v).apply()

    /** Последний выбранный уровень во вкладке «Грамматика» ("" — выбрать автоматически). */
    var grammarLevel: String
        get() = sp.getString("grammarLevel", "") ?: ""
        set(v) = sp.edit().putString("grammarLevel", v).apply()

    var rate: Float
        get() = sp.getFloat("rate", 0.8f)
        set(v) = sp.edit().putFloat("rate", v).apply()

    /** Вечернее напоминание, если за день не было занятий. */
    var reminderEnabled: Boolean
        get() = sp.getBoolean("reminderEnabled", true)
        set(v) = sp.edit().putBoolean("reminderEnabled", v).apply()
    /** Время напоминания: минут от полуночи (по умолчанию 20:00). */
    var reminderMinutes: Int
        get() = sp.getInt("reminderMinutes", 20 * 60)
        set(v) = sp.edit().putInt("reminderMinutes", v.coerceIn(0, 24 * 60 - 1)).apply()

    /** «Мои фразы» через сервер на Mac: код с экрана pipeline/server.py. */
    var macCode: String
        get() = sp.getString("macCode", "") ?: ""
        set(v) = sp.edit().putString("macCode", v).apply()
    /** Адрес сервера вручную («192.168.1.5:8765»), если телефон не находит Mac сам; "" — искать через Bonjour. */
    var macAddress: String
        get() = sp.getString("macAddress", "") ?: ""
        set(v) = sp.edit().putString("macAddress", v).apply()
    /** Где Mac нашёлся в последний раз — пробуем, если Bonjour молчит. */
    var macLastHost: String
        get() = sp.getString("macLastHost", "") ?: ""
        set(v) = sp.edit().putString("macLastHost", v).apply()

    /** This install's random id: the Mac keeps the snapshot of one phone only (pipeline/userstate.py). */
    val deviceId: String
        get() = sp.getString("deviceId", null) ?: java.util.UUID.randomUUID().toString().also {
            sp.edit().putString("deviceId", it).apply()
        }

    /** The last successful progress sync with the web version (ProgressSync), ms. */
    var progressSyncAt: Long
        get() = sp.getLong("progressSyncAt", 0L)
        set(v) = sp.edit().putLong("progressSyncAt", v).apply()

    /** «Живой разговор»: уровень, голос собеседника ("none" | "phone" | "mac"), проверка Whisper, своя тема. */
    var chatLevel: String
        get() = sp.getString("chatLevel", "A1") ?: "A1"
        set(v) = sp.edit().putString("chatLevel", v).apply()
    var chatVoice: String
        get() = sp.getString("chatVoice", "phone") ?: "phone"
        set(v) = sp.edit().putString("chatVoice", v).apply()
    /** Голос Mac: проверять каждое предложение Whisper (до 3 попыток) — медленнее, для сравнения. */
    var chatWhisper: Boolean
        get() = sp.getBoolean("chatWhisper", false)
        set(v) = sp.edit().putBoolean("chatWhisper", v).apply()
    /** Голосовой ответ в разговоре отправляется сразу после распознавания (без правки в поле). */
    var chatAutoSend: Boolean
        get() = sp.getBoolean("chatAutoSend", false)
        set(v) = sp.edit().putBoolean("chatAutoSend", v).apply()
    /** «Истории»: the last story chains from the Mac (StoryChains JSON), shown when the Mac is away. */
    var chatChains: String
        get() = sp.getString("chatChains", "") ?: ""
        set(v) = sp.edit().putString("chatChains", v).apply()

    /** «Для вас»: suggested topics (SuggestedTopics JSON). */
    var chatSuggested: String
        get() = sp.getString("chatSuggested", "") ?: ""
        set(v) = sp.edit().putString("chatSuggested", v).apply()

    /** Last topic stats from the Mac (TopicStats JSON), shown when the Mac is away. */
    var chatStats: String
        get() = sp.getString("chatStats", "") ?: ""
        set(v) = sp.edit().putString("chatStats", v).apply()

    var chatCustomTopic: String
        get() = sp.getString("chatCustomTopic", "") ?: ""
        set(v) = sp.edit().putString("chatCustomTopic", v).apply()

    /** Card pictures: 1 = cached Pixabay photos were re-checked against ARASAAC pictograms once. */
    var wordImagesVersion: Int
        get() = sp.getInt("wordImagesVersion", 0)
        set(v) = sp.edit().putInt("wordImagesVersion", v).apply()

    fun bundledHash(name: String): String? = sp.getString("bundledHash:$name", null)
    fun setBundledHash(name: String, hash: String) = sp.edit().putString("bundledHash:$name", hash).apply()

    /** Аудиоуроки: темы, отмеченные для прослушивания по кругу (id из LessonSources). */
    var lessonSelection: Set<String>
        get() = sp.getStringSet("lessonSelection", emptySet()).orEmpty().toSet()
        set(v) = sp.edit().putStringSet("lessonSelection", v).apply()

    /** «Пары на время»: the mode ("text" / "audio"), saying the matched word, the best points per mode. */
    var pairsMode: String
        get() = sp.getString("pairsMode", "text") ?: "text"
        set(v) = sp.edit().putString("pairsMode", v).apply()
    var pairsSpeak: Boolean
        get() = sp.getBoolean("pairsSpeak", true)
        set(v) = sp.edit().putBoolean("pairsSpeak", v).apply()
    fun pairsBest(mode: String): Int = sp.getInt("pairsPoints:$mode", 0)
    fun setPairsBest(mode: String, v: Int) = sp.edit().putInt("pairsPoints:$mode", v).apply()

    /** «Пары на время»: words matched without a mistake → when (ms), so the next games take other words first. */
    var pairsRecent: Map<String, Long>
        get() = sp.getString("pairsRecent", "").orEmpty().lineSequence().mapNotNull { line ->
            val tab = line.lastIndexOf('\t')
            if (tab <= 0) null else line.substring(tab + 1).toLongOrNull()?.let { line.substring(0, tab) to it }
        }.toMap()
        set(v) = sp.edit().putString("pairsRecent", v.entries.joinToString("\n") { "${it.key}\t${it.value}" }).apply()

    fun deletedBundled(): Set<String> = sp.getStringSet("deletedBundled", emptySet()).orEmpty()
    fun markBundledDeleted(name: String) {
        sp.edit().putStringSet("deletedBundled", deletedBundled() + name).apply()
    }
}
