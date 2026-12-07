// Run with: npm --prefix frontend/apps/web test (Node's built-in runner; no extra dependencies).
// Render-level tests (FE-003 with Testing Library) need vitest and jsdom, which are not installed yet.
import assert from 'node:assert/strict'
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join } from 'node:path'
import { test } from 'node:test'
import { INCIDENT_TABS, ORG_AREAS } from '../src/areaNav.ts'

test('FE-003: top-level navigation is org-level areas only', () => {
  const paths: string[] = ORG_AREAS.map((a) => a.path)
  for (const incidentOnly of ['context', 'timeline', 'actions']) {
    assert.ok(!paths.includes(incidentOnly), `${incidentOnly} must be an incident tab, not a top-level area`)
  }
  assert.ok(paths.includes('incidents'))
  assert.equal(new Set(paths).size, paths.length)
})

test('FE-003: an incident has timeline, context and actions tabs, timeline first', () => {
  assert.deepEqual(INCIDENT_TABS.map((t) => t.path), ['timeline', 'context', 'actions'])
})

test('FE-003: areas.tsx lists exactly the org areas', () => {
  const source = readFileSync(new URL('../src/areas.tsx', import.meta.url), 'utf8')
  const listed = [...source.matchAll(/\{ path: '([a-z]+)', label:/g)].map((m) => m[1])
  assert.deepEqual(listed, ORG_AREAS.map((a) => a.path))
})

function files(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const full = join(dir, name)
    return statSync(full).isDirectory() ? files(full) : [full]
  })
}

test('FE-004: feature code opens no stream of its own; it uses openStream from the shared package', () => {
  const featuresDir = new URL('../src/features', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1')
  for (const file of files(decodeURIComponent(featuresDir)).filter((f) => /\.(ts|tsx)$/.test(f))) {
    const text = readFileSync(file, 'utf8')
    assert.ok(!/new\s+EventSource\b/.test(text), `${file} opens an EventSource`)
    assert.ok(!/api\/v1\/stream/.test(text), `${file} talks to the stream endpoint directly`)
    assert.ok(!/text\/event-stream/.test(text), `${file} reads an event stream itself`)
  }
})
