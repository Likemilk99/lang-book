// «＋ учить» in the web version: cards built like the app builds them (WordCards.fromToken / fromGlossary,
// LiveChat.saveWord / savePhrase), sent to the phone as ops (progress.send).
import { sentencesOf, sentenceText, type Book, type Chapter, type GlossaryItem, type Sentence, type Token } from './books'
import { progress, type CardDraft } from './progress.svelte'
import { allExamples, wordKey, type WordExample } from './srs'
import { dropNumberGloss } from './text'

/** The card's head: the dictionary form (hablar, mano); without one — the form from the text. */
export const headword = (t: Token): string => (t.l ?? '').trim() || t.t.trim().toLowerCase()

export type CardState = 'new' | 'example' | 'saved'

/** What «＋» would do for this word in this sentence: a new card, one more example, or nothing (already there). */
export function cardState(key: string, sentence: string): CardState {
  const c = progress.cards.get(wordKey(key))
  if (!c) return 'new'
  if (c.kind === 'phrase') return 'saved'
  return allExamples(c).some((e) => e.sentence.trim().toLowerCase() === sentence.trim().toLowerCase()) ? 'saved' : 'example'
}

export function fromToken(book: Book, t: Token, s: Sentence): CardDraft {
  const head = headword(t)
  const text = sentenceText(s)
  const ex: WordExample = { form: t.t, sentence: text, sentenceRu: s.ru ?? '', ru: t.ru ?? '', g: t.g ?? '', bookId: book.id, createdAt: Date.now() }
  return {
    key: wordKey(head), word: head, lemma: head, ru: book.dict[head.toLowerCase()] ?? t.ru ?? '', grammar: t.g ?? '',
    sentence: text, sentenceRu: s.ru ?? '', bookId: book.id, examples: [ex],
  }
}

/** A glossary word; its example is the chapter sentence where it occurs (if found). */
export function fromGlossary(book: Book, item: GlossaryItem, ch: Chapter): CardDraft {
  const form = item.form || item.l
  const src = sentencesOf(ch).find((s) => s.tokens.some((t) => t.t.toLowerCase() === form.toLowerCase()))
  const tk = src?.tokens.find((t) => t.t.toLowerCase() === form.toLowerCase())
  const ex: WordExample | null = src
    ? { form: tk?.t ?? form, sentence: sentenceText(src), sentenceRu: src.ru ?? '', ru: tk?.ru ?? '', g: tk?.g ?? '', bookId: book.id, createdAt: Date.now() }
    : null
  return {
    key: wordKey(item.l), word: item.l.trim(), lemma: item.l.trim(), ru: item.ru, grammar: item.note ?? '',
    sentence: ex?.sentence ?? '', sentenceRu: ex?.sentenceRu ?? '', bookId: book.id, examples: ex ? [ex] : [],
  }
}

/** A word from «Живой разговор»; the chat line is its example (LiveChat.saveWord). */
export function fromChat(es: string, ru: string, form = '', sentence = '', sentenceRu = ''): CardDraft {
  const head = dropNumberGloss(es).trim()
  const examples: WordExample[] = sentence.trim()
    ? [{ form: form || head, sentence, sentenceRu, ru, g: '', bookId: 'chat', createdAt: Date.now() }]
    : []
  return { key: wordKey(head), word: head, lemma: head, ru, grammar: '', sentence, sentenceRu, bookId: 'chat', examples }
}

export function saveCard(card: CardDraft, known = false): void {
  progress.send({ kind: 'save_word', card, known })
}

/** Phrases → review (a phrase already saved keeps its card). */
export function savePhrases(list: { es: string; ru: string; id?: string }[], label: string): number {
  const fresh = list
    .map((p) => ({ id: p.id ?? '', es: dropNumberGloss(p.es).trim(), ru: p.ru.trim() }))
    .filter((p) => p.es && !progress.has(p.es))
  if (fresh.length) progress.send({ kind: 'add_phrases', phrases: fresh.map((p) => ({ ...p, ru: p.ru || p.es })), label })
  return fresh.length
}

export const isSaved = (es: string): boolean => progress.has(dropNumberGloss(es))

export function removeCard(key: string): void {
  progress.send({ kind: 'delete_word', key: wordKey(key) })
}
