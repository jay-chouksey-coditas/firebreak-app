type PlaceholderPageProps = {
  title: string
  description: string
}

/** Stand-in page for a product area that has no screens yet. */
export function PlaceholderPage({ title, description }: PlaceholderPageProps) {
  return (
    <section>
      <h1>{title}</h1>
      <p>{description}</p>
      <p className="muted">Nothing here yet.</p>
    </section>
  )
}
