# Progress sync with the web version

The web version ([web.md](web.md)) shows the phone's cards and stats and records what the learner does there: review answers, «＋ учить», the day's stats, the reading position. The phone stays the source of truth.

## How it works
```
browser ── op: «review mano, GOOD, +1, at T» ──► Mac: userstate.py journal (op 1, 2, 3…)
                                                     │
phone (at home): 1) POST /state/pull {after}  → the ops it hasn't applied
                 2) applies them through UserData, in one transaction with meta webOpsApplied = last id
                 3) POST /state/push {applied, device, backup} → the full snapshot (backup format)
                                                     │
browser: GET /state → the snapshot + the ops after `applied`, replayed on top
```
- **The phone is the only writer.** An op goes through the same `UserData` function as the phone's own action (`recordReview`, `recordPractice`, `saveWord`, `addPhrases`, …), with the op's time (`at`). So the Kotlin SM-2 schedules it, a review from yesterday is due from yesterday, and it counts in yesterday's `daily_stats`.
- **No Room change.** The number of the last applied op is the `meta` key `webOpsApplied`, written in the same transaction as the ops: each op is applied exactly once, also when the connection drops mid-way.
- **Safety copy:** before the first ops are applied, `backup-before-web-sync.json` (next to `backup-before-0.14.json` in `Android/data/app.lectura/files/`). Meta `webSyncBackup` marks it done.
- **Conflicts:** if the same card was answered on both devices between two syncs, the web answer is applied on top of the phone's. At worst one card gets a slightly different interval; nothing is lost. A review session open on the phone while ops are applied keeps its in-memory copies, so use one device at a time.

## Ops (`pipeline/userstate.py` KINDS = `WebOp.KINDS`)

| Kind | Fields | On the phone |
|---|---|---|
| `review` | key, grade 0–3, stage −1/0/+1 | `recordReview` |
| `practice` | key, correct | `recordPractice` |
| `free` | correct | `recordFreeExercise` (dialog replies) |
| `speaking` | — | `recordSpeaking` (a spoken chat answer sent as is) |
| `read` | n | `recordSentenceRead(at, n)` (sentences read aloud) |
| `progress` | book, chapter, sentence | `saveProgress`, only if newer than the phone's |
| `save_word` | card {key, word, lemma, ru, grammar, sentence, sentenceRu, bookId, examples}, known | `saveWord(card, known)` — one card per dictionary form, a new sentence becomes an example |
| `add_phrases` | phrases [{id, es, ru}], label | `addPhrases` |
| `delete_word` | key | `deleteWord` |
| `grammar` | topic, level A1–B2, right of total (1–50), shown [exercise ids] | `recordGrammarSession(…, at)`: the topic's stage, interval and `recentIds` from the session time, the day's stats |
| `time` | study (a `StudyKind` key = `STUDY_KINDS`), ms (1 ms – 6 h) | `addStudyTime(dayOf(at), study, ms)`: «Время занятий» ([home-and-progress.md](home-and-progress.md)) |

Every op has `at` (ms). `clean_op` keeps known fields of sane size; a time more than a year back or a day ahead is refused.
- **A new kind needs a new app version.** An older phone stops at an op it doesn't know (and applies it after the update): skipping would lose it. So the web version must not send a new kind before the phone has the release. `grammar` (app 0.16.10) is gated in the web version by the snapshot's `appVersionCode` (`GRAMMAR_OP_VERSION` in `progress.svelte.ts`), `time` (app 0.16.11) by `TIME_OP_VERSION`: the web time waits in the browser until then.
- `/state/op` refuses the whole batch when one op doesn't pass `clean_op`, so the web version only sends ops it built itself.
- A card missing on the phone (deleted there) makes `review` / `practice` a no-op.

## When the phone syncs (`data/ProgressSync.kt`)
- The app opens or comes back (`MainActivity.onResume`), at most once a minute.
- A review session ends (`ReviewViewModel`, forced).
- Every hour in the background on Wi-Fi (`ProgressSyncWorker`, WorkManager, `NetworkType.UNMETERED`). Away from home the Mac isn't found and the run ends.
- The Mac is found like for «Мои фразы» (`MacLink.locate`: the connected host, the manual address, Bonjour, the last host). Without a code nothing happens.
- Each run first sends pending crash reports (`POST /crash`, [build-and-release.md](build-and-release.md#crash-reports)); a failure there doesn't stop the sync.

## One phone owns the snapshot
- The push carries the install's random `Prefs.deviceId`. The first device that pushes owns the snapshot; another one (a second phone, the Android emulator with the same code) gets **409** and the server log says so. Otherwise the emulator's test data would replace the phone's in the web version.
- A new phone: `python3 pipeline/userstate.py --new-phone`, then open the app on it.
- Ops are not per device: a second device that pulls applies them to its own data (harmless for the phone).

## Server (`pipeline/userstate.py`, endpoints in `server.py`)
- `POST /state/op {ops}` (web) → ids. `GET /state` (web) → `{backup, applied, at, deviceAt, pending}`.
- `POST /state/pull {after}` (phone) → `{ops, last}`. `POST /state/push {applied, deviceAt, device, backup}` (phone).
- Storage: `books/.work/personal/state.db` (ops) and `state.json` (the snapshot) — personal data, not in git. Applied ops beyond the last 2000 are pruned.
- `python3 pipeline/userstate.py` prints the snapshot's age and size and the pending ops.

## Web version (`web/src/lib/progress.svelte.ts`)
- `progress.load()`: the snapshot as cards, day stats and book positions, with the pending ops (and its own unsent ones) replayed like `UserData` applies them (`srs.ts` = `Srs.kt`).
- `progress.send(op)`: applied at once, kept in `localStorage` (`lectura.outbox`) until the server confirms; flushed in order by one sender.
- `progress.send(op, at)`: an explicit time for the study timer's ops (the moment the time was last counted, so it lands on that day).
- Uses: the review session ([web.md](web.md)), grammar practice (`grammar`, one op per session), study time (`time`, `studyTimer.svelte.ts`), «＋ учить» in the reader (word panel, glossary) and in «Живой разговор» (unknown words, the line, fixes, ❓ answers, the brief, «Фразы в повторение»), `speaking` for a voice answer sent as is, the reading position (`progress`, at most every 20 s and when leaving) and sentences read aloud (`read`).
- `SyncStatus` shows how old the phone's data is and how many ops wait for the phone.

## Check
- Android: `ProgressSyncTest` — the op kinds equal `userstate.KINDS`, `StudyKind` keys equal `userstate.STUDY_KINDS`; every kind as the server hands it to the phone parses; an answer applied later keeps its time and day; a grammar session is scheduled from its own time (`grammarSessionResult`, the same cases as `grammar.test.ts`).
- Web: `srs.test.ts` (SM-2, batches, recall — the Kotlin tests' cases), `exercises.test.ts`, `grammar.test.ts`.
- End to end (done 2026-11-29 on the emulator, with a test server on 127.0.0.1:8799 whose `userstate` files point to a temp dir): an op journal from the browser → the app applies it on resume → the pushed snapshot matches SM-2 (`vino`: AGAIN then GOOD → reps 1, interval 1, due = answer time + 1 day), stats land on the answer's day, a re-sync applies nothing twice, another device's push is refused.
