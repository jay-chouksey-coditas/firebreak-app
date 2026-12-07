import { createBrowserRouter, Navigate } from 'react-router'
import App from './App'
import { DEFAULT_INCIDENT_TAB, INCIDENT_TABS } from './areaNav'
import { areas, incidentTabPages } from './areas'
import IncidentTabs from './IncidentTabs'

export const routeObjects = [
  {
    path: '/',
    element: <App />,
    children: [
      { index: true, element: <Navigate to="incidents" replace /> },
      ...areas.map(({ path, element }) => ({ path, element })),
      {
        path: 'incidents/:id',
        element: <IncidentTabs />,
        children: [
          { index: true, element: <Navigate to={DEFAULT_INCIDENT_TAB} replace /> },
          ...INCIDENT_TABS.map(({ path }) => ({ path, element: incidentTabPages[path] })),
        ],
      },
    ],
  },
]

export const router = createBrowserRouter(routeObjects)
