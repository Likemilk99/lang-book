<script lang="ts">
  // ❓ «Как сказать…»: ask the Mac in Russian; the answer knows the dialogue. Click an option to put it into the reply.
  import { chat, type ChatState } from '../lib/chat.svelte'
  import type { ChatPair } from '../lib/types'
  import Modal from './Modal.svelte'
  import { isSaved, savePhrases } from '../lib/learn'
  import LearnButton from './LearnButton.svelte'
  import Speak from './Speak.svelte'

  let { st, oninsert, onclose }: { st: ChatState; oninsert: (s: string) => void; onclose: () => void } = $props()
  let q = $state('')
  let list: HTMLDivElement | undefined = $state()

  $effect(() => {
    void st.asks.length
    void st.asks.filter((a) => a.answer || a.error).length
    list?.scrollTo({ top: list.scrollHeight, behavior: 'smooth' })
  })

  function ask(e: SubmitEvent) {
    e.preventDefault()
    chat.ask(q)
    q = ''
  }
</script>

{#snippet line(p: ChatPair)}
  <div class="row">
    <button class="ghost grow use" onclick={() => { oninsert(p.es); onclose() }}>
      <span class="es">{p.es}</span>{#if p.ru}<br /><span class="small">{p.ru}</span>{/if}
    </button>
    <Speak text={p.es} />
    <LearnButton saved={isSaved(p.es)} onsave={() => savePhrases([{ es: p.es, ru: p.ru ?? '' }], chat.learnLabel)} />
  </div>
{/snippet}

<Modal {onclose} wide>
  <h1>❓ Как сказать…</h1>
  <p class="small muted">Спросите по-русски, как сказать или спросить что-то в этом разговоре. Mac знает весь диалог.</p>
  <div class="list" bind:this={list}>
    {#each st.asks as a (a.id)}
      <div class="ask">
        <div class="q">❓ {a.q}</div>
        {#if a.answer}
          {#each a.answer.options ?? [] as o (o.es)}{@render line(o)}{/each}
          {#if a.answer.note_ru}<p class="small">{a.answer.note_ru}</p>{/if}
          {#if a.answer.example}<p class="small muted">Например:</p>{@render line(a.answer.example)}{/if}
        {:else if a.error}
          <p class="small error">{a.error}</p>
        {:else}
          <p class="row small"><span class="spinner"></span> Mac думает…</p>
        {/if}
      </div>
    {/each}
  </div>
  <form class="row" onsubmit={ask}>
    <!-- svelte-ignore a11y_autofocus -->
    <input type="text" maxlength="500" placeholder="например: как спросить про скидку" bind:value={q} autofocus />
    <button class="primary" disabled={!q.trim()}>Спросить</button>
  </form>
</Modal>

<style>
  .list { display: flex; flex-direction: column; gap: 0.8rem; overflow: auto; }
  .ask { display: flex; flex-direction: column; gap: 0.3rem; }
  .q { background: var(--surface-2); border-radius: 8px; padding: 0.35rem 0.6rem; font-weight: 600; }
  .use { text-align: left; }
</style>
