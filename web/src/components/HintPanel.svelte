<script lang="ts">
  // Hint steps (one per 💡): words for the answer → + phrase pieces → + a sample answer → + all words of the topic.
  import { post } from '../lib/api.svelte'
  import type { ChatState } from '../lib/chat.svelte'
  import type { ChatPair, VocabWord } from '../lib/types'
  import Speak from './Speak.svelte'

  let { st, level, oninsert }: { st: ChatState; level: number; oninsert: (s: string) => void } = $props()
  let vocab: VocabWord[] = $state([])

  $effect(() => {
    if (level < 4) return
    post<{ words: VocabWord[] }>('/web/vocab', { level: st.level, themes: st.topic.vocab ?? [] })
      .then((r) => (vocab = r.words))
      .catch(() => (vocab = []))
  })
</script>

{#snippet chips(items: ChatPair[])}
  <div class="wrap">
    {#each items as h (h.es)}
      <button class="chip" onclick={() => oninsert(h.es)}><span class="es">{h.es}</span>{#if h.ru}<span class="ru">{h.ru}</span>{/if}</button>
    {/each}
  </div>
{/snippet}

{#if level > 0}
  <div class="hints">
    {#if st.hints.length}
      <p class="small">Слова для ответа (нажмите — вставить):</p>
      {@render chips(st.hints)}
    {:else if st.busy}
      <p class="small">Подсказка появится вместе с ответом собеседника.</p>
    {/if}
    {#if level >= 2 && st.chunks.length}
      <p class="small">Части фраз:</p>
      {@render chips(st.chunks)}
    {/if}
    {#if level >= 3 && st.sample}
      <p class="small">Пример ответа:</p>
      <div class="row">
        <button class="ghost grow sample" onclick={() => oninsert(st.sample!.es)}>
          <span class="es">{st.sample.es}</span><br /><span class="small">{st.sample.ru}</span>
        </button>
        <Speak text={st.sample.es} />
      </div>
    {/if}
    {#if level >= 4 && vocab.length}
      <p class="small">Слова темы ({st.level}):</p>
      <div class="wrap vocab">
        {#each vocab as w (w.l)}<button class="ghost small" onclick={() => oninsert(w.l)}>{w.l} — {w.ru}</button>{/each}
      </div>
    {/if}
  </div>
{/if}

<style>
  .hints { background: var(--review-soft); padding: 0.7rem 1rem; max-height: 34vh; overflow: auto; display: flex; flex-direction: column; gap: 0.4rem; border-top: 1px solid var(--border); }
  .sample { text-align: left; }
  .vocab { gap: 0.1rem 0.3rem; }
</style>
