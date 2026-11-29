<script lang="ts">
  import { onMount } from 'svelte'
  import { get } from '../lib/api.svelte'
  import type { BookCard } from '../lib/books'
  import { lastBookId, positions } from '../lib/reader.svelte'

  let books: BookCard[] = $state([])
  let error = $state('')
  let level = $state(localStorage.getItem('lectura.libraryLevel') ?? 'all')

  const LEVELS = ['A0', 'A1', 'A2', 'B1', 'B2']
  const shown = $derived(
    books.filter((b) => level === 'all' || (level === 'orig' ? b.kind === 'original' : b.level === level && b.kind !== 'original')),
  )
  const last = $derived(books.find((b) => b.id === lastBookId()))

  $effect(() => localStorage.setItem('lectura.libraryLevel', level))

  onMount(async () => {
    try {
      books = (await get<{ books: BookCard[] }>('/web/books')).books
    } catch (e) {
      error = e instanceof Error ? e.message : String(e)
    }
  })

  function progress(b: BookCard): string {
    const p = positions[b.id]
    if (!p) return ''
    return `глава ${p.c + 1} из ${b.chapters.length}`
  }
</script>

<div class="page">
  <header class="row">
    <a class="back" href="#/">←</a>
    <h1 class="grow">Чтение</h1>
  </header>

  {#if last}
    <a class="card continue" href="#/book/{last.id}">
      <span class="small label">Продолжить</span>
      <h2>{last.title}</h2>
      <span class="small muted">{last.level} · {progress(last)}</span>
    </a>
  {/if}

  <div class="wrap">
    <button class="chip" class:on={level === 'all'} onclick={() => (level = 'all')}>Все</button>
    {#each LEVELS as l (l)}
      <button class="chip" class:on={level === l} onclick={() => (level = l)}>{l}</button>
    {/each}
    <button class="chip" class:on={level === 'orig'} onclick={() => (level = 'orig')}>Оригиналы</button>
  </div>

  {#if error}<p class="error">{error}</p>{/if}
  {#if !books.length && !error}<p class="row"><span class="spinner"></span></p>{/if}

  <div class="grid">
    {#each shown as b (b.id)}
      <a class="card book" href="#/book/{b.id}">
        <h3>{b.title}</h3>
        {#if b.author}<span class="small muted">{b.author}</span>{/if}
        <span class="small muted">
          {b.kind === 'original' ? 'оригинал' : b.level} · глав: {b.chapters.length}{b.narrator ? ' · 🎙' : ''}
        </span>
        {#if progress(b)}<span class="small stat">{progress(b)}</span>{/if}
      </a>
    {/each}
  </div>
</div>

<style>
  .back { font-size: 1.4rem; text-decoration: none; color: inherit; padding: 0 0.3rem; }
  .continue { display: flex; flex-direction: column; gap: 0.15rem; text-decoration: none; color: inherit; background: var(--primary-soft); }
  .label { font-weight: 600; }
  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(210px, 1fr)); gap: 0.6rem; }
  .book { display: flex; flex-direction: column; gap: 0.2rem; text-decoration: none; color: inherit; }
  .book:hover, .continue:hover { border-color: var(--primary); }
  .stat { color: var(--primary); font-weight: 600; }
</style>
