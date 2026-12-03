import { NavLink, Outlet } from 'react-router'
import { areas } from './areas'

/** App shell: navigation across product areas, with the current area's page beside it. */
export default function App() {
  return (
    <div className="shell">
      <nav aria-label="Product areas">
        <strong className="brand">Firebreak</strong>
        <ul>
          {areas.map(({ path, label }) => (
            <li key={path}>
              <NavLink to={path}>{label}</NavLink>
            </li>
          ))}
        </ul>
      </nav>
      <main>
        <Outlet />
      </main>
    </div>
  )
}
