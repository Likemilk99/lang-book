<script lang="ts">
  import { chat } from '../lib/chat.svelte'

  let { text }: { text: string } = $props()
</script>

<button class="ghost small speak" title="Послушать" onclick={() => chat.speak(text.replace('…', ''))}>🔊</button>

<style>
  .speak { padding: 0.1rem 0.35rem; }
</style>
