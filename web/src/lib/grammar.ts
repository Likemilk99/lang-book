// Grammar topics and their practice — the same as the app: model/Curriculum.kt (the format),
// ui/grammar/GrammarLogic.kt (picking and checking exercises), ui/grammar/GrammarCommon.kt (topic status) and
// data/UserData.kt grammarSessionResult (a topic's progress after a session). The phone applies a web session with its
// own Kotlin code; the copy here only shows the result at once. Change both together.
import { loose, norm, same, sameLoose, tiles } from './match'
import { KNOWN_INTERVAL_DAYS, KNOWN_STAGE, isPhrase, shuffled, type Card } from './srs'

// ---------------------------------------------------------------- format (= model/Curriculum.kt)

export interface GrammarSection { title: string; text: string; table?: string[][] }
export interface GrammarExample { es: string; ru: string; note?: string }
export interface GrammarMistake { wrong: string; right: string; why: string }

export interface GrammarExercise {
  /** choice | input | order | transform */
  type: string
  sentence: string
  answer: string
  options?: string[]
  accept?: string[]
  prompt?: string
  ru?: string
  explain?: string
  lemmas?: string[]
}

export interface GrammarTopic {
  id: string
  level: string
  title: string
  titleEs?: string
  summary: string
  sections: GrammarSection[]
  examples?: GrammarExample[]
  mistakes?: GrammarMistake[]
  exercises?: GrammarExercise[]
  related?: string[]
}

/** A topic in the list (GET /web/grammar): without the theory and the exercise bank. */
export interface TopicCard { id: string; title: string; titleEs: string; summary: string; exercises: number; related: string[] }
export interface LevelIndex { level: string; topics: TopicCard[] }

export const GRAMMAR_LEVELS = ['A1', 'A2', 'B1', 'B2']

// ---------------------------------------------------------------- progress (= GrammarDto / GrammarProgress)

export interface GrammarProgress {
  topicId: string
  level: string
  sessions: number
  attempts: number
  correct: number
  lastPct: number
  bestPct: number
  stage: number
  due: number
  intervalDays: number
  lastPracticed: number
  recentIds: string
}

export const MAX_STAGE = 6
export const MASTERED_STAGE = 3
const DAY = 24 * 60 * 60 * 1000

export function normProgress(g: Partial<GrammarProgress> & { topicId: string }): GrammarProgress {
  return {
    level: '', sessions: 0, attempts: 0, correct: 0, lastPct: 0, bestPct: 0, stage: 0, due: 0, intervalDays: 0,
    lastPracticed: 0, recentIds: '', ...g,
  }
}

/**
 * A topic's progress after a session (UserData.kt grammarSessionResult): ≥ 80% — stage +1 and a longer interval,
 * 60–79% — the same stage, < 60% — stage −1 and the topic is due again.
 */
export function sessionResult(
  prev: GrammarProgress | undefined, topicId: string, level: string, correct: number, total: number, shownIds: string[], at: number,
): GrammarProgress {
  const cur = prev ?? normProgress({ topicId, level })
  const pct = total === 0 ? 0 : Math.trunc((correct * 100) / total)
  const stage = Math.min(MAX_STAGE, Math.max(0, pct >= 80 ? cur.stage + 1 : pct < 60 ? cur.stage - 1 : cur.stage))
  const interval = pct < 60 ? 0 : pct < 80 ? Math.max(1, cur.intervalDays) : cur.intervalDays === 0 ? 1 : Math.min(120, cur.intervalDays * 2 + 1)
  const recent = [...new Set([...shownIds, ...cur.recentIds.split(',').filter((s) => s.trim())])].slice(0, 60)
  return {
    ...cur,
    level,
    sessions: cur.sessions + 1,
    attempts: cur.attempts + total,
    correct: cur.correct + correct,
    lastPct: pct,
    bestPct: Math.max(cur.bestPct, pct),
    stage,
    intervalDays: interval,
    due: at + interval * DAY,
    lastPracticed: at,
    recentIds: recent.join(','),
  }
}

export type TopicStatus = 'new' | 'learning' | 'mastered' | 'due'

export const isDue = (p: GrammarProgress | undefined, now: number): boolean => !!p && p.sessions > 0 && p.due <= now
export const isMastered = (p: GrammarProgress | undefined): boolean => !!p && p.stage >= MASTERED_STAGE

export function topicStatus(p: GrammarProgress | undefined, now: number): TopicStatus {
  if (!p || p.sessions === 0) return 'new'
  if (isDue(p, now)) return 'due'
  if (isMastered(p)) return 'mastered'
  return 'learning'
}

export const accuracy = (p: GrammarProgress | undefined): number | null =>
  p && p.attempts > 0 ? Math.trunc((p.correct * 100) / p.attempts) : null

/** DailyPlan.nextGrammar: the most overdue topic first, then the first one not started, in level order. */
export function nextTopic(
  levels: LevelIndex[], progress: Map<string, GrammarProgress>, now: number,
): { topic: TopicCard; level: string; review: boolean } | null {
  const ordered = GRAMMAR_LEVELS.flatMap((l) => (levels.find((x) => x.level === l)?.topics ?? []).map((topic) => ({ topic, level: l })))
  const due = ordered
    .filter(({ topic }) => isDue(progress.get(topic.id), now))
    .sort((a, b) => progress.get(a.topic.id)!.due - progress.get(b.topic.id)!.due)[0]
  if (due) return { ...due, review: true }
  const fresh = ordered.find(({ topic }) => (progress.get(topic.id)?.sessions ?? 0) === 0)
  return fresh ? { ...fresh, review: false } : null
}

// ---------------------------------------------------------------- picking exercises (= GrammarLogic)

export const SESSION_SIZE = 10

/** An exercise of the topic's bank with its stable id "<topicId>#<index in the bank>". */
export interface PracticeItem { id: string; index: number; ex: GrammarExercise }

/** RIGHT, ACCENT (right but for accents / ñ — counted), WRONG. */
export type Verdict = 'right' | 'accent' | 'wrong'

/** An answer in a session; `given` — what was typed or chosen ("" — «Не знаю»). */
export interface ItemResult { item: PracticeItem; verdict: Verdict; given: string }

export const exerciseId = (topicId: string, index: number): string => `${topicId}#${index}`

export const recentSet = (p: GrammarProgress | undefined): Set<string> =>
  new Set((p?.recentIds ?? '').split(',').map((s) => s.trim()).filter(Boolean))

/** BookStats.vocabIndex: the learner's words by key and dictionary form; true — known. */
export function vocabIndex(cards: Iterable<Card>): Map<string, boolean> {
  const map = new Map<string, boolean>()
  for (const w of cards) {
    if (isPhrase(w)) continue
    const known = w.stage >= KNOWN_STAGE || w.intervalDays >= KNOWN_INTERVAL_DAYS
    for (const k of [w.key, w.lemma.toLowerCase()]) {
      if (!k.trim()) continue
      if (map.get(k) !== true) map.set(k, known)
    }
  }
  return map
}

/**
 * How well an exercise suits the learner's words: +2 for each lemma they learn or know (at most three), +1 for exactly
 * one unknown word, −1 for three or more, −6 if it was in recent sessions, plus a random 0..1.5.
 */
export function score(ex: GrammarExercise, id: string, vocab: Map<string, boolean>, recent: Set<string>, rnd: () => number): number {
  const lemmas = [...new Set((ex.lemmas ?? []).map((l) => l.trim().toLowerCase()).filter(Boolean))]
  const familiar = lemmas.filter((l) => vocab.has(l)).length
  const unknown = lemmas.length - familiar
  let s = 2 * Math.min(familiar, 3)
  if (unknown === 1) s += 1
  if (unknown >= 3) s -= 1
  if (recent.has(id)) s -= 6
  return s + rnd() * 1.5
}

/** [n] exercises by score, alternating types: one type doesn't come three times in a row, used types weigh less. */
export function pick(
  topicId: string, bank: GrammarExercise[], vocab: Map<string, boolean>, recent: Set<string>,
  n = SESSION_SIZE, rnd: () => number = Math.random,
): PracticeItem[] {
  const pool: [PracticeItem, number][] = []
  bank.forEach((ex, i) => {
    if (!isUsable(ex)) return
    const id = exerciseId(topicId, i)
    pool.push([{ id, index: i, ex }, score(ex, id, vocab, recent, rnd)])
  })
  const out: PracticeItem[] = []
  const typeCount = new Map<string, number>()
  const adjusted = (p: [PracticeItem, number]) => p[1] - 0.7 * (typeCount.get(p[0].ex.type) ?? 0)
  const best = (list: [PracticeItem, number][]) =>
    list.reduce<[PracticeItem, number] | null>((b, p) => (b === null || adjusted(p) > adjusted(b) ? p : b), null)
  while (out.length < n && pool.length) {
    const lastTwo = out.slice(-2).map((it) => it.ex.type)
    const blocked = lastTwo.length === 2 && lastTwo[0] === lastTwo[1] ? lastTwo[0] : null
    const b = best(pool.filter((p) => p[0].ex.type !== blocked)) ?? best(pool)!
    pool.splice(pool.indexOf(b), 1)
    out.push(b[0])
    typeCount.set(b[0].ex.type, (typeCount.get(b[0].ex.type) ?? 0) + 1)
  }
  return out
}

/** A known type with an answer. */
export function isUsable(ex: GrammarExercise): boolean {
  switch (ex.type) {
    case 'choice':
    case 'input':
      return !!ex.answer.trim() && !!ex.sentence.trim()
    case 'order':
      return orderTiles(ex.answer).length >= 2
    case 'transform':
      return !!ex.answer.trim()
    default:
      return false
  }
}

// ---------------------------------------------------------------- gaps, speech, checking

const GAP = /_{2,}/g

export const hasGap = (sentence: string): boolean => /_{2,}/.test(sentence)

/** The sentence's parts around the gaps. */
export const gapParts = (sentence: string): string[] => sentence.split(GAP)

/** The answer for each gap: several gaps with the answer split by «/», «...» or «…» — by parts. */
export function gapFills(sentence: string, answer: string): string[] {
  const gaps = (sentence.match(GAP) ?? []).length
  if (gaps <= 1) return [answer]
  const parts = answer.split(/\s*(?:\/|\.\.\.|…)\s*/).filter((s) => s.trim())
  return parts.length === gaps ? parts : Array(gaps).fill(answer)
}

/** The sentence with its gaps filled. */
export function filled(sentence: string, answer: string): string {
  if (!hasGap(sentence)) return sentence
  const parts = gapParts(sentence)
  const fills = gapFills(sentence, answer)
  return parts.map((p, i) => (i < parts.length - 1 ? p + (fills[i] ?? answer) : p)).join('')
}

/** The whole right Spanish sentence (to show and to read aloud). */
export const fullSentence = (ex: GrammarExercise): string =>
  ex.type === 'choice' || ex.type === 'input' ? filled(ex.sentence, ex.answer) : ex.answer

/**
 * What to read when the exercise appears: the parts between the gaps (a pause in each gap), without hints in
 * parentheses «(yo)». Empty — nothing to read (in «build the sentence» it would give the answer away).
 */
export function promptSpeech(ex: GrammarExercise): string[] {
  const text = ex.type === 'choice' || ex.type === 'input' || ex.type === 'transform' ? ex.sentence : ''
  if (!text.trim()) return []
  return gapParts(text.replace(/\s*\([^)]*\)/g, '')).map((s) => s.replace(/\s+/g, ' '))
}

/** The options: the right one always among them, no duplicates. */
export function choiceOptions(ex: GrammarExercise, rnd: () => number = Math.random): string[] {
  const seen = new Set<string>()
  const opts: string[] = []
  for (const o of ex.options ?? []) {
    if (!o.trim() || seen.has(norm(o))) continue
    seen.add(norm(o))
    opts.push(o)
  }
  if (!opts.some((o) => norm(o) === norm(ex.answer))) opts.push(ex.answer)
  return shuffled(opts, rnd)
}

export function isCorrectOption(ex: GrammarExercise, option: string): boolean {
  const o = norm(option)
  return o === norm(ex.answer) || (ex.accept ?? []).some((a) => norm(a) === o)
}

/** No case or punctuation, digits = words; wrong only in accents — 'accent'. */
export function check(typed: string, accepted: string[]): Verdict {
  if (!typed.trim()) return 'wrong'
  const ok = accepted.filter((a) => a.trim())
  if (ok.some((a) => same(typed, a))) return 'right'
  if (ok.some((a) => sameLoose(typed, a))) return 'accent'
  return 'wrong'
}

/** Right answers of «input»: the word typed or the whole sentence. */
export function inputAccepted(ex: GrammarExercise): string[] {
  const answers = [ex.answer, ...(ex.accept ?? [])].filter((a) => a.trim())
  return [...answers, ...answers.map((a) => filled(ex.sentence, a))]
}

export const transformAccepted = (ex: GrammarExercise): string[] => [ex.answer, ...(ex.accept ?? [])].filter((a) => a.trim())

const TILE_EDGE = /^[.,;:!?¡¿…"«»()]+|[.,;:!?¡¿…"«»()]+$/g

/** Tiles of «build the sentence»: the answer's words without punctuation at the edges. */
export const orderTiles = (answer: string): string[] =>
  tiles(answer).map((t) => t.replace(TILE_EDGE, '')).filter((t) => /[\p{L}\p{N}]/u.test(t))

/** Shuffled so the order differs from the right one (when it can). */
export function shuffledTiles(list: string[], rnd: () => number = Math.random): string[] {
  const lower = list.map((t) => t.toLowerCase())
  if (new Set(lower).size < 2) return list
  for (let i = 0; i < 20; i++) {
    const s = shuffled(list, rnd)
    if (s.map((t) => t.toLowerCase()).join('\u0001') !== lower.join('\u0001')) return s
  }
  return [...list].reverse()
}

export const checkOrder = (built: string[], ex: GrammarExercise): Verdict => check(built.join(' '), transformAccepted(ex))

/** TextMatch.wordDiff: the typed words, each with whether it is in the closest right answer. */
export function wordDiff(typed: string, answers: string[]): [string, boolean][] {
  const chunks = typed.trim().split(/\s+/).filter(Boolean)
  const flat: string[] = []
  const owner: number[] = []
  chunks.forEach((c, i) => loose(c).split(' ').filter(Boolean).forEach((w) => { flat.push(w); owner.push(i) }))
  let best: boolean[] = Array(flat.length).fill(false)
  let bestCount = -1
  for (const a of answers.filter((x) => x.trim())) {
    const flags = lcs(flat, loose(a).split(' ').filter(Boolean))
    const c = flags.filter(Boolean).length
    if (c > bestCount) {
      bestCount = c
      best = flags
    }
  }
  const ok = chunks.map(() => true)
  flat.forEach((_, i) => { if (!best[i]) ok[owner[i]] = false })
  return chunks.map((c, i) => [c, ok[i]])
}

const UNO = new Set(['un', 'uno', 'una'])

function lcs(a: string[], b: string[]): boolean[] {
  const flags: boolean[] = Array(a.length).fill(false)
  if (!a.length || !b.length) return flags
  const eq = (x: string, y: string) => x === y || (UNO.has(x) && UNO.has(y))
  const dp = Array.from({ length: a.length + 1 }, () => Array(b.length + 1).fill(0))
  for (let i = a.length - 1; i >= 0; i--)
    for (let j = b.length - 1; j >= 0; j--) dp[i][j] = eq(a[i], b[j]) ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1])
  let i = 0
  let j = 0
  while (i < a.length && j < b.length) {
    if (eq(a[i], b[j]) && dp[i][j] === dp[i + 1][j + 1] + 1) {
      flags[i] = true
      i++
      j++
    } else if (dp[i + 1][j] >= dp[i][j + 1]) i++
    else j++
  }
  return flags
}

// ---------------------------------------------------------------- text

/** «**bold**» → HTML (the text is escaped first). */
export function richHtml(s: string): string {
  return escapeHtml(s).replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
}

/** Paragraphs split by an empty line; lines «- …» / «* …» become bullets (RichParagraphs). */
export function paragraphs(text: string): string[] {
  return text.trim().split(/\n\s*\n/).map((p) => p.trim()).filter(Boolean).map((p) =>
    p.split('\n').map((line) => {
      const t = line.trimStart()
      return t.startsWith('- ') || t.startsWith('* ') ? '•  ' + t.slice(2) : line
    }).join('\n'))
}

const escapeHtml = (s: string): string =>
  s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')

/** «сегодня», «завтра», «через 3 дня (12 декабря)» (GrammarCommon.reviewDateText). */
export function reviewDateText(due: number, now = Date.now()): string {
  if (due <= now) return 'сегодня'
  const startOf = (t: number) => { const d = new Date(t); d.setHours(0, 0, 0, 0); return d.getTime() }
  const days = Math.round((startOf(due) - startOf(now)) / DAY)
  if (days <= 0) return 'сегодня'
  if (days === 1) return 'завтра'
  const date = new Date(due).toLocaleDateString('ru-RU', { day: 'numeric', month: 'long' })
  return `через ${days} ${plural(days, 'день', 'дня', 'дней')} (${date})`
}

export function plural(n: number, one: string, few: string, many: string): string {
  const m10 = n % 10
  const m100 = n % 100
  if (m10 === 1 && m100 !== 11) return one
  if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few
  return many
}
