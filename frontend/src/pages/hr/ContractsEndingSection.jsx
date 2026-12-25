import { useEffect, useState } from "react";
import { getContractsEnding } from "../../api/hr";

/** Fixed-term, contractor and intern contracts that end soon or have ended without a replacement. HR administrators only; people who have left are not listed. */
export default function ContractsEndingSection() {
  const [days, setDays] = useState(60);
  const [rows, setRows] = useState(null);
  const [state, setState] = useState("loading");
  useEffect(() => {
    let live = true;
    getContractsEnding(days).then((r) => { if (live) { setRows(r); setState("ok"); } }).catch((e) => { if (live) setState(e?.response?.status === 403 ? "hidden" : "error"); });
    return () => { live = false; };
  }, [days]);
  if (state === "hidden") return null;
  if (state === "error") return <p role="alert">Couldn't load contracts ending.</p>;
  if (!rows) return null;
  return (
    <section aria-label="Contracts ending">
      <h3>Contracts ending</h3>
      <label>Within the next
        <select aria-label="Contract window" value={days} onChange={(e) => setDays(Number(e.target.value))}>{[30, 60, 90, 180, 365].map((n) => <option key={n} value={n}>{n} days</option>)}</select>
      </label>
      {rows.length === 0 ? <p className="muted">No contracts end in this window.</p> : (
        <table className="crm-table"><thead><tr><th>Person</th><th>Contract</th><th>Ends</th><th>Status</th></tr></thead>
          <tbody>{rows.map((r) => (
            <tr key={r.id}><td>{r.employeeName}</td><td>{r.type.toLowerCase().replace("_", " ")}</td><td>{r.endDate}</td>
              <td>{r.daysLeft < 0 ? `Ended ${-r.daysLeft} day${r.daysLeft === -1 ? "" : "s"} ago, not renewed` : r.daysLeft === 0 ? "Ends today" : `${r.daysLeft} day${r.daysLeft === 1 ? "" : "s"} left`}</td></tr>))}
          </tbody></table>
      )}
    </section>
  );
}
