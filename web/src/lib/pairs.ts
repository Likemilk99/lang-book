// «Пары на время» — the same rules as the app (android/.../pairs/PairsGame.kt, docs/pairs-game.md).
// Spanish words on the left, Russian translations on the right; match as many as you can before the time runs out.
// A warm-up: it never moves the review schedule; missed words can be sent to review at the end.

import { loose } from './match'
import { MAX_STAGE, isPhrase, recall, shuffled, type Card } from './srs'

export type PairsMode = 'text' | 'audio'

export const MODES: Record<PairsMode, { label: string; seconds: number; startRows: number; maxRows: number }> = {
  text: { label: 'Слово — перевод', seconds: 90, startRows: 5, maxRows: 7 },
  audio: { label: 'На слух', seconds: 120, startRows: 4, maxRows: 6 },
}

export const DECK_SIZE = 60
export const MIN_WORDS = 8
export const MISS_PENALTY_MS = 3000
export const STREAK = 5
export const STREAK_BONUS_MS = 2000
export const GROW_EVERY = 10
const MAX_ES_LENGTH = 24
const MAX_HARD_ON_BOARD = 2
const SEPARATORS = /[,;/]/

export type Side = 'es' | 'ru'
export interface PairItem { id: number; card: Card; es: string; ru: string }
export interface Pick { side: Side; index: number }
export type TapResult = 'none' | 'select' | 'match' | 'miss'

export interface PairsState {
  left: (PairItem | null)[]
  right: (PairItem | null)[]
  selected: Pick | null
  remainingMs: number
  matched: number
  mistakes: number
  streak: number
  /** The pair matched last — shown under the board with the full translation. */
  last: PairItem | null
  over: boolean
}

// ---------------------------------------------------------------- deck

/** Words only (phrases don't fit a button), with a translation, short enough. */
export const eligible = (cards: Card[]): Card[] =>
  cards.filter((c) => !isPhrase(c) && c.ru.trim() && c.word.trim() && c.word.length <= MAX_ES_LENGTH)

const weakness = (w: Card, now: number): number =>
  1 - recall(w, now) + 0.15 * Math.min(w.lapses, 5) + (0.1 * (MAX_STAGE - w.stage)) / MAX_STAGE

/** ~50 % fading and hard ones, ~30 % stages 1–4 due soonest, the rest any other. Shuffled. */
export function pickDeck(cards: Card[], now: number, rnd: () => number = Math.random, size = DECK_SIZE): Card[] {
  const all = eligible(cards)
  if (all.length <= size) return shuffled(all, rnd)
  const weak = all
    .map((c) => [c, weakness(c, now) + rnd() * 0.15] as const)
    .sort((a, b) => b[1] - a[1])
    .slice(0, Math.floor(size / 2))
    .map(([c]) => c)
  const taken = new Set(weak.map((c) => c.key))
  const mid = all.filter((c) => !taken.has(c.key) && c.stage >= 1 && c.stage <= 4).sort((a, b) => a.due - b.due).slice(0, Math.floor((size * 3) / 10))
  mid.forEach((c) => taken.add(c.key))
  const rest = shuffled(all.filter((c) => !taken.has(c.key)), rnd).slice(0, size - weak.length - mid.length)
  return shuffled([...weak, ...mid, ...rest], rnd)
}

/** A word that keeps failing: at most two of them on a board. */
export const isHard = (w: Card): boolean => w.lapses >= 5 || (w.stage === 0 && w.lapses >= 3)

/** The first meaning, to fit a button: «заканчиваться, кончаться» → «заканчиваться». */
export const shortRu = (ru: string): string => ru.split(SEPARATORS).map((s) => s.trim()).find(Boolean) ?? ru.trim()

/** All meanings, normalized: «звонить, звать» → [звонить, звать]; «(с)делать» → [сделать]. */
export const meaningsOf = (ru: string): string[] => ru.split(SEPARATORS).map((s) => loose(s.replace(/[()]/g, ''))).filter(Boolean)

/** Two cards can't share a board when a translation or the Spanish could belong to both (ser/estar → «быть»). */
export function conflict(a: Card, b: Card): boolean {
  if (loose(a.word) === loose(b.word)) return true
  const ma = new Set(meaningsOf(a.ru))
  return meaningsOf(b.ru).some((m) => ma.has(m)) || loose(shortRu(a.ru)) === loose(shortRu(b.ru))
}

export const fits = (w: Card, board: Card[]): boolean =>
  board.every((c) => c.key !== w.key && !conflict(c, w)) && (!isHard(w) || board.filter(isHard).length < MAX_HARD_ON_BOARD)

// ---------------------------------------------------------------- game

/** One game. Pure logic: time comes in through tick(), so tests drive it. */
export class PairsGame {
  state: PairsState
  /** Words missed in this game, by card key (the item tapped first is the one that was being looked for). */
  readonly missed = new Map<string, PairItem>()
  private readonly source: Card[]
  private deck: Card[]
  private nextId = 0

  constructor(words: Card[], readonly mode: PairsMode, now = Date.now(), private rnd: () => number = Math.random) {
    this.source = pickDeck(words, now, rnd)
    this.deck = [...this.source]
    const rows = MODES[mode].startRows
    const empty = Array<PairItem | null>(rows).fill(null)
    this.state = {
      left: empty, right: [...empty], selected: null, remainingMs: MODES[mode].seconds * 1000,
      matched: 0, mistakes: 0, streak: 0, last: null, over: false,
    }
    this.state = this.refill(this.state, true)
  }

  tick(elapsedMs: number): void {
    const s = this.state
    if (s.over || elapsedMs <= 0) return
    const left = s.remainingMs - elapsedMs
    this.state = left <= 0 ? { ...s, remainingMs: 0, over: true, selected: null } : { ...s, remainingMs: left }
  }

  /** Ends the game now («Назад»). */
  finish(): void {
    this.state = { ...this.state, over: true, selected: null }
  }

  tap(side: Side, index: number): TapResult {
    const s = this.state
    if (s.over) return 'none'
    const item = (side === 'es' ? s.left : s.right)[index]
    if (!item) return 'none'
    const sel = s.selected
    if (!sel || sel.side === side) {
      this.state = { ...s, selected: sel && sel.index === index ? null : { side, index } }
      return 'select'
    }
    const first = (sel.side === 'es' ? s.left : s.right)[sel.index]
    if (!first) return 'none'
    if (first.id === item.id) {
      const matched = s.matched + 1
      const streak = s.streak + 1
      const bonus = streak % STREAK === 0 ? STREAK_BONUS_MS : 0
      const { startRows, maxRows } = MODES[this.mode]
      const rows = Math.min(maxRows, startRows + Math.floor(matched / GROW_EVERY))
      const cleared = (col: (PairItem | null)[]) => [
        ...col.map((p) => (p?.id === item.id ? null : p)),
        ...Array<PairItem | null>(rows - col.length).fill(null),
      ]
      this.state = this.refill({
        ...s, left: cleared(s.left), right: cleared(s.right), selected: null,
        matched, streak, last: item, remainingMs: s.remainingMs + bonus,
      })
      return 'match'
    }
    if (!this.missed.has(first.card.key)) this.missed.set(first.card.key, first)
    const left = s.remainingMs - MISS_PENALTY_MS
    this.state = { ...s, selected: null, mistakes: s.mistakes + 1, streak: 0, remainingMs: Math.max(0, left), over: left <= 0 }
    return 'miss'
  }

  /** New pairs go into free rows once two are free (or the board is nearly empty); Russian is shuffled among them. */
  private refill(s: PairsState, force = false): PairsState {
    const freeLeft = s.left.flatMap((p, i) => (p ? [] : [i]))
    const onBoard = s.left.filter((p): p is PairItem => !!p)
    if (!freeLeft.length || (!force && freeLeft.length < 2 && onBoard.length > 2)) return s
    const board = onBoard.map((p) => p.card)
    const fresh: PairItem[] = []
    for (let k = 0; k < freeLeft.length; k++) {
      const w = this.draw(board)
      if (!w) break
      board.push(w)
      fresh.push({ id: this.nextId++, card: w, es: w.word, ru: shortRu(w.ru) })
    }
    const left = [...s.left]
    const right = [...s.right]
    fresh.forEach((p, k) => (left[freeLeft[k]] = p))
    const freeRight = this.rowsFor(right.flatMap((p, i) => (p ? [] : [i])).slice(0, fresh.length), fresh.map((p) => left.indexOf(p)))
    fresh.forEach((p, k) => (right[freeRight[k]] = p))
    return { ...s, left, right, over: s.over || left.every((p) => !p) }
  }

  /** Translations go into free rows so that as few as possible land in their word's row (matched without reading). */
  private rowsFor(free: number[], rows: number[]): number[] {
    const same = (order: number[]) => order.filter((r, k) => r === rows[k]).length
    let best = shuffled(free, this.rnd)
    for (let k = 0; k < 20 && same(best) > 0; k++) {
      const next = shuffled(free, this.rnd)
      if (same(next) < same(best)) best = next
    }
    return best
  }

  /** The next word that can share the board; the deck starts over when it runs out. */
  private draw(board: Card[]): Card | null {
    if (!this.deck.length) this.deck = shuffled(this.source, this.rnd)
    const i = this.deck.findIndex((w) => fits(w, board))
    if (i >= 0) return this.deck.splice(i, 1)[0]
    return shuffled(this.source, this.rnd).find((w) => fits(w, board)) ?? null
  }
}
