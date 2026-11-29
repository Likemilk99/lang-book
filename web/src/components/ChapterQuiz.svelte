<script lang="ts">
  // Comprehension questions and «what would you answer» of a chapter. Practice only: the results are not saved.
  import { say } from '../lib/audio'
  import type { Chapter } from '../lib/books'

  let { chapter }: { chapter: Chapter } = $props()

  type Item = { kind: 'q' | 'r'; text: string; ru?: string; options: string[]; answer: number; why?: string }
  const items: Item[] = $derived([
    ...(chapter.questions ?? []).map((q) => ({ kind: 'q' as const, text: q.q, ru: q.ru, options: q.options, answer: q.answer })),
    ...(chapter.replies ?? []).map((r) => ({ kind: 'r' as const, text: r.prompt, ru: r.promptRu, options: r.options, answer: r.answer, why: r.why })),
  ])
  let picked: Record<number, number> = $state({})
  const right = $derived(Object.entries(picked).filter(([i, p]) => items[+i]?.answer === p).length)

  $effect(() => {
    void chapter
    picked = {}
  })
</script>

{#if !items.length}
  <p class="muted">В этой главе нет вопросов.</p>
{:else}
  <p class="small muted">Ответы не сохраняются — это просто проверка себя. Верно: {right} из {Object.keys(picked).length}.</p>
  {#each items as it, i (i)}
    <div class="card item">
      <span class="small muted">{it.kind === 'q' ? 'Вопрос' : 'Что ответить?'}</span>
      <div class="row">
        <p class="grow es">{it.text}</p>
        <button class="ghost small" title="Послушать" onclick={() => say(it.text)}>🔊</button>
      </div>
      {#if it.ru}<p class="small muted">{it.ru}</p>{/if}
      <div class="options">
        {#each it.options as o, k (k)}
          <button
            class:good={picked[i] !== undefined && k === it.answer}
            class:bad={picked[i] === k && k !== it.answer}
            disabled={picked[i] !== undefined}
            onclick={() => {
              picked[i] = k
              say(o)
            }}>{o}</button>
        {/each}
      </div>
      {#if picked[i] !== undefined && it.why}<p class="small">{it.why}</p>{/if}
    </div>
  {/each}
{/if}

<style>
  .item { display: flex; flex-direction: column; gap: 0.35rem; }
  .options { display: flex; flex-direction: column; gap: 0.35rem; }
  .options button { text-align: left; }
  .options button:disabled { opacity: 1; }
  .good { background: var(--good-soft); border-color: var(--good); }
  .bad { background: color-mix(in srgb, var(--danger) 18%, transparent); border-color: var(--danger); }
</style>
