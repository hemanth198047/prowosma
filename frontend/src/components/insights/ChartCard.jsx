import { useId, useState } from "react";

/**
 * Every chart and table in Reports & Analytics lives in one of these: a descriptive title, the unit,
 * a plain-language "how this is calculated", and the same numbers as a real table (the accessible
 * alternative to the picture). `table` = { columns: [{ key, label, num? }], rows: [...] }.
 */
export default function ChartCard({ title, unit, how, table, empty, emptyText = "Nothing to show for these filters.", wide, children, headerExtra, note }) {
  const [asTable, setAsTable] = useState(false);
  const id = useId();
  const hasTable = table && table.rows && table.rows.length > 0;
  return (
    <section className={`ins-card${wide ? " ins-card--wide" : ""}`} aria-labelledby={`${id}-t`}>
      <header className="ins-card-head">
        <div>
          <h2 id={`${id}-t`}>{title}</h2>
          {unit && <div className="ins-unit">{unit}</div>}
        </div>
        <div className="ins-card-tools">
          {headerExtra}
          {hasTable && !empty && (
            <button type="button" className="ins-link-btn" aria-pressed={asTable} onClick={() => setAsTable((v) => !v)}>
              {asTable ? "Show chart" : "Show as table"}
            </button>
          )}
        </div>
      </header>
      {empty ? (
        <div className="ins-empty">{emptyText}</div>
      ) : asTable && hasTable ? (
        <div className="ins-table-wrap" tabIndex={0} role="region" /* eslint-disable-line jsx-a11y/no-noninteractive-tabindex -- scrollable region must be keyboard-reachable */ aria-label={`${title}, as a table`}>
          <table className="ins-table">
            <caption className="ins-sr">{title}{unit ? `, ${unit}` : ""}</caption>
            <thead><tr>{table.columns.map((c) => <th key={c.key} scope="col" className={c.num ? "num" : ""}>{c.label}</th>)}</tr></thead>
            <tbody>
              {table.rows.map((r, i) => (
                <tr key={i}>{table.columns.map((c) => <td key={c.key} className={c.num ? "num" : ""}>{r[c.key] ?? "–"}</td>)}</tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <div className="ins-chart">{children}</div>
      )}
      {note && <div className="ins-note">{note}</div>}
      {how && (
        <details className="ins-how">
          <summary>How this is calculated</summary>
          <p>{how}</p>
        </details>
      )}
    </section>
  );
}
