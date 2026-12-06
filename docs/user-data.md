# User data (must survive updates)

## Writes
- **Write user data only through `UserData`** (`data/UserData.kt`). It stamps `appVersion` on the record and updates `meta.lastSaveVersion/lastSaveAt`.
- **Main entry points:**
  - `saveWord` (words from books), `consolidateWords`, `markKnown`, `addPhrases`, `recordPractice`, `recordFreeExercise`, `recordChapterActivity`, `recordScenarioStep`;
  - `addStudyTime`, `resetStudyTime` (study time, the «Статистика» tab);
  - `setAbout`, `addInbox`, `deleteInbox`, `markInboxDone`;
  - `requestCheck`, `cancelCheck`, `applyCheck`, `failCheck`, `revertCheck` («Проверить перевод», [review.md](review.md)).
- **`at`:** the write functions take the moment of the action (default «now»); ops from the web version pass their own, so schedules and `daily_stats` (`dayOf(at)`) follow when it happened.
- **Data steps between app versions** go in `UserData.onAppStart()` (`if (from < X)`).
  - `from < 1400` (0.14.0): safety copy to `Android/data/app.lectura/files/backup-before-0.14.json`, then `consolidateWords()` merges cards of one word.

## Room
- **Version: v11.** Tables: words, progress, meta, daily_stats, chapter_activity, grammar_progress, word_images, scenario_progress, inbox, word_checks, study_time.

| Version | Change | Backup |
|---|---|---|
| v5 | `word_images` — card picture cache | not in the backup |
| v6 | `words.ref` — phrasebook/scenario/personal phrase id | `WordDto.ref` |
| v7 | `scenario_progress` — best % per scenario step | `Backup.scenarios` |
| v8 | `inbox` — «Мои фразы» entries | `Backup.inbox` (restored as pending; `personal.json` itself is not backed up) |
| v9 | `words.examples` — JSON list of `WordExample` (one card per word, see [review.md](review.md)) | `WordDto.examples` |
| v10 | `word_checks` — «Проверить перевод»: one row per card key; a `fixed` row keeps the translation from being reset by `consolidateWords` | `Backup.checks` |
| v11 | `study_time` — study time per day and kind ([home-and-progress.md](home-and-progress.md)) | `Backup.time` (restore keeps the larger value per day and kind) |

- **Schema changes:** bump `version` and add an `AutoMigration`/`Migration`. New columns get a `defaultValue`.
- **Never use `fallbackToDestructiveMigration`.** Without a migration it is better to crash than to erase progress.
- **Committed schemas:** `android/app/schemas/*.json` is committed. CI fails if the schema doesn't match ("Check Room schemas are committed").

## Backup
- **Where:** `DataDialog` (backup/restore), opened from Home and the Library.
- **Format:** `Backup`, `FORMAT`. New fields only with defaults; an incompatible change means `FORMAT + 1`.

## Copies outside the phone
- **Progress mirror on the Mac** (`ProgressSnapshot`, [learner-progress.md](learner-progress.md)): a read-only copy for «Живой разговор», sent whole before each conversation. Nothing comes back, so it never changes the data here.
- **Snapshot for the web version** (`ProgressSync`, [progress-sync.md](progress-sync.md)): the backup format (`UserData.backup()`), pushed after each sync. What the web version does comes back as ops, applied through `UserData` with their own time (`at`); the last applied op is the meta key `webOpsApplied` (no schema change).

## Files outside Room
- `files/books/` — book JSON.
- `files/audio/<id>/` — narrator packs.
- `filesDir/word_images/` — picture cache.
- `files/personal/` — `personal.json`, `inbox.json`, `audio/`.
- Shared preferences `prefs` (`data/Prefs.kt`): reader font, review settings, reminder, Mac code and address, etc.

## Testing an upgrade
1. Install the previous release APK on the emulator (AVD `Pixel_8_Pro`).
2. Create data.
3. Install the new one with `adb install -r`.
4. Open «Данные».
