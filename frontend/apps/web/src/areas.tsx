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

/** Org-level areas, in navigation order. Paths and labels come from areaNav.ts. */
export const areas: { path: string; label: string; element: ReactElement }[] = [
  { path: 'incidents', label: 'Incidents', element: <IncidentPage /> },
  { path: 'people', label: 'People', element: <PeoplePage /> },
  { path: 'catalog', label: 'Catalog', element: <CatalogPage /> },
  { path: 'comms', label: 'Comms', element: <CommsPage /> },
  { path: 'statuspage', label: 'Status page', element: <StatusPagePage /> },
  { path: 'pir', label: 'Reviews', element: <PirPage /> },
  { path: 'reporting', label: 'Reporting', element: <ReportingPage /> },
  { path: 'admin', label: 'Admin', element: <AdminPage /> },
  { path: 'integrations', label: 'Integrations', element: <IntegrationsPage /> },
]

/** The pages shown as tabs inside one incident. */
export const incidentTabPages: Record<string, ReactElement> = {
  timeline: <TimelinePage />,
  context: <ContextPage />,
  actions: <ActionsPage />,
}
