<script lang="ts">
  // Text with **bold** (GrammarCommon.richText); `paras` splits it into paragraphs and bullets (RichParagraphs).
  import { paragraphs, richHtml } from '../../lib/grammar'

  let { text, paras = false }: { text: string; paras?: boolean } = $props()
</script>

{#if paras}
  {#each paragraphs(text) as p, i (i)}
    <p class="para">{@html richHtml(p)}</p>
  {/each}
{:else}
  {@html richHtml(text)}
{/if}

<style>
  .para { white-space: pre-line; }
  .para + .para { margin-top: 0.6rem; }
</style>
