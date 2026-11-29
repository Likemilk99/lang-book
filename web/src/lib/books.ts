// Book format = model/Book.kt (pipeline/prepare_book.py writes it). Unknown fields are ignored, new ones optional.

export interface Token {
  t: string
  /** Lemma (dictionary form). */
  l?: string | null
  /** Translation in context. */
  ru?: string | null
  /** Grammar note. */
  g?: string | null
  /** "rare" / "old": not worth learning. */
  r?: string | null
}

export interface Sentence { ru?: string; tokens: Token[]; sp?: string | null }
export interface Paragraph { sentences: Sentence[] }
export interface PhraseItem { es: string; ru: string; note?: string; pattern?: string }
export interface Question { q: string; ru?: string; options: string[]; answer: number }
export interface ReplyItem { prompt: string; promptRu?: string; options: string[]; answer: number; why?: string }
export interface GlossaryItem { l: string; ru: string; note?: string; form?: string }

export interface Chapter {
  title: string
  titleRu?: string
  paragraphs: Paragraph[]
  phrases?: PhraseItem[]
  questions?: Question[]
  replies?: ReplyItem[]
  glossary?: GlossaryItem[]
}

export interface Book {
  id: string
  title: string
  author?: string
  level?: string
  kind?: string
  characters?: { name: string; gender?: string }[]
  chapters: Chapter[]
  /** From the server: sentences "<chapter>_<sentence>" with a narrator clip matching the text. */
  voiced: string[]
  /** From the server: dictionary translations by lemma (lowercase). */
  dict: Record<string, string>
}

export interface BookCard {
  id: string
  title: string
  author: string
  level: string
  kind: string
  tags: string[]
  workId: string
  year: number
  chapters: { title: string; titleRu: string; sentences: number }[]
  narrator: boolean
}

const NO_SPACE_BEFORE = new Set(['.', ',', ';', ':', '!', '?', ')', '»', '…', '”', '%', '...'])
const NO_SPACE_AFTER = new Set(['¿', '¡', '(', '«', '“', '—', '–'])
const DASHES = new Set(['—', '–'])

/**
 * Whether each token needs a space before it — computeSpaces in model/Book.kt. Spanish dialogue: «—Hola —dijo
 * él—. Ven»: the first dash of a line and the dash before the author's words open, the closing one sticks.
 */
export function computeSpaces(tokens: Token[]): boolean[] {
  const res: boolean[] = []
  let noSpaceNext = true
  let quoteOpen = false
  const startsWithDash = DASHES.has(tokens[0]?.t ?? '')
  let dashNo = 0
  for (const { t } of tokens) {
    let space = !noSpaceNext && !NO_SPACE_BEFORE.has(t)
    noSpaceNext = NO_SPACE_AFTER.has(t)
    if (DASHES.has(t)) {
      dashNo++
      const k = startsWithDash ? dashNo - 1 : dashNo
      if (k > 0 && k % 2 === 0) {
        space = false
        noSpaceNext = false
      }
    }
    if (t === '"') {
      if (quoteOpen) {
        space = false
        quoteOpen = false
      } else {
        quoteOpen = true
        noSpaceNext = true
      }
    }
    res.push(space)
  }
  return res
}

export function sentenceText(s: Sentence): string {
  const sp = computeSpaces(s.tokens)
  return s.tokens.map((t, i) => (sp[i] ? ' ' : '') + t.t).join('')
}

export const isWord = (t: Token): boolean => t.l != null || /\p{L}/u.test(t.t)

/** All sentences of a chapter in order: the index is the «sentence number» used by audio and progress. */
export const sentencesOf = (c: Chapter): Sentence[] => c.paragraphs.flatMap((p) => p.sentences)
