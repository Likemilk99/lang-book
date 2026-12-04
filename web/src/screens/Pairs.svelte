<script lang="ts">
  // «Пары на время» in the browser — the same game as on the phone (lib/pairs.ts, docs/pairs-game.md).
  // Nothing is written during a game; «В повторение» sends the missed words as practice mistakes (op `practice`).
  import { onDestroy, onMount } from 'svelte'
  import { progress } from '../lib/progress.svelte'
  import * as audio from '../lib/audio'
  import {
    MIN_WORDS, MISS_PENALTY_MS, MODES, POINTS_PER_PAIR, PairsGame, RECENT_MS, ROUND_SIZES, STREAK, STREAK_BONUS_MS, eligible,
    type PairItem, type PairsMode, type PairsState, type Pick, type Side,
  } from '../lib/pairs'

  const KEY = 'lectura.pairs'
  interface Saved { mode: PairsMode; speak: boolean; points: Record<PairsMode, number>; recent: Record<string, number> }
  function load(): Saved {
    const d: Saved = { mode: 'text', speak: true, points: { text: 0, audio: 0 }, recent: {} }
    try {
      const s = JSON.parse(localStorage.getItem(KEY) ?? '{}')
      return { mode: s.mode ?? d.mode, speak: s.speak ?? d.speak, points: { ...d.points, ...(s.points ?? {}) }, recent: s.recent ?? {} }
    } catch {
      return d
    }
  }
  const saved: Saved = $state(load())
  const save = () => localStorage.setItem(KEY, JSON.stringify(saved))

  interface Result {
    mode: PairsMode; points: number; matched: number; mistakes: number; roundsDone: number; rounds: number
    best: number; record: boolean; timeUp: boolean; missed: PairItem[]
  }

  let game = $state.raw<PairsGame | null>(null)
  let st = $state<PairsState | null>(null)
  let result = $state<Result | null>(null)
  let wrong = $state<Pick[]>([])
  let sent = $state(false)
  let timer: ReturnType<typeof setInterval> | null = null
  let wrongTimer: ReturnType<typeof setTimeout> | null = null
  let last = 0

  const words = $derived(progress.loaded ? eligible(progress.list()) : [])
  const playing = $derived(!!st && st.phase !== 'over' && !result)

  onMount(() => {
    void progress.load()
    document.addEventListener('visibilitychange', onVisibility)
  })
  onDestroy(() => {
    stopTimer()
    audio.stop()
    document.removeEventListener('visibilitychange', onVisibility)
  })

  // A hidden tab doesn't eat the time.
  function onVisibility() {
    last = performance.now()
  }

  function stopTimer() {
    if (timer) clearInterval(timer)
    timer = null
  }

  function start() {
    audio.unlock()
    const g = PairsGame.create(words, saved.mode, Date.now(), saved.recent)
    game = g
    st = g.state
    result = null
    sent = false
    wrong = []
    stopTimer()
    last = performance.now()
    timer = setInterval(() => {
      const t = performance.now()
      if (!document.hidden) g.tick(t - last)
      last = t
      st = g.state
      if (g.state.phase === 'over') finish(g)
    }, 100)
  }

  function nextRound() {
    if (!game) return
    game.nextRound()
    wrong = []
    last = performance.now()
    st = game.state
  }

  function finish(g: PairsGame) {
    stopTimer()
    const s = g.state
    const best = saved.points[g.mode]
    const record = s.points > best
    if (record) saved.points[g.mode] = s.points
    // Words matched without a mistake wait a day before the next games take them; missed ones come back first.
    const now = Date.now()
    const recent = Object.fromEntries(Object.entries(saved.recent).filter(([, t]) => t > now - RECENT_MS))
    for (const k of g.matchedKeys) if (!g.missed.has(k)) recent[k] = now
    for (const k of g.missed.keys()) delete recent[k]
    saved.recent = recent
    save()
    result = {
      mode: g.mode, points: s.points, matched: s.matched, mistakes: s.mistakes, roundsDone: s.won ? s.rounds : s.round,
      rounds: s.rounds, best: Math.max(best, s.points), record, timeUp: s.remainingMs <= 0, missed: [...g.missed.values()],
    }
  }

  const say = (p: PairItem) => void audio.say(p.es)

  function tap(side: Side, index: number) {
    const g = game
    if (!g) return
    audio.unlock()
    const before = g.state
    const item = (side === 'es' ? before.left : before.right)[index]
    const heard = saved.mode === 'audio' && side === 'es' && item
    const r = g.tap(side, index)
    if (r !== 'none') wrong = [] // the red marks are by position: a new tap makes them stale
    if (r === 'select' && heard) say(item)
    else if (r === 'match' && item && (saved.speak || heard)) say(item)
    else if (r === 'miss') {
      if (heard) say(item)
      wrong = [before.selected, { side, index }].filter((p): p is Pick => !!p)
      if (wrongTimer) clearTimeout(wrongTimer)
      wrongTimer = setTimeout(() => (wrong = []), 450)
    }
    st = g.state
    if (g.state.phase === 'over') finish(g)
  }

  function quit() {
    if (!game) return
    game.finish()
    st = game.state
    finish(game)
  }

  function toSetup() {
    stopTimer()
    game = null
    st = null
    result = null
  }

  function sendMissed() {
    if (!result || sent) return
    for (const p of result.missed) progress.send({ kind: 'practice', key: p.card.key, correct: false })
    sent = true
  }

  const isWrong = (side: Side, index: number) => wrong.some((p) => p.side === side && p.index === index)
  const isSelected = (s: PairsState, side: Side, index: number) => s.selected?.side === side && s.selected.index === index
  const clock = (ms: number) => {
    const secs = Math.ceil(ms / 1000)
    return `${Math.floor(secs / 60)}:${String(secs % 60).padStart(2, '0')}`
  }
  const roundTime = (mode: PairsMode, round: number) => {
    const secs = MODES[mode].roundSeconds
    return clock((secs[round] ?? secs[secs.length - 1]) * 1000)
  }
</script>

{#snippet column(side: Side, col: (PairItem | null)[], s: PairsState)}
  <div class="col">
    <!-- Keyed by the pair: a new word in a row is a new cell, so it plays its appearing. -->
    {#each col as p, i (p ? p.id : `empty-${i}`)}
      {#if p}
        <button class="cell" class:fresh={p.fresh && side === 'es'} class:fade={p.fresh && side === 'ru'} class:on={isSelected(s, side, i)} class:bad={isWrong(side, i)} onclick={() => tap(side, i)}>
          {#if side === 'es' && saved.mode === 'audio'}🔊{:else}{side === 'es' ? p.es : p.ru}{/if}
        </button>
      {:else}
        <div class="cell empty"></div>
      {/if}
    {/each}
  </div>
{/snippet}

<div class="page" class:game={playing}>
  <header class="row">
    {#if playing}
      <button class="ghost back" title="Закончить игру" onclick={quit}>←</button>
    {:else if result}
      <button class="ghost back" title="К настройкам" onclick={toSetup}>←</button>
    {:else}
      <a class="back" href="#/review">←</a>
    {/if}
    <h1 class="grow">Пары на время</h1>
  </header>

  {#if result}
    <h2>
      {result.record ? 'Новый рекорд! 🎉' : result.roundsDone === result.rounds ? 'Все раунды пройдены! 🎉' : result.timeUp ? 'Время вышло ⏱' : 'Игра окончена'}
    </h2>
    <p class="big-num">Очки: {result.points}</p>
    <p>Раундов пройдено: {result.roundsDone} из {result.rounds} · пар: {result.matched}</p>
    <p>Ошибок: {result.mistakes}</p>
    <p>Рекорд ({MODES[result.mode].label.toLowerCase()}): {result.best}</p>
    {#if result.missed.length}
      <div class="card missed">
        <h3>С ошибками</h3>
        {#each result.missed as p (p.card.key)}
          <button class="ghost line" onclick={() => say(p)}><span class="es">{p.es}</span><span class="muted">{p.card.ru}</span></button>
        {/each}
        {#if sent}
          <p class="sent">Отправлены в повторение — телефон заберёт их при синхронизации</p>
        {:else}
          <button onclick={sendMissed}>В повторение ({result.missed.length})</button>
        {/if}
      </div>
    {/if}
    <button class="primary big" onclick={start}>Ещё раз</button>
    <button class="ghost" onclick={toSetup}>Режим и настройки</button>
  {:else if st && st.phase === 'break'}
    <h2>Раунд {st.round + 1} пройден ✓</h2>
    <p>Осталось времени: {st.roundBonus} с → +{st.roundBonus} очков · всего {st.points}</p>
    <div class="card setup">
      <h3>Раунд {st.round + 2} из {st.rounds}</h3>
      <p class="muted">{game?.roundSize(st.round + 1)} новых пар · {roundTime(saved.mode, st.round + 1)}</p>
      <button class="primary big" onclick={nextRound}>Начать раунд {st.round + 2}</button>
    </div>
  {:else if st}
    <div class="row status">
      <div class="grow">
        <div class="clock" class:low={st.remainingMs <= 10_000}>{clock(st.remainingMs)}</div>
        <div class="small muted">Раунд {st.round + 1} из {st.rounds}</div>
      </div>
      <div class="right">
        <div>Пары: <b>{st.roundMatched} / {st.roundSize}</b></div>
        <div class="small muted">Ошибок: {st.mistakes}</div>
      </div>
    </div>
    <div class="bar"><div style:width="{Math.min(100, (st.remainingMs / st.roundMs) * 100)}%"></div></div>
    <p class="last muted">{st.last ? `${st.last.es} — ${st.last.card.ru}` : ' '}</p>
    <div class="board">{@render column('es', st.left, st)}{@render column('ru', st.right, st)}</div>
  {:else if !progress.loaded}
    <p class="row"><span class="spinner"></span></p>
  {:else}
    <div class="card setup">
      <p>
        Слева испанские слова, справа переводы. {ROUND_SIZES.length} раунда по {ROUND_SIZES.join(', ')} пар, в каждом свои
        слова: раунд кончается, когда собраны все его пары.
      </p>
      <p class="small muted">
        Ошибка — минус {MISS_PENALTY_MS / 1000} с, {STREAK} пар подряд без ошибок — плюс {STREAK_BONUS_MS / 1000} с. Очки:
        {POINTS_PER_PAIR} за пару и по одному за каждую секунду, оставшуюся после раунда. Расписание повторений не меняется;
        слова с ошибками в конце можно отправить в повторение.
      </p>
      <h3>Режим</h3>
      <div class="wrap">
        {#each Object.entries(MODES) as [m, cfg] (m)}
          <button class="chip" class:on={saved.mode === m} onclick={() => { saved.mode = m as PairsMode; save() }}>{cfg.label}</button>
        {/each}
      </div>
      <p class="small muted">
        {saved.mode === 'text'
          ? 'Узнать слово глазами — быстро.'
          : 'Слева кнопки с динамиком: нажмите — услышите слово, найдите его перевод. Понимать речь на слух.'}
        Время на раунды: {MODES[saved.mode].roundSeconds.map((s) => clock(s * 1000)).join(' · ')}.
      </p>
      {#if saved.mode === 'text'}
        <label class="row"><input type="checkbox" bind:checked={saved.speak} onchange={save} /> Произносить слово собранной пары</label>
      {/if}
      {#if saved.points[saved.mode]}<p><b>Рекорд: {saved.points[saved.mode]} очков</b></p>{/if}
      {#if progress.empty}
        <p class="muted">Здесь будут ваши слова с телефона. Телефон ещё не присылал свои данные этому серверу.</p>
      {:else if words.length < MIN_WORDS}
        <p class="muted">Нужно хотя бы {MIN_WORDS} сохранённых слов, сейчас {words.length}.</p>
      {/if}
      <button class="primary big" disabled={words.length < MIN_WORDS} onclick={start}>Начать</button>
    </div>
  {/if}
</div>

<style>
  .back { font-size: 1.4rem; text-decoration: none; color: inherit; padding: 0 0.3rem; }
  .big { padding: 0.8rem 1rem; font-size: 1.05rem; }
  .setup { display: flex; flex-direction: column; gap: 0.6rem; }
  .status { font-size: 1.05rem; gap: 1rem; align-items: flex-end; }
  .right { text-align: right; }
  .clock { font-size: 1.8rem; font-weight: 600; font-variant-numeric: tabular-nums; line-height: 1.1; }
  .clock.low { color: var(--danger); }
  .bar { height: 6px; background: var(--surface-2); border-radius: 3px; overflow: hidden; }
  .bar div { height: 100%; background: var(--primary); transition: width 0.1s linear; }
  .board { display: grid; grid-template-columns: 1fr 1fr; gap: 0.6rem; }
  /* On a phone the board sits at the bottom, in reach of the thumb. */
  @media (max-width: 760px) {
    .page.game { min-height: 100dvh; box-sizing: border-box; padding-bottom: 1rem; }
    .page.game .board { margin-top: auto; }
  }
  .col { display: flex; flex-direction: column; gap: 0.5rem; }
  .cell {
    height: 3.6rem; display: flex; align-items: center; justify-content: center; text-align: center;
    font-size: 1.05rem; background: var(--surface-2); border-radius: var(--radius); padding: 0.3rem 0.5rem;
    transition: background 0.12s, border-color 0.12s;
  }
  .cell.empty { background: transparent; border: none; }
  /* A word that came in during the round fades in, tinted, then takes the usual colour. Its translation only fades
     in: two tinted cells would give the pair away. */
  .cell.fresh { animation: appear 0.9s ease-out; }
  .cell.fade { animation: fade 0.25s ease-out; }
  @keyframes fade { from { opacity: 0; } }
  @keyframes appear {
    0% { opacity: 0; background: var(--review-soft); border-color: var(--warn); }
    25% { opacity: 1; background: var(--review-soft); border-color: var(--warn); }
    100% { background: var(--surface-2); border-color: var(--border); }
  }
  .cell.on { background: var(--primary-soft); border-color: var(--primary); animation: none; }
  .cell.bad { background: color-mix(in srgb, var(--danger) 18%, transparent); border-color: var(--danger); animation: none; }
  .last { text-align: center; min-height: 1.5em; }
  .big-num { font-size: 1.4rem; font-weight: 600; }
  .missed { display: flex; flex-direction: column; gap: 0.3rem; }
  .line { display: grid; grid-template-columns: 1fr 1fr; gap: 0.5rem; text-align: left; padding: 0.3rem 0.4rem; }
  .sent { color: var(--good); }
</style>
