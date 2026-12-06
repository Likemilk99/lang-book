<script lang="ts">
  // «Грамматика»: the topics by level with their progress (ui/grammar/GrammarListScreen.kt). The progress is the
  // phone's (its snapshot) with the web's own sessions on top.
  import { onMount } from 'svelte'
  import { progress } from '../lib/progress.svelte'
  import { settings } from '../lib/settings.svelte'
  import { GRAMMAR_LEVELS, MASTERED_STAGE, isDue, nextTopic, topicStatus, type LevelIndex } from '../lib/grammar'
  import { grammarIndex } from '../lib/grammarData'
  import SyncStatus from '../components/SyncStatus.svelte'
  import StageDots from '../components/grammar/StageDots.svelte'

  let levels: LevelIndex[] = $state([])
  let error = $state('')
  const now = Date.now()

  onMount(async () => {
    void progress.load()
    try {
      levels = await grammarIndex()
    } catch (e) {
      error = e instanceof Error ? e.message : String(e)
    }
  })

  const current = $derived(levels.find((l) => l.level === settings.grammarLevel) ?? levels[0])
  const stats = $derived.by(() => {
    const ps = (current?.topics ?? []).map((t) => progress.grammar.get(t.id))
    const attempts = ps.reduce((s, p) => s + (p?.attempts ?? 0), 0)
    const correct = ps.reduce((s, p) => s + (p?.correct ?? 0), 0)
    return {
      total: ps.length,
      mastered: ps.filter((p) => p && p.stage >= MASTERED_STAGE).length,
      started: ps.filter((p) => (p?.sessions ?? 0) > 0).length,
      accuracy: attempts > 0 ? Math.trunc((correct * 100) / attempts) : null,
      due: ps.filter((p) => isDue(p, now)).length,
    }
  })
  const next = $derived(levels.length ? nextTopic(levels, progress.grammar, now) : null)
  const dueByLevel = $derived(
    new Map(levels.map((l) => [l.level, l.topics.filter((t) => isDue(progress.grammar.get(t.id), now)).length])),
  )
</script>

<div class="page">
  <header class="row">
    <a class="back" href="#/">←</a>
    <h1 class="grow">Грамматика</h1>
  </header>
  <SyncStatus />

  {#if error}<p class="error">{error}</p>{/if}
  {#if !levels.length && !error}<p class="row"><span class="spinner"></span></p>{/if}

  {#if next}
    <a class="card next" href="#/grammar/{encodeURIComponent(next.topic.id)}">
      <span class="small label">{next.review ? 'Пора повторить' : 'Следующая тема'}</span>
      <h2>{next.topic.title}</h2>
      <span class="small muted">{next.level}{next.topic.titleEs ? ` · ${next.topic.titleEs}` : ''}</span>
    </a>
  {/if}

  {#if levels.length}
    <div class="wrap">
      {#each GRAMMAR_LEVELS.filter((l) => levels.some((x) => x.level === l)) as l (l)}
        <button class="chip lv" class:on={current?.level === l} onclick={() => (settings.grammarLevel = l)}>
          {l}{dueByLevel.get(l) ? ` · ${dueByLevel.get(l)}` : ''}
        </button>
      {/each}
    </div>
  {/if}

  {#if current}
    <div class="card head">
      <h2>Уровень {current.level}</h2>
      <span>Освоено тем: {stats.mastered} из {stats.total}</span>
      <span>Начато: {stats.started}</span>
      <span>Средняя точность: {stats.accuracy === null ? '—' : `${stats.accuracy}%`}</span>
      <span class:warn={stats.due > 0}>Пора повторить: {stats.due}</span>
    </div>

    {#if !current.topics.length}<p class="muted">На уровне {current.level} пока нет тем</p>{/if}

    <div class="topics">
      {#each current.topics as t (t.id)}
        {@const p = progress.grammar.get(t.id)}
        {@const st = topicStatus(p, now)}
        <a class="card topic" href="#/grammar/{encodeURIComponent(t.id)}">
          <div class="row">
            <h3 class="grow">{t.title}</h3>
            <span class="status {st}">
              {#if st === 'new'}Не начато
              {:else if st === 'due'}Пора повторить
              {:else if st === 'mastered'}Освоено ✓
              {:else}Учу <StageDots stage={p?.stage ?? 0} max={MASTERED_STAGE} />{/if}
            </span>
          </div>
          {#if t.titleEs}<span class="small muted es-title">{t.titleEs}</span>{/if}
          <span class="small">{t.summary}</span>
          {#if p && p.sessions > 0}<span class="small muted">последний: {p.lastPct}%</span>{/if}
        </a>
      {/each}
    </div>
  {/if}
</div>

<style>
  .back { font-size: 1.4rem; text-decoration: none; color: inherit; padding: 0 0.3rem; }
  .next { display: flex; flex-direction: column; gap: 0.15rem; text-decoration: none; color: inherit; background: var(--primary-soft); }
  .next:hover, .topic:hover { border-color: var(--primary); }
  .label { font-weight: 600; }
  .lv { flex-direction: row; }
  .head { display: flex; flex-direction: column; gap: 0.15rem; }
  .head h2 { margin-bottom: 0.2rem; }
  .warn { color: var(--warn); font-weight: 600; }
  .topics { display: flex; flex-direction: column; gap: 0.5rem; }
  .topic { display: flex; flex-direction: column; gap: 0.2rem; text-decoration: none; color: inherit; }
  .es-title { font-style: italic; }
  .status { font-size: 0.8rem; white-space: nowrap; border-radius: 999px; padding: 0.1rem 0.55rem; background: var(--surface-2); color: var(--muted); }
  .status.due { background: var(--review-soft); color: var(--warn); font-weight: 600; }
  .status.mastered { background: var(--good-soft); color: var(--good); font-weight: 600; }
  .status.learning { color: var(--primary); }
</style>
