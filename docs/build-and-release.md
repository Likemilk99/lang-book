# Build, tests, release

## Build
- **Local build:**
  `cd android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew assembleDebug`
- **Before a release:**
  `./gradlew testDebugUnitTest assembleRelease`
  **CI does not run the unit tests** — run them locally.

## Tests
- **Run:** `./gradlew testDebugUnitTest`. They are JVM unit tests in `android/app/src/test/java/app/lectura/`.
- **Coverage:** each feature doc lists its tests. Several tests read pipeline files to keep contracts in sync:
  - `BookAudioTest`: token hash vs `audio.py`.
  - `MacLinkTest`: port, service and header vs `server.py`.
  - `PhrasebookTest` / `ScenarioTest`: every clip exists.
- **Logging:** Android's `Log` isn't available in unit tests, so code that logs must wrap it in `runCatching`.

## Release
Only through the `/release` skill (`.claude/skills/release/SKILL.md`, local, not in git), invoked by the user. Claude never bumps the version on its own: the Actions workflow starts only on a push to `main` that changes `android/version.properties` (or manually via `workflow_dispatch`), and the GitHub plan is free with limits. One release = one push.

1. Bump `android/version.properties` (`version=X.Y.Z`). versionCode = MAJOR·10000 + MINOR·100 + PATCH.
2. Push to `main`. `.github/workflows/release.yml` builds a signed APK, checks the Room schemas and publishes `vX.Y.Z` with `lectura-X.Y.Z.apk` and `lectura.apk`.
3. `gh run watch <id>`, then `gh release view vX.Y.Z`.

- **Old releases:** after publishing, the workflow keeps only the 3 latest `vX.Y.Z` releases and deletes the rest (their git tags stay). The `audio` pre-release with narrator packs is never deleted.

- **Latest APK:** https://github.com/Likemilk99/lang-book/releases/latest/download/lectura.apk
- **Approval:** invoking `/release` is the approval; without it, no version bump, commit to `version.properties` or release push.

## Crash reports
The phone is usually not on adb, so crashes are written down on the device and reach the Mac by themselves.
- **On the phone** (`data/CrashReports.kt`):
  - `LecturaApp.onCreate` installs it first, in front of Android's default uncaught-exception handler, which still
    runs after it (the usual «app closed»).
  - A report holds the time, app version (`versionName (versionCode)`), device, thread, a breadcrumb and the stack
    trace. The breadcrumb is a cheap «what was going on» note (`CrashReports.note`); for now the card picture sets
    `word picture: <word>`.
  - Files: `filesDir/crashes/crash-<time>.txt`, the last 20 are kept, plus `last.txt` with the latest one.
  - «Данные» shows «Последний сбой» (first lines) with «Скопировать отчёт».
- **Sending:** `ProgressSync.run` sends the pending reports before each sync: when the app opens or comes back,
  after a review session and hourly (`ProgressSyncWorker`). That needs the Mac code, like the sync. Each file is
  deleted only after a 2xx; the first failure stops it until the next sync.
- **On the Mac:** `POST /crash` (plain text, at most 256 KB, the usual `X-Lectura-Code`) saves the report to
  `books/.work/crashes/crash-<time>-<random>.txt` (gitignored: never in git, the repo is public) and prints one line:
  `💥 сбой на телефоне: <exception> · <version> · <breadcrumb> → <file>`.
- **Tests:** `CrashReportsTest` (report contents, 20 kept, send/delete, handler delegates).

## Keys
- **Signing key:**
  - `~/.android/lectura-release.jks` + `.properties`, plus the `LECTURA_*` secrets on GitHub.
  - **Never regenerate it.** A new key breaks updating the app on the phone.
- **Pixabay key:** see [word-images.md](word-images.md).

## Emulator
- **PATH:** `adb` and `emulator` are not on PATH:
  `export PATH="$HOME/Library/Android/sdk/platform-tools:$HOME/Library/Android/sdk/emulator:$PATH"`
- **Start:** `emulator -avd Pixel_8_Pro -no-window -no-audio -no-boot-anim`. Stop with `adb emu kill`.
- **Install the release APK:** the installed app is release-signed, so install `app-release.apk`. A debug APK fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.
- **Screenshot coordinates:** screenshots are scaled down; multiply coordinates by ~1.16 to tap.
- **Typing:** `adb shell input text` can't type Cyrillic.
- **No audio or microphone:** the actual sound and speech recognition must be checked on the phone.
- **Reaching the Mac:**
  - The emulator reaches the Mac at `10.0.2.2`.
  - Bonjour discovery of `server.py` also worked from the emulator.
