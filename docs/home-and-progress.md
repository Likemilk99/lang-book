# Home, daily plan, reminder, progress

## Home (`ui/HomeScreen.kt`)
- **StatsCard:** 🔥 streak and today's numbers, «⏱ Время занятий» today and «Подробнее» (today's time by kind, `TodayTimeDialog`, with a way to the «Статистика» tab).
- **TodayCard:** «План на сегодня».
- **Tiles:** Library and Grammar, opened as sections with «Назад».
- **CanDoCard:** «Могу по-испански N из 12» — scenarios with all steps done.
- **ReminderDialog:** on/off switch and a TimePicker dial.
- **Top bar:** reminder (bell), data and backup, Settings (gear → `settings`: interface language and version, [interface-language.md](interface-language.md)).

## «План на сегодня» (`data/DailyPlan.kt`)
- **Steps** (`StepKind`):
  - REVIEW (goal 20 reviews);
  - LISTEN / read (goal 30 sentences);
  - SPEAK (goal 10);
  - GRAMMAR.
  Each step leads to a tab or a screen.
- **Speaking step:** the next unfinished scenario step (`scenario/{id}/{step}`), else a book role-play, else `phrasebook/A0`.
- **Grammar step** (`nextGrammar`): due grammar reviews first, then the first unstarted topic.
- **Input:** `PlanInput(today, due, book, grammar, grammarDoneToday, scenario)` is built by `load()`. `currentBook()` refreshes the book list if it is still empty (it loads lazily).
- **Active day:** a day counts as active when `DailyStats.isActive()`.

## Reminder (`reminder/Reminder.kt`)
- **Schedule:** WorkManager periodic work, once a day. The first run is delayed by `delayUntil(minutes, now)`. Settings: `Prefs.reminderEnabled` (default on) and `Prefs.reminderMinutes` (default 20:00).
- **Rule:** a notification is shown only if the day has no activity. `message(today, due, streak)` returns null otherwise.
- **Notification channel:** `reminder`.

## Progress
- **`UserProgress`** (`data/UserProgress.kt`, `ProgressService.compute`) is the single aggregate of user statistics, computed from Room.
  - Level = 0.5 · vocabulary + 0.5 · grammar.
  - 80 % counts as covered.
- **`ProgressScreen`** («мой прогресс»), `BookStatsScreen` (per book), `MemoryCard` («Память словаря»).
- **Activity tracking:**
  - `UserData.recordChapterActivity`.
  - `daily_stats` / `chapter_activity` tables.

## Study time («Время занятий», `data/StudyTimer.kt`, `ui/TimeStatsScreen.kt`)
- **What counts:** time on study screens while the app is in front and the learner is busy — a touch or a key within the last 2 minutes (`StudyTimer.IDLE_MS`), or the narrator / an audio lesson playing. After 2 minutes without a touch and with nothing playing the time stops; in the background it never runs.
- **Kinds** (`StudyKind`, the key is stored — never change it), by the screen's route (`StudyKind.ofRoute`):
  - `review` — the review tab; `pairs` — «Пары на время»;
  - `grammar` — the topic list, a topic, practice;
  - `reading` — the reader and chapter questions;
  - `listening` — the listening trainer and audio lessons;
  - `speaking` — phrasebooks, scenarios, shadowing / role-play (`speak/…`), «Мои фразы» training;
  - `chat` — «Живой разговор».
  Home, the «Говорить» and «Словарь» tabs, the library, progress and settings don't count.
- **How:** `MainActivity` passes the route (`onRoute`), `onResume`/`onPause` and every touch/key (`dispatchTouchEvent`/`dispatchKeyEvent`). A tick every 5 s credits the time since the last tick (`StudyTimer.credit`); it is written through `UserData.addStudyTime` every 30 s, on a screen change and when the app goes away.
- **Storage:** Room `study_time` (day, kind, ms) — see [user-data.md](user-data.md); in the backup as `Backup.time`.
- **The web version counts too** (`web/src/lib/studyTime.ts` = the rules, `studyTimer.svelte.ts` = the timer, started in `App.svelte`):
  - The same kinds by hash route (`kindOfRoute`: `review`, `pairs`, `grammar…`, `book/…` → reading, `listen`, `chat`; home and the library don't count) and the same `credit` with a 2-minute idle cut-off. Input = a click, a key, the mouse moving or a scroll over the page; a clip or the browser voice playing counts without input (`audio.playing()`). A hidden tab never counts.
  - The counted time waits in `localStorage` (`lectura.studyTime`, by day and kind, shared by the tabs) and every minute, on a screen change and when the tab is hidden goes to the phone as `time` ops ([progress-sync.md](progress-sync.md)); the phone adds it through `UserData.addStudyTime` to the day of the op's time.
  - Only to a phone with app 0.16.11 or newer (`TIME_OP_VERSION`); until then the time keeps waiting in the browser, so nothing counted is lost. Time older than 300 days is dropped (the server refuses ops older than a year).
  - The web version doesn't show the time itself: it appears on the phone after the next sync.
- **«Статистика» tab** (`stats`): today by kind; all time — the total, study days (days with any time), the average per study day, and per kind the total and its average per study day (so the kinds' averages add up to the overall one). «Сбросить статистику» asks «Да / Нет» and then deletes only the study time (`UserData.resetStudyTime`): words, cards and topic progress stay.

## Tests
`DailyPlanTest`, `StudyTimerTest` (routes → kinds, the idle cut-off, today / all-time / averages, the timer on a test clock). Web: `studyTime.test.ts` (routes → kinds, the same idle cases, pending time by day and kind → ops).

## «Тема дня»
- A card on Home (`TopicOfDayCard`): the newest «Для вас» topic not practised yet ([live-chat.md](live-chat.md)). A tap opens «Живой разговор» and starts it as soon as the Mac is there (`LiveChat.pendingTopic`). Hidden until the Mac has suggested topics. The web version has the same card, from the topics kept on the server ([web.md](web.md)).
