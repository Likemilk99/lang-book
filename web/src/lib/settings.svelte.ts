// Settings of the web version, kept in this browser (localStorage). Not learning progress: nothing here
// goes to the phone or the server.
import type { TopicStat, Voice } from './types'

const KEY = 'lectura.settings'

interface Settings {
  level: string
  voice: Voice
  whisper: boolean
  autoSend: boolean
  manualStop: boolean
  rate: number
  customTopic: string
  /** The last /chat/stats answer (for when the server is away). */
  stats: Record<string, TopicStat>
}

const defaults: Settings = {
  level: 'A1',
  voice: 'browser',
  whisper: false,
  autoSend: false,
  manualStop: false,
  rate: 0.95,
  customTopic: '',
  stats: {},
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
})
