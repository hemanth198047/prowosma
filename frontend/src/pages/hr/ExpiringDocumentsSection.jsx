import { useEffect, useState } from "react";
import { getExpiringDocuments } from "../../api/hr";

/** Documents that have expired or will within the chosen number of days, for HR administrators. People who have left are not listed. */
export default function ExpiringDocumentsSection() {
  const [days, setDays] = useState(60);
  const [rows, setRows] = useState(null);
  const [state, setState] = useState("loading");
  useEffect(() => {
    let live = true;
    getExpiringDocuments(days).then((r) => { if (live) { setRows(r); setState("ok"); } })
      .catch((e) => { if (live) setState(e?.response?.status === 403 ? "hidden" : "error"); });
    return () => { live = false; };
  }, [days]);
  if (state === "hidden") return null;
  if (state === "error") return <p role="alert">Couldn't load expiring documents.</p>;
  if (!rows) return null;
  return (
    <section aria-label="Expiring documents">
      <h3>Documents expiring</h3>
      <label>Within the next
        <select aria-label="Expiry window" value={days} onChange={(e) => setDays(Number(e.target.value))}>
          {[30, 60, 90, 180, 365].map((n) => <option key={n} value={n}>{n} days</option>)}
        </select>
      </label>
      {rows.length === 0 ? <p className="muted">Nothing expires in this window.</p> : (
        <table className="crm-table"><thead><tr><th>Person</th><th>Document</th><th>Expires</th><th>Status</th></tr></thead>
          <tbody>{rows.map((r) => (
            <tr key={r.id}><td>{r.employeeName}</td><td>{r.title}</td><td>{r.expiresOn}</td>
              <td>{r.daysLeft < 0 ? `Expired ${-r.daysLeft} day${r.daysLeft === -1 ? "" : "s"} ago` : r.daysLeft === 0 ? "Expires today" : `${r.daysLeft} day${r.daysLeft === 1 ? "" : "s"} left`}</td></tr>))}
          </tbody></table>
      )}
    </section>
  );
}
