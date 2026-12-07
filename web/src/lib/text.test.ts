import { describe, expect, it } from 'vitest'
import { dropNumberGloss, newId, nextHintLevel, spliceDictation, tokens, topicStatText } from './text'
import type { ChatTopic } from './types'
import topics from './topics.json'

// The same cases as LiveChatTest.kt: the web version must behave like the phone.

describe('dropNumberGloss', () => {
  it('drops digits in brackets, keeps other brackets', () => {
    expect(dropNumberGloss('Son veinticinco (25) euros')).toBe('Son veinticinco euros')
    expect(dropNumberGloss('a las cinco y media (5:30)')).toBe('a las cinco y media')
    expect(dropNumberGloss('un euro con ochenta (1,80 €)')).toBe('un euro con ochenta')
    expect(dropNumberGloss('tomar (medicina)')).toBe('tomar (medicina)')
  })
})

describe('topicStatText', () => {
  const day = 86_400_000
  const now = 100 * day
  it('matches the phone', () => {
    expect(topicStatText({ count: 3, last: now - day - 1000, best: 2, goals: 3 }, now)).toBe('✓ 3 раза · вчера · цели 2/3')
    expect(topicStatText({ count: 1, last: now - 1000, best: 0, goals: 0 }, now)).toBe('✓ 1 раз · сегодня')
    expect(topicStatText({ count: 11, last: now - 5 * day, best: 0, goals: 0 }, now)).toBe('✓ 11 раз · 5 дн. назад')
  })
})

describe('nextHintLevel', () => {
  const topic = (topics as ChatTopic[]).find((t) => t.id === 'pharmacy')!
  const p = { es: 'fiebre', ru: 'температура' }
  it('walks the steps and skips empty ones', () => {
    const full = { chunks: [p], sample: p, topic }
    const seq: number[] = []
    let l = 0
    for (let i = 0; i < 5; i++) seq.push((l = nextHintLevel(full, l)))
    expect(seq).toEqual([1, 2, 3, 4, 0])
    const old = { ...full, chunks: [] }
    expect(nextHintLevel(old, 1)).toBe(3)
    expect(nextHintLevel({ ...old, sample: null, topic: { ...topic, vocab: [] } }, 1)).toBe(0)
  })
})

describe('helpers', () => {
  it('tokens trim punctuation and repeat words once', () => {
    expect(tokens('¡Hola! ¿Qué tal? Hola, Ana.')).toEqual(['Hola', 'Qué', 'tal', 'Ana'])
  })
  it('chat ids pass the server check', () => {
    for (let i = 0; i < 20; i++) expect(newId()).toMatch(/^[a-f0-9]{8,32}$/)
  })
  it('topics have the fields the server needs', () => {
    for (const t of topics as ChatTopic[]) {
      expect(t.id && t.title && t.scene && t.role).toBeTruthy()
      expect(t.goals?.length).toBeGreaterThan(0)
    }
  })
})

describe('spliceDictation', () => {
  it('puts the dictated piece at the cursor with spaces at the seams', () => {
    expect(spliceDictation('', '', ' Quiero un café ')).toEqual({ text: 'Quiero un café', caret: 14 })
    expect(spliceDictation('Quiero un café', '', 'con leche').text).toBe('Quiero un café con leche')
    expect(spliceDictation('Quiero un café', ', por favor', 'con leche').text).toBe('Quiero un café con leche, por favor')
    expect(spliceDictation('Quiero ', 'café', 'un')).toEqual({ text: 'Quiero un café', caret: 9 })
    expect(spliceDictation('¿', '?', 'Dónde está').text).toBe('¿Dónde está?')
    expect(spliceDictation('Hola', '', '  ')).toEqual({ text: 'Hola', caret: 4 })
  })
})
