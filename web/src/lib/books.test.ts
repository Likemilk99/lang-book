import { describe, expect, it } from 'vitest'
import { computeSpaces, sentenceText, type Token } from './books'

const tk = (...t: string[]): Token[] => t.map((x) => ({ t: x }))

// The same rules as computeSpaces in model/Book.kt.
describe('sentenceText', () => {
  it('joins punctuation', () => {
    expect(sentenceText({ tokens: tk('¡', 'Hola', ',', 'Ana', '!') })).toBe('¡Hola, Ana!')
    expect(sentenceText({ tokens: tk('¿', 'Qué', 'tal', '?') })).toBe('¿Qué tal?')
  })
  it('handles dialogue dashes', () => {
    expect(sentenceText({ tokens: tk('—', 'Hola', '—', 'dijo', 'él', '—', '.', 'Ven') })).toBe('—Hola —dijo él—. Ven')
  })
  it('handles straight quotes', () => {
    expect(sentenceText({ tokens: tk('Dice', '"', 'sí', '"', '.') })).toBe('Dice "sí".')
  })
  it('no space before the first token', () => {
    expect(computeSpaces(tk('Hola', 'Ana'))).toEqual([false, true])
  })
})
