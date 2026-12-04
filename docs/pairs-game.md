# «Пары на время»

A timed matching game on the learner's saved words: Spanish on the left, Russian translations on the right. It trains **recognition speed**, not recall, so it is a warm-up next to review, never a replacement. It never moves the review schedule.

- **Phone:** `pairs/PairsGame.kt` (pure logic: words, rounds, board, timer, score), `pairs/PairsScreen.kt` (`PairsViewModel` + Compose), route `pairs`. Opened with «⏱ Пары на время» on the review tab (`SetupPanel`, `FinishedView`); the button shows once there are at least 8 eligible words.
- **Web version:** `web/src/lib/pairs.ts` (the same rules), `web/src/screens/Pairs.svelte`, route `#/pairs`, the same button on «Повторение».

## Rounds
A game is **3 rounds of 8, 11 and 14 pairs**, each with **its own words** (`PairsDeck.ROUND_SIZES`). A round ends when every pair of its set is matched, so a word you don't know can't be left on the board while easy ones go by: it has to be found before the next round. Between rounds the clock stands; «Начать раунд N» starts the next one. If a round's time runs out, the game ends.

| Mode | Left column | Time per round |
|---|---|---|
| «Слово — перевод» (`text`) | Spanish text | 0:45 · 0:50 · 0:55 |
| «На слух» (`audio`) | a speaker button: tap to hear the word (`speakEs`, web: `audio.say`) | 1:10 · 1:15 · 1:25 |

- Each round has more pairs and less time per pair.
- A mistake costs 3 s; every 5 pairs in a row without one give 2 s back.
- **Points:** 10 per pair + 1 per second left when a round is done. The record is in points, per mode: `Prefs.pairsBest(mode)` (key `pairsPoints:`) on the phone, `localStorage` `lectura.pairs` in the browser (not synced).
- In text mode «Произносить слово собранной пары» (on by default) says the Spanish word of each matched pair.
- Under the board: the last matched pair with its full translation.
- A game pauses while the app is in the background (`ON_PAUSE`) or the browser tab is hidden. «Назад» during a game ends it with the score so far.

## Which words (`PairsDeck.rounds` / `makeRounds`)
- **Eligible:** saved words only (phrases don't fit a button), with a translation, Spanish up to 24 characters.
- **33 words per game:** half the most fading and hard ones (the extra-practice score: recall, lapses, low stage), ~30 % stages 1–4 due soonest, the rest random. The score is computed once per word: a random part inside a sort comparator breaks the sort (it crashed 0.16.6 with «Comparison method violates its general contract» on some word sets).
- **Words don't come back every game:** a word matched without a mistake waits 20 h (`RECENT_MS`; `Prefs.pairsRecent` / `localStorage`) before the next games take it again, unless there aren't enough other words. A missed word is dropped from that list, so it comes back first.
- **Spread over the rounds:** with enough words, the next word goes to the round with the most room, so every round gets its share of hard ones; with fewer than 33 the rounds fill in order (a full first round rather than three thin ones), and a round with no words is dropped.
- **No doubles in a round:** two cards never share a round when any meaning of their translations is the same (`ser` «быть» / `estar` «быть, находиться»), when their short translations are equal, or when the Spanish is the same (`TextMatch.loose`, web: `loose`).
- **Hard words** (lapses ≥ 5, or stage 0 with lapses ≥ 3): at most 4 in a round and 2 on the board at once, while anything else is left.
- **A button shows the first meaning** («заканчиваться, кончаться» → «заканчиваться»).

## Board
- **Always 5 rows** (`ROWS`, both modes); fewer only at the end of a round, when its set runs out.
- **Matched pairs are replaced two at a time** (`REFILL_AT`): after one match its row waits empty; after the second both rows get new words, and the two translations are shuffled between the two cleared rows, so a new word can't be matched by where its translation appeared. When the round has only one word left it comes in at once. (A one-for-one refill was tried in the first rounds version and gave the pair away.)
- **The board sits at the bottom of the screen**, in reach of the thumb on a big phone: the clock and the last pair are at the top, the board is pushed down (Compose `Spacer(weight)` + `navigationBarsPadding`; web: `margin-top: auto` up to 760 px wide, a desktop keeps it under the clock).
- **The new word shows it appeared:** the Spanish cell fades in tinted and turns to the usual colour; its translation only fades in (tinting both would give the pair away). Cells are keyed by the pair id (Compose `key`, Svelte keyed `each`), so a new word is a new cell and plays the animation; `PairItem.fresh` marks words added during a round (not the round's first board).
- On a round's first board translations avoid their word's row where possible (`rowsFor`), so a pair can't be matched without reading.
- Tapping a cell selects it; another cell of the same column moves the selection; a cell of the other column checks the pair. Either side can be first.
- A miss turns both cells red for a moment (cleared by the next tap: the marks are by position). It is counted against the word **tapped first** (the one that was being looked for).

## Results and review
- Points, rounds done, pairs, mistakes, the record, the list of missed words (tap one to hear it).
- «В повторение (N)» sends the missed words back into regular review: `UserData.recordPractice(correct = false)` on the phone, the op `practice` from the web version ([progress-sync.md](progress-sync.md)). Nothing else is written: matched pairs don't change the schedule or the daily stats.

## Tests
`PairsGameTest` (Android) and `web/src/lib/pairs.test.ts`: words only, three rounds of distinct words, fading words first and in every round, recently matched words wait, few words fill the rounds in order, first meaning, no overlapping translations in a round, at most 2 hard words on a board, matches replaced two at a time with the board keeping its size, the round's last word coming in alone, no translation in its word's row on a fresh board, a miss (time, the first tap), selection, rounds with a break and the score, the board emptying at a round's end, the streak bonus, time running out.
