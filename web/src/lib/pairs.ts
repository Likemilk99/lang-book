// «Пары на время» — the same rules as the app (android/.../pairs/PairsGame.kt, docs/pairs-game.md).
// Spanish words on the left, Russian translations on the right. Three rounds, each with its own words; a round ends
// when all its pairs are matched, the game ends when a round's time runs out. It never moves the review schedule.

import { loose } from './match'
import { MAX_STAGE, isPhrase, recall, shuffled, type Card } from './srs'

export type PairsMode = 'text' | 'audio'

export const MODES: Record<PairsMode, { label: string; roundSeconds: number[] }> = {
  text: { label: 'Слово — перевод', roundSeconds: [45, 50, 55] },
  audio: { label: 'На слух', roundSeconds: [70, 75, 85] },
}

export const ROUND_SIZES = [8, 11, 14]
export const ROWS = 5
export const MIN_WORDS = 8
/** A word matched without a mistake waits this long before it is taken again (unless there is nothing else). */
export const RECENT_MS = 20 * 60 * 60 * 1000
export const MISS_PENALTY_MS = 3000
export const STREAK = 5
export const STREAK_BONUS_MS = 2000
export const POINTS_PER_PAIR = 10
/** A match is replaced once this many rows are free (or the round has fewer words left). */
export const REFILL_AT = 2
const MAX_ES_LENGTH = 24
const MAX_HARD_ON_BOARD = 2
const MAX_HARD_IN_ROUND = 4
const SEPARATORS = /[,;/]/

export type Side = 'es' | 'ru'
export type Phase = 'playing' | 'break' | 'over'
/** `fresh` — it came in during the round (not on the round's first board): the cell shows it appearing. */
export interface PairItem { id: number; card: Card; es: string; ru: string; fresh: boolean }
export interface Pick { side: Side; index: number }
export type TapResult = 'none' | 'select' | 'match' | 'miss'

export interface PairsState {
  left: (PairItem | null)[]
  right: (PairItem | null)[]
  phase: Phase
  /** 0-based. */
  round: number
  rounds: number
  roundSize: number
  roundMatched: number
  roundMs: number
  remainingMs: number
  selected: Pick | null
  matched: number
  mistakes: number
  streak: number
  /** 10 per pair + the seconds left when a round is done. */
  points: number
  /** Seconds left when the last round was done (shown in the break). */
  roundBonus: number
  /** The pair matched last — shown under the board with the full translation. */
  last: PairItem | null
  /** All rounds done (not ended by the time or «Назад»). */
  won: boolean
}

// ---------------------------------------------------------------- words

/** Words only (phrases don't fit a button), with a translation, short enough. */
export const eligible = (cards: Card[]): Card[] =>
  cards.filter((c) => !isPhrase(c) && c.ru.trim() && c.word.trim() && c.word.length <= MAX_ES_LENGTH)

const weakness = (w: Card, now: number): number =>
  1 - recall(w, now) + 0.15 * Math.min(w.lapses, 5) + (0.1 * (MAX_STAGE - w.stage)) / MAX_STAGE

/** A word that keeps failing: at most two of them on a board. */
export const isHard = (w: Card): boolean => w.lapses >= 5 || (w.stage === 0 && w.lapses >= 3)

const hardFits = (w: Card, board: Card[]): boolean => !isHard(w) || board.filter(isHard).length < MAX_HARD_ON_BOARD

/** The first meaning, to fit a button: «заканчиваться, кончаться» → «заканчиваться». */
export const shortRu = (ru: string): string => ru.split(SEPARATORS).map((s) => s.trim()).find(Boolean) ?? ru.trim()

/** All meanings, normalized: «звонить, звать» → [звонить, звать]; «(с)делать» → [сделать]. */
export const meaningsOf = (ru: string): string[] => ru.split(SEPARATORS).map((s) => loose(s.replace(/[()]/g, ''))).filter(Boolean)

/** Two cards can't share a round when a translation or the Spanish could belong to both (ser/estar → «быть»). */
export function conflict(a: Card, b: Card): boolean {
  if (a.key === b.key || loose(a.word) === loose(b.word)) return true
  const ma = new Set(meaningsOf(a.ru))
  return meaningsOf(b.ru).some((m) => ma.has(m)) || loose(shortRu(a.ru)) === loose(shortRu(b.ru))
}

const fitsRound = (w: Card, set: Card[]): boolean =>
  set.every((c) => !conflict(c, w)) && (!isHard(w) || set.filter(isHard).length < MAX_HARD_IN_ROUND)

/**
 * The words of a game split into rounds: ~50 % fading and hard ones, ~30 % stages 1–4 due soonest, the rest random.
 * Words matched cleanly in the last RECENT_MS (`recent`: key → when) go last. With enough words the hardest are
 * spread over the rounds; with few the rounds fill in order. Inside a round no two words clash.
 */
export function makeRounds(cards: Card[], now: number, recent: Record<string, number> = {}, rnd: () => number = Math.random): Card[][] {
  const all = eligible(cards)
  const total = ROUND_SIZES.reduce((a, b) => a + b, 0)
  const isRecent = (c: Card) => (recent[c.key] ?? -Infinity) > now - RECENT_MS
  const fresh = all.filter((c) => !isRecent(c))
  const stale = all.filter(isRecent).sort((a, b) => recent[a.key] - recent[b.key])
  const weak = fresh
    .map((c) => [c, weakness(c, now) + rnd() * 0.15] as const)
    .sort((a, b) => b[1] - a[1])
    .slice(0, Math.floor(total / 2))
    .map(([c]) => c)
  const taken = new Set(weak.map((c) => c.key))
  const mid = fresh.filter((c) => !taken.has(c.key) && c.stage >= 1 && c.stage <= 4).sort((a, b) => a.due - b.due).slice(0, Math.floor((total * 3) / 10))
  mid.forEach((c) => taken.add(c.key))
  const rest = shuffled(fresh.filter((c) => !taken.has(c.key)), rnd)
  const ordered = [...weak, ...mid, ...rest, ...stale]

  const sets: Card[][] = ROUND_SIZES.map(() => [])
  const spread = all.length >= total
  for (const w of ordered) {
    if (sets.every((s, i) => s.length >= ROUND_SIZES[i])) break
    const open = sets.flatMap((s, i) => (s.length < ROUND_SIZES[i] && fitsRound(w, s) ? [i] : []))
    if (!open.length) continue
    const target = spread ? open.reduce((a, b) => (ROUND_SIZES[b] - sets[b].length > ROUND_SIZES[a] - sets[a].length ? b : a)) : open[0]
    sets[target].push(w)
  }
  return sets.filter((s) => s.length).map((s) => shuffled(s, rnd))
}

// ---------------------------------------------------------------- game

/** One game. Pure logic: time comes in through tick(), so tests drive it. */
export class PairsGame {
  state: PairsState
  /** Words missed in this game, by card key (the item tapped first is the one that was being looked for). */
  readonly missed = new Map<string, PairItem>()
  /** Keys of the words matched in this game. */
  readonly matchedKeys = new Set<string>()
  private queue: Card[] = []
  private nextId = 0

  constructor(private sets: Card[][], readonly mode: PairsMode, private rnd: () => number = Math.random) {
    if (!sets.length) throw new Error('no words')
    this.state = {
      left: [], right: [], phase: 'playing', round: 0, rounds: sets.length, roundSize: 0, roundMatched: 0, roundMs: 0,
      remainingMs: 0, selected: null, matched: 0, mistakes: 0, streak: 0, points: 0, roundBonus: 0, last: null, won: false,
    }
    this.state = this.beginRound(this.state, 0)
  }

  static create(words: Card[], mode: PairsMode, now = Date.now(), recent: Record<string, number> = {}, rnd: () => number = Math.random): PairsGame {
    return new PairsGame(makeRounds(words, now, recent, rnd), mode, rnd)
  }

  roundSize(round: number): number {
    return this.sets[round]?.length ?? 0
  }

  /** «Начать раунд» after a break. */
  nextRound(): void {
    if (this.state.phase !== 'break') return
    this.state = this.beginRound(this.state, this.state.round + 1)
  }

  private beginRound(s: PairsState, round: number): PairsState {
    const set = this.sets[round]
    this.queue = [...set]
    const secs = MODES[this.mode].roundSeconds
    const ms = (secs[round] ?? secs[secs.length - 1]) * 1000
    const empty = Array<PairItem | null>(Math.min(ROWS, set.length)).fill(null)
    return this.refill(
      { ...s, left: empty, right: [...empty], phase: 'playing', round, roundSize: set.length, roundMatched: 0, roundMs: ms, remainingMs: ms, selected: null, last: null },
      false,
    )
  }

  tick(elapsedMs: number): void {
    const s = this.state
    if (s.phase !== 'playing' || elapsedMs <= 0) return
    const left = s.remainingMs - elapsedMs
    this.state = left <= 0 ? { ...s, remainingMs: 0, phase: 'over', selected: null } : { ...s, remainingMs: left }
  }

  /** Ends the game now («Назад»). */
  finish(): void {
    this.state = { ...this.state, phase: 'over', selected: null }
  }

  tap(side: Side, index: number): TapResult {
    const s = this.state
    if (s.phase !== 'playing') return 'none'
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
      this.matchedKeys.add(item.card.key)
      const streak = s.streak + 1
      const bonus = streak % STREAK === 0 ? STREAK_BONUS_MS : 0
      const cleared = (col: (PairItem | null)[]) => col.map((p) => (p?.id === item.id ? null : p))
      const after: PairsState = {
        ...s, left: cleared(s.left), right: cleared(s.right), selected: null, matched: s.matched + 1,
        roundMatched: s.roundMatched + 1, streak, last: item, remainingMs: s.remainingMs + bonus, points: s.points + POINTS_PER_PAIR,
      }
      // New pairs come in twos: with two new translations it isn't known which one is whose.
      const free = after.left.filter((p) => !p).length
      let next = free >= Math.min(REFILL_AT, this.queue.length) ? this.refill(after, true) : after
      if (next.roundMatched >= next.roundSize) {
        const secs = Math.floor(next.remainingMs / 1000)
        const last = next.round + 1 >= next.rounds
        next = { ...next, phase: last ? 'over' : 'break', points: next.points + secs, roundBonus: secs, won: last }
      }
      this.state = next
      return 'match'
    }
    if (!this.missed.has(first.card.key)) this.missed.set(first.card.key, first)
    const left = s.remainingMs - MISS_PENALTY_MS
    this.state = { ...s, selected: null, mistakes: s.mistakes + 1, streak: 0, remainingMs: Math.max(0, left), phase: left <= 0 ? 'over' : s.phase }
    return 'miss'
  }

  /** Every free row is filled at once (after a match, once REFILL_AT rows are free); translations avoid their word's row where possible. */
  private refill(s: PairsState, fresh: boolean): PairsState {
    const freeLeft = s.left.flatMap((p, i) => (p ? [] : [i]))
    if (!freeLeft.length || !this.queue.length) return s
    const board = s.left.filter((p): p is PairItem => !!p).map((p) => p.card)
    const added: PairItem[] = []
    for (let k = 0; k < freeLeft.length; k++) {
      const w = this.draw(board)
      if (!w) break
      board.push(w)
      added.push({ id: this.nextId++, card: w, es: w.word, ru: shortRu(w.ru), fresh })
    }
    const left = [...s.left]
    const right = [...s.right]
    added.forEach((p, k) => (left[freeLeft[k]] = p))
    const freeRight = this.rowsFor(right.flatMap((p, i) => (p ? [] : [i])).slice(0, added.length), added.map((p) => left.indexOf(p)))
    added.forEach((p, k) => (right[freeRight[k]] = p))
    return { ...s, left, right }
  }

  /** The next word of the round; a third hard word waits while two are on the board, if anything else is left. */
  private draw(board: Card[]): Card | null {
    if (!this.queue.length) return null
    const i = Math.max(0, this.queue.findIndex((w) => hardFits(w, board)))
    return this.queue.splice(i, 1)[0]
  }

  private rowsFor(free: number[], rows: number[]): number[] {
    const same = (order: number[]) => order.filter((r, k) => r === rows[k]).length
    let best = shuffled(free, this.rnd)
    for (let k = 0; k < 20 && same(best) > 0; k++) {
      const next = shuffled(free, this.rnd)
      if (same(next) < same(best)) best = next
    }
    return best
  }
}
