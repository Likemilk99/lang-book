<script lang="ts">
  // «Тема дня» on Home: the newest «Для вас» topic not practised yet. A click starts it (or returns to the running
  // conversation). The server keeps the suggestions, so the phone and the web version show the same one.
  import { conn } from '../lib/api.svelte'
  import { unlock } from '../lib/audio'
  import { chat } from '../lib/chat.svelte'
  import { settings } from '../lib/settings.svelte'

  const t = $derived(chat.topicOfDay)

  function open() {
    if (!chat.st && t) {
      unlock()
      chat.start(t, settings.level)
    }
    location.hash = '#/chat'
  }
</script>

{#if t}
  <button class="card day" disabled={!conn.online && !chat.st} onclick={open}>
    <span class="label small">💬 Тема дня</span>
    <h2>{t.emoji} {t.title}</h2>
    {#if t.why}<span class="small">{t.why}</span>{/if}
    {#if t.targets?.length}<span class="small muted">Новые слова: {t.targets.map((x) => x.es).join(', ')}</span>{/if}
  </button>
{:else if chat.suggesting}
  <div class="card day">
    <span class="label small">💬 Тема дня</span>
    <span class="row small"><span class="spinner"></span> Mac подбирает темы по вашему словарю и ошибкам… (~20 с)</span>
  </div>
{/if}

<style>
  .day { display: flex; flex-direction: column; gap: 0.25rem; background: var(--review-soft); }
  .label { font-weight: 600; }
</style>
