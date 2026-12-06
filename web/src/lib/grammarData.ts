// Grammar content from the server (GET /web/grammar, /web/grammar/<id>): the files the app bundles. Kept for the page's
// life — they change only with the repository.
import { get } from './api.svelte'
import type { GrammarTopic, LevelIndex } from './grammar'

let index: Promise<LevelIndex[]> | null = null
const topics = new Map<string, Promise<GrammarTopic>>()

export function grammarIndex(): Promise<LevelIndex[]> {
  index ??= get<{ levels: LevelIndex[] }>('/web/grammar').then((r) => r.levels)
  index.catch(() => (index = null))
  return index
}

export function grammarTopic(id: string): Promise<GrammarTopic> {
  let t = topics.get(id)
  if (!t) {
    t = get<GrammarTopic>(`/web/grammar/${encodeURIComponent(id)}`)
    t.catch(() => topics.delete(id))
    topics.set(id, t)
  }
  return t
}
