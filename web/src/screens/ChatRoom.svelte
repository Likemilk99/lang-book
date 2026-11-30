<script lang="ts">
  import { unlock } from '../lib/audio'
  import { chat, type ChatState } from '../lib/chat.svelte'
  import { progress } from '../lib/progress.svelte'
  import { settings } from '../lib/settings.svelte'
  import { dropNumberGloss, nextHintLevel } from '../lib/text'
  import AskPanel from '../components/AskPanel.svelte'
  import Brief from '../components/Brief.svelte'
  import HintPanel from '../components/HintPanel.svelte'
  import Mic from '../components/Mic.svelte'
  import MyBubble from '../components/MyBubble.svelte'
  import PartnerBubble from '../components/PartnerBubble.svelte'
  import Summary from '../components/Summary.svelte'
  import VoiceSettings from '../components/VoiceSettings.svelte'
  import ThemeToggle from '../components/ThemeToggle.svelte'

  let { st }: { st: ChatState } = $props()

  let input = $state('')
  let hintLevel = $state(0)
  let summary = $state(false)
  let asking = $state(false)
  let showSettings = $state(false)
  let micError = $state('')
  /** Bumped on every send: the mic stops, and the next answer needs a new click. */
  let sent = $state(0)
  let list: HTMLDivElement | undefined = $state()
  let field: HTMLTextAreaElement | undefined = $state()
  let mic: Mic | undefined = $state()

  const VOICE = { none: 'без звука', browser: 'голос браузера', mac: 'голос Mac' }
  const canHint = $derived(st.hints.length > 0 || st.chunks.length > 0 || st.sample != null || (st.topic.vocab ?? []).length > 0)

  // Follow the conversation to the end as it grows.
  $effect(() => {
    void st.messages.length
    void st.messages.at(-1)?.text.length
    void st.busy
    list?.scrollTo({ top: list.scrollHeight, behavior: 'smooth' })
  })

  // A new turn: the hint is folded again.
  $effect(() => {
    void st.messages.length
    if (!st.busy) hintLevel = 0
  })

  $effect(() => {
    if (!progress.loaded) void progress.load()
  })

  function send(spoken = false) {
    if (!input.trim() || st.busy) return
    unlock()
    chat.say(input, spoken)
    input = ''
    hintLevel = 0
    micError = ''
    sent++
    field?.focus()
  }

  function insert(w: string) {
    input = `${input.trimEnd()} ${dropNumberGloss(w)}`.trimStart()
    field?.focus()
  }

  function fieldKey(e: KeyboardEvent) {
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
      e.preventDefault()
      send()
    }
  }

  function windowKey(e: KeyboardEvent) {
    if (e.altKey && e.code === 'Space' && !st.briefOpen && !asking && !summary) {
      e.preventDefault()
      mic?.toggle()
    }
  }
</script>

<svelte:window onkeydown={windowKey} />

<div class="room">
  <header>
    <div class="row bar">
      <a class="back" href="#/" title="На главную (разговор продолжится)">←</a>
      <button class="ghost title grow" onclick={() => chat.showBrief(true)} title="Перед разговором">
        <span class="name">{st.topic.emoji} {st.topic.title} 📋</span>
        <span class="small muted">{st.level} · {VOICE[settings.voice]}</span>
      </button>
      <button class="ghost" onclick={() => (showSettings = !showSettings)}>{showSettings ? 'Готово' : 'Звук'}</button>
      <button class="ghost" onclick={() => (summary = true)}>Итог</button>
      <ThemeToggle />
    </div>
    {#if showSettings}<div class="settings"><VoiceSettings compact /></div>{/if}
    {#if st.topic.goals?.length}
      <div class="goals wrap small">
        {#each st.topic.goals as g (g.id)}
          <span class:done={st.goalsDone.includes(g.id)}>{st.goalsDone.includes(g.id) ? '✓' : '○'} {g.ru}</span>
        {/each}
      </div>
    {/if}
  </header>

  <div class="messages" bind:this={list}>
    <div class="inner">
      {#each st.messages as m (m.key)}
        {#if m.mine}<MyBubble {m} />{:else}<PartnerBubble {m} />{/if}
      {/each}
      {#if st.error}
        <div class="center">
          <p class="error">{st.error}</p>
          <button class="ghost" disabled={st.busy} onclick={() => chat.retry()}>Повторить</button>
        </div>
      {/if}
      {#if st.ended}
        <div class="center">
          <h3>Сцена закончилась 🎉</h3>
          <button class="ghost" onclick={() => (summary = true)}>Итог разговора</button>
        </div>
      {/if}
    </div>
  </div>

  <footer>
    <HintPanel {st} level={hintLevel} oninsert={insert} />
    {#if micError}<p class="small error mic-error">{micError}</p>{/if}
    <div class="row input">
      <button class="ghost" title="Как сказать…" onclick={() => (asking = true)}>❓</button>
      <button class="ghost" title="Подсказка" disabled={!canHint} onclick={() => (hintLevel = nextHintLevel(st, hintLevel))}>
        {hintLevel === 0 ? '💡' : nextHintLevel(st, hintLevel) === 0 ? '✕' : '💡+'}
      </button>
      <textarea
        class="grow"
        rows="1"
        maxlength="1000"
        placeholder="Ответ по-испански (Enter — отправить)"
        bind:this={field}
        bind:value={input}
        onkeydown={fieldKey}></textarea>
      <Mic
        bind:this={mic}
        enabled={!st.busy}
        stopKey={sent}
        onpartial={(t) => {
          micError = ''
          input = t
        }}
        onfinal={(t) => {
          input = t
          if (settings.autoSend) send(true)
          else field?.focus()
        }}
        onerror={(msg) => (micError = msg)} />
      <button class="primary" disabled={!input.trim() || st.busy} onclick={() => send()}>➤</button>
    </div>
  </footer>
</div>

{#if summary}<Summary {st} onclose={() => (summary = false)} />{/if}
{#if asking}<AskPanel {st} oninsert={insert} onclose={() => (asking = false)} />{/if}
{#if st.briefOpen}<Brief {st} />{/if}

<style>
  .room { height: 100vh; height: 100dvh; display: flex; flex-direction: column; }
  header, footer { flex: none; background: var(--surface); }
  header { border-bottom: 1px solid var(--border); }
  footer { border-top: 1px solid var(--border); }
  .bar, .settings, .goals, .input, .mic-error, .inner { max-width: 860px; margin: 0 auto; width: 100%; }
  .bar { padding: 0.4rem 0.8rem; }
  .back { font-size: 1.4rem; text-decoration: none; color: inherit; padding: 0 0.3rem; }
  .title { display: flex; flex-direction: column; align-items: flex-start; text-align: left; padding: 0.2rem 0.5rem; }
  .name { font-weight: 600; }
  .settings { padding: 0.2rem 1rem 0.6rem; }
  .goals { padding: 0 1rem 0.5rem; color: var(--muted); gap: 0.2rem 1rem; }
  .goals .done { color: var(--good); font-weight: 600; }
  .messages { flex: 1; overflow-y: auto; }
  .inner { display: flex; flex-direction: column; gap: 0.7rem; padding: 1rem; }
  .center { align-self: center; text-align: center; display: flex; flex-direction: column; align-items: center; gap: 0.3rem; }
  .input { padding: 0.6rem 0.8rem; align-items: flex-end; }
  .input textarea { max-height: 8rem; field-sizing: content; }
  .mic-error { padding: 0.4rem 1rem 0; }
</style>
