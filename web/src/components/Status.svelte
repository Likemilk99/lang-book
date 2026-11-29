<script lang="ts">
  import { conn } from '../lib/api.svelte'
</script>

<p class="status small muted">
  <span class="dot" class:on={conn.online}></span>
  {#if conn.online}
    Сервер на связи{conn.llm ? ` · тексты: ${conn.llm}` : ''} · {conn.macAudio ? 'голос Mac есть' : 'без голоса Mac'}
  {:else}
    Сервер не на связи — запустите Lectura Server.command
  {/if}
</p>

<style>
  .status { display: flex; align-items: center; gap: 0.45rem; }
  .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--danger); flex: none; }
  .dot.on { background: var(--good); }
</style>
