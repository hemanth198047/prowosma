import { useEffect, useState } from "react";
import { getExpiringCertifications } from "../../api/hr";

/** Certifications that have lapsed or will within the chosen number of days, for HR administrators. People who have left are not listed. Nothing is sent. */
export default function ExpiringCertificationsSection() {
  const [days, setDays] = useState(90);
  const [rows, setRows] = useState(null);
  const [state, setState] = useState("loading");
  useEffect(() => {
    let live = true;
    getExpiringCertifications(days).then((r) => { if (live) { setRows(r); setState("ok"); } })
      .catch((e) => { if (live) setState(e?.response?.status === 403 ? "hidden" : "error"); });
    return () => { live = false; };
  }, [days]);
  if (state === "hidden") return null;
  if (state === "error") return <p role="alert">Couldn't load expiring certifications.</p>;
  if (!rows) return null;
  return (
    <section aria-label="Expiring certifications">
      <h3>Certifications expiring</h3>
      <label>Within the next
        <select aria-label="Certification window" value={days} onChange={(e) => setDays(Number(e.target.value))}>
          {[30, 60, 90, 180, 365].map((n) => <option key={n} value={n}>{n} days</option>)}
        </select>
      </label>
      {rows.length === 0 ? <p className="muted">No certification lapses in this window.</p> : (
        <table className="crm-table"><thead><tr><th>Person</th><th>Certification</th><th>Expires</th><th>Status</th></tr></thead>
          <tbody>{rows.map((r) => <tr key={r.employeeId + r.certification}><td>{r.name}</td><td>{r.certification}</td><td>{r.expiresOn}</td><td>{r.expired ? "Lapsed" : "Due"}</td></tr>)}</tbody></table>
      )}
    </section>
  );
}
