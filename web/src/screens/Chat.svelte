<script lang="ts">
  import { chat } from '../lib/chat.svelte'
  import ChatSetup from './ChatSetup.svelte'
  import ChatRoom from './ChatRoom.svelte'
</script>

{#if chat.st}
  <ChatRoom st={chat.st} />
{:else}
  <ChatSetup />
{/if}
