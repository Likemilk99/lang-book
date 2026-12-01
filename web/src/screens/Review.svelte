<script lang="ts">
  // «Повторение» in the browser: the phone's cards (its last snapshot + the web's own answers), the same session
  // as on the phone. Answers go to the phone at its next sync (docs/progress-sync.md).
  import { onDestroy, onMount } from 'svelte'
  import { progress } from '../lib/progress.svelte'
  import { accepts, session, type Items, type Mode } from '../lib/session.svelte'
  import type { Direction } from '../lib/exercises'
  import { MIN_WORDS, eligible } from '../lib/pairs'
  import Exercise from '../components/review/Exercise.svelte'
  import SyncStatus from '../components/SyncStatus.svelte'

  let error = $state('')
  let now = $state(Date.now())

  onMount(async () => {
    await progress.load()
    try {
      await session.loadPool()
    } catch (e) {
      error = e instanceof Error ? e.message : String(e)
    }
    now = Date.now()
  })
  onDestroy(() => session.stop())

  const due = $derived(progress.loaded ? progress.due(now).filter((c) => accepts(session.settings.items, c)) : [])
  const pairsReady = $derived(progress.loaded && eligible(progress.list()).length >= MIN_WORDS)
  const dueAll = $derived(progress.loaded ? progress.due(now) : [])
  const done = $derived(session.started && !session.current)
  const right = $derived(session.results.filter((r) => r.ok).length)
  const total = $derived(session.results.length + session.remaining)

  const MODES: [Mode, string][] = [['mixed', 'Смешанные упражнения (рекомендуется)'], ['cards', 'Только карточки']]
  const ITEMS: [Items, string][] = [['all', 'Всё'], ['words', 'Слова'], ['phrases', 'Фразы']]
  const DIRS: [Direction, string][] = [['es_ru', 'Испанский → русский'], ['ru_es', 'Русский → испанский'], ['mixed', 'Вперемешку']]

  function again() {
    now = Date.now()
    if (progress.due(now).some((c) => accepts(session.settings.items, c))) session.start()
    else session.stop()
  }

  function key(e: KeyboardEvent) {
    if ((e.target as HTMLElement).closest('input, textarea')) return
    if (e.key === 'Enter' && session.answer) {
      e.preventDefault()
      session.next()
    }
  }
</script>

<svelte:window onkeydown={key} />

<div class="page">
  <header class="row">
    {#if session.started}
      <button class="ghost back" title="Закончить подход" onclick={() => { session.stop(); now = Date.now() }}>←</button>
    {:else}
      <a class="back" href="#/">←</a>
    {/if}
    <div class="grow">
      <h1>{session.practice ? 'Практика' : 'Повторение'}</h1>
      {#if session.started && !done}<span class="small muted">осталось {session.remaining}</span>{/if}
    </div>
  </header>

  {#if session.started && !done}
    <div class="bar"><div style:width="{total ? (session.results.length / total) * 100 : 0}%"></div></div>
    {#if session.current}
      {#key session.current.id}<Exercise ex={session.current.ex} />{/key}
    {/if}
  {:else if done}
    <h2>Подход закончен 🎉</h2>
    <p>Верно: {right} из {session.results.length}</p>
    {#if !session.practice && due.length}
      <p class="muted">Ещё ждут повторения: {due.length}</p>
      <button class="primary big" onclick={again}>Ещё подход</button>
    {:else if !session.practice}
      <p class="muted">Всё, что было пора повторить, повторено.</p>
    {/if}
    {#if session.practiceCount() > 0}
      <button class="big" onclick={() => session.startPractice()}>Дополнительная практика ({session.practiceCount()})</button>
    {/if}
    {#if pairsReady}<a class="pairs" href="#/pairs">⏱ Пары на время</a>{/if}
    <button class="ghost" onclick={() => { session.stop(); now = Date.now() }}>К настройкам</button>
    <SyncStatus />
  {:else}
    <SyncStatus />
    {#if error}<p class="error">{error}</p>{/if}
    {#if !progress.loaded}
      <p class="row"><span class="spinner"></span></p>
    {:else if progress.empty}
      <div class="card">
        <p>Здесь будут ваши карточки с телефона. Телефон ещё не присылал свои данные этому серверу.</p>
        <p class="small muted">
          Откройте Lectura на телефоне дома, в той же сети Wi-Fi, что и этот компьютер (нужна версия приложения с
          синхронизацией). Телефон пришлёт данные сам — потом обновите эту страницу.
        </p>
      </div>
    {:else}
      <div class="card summary">
        <h2>Пора повторить: {due.length}</h2>
        <span class="small muted">всего карточек {progress.cards.size}{dueAll.length !== due.length ? ` · к повторению всего ${dueAll.length}` : ''}</span>
        <div class="wrap">
          {#each ITEMS as [v, t] (v)}
            <button class="chip" class:on={session.settings.items === v} onclick={() => { session.settings.items = v; session.saveSettings() }}>{t}</button>
          {/each}
        </div>
        <button class="primary big" disabled={!due.length} onclick={() => session.start()}>
          {due.length ? `Начать (${Math.min(due.length, 20)})` : 'Сейчас повторять нечего'}
        </button>
        {#if session.practiceCount() > 0}
          <button onclick={() => session.startPractice()}>Дополнительная практика ({session.practiceCount()})</button>
        {/if}
        {#if pairsReady}<a class="pairs" href="#/pairs">⏱ Пары на время</a>{/if}
      </div>

      <details>
        <summary>Настройки</summary>
        <section>
          <h3>Упражнения</h3>
          {#each MODES as [v, t] (v)}<label class="row"><input type="radio" name="mode" checked={session.settings.mode === v} onchange={() => { session.settings.mode = v; session.saveSettings() }} /> {t}</label>{/each}
          <h3>Карточки</h3>
          {#each DIRS as [v, t] (v)}<label class="row"><input type="radio" name="dir" checked={session.settings.direction === v} onchange={() => { session.settings.direction = v; session.saveSettings() }} /> {t}</label>{/each}
          <h3>Озвучка</h3>
          <label class="row"><input type="checkbox" bind:checked={session.settings.autoWord} onchange={() => session.saveSettings()} /> Читать слово</label>
          <label class="row"><input type="checkbox" bind:checked={session.settings.autoExample} onchange={() => session.saveSettings()} /> Читать пример</label>
          {#if !session.speech}<p class="small muted">Этот браузер не распознаёт речь — упражнений «скажите вслух» не будет. Откройте страницу в Safari.</p>{/if}
        </section>
      </details>
    {/if}
  {/if}
</div>

<style>
  .back { font-size: 1.4rem; text-decoration: none; color: inherit; padding: 0 0.3rem; }
  .big { padding: 0.8rem 1rem; font-size: 1.05rem; }
  .bar { height: 6px; background: var(--surface-2); border-radius: 3px; overflow: hidden; }
  .bar div { height: 100%; background: var(--primary); transition: width 0.3s; }
  .summary { display: flex; flex-direction: column; gap: 0.6rem; }
  details { padding: 0.2rem 0; }
  summary { cursor: pointer; font-weight: 600; }
  .pairs {
    display: block; text-align: center; padding: 0.5rem 1rem; border: 1px solid var(--border); border-radius: var(--radius);
    color: inherit; text-decoration: none; background: var(--surface);
  }
  .pairs:hover { border-color: var(--primary); }
  section { display: flex; flex-direction: column; gap: 0.35rem; padding-top: 0.5rem; }
</style>
