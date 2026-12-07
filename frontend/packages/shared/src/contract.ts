/**
 * Mirror of the shared kernel's JSON contract (backend `firebreak-common`, specs 3.6).
 * Ids are plain canonical UUID strings; timestamps are ISO-8601 UTC strings ending in `Z`.
 * `contract/golden.json` is produced by the backend and type-checked against these types.
 */

/** Branded so an `OrgId` cannot be passed where a `UserId` is expected, though both are UUID strings on the wire. */
export type Uuid = string
export type OrgId = Uuid & { readonly __brand?: 'OrgId' }
export type UserId = Uuid & { readonly __brand?: 'UserId' }
export type TeamId = Uuid & { readonly __brand?: 'TeamId' }
export type ServiceId = Uuid & { readonly __brand?: 'ServiceId' }
export type IncidentId = Uuid & { readonly __brand?: 'IncidentId' }

/** ISO-8601 UTC instant, e.g. `2026-12-03T10:15:30.123Z`. */
export type Instant = string

export type Actor =
  | { type: 'USER'; userId: UserId }
  | { type: 'SYSTEM'; component: string }
  | { type: 'INTEGRATION'; source: string }

/** Envelope fields of every domain event. */
export interface DomainEvent {
  eventId: Uuid
  orgId: OrgId
  occurredAt: Instant
}

/** An event about one incident. `timelineVisible` is behaviour on the backend and is never serialised. */
export interface IncidentEvent extends DomainEvent {
  incidentId: IncidentId
  actor: Actor
}

export type AuditAction = 'CREATED' | 'UPDATED' | 'DELETED'

export interface AuditEvent extends DomainEvent {
  actor: Actor
  entityType: string
  entityId: string
  action: AuditAction
  /** JSON text, or null when there was no previous value. */
  before: string | null
  /** JSON text, or null when the entity was deleted. */
  after: string | null
}

/** Body of every REST error response. */
export interface ApiError {
  code: string
  message: string
  details: string[]
  traceId: string | null
}
