// Run with: npm --prefix frontend/packages/shared test (Node's built-in test runner, no extra dependencies).
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { openStream, StreamAuthError, type StreamMessage } from './stream.ts'

const encoder = new TextEncoder()

/** A fetch stub that answers each call with the next scripted response. */
function scriptedFetch(responses: Array<() => Response>) {
  const calls: Array<{ url: string; init: RequestInit }> = []
  const impl = (async (url: string | URL | Request, init?: RequestInit) => {
    calls.push({ url: String(url), init: init ?? {} })
    const next = responses[Math.min(calls.length - 1, responses.length - 1)]
    return next()
  }) as typeof fetch
  return { impl, calls }
}

/** An SSE response whose body arrives in the given chunks and then ends. */
function sse(...chunks: string[]): () => Response {
  return () =>
    new Response(
      new ReadableStream<Uint8Array>({
        start(controller) {
          for (const chunk of chunks) controller.enqueue(encoder.encode(chunk))
          controller.close()
        },
      }),
      { status: 200, headers: { 'Content-Type': 'text/event-stream' } },
    )
}

const wait = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))
const fast = { initial: 5, max: 20 }

const message = (id: string, extra = '') =>
  `id: ${id}\ndata: {"eventId":"${id}","topic":"incident:i1","type":"ParticipantJoined","incidentId":"i1"${extra}}\n\n`

test('openStream is exported from the shared package', async () => {
  const shared = await import('./index.ts')
  assert.equal(typeof shared.openStream, 'function')
})

test('delivers messages, calls onResync, ignores heartbeats, and sends the bearer token', async () => {
  const { impl, calls } = scriptedFetch([sse('event: resync\ndata: {}\n\n', ':heartbeat\n\n', message('e1'), message('e2'))])
  const got: StreamMessage[] = []
  let resyncs = 0

  const handle = openStream(['incident:i1', 'org:o1'], (m) => got.push(m), {
    getToken: () => 'tok',
    onResync: () => resyncs++,
    fetch: impl,
    reconnectDelayMs: { initial: 1000, max: 1000 },
  })
  await wait(40)
  handle.close()

  assert.deepEqual(got.map((m) => m.eventId), ['e1', 'e2'])
  assert.equal(got[0].type, 'ParticipantJoined')
  assert.equal(resyncs, 1)
  assert.equal(calls[0].url, '/api/v1/stream?topics=incident%3Ai1,org%3Ao1')
  assert.equal((calls[0].init.headers as Record<string, string>).Authorization, 'Bearer tok')
})

test('reassembles events split across chunks and CRLF line ends', async () => {
  const text = message('e9').replace(/\n/g, '\r\n')
  const { impl } = scriptedFetch([sse(text.slice(0, 17), text.slice(17, 40), text.slice(40))])
  const got: StreamMessage[] = []

  const handle = openStream([], (m) => got.push(m), { getToken: () => 't', fetch: impl, reconnectDelayMs: { initial: 1000, max: 1000 } })
  await wait(40)
  handle.close()

  assert.deepEqual(got.map((m) => m.eventId), ['e9'])
})

test('reconnects after the stream ends and resyncs again', async () => {
  const { impl, calls } = scriptedFetch([sse('event: resync\ndata: {}\n\n'), sse('event: resync\ndata: {}\n\n', message('e3'))])
  const got: string[] = []
  let resyncs = 0

  const handle = openStream(['org:o1'], (m) => got.push(m.eventId), {
    getToken: () => 't',
    onResync: () => resyncs++,
    fetch: impl,
    reconnectDelayMs: fast,
  })
  await wait(120)
  handle.close()

  assert.ok(calls.length >= 2, 'reconnected');
  assert.equal(resyncs >= 2, true)
  assert.deepEqual(got, ['e3'])
})

test('drops an event it has already delivered (one event can arrive on two topics)', async () => {
  const { impl } = scriptedFetch([sse(message('dup'), message('dup'), message('next'))])
  const got: string[] = []

  const handle = openStream([], (m) => got.push(m.eventId), { getToken: () => 't', fetch: impl, reconnectDelayMs: { initial: 1000, max: 1000 } })
  await wait(40)
  handle.close()

  assert.deepEqual(got, ['dup', 'next'])
})

test('a 401 stops the stream and reports it instead of retrying forever', async () => {
  const { impl, calls } = scriptedFetch([() => new Response('{}', { status: 401 })])
  const errors: unknown[] = []

  const handle = openStream([], () => {}, { getToken: () => 'old', onError: (e) => errors.push(e), fetch: impl, reconnectDelayMs: fast })
  await wait(80)
  handle.close()

  assert.equal(calls.length, 1)
  assert.ok(errors[0] instanceof StreamAuthError)
})

test('other failures are retried with backoff and reported', async () => {
  const { impl, calls } = scriptedFetch([() => new Response('{}', { status: 503 }), sse(message('after'))])
  const errors: unknown[] = []
  const got: string[] = []

  const handle = openStream([], (m) => got.push(m.eventId), { getToken: () => 't', onError: (e) => errors.push(e), fetch: impl, reconnectDelayMs: fast })
  await wait(120)
  handle.close()

  assert.equal(errors.length >= 1, true)
  assert.ok(calls.length >= 2)
  assert.deepEqual(got, ['after'])
})

test('close stops further reconnects', async () => {
  const { impl, calls } = scriptedFetch([sse('event: resync\ndata: {}\n\n')])

  const handle = openStream([], () => {}, { getToken: () => 't', fetch: impl, reconnectDelayMs: fast })
  await wait(10)
  handle.close()
  handle.close()
  const callsAtClose = calls.length
  await wait(80)

  assert.equal(calls.length, callsAtClose)
})
