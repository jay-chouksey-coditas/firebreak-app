import { createBrowserRouter, Navigate } from 'react-router'
import App from './App'
import { areas } from './areas'

export const router = createBrowserRouter([
  {
    path: '/',
    element: <App />,
    children: [
      { index: true, element: <Navigate to="incident" replace /> },
      ...areas.map(({ path, element }) => ({ path, element })),
    ],
  },
])
