<script lang="ts">
  // The topic's stage as dots (GrammarCommon.StageDots): green from the «mastered» stage on.
  import { MASTERED_STAGE, MAX_STAGE } from '../../lib/grammar'

  let { stage, max = MAX_STAGE }: { stage: number; max?: number } = $props()
</script>

<span class="dots" title="Ступень {stage} из {MAX_STAGE}">
  {#each { length: max } as _, i (i)}
    <span class="dot" class:on={i + 1 <= stage} class:good={i + 1 <= stage && stage >= MASTERED_STAGE && i + 1 >= MASTERED_STAGE}></span>
  {/each}
</span>

<style>
  .dots { display: inline-flex; gap: 3px; vertical-align: middle; }
  .dot { width: 9px; height: 9px; border-radius: 50%; background: var(--border); }
  .dot.on { background: var(--primary); }
  .dot.good { background: var(--good); }
</style>
