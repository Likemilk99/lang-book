# Architecture

## Principles
- **Content is prepared on the Mac.** Python scripts in `pipeline/` call `claude -p --json-schema` (helper `claude_json` in `prepare_book.py`) on the user's Claude subscription. There is no API key, and the app makes no LLM calls.
- **The app works offline.** Books, phrasebooks, scenarios and the syllabus are JSON with every translation precomputed. Network is used only for:
  - one-time downloads: book narrator packs (GitHub Release `audio`) and card pictures (ARASAAC pictograms, Pixabay photos);
  - the optional server on the Mac in the home network: «Мои фразы» ([my-phrases.md](my-phrases.md)) and «Живой разговор» ([live-chat.md](live-chat.md)). The conversation's LLM calls happen on the computer running the server (Claude Code, or a local model in Ollama when there is no Claude), not in the app. The server runs on macOS and Windows: [home-server.md](home-server.md).
- **Audio.**
  - Pre-generated narrator audio (Qwen3-TTS on the Mac) for book text, phrasebooks and scenarios.
  - The Android system TTS (es-ES) for everything else and as a fallback.
  - See [narrator-audio.md](narrator-audio.md).
- **Personal tool, not a product.** No onboarding, paywall, accounts or catalog. Features are prioritised for one user: a native Russian speaker at A0–A1 who lives in Spain and uses a Pixel 8 Pro. The main goal is speaking in everyday situations as soon as possible.

## Stack
- **Android:** Kotlin, Jetpack Compose (Material3), Room, WorkManager, Navigation Compose, kotlinx.serialization, OkHttp. No DI: singletons live in `LecturaApp` (`LecturaApp.instance`).
- **Web version:** Svelte 5 + TypeScript + Vite in `web/`, served by `pipeline/server.py` ([web.md](web.md)). Its actions reach the phone as ops applied through `UserData` ([progress-sync.md](progress-sync.md)).
- **Mac:** Python 3 scripts in `pipeline/`. Audio and the «Мои фразы» server run in their own venv (`pipeline/.cache/audio-venv`, created automatically by `uv`) with mlx-audio, mlx-whisper and aiohttp. Without MLX (Windows, Intel Mac) the server uses `pipeline/.cache/server-venv` (aiohttp, zeroconf) and has no voice of its own.

## Package map (`android/app/src/main/java/app/lectura/`)

| Package | Contents |
|---|---|
| `model/` | JSON contracts shared with the pipeline: `Book`, `Curriculum`, `Phrasebook`, `Scenario`, `Personal`, `LiveChat`, `Tags` |
| `data/` | Room (`Db.kt`), `UserData` (all user-data writes), repositories (books, curriculum, phrasebook, scenarios, personal), `DailyPlan`, `Srs`, `Memory`, `BookStats`, `UserProgress`, `Expressions`, `Listening`, `LessonSources`, `MacLink`, `LiveChat`, `Prefs` |
| `playback/` | `Player` (book reading + system TTS), `PlaybackService`, `Lessons` + `LessonService` (audio lessons), `ClipPlayer`, `SpeakEs` |
| `speech/` | Recognition (`Speech.kt`: `SpeakButton`, `SpeechMatch`), `SpeechTts`, `SpanishNumbers` |
| `review/` | Mixed review session: `ExerciseBuilder`, exercise views, `ReviewViewModel`, `SessionBatch`, `TextMatch` |
| `pairs/` | «Пары на время»: `PairsGame` (logic), `PairsScreen` + `PairsViewModel` ([pairs-game.md](pairs-game.md)) |
| `images/` | Word card pictures: ARASAAC pictograms, Pixabay photos |
| `reminder/` | Daily reminder (WorkManager) |
| `ui/` | Screens; `ui/grammar/` holds the grammar topics |

## Tabs and navigation
- `MainActivity` has five tabs: **Главная · Говорить · Повторение · Словарь · Статистика** (`stats`, study time: [home-and-progress.md](home-and-progress.md)). The start destination is `home`. The review tab shows a badge with the number of due items.
- Library and Grammar are sections opened from Home and have «Назад».
- Helpers: `NavHostController.openTab(route)` switches tabs; `openRoute(route)` switches to a tab or pushes a screen.
- Routes: `library`, `grammar`, `grammar/{id}`, `grammar/{id}/practice`, `progress`, `settings`, `bookstats/{id}`, `reader/{id}`, `questions/{id}/{ch}`, `speak/{id}/{ch}/{mode}`, `phrasebook/{level}[/{theme}[/train]]`, `scenario/{id}[/{step}]`, `chat`, `mine`, `mine/train`, `lessons`, `listen`, `pairs`.

## Language
- Spanish is Peninsular only (vosotros, Spain vocabulary).
- The interface is in English or Russian (system language or Settings): [interface-language.md](interface-language.md).
- The translations in the content are in Russian.
- Content focuses on conversational Spanish and dialogues.
