import { describe, expect, it } from 'vitest'
import { questions, type ListenItem } from './listening'

// The same cases as ListeningTest.kt.
function seeded(seed: number) {
  return () => ((seed = (seed * 1103515245 + 12345) % 2 ** 31) / 2 ** 31)
}
const item = (es: string, ru: string, group = ''): ListenItem => ({ es, ru, clip: '', group })
const pool = [...Array.from({ length: 12 }, (_, i) => item(`Frase número ${i + 1}.`, `Фраза ${i + 1}`)), item('Frase número 1.', 'Фраза 1')]

describe('questions', () => {
  it('four distinct options with the right one', () => {
    const qs = questions(pool, 10, seeded(7))
    expect(qs.length).toBe(10)
    expect(new Set(qs.map((q) => q.item.es)).size).toBe(10)
    for (const q of qs) {
      expect(new Set(q.options).size).toBe(4)
      expect(q.options[q.answer]).toBe(q.item.ru)
    }
  })
  it('distractors come from the same situation first', () => {
    const cafe = Array.from({ length: 5 }, (_, i) => item(`Café ${i}.`, `Кафе ${i}`, 'cafe'))
    const bank = Array.from({ length: 5 }, (_, i) => item(`Banco ${i}.`, `Банк ${i}`, 'bank'))
    for (const q of questions([...cafe, ...bank], 10, seeded(3))) {
      const g = q.item.group === 'cafe' ? 'Кафе' : 'Банк'
      expect(q.options.every((o) => o.startsWith(g))).toBe(true)
    }
  })
  it('a small pool still works', () => {
    const qs = questions(pool.slice(0, 2), 10, seeded(1))
    expect(qs.length).toBe(2)
    for (const q of qs) expect(q.options[q.answer]).toBe(q.item.ru)
  })
})
