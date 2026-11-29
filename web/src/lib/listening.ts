// The listening trainer's sessions — data/Listening.kt on the phone.

export interface ListenItem {
  es: string
  ru: string
  /** Narrator clip "phrasebook/<id>" or "scenarios/<name>"; "" — the browser voice reads it. */
  clip: string
  /** The situation (scenario): distractors come from it first, so the meaning can't be guessed by the topic. */
  group?: string
}

export interface ListenQuestion { item: ListenItem; options: string[]; answer: number }

export const SESSION = 10

export function shuffled<T>(a: T[], rnd: () => number = Math.random): T[] {
  const b = [...a]
  for (let i = b.length - 1; i > 0; i--) {
    const j = Math.floor(rnd() * (i + 1))
    ;[b[i], b[j]] = [b[j], b[i]]
  }
  return b
}

const distinct = (pool: ListenItem[]): ListenItem[] => {
  const seen = new Set<string>()
  return pool.filter((it) => !seen.has(it.es.toLowerCase()) && seen.add(it.es.toLowerCase()))
}

/** Dictation: n different phrases. */
export const dictation = (pool: ListenItem[], n = SESSION, rnd: () => number = Math.random): ListenItem[] =>
  shuffled(distinct(pool), rnd).slice(0, n)

/** Questions with three wrong meanings of other phrases — from the same situation first, then any. */
export function questions(pool: ListenItem[], n = SESSION, rnd: () => number = Math.random): ListenQuestion[] {
  const all = distinct(pool)
  return shuffled(all, rnd)
    .slice(0, n)
    .map((item) => {
      const same = shuffled(all.filter((it) => it.group === item.group), rnd)
      const other = shuffled(all.filter((it) => it.group !== item.group), rnd)
      const wrong = [...new Set([...same, ...other].map((it) => it.ru).filter((ru) => ru !== item.ru))].slice(0, 3)
      const options = shuffled([...wrong, item.ru], rnd)
      return { item, options, answer: options.indexOf(item.ru) }
    })
}
