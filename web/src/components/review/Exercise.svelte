<script lang="ts">
  // One exercise of the session (review/SessionViews.kt and the exercise views). Local state lives per task:
  // the parent re-creates this component for every new task.
  import { say } from '../../lib/audio'
  import { GRADES, type Exercise } from '../../lib/exercises'
  import { norm, same, sameLoose } from '../../lib/match'
  import { session, type Answer } from '../../lib/session.svelte'
  import { formOf, label } from '../../lib/srs'
  import SpeakCheck from './SpeakCheck.svelte'

  let { ex }: { ex: Exercise } = $props()
  const answered = $derived(session.answer !== null)
  const submit = (a: Answer) => session.submit(a)

  // flash
  let revealed = $state(false)
  function reveal() {
    if (revealed) return
    revealed = true
    session.onFlashRevealed(ex)
  }
  // choices
  let chosen: number | null = $state(null)
  // typed
  let typed = $state('')
  let input: HTMLInputElement | undefined = $state()
  $effect(() => input?.focus())
  // build
  let placed: number[] = $state([])
  let triedOnce = $state(false)
  // speaking
  let speak: SpeakCheck | undefined = $state()

  function choose(i: number, right: number) {
    if (answered) return
    chosen = i
    submit({ outcome: i === right ? 'correct' : 'wrong' })
  }

  function checkTyped() {
    if (ex.type !== 'clozeInput' || !typed.trim() || answered) return
    const c = ex.cloze
    const right = [c.answer, ex.card.word, c.before + c.answer + c.after]
    if (right.some((r) => same(typed, r))) submit({ outcome: 'correct' })
    else if (right.some((r) => sameLoose(typed, r))) submit({ outcome: 'hard', note: `Почти! Обратите внимание на ударения и ñ: «${c.answer}»` })
    else submit({ outcome: 'wrong', note: `Вы написали: «${typed.trim()}»` })
  }

  function checkBuild() {
    if (ex.type !== 'build') return
    const b = ex
    const ok = placed.map((i) => norm(b.tiles[i])).join(' ') === b.target.map(norm).join(' ')
    if (ok) submit(triedOnce ? { outcome: 'hard', note: 'Со второй попытки' } : { outcome: 'correct' })
    else if (!triedOnce) triedOnce = true
    else submit({ outcome: 'wrong' })
  }

  function key(e: KeyboardEvent) {
    if ((e.target as HTMLElement).closest('input, textarea')) return
    if (ex.type === 'flash') {
      if (!revealed && (e.code === 'Space' || e.key === 'Enter')) {
        e.preventDefault()
        reveal()
      } else if (revealed && /^[1-4]$/.test(e.key)) session.gradeFlash(GRADES[+e.key - 1].g)
    } else if (!answered && /^[1-4]$/.test(e.key)) {
      if (ex.type === 'clozeChoice' && +e.key <= ex.options.length) choose(+e.key - 1, ex.options.indexOf(ex.cloze.answer))
      else if (ex.type === 'listenChoice' && +e.key <= ex.options.length) choose(+e.key - 1, ex.options.indexOf(ex.card.ru))
      else if (ex.type === 'dialog' && +e.key <= ex.options.length) choose(+e.key - 1, ex.answer)
    } else if (!answered && e.altKey && e.code === 'Space' && ['say', 'listenRepeat', 'pattern'].includes(ex.type)) {
      e.preventDefault()
      speak?.toggle()
    }
  }
</script>

<svelte:window onkeydown={key} />

{#snippet clozeText(before: string, answer: string, after: string)}
  <p class="sentence">{before}<span class="gap" class:shown={answered}>{answered ? answer : '_____'}</span>{after}</p>
{/snippet}

{#snippet options(list: string[], right: number)}
  <div class="options">
    {#each list as o, i (i)}
      <button class:good={answered && i === right} class:bad={answered && chosen === i && i !== right} disabled={answered} onclick={() => choose(i, right)}>
        <span class="muted small">{i + 1}</span> {o}
      </button>
    {/each}
  </div>
  {#if !answered}<button class="ghost" onclick={() => submit({ outcome: 'wrong' })}>Не знаю</button>{/if}
{/snippet}

<div class="exercise">
  {#if ex.type === 'flash'}
    {@const c = ex.card}
    <button class="card flash" disabled={revealed} onclick={reveal}>
      {#if ex.spanishFront || revealed}
        <h1>{c.word}</h1>
        {#if c.sentence && c.sentence !== c.word}<p class="muted">{c.sentence}</p>{/if}
      {/if}
      {#if !ex.spanishFront || revealed}
        {#if revealed && ex.spanishFront}<hr />{/if}
        <h2>{c.ru}</h2>
        {#if revealed && c.sentenceRu && c.sentence !== c.word}<p class="small muted">{c.sentenceRu}</p>{/if}
      {/if}
      {#if !revealed}<p class="small muted">Нажмите (или пробел), чтобы перевернуть</p>{/if}
    </button>
    <div class="row">
      <button class="grow" onclick={() => session.speakEs(c.word, c.ref)}>🔊 {c.kind === 'phrase' ? 'Фраза' : 'Слово'}</button>
      {#if c.sentence && c.sentence !== c.word}<button class="grow" onclick={() => say(c.sentence)}>🔊 Пример</button>{/if}
    </div>
    {#if revealed}
      <div class="grades">
        {#each GRADES as g, i (g.g)}
          <button class="grade {g.tone}" onclick={() => session.gradeFlash(g.g)}>
            {g.title}<span class="small">{label(c, g.g)} · {i + 1}</span>
          </button>
        {/each}
      </div>
    {:else}
      <button class="primary big" onclick={reveal}>Показать ответ</button>
    {/if}
  {:else if ex.type === 'listenRepeat'}
    <p class="instruction">Послушайте и повторите вслух</p>
    <h1 class="center">{ex.card.word}</h1>
    <p class="center muted">{ex.card.ru}</p>
    <button onclick={() => session.speakEs(ex.card.word, ex.card.ref)}>🔊 Послушать</button>
    {#if !answered}<SpeakCheck bind:this={speak} expected={ex.card.word} cardRef={ex.card.ref} giveUp="Не получается" onanswer={submit} />{/if}
  {:else if ex.type === 'say'}
    <p class="instruction">{ex.card.kind === 'phrase' ? 'Скажите эту фразу по-испански' : 'Скажите по-испански'}</p>
    <h1 class="center">{ex.card.ru}</h1>
    {#if ex.card.kind !== 'phrase' && ex.card.grammar}<p class="center small muted">{ex.card.grammar}</p>{/if}
    {#if !answered}<SpeakCheck bind:this={speak} expected={ex.card.word} cardRef={ex.card.ref} onanswer={submit} />{/if}
  {:else if ex.type === 'pattern'}
    <p class="instruction">Скажите по-испански по образцу</p>
    <h1 class="center">{ex.ru}</h1>
    <div class="card pattern">
      <span class="small muted">Образец</span>
      <h2>{ex.pattern.replace('___', '____')}</h2>
      <span class="small muted">{ex.card.word} — {ex.card.ru}</span>
    </div>
    {#if !answered}<SpeakCheck bind:this={speak} expected={ex.es} cardRef={ex.card.ref} onanswer={submit} />{/if}
  {:else if ex.type === 'clozeChoice'}
    <p class="instruction">{ex.card.kind === 'phrase' ? 'Выберите пропущенную фразу' : 'Выберите пропущенное слово'}</p>
    {@render clozeText(ex.cloze.before, ex.cloze.answer, ex.cloze.after)}
    {#if ex.card.sentenceRu}<p class="center small muted">{ex.card.sentenceRu}</p>{/if}
    {@render options(ex.options, ex.options.indexOf(ex.cloze.answer))}
  {:else if ex.type === 'clozeInput'}
    <p class="instruction">{ex.card.kind === 'phrase' ? 'Впишите пропущенную фразу' : 'Впишите пропущенное слово'}</p>
    {@render clozeText(ex.cloze.before, ex.cloze.answer, ex.cloze.after)}
    <p class="center">({ex.card.ru})</p>
    {#if ex.card.sentenceRu}<p class="center small muted">{ex.card.sentenceRu}</p>{/if}
    <form class="row" onsubmit={(e) => { e.preventDefault(); checkTyped() }}>
      <input class="grow" type="text" autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="Ответ по-испански"
        bind:this={input} bind:value={typed} disabled={answered} />
      {#if !answered}<button class="primary" disabled={!typed.trim()}>Проверить</button>{/if}
    </form>
    {#if !answered}<button class="ghost" onclick={() => submit({ outcome: 'wrong' })}>Не знаю</button>{/if}
  {:else if ex.type === 'listenChoice'}
    <p class="instruction">Послушайте и выберите перевод</p>
    <button class="big" onclick={() => session.speakEs(ex.card.word, ex.card.ref)}>🔊 Послушать ещё раз</button>
    {#if answered}<h2 class="center">{ex.card.word}</h2>{/if}
    {@render options(ex.options, ex.options.indexOf(ex.card.ru))}
  {:else if ex.type === 'build'}
    {@const b = ex}
    <p class="instruction">Соберите фразу по-испански</p>
    <h2 class="center">{b.card.sentenceRu}</h2>
    <div class="card built">
      {#each placed as i (i)}<button class="tile" disabled={answered} onclick={() => (placed = placed.filter((x) => x !== i))}>{b.tiles[i]}</button>{/each}
    </div>
    <div class="wrap">
      {#each b.tiles as t, i (i)}
        <button class="tile" class:used={placed.includes(i)} disabled={placed.includes(i) || answered} onclick={() => (placed = [...placed, i])}>{t}</button>
      {/each}
    </div>
    {#if triedOnce && !answered}<p class="warn">Пока не так — попробуйте ещё раз</p>{/if}
    {#if !answered}
      <div class="row">
        <button class="ghost" disabled={!placed.length} onclick={() => (placed = [])}>Сбросить</button>
        <button class="primary grow" disabled={placed.length !== b.tiles.length} onclick={checkBuild}>Проверить</button>
      </div>
      <button class="ghost" onclick={() => submit({ outcome: 'wrong' })}>Не знаю</button>
    {/if}
  {:else if ex.type === 'dialog'}
    <p class="instruction">Вам говорят… Что уместно ответить?</p>
    <div class="row">
      <h2 class="grow">{ex.reply.prompt}</h2>
      <button class="ghost" onclick={() => say(ex.reply.prompt)}>🔊</button>
    </div>
    {#if answered && ex.reply.promptRu}<p class="muted">{ex.reply.promptRu}</p>{/if}
    {@render options(ex.options, ex.answer)}
  {/if}

  {#if session.answer && ex.type !== 'flash'}
    {@const a = session.answer}
    <div class="card verdict {a.outcome}">
      <strong>{a.outcome === 'correct' ? 'Верно!' : a.outcome === 'hard' ? 'Засчитано' : ex.type === 'dialog' ? 'Не совсем' : 'Неверно — вернёмся к этому позже'}</strong>
      {#if a.note}<span class="small">{a.note}</span>{/if}
      {#if ex.type === 'dialog'}
        <span class="es">{ex.options[ex.answer]}</span>
        {#if ex.reply.why}<span class="small">{ex.reply.why}</span>{/if}
      {:else if ex.type === 'pattern'}
        <span class="es">{ex.es}</span><span class="small">{ex.ru}</span>
      {:else if ex.type === 'build'}
        <span class="es">{ex.card.sentence}</span><span class="small">{ex.card.sentenceRu}</span>
      {:else}
        <span class="es">{ex.card.word} — {ex.card.ru}</span>
        {#if ex.card.sentence && ex.card.sentence !== ex.card.word}<span class="small">{ex.card.sentence}</span>{/if}
        {#if formOf(ex.card) !== ex.card.word}<span class="small muted">в тексте: {formOf(ex.card)}</span>{/if}
      {/if}
    </div>
    <button class="primary big" onclick={() => session.next()}>Дальше (Enter)</button>
  {/if}
</div>

<style>
  .exercise { display: flex; flex-direction: column; gap: 0.7rem; }
  .instruction { color: var(--muted); font-weight: 600; text-align: center; }
  .center { text-align: center; }
  .big { padding: 0.8rem 1rem; font-size: 1.05rem; }
  .flash { min-height: 14rem; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 0.5rem; text-align: center; }
  .flash:disabled { opacity: 1; cursor: default; }
  .flash h1 { font-size: 2rem; }
  hr { width: 60%; border: none; border-top: 1px solid var(--border); }
  .grades { display: grid; grid-template-columns: repeat(4, 1fr); gap: 0.4rem; }
  .grade { display: flex; flex-direction: column; align-items: center; color: #fff; font-weight: 600; padding: 0.6rem; border: none; }
  .grade.bad { background: #c0392b; } .grade.warn { background: #d68910; } .grade.good { background: #1e8449; } .grade.easy { background: #1565c0; }
  .sentence { font-size: 1.35rem; text-align: center; font-family: Georgia, serif; }
  .gap { border-bottom: 2px solid var(--primary); padding: 0 0.2rem; }
  .gap.shown { color: var(--primary); font-weight: 700; }
  .options { display: flex; flex-direction: column; gap: 0.4rem; }
  .options button { text-align: left; padding: 0.7rem 0.9rem; }
  .options button:disabled { opacity: 1; }
  .good { background: var(--good-soft); border-color: var(--good); }
  .bad { background: color-mix(in srgb, var(--danger) 18%, transparent); border-color: var(--danger); }
  .pattern { display: flex; flex-direction: column; gap: 0.2rem; background: var(--primary-soft); }
  .built { min-height: 3.5rem; display: flex; flex-wrap: wrap; gap: 0.4rem; }
  .tile { font-size: 1.05rem; background: var(--review-soft); }
  .tile.used { opacity: 0.25; }
  .warn { color: var(--warn); }
  .verdict { display: flex; flex-direction: column; gap: 0.2rem; }
  .verdict.correct strong { color: var(--good); }
  .verdict.hard strong { color: var(--warn); }
  .verdict.wrong strong { color: var(--danger); }
</style>
