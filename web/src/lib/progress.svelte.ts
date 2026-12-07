// The learner's progress in the web version (docs/progress-sync.md).
//
// The phone is the source of truth. GET /state gives its last snapshot (the backup format) and the ops it hasn't
// applied yet; the web version shows the snapshot with those ops replayed on top, like UserData would apply them.
// Each new action is sent as an op (POST /state/op) and applied here at once. An op that couldn't be sent waits in
// localStorage and goes with the next one — answers are never lost.
import { get, post } from './api.svelte'
import {
  AGAIN, HARD, KNOWN_INTERVAL_DAYS, KNOWN_STAGE, MAX_STAGE, dayOf, plusExample, schedule, wordKey,
  type Card, type WordExample,
} from './srs'
import { normProgress, sessionResult, type GrammarProgress } from './grammar'

export interface DayStats {
  day: string
  reviews: number
  correct: number
  sentencesRead: number
  speaking: number
  newWords: number
  practice: number
}

interface BookProgress { bookId: string; chapter: number; sentence: number; updatedAt: number }

interface Backup {
  appVersionCode?: number
  words?: Card[]
  stats?: DayStats[]
  progress?: BookProgress[]
  grammar?: (Partial<GrammarProgress> & { topicId: string })[]
}

/**
 * The first app version that applies `grammar` ops (0.16.10 = 1610). An older phone stops at an op it doesn't know and
 * holds back every op after it until updated, so the web version sends grammar sessions only to a newer phone.
 */
export const GRAMMAR_OP_VERSION = 1610

/** The first app version that applies `time` ops (study time in the web version); until then the time waits here. */
export const TIME_OP_VERSION = 1611

export interface CardDraft {
  key: string
  word: string
  lemma?: string
  ru?: string
  grammar?: string
  sentence?: string
  sentenceRu?: string
  bookId?: string
  examples?: WordExample[]
}

export type Op =
  | { kind: 'review'; at: number; key: string; grade: number; stage: number }
  | { kind: 'practice'; at: number; key: string; correct: boolean }
  | { kind: 'free'; at: number; correct: boolean }
  | { kind: 'speaking'; at: number }
  | { kind: 'read'; at: number; n: number }
  | { kind: 'progress'; at: number; book: string; chapter: number; sentence: number }
  | { kind: 'save_word'; at: number; card: CardDraft; known: boolean }
  | { kind: 'add_phrases'; at: number; phrases: { id: string; es: string; ru: string }[]; label: string }
  | { kind: 'delete_word'; at: number; key: string }
  | { kind: 'grammar'; at: number; topic: string; level: string; right: number; total: number; shown: string[] }
  | { kind: 'time'; at: number; study: string; ms: number }

type OpInput = Op extends infer T ? (T extends { at: number } ? Omit<T, 'at'> : never) : never

const OUTBOX = 'lectura.outbox'
const DAY = 86_400_000

class Progress {
  loaded = $state(false)
  error = $state('')
  /** No snapshot from the phone yet (it hasn't synced with this server). */
  empty = $state(true)
  cards: Map<string, Card> = $state(new Map())
  stats: Map<string, DayStats> = $state(new Map())
  books: Map<string, BookProgress> = $state(new Map())
  /** Grammar topics' progress by topic id. */
  grammar: Map<string, GrammarProgress> = $state(new Map())
  /** The app version of the phone's snapshot (0 — unknown). */
  appVersion = $state(0)
  /** When the phone last sent its data (ms). */
  phoneAt = $state(0)
  /** Ops the phone hasn't applied yet (from here or another browser). */
  pending = $state(0)
  /** Ops waiting to be sent (the server was away). */
  unsent = $state(0)

  async load(): Promise<void> {
    try {
      await this.flush()
      const st = await get<{ backup: Backup | null; at: number; pending: (Op & { id: number })[] }>('/state')
      const b = st.backup ?? {}
      this.cards = new Map((b.words ?? []).map((w) => [w.key, normCard(w)]))
      this.stats = new Map((b.stats ?? []).map((s) => [s.day, s]))
      this.books = new Map((b.progress ?? []).map((p) => [p.bookId, p]))
      this.grammar = new Map((b.grammar ?? []).map((g) => [g.topicId, normProgress(g)]))
      this.appVersion = b.appVersionCode ?? 0
      this.phoneAt = st.at
      this.empty = !st.backup
      this.pending = st.pending.length
      for (const op of [...st.pending, ...outbox()]) this.apply(op)
      this.unsent = outbox().length
      this.error = ''
      this.loaded = true
    } catch (e) {
      this.error = e instanceof Error ? e.message : String(e)
    }
  }

  /** Record an action: apply it here and send it to the server for the phone. */
  send(input: OpInput, at = Date.now()): void {
    const op = { ...input, at } as Op
    this.apply(op)
    const box = [...outbox(), op]
    localStorage.setItem(OUTBOX, JSON.stringify(box))
    this.unsent = box.length
    void this.flush()
  }

  private sending = false

  /**
   * Send what waits in the outbox, in order; kept on failure. One sender at a time: ops added while a request is
   * in flight go with the next round of the same loop.
   */
  async flush(): Promise<void> {
    if (this.sending) return
    this.sending = true
    try {
      for (let box = outbox(); box.length; box = outbox()) {
        await post('/state/op', { ops: box })
        // Only the sent ones go: new ops may have been added meanwhile.
        const rest = outbox().slice(box.length)
        localStorage.setItem(OUTBOX, JSON.stringify(rest))
        this.unsent = rest.length
        this.pending += box.length
      }
    } catch {
      /* the server is away: the ops stay in the outbox */
    } finally {
      this.sending = false
    }
  }

  // ---------------------------------------------------------------- queries

  list(): Card[] {
    return [...this.cards.values()]
  }

  due(now = Date.now()): Card[] {
    return this.list().filter((c) => c.due <= now)
  }

  has(key: string): boolean {
    return this.cards.has(wordKey(key))
  }

  /** Grammar sessions can go to the phone: it has a snapshot and an app version that applies them. */
  get grammarSyncs(): boolean {
    return !this.empty && this.appVersion >= GRAMMAR_OP_VERSION
  }

  /** Study time can go to the phone (studyTimer.svelte.ts). */
  get timeSyncs(): boolean {
    return !this.empty && this.appVersion >= TIME_OP_VERSION
  }

  today(): DayStats {
    return this.stats.get(dayOf(Date.now())) ?? emptyDay(dayOf(Date.now()))
  }

  // ---------------------------------------------------------------- applying ops (= UserData on the phone)

  private apply(op: Op): void {
    const at = op.at
    switch (op.kind) {
      case 'review': {
        const w = this.cards.get(op.key)
        if (!w) return
        const s = schedule(w, op.grade, at)
        this.put({ ...s, stage: clamp(s.stage + op.stage, 0, MAX_STAGE), lastReviewed: at })
        this.bump(at, (d) => ({ ...d, reviews: d.reviews + 1, correct: d.correct + (op.grade >= HARD ? 1 : 0) }))
        break
      }
      case 'practice': {
        const w = this.cards.get(op.key)
        if (!w) return
        const upd = op.correct
          ? { ...w, lastReviewed: at, practiceCount: w.practiceCount + 1 }
          : { ...schedule(w, AGAIN, at), stage: Math.max(0, w.stage - 1), lastReviewed: at, practiceCount: w.practiceCount + 1 }
        this.put(upd)
        this.bump(at, (d) => ({ ...d, practice: d.practice + 1, reviews: d.reviews + 1, correct: d.correct + (op.correct ? 1 : 0) }))
        break
      }
      case 'free':
        this.bump(at, (d) => ({ ...d, reviews: d.reviews + 1, correct: d.correct + (op.correct ? 1 : 0) }))
        break
      case 'speaking':
        this.bump(at, (d) => ({ ...d, speaking: d.speaking + 1 }))
        break
      case 'read':
        this.bump(at, (d) => ({ ...d, sentencesRead: d.sentencesRead + op.n }))
        break
      case 'progress': {
        const cur = this.books.get(op.book)
        if (!cur || cur.updatedAt < at) {
          const m = new Map(this.books)
          m.set(op.book, { bookId: op.book, chapter: op.chapter, sentence: op.sentence, updatedAt: at })
          this.books = m
        }
        break
      }
      case 'save_word':
        this.saveWord(op.card, op.known, at)
        break
      case 'add_phrases': {
        let added = 0
        op.phrases.forEach((p, i) => {
          const key = p.es.toLowerCase().trim()
          const existing = this.cards.get(key)
          if (existing) {
            if (!existing.ref && p.id) this.put({ ...existing, ref: p.id })
            return
          }
          this.put(newCard({ key, word: p.es, lemma: p.es, ru: p.ru || p.es, grammar: op.label, sentence: p.es, sentenceRu: p.ru, bookId: 'phrasebook' }, at + i, 'phrase', p.id))
          added++
        })
        if (added) this.bump(at, (d) => ({ ...d, newWords: d.newWords + added }))
        break
      }
      case 'delete_word': {
        const m = new Map(this.cards)
        m.delete(op.key)
        this.cards = m
        break
      }
      case 'grammar': {
        const g = new Map(this.grammar)
        g.set(op.topic, sessionResult(g.get(op.topic), op.topic, op.level, op.right, op.total, op.shown, at))
        this.grammar = g
        this.bump(at, (d) => ({ ...d, reviews: d.reviews + op.total, correct: d.correct + op.right }))
        break
      }
      case 'time': // study time: only the phone shows it
        break
    }
  }

  /** UserData.saveWord: one card per dictionary form; another form or sentence becomes an example. */
  private saveWord(draft: CardDraft, known: boolean, at: number): void {
    const key = wordKey(draft.key)
    const existing = this.cards.get(key)
    if (!existing) {
      const c = newCard({ ...draft, key }, at, 'word', '')
      this.put(known ? knownCopy(c, null, at) : c)
      if (!known) this.bump(at, (d) => ({ ...d, newWords: d.newWords + 1 }))
      return
    }
    if (existing.kind === 'phrase') return
    const withExamples = (draft.examples ?? []).reduce((w, ex) => plusExample(w, ex) ?? w, existing)
    this.put(known ? knownCopy(withExamples, existing, at) : withExamples)
  }

  private put(c: Card): void {
    const m = new Map(this.cards)
    m.set(c.key, c)
    this.cards = m
  }

  private bump(at: number, change: (d: DayStats) => DayStats): void {
    const day = dayOf(at)
    const m = new Map(this.stats)
    m.set(day, change(m.get(day) ?? emptyDay(day)))
    this.stats = m
  }
}

function outbox(): Op[] {
  try {
    return JSON.parse(localStorage.getItem(OUTBOX) ?? '[]')
  } catch {
    return []
  }
}

const clamp = (x: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, x))
const emptyDay = (day: string): DayStats => ({ day, reviews: 0, correct: 0, sentencesRead: 0, speaking: 0, newWords: 0, practice: 0 })

function normCard(w: Partial<Card> & { key: string }): Card {
  return {
    word: '', lemma: '', ru: '', grammar: '', sentence: '', sentenceRu: '', bookId: '', createdAt: 0, due: 0,
    intervalDays: 0, ease: 2.5, reps: 0, lapses: 0, kind: 'word', stage: 0, lastReviewed: 0, practiceCount: 0, ref: '',
    examples: [], ...w,
  } as Card
}

function newCard(d: CardDraft, at: number, kind: string, ref: string): Card {
  return normCard({
    key: d.key, word: d.word, lemma: d.lemma || d.word, ru: d.ru ?? '', grammar: d.grammar ?? '', sentence: d.sentence ?? '',
    sentenceRu: d.sentenceRu ?? '', bookId: d.bookId ?? '', createdAt: at, due: at, kind, ref, examples: d.examples ?? [],
  })
}

/** «Знаю»: straight to the middle of the ladder, next review in a week (UserData.knownCopy). */
function knownCopy(w: Card, existing: Card | null, now: number): Card {
  return {
    ...w,
    stage: Math.max(existing?.stage ?? 0, KNOWN_STAGE),
    intervalDays: Math.max(existing?.intervalDays ?? 0, KNOWN_INTERVAL_DAYS),
    reps: Math.max(existing?.reps ?? 0, 2),
    due: Math.max(existing?.due ?? 0, now + KNOWN_INTERVAL_DAYS * DAY),
    lastReviewed: now,
  }
}

export const progress = new Progress()
