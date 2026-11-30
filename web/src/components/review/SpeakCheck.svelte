<script lang="ts">
  // Checking a spoken answer: the mic → right (on) or a breakdown: what was heard, the right answer (with the
  // voice), «Ещё раз» / «Я сказал правильно» / give up — SpeakCheck in SpeakExercises.kt.
  import { stop as stopAudio, unlock } from '../../lib/audio'
  import { compare, type MatchResult } from '../../lib/match'
  import type { Answer } from '../../lib/session.svelte'
  import { session } from '../../lib/session.svelte'
  import { listen } from '../../lib/speech'

  let { expected, cardRef, giveUp = 'Не знаю', onanswer }: { expected: string; cardRef: string; giveUp?: string; onanswer: (a: Answer) => void } = $props()

  let retried = $state(false)
  let failed: MatchResult | null = $state(null)
  let heard = $state('')
  let error = $state('')
  let rec: { stop(): void; cancel(): void } | null = $state(null)

  $effect(() => () => rec?.cancel())

  export function toggle() {
    if (rec) return rec.stop()
    if (failed) return
    unlock()
    stopAudio()
    error = ''
    heard = ''
    rec = listen({
      onPartial: (t) => (heard = t),
      onFinal: (alts) => {
        rec = null
        const r = compare(expected, alts)
        if (r.passed) onanswer(retried ? { outcome: 'hard', note: 'Со второй попытки' } : { outcome: 'correct' })
        else {
          failed = r
          session.onAnswerShown(expected, cardRef)
        }
      },
      onError: (m) => {
        rec = null
        error = m
      },
    })
  }
</script>

{#if !failed}
  <button class="mic big" class:on={rec} onclick={toggle}>{rec ? '■ Готово' : '🎤 Сказать (⌥ пробел)'}</button>
  {#if heard}<p class="center muted">{heard}</p>{/if}
  {#if error}<p class="center small error">{error}</p>{/if}
{:else}
  <div class="card failed">
    <p>{failed.heard ? `Распознано: «${failed.heard}»` : 'Ничего не распознано'}</p>
    <p class="small muted">Правильно:</p>
    <div class="row">
      <h2 class="grow">{expected}</h2>
      <button class="ghost" onclick={() => session.speakEs(expected, cardRef)}>🔊</button>
    </div>
  </div>
  <div class="row">
    <button class="grow big" onclick={() => { stopAudio(); retried = true; failed = null; heard = '' }}>Ещё раз</button>
    <button class="grow big primary" onclick={() => onanswer(retried ? { outcome: 'hard', note: 'Засчитано по вашей оценке' } : { outcome: 'correct', note: 'Засчитано по вашей оценке' })}>Я сказал правильно</button>
  </div>
{/if}
<button class="ghost giveup" onclick={() => onanswer({ outcome: 'wrong' })}>{giveUp}</button>

<style>
  .big { padding: 0.8rem 1rem; font-size: 1.05rem; }
  .mic { width: 100%; }
  .mic.on { background: var(--danger); color: #fff; border-color: var(--danger); }
  .center { text-align: center; }
  .failed { display: flex; flex-direction: column; gap: 0.3rem; background: var(--review-soft); }
  .giveup { width: 100%; }
</style>
