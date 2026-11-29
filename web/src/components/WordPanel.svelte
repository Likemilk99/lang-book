<script lang="ts">
  // A clicked word: its translation here, the dictionary form with its dictionary translation, the grammar note,
  // and the whole sentence with its translation. Saving to review stays on the phone for now.
  import { say } from '../lib/audio'
  import type { Book, Sentence, Token } from '../lib/books'
  import { sentenceText } from '../lib/books'
  import { reader } from '../lib/reader.svelte'

  let { book, token, sentence, index, onclose }: {
    book: Book
    token: Token
    sentence: Sentence
    index: number
    onclose: () => void
  } = $props()

  const lemma = $derived((token.l ?? '').trim())
  const dict = $derived(lemma ? book.dict[lemma.toLowerCase()] : undefined)
</script>

<div class="panel card">
  <div class="row">
    <h2 class="grow">{token.t}</h2>
    <button class="ghost small" title="Послушать слово" onclick={() => say(token.t)}>🔊</button>
    <button class="ghost small" title="Закрыть (Esc)" onclick={onclose}>✕</button>
  </div>
  {#if token.ru}<p>{token.ru}</p>{/if}
  {#if lemma && lemma.toLowerCase() !== token.t.toLowerCase()}
    <p class="small"><span class="es">{lemma}</span>{dict ? ` — ${dict}` : ''}</p>
  {:else if dict && dict !== token.ru}
    <p class="small muted">Словарь: {dict}</p>
  {/if}
  {#if token.g}<p class="small muted">{token.g}</p>{/if}
  {#if token.r}<p class="small muted">{token.r === 'old' ? 'устаревшее слово' : 'редкое, книжное слово'} — учить не обязательно</p>{/if}
  <hr />
  <div class="row">
    <p class="grow small">{sentenceText(sentence)}</p>
    <button class="ghost small" title="Прочитать предложение" onclick={() => reader.sayOne(index)}>🔊</button>
  </div>
  {#if sentence.ru}<p class="small muted">{sentence.ru}</p>{/if}
</div>

<style>
  .panel { display: flex; flex-direction: column; gap: 0.3rem; }
  hr { border: none; border-top: 1px solid var(--border); margin: 0.3rem 0; width: 100%; }
</style>
