# Word card pictures (ARASAAC pictograms, Pixabay photos)

## Where they appear
- `ui/WordImageView` shows the picture on the flashcard once the meaning is visible (not for phrases).
- A pictogram is shown whole (`Fit`) on a white background, also in the dark theme; a photo is cropped (`Crop`).
- Under the picture, «ARASAAC · Sergio Palao · CC BY-NC-SA» or «Pixabay · author» links to the page.
- `ReviewViewModel` prefetches pictures for the next 5 words.

## Why pictograms first
Pixabay searches stock photos by tags, so homonyms and body parts go wrong: `garganta` (throat / gorge) gives
canyons and waterfalls, and even `throat` / `горло` give hummingbirds. ARASAAC (Gobierno de Aragón) is a
pictogram set built for «word → picture»: every pictogram is tied to one meaning and has keywords in many
languages. Measured on `curriculum/vocab_*.json` (content words only): A1 86% of words have a pictogram
(nouns 95%, verbs 97%, adjectives 83%, set expressions 37%), A2 68%. Rare literary words from books are
mostly missing; they fall back to Pixabay.

## Search order (`WordImageRepository.search`)
1. **ARASAAC** (`ArasaacApi.find`), no key:
   - `GET api.arasaac.org/v1/pictograms/es/search/{word}`; no results is HTTP 404 with `[]`.
   - Only pictograms whose keyword (or plural) equals the normalized word; `sex` / `violence` ones are skipped.
   - A reflexive verb without its own pictogram falls back to the base verb (`acercarse` → `acercar`).
   - Several matches: one more search in Russian by the card's translation (`cleanTranslation`), and the ids
     found there go first (`banco` + «скамейка» → bench, + «банк» → bank). Otherwise ARASAAC's order.
   - Picture: `static.arasaac.org/pictograms/{id}/{id}_500.png`; page: `arasaac.org/pictograms/es/{id}/{word}`.
   - ARASAAC unreachable: straight to Pixabay (with no Pixabay key the error is shown as offline).
2. **Pixabay** (`PixabayApi`): photo (es) → illustration (es) → photo by the Russian translation → `not_found`,
   retried after 7 days. Without a key and without a pictogram the card says «Не задан PIXABAY_API_KEY…».

## Components (`images/`)
- **`ImageHit`:** one candidate; field names follow Pixabay JSON, plus `source` (`arasaac` / `pixabay`,
  default `pixabay`, so candidates saved by older versions still read). Room keeps no source column: it is
  derived from `pageUrl` (`ImageHit.sourceOf`). The `pixabayId` column holds the id at either source.
- **`ArasaacApi`:** search and the pictogram → `ImageHit` mapping above.
- **`PixabayApi`:**
  - The key goes in the query string and is redacted in logs.
  - 400 → no retry; 429 → wait for `X-RateLimit-Reset`; 5xx or offline → 3 retries.
- **`RateLimiter`:** at most 90 Pixabay requests per minute.
- **`ImageDownloader`:** saves to `filesDir/word_images/` (`<slug>-a<id>.png` for pictograms,
  `<slug>-<id>.jpg` for photos). Accepts `image/*` only, ≤ 5 MB; writes a tmp file, then renames it.
- **`WordImageRepository`:**
  - Room `word_images` → file.
  - Candidates are kept 24 h for «Другая картинка»: next pictogram → when they run out, Pixabay photos are
    appended → when everything was seen, a new search from the top.
  - «Убрать картинку» marks the word `disabled`.
  - One in-flight load per word.
  - `retryWithPictograms()` runs once (`Prefs.wordImagesVersion` 0 → 1): it drops Pixabay photos picked
    automatically (`candidateIndex = 0`) and `not_found` rows, so they are searched again, pictograms first.
    Photos chosen with «Другая картинка» and `disabled` words stay.

## License and attribution
- **ARASAAC:** CC BY-NC-SA 4.0, author Sergio Palao, owner Gobierno de Aragón. Fine for this personal,
  non-commercial app. The pictures are downloaded at runtime and never stored in the repo.
- **Pixabay:** Pixabay Content License; the author and page link are shown under the photo.

## Key and backup
- **Key:** `PIXABAY_API_KEY` in `android/local.properties` (gitignored) locally, and the `PIXABAY_API_KEY` secret in CI. It ends up in `BuildConfig`, so it is readable from the public APK. ARASAAC needs no key.
- **Empty key:** pictograms still work; words without one say «Не задан PIXABAY_API_KEY в local.properties».
- **Backup:** `word_images` is a cache and is not in the backup.

## Tests
`WordImagesTest` covers normalisation, `PixabayApi` on MockWebServer, and the repository on MockWebServer:
pictogram first, homonyms by translation, exact keywords only, reflexive verbs, ARASAAC down → Pixabay,
«Другая картинка» from pictograms to photos, the one-time re-check, and old candidates without `source`.
