import { describe, expect, it } from 'vitest'
import { AGAIN, EASY, GOOD, HARD, isNew, isPhrase, label, pickBatch, recall, schedule, type Card } from './srs'

// The same cases as SessionBatchTest.kt and MemoryTest.kt; schedule = Srs.kt.
const DAY = 86_400_000
function card(id: number, o: Partial<Card> = {}): Card {
  return {
    key: `w${id}`, word: `w${id}`, lemma: `w${id}`, ru: '', grammar: '', sentence: '', sentenceRu: '', bookId: '',
    createdAt: id, due: id, intervalDays: 0, ease: 2.5, reps: 0, lapses: 0, kind: 'word', stage: 0, lastReviewed: 0,
    practiceCount: 0, ref: '', examples: [], ...o,
  }
}
const w = (id: number, reviewed: boolean, due = id, phrase = false) =>
  card(id, { due, reps: reviewed ? 1 : 0, stage: reviewed ? 1 : 0, kind: phrase ? 'phrase' : 'word' })
const range = (a: number, b: number) => Array.from({ length: b - a + 1 }, (_, i) => a + i)

describe('schedule (SM-2)', () => {
  it('follows Srs.kt', () => {
    const now = 1_000 * DAY
    const a = schedule(card(1), GOOD, now)
    expect([a.intervalDays, a.reps, a.due]).toEqual([1, 1, now + DAY])
    const b = schedule(a, GOOD, now)
    expect(b.intervalDays).toBe(3)
    const c = schedule({ ...b, intervalDays: 3, reps: 2 }, GOOD, now)
    expect(c.intervalDays).toBe(8) // max(4, round(3 × 2.5))
    const d = schedule(c, AGAIN, now)
    expect([d.intervalDays, d.reps, d.lapses, d.due]).toEqual([0, 0, 1, now + 60_000])
    expect(d.ease).toBeCloseTo(2.3)
    expect(schedule(card(1), EASY, now).intervalDays).toBe(4)
    expect(schedule(card(1), HARD, now).ease).toBeCloseTo(2.35)
    expect(label(card(1), AGAIN)).toBe('<1 мин')
    expect(label({ ...card(1), reps: 3, intervalDays: 40 }, GOOD)).toBe('3 мес')
  })
})

describe('pickBatch', () => {
  it('phrases do not crowd out words', () => {
    const b = pickBatch([...range(1, 30).map((i) => w(i, i <= 20)), ...range(101, 160).map((i) => w(i, i <= 130, i, true))])
    expect(b.length).toBe(20)
    expect(b.filter(isPhrase).length).toBe(8)
    expect(b.filter(isNew).length).toBe(5)
  })
  it('phrases fill the batch when few words', () => {
    const b = pickBatch([...range(1, 3).map((i) => w(i, true)), ...range(101, 150).map((i) => w(i, true, i, true))])
    expect(b.length).toBe(20)
    expect(b.filter((x) => !isPhrase(x)).length).toBe(3)
    expect(pickBatch(range(101, 150).map((i) => w(i, true, i, true))).length).toBe(20)
  })
  it('at most twenty, oldest new first', () => {
    const b = pickBatch(range(1, 130).map((i) => w(i, false)))
    expect(new Set(b.map((x) => x.createdAt))).toEqual(new Set(range(1, 20)))
  })
  it('reviewed first but some new', () => {
    const b = pickBatch([...range(1, 30).map((i) => w(i, true, 100 - i)), ...range(31, 60).map((i) => w(i, false))])
    expect(b.length).toBe(20)
    expect(b.filter(isNew).length).toBe(5)
    expect(b.filter((x) => !isNew(x)).every((x) => x.createdAt > 15)).toBe(true)
  })
  it('small lists are taken whole', () => {
    expect(pickBatch([w(1, true), w(2, false), w(3, false)]).length).toBe(3)
    expect(pickBatch([w(1, false)]).length).toBe(1)
  })
})

describe('recall', () => {
  it('is 90 % after stability days', () => {
    const now = 1_800_000_000_000
    expect(recall(card(1, { intervalDays: 10, reps: 3, lastReviewed: now - 10 * DAY }), now)).toBeCloseTo(0.9, 3)
    expect(recall(card(2, { intervalDays: 10, reps: 3, lastReviewed: now }), now)).toBeCloseTo(1, 3)
  })
})
