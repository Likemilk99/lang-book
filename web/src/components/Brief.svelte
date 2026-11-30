<script lang="ts">
  // «Перед разговором»: goals, key words of the scene (the ones you are forgetting and new frequent ones are marked)
  // and reusable patterns, picked by the Mac with the first turn. The opening line waits until it is closed.
  import { chat, type ChatState } from '../lib/chat.svelte'
  import Modal from './Modal.svelte'
  import { fromChat, isSaved, saveCard } from '../lib/learn'
  import LearnButton from './LearnButton.svelte'
  import Speak from './Speak.svelte'

  let { st }: { st: ChatState } = $props()
  const started = $derived(st.messages.some((m) => m.mine))
  const close = () => chat.showBrief(false)
  const TAG: Record<string, string> = { review: 'повторить', new: 'новое' }
</script>

<Modal onclose={close} wide>
  <h1>{st.topic.emoji} {st.topic.title}</h1>
  {#if st.topic.goals?.length}
    <h3>Что нужно сделать:</h3>
    <ul class="goals">
      {#each st.topic.goals as g (g.id)}<li>{st.goalsDone.includes(g.id) ? '✓' : '○'} {g.ru}</li>{/each}
    </ul>
  {/if}
  {#if st.brief}
    {#if st.brief.words.length}
      <h3>Полезные слова (нажмите — послушать):</h3>
      <div class="wrap">
        {#each st.brief.words as w (w.es)}
          <span class="chip-wrap">
            <button class="chip {w.tag ?? ''}" onclick={() => chat.speak(w.es)}>
              <span class="es">{w.es}</span>
              {#if w.ru}<span class="ru">{w.ru}</span>{/if}
              {#if w.tag && TAG[w.tag]}<span class="ru tag">{TAG[w.tag]}</span>{/if}
            </button>
            <LearnButton label="＋" saved={isSaved(w.es)} onsave={() => saveCard(fromChat(w.es, w.ru ?? ''))} />
          </span>
        {/each}
      </div>
    {/if}
    {#if st.brief.phrases.length}
      <h3>Обороты:</h3>
      {#each st.brief.phrases as p (p.es)}
        <div class="row">
          <div class="grow"><div class="es">{p.es}</div>{#if p.ru}<div class="small muted">{p.ru}</div>{/if}</div>
          <Speak text={p.es} />
        </div>
      {/each}
    {/if}
  {:else if st.busy}
    <p class="row"><span class="spinner"></span> Mac подбирает слова и обороты для этой сцены…</p>
  {:else if st.error}
    <p class="error">{st.error}</p>
  {/if}
  <button class="primary" onclick={close}>{started ? 'Вернуться к разговору' : 'Начать разговор'}</button>
</Modal>

<style>
  .goals { margin: 0; padding-left: 0.2rem; list-style: none; }
  .chip.review { background: var(--review-soft); }
  .chip.new { background: var(--primary-soft); }
  .tag { font-weight: 600; }
  .chip-wrap { display: inline-flex; align-items: center; }
</style>
