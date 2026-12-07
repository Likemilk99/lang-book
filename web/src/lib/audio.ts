// Sound in the browser: the Mac's clips (Qwen3-TTS WAV) and the system Spanish voice (speechSynthesis).
// Safari plays sound only after a click: unlock() runs inside click handlers, and every clip then plays
// through the same <audio> element, which stays unlocked.

import { pickVoice } from './voices.svelte'

const player = new Audio()
let unlocked = false
const SILENCE = 'data:audio/wav;base64,UklGRiQAAABXQVZFZm10IBAAAAABAAEAESsAACJWAAACABAAZGF0YQAAAAA='

/** Call from a click: lets later sound play without one. */
export function unlock(): void {
  if (unlocked) return
  unlocked = true
  player.src = SILENCE
  player.play().catch(() => {})
  try {
    speechSynthesis.speak(new SpeechSynthesisUtterance(''))
  } catch {
    /* no speechSynthesis */
  }
}

let finish: (() => void) | null = null

/** Plays one clip to the end (or until stop()). */
export function playUrl(url: string, rate = 1): Promise<void> {
  stop()
  return new Promise((resolve) => {
    const done = () => {
      player.onended = player.onerror = null
      if (finish === done) finish = null
      resolve()
    }
    finish = done
    player.onended = done
    player.onerror = done
    player.src = url
    player.defaultPlaybackRate = rate
    player.playbackRate = rate
    player.play().catch(done)
  })
}

// ---------------------------------------------------------------- system voice

/** Says the text with the system voice; resolves when done (or stopped). */
export function say(text: string, gender = 'f', rate = 0.95): Promise<void> {
  stop()
  if (typeof speechSynthesis === 'undefined' || !text.trim()) return Promise.resolve()
  return new Promise((resolve) => {
    const u = new SpeechSynthesisUtterance(text)
    u.lang = 'es-ES'
    u.rate = rate
    const v = pickVoice(gender)
    if (v) u.voice = v
    const done = () => {
      if (finish === done) finish = null
      resolve()
    }
    finish = done
    u.onend = done
    u.onerror = done
    speechSynthesis.speak(u)
  })
}

/** A clip or the system voice is playing now (the study timer counts that time without clicks). */
export function playing(): boolean {
  const clip = !player.paused && !player.ended && player.src !== SILENCE
  return clip || (typeof speechSynthesis !== 'undefined' && speechSynthesis.speaking)
}

/** Silence everything now. */
export function stop(): void {
  player.pause()
  if (typeof speechSynthesis !== 'undefined') speechSynthesis.cancel()
  const f = finish
  finish = null
  f?.()
}
