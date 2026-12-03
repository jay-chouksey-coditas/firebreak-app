/**
 * Public status page. Built as static files and served from a CDN, separate from the
 * main app, so it stays up even when Firebreak itself is degraded (NFR-08a).
 */
export default function App() {
  return (
    <main className="page">
      <h1>Status</h1>
    </main>
  )
}
