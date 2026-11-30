// Answer checking — the same rules as the app (review/TextMatch.kt, speech/Speech.kt SpeechMatch,
// speech/SpanishNumbers.kt): case, punctuation and accents don't matter, digits equal words.

// ---------------------------------------------------------------- numbers

const SMALL = [
  'cero', 'uno', 'dos', 'tres', 'cuatro', 'cinco', 'seis', 'siete', 'ocho', 'nueve',
  'diez', 'once', 'doce', 'trece', 'catorce', 'quince', 'dieciséis', 'diecisiete', 'dieciocho', 'diecinueve',
  'veinte', 'veintiuno', 'veintidós', 'veintitrés', 'veinticuatro', 'veinticinco', 'veintiséis',
  'veintisiete', 'veintiocho', 'veintinueve',
]
const TENS = ['', '', '', 'treinta', 'cuarenta', 'cincuenta', 'sesenta', 'setenta', 'ochenta', 'noventa']
const HUNDREDS = ['', 'ciento', 'doscientos', 'trescientos', 'cuatrocientos', 'quinientos', 'seiscientos', 'setecientos',
  'ochocientos', 'novecientos']

/** Words for 0..999 999 (with accents: dieciséis, veintidós…). */
export function numberWords(n: number): string {
  if (n < 30) return SMALL[n]
  if (n < 100) return TENS[Math.floor(n / 10)] + (n % 10 ? ` y ${SMALL[n % 10]}` : '')
  if (n === 100) return 'cien'
  if (n < 1000) return HUNDREDS[Math.floor(n / 100)] + (n % 100 ? ` ${numberWords(n % 100)}` : '')
  const k = Math.floor(n / 1000)
  return (k === 1 ? 'mil' : `${numberWords(k)} mil`) + (n % 1000 ? ` ${numberWords(n % 1000)}` : '')
}

/** Readings of a digits-only token; numbers ending in 1 also get the short forms: 1 → uno/un/una. */
export function numberForms(token: string): string[] | null {
  if (!/^\d{1,6}$/.test(token)) return null
  const n = Number(token)
  const base = numberWords(n)
  if (n % 10 !== 1 || n % 100 === 11) return [base]
  if (base.endsWith('veintiuno')) return [base, `${base.slice(0, -3)}ún`, `${base.slice(0, -1)}a`]
  if (base.endsWith('uno')) return [base, base.slice(0, -1), `${base.slice(0, -1)}a`]
  return [base]
}

/** «1.000» / «1 000» → «1000». */
export const joinThousands = (s: string): string => s.replace(/(?<=\d)[.   ](?=\d{3}(?!\d))/g, '')

// ---------------------------------------------------------------- TextMatch

const stripMarks = (s: string): string => s.normalize('NFD').replace(/\p{M}+/gu, '')

const rawWords = (s: string): string[] =>
  joinThousands(s).normalize('NFC').toLowerCase().replace(/[^\p{L}\p{N}\s]/gu, ' ').split(/\s+/).filter(Boolean)

/** Every reading of a text (numbers on 1 give uno/un/una); the first is the main one. */
export function normVariants(s: string): string[] {
  let out = ['']
  for (const w of rawWords(s)) {
    const forms = numberForms(w) ?? [w]
    out = out.flatMap((v) => forms.map((f) => (v ? `${v} ${f}` : f))).slice(0, 12)
  }
  return out
}

/** The same answer: no case, no punctuation, digits = words (accents count). */
export function same(typed: string, answer: string): boolean {
  const a = new Set(normVariants(answer))
  return normVariants(typed).some((v) => a.has(v))
}

/** The same, ignoring accents too. */
export function sameLoose(typed: string, answer: string): boolean {
  const a = new Set(normVariants(answer).map(stripMarks))
  return normVariants(typed).some((v) => a.has(stripMarks(v)))
}

// ---------------------------------------------------------------- SpeechMatch

export interface WordMatch { word: string; matched: boolean }
export interface MatchResult { score: number; words: WordMatch[]; heard: string; passed: boolean }

export const PASS_SCORE = 0.8
const UNO = new Set(['un', 'uno', 'una'])

/** Lowercase, no accents (á→a, ñ→n, ü→u), no punctuation, numbers as words. */
export function normalizeWords(s: string): string[] {
  return joinThousands(s)
    .normalize('NFC')
    .toLocaleLowerCase('es-ES')
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .split(' ')
    .filter(Boolean)
    .flatMap(expandNumber)
    .map((w) => w.normalize('NFD').replace(/\p{Mn}+/gu, ''))
}

/** The recognizer often writes digits: «a las 8» → «a las ocho»; «8:00» → «ocho». */
function expandNumber(w: string): string[] {
  if (!/^\d+$/.test(w)) return [w]
  if (w.length > 1 && /^0+$/.test(w)) return []
  return numberForms(w)?.[0].split(' ') ?? [w]
}

/** How a word sounds in Spain: «hola» = «ola», «vaso» = «baso», «llamo» = «yamo». */
export const sound = (w: string): string => w.replace(/(?<!c)h/g, '').replaceAll('ll', 'y').replaceAll('v', 'b')

function editDistanceAtMostOne(a: string, b: string): boolean {
  if (Math.abs(a.length - b.length) > 1) return false
  let i = 0
  let j = 0
  let edits = 0
  while (i < a.length && j < b.length) {
    if (a[i] === b[j]) {
      i++
      j++
      continue
    }
    if (++edits > 1) return false
    if (a.length > b.length) i++
    else if (a.length < b.length) j++
    else {
      i++
      j++
    }
  }
  return edits + (a.length - i) + (b.length - j) <= 1
}

function sameWord(a: string, b: string): boolean {
  if (a === b) return true
  if (UNO.has(a) && UNO.has(b)) return true
  if (sound(a) === sound(b)) return true // the recognizer chose another spelling of the same sound
  return Math.min(a.length, b.length) >= 6 && editDistanceAtMostOne(a, b) // a small slip in a long word
}

/** Which expected words were heard (longest common subsequence). */
function lcsMatch(exp: string[], heard: string[]): boolean[] {
  const m = exp.length
  const n = heard.length
  const flags = new Array<boolean>(m).fill(false)
  if (!m || !n) return flags
  const dp = Array.from({ length: m + 1 }, () => new Array<number>(n + 1).fill(0))
  for (let i = m - 1; i >= 0; i--)
    for (let j = n - 1; j >= 0; j--)
      dp[i][j] = sameWord(exp[i], heard[j]) ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1])
  let i = 0
  let j = 0
  while (i < m && j < n) {
    if (sameWord(exp[i], heard[j]) && dp[i][j] === dp[i + 1][j + 1] + 1) {
      flags[i] = true
      i++
      j++
    } else if (dp[i + 1][j] >= dp[i][j + 1]) i++
    else j++
  }
  return flags
}

/** The expected text by words as written («¿Qué», «tal?»); pieces without letters stick to a neighbour. */
function displayChunks(expected: string): { display: string; norm: string[] }[] {
  const res: { display: string; norm: string[] }[] = []
  let prefix = ''
  for (const raw of expected.trim().split(/\s+/)) {
    if (!raw) continue
    const norm = normalizeWords(raw)
    if (norm.length) {
      res.push({ display: prefix ? `${prefix} ${raw}` : raw, norm })
      prefix = ''
    } else if (res.length) res[res.length - 1].display += ` ${raw}`
    else prefix = prefix ? `${prefix} ${raw}` : raw
  }
  if (prefix) res.push({ display: prefix, norm: [] })
  return res
}

/** Compare what was heard (or typed) with the expected text; the best of the alternatives counts. */
export function compare(expected: string, heardAlternatives: string[]): MatchResult {
  const chunks = displayChunks(expected)
  const expWords: string[] = []
  const owner: number[] = []
  chunks.forEach((c, ci) => c.norm.forEach((w) => (expWords.push(w), owner.push(ci))))
  const alts = heardAlternatives.filter((a) => a.trim())
  let bestFlags = new Array<boolean>(expWords.length).fill(false)
  let bestCount = -1
  let bestHeard = ''
  for (const alt of alts.length ? alts : ['']) {
    const flags = lcsMatch(expWords, normalizeWords(alt))
    const count = flags.filter(Boolean).length
    if (count > bestCount) {
      bestCount = count
      bestFlags = flags
      bestHeard = alt.trim()
    }
  }
  const chunkOk = chunks.map(() => true)
  expWords.forEach((_, i) => {
    if (!bestFlags[i]) chunkOk[owner[i]] = false
  })
  const score = expWords.length ? Math.max(bestCount, 0) / expWords.length : bestHeard ? 1 : 0
  return { score, words: chunks.map((c, i) => ({ word: c.display, matched: chunkOk[i] })), heard: bestHeard, passed: score >= PASS_SCORE }
}

// ---------------------------------------------------------------- more of TextMatch (exercises)

/** Like `same`'s main reading: no case/punctuation, numbers as words, accents kept. */
export const norm = (s: string): string => normVariants(s)[0]

/** The same without accents (á → a, ñ → n). */
export const loose = (s: string): string => stripMarks(norm(s))

export interface Cloze { before: string; answer: string; after: string }

const EDGE_PUNCT = /^[.,;:!?¡¿…"«» ]+|[.,;:!?¡¿…"«» ]+$/g
const escapeRe = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

/** Find a word or phrase in a sentence (case-insensitive, at word boundaries). */
export function cloze(sentence: string, item: string): Cloze | null {
  const s = sentence.normalize('NFC')
  const v0 = item.normalize('NFC').trim()
  for (const v of [...new Set([v0, v0.replace(EDGE_PUNCT, '')])].filter(Boolean)) {
    const m = new RegExp(`(?<![\\p{L}\\p{N}])${escapeRe(v)}(?![\\p{L}\\p{N}])`, 'iu').exec(s)
    if (m) return { before: s.slice(0, m.index), answer: m[0], after: s.slice(m.index + m[0].length) }
  }
  return null
}

/** The sentence's words (punctuation stays stuck to them; lone marks are dropped). */
export const tiles = (sentence: string): string[] =>
  sentence.normalize('NFC').split(/\s+/).filter((t) => /[\p{L}\p{N}]/u.test(t))

/** A grammar class for similar distractors: «сущ.», «прил.», «presente»… */
export const grammarClass = (g: string | null | undefined): string =>
  (g ?? '').split(',')[0].split('(')[0].trim().toLowerCase()

/** An option takes the answer's capital (start of the sentence). */
export function matchCase(option: string, like: string): string {
  const first = [...like].find((c) => /\p{L}/u.test(c))
  if (!first || first === first.toLowerCase()) return option
  return option.charAt(0).toUpperCase() + option.slice(1)
}

/** A form without the «capital because it starts the sentence» (proper names keep it). */
export const plainForm = (form: string, lemma?: string | null): string =>
  lemma && lemma[0] && lemma[0] !== lemma[0].toLowerCase() ? form : form.toLowerCase()
