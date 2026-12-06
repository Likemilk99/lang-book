// Settings of the web version, kept in this browser (localStorage). Not learning progress: nothing here
// goes to the phone or the server.
import type { TopicStat, Voice } from './types'

export type Theme = 'auto' | 'light' | 'dark'

const KEY = 'lectura.settings'

interface Settings {
  level: string
  voice: Voice
  whisper: boolean
  autoSend: boolean
  manualStop: boolean
  rate: number
  customTopic: string
  /** «auto» follows the system's light/dark appearance. */
  theme: Theme
  /** The last /chat/stats answer (for when the server is away). */
  stats: Record<string, TopicStat>
  /** Grammar: the level open in the topic list, reading exercises aloud (Prefs.grammarLevel / grammarAutoSpeak). */
  grammarLevel: string
  grammarAutoSpeak: boolean
}

const defaults: Settings = {
  level: 'A1',
  voice: 'browser',
  whisper: false,
  autoSend: false,
  manualStop: false,
  rate: 0.95,
  customTopic: '',
  theme: 'auto',
  stats: {},
  grammarLevel: 'A1',
  grammarAutoSpeak: true,
}

function load(): Settings {
  try {
    const saved = JSON.parse(localStorage.getItem(KEY) ?? '{}')
    delete saved.suggested // kept on the server since «Тема дня»
    return { ...defaults, ...saved }
  } catch {
    return { ...defaults }
  }
}

export const settings: Settings = $state(load())

$effect.root(() => {
  $effect(() => {
    localStorage.setItem(KEY, JSON.stringify(settings))
  })
  // index.html applies the saved theme before the first paint; this keeps it in sync with the toggle.
  $effect(() => {
    if (settings.theme === 'auto') delete document.documentElement.dataset.theme
    else document.documentElement.dataset.theme = settings.theme
  })
})
