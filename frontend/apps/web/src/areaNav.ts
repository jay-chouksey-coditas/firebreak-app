/**
 * Navigation data, kept free of JSX so it can be tested without a renderer.
 *
 * Composition rule (FE-003): the top-level navigation lists only org-level areas. Context, timeline and actions are
 * not top-level areas: they are tabs inside one incident (/incidents/:id/...), because they only make sense for the
 * incident being worked.
 */
export const ORG_AREAS = [
  { path: 'incidents', label: 'Incidents' },
  { path: 'people', label: 'People' },
  { path: 'catalog', label: 'Catalog' },
  { path: 'comms', label: 'Comms' },
  { path: 'statuspage', label: 'Status page' },
  { path: 'pir', label: 'Reviews' },
  { path: 'reporting', label: 'Reporting' },
  { path: 'admin', label: 'Admin' },
  { path: 'integrations', label: 'Integrations' },
] as const

export const INCIDENT_TABS = [
  { path: 'timeline', label: 'Timeline' },
  { path: 'context', label: 'Context' },
  { path: 'actions', label: 'Actions' },
] as const

export const DEFAULT_INCIDENT_TAB = INCIDENT_TABS[0].path
