<script lang="ts">
  // How fresh the phone's data is, and what waits for the phone (docs/progress-sync.md).
  import { progress } from '../lib/progress.svelte'

  function ago(ms: number): string {
    const min = Math.round((Date.now() - ms) / 60000)
    if (min < 1) return 'только что'
    if (min < 60) return `${min} мин назад`
    const h = Math.round(min / 60)
    if (h < 24) return `${h} ч назад`
    return `${Math.round(h / 24)} дн. назад`
  }
</script>

{#if progress.loaded && !progress.empty}
  <p class="small muted sync">
    📱 Данные телефона: {ago(progress.phoneAt)}.
    {#if progress.pending}Ждут телефона: {progress.pending} {progress.pending === 1 ? 'действие' : 'действий'} — он заберёт их дома.{/if}
    {#if progress.unsent}<span class="error">Не отправлено на сервер: {progress.unsent}.</span>{/if}
  </p>
{/if}

<style>
  .sync { line-height: 1.4; }
</style>
