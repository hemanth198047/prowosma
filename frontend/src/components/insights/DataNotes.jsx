/** What a person needs to know about how complete the numbers are, and what can't be reported yet. */
export function DataNotes({ quality }) {
  const notes = quality?.notes || [];
  if (!quality || (notes.length === 0 && !quality.partial)) return null;
  return (
    <div className="ins-banner" role="note">
      <strong>{quality.partial ? "Partial data" : "About this data"}</strong>
      <ul>{notes.map((n, i) => <li key={i}>{n}</li>)}</ul>
    </div>
  );
}

/** Reports the product can't produce yet, with the reason, so a missing chart is never a mystery. */
export function Unavailable({ items }) {
  if (!items?.length) return null;
  return (
    <section className="ins-card ins-card--wide ins-unavailable" aria-label="Reports not available yet">
      <h2>Not available yet</h2>
      <p className="ins-note">These reports need data Prowosma doesn't record today. They are left out rather than estimated.</p>
      <dl>
        {items.map((i) => (
          <div key={i.name}><dt>{i.name}</dt><dd>{i.why}</dd></div>
        ))}
      </dl>
    </section>
  );
}
