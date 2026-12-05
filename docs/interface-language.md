# Interface language and Settings

The Android app interface is in two languages: **English** and **Russian**. The learning content does not change with it: Spanish stays Spanish, and the translations in books, phrasebooks, scenarios, lessons, grammar explanations and word cards stay Russian (they are prepared by the pipeline, see [architecture.md](architecture.md)). The web version (`web/`) is still Russian only.

## Which language is shown
- By default the app follows the phone: Android picks the first language from the system language list that the app has. A phone with Russian anywhere in its list before English gets Russian; a phone with neither gets English.
- In **Settings** (gear on the Home top bar, route `settings`) the user picks «Как в системе / System», «Русский» or «English». The choice is applied at once (Android recreates the activity).
- The choice is stored by Android as the per-app locale (`LocaleManager.applicationLocales`, Android 13+), not in `Prefs` or the backup. The same setting is also available in the system settings (Apps → Lectura → Language) thanks to `res/xml/locales_config.xml` (`android:localeConfig` in the manifest).
- Notification channel names are re-created in `MainActivity.onCreate`, so they follow a language change too.

## Settings screen
`ui/SettingsScreen.kt`:
- interface language (radio buttons; each language is named in itself so it can be found whatever the current language is);
- a note that the content translations stay Russian;
- the app version: `BuildConfig.VERSION_NAME (VERSION_CODE)`.

## Strings in code
- English is the default resource set: `res/values/`; Russian is `res/values-ru/`. **Every key exists in both** (lint fails the release build on a missing translation).
- Strings are split by area: `strings.xml` (common: `back`, tabs, settings) and `strings_<area>.xml` (`chat`, `books`, `speak`, `study`, `mine`, `home`). Keys start with the area prefix (`chat_`, `reader_`, `grammar_`, `review_`, `pairs_`, `plan_`, `tag_`…).
- Plurals are `<plurals>` resources (Russian needs `one/few/many/other`); no hand-written plural helpers.
- Compose code uses `stringResource` / `pluralStringResource`. Code without a Compose context (services, notifications, view models) uses `str(...)` / `plural(...)` from `app/lectura/L10n.kt`.
- Unit tests run on the plain JVM without resources, so logic classes covered by tests (e.g. `DailyPlan`) return resource ids or structured values and the UI resolves the text.
- Never localized: content from JSON/DB, Spanish text, and anything sent to the Mac server or LLM, stored, or used for answer matching.

## Adding a new string
Add the key to both `values/strings_<area>.xml` (English) and `values-ru/strings_<area>.xml` (Russian). No new hardcoded Russian literals in Kotlin UI code.
