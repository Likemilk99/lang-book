<script lang="ts">
  import type { Snippet } from 'svelte'

  let { onclose, wide = false, children }: { onclose: () => void; wide?: boolean; children: Snippet } = $props()

  function key(e: KeyboardEvent) {
    if (e.key === 'Escape') onclose()
  }
</script>

<svelte:window onkeydown={key} />

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
<div class="backdrop" onclick={(e) => e.target === e.currentTarget && onclose()}>
  <div class="sheet card" class:wide role="dialog" aria-modal="true">
    {@render children()}
  </div>
</div>

<style>
  .backdrop {
    position: fixed; inset: 0; z-index: 10;
    background: rgb(0 0 0 / 0.35);
    display: flex; align-items: center; justify-content: center; padding: 1rem;
  }
  .sheet {
    width: min(560px, 100%); max-height: min(86vh, 900px); overflow: auto;
    display: flex; flex-direction: column; gap: 0.7rem; padding: 1.2rem 1.3rem;
  }
  .sheet.wide { width: min(720px, 100%); }
</style>
