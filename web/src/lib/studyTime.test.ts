import { describe, expect, it } from 'vitest'
import { IDLE_MS, KEEP_DAYS, MAX_OP_MS, TICK_MS, addTime, credit, kindOfRoute, timeOps } from './studyTime'

describe('study time (= StudyTimerTest)', () => {
  it('routes → kinds', () => {
    expect(kindOfRoute('review')).toBe('review')
    expect(kindOfRoute('pairs')).toBe('pairs')
    expect(kindOfRoute('grammar')).toBe('grammar')
    expect(kindOfRoute('grammar/a1-ser-estar/practice')).toBe('grammar')
    expect(kindOfRoute('book/a1-13-el-bar-de-manolo')).toBe('reading')
    expect(kindOfRoute('listen')).toBe('listening')
    expect(kindOfRoute('chat')).toBe('chat')
    for (const r of ['', 'library', 'nothing']) expect(kindOfRoute(r)).toBeNull()
  })

  it('credit stops after idle', () => {
    expect(credit(5_000, 1_000, false)).toBe(5_000)
    expect(credit(5_000, IDLE_MS + 3_000, false)).toBe(2_000)
    expect(credit(5_000, IDLE_MS + 10_000, false)).toBe(0)
    expect(credit(5_000, IDLE_MS * 10, true)).toBe(5_000)
    expect(credit(60_000, 0, true)).toBe(2 * TICK_MS)
    expect(credit(-5, 0, true)).toBe(0)
  })

  it('pending time adds up by day and kind and becomes ops', () => {
    const day1 = new Date(2026, 11, 7, 10, 0).getTime()
    const day2 = new Date(2026, 11, 8, 9, 0).getTime()
    let p = addTime({}, 'reading', 5_000, day1)
    p = addTime(p, 'reading', 4_000, day1 + 5_000)
    p = addTime(p, 'chat', 0, day1)
    p = addTime(p, 'reading', 3_000, day2)
    expect(Object.keys(p).sort()).toEqual(['2026-12-07|reading', '2026-12-08|reading'])
    expect(timeOps(p, day2)).toEqual([
      { study: 'reading', ms: 9_000, at: day1 + 5_000 },
      { study: 'reading', ms: 3_000, at: day2 },
    ])
  })

  it('splits a long stretch and drops stale days', () => {
    const now = new Date(2026, 11, 7, 10, 0).getTime()
    const long = addTime({}, 'listening', MAX_OP_MS + 1_000, now)
    expect(timeOps(long, now).map((o) => o.ms)).toEqual([MAX_OP_MS, 1_000])
    const stale = addTime({}, 'review', 5_000, now - (KEEP_DAYS + 1) * 86_400_000)
    expect(timeOps(stale, now)).toEqual([])
  })
})
