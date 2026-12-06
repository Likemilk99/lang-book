// Reading grammar exercises aloud with the browser voice (Player.speakWithPauses / speakOnce on the phone).
import * as audio from './audio'

let generation = 0

/** Read the parts with a pause between them (a pause in each gap); a newer call or [stopSpeech] cuts it. */
export async function speakParts(parts: string[], pauseMs = 1100): Promise<void> {
  const gen = ++generation
  audio.stop()
  for (let i = 0; i < parts.length; i++) {
    if (gen !== generation) return
    if (i > 0) await new Promise((r) => setTimeout(r, pauseMs))
    if (gen !== generation) return
    if (parts[i].replace(/[\s.,;:!?¡¿…"«»—-]/g, '')) await audio.say(parts[i].trim())
  }
}

export const speakOnce = (text: string): Promise<void> => speakParts([text])

export function stopSpeech(): void {
  generation++
  audio.stop()
}
