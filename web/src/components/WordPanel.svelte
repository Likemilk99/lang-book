<script lang="ts">
  // A clicked word: its translation here, the dictionary form with its dictionary translation, the grammar note,
  // the whole sentence with its translation, and «＋ Учить» / «Знаю» (one card per dictionary form, like the app).
  import { say } from '../lib/audio'
  import type { Book, Sentence, Token } from '../lib/books'
  import { sentenceText } from '../lib/books'
  import { reader } from '../lib/reader.svelte'
  import { cardState, fromToken, headword, removeCard, saveCard } from '../lib/learn'
  import { progress } from '../lib/progress.svelte'

  let { book, token, sentence, index, onclose }: {
    book: Book
    token: Token
    sentence: Sentence
    index: number
    onclose: () => void
  } = $props()

  const lemma = $derived((token.l ?? '').trim())
  const dict = $derived(lemma ? book.dict[lemma.toLowerCase()] : undefined)
  const head = $derived(headword(token))
  const state = $derived(progress.loaded && !progress.empty ? cardState(head, sentenceText(sentence)) : null)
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
  {#if state === 'new'}
    <div class="row">
      <button class="primary grow" onclick={() => saveCard(fromToken(book, token, sentence))}>＋ Учить</button>
      <button class="grow" title="Сразу на средний уровень, повтор через неделю" onclick={() => saveCard(fromToken(book, token, sentence), true)}>Знаю</button>
    </div>
  {:else if state === 'example'}
    <button onclick={() => saveCard(fromToken(book, token, sentence))}>＋ Добавить пример к «{head}»</button>
  {:else if state === 'saved'}
    <div class="row small">
      <span class="grow good">✓ В словаре: {head}</span>
      <button class="ghost small" onclick={() => removeCard(head)}>Убрать</button>
    </div>
  {:else if progress.loaded}
    <p class="small muted">«＋ Учить» появится, когда телефон пришлёт свои данные.</p>
  {/if}
  <hr />
  <div class="row">
    <p class="grow small">{sentenceText(sentence)}</p>
    <button class="ghost small" title="Прочитать предложение" onclick={() => reader.sayOne(index)}>🔊</button>
  </div>
  {#if sentence.ru}<p class="small muted">{sentence.ru}</p>{/if}
</div>

<style>
  .panel { display: flex; flex-direction: column; gap: 0.3rem; }
  .good { color: var(--good); font-weight: 600; }
  hr { border: none; border-top: 1px solid var(--border); margin: 0.3rem 0; width: 100%; }
</style>
