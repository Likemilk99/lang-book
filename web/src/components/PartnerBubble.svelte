<script lang="ts">
  // A partner's line: click — translation, unknown words, and «разобрать слово» (any word explained by the Mac).
  import { chat, type ChatMsg } from '../lib/chat.svelte'
  import { fromChat, isSaved, saveCard, savePhrases } from '../lib/learn'
  import { sec, tokens } from '../lib/text'
  import LearnButton from './LearnButton.svelte'
  import type { WordInfo } from '../lib/types'

  let { m }: { m: ChatMsg } = $props()
  let open = $state(false)
  let picked: string | null = $state(null)
  let info: WordInfo | null = $state(null)
  let looking = $state(false)

  const timing = $derived(
    [
      m.firstMs ? `текст ${sec(m.firstMs)} с` : '',
      m.audioMs?.length ? `голос Mac ${m.audioMs.map(sec).join(' + ')} с${m.whisper ? ' (Whisper)' : ''}` : '',
    ]
      .filter(Boolean)
      .join(' · '),
  )

  async function pick(t: string) {
    picked = t
    info = null
    looking = true
    info = await chat.lookupWord(t, m.text)
    looking = false
  }
</script>

<div class="bubble partner">
  <button class="text" disabled={m.pending} onclick={() => (open = !open)}>{m.text || '…'}</button>
  {#if open && !m.pending}
    {#if m.ru}<p class="muted">{m.ru}</p>{/if}
    {#each m.words ?? [] as w (w.es)}
      <div class="row small">
        <i class="grow">{w.es} — {w.ru}</i>
        <LearnButton saved={isSaved(w.es)} onsave={() => saveCard(fromChat(w.es, w.ru ?? '', w.form ?? '', m.text, m.ru ?? ''))} />
      </div>
    {/each}
    <p class="small muted">Нажмите на слово, чтобы разобрать его:</p>
    <div class="wrap">
      {#each tokens(m.text) as t (t)}
        <button class="chip tok" class:on={t === picked} onclick={() => pick(t)}>{t}</button>
      {/each}
    </div>
    {#if picked}
      {#if looking}
        <p class="row small"><span class="spinner"></span> «{picked}»: спрашиваю Mac…</p>
      {:else if !info}
        <p class="small">«{picked}»: не удалось разобрать (сервер не на связи?)</p>
      {:else}
        <div class="row">
          <div class="grow">
          <div class="es">{info.es} — {info.ru}</div>
          {#if (info.form_ru && picked.toLowerCase() !== info.es) || info.note_ru}
            <div class="small">
              {[info.form_ru && picked.toLowerCase() !== info.es ? `«${picked}» = ${info.form_ru}` : '', info.note_ru]
                .filter(Boolean)
                .join(' · ')}
            </div>
          {/if}
          </div>
          <LearnButton saved={isSaved(info.es)} onsave={() => saveCard(fromChat(info!.es, info!.ru ?? '', picked ?? '', m.text, m.ru ?? ''))} />
        </div>
      {/if}
    {/if}
  {/if}
  {#if open && !m.pending}
    <div class="row small"><span class="grow muted">Вся фраза</span><LearnButton saved={isSaved(m.text)} onsave={() => savePhrases([{ es: m.text, ru: m.ru ?? '' }], chat.learnLabel)} /></div>
  {/if}
  {#if !m.pending}
    <div class="row small muted">
      <button class="ghost small" title="Послушать" onclick={() => chat.replay(m)}>🔊</button>
      {timing}{!open && m.ru ? ' · нажмите — перевод' : ''}
    </div>
  {/if}
</div>

<style>
  .bubble { max-width: min(560px, 85%); align-self: flex-start; display: flex; flex-direction: column; gap: 0.35rem;
    background: var(--surface-2); border-radius: 16px 16px 16px 4px; padding: 0.6rem 0.9rem 0.3rem; }
  .text { all: unset; cursor: pointer; font-size: 1.08rem; white-space: pre-wrap; }
  .text:disabled { cursor: default; }
  .tok { font-size: 0.85rem; padding: 0.1rem 0.45rem; }
</style>
