<script lang="ts">
  import { chat, type ChatState } from '../lib/chat.svelte'
  import Modal from './Modal.svelte'
  import Speak from './Speak.svelte'

  let { st, onclose }: { st: ChatState; onclose: () => void } = $props()
  const fixes = $derived(
    st.messages.flatMap((m) => (m.fix ? [m.fix] : [])).filter((f, i, all) => all.findIndex((x) => x.es.toLowerCase() === f.es.toLowerCase()) === i),
  )
  const said = $derived(st.messages.filter((m) => m.mine && !m.failed).length)
  const goals = $derived(st.topic.goals ?? [])
</script>

<Modal {onclose}>
  <h1>Итог разговора</h1>
  <p>Ваших реплик: {said}</p>
  {#if goals.length}
    <p>Цели: {goals.filter((g) => st.goalsDone.includes(g.id)).length} из {goals.length}</p>
    {#each goals as g (g.id)}<p>{st.goalsDone.includes(g.id) ? '✓' : '○'} {g.ru}</p>{/each}
  {/if}
  {#if fixes.length}
    <h3>Как сказать лучше:</h3>
    {#each fixes as f (f.es)}
      <div class="row">
        <div class="grow"><div>• {f.es}</div>{#if f.ru}<div class="small muted">{f.ru}</div>{/if}</div>
        <Speak text={f.es} />
      </div>
    {/each}
    <p class="small muted">Сохранить фразы в повторение пока можно только на телефоне.</p>
  {/if}
  <div class="row end">
    <button onclick={onclose}>Продолжить</button>
    <button class="primary" onclick={() => { onclose(); chat.end() }}>Закончить</button>
  </div>
</Modal>

<style>
  .end { justify-content: flex-end; }
</style>
