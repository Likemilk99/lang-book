<script lang="ts">
  import type { ChatMsg } from '../lib/chat.svelte'
  import { chat } from '../lib/chat.svelte'
  import { isSaved, savePhrases } from '../lib/learn'
  import LearnButton from './LearnButton.svelte'
  import Speak from './Speak.svelte'

  let { m }: { m: ChatMsg } = $props()
</script>

<div class="mine">
  <div class="bubble">{m.text}</div>
  {#if m.failed}<span class="small error">не дошло до сервера</span>{/if}
  {#if m.fix}
    <div class="fix row">
      <div>
        <div class="es">✏️ {m.fix.es}</div>
        {#if m.fix.ru}<div class="small muted">{m.fix.ru}</div>{/if}
      </div>
      <Speak text={m.fix.es} />
      <LearnButton saved={isSaved(m.fix.es)} onsave={() => savePhrases([{ es: m.fix!.es, ru: m.fix!.ru ?? '' }], chat.learnLabel)} />
    </div>
  {/if}
</div>

<style>
  .mine { align-self: flex-end; display: flex; flex-direction: column; align-items: flex-end; gap: 0.25rem; max-width: min(560px, 85%); }
  .bubble { background: var(--primary-soft); border-radius: 16px 16px 4px 16px; padding: 0.6rem 0.9rem; font-size: 1.08rem; white-space: pre-wrap; }
  .fix { align-items: flex-start; }
</style>
