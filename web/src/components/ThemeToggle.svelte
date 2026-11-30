<script lang="ts">
  import { settings, type Theme } from '../lib/settings.svelte'

  const NEXT: Record<Theme, Theme> = { auto: 'dark', dark: 'light', light: 'auto' }
  const ICON: Record<Theme, string> = { auto: '🌓', light: '☀️', dark: '🌙' }
  const LABEL: Record<Theme, string> = { auto: 'как в системе', light: 'светлая', dark: 'тёмная' }
</script>

<button
  class="ghost theme"
  onclick={() => (settings.theme = NEXT[settings.theme])}
  title="Тема: {LABEL[settings.theme]}. Нажмите — {LABEL[NEXT[settings.theme]]}"
  aria-label="Тема: {LABEL[settings.theme]}"
>{ICON[settings.theme]}</button>

<style>
  .theme { padding: 0.2rem 0.45rem; font-size: 1.1rem; line-height: 1; flex: none; }
</style>
