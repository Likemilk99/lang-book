<script lang="ts">
  import { onMount } from 'svelte'
  import { conn } from '../lib/api.svelte'
  import { unlock } from '../lib/audio'
  import { chat, LEVELS } from '../lib/chat.svelte'
  import { settings } from '../lib/settings.svelte'
  import { customTopic, topicStatText } from '../lib/text'
  import { TOPICS } from '../lib/topics'
  import type { ChatTopic, StoryChain } from '../lib/types'
  import Status from '../components/Status.svelte'
  import VoiceSettings from '../components/VoiceSettings.svelte'

  const ready = $derived(conn.online)

  function start(topic: ChatTopic) {
    if (!ready) return
    unlock()
    chat.start(topic, settings.level)
  }

  function deleteChain(c: StoryChain) {
    if (confirm(`Удалить историю «${c.title}»? Её прогресс пропадёт; пройденные разговоры останутся в журнале на Mac.`))
      void chat.deleteChain(c.id)
  }

  $effect(() => {
    if (!ready) return
    void chat.refreshStats()
    void chat.refreshChains()
    void chat.autoSuggest(settings.level)
  })

  onMount(() => window.scrollTo(0, 0))
</script>

<div class="page">
  <header class="row">
    <a class="back" href="#/">←</a>
    <h1 class="grow">Живой разговор</h1>
  </header>
  <p>
    Собеседник играет роль в сцене и говорит на вашем уровне. Отвечайте голосом или текстом — можно вставить русское
    слово, если не знаете испанского. «💡» внизу покажет слова и пример ответа.
  </p>
  <Status />

  <section>
    <h3>Уровень</h3>
    <div class="wrap">
      {#each LEVELS as l (l)}
        <button class="chip" class:on={settings.level === l} onclick={() => (settings.level = l)}>{l}</button>
      {/each}
    </div>
  </section>

  <section><VoiceSettings /></section>

  <section>
    <div class="row">
      <h3 class="grow">🎮 Истории</h3>
      <button class="ghost small" disabled={!ready || chat.chainBusy} onclick={() => chat.newChain(settings.level)}>Новая история</button>
    </div>
    {#if chat.chainBusy}
      <p class="row small"><span class="spinner"></span> Mac придумывает историю под ваш словарь… (~40 с)</p>
    {:else if chat.chainError}
      <p class="small error">{chat.chainError}</p>
    {:else if !chat.chains.length}
      <p class="small muted">
        Сюжет из 5–7 сцен с одними и теми же героями: каждая следующая открывается, когда пройдена предыдущая, и
        немного сложнее. Герои помнят, что было раньше.
      </p>
    {/if}
    {#each chat.chains as c (c.id)}
      {@const e = c.episodes[c.current]}
      <div class="card story">
        <div class="row">
          <h3 class="grow">{c.emoji} {c.title}</h3>
          <button class="ghost small" title="Удалить" onclick={() => deleteChain(c)}>✕</button>
        </div>
        {#if c.premise_ru}<p class="small">{c.premise_ru}</p>{/if}
        <div class="wrap">
          {#each c.episodes as ep, i (ep.id)}
            <button
              class="chip"
              class:on={i === c.current}
              disabled={!ep.unlocked || !ready}
              title={ep.title}
              onclick={() => start(ep)}>{i + 1} {ep.done ? '✓' : i === c.current ? '▶' : '🔒'}</button>
          {/each}
        </div>
        {#if !e}
          <p class="small">История пройдена 🎉 Эпизоды можно сыграть ещё раз — каждый раз ситуация будет другой.</p>
        {:else}
          <h3>Эпизод {c.current + 1}: {e.emoji} {e.title}</h3>
          {#if e.teaser}<p class="small"><i>{e.teaser}</i></p>{/if}
          {#if e.targets?.length}<p class="small muted">Новые слова: {e.targets.map((t) => t.es).join(', ')}</p>{/if}
          <div><button class="primary" disabled={!ready} onclick={() => start(e)}>▶ Играть</button></div>
        {/if}
      </div>
    {/each}
  </section>

  <section>
    <div class="row">
      <h3 class="grow">✨ Для вас</h3>
      <button class="ghost small" disabled={!ready || chat.suggesting} onclick={() => chat.suggest(settings.level)}>
        {chat.suggested.length ? 'Предложить ещё' : 'Предложить темы'}
      </button>
    </div>
    {#if chat.suggesting}
      <p class="row small"><span class="spinner"></span> Mac подбирает темы по вашему словарю и ошибкам… (~20 с)</p>
    {:else if chat.suggestError}
      <p class="small error">{chat.suggestError}</p>
    {:else if !chat.suggested.length}
      <p class="small muted">Темы под ваш словарь, ошибки и жизнь в Испании: каждая учит новые частые слова.</p>
    {/if}
    {#each chat.suggested as t (t.id)}
      <div class="card suggested">
        <button class="ghost body" disabled={!ready} onclick={() => start(t)}>
          <h3>{t.emoji} {t.title}</h3>
          {#if t.why}<span class="small">{t.why}</span>{/if}
          {#if t.targets?.length}<span class="small"><i>Новые слова: {t.targets.map((x) => x.es).join(', ')}</i></span>{/if}
          {#if chat.stats[t.id]}<span class="small stat">{topicStatText(chat.stats[t.id])}</span>{/if}
        </button>
        <button class="ghost small" title="Убрать" onclick={() => chat.dismiss(t.id)}>✕</button>
      </div>
    {/each}
  </section>

  <section>
    <h3>Темы</h3>
    <div class="grid">
      {#each TOPICS as t (t.id)}
        <button class="card topic" disabled={!ready} onclick={() => start(t)}>
          <h3>{t.emoji} {t.title}</h3>
          <span class="small muted">{t.goals?.map((g) => g.ru).join(' · ')}</span>
          {#if chat.stats[t.id]}<span class="small stat">{topicStatText(chat.stats[t.id])}</span>{/if}
        </button>
      {/each}
    </div>
  </section>

  <section class="card custom">
    <h3>✍️ Своя тема</h3>
    <textarea rows="2" maxlength="300" placeholder="Например: звоню в школу записать ребёнка" bind:value={settings.customTopic}></textarea>
    <div><button class="primary" disabled={!ready || !settings.customTopic.trim()} onclick={() => start(customTopic(settings.customTopic))}>Начать</button></div>
  </section>
</div>

<style>
  section { display: flex; flex-direction: column; gap: 0.5rem; }
  .back { font-size: 1.4rem; text-decoration: none; color: inherit; padding: 0 0.3rem; }
  .story { display: flex; flex-direction: column; gap: 0.45rem; background: var(--primary-soft); }
  .suggested { display: flex; align-items: flex-start; padding: 0.4rem 0.4rem 0.4rem 0; background: var(--review-soft); }
  .suggested .body { flex: 1; text-align: left; display: flex; flex-direction: column; gap: 0.15rem; padding: 0.4rem 0.8rem; }
  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 0.6rem; }
  .topic { display: flex; flex-direction: column; gap: 0.2rem; }
  .stat { color: var(--primary); font-weight: 600; }
  .custom { display: flex; flex-direction: column; gap: 0.5rem; }
</style>
