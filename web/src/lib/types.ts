// Contracts with pipeline/server.py and pipeline/chat.py — the same as model/LiveChat.kt in the Android app.

export interface ChatGoal { id: string; ru: string }
export interface ChatPair { es: string; ru?: string }

export interface ChatTopic {
  id: string
  emoji?: string
  title: string
  scene: string
  role: string
  gender?: string
  usted?: boolean
  goals?: ChatGoal[]
  vocab?: string[]
  /** A suggested topic («Для вас»): the words the scene is built to teach. */
  targets?: ChatPair[]
  why?: string
  /** The day it was suggested (yyyy-MM-dd). */
  day?: string
}

export interface StoryEpisode extends ChatTopic {
  teaser?: string
  done?: boolean
  unlocked?: boolean
}

export interface StoryChain {
  id: string
  title?: string
  emoji?: string
  premise_ru?: string
  episodes: StoryEpisode[]
  /** Index of the current episode (= episodes.length when the story is finished). */
  current: number
}

export interface TopicStat { count: number; last: number; best: number; goals: number; turns?: number }

export interface ChatWord { es: string; ru?: string; form?: string }
export interface BriefWord { es: string; ru?: string; tag?: string }
export interface ChatBrief { words: BriefWord[]; phrases: ChatPair[] }

export interface ChatReply {
  chat: string
  turn: number
  reply: string
  ru?: string
  fix?: ChatPair | null
  hints?: ChatPair[]
  chunks?: ChatPair[]
  sample?: ChatPair | null
  words?: ChatWord[]
  goals_done?: string[]
  end?: boolean
  brief?: ChatBrief | null
  sentences?: number
  audio?: boolean
  firstMs?: number
  totalMs?: number
}

export interface WordInfo { es: string; ru?: string; form_ru?: string; note_ru?: string }
export interface AskAnswer { options?: ChatPair[]; note_ru?: string; example?: ChatPair | null; word?: WordInfo | null }

export interface VocabWord { l: string; ru: string }

export type Voice = 'none' | 'browser' | 'mac'
