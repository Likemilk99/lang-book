// The reader's player: reads a chapter sentence by sentence — the narrator clip (Qwen3-TTS, audio.py) when the
// sentence is voiced, else the browser's Spanish voice — like playback/Player.kt. The reading position is shared
// with the phone (a «progress» op, at most every 20 s), and sentences read aloud count in the day's stats («read»).
import { get } from './api.svelte'
import { progress } from './progress.svelte'
import * as audio from './audio'
import { sentencesOf, sentenceText, type Book } from './books'

const POS_KEY = 'lectura.reading'

interface Position { c: number; s: number; at: number }

function loadPositions(): Record<string, Position> {
  try {
    return JSON.parse(localStorage.getItem(POS_KEY) ?? '{}')
  } catch {
    return {}
  }
}

/** Where each book was left, in this browser. */
export const positions: Record<string, Position> = $state(loadPositions())

export function lastBookId(): string | null {
  const all = Object.entries(positions)
  if (!all.length) return null
  return all.sort((a, b) => b[1].at - a[1].at)[0][0]
}

export const SPEEDS = [0.8, 0.9, 1, 1.15]

class Reader {
  book: Book | null = $state(null)
  loading = $state(false)
  error = $state('')
  chapter = $state(0)
  /** The current sentence in the chapter (highlighted, the player starts here). */
  sentence = $state(0)
  playing = $state(false)
  speed = $state(Number(localStorage.getItem('lectura.speed')) || 1)
  private run = 0
  /** Sentences read aloud and not yet sent; the position not yet sent. */
  private readCount = 0
  private positionDirty = false
  private flushTimer: ReturnType<typeof setTimeout> | undefined

  async open(id: string): Promise<void> {
    if (this.book?.id === id) return
    this.stop()
    this.loading = true
    this.error = ''
    try {
      const [b] = await Promise.all([get<Book>(`/web/book/${encodeURIComponent(id)}`), progress.loaded ? null : progress.load()])
      // The newer of this browser's position and the phone's.
      const phone = progress.books.get(id)
      const local = positions[id]
      const p = phone && (!local || phone.updatedAt > local.at) ? { c: phone.chapter, s: phone.sentence, at: phone.updatedAt } : local
      this.book = b
      this.chapter = p && p.c < b.chapters.length ? p.c : 0
      this.sentence = p && p.c === this.chapter ? Math.min(p.s, sentencesOf(b.chapters[this.chapter]).length - 1) : 0
    } catch (e) {
      this.book = null
      this.error = e instanceof Error ? e.message : String(e)
    } finally {
      this.loading = false
    }
  }

  get sentences() {
    return this.book ? sentencesOf(this.book.chapters[this.chapter]) : []
  }

  private save(): void {
    if (!this.book) return
    positions[this.book.id] = { c: this.chapter, s: this.sentence, at: Date.now() }
    localStorage.setItem(POS_KEY, JSON.stringify(positions))
    this.positionDirty = true
    this.flushTimer ??= setTimeout(() => this.flush(), 20_000)
  }

  /** Send the position and the sentences read to the phone (when leaving, stopping, or every 20 s). */
  flush(): void {
    clearTimeout(this.flushTimer)
    this.flushTimer = undefined
    if (!this.book || progress.empty) return
    if (this.readCount > 0) {
      progress.send({ kind: 'read', n: this.readCount })
      this.readCount = 0
    }
    if (this.positionDirty) {
      progress.send({ kind: 'progress', book: this.book.id, chapter: this.chapter, sentence: this.sentence })
      this.positionDirty = false
    }
  }

  setChapter(c: number): void {
    if (!this.book || c < 0 || c >= this.book.chapters.length) return
    this.stop()
    this.chapter = c
    this.sentence = 0
    this.save()
  }

  /** Make a sentence current; while playing, the player jumps there. */
  goTo(s: number): void {
    if (s < 0 || s >= this.sentences.length) return
    const was = this.playing
    this.stop()
    this.sentence = s
    this.save()
    if (was) this.play()
  }

  setSpeed(v: number): void {
    this.speed = v
    localStorage.setItem('lectura.speed', String(v))
  }

  toggle(): void {
    if (this.playing) this.stop()
    else this.play()
  }

  play(): void {
    if (!this.book || this.playing) return
    audio.unlock()
    this.playing = true
    void this.loop(++this.run)
  }

  stop(): void {
    this.run++
    this.playing = false
    audio.stop()
    this.flush()
  }

  /** Read one sentence (🔊 in the word panel or a click on «▶» of a sentence) without starting the player. */
  sayOne(s: number): void {
    this.stop()
    audio.unlock()
    void this.speak(s)
  }

  private async loop(run: number): Promise<void> {
    while (run === this.run && this.book) {
      await this.speak(this.sentence)
      if (run !== this.run) return
      this.readCount++
      if (this.sentence + 1 >= this.sentences.length) {
        this.playing = false // end of the chapter
        return
      }
      this.sentence++
      this.save()
    }
  }

  private async speak(s: number): Promise<void> {
    const b = this.book
    const sen = this.sentences[s]
    if (!b || !sen) return
    const key = `${this.chapter}_${s}`
    if (b.voiced.includes(key)) {
      await audio.playUrl(`/web/book/${b.id}/audio/${key}.m4a`, this.speed)
    } else {
      const gender = b.characters?.find((c) => c.name === sen.sp)?.gender || 'f'
      await audio.say(sentenceText(sen), gender, 0.95 * this.speed)
    }
  }
}

export const reader = new Reader()

addEventListener('pagehide', () => reader.flush())
