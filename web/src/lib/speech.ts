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

/**
 * One answer: starts listening, reports the text as it grows and the final variants.
 * manual = keep listening through pauses until stop() (otherwise it ends at the first pause).
 * Returns stop (finish with a result) and cancel (finish without one).
 */
export function listen(h: ListenHandlers, manual = false): { stop(): void; cancel(): void } {
  if (!Impl) {
    h.onError('Этот браузер не умеет распознавать речь — откройте страницу в Safari')
    return { stop() {}, cancel() {} }
  }
  const r = new Impl()
  r.lang = 'es-ES'
  r.continuous = manual
  r.interimResults = true
  r.maxAlternatives = 3
  let finals: string[] = [] // final text of earlier segments (continuous mode)
  let last: RecognitionResult | null = null
  let cancelled = false
  let failed = false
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
    h.onPartial([...done, interim].join(' ').replace(/\s+/g, ' ').trim())
  }
  r.onerror = (e) => {
    if (cancelled || e.error === 'aborted' || e.error === 'no-speech') return
    failed = true
    h.onError(ERRORS[e.error] ?? `Распознавание не удалось (${e.error})`)
  }
  r.onend = () => {
    if (cancelled || failed) return
    const head = finals.slice(0, -1).join(' ')
    const alts: string[] = []
    const tail = last
    if (tail) for (let i = 0; i < tail.length; i++) alts.push(`${head} ${tail[i].transcript}`.replace(/\s+/g, ' ').trim())
    h.onFinal(alts.filter(Boolean))
  }
  r.start()
  return {
    stop: () => r.stop(),
    cancel: () => {
      cancelled = true
      r.abort()
    },
  }
}
