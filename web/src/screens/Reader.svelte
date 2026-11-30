<script lang="ts">
  import { onDestroy, tick } from 'svelte'
  import { say } from '../lib/audio'
  import { isWord, sentencesOf, computeSpaces, type Sentence, type Token } from '../lib/books'
  import { reader, SPEEDS } from '../lib/reader.svelte'
  import { fromGlossary, saveCard } from '../lib/learn'
  import { progress } from '../lib/progress.svelte'
  import ChapterQuiz from '../components/ChapterQuiz.svelte'
  import WordPanel from '../components/WordPanel.svelte'
  import ThemeToggle from '../components/ThemeToggle.svelte'

  let { id }: { id: string } = $props()

  type Tab = 'text' | 'phrases' | 'glossary' | 'quiz'
  let tab: Tab = $state('text')
  let showRu = $state(localStorage.getItem('lectura.showRu') === '1')
  let picked: { token: Token; sentence: Sentence; index: number } | null = $state(null)
  let textEl: HTMLElement | undefined = $state()

  $effect(() => void reader.open(id))
  $effect(() => localStorage.setItem('lectura.showRu', showRu ? '1' : '0'))
  onDestroy(() => reader.stop())

  const book = $derived(reader.book)
  const ch = $derived(book?.chapters[reader.chapter])
  /** Paragraphs with each sentence's index in the chapter (the audio and the position count by it). */
  const paragraphs = $derived.by(() => {
    if (!ch) return []
    let n = 0
    return ch.paragraphs.map((p) => p.sentences.map((s) => ({ s, i: n++, spaces: computeSpaces(s.tokens) })))
  })
  const current = $derived(ch ? sentencesOf(ch)[reader.sentence] : undefined)

  // Keep the sentence being read in view.
  $effect(() => {
    const i = reader.sentence
    if (!reader.playing || tab !== 'text') return
    void tick().then(() =>
      textEl?.querySelector(`[data-s="${i}"]`)?.scrollIntoView({ block: 'center', behavior: 'smooth' }),
    )
  })

  function chapter(c: number) {
    picked = null
    reader.setChapter(c)
    window.scrollTo(0, 0)
  }

  function key(e: KeyboardEvent) {
    const el = e.target as HTMLElement
    if (el.closest('input, textarea, select')) return
    if (e.code === 'Space') {
      e.preventDefault()
      reader.toggle()
    } else if (e.key === 'ArrowRight') {
      reader.goTo(reader.sentence + 1)
    } else if (e.key === 'ArrowLeft') {
      reader.goTo(reader.sentence - 1)
    } else if (e.key === 'Escape') {
      picked = null
    }
  }
</script>

<svelte:window onkeydown={key} />

<div class="reader">
  <header>
    <div class="row bar">
      <a class="back" href="#/library" title="Библиотека">←</a>
      <div class="grow title">
        <span class="name">{book?.title ?? ''}</span>
        {#if book}<span class="small muted">{book.author ? `${book.author} · ` : ''}{book.level}</span>{/if}
      </div>
      {#if book}
        <select value={reader.chapter} onchange={(e) => chapter(+(e.currentTarget as HTMLSelectElement).value)}>
          {#each book.chapters as c, i (i)}<option value={i}>{i + 1}. {c.title}</option>{/each}
        </select>
      {/if}
      <ThemeToggle />
    </div>
    {#if ch}
      <div class="row tabs">
        <button class="ghost" class:on={tab === 'text'} onclick={() => (tab = 'text')}>Текст</button>
        {#if ch.phrases?.length}<button class="ghost" class:on={tab === 'phrases'} onclick={() => (tab = 'phrases')}>Фразы</button>{/if}
        {#if ch.glossary?.length}<button class="ghost" class:on={tab === 'glossary'} onclick={() => (tab = 'glossary')}>Словарик</button>{/if}
        {#if ch.questions?.length || ch.replies?.length}<button class="ghost" class:on={tab === 'quiz'} onclick={() => (tab = 'quiz')}>Вопросы</button>{/if}
        <span class="grow"></span>
        {#if tab === 'text'}<label class="row small"><input type="checkbox" bind:checked={showRu} /> перевод под предложениями</label>{/if}
      </div>
    {/if}
  </header>

  <main class="body">
    {#if reader.loading}
      <p class="row"><span class="spinner"></span></p>
    {:else if reader.error}
      <p class="error">{reader.error}</p>
    {:else if ch}
      <div class="column">
        <h2 class="chapter">{ch.title}{#if ch.titleRu}<span class="muted small"> · {ch.titleRu}</span>{/if}</h2>
        {#if tab === 'text'}
          <article bind:this={textEl}>
            {#each paragraphs as para, pi (pi)}
              <p class="para">
                {#each para as { s, i, spaces } (i)}
                  <span class="sentence" class:current={i === reader.sentence} data-s={i}>
                    {#each s.tokens as t, k (k)}{spaces[k] ? ' ' : ''}{#if isWord(t)}<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions --><span
                          class="w"
                          class:picked={picked?.token === t}
                          class:rare={!!t.r}
                          onclick={() => (picked = { token: t, sentence: s, index: i })}>{t.t}</span>{:else}{t.t}{/if}{/each}
                    {#if showRu && s.ru}<span class="ru">{s.ru}</span>{/if}
                  </span>
                {' '}{/each}
              </p>
            {/each}
          </article>
          <div class="row chapters">
            <button disabled={reader.chapter === 0} onclick={() => chapter(reader.chapter - 1)}>← Предыдущая глава</button>
            <span class="grow"></span>
            {#if book && reader.chapter + 1 < book.chapters.length}
              <button class="primary" onclick={() => chapter(reader.chapter + 1)}>Следующая глава →</button>
            {/if}
          </div>
        {:else if tab === 'phrases'}
          <p class="small muted">Разговорные фразы этой главы — их стоит уметь сказать.</p>
          {#each ch.phrases ?? [] as p (p.es)}
            <div class="card item">
              <div class="row"><span class="grow es">{p.es}</span><button class="ghost small" onclick={() => say(p.es)}>🔊</button></div>
              <span>{p.ru}</span>
              {#if p.note}<span class="small muted">{p.note}</span>{/if}
            </div>
          {/each}
        {:else if tab === 'glossary'}
          {@const canSave = progress.loaded && !progress.empty}
          {@const fresh = (ch.glossary ?? []).filter((g) => !progress.has(g.l))}
          <div class="row">
            <p class="small muted grow">Слова главы выше начального уровня.</p>
            {#if canSave && book && fresh.length}
              <button class="small" onclick={() => fresh.forEach((g) => saveCard(fromGlossary(book, g, ch)))}>＋ Учить все ({fresh.length})</button>
            {/if}
          </div>
          {#each ch.glossary ?? [] as g (g.l)}
            <div class="row gloss">
              <button class="ghost small" onclick={() => say(g.form || g.l)}>🔊</button>
              <span class="grow"><span class="es">{g.l}</span>{g.form && g.form !== g.l ? ` (${g.form})` : ''} — {g.ru}{#if g.note}<span class="small muted"> · {g.note}</span>{/if}</span>
              {#if canSave && book}
                {#if progress.has(g.l)}<span class="small saved">✓</span>
                {:else}
                  <button class="ghost small" onclick={() => saveCard(fromGlossary(book, g, ch))}>＋ Учить</button>
                  <button class="ghost small" onclick={() => saveCard(fromGlossary(book, g, ch), true)}>Знаю</button>
                {/if}
              {/if}
            </div>
          {/each}
        {:else}
          <ChapterQuiz chapter={ch} />
        {/if}
      </div>
      {#if picked && book && tab === 'text'}
        <aside>
          <WordPanel {book} token={picked.token} sentence={picked.sentence} index={picked.index} onclose={() => (picked = null)} />
          <button class="small" onclick={() => { reader.goTo(picked!.index); reader.play() }}>▶ Читать отсюда</button>
        </aside>
      {/if}
    {/if}
  </main>

  {#if ch && tab === 'text'}
    <footer>
      <div class="row player">
        <button class="ghost" title="Предыдущее предложение (←)" onclick={() => reader.goTo(reader.sentence - 1)}>⏮</button>
        <button class="primary play" title="Читать / пауза (пробел)" onclick={() => reader.toggle()}>{reader.playing ? '⏸' : '▶'}</button>
        <button class="ghost" title="Следующее предложение (→)" onclick={() => reader.goTo(reader.sentence + 1)}>⏭</button>
        <div class="grow now small">
          {#if current?.ru}<span class="muted">{current.ru}</span>{/if}
        </div>
        <span class="small muted">{reader.sentence + 1} / {sentencesOf(ch).length}</span>
        <select value={reader.speed} onchange={(e) => reader.setSpeed(+(e.currentTarget as HTMLSelectElement).value)} title="Скорость">
          {#each SPEEDS as v (v)}<option value={v}>{v}×</option>{/each}
        </select>
        {#if book && book.voiced.includes(`${reader.chapter}_${reader.sentence}`)}<span title="Читает диктор">🎙</span>{/if}
      </div>
    </footer>
  {/if}
</div>

<style>
  .reader { min-height: 100vh; display: flex; flex-direction: column; }
  header { position: sticky; top: 0; z-index: 5; background: var(--surface); border-bottom: 1px solid var(--border); }
  .bar, .tabs, .player { max-width: 1100px; margin: 0 auto; width: 100%; padding: 0.4rem 1rem; }
  .tabs { padding-top: 0; gap: 0.2rem; }
  .tabs .on { background: var(--surface-2); font-weight: 600; }
  .back { font-size: 1.4rem; text-decoration: none; color: inherit; padding: 0 0.3rem; }
  .title { display: flex; flex-direction: column; }
  .name { font-weight: 600; }
  select { font: inherit; padding: 0.3rem 0.4rem; border-radius: 8px; border: 1px solid var(--border); background: var(--surface); color: inherit; max-width: 16rem; }
  .body { flex: 1; max-width: 1100px; margin: 0 auto; width: 100%; padding: 1.2rem 1rem 6rem; display: flex; gap: 1.5rem; align-items: flex-start; }
  .column { flex: 1; min-width: 0; max-width: 680px; display: flex; flex-direction: column; gap: 0.7rem; }
  .chapter { font-family: Georgia, 'Iowan Old Style', serif; font-size: 1.4rem; }
  article { font-family: Georgia, 'Iowan Old Style', serif; font-size: 1.2rem; line-height: 1.75; }
  .para { margin: 0 0 1rem; }
  .sentence { border-radius: 4px; transition: background 0.15s; }
  .sentence.current { background: var(--review-soft); box-shadow: 0 0 0 3px var(--review-soft); }
  .w { cursor: pointer; border-radius: 3px; }
  .w:hover { background: var(--primary-soft); }
  .w.picked { background: var(--primary); color: var(--primary-text); }
  .w.rare { text-decoration: underline dotted var(--muted); }
  .ru { display: block; font-family: -apple-system, system-ui, sans-serif; font-size: 0.85rem; color: var(--muted); line-height: 1.4; margin: 0.1rem 0 0.4rem; }
  aside { position: sticky; top: 7rem; width: 320px; flex: none; display: flex; flex-direction: column; gap: 0.5rem; }
  .chapters { margin-top: 1rem; }
  .item { display: flex; flex-direction: column; gap: 0.2rem; }
  .gloss { align-items: flex-start; }
  .saved { color: var(--good); font-weight: 700; padding: 0.2rem 0.5rem; }
  footer { position: fixed; bottom: 0; left: 0; right: 0; background: var(--surface); border-top: 1px solid var(--border); }
  .play { width: 2.6rem; height: 2.6rem; border-radius: 50%; padding: 0; }
  .now { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  @media (max-width: 860px) {
    .body { flex-direction: column; }
    aside { position: fixed; left: 0.6rem; right: 0.6rem; bottom: 4.2rem; top: auto; width: auto; z-index: 6; }
  }
</style>
