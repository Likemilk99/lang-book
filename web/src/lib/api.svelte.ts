// Connection to the home server (pipeline/server.py): JSON over HTTP, chat events over the WebSocket /ws.
// The code lives in an HttpOnly cookie set by POST /web/login, so the page never stores it itself.

export const conn = $state({
  /** null — not checked yet. */
  authed: null as boolean | null,
  /** The WebSocket is open. */
  online: false,
  /** The server can voice replies (Qwen3-TTS on the Mac). */
  macAudio: false,
  /** Who writes the texts: Claude or a local model. */
  llm: '',
  /** «Обо мне» answers the server has. */
  about: 0,
})

export class ApiError extends Error {
  constructor(
    public status: number,
    message: string,
  ) {
    super(message)
  }
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  let r: Response
  try {
    r = await fetch(path, {
      method,
      credentials: 'same-origin',
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch {
    throw new ApiError(0, 'Сервер не на связи')
  }
  if (r.status === 401) {
    conn.authed = false
    throw new ApiError(401, 'Нужен код')
  }
  if (!r.ok) {
    const why = r.status === 502 ? 'Сервер не получил ответ модели' : `Сервер ответил ошибкой ${r.status}`
    throw new ApiError(r.status, why)
  }
  return (await r.json()) as T
}

export const post = <T>(path: string, body: unknown = {}): Promise<T> => request<T>('POST', path, body)
export const get = <T>(path: string): Promise<T> => request<T>('GET', path)

/** Is the cookie still good? Fills the server info. */
export async function checkAuth(): Promise<void> {
  try {
    const info = await get<{ audio: boolean; llm: string; about: number }>('/web/info')
    conn.macAudio = info.audio
    conn.llm = info.llm
    conn.about = info.about
    conn.authed = true
    connect()
  } catch (e) {
    if (!(e instanceof ApiError && e.status === 401)) conn.authed = true // the server is away: show the page anyway
  }
}

export async function login(code: string): Promise<boolean> {
  const r = await fetch('/web/login', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ code: code.trim() }),
  }).catch(() => null)
  if (!r?.ok) return false
  await checkAuth()
  return true
}

// ---------------------------------------------------------------- WebSocket

export type ServerEvent = Record<string, unknown> & { type?: string }
const listeners = new Set<(ev: ServerEvent) => void>()
let ws: WebSocket | null = null
let retry: ReturnType<typeof setTimeout> | undefined

/** Chat events (chat.delta, chat.sentence, chat.audio…); returns «unsubscribe». */
export function onEvent(fn: (ev: ServerEvent) => void): () => void {
  listeners.add(fn)
  return () => listeners.delete(fn)
}

export function connect(): void {
  if (ws && ws.readyState <= WebSocket.OPEN) return
  clearTimeout(retry)
  const proto = location.protocol === 'https:' ? 'wss' : 'ws'
  const sock = new WebSocket(`${proto}://${location.host}/ws`)
  ws = sock
  sock.onmessage = (m) => {
    let ev: ServerEvent
    try {
      ev = JSON.parse(m.data as string)
    } catch {
      return
    }
    if (ev.type === 'hello') {
      conn.online = true
      conn.macAudio = ev.audio === true
    }
    listeners.forEach((fn) => fn(ev))
  }
  sock.onclose = () => {
    if (ws !== sock) return
    ws = null
    conn.online = false
    if (conn.authed) retry = setTimeout(() => void checkAuth(), 3000)
  }
}
