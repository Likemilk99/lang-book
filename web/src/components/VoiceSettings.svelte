<script lang="ts">
  import { conn } from '../lib/api.svelte'
  import { hasNaturalMale, voiceState } from '../lib/voices.svelte'
  import { canListen } from '../lib/speech'
  import { settings } from '../lib/settings.svelte'
  import type { Voice } from '../lib/types'

  let { compact = false }: { compact?: boolean } = $props()

  const VOICES: [Voice, string][] = [
    ['none', 'Без звука'],
    ['browser', 'Голос браузера'],
    ['mac', 'Голос Mac'],
  ]
</script>

<div class="voice">
  {#if !compact}<h3>Голос собеседника</h3>{/if}
  <div class="wrap">
    {#each VOICES as [v, title] (v)}
      <button class="chip" class:on={settings.voice === v} onclick={() => (settings.voice = v)}>{title}</button>
    {/each}
  </div>
  {#if !compact}
    <p class="small muted">
      {#if settings.voice === 'none'}Только текст — быстрее всего.
      {:else if settings.voice === 'browser'}Испанский голос системы: начинает говорить сразу, как появилась фраза.
      {:else}Голос Mac (Qwen3-TTS): живее, но первая фраза звучит примерно через 5 с.{/if}
    </p>
  {/if}
  {#if settings.voice === 'browser' && voiceState.loaded && !voiceState.names.length}
    <p class="small error">
      Испанского голоса в системе не видно: Системные настройки → Универсальный доступ → Устная речь → Системный голос →
      Управлять голосами → Español (España).
    </p>
  {:else if settings.voice === 'browser' && !compact && voiceState.names.length && !hasNaturalMale()}
    <p class="small muted">
      Мужского испанского голоса нормального качества нет — мужские роли прочитает женский голос. Можно скачать «Jorge»:
      Системные настройки → Универсальный доступ → Устная речь → Системный голос → Управлять голосами → Español (España).
    </p>
  {/if}
  {#if settings.voice === 'mac'}
    {#if conn.online && !conn.macAudio}
      <p class="small error">Сервер запущен без голоса Mac — реплики прочитает браузер.</p>
    {/if}
    <label class="row small"><input type="checkbox" bind:checked={settings.whisper} /> Проверять озвучку Whisper (медленнее: до 3 попыток на фразу)</label>
  {/if}
  <label class="row small">
    Скорость голоса браузера
    <input type="range" min="0.7" max="1.1" step="0.05" bind:value={settings.rate} />
    {settings.rate.toFixed(2)}
  </label>
  {#if !compact}
    <label class="row small"><input type="checkbox" bind:checked={settings.autoSend} /> Голосовой ответ отправлять сразу, без правки</label>
    <label class="row small"><input type="checkbox" bind:checked={settings.manualStop} /> Микрофон слушает, пока не нажмёте «стоп» (не обрывается на паузе)</label>
    {#if !canListen()}
      <p class="small error">Этот браузер не распознаёт речь — откройте страницу в Safari (или отвечайте текстом / диктовкой macOS).</p>
    {/if}
  {/if}
</div>

<style>
  .voice { display: flex; flex-direction: column; gap: 0.4rem; }
  input[type='range'] { width: 140px; }
</style>
