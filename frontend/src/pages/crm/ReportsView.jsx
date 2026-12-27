import { useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { getReportSummary } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";
import { money } from "./crmConfig";
import SavedReports from "./SavedReports";
import CrmDashboards from "./CrmDashboards";

const moneyMap = (m) => Object.entries(m || {}).map(([cur, v]) => money(v, cur)).join(" · ") || "—";
const NAMES = { pipeline: "Pipeline", forecast: "Forecast", winLoss: "Win and loss", leadSources: "Lead sources", tickets: "Tickets", renewals: "Renewals" };

export default function ReportsView() {
  const { me, can } = useOutletContext();
  const [r, setR] = useState(null);
  const [error, setError] = useState("");
  useEffect(() => { getReportSummary().then(setR).catch((e) => setError(apiErrorMessage(e, "Couldn't load the reports."))); }, []);
  if (error) return <p role="alert" className="crm-error">{error}</p>;
  if (!r) return <p role="status">Loading…</p>;
  const scopeNote = r.dealScope === "OWN" ? "Deal figures cover your own deals." : null;
  const maxStage = Math.max(1, ...(r.pipeline || []).map((s) => s.count));
  return (
    <div className="crm-reports">
      {scopeNote && <p className="crm-muted">{scopeNote}{r.leadScope === "OWN" ? " Lead figures cover your own leads." : ""}</p>}
      {r.hidden?.length > 0 && <p role="status" className="crm-muted">Not shown because your role can't read them: {r.hidden.map((h) => NAMES[h] || h).join(", ")}.</p>}
      {r.partial?.length > 0 && <p role="status" className="crm-muted">These cover only the most recent 2,000 records: {r.partial.join(", ")}.</p>}

      {r.pipeline && (
        <section className="crm-panel" aria-label="Pipeline">
          <h2>Pipeline</h2>
          {r.pipeline.every((s) => s.count === 0) ? <p className="crm-muted">No open deals.</p> : (
            <table className="crm-table">
              <thead><tr><th scope="col">Stage</th><th scope="col">Deals</th><th scope="col"></th><th scope="col">Value</th><th scope="col">Weighted</th></tr></thead>
              <tbody>{r.pipeline.map((s) => (
                <tr key={s.stage}><td>{s.stage}</td><td>{s.count}</td><td><div className="crm-bar" style={{ width: `${(s.count / maxStage) * 100}%` }} role="presentation" /></td><td>{moneyMap(s.total)}</td><td>{moneyMap(s.weighted)}</td></tr>
              ))}</tbody>
            </table>
          )}
        </section>
      )}

      {r.forecast && (
        <section className="crm-panel" aria-label="Forecast">
          <h2>Forecast by expected close month</h2>
          {Object.keys(r.forecast).length === 0 ? <p className="crm-muted">No open deals with an amount.</p> : Object.entries(r.forecast).map(([cur, months]) => (
            <table key={cur} className="crm-table" aria-label={`Forecast in ${cur}`}>
              <thead><tr><th scope="col">{cur}</th><th scope="col">Deals</th><th scope="col">Value</th><th scope="col">Weighted</th></tr></thead>
              <tbody>{Object.entries(months).map(([m, b]) => <tr key={m}><td>{m === "none" ? "No close date set" : m}</td><td>{b.count}</td><td>{money(b.total, cur)}</td><td>{money(b.weighted, cur)}</td></tr>)}</tbody>
            </table>
          ))}
        </section>
      )}

      {r.winLoss && (
        <section className="crm-panel" aria-label="Win and loss">
          <h2>Win and loss (last {r.winLoss.periodDays} days)</h2>
          {r.winLoss.won + r.winLoss.lost === 0 ? <p className="crm-muted">No closed deals yet.</p> : (
            <>
              <p><strong>{r.winLoss.won}</strong> won · <strong>{r.winLoss.lost}</strong> lost · win rate <strong>{r.winLoss.winRatePct}%</strong>{r.winLoss.avgCycleDays != null && <> · average {r.winLoss.avgCycleDays} days to win</>}</p>
              {Object.keys(r.winLoss.wonByOwner || {}).length > 0 && <ul>{Object.entries(r.winLoss.wonByOwner).map(([o, m]) => <li key={o}>{o}: {moneyMap(m)}</li>)}</ul>}
              {r.winLoss.lossReasons?.length > 0 && <p>Top reasons for losing: {r.winLoss.lossReasons.map((x) => `${x.reason} (${x.count})`).join(", ")}</p>}
            </>
          )}
        </section>
      )}

      {r.leadSources && (
        <section className="crm-panel" aria-label="Lead sources">
          <h2>Lead sources</h2>
          {r.leadSources.length === 0 ? <p className="crm-muted">No leads yet.</p> : (
            <table className="crm-table">
              <thead><tr><th scope="col">Source</th><th scope="col">Leads</th><th scope="col">Converted</th><th scope="col">Conversion</th></tr></thead>
              <tbody>{r.leadSources.map((s) => <tr key={s.source}><td>{s.source}</td><td>{s.leads}</td><td>{s.converted}</td><td>{s.conversionPct == null ? "—" : `${s.conversionPct}%`}</td></tr>)}</tbody>
            </table>
          )}
        </section>
      )}

      {r.tickets && (
        <section className="crm-panel" aria-label="Tickets">
          <h2>Tickets</h2>
          {r.tickets.total === 0 ? <p className="crm-muted">No tickets yet.</p> : (
            <p><strong>{r.tickets.open}</strong> open of {r.tickets.total} · <strong>{r.tickets.missedTarget}</strong> missed a target{r.tickets.avgResolutionHours != null && <> · average {r.tickets.avgResolutionHours} hours to resolve</>}</p>
          )}
        </section>
      )}

      {r.renewals && (
        <section className="crm-panel" aria-label="Renewals">
          <h2>Renewals in the next 90 days</h2>
          {r.renewals.length === 0 ? <p className="crm-muted">None due.</p> : (
            <table className="crm-table">
              <thead><tr><th scope="col">Contract</th><th scope="col">Ends</th><th scope="col">Value</th><th scope="col">Renewal deal</th></tr></thead>
              <tbody>{r.renewals.map((c) => <tr key={c.contractId}><td><a href={`/crm/contracts/${c.contractId}`}>{c.number}</a> {c.title}</td><td>{c.endDate} ({c.daysLeft} days)</td><td>{money(c.value, c.currency)}</td><td>{c.renewalOpen ? "Open" : "Not started"}</td></tr>)}</tbody>
            </table>
          )}
        </section>
      )}
      <SavedReports can={can} email={me?.email} />
      <CrmDashboards email={me?.email} />
      <p className="crm-muted">Figures are worked out when you open this page from your records. Reports can't be scheduled to arrive by e-mail yet.</p>
    </div>
  );
}
