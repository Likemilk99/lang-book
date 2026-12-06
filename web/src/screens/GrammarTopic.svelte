<script lang="ts">
  // A grammar topic: the theory, examples, common mistakes, related topics and the learner's progress
  // (ui/grammar/GrammarTopicContent.kt). «Практиковать» opens the practice session.
  import { onDestroy, onMount } from 'svelte'
  import { ApiError } from '../lib/api.svelte'
  import { progress } from '../lib/progress.svelte'
  import {
    MASTERED_STAGE, MAX_STAGE, SESSION_SIZE, accuracy, isDue, isMastered, isUsable, plural, reviewDateText,
    topicStatus, type GrammarTopic as Topic, type TopicCard,
  } from '../lib/grammar'
  import { speakOnce, stopSpeech } from '../lib/grammarSpeech'
  import { grammarIndex, grammarTopic } from '../lib/grammarData'
  import Rich from '../components/grammar/Rich.svelte'
  import GrammarTable from '../components/grammar/GrammarTable.svelte'
  import StageDots from '../components/grammar/StageDots.svelte'

  let { id }: { id: string } = $props()

  let topic = $state<Topic | null>(null)
  let all: Map<string, TopicCard> = $state(new Map())
  let error = $state('')
  const now = Date.now()

  onMount(async () => {
    void progress.load()
    try {
      const [t, levels] = await Promise.all([grammarTopic(id), grammarIndex()])
      topic = t
      all = new Map(levels.flatMap((l) => l.topics).map((x) => [x.id, x]))
    } catch (e) {
      error = e instanceof ApiError && e.status === 404 ? 'Тема не найдена' : e instanceof Error ? e.message : String(e)
    }
  })
  onDestroy(stopSpeech)

  const p = $derived(progress.grammar.get(id))
  const bank = $derived(topic?.exercises?.filter(isUsable).length ?? 0)
  const n = $derived(Math.min(SESSION_SIZE, bank))
  const related = $derived((topic?.related ?? []).map((r) => all.get(r)).filter((x): x is TopicCard => !!x))
  const status = $derived(topicStatus(p, now))
  const pctClass = (pct: number) => (pct >= 80 ? 'good' : pct >= 60 ? 'warn' : 'bad')
  const href = (tid: string) => `#/grammar/${encodeURIComponent(tid)}`
</script>

<div class="page">
  <header class="row">
    <a class="back" href="#/grammar">←</a>
    <h1 class="grow title">{topic?.title ?? 'Тема'}</h1>
  </header>

  {#if error}<p class="error">{error}</p>{/if}
  {#if !topic && !error}<p class="row"><span class="spinner"></span></p>{/if}

  {#if topic}
    <div>
      {#if topic.titleEs}<p class="es-title">{topic.titleEs}</p>{/if}
      <p class="small muted">Уровень {topic.level}</p>
    </div>
    <div class="card summary"><Rich text={topic.summary} /></div>

    <div class="card stats">
      <div class="row">
        <h3 class="grow">Ваш прогресс</h3>
        <span class="status {status}">
          {#if status === 'new'}Не начато{:else if status === 'due'}Пора повторить{:else if status === 'mastered'}Освоено ✓{:else}Учу{/if}
        </span>
      </div>
      {#if !p || p.sessions === 0}
        <span class="small muted">Вы ещё не практиковали эту тему. Прочитайте объяснение и нажмите «Практиковать».</span>
      {:else}
        <span>Сессий: {p.sessions} · точность {accuracy(p) ?? 0}% ({p.correct} из {p.attempts})</span>
        <span>Последний результат: <b class={pctClass(p.lastPct)}>{p.lastPct}%</b> · лучший: <b class={pctClass(p.bestPct)}>{p.bestPct}%</b></span>
        <span class="row">Ступень {p.stage} из {MAX_STAGE} <StageDots stage={p.stage} /></span>
        <span class="small muted">
          {isMastered(p) ? 'Тема освоена — повторяйте по расписанию' : `До освоения: ступень ${MASTERED_STAGE} (сессии от 80%)`}
        </span>
        <span class:due={isDue(p, now)}>Следующее повторение: {reviewDateText(p.due, now)}</span>
      {/if}
    </div>

    {#each topic.sections as s, i (i)}
      <section>
        {#if s.title}<h2>{s.title}</h2>{/if}
        {#if s.text}<Rich text={s.text} paras />{/if}
        {#if s.table?.length}<GrammarTable rows={s.table} />{/if}
      </section>
    {/each}

    {#if topic.examples?.length}
      <h2 class="divider">Примеры</h2>
      {#each topic.examples as ex, i (i)}
        <button class="card example" onclick={() => speakOnce(ex.es)}>
          <span class="grow">
            <span class="es">{ex.es}</span><br />
            <span>{ex.ru}</span>
            {#if ex.note}<br /><span class="small muted note"><Rich text={ex.note} /></span>{/if}
          </span>
          <span class="speak" title="Произнести">🔊</span>
        </button>
      {/each}
    {/if}

    {#if topic.mistakes?.length}
      <h2 class="divider">Типичные ошибки</h2>
      {#each topic.mistakes as m, i (i)}
        <div class="card mistake">
          <span class="wrong">✗ {m.wrong}</span>
          <span class="right">✓ {m.right}</span>
          {#if m.why}<span class="small"><Rich text={m.why} /></span>{/if}
        </div>
      {/each}
    {/if}

    {#if related.length}
      <h2 class="divider">Связанные темы</h2>
      <div class="wrap">
        {#each related as r (r.id)}<a class="chip" href={href(r.id)}>{r.title}</a>{/each}
      </div>
    {/if}

    <div class="bottom">
      {#if bank}
        <a class="button primary big" href="{href(id)}/practice" onclick={stopSpeech}>
          Практиковать ({n} {plural(n, 'упражнение', 'упражнения', 'упражнений')})
        </a>
      {:else}
        <button class="big" disabled>Упражнений пока нет</button>
      {/if}
    </div>
  {/if}
</div>

<style>
  .back { font-size: 1.4rem; text-decoration: none; color: inherit; padding: 0 0.3rem; }
  .title { font-size: 1.3rem; }
  .es-title { color: var(--primary); font-style: italic; font-weight: 600; }
  .summary { background: var(--primary-soft); }
  .stats { display: flex; flex-direction: column; gap: 0.2rem; }
  .due { color: var(--warn); font-weight: 600; }
  .good { color: var(--good); } .warn { color: var(--warn); } .bad { color: var(--danger); }
  section { display: flex; flex-direction: column; gap: 0.6rem; }
  .divider { border-top: 1px solid var(--border); padding-top: 0.8rem; }
  .example { display: flex; gap: 0.6rem; align-items: center; text-align: left; width: 100%; }
  .note { font-style: italic; }
  .speak { font-size: 1.2rem; }
  .mistake { display: flex; flex-direction: column; gap: 0.15rem; }
  .wrong { color: var(--danger); text-decoration: line-through; font-weight: 600; }
  .right { color: var(--good); font-weight: 600; }
  a.chip { text-decoration: none; color: inherit; }
  a.chip:hover { border-color: var(--primary); }
  .status { font-size: 0.8rem; border-radius: 999px; padding: 0.1rem 0.55rem; background: var(--surface-2); color: var(--muted); }
  .status.due { background: var(--review-soft); color: var(--warn); font-weight: 600; }
  .status.mastered { background: var(--good-soft); color: var(--good); font-weight: 600; }
  .status.learning { color: var(--primary); }
  .bottom { position: sticky; bottom: 0; padding: 0.6rem 0; background: linear-gradient(transparent, var(--bg) 30%); }
  .button { display: block; text-align: center; text-decoration: none; border-radius: 10px; padding: 0.8rem 1rem; font-size: 1.05rem; }
  .button.primary { background: var(--primary); color: var(--primary-text); font-weight: 600; }
  .bottom button { width: 100%; }
</style>
