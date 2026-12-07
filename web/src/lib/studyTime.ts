// «Время занятий» in the web version: the same rules as the phone's StudyTimer (data/StudyTimer.kt,
// docs/home-and-progress.md). The pure part — screen kinds, the idle cut-off, the time waiting to be sent — lives here;
// the timer itself is studyTimer.svelte.ts.
import { dayOf } from './srs'

/** = StudyKind keys in data/StudyTimer.kt and STUDY_KINDS in pipeline/userstate.py. */
export type StudyKind = 'review' | 'pairs' | 'grammar' | 'reading' | 'listening' | 'speaking' | 'chat'

export const TICK_MS = 5_000
/** No input for this long and nothing playing: the learner stepped away, the time stops. */
export const IDLE_MS = 2 * 60_000
/** = MAX_TIME_OP_MS in pipeline/userstate.py: a longer stretch goes as several ops. */
export const MAX_OP_MS = 6 * 3_600_000
/** The server refuses ops older than a year; time older than this is dropped instead of blocking the outbox. */
export const KEEP_DAYS = 300

/** The study kind of a hash route (App.svelte), null — not a study screen (home, the library). */
export function kindOfRoute(route: string): StudyKind | null {
  if (route === 'review') return 'review'
  if (route === 'pairs') return 'pairs'
  if (route === 'grammar' || route.startsWith('grammar/')) return 'grammar'
  if (route.startsWith('book/')) return 'reading'
  if (route === 'listen') return 'listening'
  if (route === 'chat') return 'chat'
  return null
}

/**
 * How much of the last [elapsed] ms counts (= StudyTimer.credit): all of it while something plays; otherwise the part
 * within IDLE_MS after the last input ([sinceInput] ago). A long gap (a sleeping computer) counts at most two ticks.
 */
export function credit(elapsed: number, sinceInput: number, mediaActive: boolean): number {
  if (elapsed <= 0) return 0
  const busy = mediaActive ? elapsed : Math.min(elapsed, Math.max(0, elapsed - sinceInput + IDLE_MS))
  return Math.min(busy, 2 * TICK_MS)
}

/** Counted time not sent yet: by "day|kind", with the moment it was last added (the op's time, so its day). */
export type PendingTime = Record<string, { ms: number; at: number }>

export function addTime(p: PendingTime, kind: StudyKind, ms: number, at: number): PendingTime {
  if (ms <= 0) return p
  const key = `${dayOf(at)}|${kind}`
  return { ...p, [key]: { ms: (p[key]?.ms ?? 0) + ms, at } }
}

/** The ops for the counted time (one per day and kind, split above MAX_OP_MS); stale days are dropped. */
export function timeOps(p: PendingTime, now: number): { study: StudyKind; ms: number; at: number }[] {
  const out: { study: StudyKind; ms: number; at: number }[] = []
  for (const [key, v] of Object.entries(p)) {
    const study = key.split('|')[1] as StudyKind
    if (now - v.at > KEEP_DAYS * 86_400_000 || v.at > now + 86_400_000) continue
    let ms = Math.round(v.ms)
    while (ms > 0) {
      const part = Math.min(ms, MAX_OP_MS)
      out.push({ study, ms: part, at: v.at })
      ms -= part
    }
  }
  return out
}
