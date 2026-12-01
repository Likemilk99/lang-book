// A review session — review/ReviewViewModel.kt: the queue of cards and dialogs, choosing exercises, recording
// answers. An answer goes to the phone as an op (progress.send); a card failed with «Снова» comes back a few
// exercises later with another exercise type.
import { get } from './api.svelte'
import * as audio from './audio'
import type { ReplyItem } from './books'
import {
  ExerciseBuilder, OUTCOME, flashStage, phraseClip, type BookToken, type Direction, type Exercise, type ExerciseType,
  type Outcome, type Pool, type PoolPhrase,
} from './exercises'
import { progress } from './progress.svelte'
import { canListen } from './speech'
import { AGAIN, HARD, MAX_STAGE, isPhrase, pickBatch, pickForPractice, schedule, type Card } from './srs'

export type Mode = 'mixed' | 'cards'
export type Items = 'all' | 'words' | 'phrases'

export const accepts = (items: Items, c: Card): boolean => (items === 'all' ? true : items === 'words' ? !isPhrase(c) : isPhrase(c))

/** `front` — the side of a failed flash card: it comes back on the same side until answered. */
type Entry = { kind: 'card'; card: Card; avoid: ExerciseType | null; front?: boolean } | { kind: 'dialog'; reply: ReplyItem }
export interface Task { id: number; entry: Entry; ex: Exercise }
export interface Answer { outcome: Outcome; note?: string }

const PRACTICE_SIZE = 15
const MAX_DIALOGS = 3
const REQUEUE_GAP = 3
const SETTINGS = 'lectura.review'

interface ReviewSettings { mode: Mode; items: Items; direction: Direction; autoWord: boolean; autoExample: boolean }

function loadSettings(): ReviewSettings {
  const d: ReviewSettings = { mode: 'mixed', items: 'all', direction: 'mixed', autoWord: true, autoExample: false }
  try {
    return { ...d, ...JSON.parse(localStorage.getItem(SETTINGS) ?? '{}') }
  } catch {
    return d
  }
}

class Session {
  settings: ReviewSettings = $state(loadSettings())
  pool: Pool | null = $state(null)
  started = $state(false)
  practice = $state(false)
  current: Task | null = $state(null)
  answer: Answer | null = $state(null)
  results: { type: ExerciseType; ok: boolean }[] = $state([])
  queue: Entry[] = $state([])
  readonly speech = canListen()
  private builder: ExerciseBuilder | null = null
  private lastType: ExerciseType | null = null
  private nextId = 0
  /** The card as last recorded (for repeats within the session). */
  private latest = new Map<string, Card>()
  /** The answer was already shown (and spoken) before the final grade (SpeakCheck). */
  private answerSpokenFor: number | null = null

  get remaining(): number {
    return this.queue.length + (this.current && !this.answer ? 1 : 0)
  }

  async loadPool(): Promise<void> {
    if (this.pool) return
    const raw = await get<{ tokens: [string, string, string][]; replies: Record<string, [number, ReplyItem[]][]>; phrases: Record<string, PoolPhrase> }>(
      '/web/review-pool',
    )
    const tokens: BookToken[] = raw.tokens.map(([form, ru, g]) => ({ form, ru, g }))
    // Dialogs from the chapters the learner reached (the phone's reading position).
    const replies: ReplyItem[] = []
    for (const [bookId, chapters] of Object.entries(raw.replies)) {
      const upTo = progress.books.get(bookId)?.chapter
      if (upTo === undefined) continue
      for (const [ci, list] of chapters) if (ci <= upTo) replies.push(...list)
    }
    this.pool = { items: [], tokens, replies, phrases: raw.phrases }
  }

  saveSettings(): void {
    localStorage.setItem(SETTINGS, JSON.stringify(this.settings))
  }

  dueChosen(now = Date.now()): Card[] {
    return progress.due(now).filter((c) => accepts(this.settings.items, c))
  }

  practiceCount(items: Items = this.settings.items, now = Date.now()): number {
    return Math.min(PRACTICE_SIZE, progress.list().filter((c) => c.due > now && accepts(items, c)).length)
  }

  start(): void {
    this.begin(pickBatch(this.dueChosen()), false)
  }

  startPractice(): void {
    this.begin(pickForPractice(progress.list().filter((c) => accepts(this.settings.items, c)), PRACTICE_SIZE, Date.now()), true)
  }

  stop(): void {
    audio.stop()
    this.started = false
    this.current = null
    this.answer = null
  }

  private begin(cards: Card[], isPractice: boolean): void {
    this.saveSettings()
    this.practice = isPractice
    const pool = { ...(this.pool ?? { tokens: [], replies: [], phrases: {} }), items: progress.list() }
    this.builder = new ExerciseBuilder(pool, this.speech, this.settings.direction)
    this.lastType = null
    this.latest.clear()
    const q: Entry[] = cards.map((card) => ({ kind: 'card', card, avoid: null }))
    if (this.settings.mode === 'mixed' && q.length && pool.replies.length) {
      const picked = [...pool.replies].sort(() => Math.random() - 0.5).slice(0, MAX_DIALOGS)
      for (const reply of picked) q.splice(1 + Math.floor(Math.random() * q.length), 0, { kind: 'dialog', reply })
    }
    this.queue = q
    this.results = []
    this.started = true
    this.advance()
  }

  /** «Дальше». */
  next(): void {
    audio.stop()
    this.advance()
  }

  private advance(): void {
    this.answer = null
    const e = this.queue.shift()
    if (!e || !this.builder) {
      this.current = null
      return
    }
    const ex = e.kind === 'card'
      ? this.builder.forCard(e.card, this.lastType, e.avoid, this.settings.mode === 'cards', e.front ?? null)
      : this.builder.forReply(e.reply)
    this.lastType = ex.type
    this.current = { id: this.nextId++, entry: e, ex }
    this.onAppear(ex)
  }

  /** The result of an automatically checked exercise. */
  submit(a: Answer): void {
    const task = this.current
    if (!task || this.answer) return
    audio.stop()
    this.answer = a
    const o = OUTCOME[a.outcome]
    this.results.push({ type: task.ex.type, ok: o.ok })
    if (task.ex.type === 'dialog') progress.send({ kind: 'free', correct: o.ok })
    else this.record(task.ex.card, task.ex.type, o.grade, o.stage)
    this.speakFeedback(task)
  }

  /** A flash card graded by a button: record and go on. */
  gradeFlash(g: number): void {
    const task = this.current
    if (!task || task.ex.type !== 'flash') return
    audio.stop()
    this.results.push({ type: 'flash', ok: g >= HARD })
    this.record(task.ex.card, 'flash', g, flashStage(g), task.ex.spanishFront)
    this.advance()
  }

  private record(card: Card, type: ExerciseType, grade: number, delta: number, front?: boolean): void {
    const w = this.latest.get(card.key) ?? card
    if (this.practice) progress.send({ kind: 'practice', key: card.key, correct: grade >= HARD })
    else progress.send({ kind: 'review', key: card.key, grade, stage: delta })
    const saved = progress.cards.get(card.key)
    if (saved) this.latest.set(card.key, saved)
    if (grade === AGAIN) {
      // Comes back a few exercises later with another type — as recordReview would store it.
      const again = { ...schedule(w, grade, Date.now()), stage: Math.min(MAX_STAGE, Math.max(0, w.stage + delta)) }
      const avoid = this.settings.mode === 'cards' ? null : type
      // A failed flash card comes back on the same side: a miss in RU→ES isn't «fixed» by an ES→RU answer.
      this.queue.splice(Math.min(this.queue.length, REQUEUE_GAP + Math.floor(Math.random() * 3)), 0, { kind: 'card', card: again, avoid, front })
    }
  }

  // ---------------------------------------------------------------- voice: Spanish only, when it appears

  /** The narrator for phrasebook phrases, else the browser voice. */
  speakEs(text: string, ref = ''): Promise<void> {
    const clip = this.pool ? phraseClip(this.pool, ref, text) : null
    return clip ? audio.playUrl(`/web/clip/${clip}.m4a`) : audio.say(text)
  }

  private async speakSequence(texts: string[]): Promise<void> {
    for (const t of texts) {
      if (!this.started) return
      await audio.say(t)
    }
  }

  private onAppear(ex: Exercise): void {
    const auto = this.settings.autoWord || this.settings.autoExample
    switch (ex.type) {
      case 'flash':
        if (ex.spanishFront) this.speakCard(ex.card)
        break
      case 'listenChoice':
      case 'listenRepeat':
        void this.speakEs(ex.card.word, ex.card.ref)
        break
      case 'dialog':
        void audio.say(ex.reply.prompt)
        break
      case 'clozeChoice':
      case 'clozeInput':
        if (auto) void this.speakCloze(ex.cloze.before, ex.cloze.after)
        break
    }
  }

  /** The gap sentence read with a pause in the gap. */
  async speakCloze(before: string, after: string): Promise<void> {
    if (before.trim()) await audio.say(before)
    await new Promise((r) => setTimeout(r, 900))
    if (after.replace(/[\s.,;:!?¡¿…"«»—-]/g, '')) await audio.say(after)
  }

  onFlashRevealed(ex: Exercise): void {
    if (ex.type === 'flash' && !ex.spanishFront) this.speakCard(ex.card)
  }

  /** «Сказать вслух» failed: the right answer is shown now. */
  onAnswerShown(text: string, ref: string): void {
    this.answerSpokenFor = this.current?.id ?? null
    if (this.settings.autoWord) void this.speakEs(text, ref)
  }

  private speakFeedback(task: Task): void {
    if (this.answerSpokenFor !== null && this.answerSpokenFor === task.id) return
    const ex = task.ex
    const { autoWord, autoExample } = this.settings
    if (ex.type === 'build') {
      if (autoWord || autoExample) void audio.say(ex.card.sentence)
    } else if (ex.type === 'dialog') {
      if (autoWord) void audio.say(ex.options[ex.answer])
    } else if (ex.type === 'pattern') {
      if (autoWord) void this.speakEs(ex.es, ex.card.ref)
    } else {
      this.speakCard(ex.card)
    }
  }

  private speakCard(w: Card): void {
    if (w.ref && this.pool && phraseClip(this.pool, w.ref, w.word)) {
      if (this.settings.autoWord) void this.speakEs(w.word, w.ref)
      return
    }
    const list = [this.settings.autoWord ? w.word : '', this.settings.autoExample ? w.sentence : ''].filter((t) => t.trim())
    void this.speakSequence(list)
  }
}

export const session = new Session()
