import type { ChatPair, ChatTopic, TopicStat } from './types'

/**
 * Texts the learner reads spell numbers out with the digits in brackets: «veinticinco (25)».
 * The brackets go before speaking and inserting into the reply (dropNumberGloss in model/LiveChat.kt).
 */
const NUMBER_GLOSS = /\s*\((?=[^)]*\d)[\d\s.,:/%€$+-]*\)/g

export const dropNumberGloss = (s: string): string => s.replace(NUMBER_GLOSS, '')

/**
 * Dictation into the reply field: piece goes between before and after (the text around the cursor or the
 * selection when the mic started), with one space at each seam. No space after «¿ ¡ (» or before punctuation.
 * The caret goes right after the piece. The same rule as spliceDictation in model/LiveChat.kt.
 */
export function spliceDictation(before: string, after: string, piece: string): { text: string; caret: number } {
  const p = piece.trim()
  if (!p) return { text: before + after, caret: before.length }
  const left = !before || /[\s¿¡(]$/.test(before) ? before : `${before} `
  const right = !after || /^[\s,.;:!?)…]/.test(after) ? after : ` ${after}`
  return { text: left + p + right, caret: left.length + p.length }
}

/** «✓ 3 раза · вчера · цели 3/3» — the same line as topicStatText on the phone. */
export function topicStatText(s: TopicStat, now = Date.now()): string {
  const times = s.count % 10 >= 2 && s.count % 10 <= 4 && !(s.count % 100 >= 12 && s.count % 100 <= 14) ? 'раза' : 'раз'
  const days = Math.floor((now - s.last) / 86_400_000)
  const ago = s.last <= 0 ? '' : days < 1 ? 'сегодня' : days < 2 ? 'вчера' : `${days} дн. назад`
  return [`✓ ${s.count} ${times}`, ago, s.goals > 0 ? `цели ${s.best}/${s.goals}` : '']
    .filter(Boolean)
    .join(' · ')
}

/**
 * Hint steps, one per 💡 click: 1 — words for the answer, 2 — + phrase pieces, 3 — + a sample answer,
 * 4 — + all words of the topic. Steps with nothing to show are skipped; after the last one — closed (0).
 */
export function nextHintLevel(
  st: { chunks: ChatPair[]; sample: ChatPair | null; topic: ChatTopic },
  level: number,
): number {
  for (let l = level + 1; l <= 4; l++) {
    const has = l === 1 ? true : l === 2 ? st.chunks.length > 0 : l === 3 ? st.sample != null : (st.topic.vocab ?? []).length > 0
    if (has) return l
  }
  return 0
}

/** Words of a line for «разобрать слово»: punctuation trimmed, each word once. */
export function tokens(text: string): string[] {
  const words = text
    .split(/\s+/)
    .map((w) => w.replace(/^[^\p{L}\p{N}]+|[^\p{L}\p{N}]+$/gu, ''))
    .filter(Boolean)
  return [...new Set(words)]
}

/** Chat id: 12 hex chars (the server checks ^[a-f0-9]{8,32}$). */
export function newId(): string {
  const b = crypto.getRandomValues(new Uint8Array(6))
  return Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('')
}

/** A free topic: the learner writes the scene. */
export function customTopic(text: string): ChatTopic {
  return {
    id: 'custom',
    emoji: '✍️',
    title: text.trim().slice(0, 80),
    scene: text.trim(),
    role: 'a person who naturally fits this situation in Spain',
    gender: 'f',
  }
}

export const today = (d = new Date()): string =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`

export const sec = (ms: number): string => (ms / 1000).toFixed(1)
