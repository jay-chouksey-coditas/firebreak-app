import { NavLink, Outlet, useParams } from 'react-router'
import { INCIDENT_TABS } from './areaNav'

/** Frame for one incident: its tabs (timeline, context, actions) above the selected tab's page. */
export default function IncidentTabs() {
  const { id } = useParams()
  return (
    <section>
      <h1>Incident {id}</h1>
      <nav aria-label="Incident">
        <ul>
          {INCIDENT_TABS.map(({ path, label }) => (
            <li key={path}>
              <NavLink to={path}>{label}</NavLink>
            </li>
          ))}
        </ul>
      </nav>
      <Outlet />
    </section>
  )
}
