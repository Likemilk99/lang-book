<script lang="ts">
  // The microphone: recognized text goes into the reply field (it can be edited before sending).
  // A change of stopKey (a line was sent) ends listening without a result.
  import { chat } from '../lib/chat.svelte'
  import { stop as stopAudio, unlock } from '../lib/audio'
  import { listen } from '../lib/speech'
  import { settings } from '../lib/settings.svelte'

  let {
    enabled,
    stopKey,
    onpartial,
    onfinal,
    onerror,
  }: {
    enabled: boolean
    stopKey: number
    onpartial: (t: string) => void
    onfinal: (t: string) => void
    onerror: (msg: string) => void
  } = $props()

  let session: { stop(): void; cancel(): void } | null = $state(null)

  $effect(() => {
    void stopKey
    return () => {
      session?.cancel()
      session = null
    }
  })

  export function toggle() {
    if (session) {
      session.stop()
      return
    }
    if (!enabled) return
    unlock()
    chat.stopAudio()
    stopAudio()
    session = listen(
      {
        onPartial: onpartial,
        onFinal: (alts) => {
          session = null
          if (alts[0]) onfinal(alts[0])
        },
        onError: (msg) => {
          session = null
          onerror(msg)
        },
      },
      settings.manualStop,
    )
  }
</script>

<button
  class="mic"
  class:on={session}
  disabled={!enabled && !session}
  title={session ? 'Закончить (⌥ пробел)' : 'Сказать (⌥ пробел)'}
  onclick={toggle}>{session ? '■' : '🎤'}</button>

<style>
  .mic { width: 2.6rem; height: 2.6rem; border-radius: 50%; padding: 0; font-size: 1.1rem; flex: none; }
  .mic.on { background: var(--danger); color: #fff; border-color: var(--danger); animation: pulse 1.2s ease-in-out infinite; }
  @keyframes pulse { 50% { opacity: 0.7; } }
</style>
