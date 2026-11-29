import { useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import { X } from "lucide-react";
import { getInsightRecords } from "../../api/insights";
import { formatDate } from "../../utils/insights";
import { statusText } from "../../utils/statusText";

const PAGE = 25;

/** The tasks behind a number, for the same filters the report was drawn with. Authorisation is the server's: it only returns what you can see. */
export default function RecordsDrawer({ drill, params, onClose }) {
  const [page, setPage] = useState(0);
  const [result, setResult] = useState({ key: null, data: null, error: false });
  const closeRef = useRef(null);
  const metric = drill?.metric;
  const key = `${metric}|${JSON.stringify(params)}|${page}`;

  useEffect(() => { setPage(0); }, [metric]);   // eslint-disable-line react-hooks/set-state-in-effect
  useEffect(() => {
    if (!metric) return undefined;
    let live = true;
    getInsightRecords({ ...params, metric, page, size: PAGE })
      .then((res) => live && setResult({ key, data: res.data, error: false }))
      .catch(() => live && setResult({ key, data: null, error: true }));
    return () => { live = false; };
  }, [metric, params, page, key]);
  useEffect(() => {
    if (!metric) return undefined;
    closeRef.current?.focus();
    const onKey = (e) => { if (e.key === "Escape") onClose(); };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [metric, onClose]);

  if (!metric) return null;
  const loading = result.key !== key;
  const data = result.data;
  const total = data?.total ?? 0;
  const pages = Math.max(1, Math.ceil(total / PAGE));

  return (
    // eslint-disable-next-line jsx-a11y/click-events-have-key-events, jsx-a11y/no-static-element-interactions -- clicking outside is a mouse shortcut; Escape and the Close button are the keyboard routes
    <div className="ins-drawer-backdrop" onClick={onClose}>
      {/* eslint-disable-next-line jsx-a11y/click-events-have-key-events, jsx-a11y/no-noninteractive-element-interactions -- only stops the backdrop click */}
      <aside className="ins-drawer" role="dialog" aria-modal="true" aria-label={drill.title} onClick={(e) => e.stopPropagation()}>
        <header>
          <div>
            <h2>{drill.title}</h2>
            <div className="ins-unit">{loading ? "Loading…" : `${total} task${total === 1 ? "" : "s"}, with the filters you have set`}</div>
          </div>
          <button ref={closeRef} type="button" className="ins-icon-btn" onClick={onClose} aria-label="Close"><X size={16} aria-hidden="true" /></button>
        </header>
        {result.error && !loading ? <div className="ins-empty">Couldn't load these tasks.</div> : null}
        {!loading && !result.error && total === 0 && <div className="ins-empty">No tasks match.</div>}
        {!loading && data?.rows?.length > 0 && (
          <div className="ins-table-wrap">
            <table className="ins-table">
              <caption className="ins-sr">{drill.title}</caption>
              <thead><tr><th scope="col">Task</th><th scope="col">Project</th><th scope="col">Status</th><th scope="col">Priority</th><th scope="col">Due</th><th scope="col">Assigned to</th></tr></thead>
              <tbody>
                {data.rows.map((r) => (
                  <tr key={r.id}>
                    <td><Link to={`/tasks?highlight=${encodeURIComponent(r.id)}`}>{r.title}</Link></td>
                    <td>{r.project || "–"}</td>
                    <td>{statusText(r.status)}</td>
                    <td>{statusText(r.priority)}</td>
                    <td>{r.dueDate ? formatDate(r.dueDate) : "–"}</td>
                    <td>{r.assignees?.length ? r.assignees.join(", ") : "Unassigned"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {pages > 1 && (
          <nav className="ins-pager" aria-label="Pages">
            <button type="button" className="ins-link-btn" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>Previous</button>
            <span>Page {page + 1} of {pages}</span>
            <button type="button" className="ins-link-btn" disabled={page + 1 >= pages} onClick={() => setPage((p) => p + 1)}>Next</button>
          </nav>
        )}
      </aside>
    </div>
  );
}
