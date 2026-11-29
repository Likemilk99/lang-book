import { describe, expect, it } from 'vitest'
import { compare, numberForms, numberWords, same, sameLoose, sound } from './match'

// The same cases as SpeechMatchTest.kt, TextMatchTest.kt and ListeningTest.kt.

describe('numbers', () => {
  it('in words', () => {
    expect(numberWords(16)).toBe('dieciséis')
    expect(numberWords(35)).toBe('treinta y cinco')
    expect(numberWords(122)).toBe('ciento veintidós')
    expect(numberWords(2024)).toBe('dos mil veinticuatro')
    expect(numberForms('1')).toEqual(['uno', 'un', 'una'])
    expect(numberForms('21')).toEqual(['veintiuno', 'veintiún', 'veintiuna'])
    expect(numberForms('11')).toEqual(['once'])
  })
  it('typed digits match words', () => {
    expect(same('tengo 3 hermanos', 'Tengo tres hermanos.')).toBe(true)
    expect(same('Tengo una hermana', 'tengo 1 hermana')).toBe(true)
    expect(same('tengo 1 hermana', 'Tengo una hermana.')).toBe(true)
    expect(same('Son las 2', 'son las dos')).toBe(true)
    expect(same('cuesta 1.000 euros', 'Cuesta mil euros.')).toBe(true)
    expect(same('tengo veintidos años', 'Tengo 22 años')).toBe(false)
    expect(sameLoose('tengo veintidos años', 'Tengo 22 años')).toBe(true)
    expect(same('tengo 4 hermanos', 'Tengo tres hermanos.')).toBe(false)
  })
  it('case never matters', () => {
    expect(same('me llamo ana', 'Me llamo Ana.')).toBe(true)
    expect(same('ÉL ES RUSO', 'Él es ruso.')).toBe(true)
  })
})

describe('compare', () => {
  it('ignores case, accents, punctuation', () => {
    expect(compare('¿Qué tal?', ['que tal']).score).toBe(1)
    expect(compare('Quería un café, por favor.', ['queria un cafe por favor']).passed).toBe(true)
    expect(compare('Tengo dieciséis años.', ['tengo 16 años']).score).toBe(1)
  })
  it('homophones count as correct', () => {
    expect(compare('Hola', ['ola']).passed).toBe(true)
    expect(compare('Un vaso de agua', ['un baso de agua']).passed).toBe(true)
    expect(compare('Me llamo Iván', ['me yamo Iván']).passed).toBe(true)
    expect(sound('chico')).toBe('chico')
  })
  it('different words still fail', () => {
    expect(compare('Quiero un café', ['quiero un té']).passed).toBe(false)
    expect(compare('pero', ['perro']).passed).toBe(false)
  })
  it('takes the best alternative', () => {
    const r = compare('Tengo frío', ['tengo río', 'tengo frío'])
    expect(r.passed).toBe(true)
    expect(r.heard).toBe('tengo frío')
  })
  it('dictation shows missed words', () => {
    const r = compare('¿Me pone un café con leche?', ['me pone cafe con leche'])
    expect(r.words.find((w) => w.word.includes('un'))?.matched).toBe(false)
    expect(r.words.find((w) => w.word.includes('café'))?.matched).toBe(true)
    expect(r.passed).toBe(true)
    expect(compare('¿Me pone un café con leche?', ['me pone']).passed).toBe(false)
  })
})
