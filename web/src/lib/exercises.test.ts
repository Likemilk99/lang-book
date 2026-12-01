import { describe, expect, it } from 'vitest'
import { ExerciseBuilder, phraseClip, type Pool } from './exercises'
import { cloze, tiles } from './match'
import type { Card } from './srs'

function card(key: string, o: Partial<Card> = {}): Card {
  return {
    key, word: key, lemma: key, ru: `ru-${key}`, grammar: 'сущ., м. р.', sentence: '', sentenceRu: '', bookId: '', createdAt: 0,
    due: 0, intervalDays: 0, ease: 2.5, reps: 0, lapses: 0, kind: 'word', stage: 0, lastReviewed: 0, practiceCount: 0, ref: '',
    examples: [], ...o,
  }
}
const pool = (items: Card[]): Pool => ({ items, tokens: [], replies: [], phrases: {} })

describe('TextMatch helpers', () => {
  it('cloze finds the form at word boundaries', () => {
    expect(cloze('Hablamos mucho, ¿verdad?', 'hablamos')).toEqual({ before: '', answer: 'Hablamos', after: ' mucho, ¿verdad?' })
    expect(cloze('No hablo nada.', 'habla')).toBeNull()
  })
  it('tiles drop lone punctuation', () => {
    expect(tiles('—Hola, ¿qué tal?')).toEqual(['—Hola,', '¿qué', 'tal?'])
  })
})

describe('ExerciseBuilder', () => {
  const b = new ExerciseBuilder(pool([]), true, 'es_ru')
  it('ladder by stage, phrases speak twice as often', () => {
    expect(b.ladder(0, false)).toEqual(['listenRepeat', 'listenChoice', 'flash', 'clozeChoice'])
    expect(b.ladder(3, true).filter((t) => t === 'say').length).toBe(2)
    expect(b.ladder(6, false)).not.toContain('flash')
  })
  it('never repeats the last type and avoids the failed one', () => {
    const items = ['perro', 'gato', 'casa', 'mesa', 'silla'].map((k) => card(k, { sentence: `El ${k} es grande.`, sentenceRu: 'Он большой.' }))
    const builder = new ExerciseBuilder(pool(items), true, 'es_ru')
    for (let i = 0; i < 50; i++) {
      const ex = builder.forCard({ ...items[0], stage: 3 }, 'say', 'clozeInput', false)
      expect(ex.type).not.toBe('say')
      expect(ex.type).not.toBe('clozeInput')
    }
  })
  it('a failed card comes back on the side it was failed on', () => {
    const builder = new ExerciseBuilder(pool([]), false, 'es_ru')
    const c = { ...card('perro'), stage: 2 } // es_ru would show it Spanish side first
    for (let i = 0; i < 20; i++) {
      const ex = builder.forCard(c, null, null, true, false)
      expect(ex.type === 'flash' && ex.spanishFront).toBe(false)
    }
    const ex = builder.forCard(c, null, null, true)
    expect(ex.type === 'flash' && ex.spanishFront).toBe(true)
  })
  it('without speech nothing asks to speak', () => {
    const builder = new ExerciseBuilder(pool([card('a'), card('b'), card('c')]), false, 'es_ru')
    for (let i = 0; i < 30; i++) expect(['say', 'listenRepeat', 'pattern']).not.toContain(builder.forCard(card('a'), null, null, false).type)
  })
  it('a cloze choice has the answer and distinct options', () => {
    const items = ['perro', 'gato', 'casa', 'mesa'].map((k) => card(k, { sentence: `Veo el ${k} aquí.`, sentenceRu: 'Вижу.' }))
    const builder = new ExerciseBuilder(pool(items), false, 'es_ru')
    for (let i = 0; i < 30; i++) {
      const ex = builder.forCard(items[0], null, null, false)
      if (ex.type === 'clozeChoice') {
        expect(ex.options).toContain('perro')
        expect(new Set(ex.options).size).toBe(ex.options.length)
      }
    }
  })
  it('phrase clips by text', () => {
    const p: Pool = { ...pool([]), phrases: { x: { id: 'x', es: 'Hola, buenos días.', ru: '', pattern: 'Hola, ___.', slots: [{ es: 'Hola, buenos días.', ru: '' }, { es: 'Hola, buenas tardes.', ru: '' }], clips: [true, true] } } }
    expect(phraseClip(p, 'x', 'hola, buenos días.')).toBe('phrasebook/x')
    expect(phraseClip(p, 'x', 'Hola, buenas tardes.')).toBe('phrasebook/x_1')
    expect(phraseClip(p, 'x', 'Otra cosa')).toBeNull()
  })
})
