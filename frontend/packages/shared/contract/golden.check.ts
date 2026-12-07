/**
 * Type-check only (`tsc --noEmit`): the backend's golden JSON must fit the shared TypeScript types.
 * If a field is renamed or retyped on one side, this file stops compiling.
 */
import type { ApiError, AuditEvent, DomainEvent, IncidentEvent, OrgId } from '../src/contract'
import golden from './golden.json'

export const id: OrgId = golden.id
export const domainEvent: DomainEvent = golden.domainEvent
export const incidentEvent: IncidentEvent = {
  ...golden.incidentEvent,
  actor: { type: 'USER', userId: golden.incidentEvent.actor.userId },
}
export const auditEvent: AuditEvent = {
  ...golden.auditEvent,
  actor: { type: 'SYSTEM', component: golden.auditEvent.actor.component },
  action: 'UPDATED',
}
export const apiError: ApiError = golden.apiError
