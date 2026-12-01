import { describe, expect, it } from 'vitest'
import {
  DECK_SIZE, GROW_EVERY, MISS_PENALTY_MS, MODES, PairsGame, STREAK, STREAK_BONUS_MS,
  conflict, eligible, isHard, pickDeck, shortRu,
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

const words = Array.from({ length: 20 }, (_, i) => card(`es${i}`, `ru${i}`))

describe('pairs deck', () => {
  it('takes words only', () => {
    const cards = [card('perro', 'собака'), card('¿Qué tal?', 'как дела?', { kind: 'phrase' }), card('gato', '')]
    expect(eligible(cards).map((c) => c.key)).toEqual(['perro'])
  })
  it('half the deck is the most fading words', () => {
    const weak = Array.from({ length: 40 }, (_, i) => card(`weak${i}`, `слабое${i}`, { stage: 0, lapses: 5 }))
    const strong = Array.from({ length: 100 }, (_, i) => card(`strong${i}`, `сильное${i}`, { stage: 6 }))
    const deck = pickDeck([...weak, ...strong], 0, seeded(1))
    expect(deck.length).toBe(DECK_SIZE)
    expect(deck.filter((c) => c.key.startsWith('weak')).length).toBeGreaterThanOrEqual(DECK_SIZE / 2)
  })
  it('short translation is the first meaning', () => {
    expect(shortRu('заканчиваться, кончаться')).toBe('заканчиваться')
    expect(shortRu('быть')).toBe('быть')
  })
  it('overlapping translations never share a board', () => {
    const ser = card('ser', 'быть')
    const estar = card('estar', 'быть, находиться')
    const llamar = card('llamar', 'звонить, звать')
    const gritar = card('gritar', 'кричать, звать')
    expect(conflict(ser, estar)).toBe(true)
    expect(conflict(llamar, gritar)).toBe(true)
    expect(conflict(ser, llamar)).toBe(false)
    for (let seed = 1; seed < 20; seed++) {
      const board = new PairsGame([ser, estar, llamar, gritar, ...words], 'text', 0, seeded(seed)).state.left.map((p) => p?.card.key)
      expect(board.includes('ser') && board.includes('estar')).toBe(false)
      expect(board.includes('llamar') && board.includes('gritar')).toBe(false)
    }
  })
  it('at most two hard words on a board', () => {
    const hard = Array.from({ length: 10 }, (_, i) => card(`hard${i}`, `трудное${i}`, { stage: 0, lapses: 9 }))
    const g = new PairsGame([...hard, ...words], 'text', 0, seeded(5))
    expect(g.state.left.filter((p) => p && isHard(p.card)).length).toBeLessThanOrEqual(2)
  })
})

describe('pairs game', () => {
  it('match, miss and refill', () => {
    const g = new PairsGame(words, 'text', 0, seeded(7))
    expect(g.state.left.length).toBe(5)
    const item = g.state.left[0]!
    const ruIndex = g.state.right.findIndex((p) => p?.id === item.id)
    const wrongIndex = g.state.right.findIndex((p) => p && p.id !== item.id)

    expect(g.tap('es', 0)).toBe('select')
    expect(g.tap('ru', wrongIndex)).toBe('miss')
    expect(g.state.mistakes).toBe(1)
    expect(g.state.remainingMs).toBe(MODES.text.seconds * 1000 - MISS_PENALTY_MS)
    expect([...g.missed.keys()]).toEqual([item.card.key])

    expect(g.tap('ru', ruIndex)).toBe('select')
    expect(g.tap('es', 0)).toBe('match')
    expect(g.state.matched).toBe(1)
    expect(g.state.last).toEqual(item)
    expect(g.state.left[0]).toBeNull() // one free row waits for a second one

    const next = g.state.left[1]!
    g.tap('es', 1)
    g.tap('ru', g.state.right.findIndex((p) => p?.id === next.id))
    expect(g.state.matched).toBe(2)
    expect(g.state.left.every(Boolean)).toBe(true)
    expect(new Set(g.state.left.map((p) => p!.id))).toEqual(new Set(g.state.right.map((p) => p!.id)))
  })
  it('a translation is never in its word\'s row on a fresh board', () => {
    for (let seed = 1; seed < 30; seed++) {
      const s = new PairsGame(words, 'text', 0, seeded(seed)).state
      s.left.forEach((p, i) => expect(s.right[i]?.id).not.toBe(p!.id))
    }
  })
  it('same-side taps move the selection', () => {
    const g = new PairsGame(words, 'text', 0, seeded(2))
    g.tap('es', 0)
    g.tap('es', 2)
    expect(g.state.selected?.index).toBe(2)
    g.tap('es', 2)
    expect(g.state.selected).toBeNull()
  })
  it('streak bonus and a growing board', () => {
    const g = new PairsGame(words, 'text', 0, seeded(4))
    for (let k = 0; k < GROW_EVERY; k++) {
      const s = g.state
      const i = s.left.findIndex(Boolean)
      const id = s.left[i]!.id
      g.tap('es', i)
      g.tap('ru', s.right.findIndex((p) => p?.id === id))
    }
    expect(g.state.remainingMs).toBe(MODES.text.seconds * 1000 + STREAK_BONUS_MS * (GROW_EVERY / STREAK))
    expect(g.state.left.length).toBe(MODES.text.startRows + 1)
  })
  it('time runs out', () => {
    const g = new PairsGame(words, 'audio', 0, seeded(1))
    expect(g.state.left.length).toBe(4)
    g.tick(MODES.audio.seconds * 1000 - 1)
    expect(g.state.over).toBe(false)
    g.tick(5)
    expect(g.state.over).toBe(true)
    expect(g.tap('es', 0)).toBe('none')
  })
})
