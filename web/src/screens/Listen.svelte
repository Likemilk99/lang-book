<script lang="ts">
  // «Тренажёр слуха»: dictation and «понять на слух» — ui/ListenScreen.kt. Answers are not saved.
  import { onDestroy } from 'svelte'
  import { get } from '../lib/api.svelte'
  import * as audio from '../lib/audio'
  import { dictation, questions, SESSION, type ListenItem, type ListenQuestion } from '../lib/listening'
  import { compare, same, sameLoose } from '../lib/match'
  import Mic from '../components/Mic.svelte'

  type Mode = 'understand' | 'dictation'
  interface Pools { dictation: Record<string, ListenItem[]>; understand: ListenItem[] }

  const saved = JSON.parse(localStorage.getItem('lectura.listen') ?? '{}')
  let mode: Mode = $state(saved.mode ?? 'understand')
  let level = $state(saved.level ?? 'A0')
  let speed = $state(saved.speed ?? 1)
  let once = $state(saved.once ?? false)
  $effect(() => localStorage.setItem('lectura.listen', JSON.stringify({ mode, level, speed, once })))

  let pools: Pools | null = $state(null)
  let error = $state('')
  let started = $state(false)
  let items: ListenItem[] = $state([])
  let qs: ListenQuestion[] = $state([])
  let index = $state(0)
  let correct = $state(0)
  let plays = $state(0)
  // dictation
  let typed = $state('')
  let checked = $state(false)
  let micError = $state('')
  let field: HTMLInputElement | undefined = $state()
  // understand
  let chosen: number | null = $state(null)

  const total = $derived(mode === 'dictation' ? items.length : qs.length)
  const current: ListenItem | undefined = $derived(mode === 'dictation' ? items[index] : qs[index]?.item)
  const result = $derived.by(() => {
    if (!checked || !current) return null
    const exact = same(typed, current.es)
    const loose = sameLoose(typed, current.es)
    const match = compare(current.es, [typed])
    const ok = exact || loose || match.passed
    const [title, tone] = exact
      ? ['Верно!', 'good']
      : loose
        ? ['Почти: проверьте ударения', 'warn']
        : match.passed
          ? ['Почти: пропущено немного', 'warn']
          : [`Расслышано ${Math.round(match.score * 100)}% слов`, 'bad']
    return { ok, title, tone, words: match.words }
  })

  onDestroy(() => audio.stop())

  async function start() {
    audio.unlock()
    error = ''
    try {
      pools ??= await get<Pools>('/web/listening')
    } catch (e) {
      error = e instanceof Error ? e.message : String(e)
      return
    }
    index = 0
    correct = 0
    if (mode === 'dictation') items = dictation(pools.dictation[level] ?? [])
    else qs = questions(pools.understand)
    started = true
    begin()
  }

  function begin() {
    plays = 0
    typed = ''
    checked = false
    chosen = null
    micError = ''
    setTimeout(() => {
      play(true)
      field?.focus()
    }, 300)
  }

  function play(auto = false, force = false) {
    const it = current
    if (!it || (!force && once && plays >= 1)) return
    if (!auto) audio.unlock()
    plays++
    if (it.clip) void audio.playUrl(`/web/clip/${it.clip}.m4a`, speed)
    else void audio.say(it.es, 'f', 0.95 * speed)
  }

  function check() {
    if (!typed.trim() || checked) return
    checked = true
    if (result?.ok) correct++
  }

  function choose(i: number) {
    if (chosen !== null) return
    chosen = i
    if (i === qs[index].answer) correct++
  }

  function next() {
    audio.stop()
    index++
    if (index < total) begin()
  }

  function key(e: KeyboardEvent) {
    if (!started || index >= total) return
    if (e.key === 'Enter' && ((mode === 'dictation' && checked) || (mode === 'understand' && chosen !== null))) {
      e.preventDefault()
      next()
    } else if (mode === 'understand' && chosen === null && /^[1-4]$/.test(e.key)) {
      choose(+e.key - 1)
    } else if (e.key === 'r' && !(e.target as HTMLElement).closest('input')) {
      play()
    }
  }
</script>

<svelte:window onkeydown={key} />

<div class="page">
  <header class="row">
    {#if started}
      <button class="ghost back" onclick={() => { audio.stop(); started = false }}>←</button>
    {:else}
      <a class="back" href="#/">←</a>
    {/if}
    <div class="grow">
      <h1>Тренажёр слуха</h1>
      {#if started}<span class="small muted">{mode === 'dictation' ? 'Диктант' : 'Понять на слух'} · {Math.min(index + 1, total)} из {total}</span>{/if}
    </div>
  </header>

  {#if !started}
    <section>
      <h3>Что тренируем</h3>
      <div class="wrap">
        <button class="chip" class:on={mode === 'understand'} onclick={() => (mode = 'understand')}>Понять на слух</button>
        <button class="chip" class:on={mode === 'dictation'} onclick={() => (mode = 'dictation')}>Диктант</button>
      </div>
      <p class="small muted">
        {mode === 'dictation'
          ? 'Звучит фраза из разговорника — напишите (или скажите), что услышали. Видно, какие слова вы пропустили.'
          : 'Звучит то, что вам скажет продавец, врач, чиновник, — выберите, что это значит. Текст — только после ответа.'}
      </p>
    </section>
    {#if mode === 'dictation'}
      <section>
        <h3>Фразы</h3>
        <div class="wrap">
          {#each ['A0', 'A1'] as l (l)}<button class="chip" class:on={level === l} onclick={() => (level = l)}>{l}</button>{/each}
        </div>
      </section>
    {/if}
    <section>
      <h3>Скорость</h3>
      <div class="wrap">
        {#each [[0.8, '0.8 медленнее'], [1, '1.0 обычная'], [1.2, '1.2 быстрая речь']] as [v, label] (v)}
          <button class="chip" class:on={speed === v} onclick={() => (speed = v as number)}>{label}</button>
        {/each}
      </div>
      <label class="row small"><input type="checkbox" bind:checked={once} /> Один раз, без повтора — как в жизни</label>
    </section>
    {#if error}<p class="error">{error}</p>{/if}
    <button class="primary big" onclick={start}>Начать ({SESSION})</button>
    <p class="small muted">Ответы не сохраняются: на телефоне ошибка в фразе из повторения возвращает её в повторение, здесь — нет.</p>
  {:else if index >= total}
    <h2>Готово! 🎉</h2>
    <p>Верно: {correct} из {total}</p>
    <p class="muted">
      {correct * 10 >= total * 8 && speed < 1.2
        ? 'Отлично — попробуйте скорость быстрее или «один раз».'
        : correct * 2 < total && speed > 0.8
          ? 'Трудно — попробуйте помедленнее, а потом снова обычную скорость.'
          : 'Повторяйте каждый день — понимание на слух растёт быстрее всего от регулярности.'}
    </p>
    <div class="row">
      <button class="grow" onclick={() => (started = false)}>Настройки</button>
      <button class="primary grow" onclick={start}>Ещё раз</button>
    </div>
  {:else if current}
    <button class="big" disabled={once && plays >= 1} onclick={() => play()}>
      🔊 {once && plays >= 1 ? 'Только один раз' : 'Послушать ещё раз (R)'}
    </button>

    {#if mode === 'dictation'}
      <form class="row" onsubmit={(e) => { e.preventDefault(); check() }}>
        <input class="grow" type="text" placeholder="Что вы услышали?" bind:this={field} bind:value={typed} readonly={checked} />
        <Mic enabled={!checked} stopKey={index} onpartial={(t) => (typed = t)} onfinal={(t) => (typed = t)} onerror={(m) => (micError = m)} />
      </form>
      {#if micError}<p class="small error">{micError}</p>{/if}
      {#if !checked}
        <button class="primary big" disabled={!typed.trim()} onclick={check}>Проверить</button>
      {:else if result}
        <div class="card verdict {result.tone}">
          <strong>{result.title}</strong>
          <p class="target">
            {#each result.words as w, i (i)}{i ? ' ' : ''}<span class:missed={!w.matched}>{w.word}</span>{/each}
          </p>
          <p>{current.ru}</p>
          <div><button onclick={() => play(false, true)}>🔊 Послушать с текстом</button></div>
        </div>
        <button class="primary big" onclick={next}>Дальше (Enter)</button>
      {/if}
    {:else}
      {@const q = qs[index]}
      <h2>Что вам сказали?</h2>
      <div class="options">
        {#each q.options as o, i (i)}
          <button
            class:good={chosen !== null && i === q.answer}
            class:bad={chosen === i && i !== q.answer}
            disabled={chosen !== null}
            onclick={() => choose(i)}><span class="muted small">{i + 1}</span> {o}</button>
        {/each}
      </div>
      {#if chosen !== null}
        <div class="card row">
          <div class="grow"><div class="es">{q.item.es}</div><div class="small">{q.item.ru}</div></div>
          <button class="ghost" onclick={() => play(false, true)}>🔊</button>
        </div>
        <button class="primary big" onclick={next}>Дальше (Enter)</button>
      {/if}
    {/if}
  {/if}
</div>

<style>
  section { display: flex; flex-direction: column; gap: 0.45rem; }
  .back { font-size: 1.4rem; text-decoration: none; color: inherit; padding: 0 0.3rem; }
  .big { padding: 0.8rem 1rem; font-size: 1.05rem; }
  .options { display: flex; flex-direction: column; gap: 0.45rem; }
  .options button { text-align: left; padding: 0.7rem 0.9rem; }
  .options button:disabled { opacity: 1; }
  .good { background: var(--good-soft); border-color: var(--good); }
  .bad { background: color-mix(in srgb, var(--danger) 18%, transparent); border-color: var(--danger); }
  .verdict { display: flex; flex-direction: column; gap: 0.4rem; }
  .verdict.good strong { color: var(--good); }
  .verdict.warn strong { color: var(--warn); }
  .verdict.bad strong { color: var(--danger); }
  .target { font-size: 1.3rem; }
  .missed { color: var(--danger); font-weight: 700; text-decoration: underline; }
</style>
