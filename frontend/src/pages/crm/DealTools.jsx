import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { listRecords, mergeRecords, partnerPerformance, updateRecord } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";
import { money } from "./crmConfig";

const moneyMap = (m) => Object.entries(m || {}).map(([cur, v]) => money(v, cur)).join(" · ") || "—";

/** Partner on a deal. Only people who may read partners see it; only those who may update the deal can change it. */
export function DealPartner({ deal, can, onChanged }) {
  const [partners, setPartners] = useState([]);
  const [error, setError] = useState("");
  useEffect(() => { if (can("PARTNER", "READ")) listRecords("partners", { size: 100, status: "ACTIVE" }).then((r) => setPartners(r.items)).catch(() => setPartners([])); }, [can]);
  if (!can("PARTNER", "READ")) return null;
  const pick = async (e) => {
    setError("");
    try { await updateRecord("deals", deal.id, { partnerId: e.target.value || null, version: deal.version }); onChanged(); }
    catch (err) { setError(apiErrorMessage(err, "Couldn't change the partner.")); }
  };
  const canEdit = can("DEAL", "UPDATE") && deal.status === "OPEN" && !deal.archived;
  const current = partners.find((p) => p.id === deal.partnerId);
  return (
    <section className="crm-panel" aria-label="Partner">
      <h3>Partner</h3>
      {canEdit ? (
        <select aria-label="Partner on this deal" value={deal.partnerId || ""} onChange={pick}>
          <option value="">No partner</option>
          {deal.partnerId && !current && <option value={deal.partnerId}>Current partner</option>}
          {partners.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
        </select>
      ) : deal.partnerId ? <Link to={`/crm/partners/${deal.partnerId}`}>{current?.name || "Open partner"}</Link> : <p className="crm-muted">No partner.</p>}
      {error && <p role="alert" className="crm-error">{error}</p>}
    </section>
  );
}

/** Merge another open deal of the same company into this one. */
export function DealMerge({ deal, can, onMerged }) {
  const [open, setOpen] = useState(false);
  const [others, setOthers] = useState(null);
  const [pick, setPick] = useState("");
  const [error, setError] = useState("");
  if (!can("DEAL", "UPDATE") || !can("DEAL", "DELETE") || deal.status !== "OPEN" || deal.archived) return null;
  const start = async () => {
    setOpen(true); setError("");
    try { const r = await listRecords("deals", { size: 100, status: "OPEN", ...(deal.companyId ? { companyId: deal.companyId } : {}) }); setOthers(r.items.filter((d) => d.id !== deal.id && d.status === "OPEN" && (!deal.companyId || d.companyId === deal.companyId || !d.companyId))); }
    catch (e) { setError(apiErrorMessage(e, "Couldn't list deals.")); }
  };
  const go = async () => {
    setError("");
    try { await mergeRecords("deals", deal.id, pick); setOpen(false); setPick(""); onMerged(); }
    catch (e) { setError(apiErrorMessage(e, "The merge didn't finish.")); }
  };
  if (!open) return <button type="button" className="btn-secondary" onClick={start}>Merge another deal into this one</button>;
  return (
    <section className="crm-panel" aria-label="Merge deals">
      <h3>Merge another deal into this one</h3>
      <p className="crm-muted">This deal keeps its own amount and stage. The other deal's quotes, contracts, tickets and activity move here, and it is archived (not deleted). Only open deals of the same company can be merged.</p>
      {others && others.length === 0 && <p className="crm-muted">No other open deals to merge.</p>}
      {others && others.length > 0 && (
        <select aria-label="Deal to merge in" value={pick} onChange={(e) => setPick(e.target.value)}>
          <option value="">Choose a deal</option>{others.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}
        </select>
      )}
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div className="crm-actions"><button type="button" className="btn-primary" disabled={!pick} onClick={go}>Merge into this deal</button><button type="button" className="btn-secondary" onClick={() => setOpen(false)}>Cancel</button></div>
    </section>
  );
}

/** Deals, won value and estimated commission for a partner. */
export function PartnerPerformance({ id, can }) {
  const [p, setP] = useState(null);
  const [error, setError] = useState("");
  useEffect(() => { if (can("DEAL", "READ")) partnerPerformance(id).then(setP).catch((e) => setError(apiErrorMessage(e, "Couldn't load performance."))); }, [id, can]);
  if (!can("DEAL", "READ")) return <p className="crm-muted">Your role can't see deals, so performance isn't shown.</p>;
  if (error) return <p role="alert" className="crm-error">{error}</p>;
  if (!p) return <p role="status">Loading…</p>;
  return (
    <section className="crm-panel" aria-label="Partner performance">
      <h3>Performance</h3>
      <dl className="crm-facts">
        <div><dt>Open deals</dt><dd>{p.open} ({moneyMap(p.openValue)})</dd></div>
        <div><dt>Won deals</dt><dd>{p.won} ({moneyMap(p.wonValue)})</dd></div>
        <div><dt>Lost deals</dt><dd>{p.lost}</dd></div>
        <div><dt>Estimated commission at {p.commissionPct}%</dt><dd>{moneyMap(p.estimatedCommission)}</dd></div>
      </dl>
      <p className="crm-muted">{p.commissionNote}{p.partial ? " Only the most recent 2,000 deals are counted." : ""}</p>
    </section>
  );
}
