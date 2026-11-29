// Spanish (Spain) voices of the system for the browser voice. Browsers fill the list a moment after the page
// loads (Safari sometimes without a «voiceschanged» event), so it is kept here as state and polled for a while.

export const voiceState = $state({
  /** The list has been read at least once with something in it, or the polling gave up. */
  loaded: false,
  /** es-ES voices (or any Spanish ones when there are no es-ES). */
  names: [] as string[],
})

let list: SpeechSynthesisVoice[] = []

function read(): void {
  if (typeof speechSynthesis === 'undefined') {
    voiceState.loaded = true
    return
  }
  const all = speechSynthesis.getVoices()
  const spain = all.filter((v) => v.lang.replace('_', '-').toLowerCase() === 'es-es')
  list = spain.length ? spain : all.filter((v) => v.lang.toLowerCase().startsWith('es'))
  voiceState.names = list.map((v) => v.name)
  if (all.length) voiceState.loaded = true
}

if (typeof speechSynthesis !== 'undefined') {
  speechSynthesis.addEventListener('voiceschanged', read)
  read()
  let tries = 0
  const poll = setInterval(() => {
    read()
    if (voiceState.loaded || ++tries > 20) {
      voiceState.loaded = true
      clearInterval(poll)
    }
  }, 250)
}

/** Male Spanish voices on macOS and iOS; every other one counts as female. */
const MALE = /jorge|juan|diego|carlos|pablo|álvaro|alvaro|eddy|reed|rocko|grandpa|enrique|alberto/i
/** macOS «Eloquence» voices: robotic, bad as a pronunciation model — only when nothing else is there. */
const ROBOTIC = /^(eddy|flo|grandma|grandpa|reed|rocko|sandy|shelley)\b/i
const GOOD = /premium|enhanced|mejorad|siri/i

/**
 * The best voice for a character: a natural voice of the wrong gender (Mónica for a waiter) beats a robotic one
 * of the right gender. Premium / Enhanced voices first when downloaded.
 */
export function pickVoice(gender = 'f'): SpeechSynthesisVoice | undefined {
  if (!list.length) read()
  const score = (v: SpeechSynthesisVoice) =>
    (GOOD.test(v.name) ? 0 : ROBOTIC.test(v.name) ? 4 : 1) + (MALE.test(v.name) === (gender === 'm') ? 0 : 2)
  return [...list].sort((a, b) => score(a) - score(b))[0]
}

/** Is there a natural (not robotic) male voice? Otherwise male characters speak with a female one. */
export const hasNaturalMale = (): boolean => voiceState.names.some((n) => MALE.test(n) && !ROBOTIC.test(n))
