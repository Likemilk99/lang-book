// The web version's study timer («Время занятий», docs/home-and-progress.md), like the phone's StudyTimer: time on a
// study screen counts while the tab is visible and the learner is busy — a click, a key, the mouse or a scroll within
// IDLE_MS, or the narrator / a voice playing. The counted time waits in localStorage (shared by the tabs, so nothing
// is lost when the page closes) and goes to the phone as `time` ops once its app applies them (TIME_OP_VERSION).
import { playing } from './audio'
import { progress } from './progress.svelte'
import { TICK_MS, addTime, credit, kindOfRoute, timeOps, type PendingTime, type StudyKind } from './studyTime'

const STORE = 'lectura.studyTime'
const SEND_MS = 60_000

function load(): PendingTime {
  try {
    return JSON.parse(localStorage.getItem(STORE) ?? '{}')
  } catch {
    return {}
  }
}

class StudyTimer {
  private kind: StudyKind | null = null
  private lastInput = Date.now()
  private lastTick = Date.now()
  private lastSend = 0
  private triedLoad = false
  private started = false

  start(): void {
    if (this.started) return
    this.started = true
    const input = () => (this.lastInput = Date.now())
    for (const e of ['pointerdown', 'pointermove', 'keydown', 'wheel', 'touchstart']) {
      addEventListener(e, input, { passive: true, capture: true })
    }
    document.addEventListener('visibilitychange', () => {
      this.tick()
      if (document.visibilityState === 'visible') this.lastInput = Date.now()
      else this.send()
    })
    addEventListener('pagehide', () => this.tick())
    setInterval(() => {
      this.tick()
      if (Date.now() - this.lastSend >= SEND_MS) this.send()
    }, TICK_MS)
  }

  /** The screen changed (App.svelte's hash route). Opening a screen is an action. */
  setRoute(route: string): void {
    const k = kindOfRoute(route)
    if (k === this.kind) return
    this.tick()
    this.kind = k
    this.lastInput = Date.now()
    this.send()
  }

  /** Credit the time since the last tick to the current screen, if it counts. */
  private tick(): void {
    const now = Date.now()
    const k = this.kind
    if (k && document.visibilityState === 'visible') {
      const ms = credit(now - this.lastTick, now - this.lastInput, playing())
      // Read-modify-write: another tab may have added its own time meanwhile.
      if (ms > 0) localStorage.setItem(STORE, JSON.stringify(addTime(load(), k, ms, now)))
    }
    this.lastTick = now
  }

  /** Hand the counted time to the op outbox when the phone can apply it; otherwise it keeps waiting here. */
  private send(): void {
    this.lastSend = Date.now()
    const pending = load()
    if (!Object.keys(pending).length) return
    if (!progress.loaded) {
      // The phone's app version comes with the snapshot: load it once if no screen has.
      if (!this.triedLoad) {
        this.triedLoad = true
        void progress.load().then(() => this.send())
      }
      return
    }
    if (!progress.timeSyncs) return
    localStorage.removeItem(STORE)
    for (const op of timeOps(pending, Date.now())) progress.send({ kind: 'time', study: op.study, ms: op.ms }, op.at)
  }
}

export const studyTimer = new StudyTimer()
