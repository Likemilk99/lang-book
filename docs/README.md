# Lectura docs

One file per feature. Read the relevant file before changing a feature, and update it in the same change.
Project-wide rules (user data, signing key, privacy, language) live in [`../CLAUDE.md`](../CLAUDE.md).

| File | What it covers |
|---|---|
| [architecture.md](architecture.md) | Principles, stack, package map, tabs and navigation |
| [books.md](books.md) | Book format, `prepare_book.py`, the generated library, originals, the reader |
| [narrator-audio.md](narrator-audio.md) | Qwen3-TTS on the Mac (`audio.py`), voices, book audio packs, `BookAudio` |
| [review.md](review.md) | SRS, the exercise ladder, sessions, answer matching, vocabulary |
| [pairs-game.md](pairs-game.md) | «Пары на время»: a timed word ↔ translation matching game in 3 rounds, text and by-ear modes |
| [word-images.md](word-images.md) | Word card pictures: ARASAAC pictograms, Pixabay photos |
| [speaking.md](speaking.md) | «Говорить» tab: phrasebooks, scenarios, shadowing/role-play, speech recognition, «Записать себя» |
| [live-chat.md](live-chat.md) | «Живой разговор»: a character on the Mac (`chat.py`), streaming over the server, voices, hints |
| [live-chat-roadmap.md](live-chat-roadmap.md) | **Status and plan** of the live-chat personalization effort (what is done, released, verified, next) |
| [learner-progress.md](learner-progress.md) | Progress mirror on the Mac (`learner.py`, `POST /progress`), frequency ranks, words for the conversation, chat journal and learner profile |
| [progress-sync.md](progress-sync.md) | Progress sync phone ↔ web version: the op journal on the Mac (`userstate.py`), `ProgressSync` on the phone |
| [web.md](web.md) | Web version in the browser (Svelte, served by `server.py`): «Живой разговор» without the phone |
| [home-server.md](home-server.md) | The home server on macOS and Windows, Claude vs a local model (Ollama), the model comparison |
| [my-phrases.md](my-phrases.md) | «Мои фразы»: entries in Russian → Mac (Wi-Fi server or USB) → phrases with audio in review |
| [lessons-and-listening.md](lessons-and-listening.md) | Audio lessons for walks, the listening trainer |
| [home-and-progress.md](home-and-progress.md) | Home screen, «План на сегодня», «Могу», reminder, progress and stats |
| [grammar-curriculum.md](grammar-curriculum.md) | Syllabus (`curriculum.py`), grammar topics and practice |
| [user-data.md](user-data.md) | Room, `UserData`, backup, migrations, upgrade testing |
| [interface-language.md](interface-language.md) | Interface language (English / Russian), the Settings screen, string resources |
| [build-and-release.md](build-and-release.md) | Build, tests, release, emulator, keys |
