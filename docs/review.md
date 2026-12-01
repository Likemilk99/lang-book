# Review and vocabulary

The web version runs the same session in the browser; its answers reach the phone through the op journal ([web.md](web.md), [progress-sync.md](progress-sync.md)).

## Items
- **What becomes an item:** saved words and phrases (Room `words`) are review items. `SavedWord.ref` links a phrase to a phrasebook, scenario or «Мои фразы» phrase id, so narrator audio and templates can be found.
- **One card per word** (`data/WordCards.kt`, since 0.14):
  - A word card is keyed by its dictionary form (`Token.l`, lowercased; accents and ñ kept): hablo, hablamos and habla all go to the card **hablar**.
  - Each form the user saved is a `WordExample` in `SavedWord.examples` (form, sentence, its translation, grammar, book). Saving another form of a saved word adds an example instead of a new card (`UserData.saveWord` → `SaveResult.EXAMPLE_ADDED`, toast «Уже в словаре — добавлен пример»).
  - Cards saved before 0.14 have no `examples`; their single example is `sentence`/`sentenceRu` with `word` as the form (`allExamples`).
  - Words can also be saved from «Живой разговор» (`bookId` «chat», the chat line as the example; see [live-chat.md](live-chat.md)).
  - Card translation is the dictionary one (`Lexicon`): curriculum vocab first, then `assets/lemmas.json` (`pipeline/lemmas.py`), otherwise the contextual `Token.ru`.
  - `UserData.consolidateWords()` merges cards with the same dictionary form: the most advanced card (stage, interval, reps) keeps its schedule, all examples move to it. It runs once on upgrade to 0.14 (after a safety copy `Android/data/app.lectura/files/backup-before-0.14.json`) and after every backup import. It also runs on every app update, so saved cards pick up dictionary fixes from `pipeline/vocab_fixes.json` (card `ru` is replaced by the `Lexicon` translation; schedules are kept). Phrases are never merged.
- **Matching:** words are matched by both form and lemma (`vocabIndex`).
- **Bulk adding:** «Учить все» (chapter glossary, phrasebook theme) and «Мои фразы» go through `UserData.addPhrases(phrases, label)`.

## Scheduling
- `data/Srs.kt`: SM-2.
- «Знаю» = stage 3, interval 7 days.
- `data/Memory.kt`: recall estimate on the FSRS curve. It is used to pick words for extra practice and for «Память словаря» (`ui/MemoryCard`).
- Extra practice doesn't change the schedule when the answer is right; a wrong answer sends the word back into regular review (`UserData.recordPractice`).
- **Settings for both kinds of session:** mode (mixed / cards only), card side and auto-speech are the same block (`SessionSettings` in `SessionViews.kt`) and are remembered in `Prefs`.
- **Card side** (`ExerciseBuilder.spanishFront`): stage 0 — Spanish first, stages 3–4 — Russian first, stages 1–2 and 5+ — as set («Вперемешку» by default; it used to be «Испанский → русский», which made ~75 % of cards Spanish side first). A card has one schedule for both sides; there are no per-side stats.
  - **A failed card keeps its side:** «Снова» on a flash card requeues it with the same side (`Entry.Word.spanishFront`, web: `front`). Otherwise a miss in RU→ES lowered the stage, the card came back ES→RU and an easy answer raised the stage again.
  - Planned review: `SetupPanel` shows them before «Начать»; «Дополнительная практика» there starts with them.
  - When nothing is due or a batch is finished, «Дополнительная практика» opens `SetupPanel(practice = true)` (`ReviewViewModel.practiceSetup`; «Назад» / system back closes it). After a practice, «Ещё практика» starts right away with the same settings, and «Параметры: … · изменить» reopens them.

- **«⏱ Пары на время»** on the review tab opens a timed matching game on the saved words; it doesn't touch the schedule ([pairs-game.md](pairs-game.md)).

## Session (`review/`)
- **Batch size:** a session is at most 20 words and phrases combined (`SessionBatch`). Reviewed and most overdue items come first, with at least 5 new ones (oldest added first). After it, «Ещё подход» takes the next 20.
- **Words vs phrases:** phrases take at most 8 of 20 (`MAX_PHRASES`, 40 %) while words are waiting; with fewer words they fill the rest. The «at least 5 new» floor is shared between the two, not doubled. This keeps many lines saved from «Живой разговор» from crowding out the words.
- **«Что повторять»** (`ReviewItems`, `Prefs.reviewItems`): «Всё» (balanced as above), «Слова» or «Фразы», with the counts the session could take now. It applies to planned review, «Ещё подход» and extra practice; the review badge and the daily plan still count everything.
- **Ladder:** `ExerciseBuilder` picks the exercise by the item's stage (ladder 0–6, `internal fun ladder(stage, phrase)`) and alternates types.

| Type | When |
|---|---|
| Listen and repeat (`LISTEN_REPEAT`) | Stages 0–2 — speaking starts from the first day |
| Flashcard, listen and choose, fill-in from options, fill-in by typing, sentence building | By stage |
| Say it aloud (`SAY_ES`) | Stage 3+ |
| Say by template (`PATTERN_SAY`, phrases with a `pattern`: «Quería ___.» + slot variant) | Stage 3+ |
| Dialogue reply | Phrases from book dialogues |

- **Speaking weight:** speaking exercises are twice as likely for phrases.
- **Examples rotate:** `ExerciseBuilder.withNextExample` gives each exercise an example other than the one shown last time (it is kept in `sentence`). The cloze blanks the form from the example (`SavedWord.form`: «Nosotros ___ mucho» → hablamos), so one card trains the conjugated forms in context. The flashcard shows the dictionary form with «в тексте: hablamos».
- **Cloze rule:** a cloze is skipped when it would blank out the whole sentence.
- **Exercise views:** `ChoiceExercises.kt`, `InputExercises.kt`, `SpeakExercises.kt` (`ListenRepeatView`, `PatternSayView`), `FlashCard.kt`.
- **Common.kt:** `ListenButtons` and `FeedbackPanel` play via `speakEs`, so phrases get the narrator.
- **ReviewViewModel:** loads the phrase map into the pool and prefetches card pictures for the next 5 words ([word-images.md](word-images.md)).

## «Проверить перевод»
When the learner doubts a card's translation, the (!) in the top-right corner of a flashcard (shown once the translation is visible) asks the Mac to re-check it. The review goes on; the fix lands on the card in the background.
- **Phone:**
  - `data/WordChecks.kt` (app-level, started in `LecturaApp`), UI in `review/WordCheckButton.kt`.
  - A request is a `WordCheck` row (Room `word_checks`, status pending), written by `UserData.requestCheck`. It survives leaving home and closing the app.
- **Sending:** pending checks go to `POST /words/check` whenever the Mac is reachable:
  - when the WebSocket connects;
  - right after a tap;
  - in the hourly `ProgressSyncWorker`.
  While a check waits, `ReviewScreen` holds `MacLinkWhileVisible`. Without pending checks it doesn't, so there is no Bonjour searching away from home.
- **Answers:** WS `check.done` / `check.error`, or from the server's cache on the next send. They are applied by `UserData.applyCheck`, only while the card still has the translation that was sent.
  - `ok` — nothing changes.
  - `incomplete` — the translation is replaced (the most frequent meaning in Spain first).
  - `wrong` — the translation is replaced, and the card is due now one stage lower: it was learnt with a wrong meaning.
- **Live update:** `WordChecks.changed` → `ReviewViewModel` swaps the translation in the session's copies (queue, current flashcard). `recordReview` / `recordPractice` also keep the stored translation over the session's copy (`withStoredRu`), so grading an old copy never writes the old translation back.
- **The picture follows:** after a fix, undo or redo, `LecturaApp` calls `WordImageRepository.retranslate`. An automatically picked picture (or «не найдено») is searched again with the new translation, because ARASAAC homonyms are ordered by it. A picture chosen with «Другая картинка» and a hidden one stay ([word-images.md](word-images.md)).
- **The fix survives updates:** `consolidateWords` keeps the translation of cards with a `fixed` check (`WordCards.consolidate(keepRu)`); otherwise every app update would reset it to the dictionary one.
- **Icon states** (`checkView`):

| State | Icon |
|---|---|
| Not checked | `ErrorOutline` (! in a circle) — tap sends |
| Waits for the Mac | `Schedule` (clock) |
| Being checked | small `CircularProgressIndicator` |
| Right | green `CheckCircle` |
| Fixed | amber `AutoFixHigh`, the translation fades to the new one with «✨ уточнено» |
| Undone | `ErrorOutline` (the dialog offers «Применить исправление») |
| Failed | red `SyncProblem` (the dialog offers «Повторить») |

  - Tapping a non-idle state opens a dialog: «Было / Стало» with the reason, «Вернуть как было» / «Применить исправление», «Отменить проверку», «Повторить».
  - A finished check is about one translation: once the card has another one (a dictionary update), the (!) is back.
- **Mac:** `pipeline/wordcheck.py`.
  - The model is the server's `--model` (opus) with low effort, or the local model ([home-server.md](home-server.md)).
  - The cache `books/.work/word-checks.json` is keyed by kind + word + translation.
  - At most two checks run at a time. With a local model they wait while a conversation is active.
  - `python3 pipeline/wordcheck.py` lists the fixes. Move them into `pipeline/vocab_fixes.json` / `assets/lemmas.json` before a release, so the dictionary itself (new cards, the reader, the web version) gets them too.
- **Web version:** not yet. The web version doesn't write the phone's data, so a fix from there would need a new op kind, and the phone release that knows it must come first ([progress-sync.md](progress-sync.md)).

## Answer matching
- **Typed answers:** `TextMatch` ignores case and punctuation; digits equal words («3» = «tres», «1» = uno/un/una; `SpanishNumbers`). A wrong answer is shown word by word.
- **Spoken answers:** see `SpeechMatch` in [speaking.md](speaking.md).
- **Read-aloud:** Spanish is read aloud wherever possible. An exercise sentence is spoken when it appears, and the right answer after the reply.

## Vocabulary tab
- `VocabScreen` lists saved words and phrases. A word shows its first example; «ещё примеров: N» expands the rest (form in bold).

## Tests
`SessionBatchTest`, `SpacingTest`, `MemoryTest`, `TextMatchTest`, `WordCardsTest` (card from token, merge, examples, rotation, a checked translation survives the merge), `WordChecksTest` (icon states, the contract with `wordcheck.py`).
