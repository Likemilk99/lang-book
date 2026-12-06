import { describe, expect, it } from 'vitest'
import {
  check, checkOrder, choiceOptions, filled, fullSentence, gapFills, inputAccepted, isCorrectOption, isUsable, nextTopic,
  normProgress, orderTiles, paragraphs, pick, plural, promptSpeech, recentSet, richHtml, sessionResult, shuffledTiles,
  topicStatus, vocabIndex, wordDiff, type GrammarExercise, type LevelIndex,
} from './grammar'
import type { Card } from './srs'

const DAY = 86_400_000
const ex = (e: Partial<GrammarExercise> & { type: string }): GrammarExercise => ({ sentence: '', answer: '', ...e })

/** A seeded random, so picks are repeatable. */
function seeded(seed = 1): () => number {
  let s = seed
  return () => ((s = (s * 16807) % 2147483647) - 1) / 2147483646
}

describe('sessionResult (= UserData grammarSessionResult, the same cases as ProgressSyncTest)', () => {
  it('schedules from the session time and moves the stage by the result', () => {
    const at = 1_795_900_000_000
    const first = sessionResult(undefined, 't', 'A1', 8, 10, ['t#1', 't#2'], at)
    expect([first.stage, first.intervalDays, first.due, first.lastPracticed, first.lastPct]).toEqual([1, 1, at + DAY, at, 80])
    expect(first.recentIds).toBe('t#1,t#2')
    const second = sessionResult(first, 't', 'A1', 10, 10, ['t#3', 't#1'], at + DAY)
    expect([second.stage, second.intervalDays, second.due]).toEqual([2, 3, at + 4 * DAY])
    expect([second.recentIds, second.sessions, second.correct]).toEqual(['t#3,t#1,t#2', 2, 18])
    const middle = sessionResult(second, 't', 'A1', 6, 10, [], at + 4 * DAY)
    expect([middle.stage, middle.intervalDays, middle.bestPct]).toEqual([2, 3, 100])
    const bad = sessionResult(middle, 't', 'A1', 5, 10, [], at + 5 * DAY)
    expect([bad.stage, bad.intervalDays, bad.due]).toEqual([1, 0, at + 5 * DAY])
    const fromZero = sessionResult(undefined, 't', 'A2', 1, 10, [], at)
    expect([fromZero.stage, fromZero.intervalDays]).toEqual([0, 0])
  })

  it('caps the stage, the interval and the recent list', () => {
    let p = normProgress({ topicId: 't', stage: 6, intervalDays: 100, recentIds: Array.from({ length: 70 }, (_, i) => `t#${i}`).join(',') })
    p = sessionResult(p, 't', 'B1', 10, 10, ['t#99'], 0)
    expect([p.stage, p.intervalDays]).toEqual([6, 120])
    expect(p.recentIds.split(',')).toHaveLength(60)
    expect(p.recentIds.startsWith('t#99,t#0')).toBe(true)
  })
})

describe('status and the next topic', () => {
  const levels: LevelIndex[] = [
    { level: 'A2', topics: [{ id: 'a2-x', title: 'X', titleEs: '', summary: '', exercises: 1, related: [] }] },
    { level: 'A1', topics: [
      { id: 'a1-a', title: 'A', titleEs: '', summary: '', exercises: 1, related: [] },
      { id: 'a1-b', title: 'B', titleEs: '', summary: '', exercises: 1, related: [] },
    ] },
  ]

  it('tells new, due, learning and mastered apart', () => {
    expect(topicStatus(undefined, 10)).toBe('new')
    expect(topicStatus(normProgress({ topicId: 't', sessions: 1, due: 5 }), 10)).toBe('due')
    expect(topicStatus(normProgress({ topicId: 't', sessions: 1, due: 50, stage: 3 }), 10)).toBe('mastered')
    expect(topicStatus(normProgress({ topicId: 't', sessions: 1, due: 50, stage: 2 }), 10)).toBe('learning')
  })

  it('takes the most overdue topic first, then the first one not started in level order', () => {
    const none = new Map()
    expect(nextTopic(levels, none, 10)).toMatchObject({ topic: { id: 'a1-a' }, level: 'A1', review: false })
    const started = new Map([['a1-a', normProgress({ topicId: 'a1-a', sessions: 1, due: 50 })]])
    expect(nextTopic(levels, started, 10)).toMatchObject({ topic: { id: 'a1-b' }, review: false })
    const due = new Map([
      ['a1-a', normProgress({ topicId: 'a1-a', sessions: 1, due: 8 })],
      ['a2-x', normProgress({ topicId: 'a2-x', sessions: 1, due: 3 })],
    ])
    expect(nextTopic(levels, due, 10)).toMatchObject({ topic: { id: 'a2-x' }, level: 'A2', review: true })
  })
})

describe('picking exercises (= GrammarLogic.pick)', () => {
  const card = (key: string, stage = 0): Card => ({
    key, word: key, lemma: key, ru: '', grammar: '', sentence: '', sentenceRu: '', bookId: '', createdAt: 0, due: 0,
    intervalDays: 0, ease: 2.5, reps: 0, lapses: 0, kind: 'word', stage, lastReviewed: 0, practiceCount: 0, ref: '', examples: [],
  })

  it('indexes the learner words by key and dictionary form, known wins, phrases skipped', () => {
    const v = vocabIndex([card('casa', 4), { ...card('vivo'), lemma: 'Vivir' }, { ...card('hola qué tal'), kind: 'phrase' }])
    expect(v.get('casa')).toBe(true)
    expect(v.get('vivir')).toBe(false)
    expect(v.has('hola qué tal')).toBe(false)
  })

  it('skips unusable ones, never puts one type three times in a row when it can, and avoids recent ones', () => {
    const bank = [
      ...Array.from({ length: 8 }, (_, i) => ex({ type: 'choice', sentence: `S${i} ___`, answer: 'es', lemmas: ['casa'] })),
      ex({ type: 'input', sentence: 'I ___', answer: 'soy' }),
      ex({ type: 'input', sentence: 'J ___', answer: 'eres' }),
      ex({ type: 'order', answer: 'Hola' }), // one tile: unusable
      ex({ type: 'weird', sentence: 'x', answer: 'y' }),
    ]
    const items = pick('t', bank, new Map([['casa', false]]), new Set(), 10, seeded(3))
    expect(items).toHaveLength(10)
    expect(items.some((it) => it.index >= 10)).toBe(false)
    expect(items[0].id).toMatch(/^t#\d+$/)
    for (let i = 2; i < 5; i++) {
      // while inputs remain, no three choices in a row
      const run = items.slice(i - 2, i + 1).map((it) => it.ex.type)
      if (items.slice(i + 1).some((it) => it.ex.type === 'input')) expect(run.every((t) => t === 'choice')).toBe(false)
    }
    const recent = recentSet(normProgress({ topicId: 't', recentIds: 't#0, t#1,t#2' }))
    expect([...recent]).toEqual(['t#0', 't#1', 't#2'])
    const fresh = pick('t', bank.slice(0, 8), new Map(), recent, 5, seeded(5))
    expect(fresh.map((it) => it.id).some((id) => recent.has(id))).toBe(false)
  })

  it('knows usable exercises', () => {
    expect(isUsable(ex({ type: 'choice', sentence: 'Yo ___', answer: 'soy' }))).toBe(true)
    expect(isUsable(ex({ type: 'input', sentence: '', answer: 'soy' }))).toBe(false)
    expect(isUsable(ex({ type: 'order', answer: 'Yo soy Ana.' }))).toBe(true)
    expect(isUsable(ex({ type: 'transform', answer: 'Fui.' }))).toBe(true)
  })
})

describe('gaps, speech and checking (= GrammarLogic)', () => {
  it('fills one or several gaps', () => {
    expect(filled('Yo ___ de Madrid.', 'soy')).toBe('Yo soy de Madrid.')
    expect(gapFills('___ casa y ___ coche', 'la / el')).toEqual(['la', 'el'])
    expect(filled('___ casa y ___ coche', 'la … el')).toBe('la casa y el coche')
    expect(gapFills('___ y ___', 'una')).toEqual(['una', 'una'])
    expect(fullSentence(ex({ type: 'order', answer: 'Hola, ¿qué tal?' }))).toBe('Hola, ¿qué tal?')
  })

  it('reads the parts around the gap without hints in parentheses', () => {
    expect(promptSpeech(ex({ type: 'input', sentence: 'Yo ___ (ser) de Madrid.', answer: 'soy' }))).toEqual(['Yo ', ' de Madrid.'])
    expect(promptSpeech(ex({ type: 'order', answer: 'Yo soy Ana' }))).toEqual([])
  })

  it('checks typed answers: case, punctuation, digits, accents', () => {
    const e = ex({ type: 'input', sentence: 'Tengo ___ años.', answer: 'tres', accept: ['3'] })
    expect(check('Tres', inputAccepted(e))).toBe('right')
    expect(check('Tengo 3 años', inputAccepted(e))).toBe('right')
    expect(check('tengo tres anos', inputAccepted(e))).toBe('accent')
    expect(check('cuatro', inputAccepted(e))).toBe('wrong')
    expect(check('  ', inputAccepted(e))).toBe('wrong')
  })

  it('offers the options once each with the right one among them', () => {
    const e = ex({ type: 'choice', sentence: 'Yo ___ Ana.', answer: 'soy', options: ['estoy', 'Estoy', 'eres'] })
    const opts = choiceOptions(e, seeded(2))
    expect(opts.sort()).toEqual(['eres', 'estoy', 'soy'])
    expect(isCorrectOption(e, 'Soy')).toBe(true)
    expect(isCorrectOption(e, 'eres')).toBe(false)
  })

  it('makes tiles without edge punctuation, shuffles them away from the answer and checks the order', () => {
    const e = ex({ type: 'order', answer: '¿Dónde está el baño?' })
    const t = orderTiles(e.answer)
    expect(t).toEqual(['Dónde', 'está', 'el', 'baño'])
    for (let s = 1; s < 20; s++) expect(shuffledTiles(t, seeded(s)).join(' ')).not.toBe(t.join(' '))
    expect(shuffledTiles(['sí', 'Sí'])).toEqual(['sí', 'Sí'])
    expect(checkOrder(t, e)).toBe('right')
    expect(checkOrder(['el', 'baño', 'Dónde', 'está'], e)).toBe('wrong')
  })

  it('marks the typed words missing from the closest answer', () => {
    expect(wordDiff('yo es de Madrid', ['Yo soy de Madrid.'])).toEqual([['yo', true], ['es', false], ['de', true], ['Madrid', true]])
    expect(wordDiff('tengo un perro', ['Tengo una perra', 'tengo uno perro'])).toEqual([['tengo', true], ['un', true], ['perro', true]])
  })
})

describe('text', () => {
  it('escapes HTML and makes **bold**', () => {
    expect(richHtml('a **b** <i>')).toBe('a <strong>b</strong> &lt;i&gt;')
  })
  it('splits paragraphs and turns «- » lines into bullets', () => {
    expect(paragraphs('Uno.\n\n- dos\n- tres\n\n\n')).toEqual(['Uno.', '•  dos\n•  tres'])
  })
  it('chooses the Russian plural', () => {
    expect([1, 2, 5, 11, 21, 22, 25].map((n) => plural(n, 'день', 'дня', 'дней'))).toEqual(['день', 'дня', 'дней', 'дней', 'день', 'дня', 'дней'])
  })
})
