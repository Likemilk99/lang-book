// Exercises of a review session — review/Model.kt and review/ExerciseBuilder.kt.
//
// The difficulty ladder (by Card.stage). Speaking from the first meeting: first repeating after the narrator, then
// on your own.
//  0–2 → listen and repeat / by ear / flash card / cloze with choices (recognition + pronunciation)
//  3–4 → say it / by the pattern / cloze typed / build the sentence / flash card RU→ES (recall)
//  5–6 → say it / by the pattern / cloze typed / build the sentence (productive speech)
// Phrases get the speaking exercises twice as often. The type is random among the ones possible for the card,
// never the one just shown, nor the one the card was just failed on.
import type { ReplyItem } from './books'
import { cloze as findCloze, grammarClass, loose, matchCase, plainForm, tiles, type Cloze } from './match'
import { AGAIN, EASY, GOOD, HARD, allExamples, formOf, isPhrase, shuffled, withExample, type Card } from './srs'

export type ExerciseType =
  | 'flash' | 'say' | 'clozeChoice' | 'clozeInput' | 'listenChoice' | 'build' | 'dialog' | 'listenRepeat' | 'pattern'

export type Direction = 'es_ru' | 'ru_es' | 'mixed'

/** The result of an automatically checked exercise → (grade, stage change). */
export const OUTCOME = {
  correct: { grade: GOOD, stage: 1, ok: true },
  hard: { grade: HARD, stage: 0, ok: true },
  wrong: { grade: AGAIN, stage: -1, ok: false },
} as const
export type Outcome = keyof typeof OUTCOME

/** Flash card grade buttons → stage change (ReviewViewModel.gradeFlash). */
export const flashStage = (g: number): number => (g === AGAIN ? -1 : g === HARD ? 0 : 1)
export const GRADES = [
  { g: AGAIN, title: 'Снова', tone: 'bad' },
  { g: HARD, title: 'Трудно', tone: 'warn' },
  { g: GOOD, title: 'Хорошо', tone: 'good' },
  { g: EASY, title: 'Легко', tone: 'easy' },
] as const

export type Exercise =
  | { type: 'flash'; card: Card; spanishFront: boolean }
  | { type: 'say'; card: Card }
  | { type: 'listenRepeat'; card: Card }
  | { type: 'pattern'; card: Card; pattern: string; variant: number; es: string; ru: string }
  | { type: 'clozeChoice'; card: Card; cloze: Cloze; options: string[] }
  | { type: 'clozeInput'; card: Card; cloze: Cloze }
  | { type: 'listenChoice'; card: Card; options: string[] }
  | { type: 'build'; card: Card; target: string[]; tiles: string[] }
  | { type: 'dialog'; reply: ReplyItem; options: string[]; answer: number }

export interface BookToken { form: string; ru: string; g: string }
export interface PoolPhrase { id: string; es: string; ru: string; pattern: string; slots: { es: string; ru: string }[]; clips: boolean[] }

/** Material for the exercises. */
export interface Pool {
  /** All saved cards (not only the due ones). */
  items: Card[]
  /** Unique words of the books — a source of distractors. */
  tokens: BookToken[]
  /** Dialog exercises from the chapters the learner reached. */
  replies: ReplyItem[]
  /** Phrasebook phrases by id (Card.ref) — patterns and narrator clips. */
  phrases: Record<string, PoolPhrase>
}

const GAP = '___'
const WORD_TYPES: ExerciseType[] = ['flash', 'say', 'clozeChoice', 'clozeInput', 'listenChoice', 'build', 'listenRepeat', 'pattern']

export class ExerciseBuilder {
  constructor(
    private pool: Pool,
    private speech: boolean,
    private direction: Direction,
    private rnd: () => number = Math.random,
  ) {}

  /** `front` — the card side when it is already set (a failed card coming back). */
  forCard(card: Card, last: ExerciseType | null, avoid: ExerciseType | null, cardsOnly: boolean, front: boolean | null = null): Exercise {
    const w = this.withNextExample(card)
    const flash = (): Exercise => ({ type: 'flash', card: w, spanishFront: front ?? this.spanishFront(w.stage) })
    if (cardsOnly) return flash()
    const ladder = this.ladder(w.stage, isPhrase(w))
    const everything = shuffled(WORD_TYPES, this.rnd)
    const attempts = [
      ladder.filter((t) => t !== last && t !== avoid),
      ladder.filter((t) => t !== last),
      everything.filter((t) => t !== last && t !== avoid),
      everything.filter((t) => t !== last),
    ]
    for (const candidates of attempts) {
      for (const t of shuffled(candidates, this.rnd)) {
        const ex = this.build(w, t, front)
        if (ex) return ex
      }
    }
    return flash()
  }

  forReply(r: ReplyItem): Exercise {
    const order = shuffled(r.options.map((_, i) => i), this.rnd)
    return { type: 'dialog', reply: r, options: order.map((i) => r.options[i]), answer: order.indexOf(r.answer) }
  }

  /** A card has several examples (hablar: «Hablo español», «Hablamos mucho»): take one not shown last time. */
  withNextExample(w: Card): Card {
    if (isPhrase(w)) return w
    const all = allExamples(w)
    if (!all.length) return w
    const fresh = all.filter((e) => e.sentence.trim().toLowerCase() !== w.sentence.trim().toLowerCase())
    const list = fresh.length ? fresh : all
    return withExample(w, list[Math.floor(this.rnd() * list.length)])
  }

  /** Types for a stage; a repeated type comes up more often. */
  ladder(stage: number, phrase: boolean): ExerciseType[] {
    const rep = (t: ExerciseType) => Array<ExerciseType>(phrase ? 2 : 1).fill(t)
    if (stage <= 0) return [...rep('listenRepeat'), 'listenChoice', 'flash', 'clozeChoice']
    if (stage <= 2) return [...rep('listenRepeat'), 'clozeChoice', 'listenChoice', 'flash']
    if (stage <= 4) return [...rep('say'), ...rep('pattern'), 'clozeInput', 'build', 'flash']
    return [...rep('say'), ...rep('pattern'), 'clozeInput', 'build']
  }

  /** New cards Spanish side first, confident ones Russian side, in between — as set. */
  private spanishFront(stage: number): boolean {
    if (stage <= 0) return true
    if (stage >= 3 && stage <= 4) return false
    return this.direction === 'es_ru' ? true : this.direction === 'ru_es' ? false : this.rnd() < 0.5
  }

  private build(w: Card, type: ExerciseType, front: boolean | null = null): Exercise | null {
    switch (type) {
      case 'flash':
        return { type, card: w, spanishFront: front ?? this.spanishFront(w.stage) }
      case 'say':
        return this.speech && w.ru.trim() ? { type, card: w } : null
      case 'listenRepeat':
        return this.speech ? { type, card: w } : null
      case 'pattern':
        return this.patternSay(w)
      case 'clozeChoice': {
        const c = this.cloze(w)
        if (!c) return null
        const wrong = this.formDistractors(w, c.answer).map((o) => matchCase(o, c.answer))
        return wrong.length < 2 ? null : { type, card: w, cloze: c, options: shuffled([...wrong, c.answer], this.rnd) }
      }
      case 'clozeInput': {
        const c = this.cloze(w)
        return c ? { type, card: w, cloze: c } : null
      }
      case 'listenChoice': {
        const wrong = this.ruDistractors(w)
        return !w.ru.trim() || wrong.length < 2 ? null : { type, card: w, options: shuffled([...wrong, w.ru], this.rnd) }
      }
      case 'build': {
        const target = tiles(w.sentence)
        if (target.length < 3 || target.length > 12 || !w.sentenceRu.trim()) return null
        let t = shuffled(target, this.rnd)
        for (let i = 0; i < 5 && t.join('\u0001') === target.join('\u0001'); i++) t = shuffled(target, this.rnd)
        return { type, card: w, target, tiles: t }
      }
      default:
        return null
    }
  }

  /** The gap is where the form from the text stands; no exercise if the whole sentence would be the gap. */
  private cloze(w: Card): Cloze | null {
    const c = findCloze(w.sentence, formOf(w))
    return c && (c.before.trim() || c.after.trim()) ? c : null
  }

  /** Another variant of a phrasebook pattern (not the phrase itself — that one is learned anyway). */
  private patternSay(w: Card): Exercise | null {
    if (!this.speech || !w.ref) return null
    const p = this.pool.phrases[w.ref]
    if (!p || !p.pattern.includes(GAP) || p.slots.length < 2) return null
    const ks = p.slots.map((_, i) => i).filter((i) => p.slots[i].es !== w.word)
    if (!ks.length) return null
    const k = ks[Math.floor(this.rnd() * ks.length)]
    return { type: 'pattern', card: w, pattern: p.pattern, variant: k, es: p.slots[k].es, ru: p.slots[k].ru }
  }

  /** Spanish forms of the same kind: similar saved ones → words from the books → any others. */
  private formDistractors(w: Card, answer: string): string[] {
    const cls = grammarClass(w.grammar)
    const others = this.pool.items.filter((o) => o.key !== w.key)
    const sameKind = others.filter((o) => o.kind === w.kind)
    const similarity = (o: Card) =>
      o.grammar.trim() && o.grammar === w.grammar ? 2 : cls && grammarClass(o.grammar) === cls ? 1 : isPhrase(w) ? 1 : 0
    const similar = shuffled(sameKind.map((o) => [o, similarity(o)] as const).filter(([, s]) => s > 0), this.rnd)
      .sort((a, b) => b[1] - a[1])
      .map(([o]) => plainForm(formOf(o), o.lemma))
    const fromBooks = isPhrase(w) || !cls ? [] : shuffled(this.pool.tokens.filter((t) => grammarClass(t.g) === cls), this.rnd).map((t) => t.form)
    const rest = [...shuffled(sameKind, this.rnd), ...shuffled(others.filter((o) => o.kind !== w.kind), this.rnd)].map((o) => plainForm(formOf(o), o.lemma))
    return distinct([...similar, ...fromBooks, ...rest], [answer, w.word])
  }

  /** Russian translations: other saved ones of the same kind → the rest → words from the books. */
  private ruDistractors(w: Card): string[] {
    const others = this.pool.items.filter((o) => o.key !== w.key && o.ru.trim())
    const candidates = [
      ...shuffled(others.filter((o) => o.kind === w.kind), this.rnd).map((o) => o.ru),
      ...shuffled(others.filter((o) => o.kind !== w.kind), this.rnd).map((o) => o.ru),
      ...shuffled(this.pool.tokens, this.rnd).slice(0, 200).map((t) => t.ru),
    ]
    return distinct(candidates, [w.ru])
  }
}

/** Unique options (no case, punctuation or accents) that differ from the answer. */
function distinct(candidates: string[], exclude: string[], limit = 3): string[] {
  const seen = new Set(exclude.map(loose))
  const out: string[] = []
  for (const c of candidates) {
    const k = loose(c)
    if (!c.trim() || !k || seen.has(k)) continue
    seen.add(k)
    out.push(c)
    if (out.length >= limit) break
  }
  return out
}

/** The narrator clip of a phrasebook phrase or one of its variants for this text (speakEs on the phone). */
export function phraseClip(pool: Pool, ref: string, es: string): string | null {
  const p = pool.phrases[ref]
  if (!ref || !p) return null
  const same = (a: string) => a.trim().toLowerCase() === es.trim().toLowerCase()
  if (same(p.es)) return p.clips[0] ? `phrasebook/${p.id}` : null
  const k = p.slots.findIndex((s) => same(s.es))
  if (k < 0) return null
  if (k === 0) return p.clips[0] ? `phrasebook/${p.id}` : null
  return p.clips[k] ? `phrasebook/${p.id}_${k}` : null
}
