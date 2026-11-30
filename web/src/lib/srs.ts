// The review core — the same as the app: data/Srs.kt (SM-2), data/Memory.kt (forgetting curve),
// review/SessionBatch.kt (what one batch takes), data/WordCards.kt (examples of a card).
// The phone applies the web version's answers with its own Kotlin code; this copy only shows the state here.

export interface WordExample {
  form: string
  sentence: string
  sentenceRu?: string
  ru?: string
  g?: string
  bookId?: string
  createdAt?: number
}

/** A review card = WordDto of the backup format (UserData.kt). The key identifies it. */
export interface Card {
  key: string
  word: string
  lemma: string
  ru: string
  grammar: string
  sentence: string
  sentenceRu: string
  bookId: string
  createdAt: number
  due: number
  intervalDays: number
  ease: number
  reps: number
  lapses: number
  kind: string
  stage: number
  lastReviewed: number
  practiceCount: number
  ref: string
  examples: WordExample[]
}

export const AGAIN = 0
export const HARD = 1
export const GOOD = 2
export const EASY = 3
export const MAX_STAGE = 6
export const KNOWN_STAGE = 3
export const KNOWN_INTERVAL_DAYS = 7
const DAY = 24 * 60 * 60 * 1000
const MINUTE = 60 * 1000

export const isPhrase = (c: Card): boolean => c.kind === 'phrase'
export const wordKey = (s: string): string => s.trim().toLowerCase()

function next(w: Card, grade: number): [number, number] {
  let ease = w.ease
  let interval: number
  if (grade === AGAIN) {
    ease -= 0.2
    interval = 0
  } else if (grade === HARD) {
    ease -= 0.15
    interval = w.reps === 0 ? 1 : Math.max(w.intervalDays + 1, Math.round(w.intervalDays * 1.2))
  } else if (grade === GOOD) {
    interval = w.reps === 0 ? 1 : w.reps === 1 ? 3 : Math.max(w.intervalDays + 1, Math.round(w.intervalDays * w.ease))
  } else {
    ease += 0.15
    interval = w.reps === 0 ? 4 : Math.max(w.intervalDays + 2, Math.round(w.intervalDays * w.ease * 1.3))
  }
  return [interval, Math.min(3, Math.max(1.3, ease))]
}

/** Simplified SM-2 (Srs.schedule). */
export function schedule(w: Card, grade: number, now: number): Card {
  const [interval, ease] = next(w, grade)
  if (grade === AGAIN) return { ...w, intervalDays: 0, ease, reps: 0, lapses: w.lapses + 1, due: now + MINUTE }
  return { ...w, intervalDays: interval, ease, reps: w.reps + 1, due: now + interval * DAY }
}

/** The grade button's caption: when the card comes back. */
export function label(w: Card, grade: number): string {
  if (grade === AGAIN) return '<1 мин'
  const d = next(w, grade)[0]
  if (d < 30) return `${d} дн`
  if (d < 365) return `${Math.round(d / 30)} мес`
  return `${(d / 365).toFixed(1).replace('.', ',')} г`
}

// ---------------------------------------------------------------- memory (Memory.kt)

function stabilityDays(w: Card): number {
  return w.reps === 0 ? 0.25 : Math.max(w.intervalDays, 0.5)
}

function lastSeen(w: Card): number {
  if (w.lastReviewed > 0) return w.lastReviewed
  if (w.reps > 0) return w.due - w.intervalDays * DAY
  return w.createdAt
}

/** Chance to recall the card at [at] (0..1). */
export function recall(w: Card, at: number): number {
  const t = Math.max(0, (at - lastSeen(w)) / DAY)
  return 1 / (1 + t / (9 * stabilityDays(w)))
}

/** Extra practice: the cards most likely half-forgotten and the hard ones, not the ones due by plan. */
export function pickForPractice(words: Card[], n: number, now: number, rnd: () => number = Math.random): Card[] {
  return shuffled(
    words
      .filter((w) => w.due > now)
      .map((w) => {
        let score = 1 - recall(w, now) + 0.15 * Math.min(w.lapses, 5) + (0.1 * (MAX_STAGE - w.stage)) / MAX_STAGE + rnd() * 0.15
        if (now - w.lastReviewed < 20 * 60 * 1000) score *= 0.3
        return [w, score] as const
      })
      .sort((a, b) => b[1] - a[1])
      .slice(0, n)
      .map(([w]) => w),
    rnd,
  )
}

// ---------------------------------------------------------------- one batch (SessionBatch.kt)

export const BATCH = 20
export const MIN_NEW = 5
export const MAX_PHRASES = 8
export const isNew = (w: Card): boolean => w.reps === 0 && w.stage === 0

export function pickBatch(due: Card[], size = BATCH, rnd: () => number = Math.random): Card[] {
  const phrases = due.filter(isPhrase)
  const words = due.filter((w) => !isPhrase(w))
  if (!phrases.length || !words.length) return pickPlain(due, size, MIN_NEW, rnd)
  const cap = Math.floor((size * MAX_PHRASES) / BATCH)
  const nPhrases = Math.min(phrases.length, Math.max(cap, size - words.length))
  const nWords = Math.min(words.length, size - nPhrases)
  const wordsNew = Math.floor((MIN_NEW * nWords + size - 1) / size)
  return shuffled([...pickPlain(words, nWords, wordsNew, rnd), ...pickPlain(phrases, nPhrases, MIN_NEW - wordsNew, rnd)], rnd)
}

function pickPlain(due: Card[], size: number, minNew: number, rnd: () => number): Card[] {
  const fresh = due.filter(isNew)
  const reviewed = due.filter((w) => !isNew(w)).sort((a, b) => a.due - b.due)
  const newest = [...fresh].sort((a, b) => a.createdAt - b.createdAt)
  let nNew = Math.min(newest.length, size, Math.max(minNew, size - reviewed.length))
  const nOld = Math.min(reviewed.length, size - nNew)
  nNew = Math.min(newest.length, size - nOld)
  return shuffled([...reviewed.slice(0, nOld), ...newest.slice(0, nNew)], rnd)
}

// ---------------------------------------------------------------- examples (WordCards.kt)

const sameSentence = (a: string, b: string) => a.trim().toLowerCase() === b.trim().toLowerCase()

/** All examples; a card from before 0.14 has its one example in sentence/sentenceRu. */
export function allExamples(w: Card): WordExample[] {
  if (w.examples.length) return w.examples
  if (!w.sentence.trim()) return []
  return [{ form: w.word, sentence: w.sentence, sentenceRu: w.sentenceRu, ru: w.ru, g: w.grammar, bookId: w.bookId, createdAt: w.createdAt }]
}

/** The form of the word in the current example: «hablamos» for the card hablar. */
export const formOf = (w: Card): string => w.examples.find((e) => sameSentence(e.sentence, w.sentence))?.form ?? w.word

export const withExample = (w: Card, ex: WordExample): Card => ({
  ...w,
  sentence: ex.sentence,
  sentenceRu: ex.sentenceRu ?? '',
  grammar: ex.g?.trim() ? ex.g : w.grammar,
})

/** The card with one more example; null — it already has that sentence. */
export function plusExample(w: Card, ex: WordExample): Card | null {
  const have = allExamples(w)
  if (!ex.sentence.trim() || have.some((e) => sameSentence(e.sentence, ex.sentence))) return null
  return { ...w, examples: [...have, ex] }
}

export function shuffled<T>(a: T[], rnd: () => number = Math.random): T[] {
  const b = [...a]
  for (let i = b.length - 1; i > 0; i--) {
    const j = Math.floor(rnd() * (i + 1))
    ;[b[i], b[j]] = [b[j], b[i]]
  }
  return b
}

/** The local day "yyyy-MM-dd" of a moment — the key of a day's stats (UserData.dayOf). */
export function dayOf(at: number): string {
  const d = new Date(at)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
