# Web version

A browser version for practising on the computer when the phone is not at hand (for example, its battery is flat). It is served by the home server (`pipeline/server.py`) and runs on the same computer: `http://localhost:8765`.

## Scope (stage 1)
- **«Тема дня»** on Home, as on the phone ([home-and-progress.md](home-and-progress.md)): the newest «Для вас» topic not practised yet; a click starts it.
- **«Живой разговор»** ([live-chat.md](live-chat.md)): topics, «Для вас», «Истории», «Перед разговором», hints, ❓, word lookup, the summary, the Mac voice or the browser voice, speech recognition.
- **«Чтение»:** the library (level filter, «Оригиналы», «Продолжить»), the reader with the narrator's voice, word lookup, chapter phrases, glossary and questions. Details below.
- **«Тренажёр слуха»:** «Понять на слух» and «Диктант», as on the phone. Details below.
- **«Повторение»** with the phone's cards, and **«＋ учить»** in the reader and the chat: shared with the phone through the op journal ([progress-sync.md](progress-sync.md)). The reading position and the day's stats (answers, speaking, sentences read) are shared too.
- **«Грамматика»:** the topics, the theory and the practice, as on the phone; a finished session goes to the phone as a `grammar` op. Details below.
- **«Время занятий»:** time on study screens is counted like on the phone and goes to the phone as `time` ops ([home-and-progress.md](home-and-progress.md)).
- **Not recorded yet:** chapter questions, the listening trainer's answers. Syncing progress between the phone and the web version is a later stage.
  - The server still keeps its own records of a web conversation, the same as for the phone: the journal, the learner profile, topic stats and story chain progress ([learner-progress.md](learner-progress.md)). So they show up on the phone too.
  - The words for a conversation come from the last progress snapshot the phone sent (`POST /progress`).

## Stack
- Svelte 5 (runes) + TypeScript + Vite, in `web/`. No UI kit, no router (hash routes `#/`, `#/chat`).
- `web/dist` is not committed. `ensure_web()` in `server.py` builds it at server start when the sources are newer than `dist/index.html` (`npm ci` when `package-lock.json` changed, then `npm run build`). Without Node the server prints a hint and works for the phone as before.
- `Lectura Server.command` finds `npm` from Homebrew or nvm: a double-clicked script doesn't read `~/.zshrc`.

## Code map (`web/src/`)

| File | Contents |
|---|---|
| `lib/api.svelte.ts` | `conn` state, `post`/`get`, login, the WebSocket `/ws` with reconnect |
| `lib/chat.svelte.ts` | `LiveChat`: a port of `data/LiveChat.kt` (turns, WebSocket events, the play queue, ❓, word lookup, restart after a server restart) |
| `lib/audio.ts` | One `<audio>` element for the Mac clips, `speechSynthesis` es-ES for the browser voice, `unlock()` |
| `lib/speech.ts` | Speech recognition (Web Speech API, `es-ES`) |
| `lib/settings.svelte.ts` | Settings in `localStorage`: level, voice, rate, auto-send, manual stop, the custom topic, the theme, cached stats |
| `lib/text.ts` | `dropNumberGloss`, `topicStatText`, `nextHintLevel`, `tokens`, `newId` — the same behaviour as the Kotlin code |
| `lib/topics.json` | The 13 scenes = `CHAT_TOPICS` |
| `lib/books.ts` | The book format (= `model/Book.kt`), `computeSpaces` (the same spacing rules), `sentenceText` |
| `lib/reader.svelte.ts` | The reader's player and the reading position per book (`localStorage`) |
| `lib/match.ts` | Answer checking = `TextMatch` (`same`, `sameLoose`), `SpeechMatch.compare`, `SpanishNumbers`; `match.test.ts` has the Kotlin tests' cases |
| `lib/listening.ts` | Listening sessions = `data/Listening.kt` (`questions` with distractors from the same scenario first) |
| `lib/grammar.ts` | Grammar: the format (= `model/Curriculum.kt`), `GrammarLogic` (picking, gaps, checking), `topicStatus`, `nextTopic` (= `DailyPlan.nextGrammar`), `sessionResult` (= `grammarSessionResult`); `grammar.test.ts` has the Kotlin test's cases |
| `lib/studyTime.ts`, `lib/studyTimer.svelte.ts` | «Время занятий»: route → kind, the idle cut-off, the time waiting in `localStorage`; the timer (input, visibility, `time` ops); `studyTime.test.ts` |
| `lib/grammarData.ts`, `lib/grammarSpeech.ts` | The topics from the server (cached per page), reading exercises aloud with a pause in the gap |
| `screens/`, `components/` | Login, Home, topic picker, the chat room, brief, hints, ❓, mic, summary; library, reader, word panel, chapter quiz |

## Theme
- Light and dark colors are CSS variables in `app.css`. The theme toggle (`components/ThemeToggle.svelte`: 🌓 as in the system → 🌙 dark → ☀️ light) is on Home, in the reader and in the chat room.
- «Как в системе» follows `prefers-color-scheme`; a chosen theme sets `<html data-theme>`. An inline script in `index.html` applies the saved theme before the first paint, so a dark page doesn't flash white.
- Use the variables instead of fixed colors (`--warn` for amber verdicts).

## Server side (`pipeline/server.py`)
- **Login:** `POST /web/login {code}` checks the same 6-digit code as the phone (with the same slow-down on wrong codes) and sets the `lectura` cookie (HttpOnly, SameSite=Strict, a year). The browser can't send the `X-Lectura-Code` header on a WebSocket or an `<audio src>`, so the `auth` middleware accepts the header or the cookie.
- **Public without the code:** `GET /`, `/index.html`, `/favicon.svg`, `/assets/*` (the page holds no data) and `POST /web/login`.
- **`GET /web/info`:** `{audio, llm, about}` — whether the Mac voice is on, who writes the texts, how many «Обо мне» answers the server has.
- **«Для вас» lives on the server** (`POST /chat/suggested`, `/chat/suggested/dismiss`; see [live-chat.md](live-chat.md)). On Home and the topic picker the web version asks for new topics by itself once a day (`autoSuggest`, one try per page load) unless the server already has some from today — from the phone or the browser — so the two don't both pay for a model call. ✕ removes a topic on the server (the phone keeps its own copy).
- **`POST /web/vocab {level, themes}`:** the words of the topic's vocab themes at the chat level (the 4th hint step), like `HintPanel` on the phone.
- **«Обо мне» (`about_of`):** the phone always sends `about`. A request without the key (the web version) gets the answers translated on this computer (`stored_about`: `personal.py` results, the latest per question).
- `/ws` logs «💻 браузер» or «📱 телефон» (by the header).

## Reading
- **Books** are the ones the app bundles (`android/app/src/main/assets/books/`). The narrator packs are the local ones made by `audio.py` (`books/.work/audio/<id>.zip`); nothing is downloaded from the GitHub release.
- **`GET /web/books`:** the library without the text (chapters with sentence counts, `narrator` = a pack exists).
- **`GET /web/book/<id>`:** the book JSON plus `voiced` — sentences `<chapter>_<sentence>` whose clip matches the current text (`token_hash`, the same as `audio.py` and `BookAudio`), so a changed sentence falls back to the browser voice as on the phone — and `dict`, the dictionary translations of its lemmas (`lexicon()` = `Lexicon.of`: `assets/lemmas.json`, the curriculum vocab wins).
- **`GET /web/book/<id>/audio/<c>_<s>.m4a`:** the clip read straight from the zip.
- **Reader:** click a word → its translation here, the dictionary form and its dictionary translation, the grammar note, the sentence with its translation, «▶ Читать отсюда». Player: ▶/⏸ (Space), ⏮/⏭ (←/→), speed 0.8–1.15×, 🎙 while the narrator reads, the current sentence's translation in the bar; it reads to the end of the chapter and keeps the sentence in view. «перевод под предложениями» shows every translation.
- **Chapter tabs:** «Фразы» (`phrases`), «Словарик» (`glossary`), «Вопросы» (`questions` + `replies`, checked at once, not saved).
- **Not yet:** multi-word expressions (`ExpressionIndex`), saving words, shadowing / role-play.

## Review (`screens/Review.svelte`, `lib/session.svelte.ts`)
- The same session as on the phone (`ReviewViewModel`): a batch of up to 20 (`pickBatch` = `SessionBatch`), the exercise ladder by stage (`exercises.ts` = `ExerciseBuilder`), «Снова» comes back 3–5 exercises later with another type, up to 3 chapter dialogs in mixed mode, extra practice (`pickForPractice`), «Что повторять» (all / words / phrases), cards only, the cards' direction, reading the word / example aloud.
- Exercises: flash card (grades 1–4 with the interval), listen and repeat, say it, by the pattern, cloze with choices / typed, listen and choose, build the sentence, dialog reply. The outcomes are the phone's (`Outcome`: first try → GOOD +1, second try / accents → HARD 0, wrong / «Не знаю» → AGAIN −1). Speaking ones need Safari's recognition; without it they are not offered.
- **«Пары на время»** (`screens/Pairs.svelte`, `lib/pairs.ts`, `#/pairs`): the same game as on the phone; only «В повторение» writes (op `practice`) ([pairs-game.md](pairs-game.md)).
- **`GET /web/review-pool`** (`review_pool`, cached): unique book words for distractors, chapter dialogs by book and chapter (the web version takes the chapters up to the phone's reading position), phrasebook phrases with patterns and which narrator clips exist (`phraseClip` = `speakEs`).
- Not in the web version: word pictures.

## Listening trainer (`screens/Listen.svelte`)
- **`GET /web/listening`** (`listening_pools`): dictation phrases from the A0 and A1 phrasebooks (with a space, as on the phone), and «понять на слух» items — the other person's scenario lines and the «понять» items, grouped by scenario. `clip` names a bundled narrator clip, served by **`GET /web/clip/<phrasebook|scenarios>/<name>.m4a`**; without one the browser voice reads.
- **Differences from the phone:** dictation has no review phrases (the phone puts the learner's own first) and a choice of A0 / A1; nothing is recorded (`recordFreeExercise`, a missed review phrase going back to review).
- Speed 0.8 / 1.0 / 1.2, «один раз». Dictation: type or say it (the mic), the verdict as on the phone (exact / accents / «пропущено немного» / % of words), missed words red. Keys: 1–4 answer, Enter next, R replay.

## Sound and speech
- **Speech recognition:** the Web Speech API. In Safari it is Apple's recognizer (the one dictation uses); Chrome sends the audio to Google, so Safari is the browser to use. `es-ES` regardless of the system language, interim text goes into the field, up to 3 alternatives.
  - The mic needs `localhost` or HTTPS, so open the page on the computer running the server. From another computer on plain `http://` the mic is blocked; typing and macOS dictation in the field still work.
  - «Микрофон слушает, пока не нажмёте «стоп»» = `continuous` (otherwise it ends at the first pause). Browsers end even a continuous session after some silence, so `listen` then starts a new one and joins the pieces, up to `maxMs` (60 s by default). `⌥ Space` toggles the mic.
  - In the chat room the mic always listens until «■» (time to think, up to 3 min) and adds the dictation at the cursor of the reply field (or over the selection) through `spliceDictation` (`lib/text.ts`, the same rule as the phone), instead of replacing the field.
  - `service-not-allowed` → turn on Dictation in System Settings → Keyboard.
- **Voices:** «Без звука», «Голос браузера» (`speechSynthesis`, an es-ES voice from `lib/voices.svelte.ts`: Premium/Enhanced/Siri first, a natural voice of the wrong gender before a robotic macOS «Eloquence» one of the right gender — Eddy, Reed, Rocko… — so without «Jorge» male characters get Mónica). Browsers fill the voice list after the page loads (Safari sometimes without `voiceschanged`), so the list is polled for ~5 s before «no Spanish voice» is shown, «Голос Mac» (WAV clips from `/chat/audio/`, fetched as blobs so 🔊 replays them after the server deleted them).
- **Safari autoplay:** sound plays only after a click. `unlock()` runs inside the clicks that start or continue a conversation, and every clip plays through the same `<audio>` element.

## Develop and check
- `cd web && npm run dev` — hot reload on `http://localhost:5173`; the API goes to the running server on 8765 (`vite.config.ts` proxy).
- `npm run check` (svelte-check + tsc), `npm test` (vitest: `lib/text.test.ts`, the same cases as `LiveChatTest.kt`).
- `LiveChatTest.webTopicsMatch` (Android unit tests) fails when `CHAT_TOPICS` and `web/src/lib/topics.json` differ: a new scene goes into both.

## Grammar (`screens/Grammar*.svelte`, `components/grammar/`, `#/grammar`)
- **Content:** `GET /web/grammar` (`grammar_index`: levels with topic id, titles, summary, exercise count, related) and `GET /web/grammar/<id>` (`grammar_topic`: the topic as the app reads it plus `level`). Both read `assets/curriculum/grammar_*.json`, the files the app bundles.
- **List** (`#/grammar`): «Пора повторить» / «Следующая тема» (= the plan's grammar step), level chips with the number due (the level is kept in `settings.grammarLevel`), the level header (mastered, started, accuracy, due) and each topic's status.
- **Topic** (`#/grammar/<id>`): the summary, «Ваш прогресс», the sections with **bold** and tables, examples (🔊), common mistakes, related topics, «Практиковать».
- **Practice** (`#/grammar/<id>/practice`): 10 exercises picked like on the phone (the learner's words from the snapshot, recent ones avoided), choice / input / build / transform, «Показать перевод», 🔊 auto-reading (`settings.grammarAutoSpeak`), keys 1–9 and Enter. The result: score, the topic's stage before → after, the next review, the mistakes.
- **Saving:** the session goes as one `grammar` op ([progress-sync.md](progress-sync.md)) only when the phone's snapshot comes from app 0.16.10 or newer (`GRAMMAR_OP_VERSION`): an older app would stop at the op and hold back every op after it. Otherwise the result is shown with «не сохранён» and why.

