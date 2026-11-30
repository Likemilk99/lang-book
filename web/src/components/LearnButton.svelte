<script lang="ts">
  // «＋ учить» → the card goes to review (an op for the phone); «✓» once it is there. Hidden until the phone's data
  // has reached this server (without it the web version doesn't know the cards).
  import { progress } from '../lib/progress.svelte'

  let { saved, onsave, label = '＋ учить' }: { saved: boolean; onsave: () => void; label?: string } = $props()
</script>

{#if progress.loaded && !progress.empty}
  {#if saved}<span class="small saved" title="Уже в повторении">✓</span>
  {:else}<button class="ghost small learn" onclick={onsave}>{label}</button>{/if}
{/if}

<style>
  .saved { color: var(--good); font-weight: 700; padding: 0 0.4rem; }
  .learn { white-space: nowrap; }
</style>
