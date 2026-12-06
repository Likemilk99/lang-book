<script lang="ts">
  // A practice session on a topic (ui/grammar/GrammarPracticeVm.kt + GrammarPracticeContent.kt): 10 exercises picked
  // for the learner's words, then the result. The session goes to the phone as one `grammar` op
  // (docs/progress-sync.md) — only to a phone whose app applies it (progress.grammarSyncs).
  import { onDestroy, onMount } from 'svelte'
  import { progress } from '../lib/progress.svelte'
  import { settings } from '../lib/settings.svelte'
  import {
    MAX_STAGE, fullSentence, isMastered, pick, recentSet, reviewDateText, sessionResult,
    vocabIndex, type GrammarProgress, type GrammarTopic, type ItemResult, type PracticeItem, type Verdict,
  } from '../lib/grammar'
  import { speakOnce, stopSpeech } from '../lib/grammarSpeech'
  import { grammarTopic } from '../lib/grammarData'
  import GrammarExerciseView from '../components/grammar/GrammarExerciseView.svelte'
  import Rich from '../components/grammar/Rich.svelte'
  import StageDots from '../components/grammar/StageDots.svelte'

  let { id }: { id: string } = $props()

  let loading = $state(true)
  let error = $state('')
  let topic = $state<GrammarTopic | null>(null)
  let items: PracticeItem[] = $state([])
  let pos = $state(0)
  let current = $state<ItemResult | null>(null)
  let results: ItemResult[] = $state([])
  let finished = $state(false)
  let before: GrammarProgress | undefined = $state()
  let after: GrammarProgress | undefined = $state()
  /** The session went to the phone (false — the phone can't take it yet; shown, not kept). */
  let saved = $state(false)
  let recorded = false

  const topicHref = $derived(`#/grammar/${encodeURIComponent(id)}`)

  onMount(start)
  onDestroy(stopSpeech)

  async function start() {
    loading = true
    error = ''
    try {
      const [t] = await Promise.all([grammarTopic(id), progress.loaded ? Promise.resolve() : progress.load()])
      topic = t
      before = progress.grammar.get(id)
      items = pick(id, t.exercises ?? [], vocabIndex(progress.list()), recentSet(before))
    } catch (e) {
      error = e instanceof Error ? e.message : String(e)
    }
    pos = 0
    current = null
    results = []
    finished = false
    after = undefined
    saved = false
    recorded = false
    loading = false
  }

  function answer(verdict: Verdict, given: string) {
    const item = items[pos]
    if (!item || current) return
    current = { item, verdict, given }
    results = [...results, current]
  }

  function next() {
    stopSpeech()
    if (!current) return
    if (pos + 1 < items.length) {
      pos++
      current = null
    } else finish()
  }

  function finish() {
    if (recorded || !topic) return
    recorded = true
    finished = true
    const right = results.filter((r) => r.verdict !== 'wrong').length
    const total = results.length
    const shown = results.map((r) => r.item.id)
    before = progress.grammar.get(id)
    if (progress.grammarSyncs) {
      progress.send({ kind: 'grammar', topic: id, level: topic.level, right, total, shown })
      after = progress.grammar.get(id)
      saved = true
    } else {
      after = sessionResult(before, id, topic.level, right, total, shown, Date.now())
    }
  }

  function toggleSpeak() {
    settings.grammarAutoSpeak = !settings.grammarAutoSpeak
    if (!settings.grammarAutoSpeak) stopSpeech()
  }

  function key(e: KeyboardEvent) {
    if (e.key === 'Enter' && current && !finished) {
      e.preventDefault()
      next()
    }
  }

  const right = $derived(results.filter((r) => r.verdict !== 'wrong').length)
  const pct = $derived(results.length ? Math.trunc((right * 100) / results.length) : 0)
  const mistakes = $derived(results.filter((r) => r.verdict === 'wrong'))
  const accentSlips = $derived(results.filter((r) => r.verdict === 'accent'))
  const pctClass = (p: number) => (p >= 80 ? 'good' : p >= 60 ? 'warn' : 'bad')
  const unsavedWhy = $derived(
    progress.empty
      ? 'Телефон ещё не присылал свои данные на этот Mac — результат не сохранён.'
      : 'На телефоне старая версия Lectura: результат не сохранён. Обновите приложение — и практика из браузера будет попадать на телефон.',
  )
</script>

<svelte:window onkeydown={key} />

<div class="page">
  <header class="row">
    <a class="back" href={topicHref} title="К теме" onclick={stopSpeech}>✕</a>
    <div class="grow">
      <h1 class="title">{topic?.title ?? 'Практика'}</h1>
      {#if !finished && items.length}<span class="small muted">Упражнение {pos + 1} из {items.length}</span>{/if}
    </div>
    <button class="ghost" title={settings.grammarAutoSpeak ? 'Автоозвучка включена' : 'Автоозвучка выключена'} onclick={toggleSpeak}>
      {settings.grammarAutoSpeak ? '🔊' : '🔇'}
    </button>
  </header>

  {#if error}<p class="error">{error}</p>{/if}
  {#if loading}<p class="row"><span class="spinner"></span></p>{/if}

  {#if !loading && !error && !items.length}
    <p class="muted">{topic ? 'Для этой темы пока нет упражнений' : 'Тема не найдена'}</p>
    <a href={topicHref}>К теме</a>
  {:else if !loading && !finished && items[pos]}
    <div class="bar"><div style:width="{(results.length / items.length) * 100}%"></div></div>
    {#key items[pos].id}
      <GrammarExerciseView item={items[pos]} result={current} autoSpeak={settings.grammarAutoSpeak} onanswer={answer} />
    {/key}
    {#if current}
      <button class="primary big" onclick={next}>{pos + 1 < items.length ? 'Дальше' : 'Итог'} (Enter)</button>
    {/if}
  {:else if finished}
    <div class="card score">
      <span class="big-num {pctClass(pct)}">{right} / {results.length}</span>
      <span>{pct}% правильно</span>
      <span class="small muted">
        {pct === 100 ? 'Безупречно!' : pct >= 80 ? 'Отлично — тема закрепляется' : pct >= 60 ? 'Неплохо, но стоит повторить' : 'Тема пока даётся трудно — перечитайте объяснение'}
      </span>
    </div>

    {#if after}
      {@const from = before?.stage ?? 0}
      {@const to = after.stage}
      <div class="card outcome">
        <h3>Тема</h3>
        {#if !saved}<span class="warn">{unsavedWhy}</span>{/if}
        <span class="{to > from ? 'good' : to < from ? 'bad' : ''} strong">
          {to > from ? `Ступень повышена: ${from} → ${to} ↑` : to < from ? `Ступень понижена: ${from} → ${to} ↓` : `Ступень без изменений: ${to}`}
        </span>
        <span class="row"><StageDots stage={to} /> <span class="small muted">из {MAX_STAGE}</span></span>
        {#if isMastered(after) && !isMastered(before)}<span class="good strong">Тема освоена! 🎉</span>
        {:else if !isMastered(after) && isMastered(before)}<span class="warn">Тема больше не считается освоенной — повторите её</span>{/if}
        <span>Следующее повторение: {reviewDateText(after.due)}</span>
        {#if saved}<span class="small muted">Результат уйдёт на телефон при его следующей синхронизации.</span>{/if}
      </div>
    {/if}

    {#snippet mistakeRow(r: ItemResult)}
      {@const ex = r.item.ex}
      {@const full = fullSentence(ex)}
      <button class="card mistake" onclick={() => speakOnce(full)}>
        {#if ex.type === 'transform' && ex.sentence}<span class="small muted">{ex.sentence}</span>{/if}
        <span class={r.verdict === 'accent' ? 'warn' : 'bad'} class:strike={r.verdict === 'wrong' && r.given}>
          {r.given ? `✗ ${r.given}` : '✗ (не знаю)'}
        </span>
        <span class="good strong">✓ {full} <span class="speak">🔊</span></span>
        {#if ex.ru}<span class="small">{ex.ru}</span>{/if}
        {#if ex.explain}<span class="small muted"><Rich text={ex.explain} /></span>{/if}
      </button>
    {/snippet}

    {#if mistakes.length}
      <h2>Ошибки</h2>
      {#each mistakes as r (r.item.id)}{@render mistakeRow(r)}{/each}
    {/if}
    {#if accentSlips.length}
      <h3>Засчитано, но с ударениями</h3>
      {#each accentSlips as r (r.item.id)}{@render mistakeRow(r)}{/each}
    {/if}

    <div class="row actions">
      <a class="button grow" href={topicHref}>К теме</a>
      <button class="primary grow" onclick={start}>Ещё 10</button>
    </div>
  {/if}
</div>

<style>
  .back { font-size: 1.3rem; text-decoration: none; color: inherit; padding: 0 0.3rem; }
  .title { font-size: 1.2rem; }
  .bar { height: 4px; background: var(--surface-2); border-radius: 2px; overflow: hidden; }
  .bar div { height: 100%; background: var(--primary); transition: width 0.2s; }
  .big { padding: 0.8rem 1rem; font-size: 1.05rem; }
  .score { display: flex; flex-direction: column; align-items: center; gap: 0.2rem; text-align: center; background: var(--primary-soft); }
  .big-num { font-size: 2.6rem; font-weight: 700; }
  .outcome { display: flex; flex-direction: column; gap: 0.3rem; }
  .good { color: var(--good); } .warn { color: var(--warn); } .bad { color: var(--danger); }
  .strong { font-weight: 600; }
  .strike { text-decoration: line-through; }
  .mistake { display: flex; flex-direction: column; gap: 0.15rem; text-align: left; width: 100%; }
  .speak { color: var(--primary); }
  .actions { margin-top: 0.5rem; }
  .actions > * { padding: 0.8rem 1rem; }
  .button { display: block; text-align: center; text-decoration: none; color: inherit; border: 1px solid var(--border); border-radius: 10px; background: var(--surface); }
  .button:hover { border-color: var(--primary); }
</style>
