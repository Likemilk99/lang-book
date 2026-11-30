// «Живой разговор» in the browser — the same flow as data/LiveChat.kt on the phone.
//
// A line goes out as POST and waits for the whole turn (reply, translation, fix, hints); while the model writes,
// the WebSocket brings the text as it grows and finished sentences, which the browser voice reads at once, or
// (with the Mac voice) a clip per sentence. Nothing is written to the learning progress: the server keeps its own
// journal of the conversation, as it does for the phone.
import { ApiError, conn, onEvent, post, type ServerEvent } from './api.svelte'
import * as audio from './audio'
import { progress } from './progress.svelte'
import { settings } from './settings.svelte'
import { dropNumberGloss, newId, today } from './text'
import { TOPICS } from './topics'
import type {
  AskAnswer,
  ChatBrief,
  ChatPair,
  ChatReply,
  ChatTopic,
  ChatWord,
  StoryChain,
  TopicStat,
  Voice,
  WordInfo,
} from './types'

export interface ChatMsg {
  key: number
  mine: boolean
  text: string
  ru?: string
  /** For the learner's line: how to say it right. */
  fix?: ChatPair | null
  words?: ChatWord[]
  /** The partner is still «typing». */
  pending?: boolean
  /** Didn't reach the server — can be retried. */
  failed?: boolean
  /** How long the Mac voiced each sentence, ms. */
  audioMs?: number[]
  whisper?: boolean
  firstMs?: number
  totalMs?: number
}

export interface ChatAsk { id: number; q: string; answer?: AskAnswer; error?: string }

export interface ChatState {
  id: string
  topic: ChatTopic
  level: string
  messages: ChatMsg[]
  busy: boolean
  hints: ChatPair[]
  chunks: ChatPair[]
  sample: ChatPair | null
  brief: ChatBrief | null
  /** «Перед разговором» is open (at the start; 📋 reopens it). */
  briefOpen: boolean
  asks: ChatAsk[]
  goalsDone: string[]
  ended: boolean
  error: string
}

interface Play { turn: number; text: string; url?: string }

export const LEVELS = ['A0', 'A1', 'A2', 'B1']
const SUGGEST_N = 4

class LiveChat {
  st: ChatState | null = $state(null)
  stats: Record<string, TopicStat> = $state(settings.stats)
  chains: StoryChain[] = $state([])
  chainBusy = $state(false)
  chainError = $state('')
  /** «Для вас»: kept on the server (suggested on the phone or here), newest first. */
  suggested: ChatTopic[] = $state([])
  suggesting = $state(false)
  suggestError = $state('')
  /** «Тема дня»: the newest suggestion not practised yet. */
  topicOfDay: ChatTopic | null = $derived(this.suggested.find((t) => !this.stats[t.id]) ?? null)
  private autoTried = false

  /** The last turn that came back whole (older events are ignored). */
  private serverTurn = 0
  /** The turn whose sentences may play now (-1 — nothing). */
  private playTurn = -1
  private turnVoice: Voice = 'none'
  private turnWhisper = false
  /** The whole reply already went to the browser voice (sentences didn't come over the WebSocket in time). */
  private wholeQueued = false
  /** Clips download in parallel but queue strictly in order. */
  private lastDownload: Promise<void> = Promise.resolve()
  private sentences = new Map<number, string>()
  private msgClips = new Map<number, string[]>()
  private nextKey = 0
  private nextAsk = 0
  private queue: Play[] = []
  private wake: (() => void) | null = null
  /** The opening line waits until «Перед разговором» is closed. */
  private held = false
  private release: (() => void) | null = null
  private generation = 0
  private unsubscribe: (() => void) | null = null

  // ---------------------------------------------------------------- topics, stats, stories

  async refreshStats(): Promise<void> {
    const r = await post<{ topics: Record<string, TopicStat> }>('/chat/stats').catch(() => null)
    if (!r) return
    this.stats = r.topics
    settings.stats = r.topics
  }

  async refreshChains(): Promise<void> {
    const r = await post<{ chains: StoryChain[] }>('/chat/chains').catch(() => null)
    if (r) this.chains = r.chains
  }

  /** «Новая история»: the Mac writes a story from the learner's gaps and life (~30–60 s). */
  async newChain(level: string): Promise<void> {
    if (this.chainBusy) return
    this.chainBusy = true
    this.chainError = ''
    try {
      await post('/chat/chain/new', { level })
      await this.refreshChains()
    } catch (e) {
      this.chainError = e instanceof ApiError && e.status === 502 ? 'Mac не смог придумать историю' : errorText(e)
    } finally {
      this.chainBusy = false
    }
  }

  async deleteChain(id: string): Promise<void> {
    await post('/chat/chain/delete', { id }).catch(() => null)
    await this.refreshChains()
  }

  async refreshSuggested(): Promise<void> {
    const r = await post<{ topics: ChatTopic[] }>('/chat/suggested').catch(() => null)
    if (r) this.suggested = r.topics
  }

  /** «Предложить темы»: scenes from the learner's gaps (~20 s). The server keeps them for the phone and the web. */
  async suggest(level: string): Promise<void> {
    if (this.suggesting) return
    this.suggesting = true
    this.suggestError = ''
    try {
      const have = [...TOPICS, ...this.suggested].map((t) => t.title)
      const r = await post<{ topics: ChatTopic[] }>('/chat/suggest', { level, have, n: SUGGEST_N })
      if (!r.topics.length) throw new Error('Mac не смог подобрать темы')
      await this.refreshSuggested()
    } catch (e) {
      this.suggestError = errorText(e)
    } finally {
      this.suggesting = false
    }
  }

  /**
   * Once a day new topics come by themselves (the newest is «Тема дня»), like on the phone. If the phone already
   * got today's topics, the server has them and nothing is asked. One try per page load.
   */
  async autoSuggest(level: string): Promise<void> {
    if (this.autoTried) return
    this.autoTried = true
    await this.refreshSuggested()
    if (!this.suggested.some((t) => t.day === today())) await this.suggest(level)
  }

  dismiss(id: string): void {
    this.suggested = this.suggested.filter((t) => t.id !== id)
    void post('/chat/suggested/dismiss', { id }).catch(() => null)
  }

  // ---------------------------------------------------------------- life cycle

  start(topic: ChatTopic, level: string): void {
    this.end()
    const gen = ++this.generation
    this.serverTurn = 0
    this.nextKey = 0
    this.msgClips.clear()
    this.queue = []
    this.held = true
    this.st = {
      id: newId(),
      topic,
      level,
      messages: [],
      busy: true,
      hints: [],
      chunks: [],
      sample: null,
      brief: null,
      briefOpen: true,
      asks: [],
      goalsDone: [],
      ended: false,
      error: '',
    }
    this.unsubscribe = onEvent((ev) => this.onEvent(ev))
    void this.playLoop(gen)
    void this.send(null)
  }

  /** End the conversation (the server closes the model's process and updates the learner profile). */
  end(): void {
    const st = this.st
    this.st = null
    this.generation++
    this.held = false
    this.release?.()
    this.stopAudio()
    this.wake?.()
    this.unsubscribe?.()
    this.unsubscribe = null
    for (const urls of this.msgClips.values()) urls.forEach((u) => URL.revokeObjectURL(u))
    this.msgClips.clear()
    if (st) void post(`/chat/${st.id}/end`).catch(() => null)
  }

  /** The tab is closing: tell the server without waiting. */
  endOnUnload(): void {
    if (this.st) navigator.sendBeacon(`/chat/${this.st.id}/end`)
  }

  // ---------------------------------------------------------------- lines

  /** [spoken] — said into the mic and sent as is: counts as speaking in the day's stats (recordSpeaking). */
  say(text: string, spoken = false): void {
    const t = text.trim()
    if (!t || !this.st || this.st.busy) return
    if (spoken && !progress.empty) progress.send({ kind: 'speaking' })
    void this.send(t)
  }

  /** The label of cards saved from this conversation («разговор: Бар»), as on the phone. */
  get learnLabel(): string {
    return `разговор: ${this.st?.topic.title ?? ''}`
  }

  /** Retry what didn't get through: the opening or the learner's last line. */
  retry(): void {
    const st = this.st
    if (!st || st.busy) return
    const last = st.messages.at(-1)
    const failed = last?.mine && last.failed ? last : null
    if (st.messages.length && !failed) return
    st.messages = st.messages.filter((m) => m.key !== failed?.key)
    void this.send(failed?.text ?? null)
  }

  /** text == null — the start (the partner speaks first). */
  private async send(text: string | null): Promise<void> {
    const st = this.st
    if (!st) return
    const gen = this.generation
    this.stopAudio()
    this.turnVoice = settings.voice === 'mac' && !conn.macAudio ? 'browser' : settings.voice
    this.turnWhisper = settings.whisper
    this.sentences.clear()
    this.wholeQueued = false
    this.lastDownload = Promise.resolve()
    const myKey = text != null ? this.nextKey++ : -1
    const replyKey = this.nextKey++
    this.playTurn = this.serverTurn + 1
    st.busy = true
    st.error = ''
    st.hints = []
    st.chunks = []
    st.sample = null
    if (text != null) st.messages.push({ key: myKey, mine: true, text })
    st.messages.push({ key: replyKey, mine: false, text: '', pending: true })
    const voiced = this.turnVoice === 'mac'
    let r: ChatReply | null = null
    let why = ''
    try {
      if (text == null) {
        r = await post<ChatReply>('/chat/start', {
          chat: st.id, level: st.level, topic: st.topic, audio: voiced, whisper: this.turnWhisper,
        })
      } else {
        try {
          r = await post<ChatReply>(`/chat/${st.id}/say`, { text, audio: voiced, whisper: this.turnWhisper })
        } catch (e) {
          if (!(e instanceof ApiError && e.status === 404)) throw e
          // The server was restarted: start again with the same history.
          this.serverTurn = 0
          this.playTurn = 1
          r = await post<ChatReply>('/chat/start', {
            chat: st.id, level: st.level, topic: st.topic, history: this.history(), text, audio: voiced,
            whisper: this.turnWhisper,
          })
        }
      }
    } catch (e) {
      why = errorText(e)
    }
    if (gen !== this.generation || this.st !== st) return
    if (!r) {
      st.busy = false
      st.error = why
      st.messages = st.messages
        .filter((m) => m.key !== replyKey)
        .map((m) => (m.key === myKey ? { ...m, failed: true } : m))
      return
    }
    const reply = r
    this.serverTurn = reply.turn
    st.busy = false
    st.hints = reply.hints ?? []
    st.chunks = reply.chunks ?? []
    st.sample = reply.sample ?? null
    st.brief = reply.brief ?? st.brief
    st.goalsDone = [...new Set([...st.goalsDone, ...(reply.goals_done ?? [])])]
    st.ended = reply.end === true
    st.messages = st.messages.map((m) =>
      m.key === replyKey
        ? {
            ...m, text: reply.reply, ru: reply.ru, words: reply.words ?? [], pending: false,
            firstMs: reply.firstMs, totalMs: reply.totalMs, whisper: this.turnWhisper && this.turnVoice === 'mac',
          }
        : m.key === myKey
          ? { ...m, fix: reply.fix ?? null }
          : m,
    )
    // The sentences didn't come over the WebSocket, or the Mac won't voice it: the browser reads it.
    if (this.turnVoice === 'mac' && !reply.audio) this.turnVoice = 'browser'
    if (this.turnVoice === 'browser' && this.sentences.size === 0 && this.playTurn === reply.turn) {
      this.wholeQueued = true
      this.enqueue({ turn: reply.turn, text: reply.reply })
    }
  }

  private onEvent(ev: ServerEvent): void {
    const st = this.st
    if (!st || ev.chat !== st.id || typeof ev.turn !== 'number') return
    const turn = ev.turn
    if (ev.type === 'chat.delta') {
      if (turn <= this.serverTurn) return
    } else if (turn !== this.playTurn) {
      return
    }
    switch (ev.type) {
      case 'chat.delta': {
        const pending = st.messages.findLast((m) => !m.mine && m.pending)
        if (pending && typeof ev.text === 'string') pending.text = ev.text
        break
      }
      case 'chat.sentence': {
        if (typeof ev.seq !== 'number' || typeof ev.text !== 'string') return
        this.sentences.set(ev.seq, ev.text)
        if (this.turnVoice === 'browser' && !this.wholeQueued) this.enqueue({ turn, text: ev.text })
        break
      }
      case 'chat.audio': {
        if (this.turnVoice !== 'mac' || typeof ev.name !== 'string') return
        const seq = typeof ev.seq === 'number' ? ev.seq : 0
        const msg = st.messages.findLast((m) => !m.mine)
        if (!msg) return
        msg.audioMs = [...(msg.audioMs ?? []), typeof ev.ms === 'number' ? ev.ms : 0]
        const name = ev.name
        const download = fetch(`/chat/audio/${name}`, { credentials: 'same-origin' })
          .then((r) => (r.ok ? r.blob() : null))
          .then((b) => (b ? URL.createObjectURL(b) : null))
          .catch(() => null)
        const prev = this.lastDownload
        this.lastDownload = (async () => {
          const url = await download
          await prev
          if (url) this.msgClips.set(msg.key, [...(this.msgClips.get(msg.key) ?? []), url])
          this.enqueue({ turn, text: this.sentences.get(seq) ?? '', url: url ?? undefined })
        })()
        break
      }
      case 'chat.audio_error': {
        if (this.turnVoice !== 'mac' || typeof ev.seq !== 'number') return
        const text = this.sentences.get(ev.seq)
        if (text) this.enqueue({ turn, text })
        break
      }
    }
  }

  // ---------------------------------------------------------------- sound

  private enqueue(p: Play): void {
    if (settings.voice === 'none') return
    this.queue.push(p)
    this.wake?.()
  }

  /** Show or close «Перед разговором». Closing it lets the opening line speak. */
  showBrief(open: boolean): void {
    if (!this.st) return
    this.st.briefOpen = open
    if (!open) {
      audio.unlock()
      this.held = false
      this.release?.()
    }
  }

  private async playLoop(gen: number): Promise<void> {
    while (gen === this.generation) {
      const p = this.queue.shift()
      if (!p) {
        await new Promise<void>((r) => (this.wake = r))
        this.wake = null
        continue
      }
      // Only the partner's lines wait for the brief to close; 🔊 on hints plays at once.
      while (p.turn >= 0 && this.held && gen === this.generation) {
        await new Promise<void>((r) => (this.release = r))
        this.release = null
      }
      if (gen !== this.generation || p.turn !== this.playTurn) continue
      // One broken clip must not end the loop: the rest of the conversation would be silent.
      try {
        if (p.url) await audio.playUrl(p.url)
        else if (p.text.trim()) await audio.say(p.text, this.st?.topic.gender ?? 'f', settings.rate)
      } catch (e) {
        console.warn('play', e)
      }
    }
  }

  /** Be quiet (the learner started talking or sent a line). */
  stopAudio(): void {
    this.playTurn = -1
    this.queue = []
    audio.stop()
  }

  /** Hear a line again: the Mac's clips if there are any, else the browser voice. */
  replay(m: ChatMsg): void {
    this.stopAudio()
    this.playTurn = -2
    const urls = this.msgClips.get(m.key) ?? []
    if (urls.length) urls.forEach((url) => this.enqueue({ turn: -2, text: '', url }))
    else this.enqueue({ turn: -2, text: m.text })
  }

  /** Read a hint or a fix with the browser voice, at once. */
  speak(text: string): void {
    this.stopAudio()
    this.playTurn = -3
    this.enqueue({ turn: -3, text: dropNumberGloss(text) })
  }

  // ---------------------------------------------------------------- ❓

  /** ❓ «Как сказать…»: the Mac answers with the dialogue as context (a separate call, not the character). */
  ask(question: string): void {
    const q = question.trim()
    const st = this.st
    if (!q || !st) return
    const id = this.nextAsk++
    st.asks.push({ id, q })
    post<AskAnswer>(`/chat/${st.id}/ask`, { kind: 'how', q, sentence: '', level: st.level, topic: st.topic })
      .then((answer) => this.setAsk(st, id, { answer }))
      .catch((e) => this.setAsk(st, id, { error: errorText(e) }))
  }

  private setAsk(st: ChatState, id: number, patch: Partial<ChatAsk>): void {
    const a = st.asks.find((x) => x.id === id)
    if (a) Object.assign(a, patch)
  }

  /** A word clicked in a partner's line: dictionary form and meaning from the Mac. */
  async lookupWord(word: string, sentence: string): Promise<WordInfo | null> {
    const st = this.st
    if (!st) return null
    const r = await post<AskAnswer>(`/chat/${st.id}/ask`, {
      kind: 'word', q: word, sentence, level: st.level, topic: st.topic,
    }).catch(() => null)
    return r?.word?.es ? r.word : null
  }

  private history(): { user: string; reply: string }[] {
    const out: { user: string; reply: string }[] = []
    let user = '[START]'
    for (const m of this.st?.messages ?? []) {
      if (m.pending || m.failed) continue
      if (m.mine) user = m.text
      else {
        out.push({ user, reply: m.text })
        user = ''
      }
    }
    return out
  }
}

export function errorText(e: unknown): string {
  if (e instanceof Error) return e.message
  return String(e)
}

export const chat = new LiveChat()

addEventListener('pagehide', () => chat.endOnUnload())
