import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { crmSummary } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";
import { money } from "./crmConfig";

export default function CrmHome() {
  const [s, setS] = useState(null);
  const [err, setErr] = useState("");
  useEffect(() => { crmSummary().then(setS).catch((e) => setErr(apiErrorMessage(e, "Couldn't load the CRM summary."))); }, []);
  if (err) return <p role="alert" className="crm-error">{err}</p>;
  if (!s) return <p role="status">Loading…</p>;
  const cards = [
    ["leads", "Open leads", s.leads, "/crm/leads"],
    ["hot", "Hot leads", s.hotLeads, "/crm/leads?category=HOT"],
    ["deals", "Open deals", s.openDeals, "/crm/deals"],
    ["companies", "Companies", s.companies, "/crm/companies"],
    ["contacts", "Contacts", s.contacts, "/crm/contacts"],
  ].filter((c) => c[2] != null);
  const values = Object.entries(s.openValueByCurrency || {});
  const weighted = s.weightedValueByCurrency || {};
  const empty = cards.every((c) => !c[2]);
  return (
    <div>
      <div className="crm-cards">
        {cards.map(([k, label, n, to]) => <Link key={k} to={to} className="crm-card"><span className="crm-card-n">{n}</span><span>{label}</span></Link>)}
      </div>
      {values.length > 0 && (
        <section className="crm-panel" aria-label="Open pipeline value">
          <h2>Open pipeline</h2>
          {values.map(([cur, total]) => (
            <p key={cur}><strong>{money(total, cur)}</strong> open · <strong>{money(weighted[cur], cur)}</strong> weighted by probability</p>
          ))}
          {s.openValueIsPartial && <p className="crm-muted">Showing the first 100 open deals.</p>}
        </section>
      )}
      {empty && (
        <section className="crm-panel">
          <h2>Start your pipeline</h2>
          <p>Nothing here yet. Add a <Link to="/crm/leads">lead</Link>, or a <Link to="/crm/companies">company</Link> and a <Link to="/crm/deals">deal</Link>.</p>
        </section>
      )}
    </div>
  );
}
