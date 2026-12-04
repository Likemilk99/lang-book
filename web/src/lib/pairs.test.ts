import { describe, expect, it } from 'vitest'
import {
  MISS_PENALTY_MS, MODES, POINTS_PER_PAIR, PairsGame, REFILL_AT, ROUND_SIZES, ROWS, STREAK, STREAK_BONUS_MS,
  conflict, eligible, isHard, makeRounds, shortRu,
} from './pairs'
import type { Card } from './srs'

function card(key: string, ru: string, o: Partial<Card> = {}): Card {
  return {
    key, word: key, lemma: key, ru, grammar: '', sentence: '', sentenceRu: '', bookId: '', createdAt: 0,
    due: 0, intervalDays: 0, ease: 2.5, reps: 0, lapses: 0, kind: 'word', stage: 2, lastReviewed: 0, practiceCount: 0, ref: '',
    examples: [], ...o,
  }
}

/** A seeded random (mulberry32) — the same game every run. */
function seeded(seed: number): () => number {
  let a = seed
  return () => {
    a = (a + 0x6d2b79f5) | 0
    let t = Math.imul(a ^ (a >>> 15), 1 | a)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

const words = Array.from({ length: 60 }, (_, i) => card(`es${i}`, `ru${i}`))
const total = ROUND_SIZES.reduce((a, b) => a + b, 0)
const game = (cards = words, mode: 'text' | 'audio' = 'text', seed = 1) => PairsGame.create(cards, mode, 0, {}, seeded(seed))

/** Matches the first pair on the board. */
function matchOne(g: PairsGame) {
  const s = g.state
  const i = s.left.findIndex(Boolean)
  const id = s.left[i]!.id
  g.tap('es', i)
  return g.tap('ru', s.right.findIndex((p) => p?.id === id))
}

describe('pairs words', () => {
  it('takes words only', () => {
    const cards = [card('perro', 'собака'), card('¿Qué tal?', 'как дела?', { kind: 'phrase' }), card('gato', '')]
    expect(eligible(cards).map((c) => c.key)).toEqual(['perro'])
  })
  it('three rounds of their own words', () => {
    const rounds = makeRounds(words, 0, {}, seeded(1))
    expect(rounds.map((r) => r.length)).toEqual(ROUND_SIZES)
    const keys = rounds.flat().map((c) => c.key)
    expect(new Set(keys).size).toBe(keys.length)
  })
  it('fading words first, spread over the rounds', () => {
    const weak = Array.from({ length: 40 }, (_, i) => card(`weak${i}`, `слабое${i}`, { stage: 0, lapses: 2 }))
    const strong = Array.from({ length: 100 }, (_, i) => card(`strong${i}`, `сильное${i}`, { stage: 6 }))
    const rounds = makeRounds([...weak, ...strong], 0, {}, seeded(1))
    expect(rounds.flat().filter((c) => c.key.startsWith('weak')).length).toBeGreaterThanOrEqual(total / 2)
    rounds.forEach((r) => expect(r.some((c) => c.key.startsWith('weak'))).toBe(true))
  })
  it('recently matched words wait', () => {
    const recent = Object.fromEntries(words.slice(0, 40).map((c) => [c.key, 0]))
    const keys = makeRounds(words, 1000, recent, seeded(2)).flat().map((c) => c.key)
    expect(words.slice(40).every((c) => keys.includes(c.key))).toBe(true)
    expect(keys.length).toBe(total)
  })
  it('short translation is the first meaning', () => {
    expect(shortRu('заканчиваться, кончаться')).toBe('заканчиваться')
    expect(shortRu('быть')).toBe('быть')
  })
  it('overlapping translations never share a round', () => {
    const ser = card('ser', 'быть')
    const estar = card('estar', 'быть, находиться')
    const llamar = card('llamar', 'звонить, звать')
    const gritar = card('gritar', 'кричать, звать')
    expect(conflict(ser, estar)).toBe(true)
    expect(conflict(llamar, gritar)).toBe(true)
    expect(conflict(ser, llamar)).toBe(false)
    for (let seed = 1; seed <= 10; seed++) {
      for (const r of makeRounds([ser, estar, llamar, gritar, ...words.slice(0, 10)], 0, {}, seeded(seed))) {
        const k = r.map((c) => c.key)
        expect(k.includes('ser') && k.includes('estar')).toBe(false)
        expect(k.includes('llamar') && k.includes('gritar')).toBe(false)
      }
    }
  })
  it('at most two hard words on a board', () => {
    const hard = Array.from({ length: 10 }, (_, i) => card(`hard${i}`, `трудное${i}`, { stage: 0, lapses: 9 }))
    const g = game([...hard, ...words], 'text', 5)
    expect(g.state.left.filter((p) => p && isHard(p.card)).length).toBeLessThanOrEqual(2)
  })
})

describe('pairs game', () => {
  it('matches are replaced two at a time, the board keeps its size', () => {
    const g = game(words, 'text', 7)
    expect(g.state.left.length).toBe(ROWS)
    expect(g.state.left.every((p) => p && !p.fresh)).toBe(true)
    expect(matchOne(g)).toBe('match')
    expect(g.state.left.filter((p) => !p).length).toBe(1)
    expect(g.state.right.filter((p) => !p).length).toBe(1)
    expect(matchOne(g)).toBe('match')
    const s = g.state
    expect(s.left.every(Boolean) && s.right.every(Boolean)).toBe(true)
    expect(s.left.filter((p) => p!.fresh).length).toBe(REFILL_AT)
    expect(new Set(s.left.map((p) => p!.id))).toEqual(new Set(s.right.map((p) => p!.id)))
  })
  it('the last word of a round comes in alone', () => {
    // 8 words: 5 on the board, 3 in the queue — two come in after the second match, the last one after the third.
    const g = game(words, 'text', 8)
    matchOne(g)
    matchOne(g)
    expect(matchOne(g)).toBe('match')
    expect(g.state.left.every(Boolean)).toBe(true)
  })
  it('a translation is never in its word\'s row on a fresh board', () => {
    for (let seed = 1; seed <= 30; seed++) {
      const s = game(words, 'text', seed).state
      s.left.forEach((p, i) => expect(s.right[i]?.id).not.toBe(p!.id))
    }
  })
  it('a miss costs time and counts for the first tap', () => {
    const g = game(words, 'text', 3)
    const s = g.state
    const item = s.left[0]!
    g.tap('es', 0)
    expect(g.tap('ru', s.right.findIndex((p) => p && p.id !== item.id))).toBe('miss')
    expect(g.state.mistakes).toBe(1)
    expect(g.state.remainingMs).toBe(s.roundMs - MISS_PENALTY_MS)
    expect([...g.missed.keys()]).toEqual([item.card.key])
  })
  it('same-side taps move the selection', () => {
    const g = game(words, 'text', 2)
    g.tap('es', 0)
    g.tap('es', 2)
    expect(g.state.selected?.index).toBe(2)
    g.tap('es', 2)
    expect(g.state.selected).toBeNull()
  })
  it('rounds, the break between them and the score', () => {
    const g = game(words, 'text', 4)
    for (let k = 0; k < ROUND_SIZES[0]; k++) matchOne(g)
    const s = g.state
    expect(s.phase).toBe('break')
    expect(s.points).toBe(ROUND_SIZES[0] * POINTS_PER_PAIR + s.roundBonus)
    g.tick(10_000)
    expect(g.state.remainingMs).toBe(s.remainingMs)
    expect(g.tap('es', 0)).toBe('none')
    g.nextRound()
    expect(g.state.round).toBe(1)
    expect(g.state.phase).toBe('playing')
    expect(g.state.roundSize).toBe(ROUND_SIZES[1])
    expect(g.state.remainingMs).toBe(MODES.text.roundSeconds[1] * 1000)
    for (let k = 0; k < ROUND_SIZES[1]; k++) matchOne(g)
    g.nextRound()
    for (let k = 0; k < ROUND_SIZES[2]; k++) matchOne(g)
    expect(g.state.phase).toBe('over')
    expect(g.state.won).toBe(true)
    expect(g.matchedKeys.size).toBe(total)
  })
  it('the board empties at the end of a round', () => {
    const g = game(words, 'text', 6)
    for (let k = 0; k < ROUND_SIZES[0] - 2; k++) matchOne(g)
    expect(g.state.left.filter(Boolean).length).toBe(2)
    expect(g.state.right.filter(Boolean).length).toBe(2)
  })
  it('streak bonus', () => {
    const g = game(words, 'text', 4)
    const start = g.state.remainingMs
    for (let k = 0; k < STREAK; k++) matchOne(g)
    expect(g.state.remainingMs).toBe(start + STREAK_BONUS_MS)
  })
  it('time runs out', () => {
    const g = game(words, 'audio')
    g.tick(MODES.audio.roundSeconds[0] * 1000 - 1)
    expect(g.state.phase).toBe('playing')
    g.tick(5)
    expect(g.state.phase).toBe('over')
    expect(g.state.won).toBe(false)
    expect(g.tap('es', 0)).toBe('none')
  })
  it('few words make fewer rounds', () => {
    const g = game(words.slice(0, 10))
    expect(g.state.rounds).toBe(2)
    expect(g.state.roundSize).toBe(8)
    expect(g.roundSize(1)).toBe(2)
  })
})
