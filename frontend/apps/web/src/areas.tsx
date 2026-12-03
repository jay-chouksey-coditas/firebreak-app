import type { ReactElement } from 'react'
import { IncidentPage } from './features/incident'
import { PeoplePage } from './features/people'
import { CatalogPage } from './features/catalog'
import { ContextPage } from './features/context'
import { CommsPage } from './features/comms'
import { StatusPagePage } from './features/statuspage'
import { ActionsPage } from './features/actions'
import { TimelinePage } from './features/timeline'
import { PirPage } from './features/pir'
import { ReportingPage } from './features/reporting'
import { AdminPage } from './features/admin'
import { IntegrationsPage } from './features/integrations'

type Area = {
  path: string
  label: string
  element: ReactElement
}

/** One entry per product area. Paths match the backend module names. */
export const areas: Area[] = [
  { path: 'incident', label: 'Incidents', element: <IncidentPage /> },
  { path: 'people', label: 'People', element: <PeoplePage /> },
  { path: 'catalog', label: 'Catalog', element: <CatalogPage /> },
  { path: 'context', label: 'Context', element: <ContextPage /> },
  { path: 'comms', label: 'Comms', element: <CommsPage /> },
  { path: 'statuspage', label: 'Status page', element: <StatusPagePage /> },
  { path: 'actions', label: 'Actions', element: <ActionsPage /> },
  { path: 'timeline', label: 'Timeline', element: <TimelinePage /> },
  { path: 'pir', label: 'Reviews', element: <PirPage /> },
  { path: 'reporting', label: 'Reporting', element: <ReportingPage /> },
  { path: 'admin', label: 'Admin', element: <AdminPage /> },
  { path: 'integrations', label: 'Integrations', element: <IntegrationsPage /> },
]
