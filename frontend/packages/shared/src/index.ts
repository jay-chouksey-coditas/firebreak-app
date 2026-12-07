/**
 * Types shared by the Firebreak web app and the public status page.
 * Keep only what both apps need here.
 */

/** Incident lifecycle states (requirement.md section 4). */
export const INCIDENT_STATES = [
  'DETECTED',
  'DECLARED',
  'INVESTIGATING',
  'IDENTIFIED',
  'MITIGATED',
  'RESOLVED',
  'POST_INCIDENT_REVIEW',
  'CLOSED',
  'DECLINED',
] as const

export type IncidentState = (typeof INCIDENT_STATES)[number]

/**
 * Severity levels are configured per organisation (FR-DEC-03), so a severity is an
 * org-defined id rather than a fixed set. New organisations start with these defaults.
 */
export type Severity = string

export const DEFAULT_SEVERITIES: readonly Severity[] = ['SEV1', 'SEV2', 'SEV3', 'SEV4']

export type * from './contract'

export { openStream } from './stream.ts'
export type { OpenStreamOptions, StreamHandle, StreamMessage } from './stream.ts'
