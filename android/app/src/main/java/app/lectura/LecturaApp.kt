package app.lectura

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.room.Room
import app.lectura.data.AppDatabase
import app.lectura.data.BookAudio
import app.lectura.data.BookRepository
import app.lectura.data.CurriculumRepository
import app.lectura.data.LexiconRepository
import app.lectura.data.LiveChat
import app.lectura.data.MIGRATIONS
import app.lectura.data.MacLink
import app.lectura.data.PersonalRepository
import app.lectura.data.PhrasebookRepository
import app.lectura.data.ProgressSync
import app.lectura.data.ProgressSyncWorker
import app.lectura.data.ScenarioRepository
import app.lectura.data.Prefs
import app.lectura.data.UserData
import app.lectura.data.WordChecks
import app.lectura.images.ArasaacApi
import app.lectura.images.ImageDownloader
import app.lectura.images.PixabayApi
import app.lectura.images.WordImageRepository
import app.lectura.playback.PlaybackService
import app.lectura.playback.LessonPlayer
import app.lectura.playback.Player
import app.lectura.reminder.Reminder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LecturaApp : Application() {
    lateinit var prefs: Prefs
    lateinit var db: AppDatabase
    lateinit var books: BookRepository
    lateinit var bookAudio: BookAudio
    lateinit var userData: UserData
    lateinit var curriculum: CurriculumRepository
    /** Словарные переводы начальных форм (для карточек слов). */
    lateinit var lexicon: LexiconRepository
    lateinit var phrasebook: PhrasebookRepository
    lateinit var scenarios: ScenarioRepository
    lateinit var personal: PersonalRepository
    /** «Мои фразы» по Wi-Fi: сервер pipeline/server.py на Mac. */
    lateinit var mac: MacLink
    /** «Живой разговор» с персонажем на Mac. */
    lateinit var chat: LiveChat
    /** Progress sync with the web version through the Mac (docs/progress-sync.md). */
    lateinit var progressSync: ProgressSync
    /** «Проверить перевод» on review cards, checked on the Mac (docs/review.md). */
    lateinit var wordChecks: WordChecks
    lateinit var lessons: LessonPlayer
    lateinit var player: Player
    lateinit var wordImages: WordImageRepository
    /** «Время занятий»: time on study screens (docs/home-and-progress.md). */
    lateinit var studyTimer: app.lectura.data.StudyTimer

    /** Для коротких записей, которые должны завершиться, даже если экран уже закрыт. */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // First, so even a crash during start-up is written down (sent to the Mac by ProgressSync).
        app.lectura.data.CrashReports(java.io.File(filesDir, "crashes"))
            .install("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        instance = this
        prefs = Prefs(this)
        // Никакого fallbackToDestructiveMigration: при отсутствии миграции лучше упасть, чем стереть прогресс.
        db = Room.databaseBuilder(this, AppDatabase::class.java, "lectura.db")
            .addMigrations(*MIGRATIONS)
            .build()
        curriculum = CurriculumRepository(this)
        lexicon = LexiconRepository(this, curriculum)
        userData = UserData(this, db, lexicon)
        phrasebook = PhrasebookRepository(this)
        scenarios = ScenarioRepository(this)
        personal = PersonalRepository(this, db, userData, phrasebook)
        mac = MacLink(this, prefs, db, personal, applicationScope)
        chat = LiveChat(this, mac, prefs, db, userData, lexicon)
        progressSync = ProgressSync(this, prefs, db, userData, mac, applicationScope)
        wordChecks = WordChecks(prefs, db, userData, mac, applicationScope).also { it.start() }
        applicationScope.launch { runCatching { personal.sync() }.onFailure { Log.w("LecturaApp", "personal sync", it) } }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { userData.onAppStart() }.onFailure { Log.e("LecturaApp", "data upgrade failed", it) }
        }
        books = BookRepository(this, prefs)
        bookAudio = BookAudio(this)
        player = Player(this)
        lessons = LessonPlayer(this)
        studyTimer = app.lectura.data.StudyTimer(
            scope = applicationScope,
            write = { day, kind, ms -> userData.addStudyTime(day, kind, ms) },
            mediaActive = { player.state.value.playing || lessons.state.value.playing },
        )
        val http = okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        wordImages = WordImageRepository(
            db.wordImages(),
            PixabayApi(http, BuildConfig.PIXABAY_API_KEY),
            ArasaacApi(http),
            ImageDownloader(http, java.io.File(filesDir, "word_images")),
        )
        // «Проверить перевод» changed a word's meaning: its automatically picked picture is searched again.
        applicationScope.launch {
            wordChecks.changed.collect { c -> if (!c.isPhrase) wordImages.retranslate(c.lemma.ifBlank { c.word }, c.ru) }
        }
        if (prefs.wordImagesVersion < 1) applicationScope.launch {
            runCatching { wordImages.retryWithPictograms() }
                .onSuccess { prefs.wordImagesVersion = 1 }
                .onFailure { Log.w("LecturaApp", "word images re-check", it) }
        }
        createNotificationChannels(this)
        runCatching { ProgressSyncWorker.schedule(this) }.onFailure { Log.w("LecturaApp", "cannot schedule progress sync", it) }
        runCatching { Reminder.schedule(this) }.onFailure { Log.w("LecturaApp", "cannot schedule reminder", it) }
    }

    fun startPlaybackService() {
        try {
            startForegroundService(Intent(this, PlaybackService::class.java))
        } catch (e: Exception) {
            // Например, запуск из фона запрещён системой — чтение всё равно идёт, просто без уведомления.
            Log.w("LecturaApp", "cannot start playback service", e)
        }
    }

    companion object {
        const val CHANNEL_PLAYBACK = "playback"

        /**
         * Playback and reminder channels. Re-creating a channel only updates its name, so MainActivity calls
         * this again on start: the names follow the interface language.
         */
        fun createNotificationChannels(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_PLAYBACK, ctx.getString(R.string.app_playback_channel), NotificationManager.IMPORTANCE_LOW),
            )
            Reminder.createChannel(ctx)
        }

        lateinit var instance: LecturaApp
            private set
    }
}
