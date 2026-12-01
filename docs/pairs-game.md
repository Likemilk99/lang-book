# «Пары на время»

A timed matching game on the learner's saved words: Spanish on the left, Russian translations on the right, match as many pairs as possible before the time runs out. It trains **recognition speed**, not recall, so it is a warm-up next to review, never a replacement. It never moves the review schedule.

- **Phone:** `pairs/PairsGame.kt` (pure logic: deck, board, timer, score), `pairs/PairsScreen.kt` (`PairsViewModel` + Compose), route `pairs`. Opened with «⏱ Пары на время» on the review tab (`SetupPanel`, `FinishedView`); the button shows once there are at least 8 eligible words.
- **Web version:** `web/src/lib/pairs.ts` (the same rules), `web/src/screens/Pairs.svelte`, route `#/pairs`, the same button on «Повторение».

## Modes

| Mode | Left column | Time | Rows |
|---|---|---|---|
| «Слово — перевод» (`text`) | Spanish text | 1:30 | 5 → 7 |
| «На слух» (`audio`) | a speaker button: tap to hear the word (`speakEs`, web: `audio.say`) | 2:00 | 4 → 6 |

- A row is added every 10 pairs (`GROW_EVERY`), up to the mode's maximum.
- A mistake costs 3 s; every 5 pairs in a row without one give 2 s back.
- In text mode «Произносить слово собранной пары» (on by default) says the Spanish word of each matched pair.
- Under the board: the last matched pair with its full translation.
- The best score per mode: `Prefs.pairsBest(mode)` on the phone, `localStorage` `lectura.pairs` in the browser (not synced).
- A game pauses while the app is in the background (`ON_PAUSE`) or the browser tab is hidden. «Назад» during a game ends it with the score so far.

## Which words (`PairsDeck` / `pickDeck`)
- **Eligible:** saved words only (phrases don't fit a button), with a translation, Spanish up to 24 characters.
- **Deck of 60:** half the most fading and hard ones (the extra-practice score: recall, lapses, low stage), ~30 % stages 1–4 due soonest, the rest random. With fewer words, all of them. When the deck runs out it starts over.
- **One board, no doubles:** two cards never share a board when any meaning of their translations is the same (`ser` «быть» / `estar` «быть, находиться»), when their short translations are equal, or when the Spanish is the same (`TextMatch.loose`, web: `loose`).
- **At most 2 hard words** on a board (lapses ≥ 5, or stage 0 with lapses ≥ 3), so stuck words don't make it frustrating.
- **A button shows the first meaning** («заканчиваться, кончаться» → «заканчиваться»).

## Board
- New pairs come in once two rows are free (or two pairs are left), so a new pair isn't just «the one in the row that cleared».
- Translations go into the free rows so that, where possible, none lands in its word's row: otherwise a pair could be matched without reading.
- Tapping a cell selects it; another cell of the same column moves the selection; a cell of the other column checks the pair. Either side can be first.
- A miss turns both cells red for a moment. It is counted against the word **tapped first** (the one that was being looked for).

## Results and review
- Pairs, mistakes, the record, the list of missed words (tap one to hear it).
- «В повторение (N)» sends the missed words back into regular review: `UserData.recordPractice(correct = false)` on the phone, the op `practice` from the web version ([progress-sync.md](progress-sync.md)). Nothing else is written: matched pairs don't change the schedule or the daily stats.

## Tests
`PairsGameTest` (Android) and `web/src/lib/pairs.test.ts`: deck choice, first meaning, no overlapping translations or more than 2 hard words on a board, no translation in its word's row on a fresh board, match / miss / refill, selection, streak bonus and a growing board, time running out.
