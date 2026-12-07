// Speech recognition through the Web Speech API. In Safari it is Apple's own recognizer (the one dictation and
// Siri use); Chrome would send the audio to Google. Spanish (Spain) regardless of the system language.

interface RecognitionResult { isFinal: boolean; length: number; [i: number]: { transcript: string } }
interface RecognitionEvent { resultIndex: number; results: { length: number; [i: number]: RecognitionResult } }
interface Recognition {
  lang: string
  continuous: boolean
  interimResults: boolean
  maxAlternatives: number
  onresult: ((e: RecognitionEvent) => void) | null
  onerror: ((e: { error: string }) => void) | null
  onend: (() => void) | null
  start(): void
  stop(): void
  abort(): void
}

type Ctor = new () => Recognition
const w = globalThis as unknown as { SpeechRecognition?: Ctor; webkitSpeechRecognition?: Ctor }
const Impl: Ctor | undefined = w.SpeechRecognition ?? w.webkitSpeechRecognition

export const canListen = (): boolean => Impl !== undefined

const ERRORS: Record<string, string> = {
  'not-allowed': 'Нет доступа к микрофону: разрешите его для этого сайта в настройках браузера',
  'service-not-allowed':
    'Распознавание речи выключено: включите «Диктовку» в Системных настройках → Клавиатура и разрешите Safari распознавание речи',
  'audio-capture': 'Микрофон не найден',
  network: 'Распознаванию нужен интернет',
  'language-not-supported': 'Испанский (Испания) не поддерживается этим браузером',
}

export interface ListenHandlers {
  onPartial(text: string): void
  /** Alternatives, best first (can be empty when nothing was heard). */
  onFinal(alternatives: string[]): void
  onError(message: string): void
}

/** Limit of one answer in the manual mode (as SpeechInput.MAX_MANUAL_MS on the phone). */
export const MAX_MANUAL_MS = 60_000

const clean = (parts: string[]): string => parts.join(' ').replace(/\s+/g, ' ').trim()

/**
 * One answer: starts listening, reports the text as it grows and the final variants.
 * manual = keep listening through pauses until stop() (otherwise it ends at the first pause). Browsers end even a
 * continuous session after some silence: then it quietly starts again and the pieces are joined, up to maxMs.
 * Returns stop (finish with a result) and cancel (finish without one).
 */
export function listen(h: ListenHandlers, manual = false, maxMs = MAX_MANUAL_MS): { stop(): void; cancel(): void } {
  if (!Impl) {
    h.onError('Этот браузер не умеет распознавать речь — откройте страницу в Safari')
    return { stop() {}, cancel() {} }
  }
  const Rec = Impl
  const startedAt = Date.now()
  let earlier: string[] = [] // text of the sessions that ended at a pause (manual mode)
  let finals: string[] = [] // final text of the current session's segments
  let heard = '' // all the current session's text, interim included
  let last: RecognitionResult | null = null
  let stopped = false
  let cancelled = false
  let failed = false
  let quickEnds = 0
  let r: Recognition

  function finish() {
    const head = clean([...earlier, ...finals.slice(0, -1)])
    const alts: string[] = []
    const tail = last
    if (tail) for (let i = 0; i < tail.length; i++) alts.push(clean([head, tail[i].transcript]))
    else if (earlier.length) alts.push(clean(earlier))
    h.onFinal(alts.filter(Boolean))
  }

  function begin() {
    const begunAt = Date.now()
    finals = []
    heard = ''
    last = null
    r = new Rec()
    r.lang = 'es-ES'
    r.continuous = manual
    r.interimResults = true
    r.maxAlternatives = 3
    r.onresult = (e) => {
      const done: string[] = []
      let interim = ''
      for (let i = 0; i < e.results.length; i++) {
        const res = e.results[i]
        if (res.isFinal) done.push(res[0].transcript)
        else interim += res[0].transcript
        last = res
      }
      finals = done
      heard = clean([...done, interim])
      h.onPartial(clean([...earlier, heard]))
    }
    r.onerror = (e) => {
      if (cancelled || e.error === 'aborted' || e.error === 'no-speech') return
      failed = true
      h.onError(ERRORS[e.error] ?? `Распознавание не удалось (${e.error})`)
    }
    r.onend = () => {
      if (cancelled || failed) return
      // A pause to think: keep what was said and listen on. A browser that ends at once again and again
      // is not listening at all: then finish.
      quickEnds = Date.now() - begunAt < 1000 ? quickEnds + 1 : 0
      if (manual && !stopped && Date.now() - startedAt < maxMs && quickEnds < 5) {
        if (heard) earlier = [...earlier, heard]
        try {
          begin()
          return
        } catch {
          // fall through: finish with what was heard
        }
      }
      finish()
    }
    r.start()
  }

  try {
    begin()
  } catch {
    h.onError('Не удалось включить распознавание речи')
    return { stop() {}, cancel() {} }
  }
  return {
    stop: () => {
      stopped = true
      r.stop()
    },
    cancel: () => {
      cancelled = true
      r.abort()
    },
  }
}
