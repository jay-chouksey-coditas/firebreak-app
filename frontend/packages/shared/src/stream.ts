/**
 * Client for the live stream, `GET /api/v1/stream` (Server-Sent Events). Feature code never opens its own connection:
 * it calls {@link openStream}, so reconnects, resync and authentication behave the same everywhere.
 *
 * Why not `EventSource`: the API authenticates with an `Authorization: Bearer` header (session or API key) and has no
 * cookies, and `EventSource` cannot send headers. This reads the same SSE wire format over `fetch`.
 *
 * Contract with the server (backend/firebreak-app, StreamController):
 * - a message is a reference (ids), not content; fetch the content through the REST API;
 * - every new connection starts with a `resync` event: the server keeps no history, so the client must refetch what
 *   it shows. {@link OpenStreamOptions.onResync} is called then, and after every reconnect;
 * - a heartbeat comment arrives about every 15 s and is ignored here.
 */

/** What the server sends for one event. */
export type StreamMessage = {
  eventId: string
  /** The topic it was published on, `incident:<id>` or `org:<id>`. */
  topic: string
  /** Event type name, for example `ParticipantJoined`. */
  type: string
  incidentId?: string | null
  /** REST path of the changed resource, when there is one. */
  ref?: string | null
}

export type StreamHandle = {
  /** Stops the stream and any reconnect attempt. Safe to call more than once. */
  close(): void
}

export type OpenStreamOptions = {
  /** The signed-in session token or API key. Asked on every (re)connect, so a refreshed token is picked up. */
  getToken: () => string | null | undefined
  /** Called on connect and after every reconnect: refetch what the screen shows. */
  onResync?: () => void
  /** Connection problems. A 401 stops the stream (the token is no longer valid); other errors are retried. */
  onError?: (error: unknown) => void
  /** Prefix for the URL, default none (same origin). */
  baseUrl?: string
  /** For tests. */
  fetch?: typeof fetch
  /** Reconnect backoff in ms, default 1000 doubling to 30000. */
  reconnectDelayMs?: { initial: number; max: number }
}

/** Thrown to `onError` when the server refuses the credential. */
export class StreamAuthError extends Error {
  readonly status: number

  constructor(status: number) {
    super(`Stream refused with status ${status}`)
    this.name = 'StreamAuthError'
    this.status = status
  }
}

const DEDUPE_WINDOW = 500

export function openStream(
  topics: string[],
  onMessage: (message: StreamMessage) => void,
  opts: OpenStreamOptions,
): StreamHandle {
  const fetchImpl = opts.fetch ?? globalThis.fetch.bind(globalThis)
  const delays = opts.reconnectDelayMs ?? { initial: 1_000, max: 30_000 }
  const query = topics.length > 0 ? `?topics=${topics.map(encodeURIComponent).join(',')}` : ''
  const url = `${opts.baseUrl ?? ''}/api/v1/stream${query}`
  const controller = new AbortController()
  const recent: string[] = []
  let closed = false

  const seenBefore = (id: string): boolean => {
    if (recent.includes(id)) return true
    recent.push(id)
    if (recent.length > DEDUPE_WINDOW) recent.shift()
    return false
  }

  const dispatch = (event: string, data: string): void => {
    if (event === 'resync') {
      opts.onResync?.()
      return
    }
    if (data === '') return
    let message: StreamMessage
    try {
      message = JSON.parse(data) as StreamMessage
    } catch (error) {
      opts.onError?.(error)
      return
    }
    if (!seenBefore(message.eventId)) onMessage(message)
  }

  const run = async (): Promise<void> => {
    let delay = delays.initial
    while (!closed) {
      try {
        const token = opts.getToken()
        const response = await fetchImpl(url, {
          headers: { Accept: 'text/event-stream', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
          signal: controller.signal,
          cache: 'no-store',
        })
        if (response.status === 401 || response.status === 403) {
          opts.onError?.(new StreamAuthError(response.status))
          return
        }
        if (!response.ok || !response.body) {
          throw new Error(`Stream request failed with status ${response.status}`)
        }
        delay = delays.initial
        await readEvents(response.body, dispatch)
      } catch (error) {
        if (closed) return
        opts.onError?.(error)
      }
      if (closed) return
      await sleep(delay)
      delay = Math.min(delay * 2, delays.max)
    }
  }

  void run()

  return {
    close() {
      closed = true
      controller.abort()
    },
  }
}

const sleep = (ms: number): Promise<void> => new Promise((resolve) => setTimeout(resolve, ms))

/** Reads an SSE body to its end, calling `dispatch(eventName, data)` for every complete event. */
async function readEvents(body: ReadableStream<Uint8Array>, dispatch: (event: string, data: string) => void): Promise<void> {
  const reader = body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let event = 'message'
  let data: string[] = []

  const line = (text: string): void => {
    if (text === '') {
      if (data.length > 0 || event !== 'message') dispatch(event, data.join('\n'))
      event = 'message'
      data = []
    } else if (text.startsWith(':')) {
      // comment, used as heartbeat
    } else {
      const colon = text.indexOf(':')
      const field = colon === -1 ? text : text.slice(0, colon)
      let value = colon === -1 ? '' : text.slice(colon + 1)
      if (value.startsWith(' ')) value = value.slice(1)
      if (field === 'event') event = value
      else if (field === 'data') data.push(value)
    }
  }

  for (;;) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })
    let newline: number
    while ((newline = buffer.search(/\r\n|\n|\r/)) !== -1) {
      const length = buffer.startsWith('\r\n', newline) ? 2 : 1
      line(buffer.slice(0, newline))
      buffer = buffer.slice(newline + length)
    }
  }
}
