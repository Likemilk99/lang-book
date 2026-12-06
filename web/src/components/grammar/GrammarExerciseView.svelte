<script lang="ts">
  // One grammar exercise (GrammarPracticeContent.kt: ChoiceView, InputView, TransformView, OrderView and FeedbackCard).
  // Local state lives per exercise: the parent re-creates this component for every new one.
  import { onMount, untrack } from 'svelte'
  import {
    checkOrder, check, choiceOptions, fullSentence, gapFills, gapParts, inputAccepted, isCorrectOption, orderTiles,
    promptSpeech, shuffledTiles, transformAccepted, wordDiff, type ItemResult, type PracticeItem,
    type Verdict,
  } from '../../lib/grammar'
  import { speakOnce, speakParts } from '../../lib/grammarSpeech'
  import Rich from './Rich.svelte'

  let { item, result, autoSpeak, onanswer }: {
    item: PracticeItem
    result: ItemResult | null
    autoSpeak: boolean
    onanswer: (verdict: Verdict, given: string) => void
  } = $props()

  const ex = $derived(item.ex)
  const answered = $derived(result !== null)
  const correct = $derived(result !== null && result.verdict !== 'wrong')

  // Shuffled once per exercise (the parent keys this component by the exercise).
  const first = untrack(() => item.ex)
  // choice
  const options = choiceOptions(first)
  const rightOption = options.findIndex((o) => isCorrectOption(first, o))
  // input / transform
  let typed = $state('')
  let input: HTMLInputElement | undefined = $state()
  // order
  const tiles = shuffledTiles(orderTiles(first.answer))
  let placed: number[] = $state([])
  // the Russian translation is hidden until asked for (not to give a hint), shown after the answer
  let showRu = $state(false)

  const prompt = promptSpeech(first)
  const canListen = prompt.some((p) => p.trim())

  onMount(() => {
    if (autoSpeak) void speakParts(prompt)
    input?.focus()
  })
  $effect(() => {
    if (answered && autoSpeak) void speakOnce(fullSentence(ex))
  })

  function choose(i: number) {
    if (answered) return
    onanswer(isCorrectOption(ex, options[i]) ? 'right' : 'wrong', options[i])
  }

  function checkTyped() {
    const t = typed.trim()
    if (!t || answered) return
    onanswer(check(t, ex.type === 'input' ? inputAccepted(ex) : transformAccepted(ex)), t)
  }

  function checkBuilt() {
    if (answered || placed.length !== tiles.length) return
    const built = placed.map((i) => tiles[i])
    onanswer(checkOrder(built, ex), built.join(' '))
  }

  function key(e: KeyboardEvent) {
    if (answered || (e.target as HTMLElement).closest('input, textarea')) return
    if (ex.type === 'choice' && /^[1-9]$/.test(e.key) && +e.key <= options.length) {
      e.preventDefault()
      choose(+e.key - 1)
    }
  }

  const accepted = $derived(ex.type === 'input' ? inputAccepted(ex) : transformAccepted(ex))
</script>

<svelte:window onkeydown={key} />

{#snippet gapSentence()}
  {@const parts = gapParts(ex.sentence)}
  {@const fills = gapFills(ex.sentence, ex.answer)}
  <p class="sentence">
    {#each parts as part, i (i)}{part}{#if i < parts.length - 1}<span class="gap" class:shown={answered} class:ok={correct}>{answered ? (fills[i] ?? ex.answer) : '_____'}</span>{/if}{/each}
  </p>
{/snippet}

{#snippet listen()}
  {#if !answered && canListen}<button class="ghost" onclick={() => speakParts(prompt)}>🔊 Прослушать</button>{/if}
{/snippet}

{#snippet ru()}
  {#if ex.ru}
    {#if showRu || answered}<p class="center muted">{ex.ru}</p>
    {:else}<button class="ghost small" onclick={() => (showRu = true)}>Показать перевод</button>{/if}
  {/if}
{/snippet}

{#snippet textAnswer(placeholder: string)}
  <form class="row" onsubmit={(e) => { e.preventDefault(); checkTyped() }}>
    <input class="grow" class:wrong={result?.verdict === 'wrong'} type="text" autocomplete="off" autocapitalize="off"
      spellcheck="false" {placeholder} bind:this={input} bind:value={typed} disabled={answered} />
    {#if !answered}<button class="primary" disabled={!typed.trim()}>Проверить</button>{/if}
  </form>
  {#if !answered}<button class="ghost" onclick={() => onanswer('wrong', '')}>Не знаю</button>{/if}
{/snippet}

<div class="exercise">
  {#if ex.type === 'choice'}
    <p class="instruction">Выберите правильный вариант</p>
    {@render gapSentence()}
    {#if ex.prompt}<p class="center hint">{ex.prompt}</p>{/if}
    {@render listen()}
    {@render ru()}
    <div class="options">
      {#each options as o, i (i)}
        <button class:good={answered && i === rightOption} class:bad={answered && result?.given === o && i !== rightOption}
          disabled={answered} onclick={() => choose(i)}>
          <span class="muted small">{i + 1}</span> {o}
        </button>
      {/each}
    </div>
    {#if !answered}<button class="ghost" onclick={() => onanswer('wrong', '')}>Не знаю</button>{/if}
  {:else if ex.type === 'input'}
    <p class="instruction">Впишите пропущенное</p>
    {@render gapSentence()}
    {#if ex.prompt}<p class="center hint">{ex.prompt}</p>{/if}
    {@render listen()}
    {@render ru()}
    {@render textAnswer('Ответ по-испански')}
  {:else if ex.type === 'order'}
    <p class="instruction">{ex.prompt && ex.prompt !== ex.ru ? ex.prompt : 'Соберите предложение'}</p>
    {#if ex.ru}<h2 class="center">{ex.ru}</h2>{/if}
    <div class="card built" class:ok={answered && correct} class:no={answered && !correct}>
      {#each placed as i (i)}<button class="tile" disabled={answered} onclick={() => (placed = placed.filter((x) => x !== i))}>{tiles[i]}</button>{/each}
    </div>
    <div class="wrap">
      {#each tiles as t, i (i)}
        <button class="tile" class:used={placed.includes(i)} disabled={placed.includes(i) || answered} onclick={() => (placed = [...placed, i])}>{t}</button>
      {/each}
    </div>
    {#if !answered}
      <div class="row">
        <button class="ghost" disabled={!placed.length} onclick={() => (placed = [])}>Сбросить</button>
        <button class="primary grow" disabled={placed.length !== tiles.length} onclick={checkBuilt}>Проверить</button>
      </div>
      <button class="ghost" onclick={() => onanswer('wrong', '')}>Не знаю</button>
    {/if}
  {:else}
    <p class="instruction">{ex.prompt || 'Измените предложение'}</p>
    {#if ex.sentence}
      <div class="card source">{ex.sentence}</div>
      {@render listen()}
    {/if}
    {@render ru()}
    {@render textAnswer('Новое предложение')}
  {/if}

  {#if result}
    {@const full = fullSentence(ex)}
    <div class="card verdict {result.verdict}">
      <strong>{result.verdict === 'right' ? 'Верно!' : result.verdict === 'accent' ? 'Верно, но проверьте ударения' : 'Неверно'}</strong>
      {#if result.verdict !== 'right' && result.given && ex.type !== 'choice'}
        <span>Ваш ответ:
          {#if result.verdict === 'wrong'}
            {#each wordDiff(result.given, accepted) as [w, ok], i (i)}{i ? ' ' : ''}<span class:miss={!ok}>{w}</span>{/each}
          {:else}{result.given}{/if}
        </span>
      {/if}
      {#if result.verdict !== 'right' && (ex.type === 'choice' || ex.type === 'input')}
        <span>{result.verdict === 'accent' ? 'Правильное написание:' : 'Правильный ответ:'} <b>{ex.answer}</b></span>
      {/if}
      <button class="ghost full" onclick={() => speakOnce(full)}>{full} <span class="speak">🔊</span></button>
      {#if ex.ru}<span>{ex.ru}</span>{/if}
      {#if ex.explain}<span class="small muted"><Rich text={ex.explain} /></span>{/if}
    </div>
  {/if}
</div>

<style>
  .exercise { display: flex; flex-direction: column; gap: 0.7rem; }
  .instruction { color: var(--muted); font-weight: 600; text-align: center; }
  .center { text-align: center; }
  .hint { color: var(--muted); font-weight: 600; }
  .sentence { font-size: 1.35rem; text-align: center; font-family: Georgia, serif; }
  .gap { color: var(--primary); }
  .gap:not(.shown) { border-bottom: 2px solid var(--primary); padding: 0 0.2rem; }
  .gap.shown { font-weight: 700; }
  .gap.shown.ok { color: var(--good); }
  .source { font-size: 1.25rem; text-align: center; font-family: Georgia, serif; background: var(--surface-2); }
  .options { display: flex; flex-direction: column; gap: 0.4rem; }
  .options button { text-align: left; padding: 0.7rem 0.9rem; }
  .options button:disabled { opacity: 1; }
  .good { background: var(--good-soft); border-color: var(--good); }
  .bad { background: color-mix(in srgb, var(--danger) 18%, transparent); border-color: var(--danger); }
  input.wrong { border-color: var(--danger); }
  .built { min-height: 3.5rem; display: flex; flex-wrap: wrap; gap: 0.4rem; }
  .built.ok { border-color: var(--good); }
  .built.no { border-color: var(--danger); }
  .tile { font-size: 1.05rem; background: var(--review-soft); }
  .tile.used { opacity: 0.25; }
  .verdict { display: flex; flex-direction: column; gap: 0.25rem; }
  .verdict.right { border-color: var(--good); background: var(--good-soft); }
  .verdict.right strong { color: var(--good); }
  .verdict.accent { border-color: var(--warn); }
  .verdict.accent strong { color: var(--warn); }
  .verdict.wrong { border-color: var(--danger); }
  .verdict.wrong strong { color: var(--danger); }
  .miss { color: var(--danger); text-decoration: line-through; font-weight: 600; }
  .full { text-align: left; font-size: 1.15rem; font-weight: 600; padding: 0.2rem 0; align-self: flex-start; }
  .speak { color: var(--primary); }
</style>
