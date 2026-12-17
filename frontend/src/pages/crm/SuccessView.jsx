import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { getAccounts } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

const LABEL = { GREEN: "Healthy", AMBER: "Needs attention", RED: "At risk", UNKNOWN: "Not enough information" };

export default function SuccessView() {
  const [band, setBand] = useState("");
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  const [open, setOpen] = useState(null);
  useEffect(() => {
    setData(null); setError("");
    getAccounts(band).then(setData).catch((e) => setError(apiErrorMessage(e, "Couldn't load account health.")));
  }, [band]);
  if (error) return <p role="alert" className="crm-error">{error}</p>;
  if (!data) return <p role="status">Loading…</p>;
  return (
    <section aria-label="Customer success">
      <div className="crm-toolbar">
        <select aria-label="Health" value={band} onChange={(e) => setBand(e.target.value)}>
          <option value="">All accounts</option><option value="RED">At risk</option><option value="AMBER">Needs attention</option><option value="GREEN">Healthy</option><option value="UNKNOWN">Not enough information</option>
        </select>
      </div>
      <p className="crm-muted">Health comes from tickets, logged calls, e-mails and meetings, and contract renewals. Customers are companies marked as customers; winning a deal marks its company.</p>
      {data.ignored?.length > 0 && <p role="status" className="crm-muted">Your role can't read {data.ignored.join(", ")}, so the scores leave those out.</p>}
      {data.isPartial && <p className="crm-muted">Showing the first 300 customers.</p>}
      {data.accounts.length === 0 && <div className="empty-state"><h2>{band ? "No accounts in this group" : "No customers yet"}</h2>{!band && <p>Mark a company as a customer, or win a deal, and it will show here.</p>}</div>}
      {data.accounts.length > 0 && (
        <table className="crm-table">
          <thead><tr><th scope="col">Account</th><th scope="col">Health</th><th scope="col">Open tickets</th><th scope="col">Last contact</th><th scope="col">Contract ends</th></tr></thead>
          <tbody>
            {data.accounts.map((a) => (
              <tr key={a.companyId}>
                <td><Link to={`/crm/companies/${a.companyId}`}>{a.name}</Link></td>
                <td>
                  <button type="button" className={`crm-band crm-band-${a.band.toLowerCase()}`} aria-expanded={open === a.companyId} onClick={() => setOpen(open === a.companyId ? null : a.companyId)}>
                    {LABEL[a.band]}{a.score != null ? ` · ${a.score}` : ""}
                  </button>
                  {open === a.companyId && <ul className="crm-reasons" aria-label={`Why ${a.name} is ${LABEL[a.band].toLowerCase()}`}>{a.reasons.map((r, i) => <li key={i}>{r.text}{r.points ? ` (${r.points})` : ""}</li>)}</ul>}
                </td>
                <td>{a.openTickets}</td>
                <td>{a.daysSinceContact == null ? "Never logged" : `${a.daysSinceContact} days ago`}</td>
                <td>{a.contractEnds || "—"}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
