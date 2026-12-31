import { useCallback, useEffect, useState } from "react";
import { addHiringCost, deleteHiringCost, getCareerSite, getHiringCosts, saveCareerSite } from "../../api/recruiting";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const CATEGORIES = ["ADVERTISING", "AGENCY", "REFERRAL", "TOOLS", "TRAVEL", "OTHER"];

/** The public careers page switch, and the money spent on hiring with cost per hire. HR administrators only. */
export default function CareersAndCosts({ jobs, costPerHire, onChanged }) {
  const { show } = useToast();
  const [site, setSite] = useState(null);
  const [costs, setCosts] = useState(null);
  const [f, setF] = useState({ amount: "", currency: "INR", category: "ADVERTISING", jobId: "", note: "" });
  const [name, setName] = useState(""); const [notice, setNotice] = useState("");
  const load = useCallback(async () => {
    try { const [s, c] = await Promise.all([getCareerSite(), getHiringCosts()]); setSite(s); setName(s?.companyName || ""); setNotice(s?.privacyNotice || ""); setCosts(Array.isArray(c) ? c : []); }
    catch { setSite(false); }
  }, []);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { await fn(); if (ok) show(ok, "success"); await load(); if (onChanged) onChanged(); } catch (x) { show(errText(x, "That didn't work."), "error"); } }
  if (site === false) return <section><p role="alert">Couldn't load the careers page settings.</p><button className="btn" type="button" onClick={load}>Retry</button></section>;
  if (!site) return <section role="status">Loading…</section>;
  const link = site.enabled && site.key ? `${window.location.origin}/careers/${site.key}` : null;
  const perHire = costPerHire && typeof costPerHire === "object" ? Object.entries(costPerHire) : [];
  const jobs_ = Array.isArray(jobs) ? jobs : [];
  return (
    <>
      <section>
        <h3>Careers page</h3>
        <p className="muted">A public page that lists your open jobs and lets people apply. It is off until you turn it on. Anyone with the link can open it. Applicants can attach a resume, which is virus-scanned and only read for contact details you then check. Each application gets one confirmation e-mail with a reference (no marketing).</p>
        <label><input type="checkbox" checked={!!site.enabled} onChange={(e) => run(() => saveCareerSite({ enabled: e.target.checked }), e.target.checked ? "Careers page is on." : "Careers page is off.")} /> Careers page is on</label>
        {link && <p>Link: <a href={link} target="_blank" rel="noreferrer">{link}</a>{" "}<button className="btn" type="button" onClick={() => run(() => saveCareerSite({ rotateKey: true }), "New link made. The old link no longer works.")}>Make a new link</button></p>}
        <form className="crm-panel acc-form-grid" aria-label="Careers page name" onSubmit={(e) => { e.preventDefault(); run(() => saveCareerSite({ companyName: name }), "Saved."); }}>
          <label>Company name shown on the page<input maxLength={120} value={name} onChange={(e) => setName(e.target.value)} /></label>
          <button className="btn" type="submit">Save name</button>
        </form>
        <label><input type="checkbox" checked={site.acknowledge !== false} onChange={(e) => run(() => saveCareerSite({ acknowledge: e.target.checked }), e.target.checked ? "Confirmation e-mails are on." : "Confirmation e-mails are off.")} /> E-mail applicants one confirmation with their reference</label>
        <form className="crm-panel acc-form-grid" aria-label="Privacy notice" onSubmit={(e) => { e.preventDefault(); run(() => saveCareerSite({ privacyNotice: notice }), "Saved."); }}>
          <label>What applicants are told about their details<textarea rows={3} maxLength={2000} value={notice} onChange={(e) => setNotice(e.target.value)} placeholder="Leave empty to use the standard wording" /></label>
          <button className="btn" type="submit">Save privacy notice</button>
        </form>
      </section>
      <section>
        <h3>Cost of hiring</h3>
        {perHire.length === 0 ? <p className="muted">No costs recorded yet.</p> : (
          <ul>{perHire.map(([cur, v]) => <li key={cur}>{cur}: total {v.totalCost}, {v.costPerHire == null ? "cost per hire shown once someone is hired" : `${v.costPerHire} per hire`}</li>)}</ul>
        )}
        <form className="crm-panel acc-form-grid" aria-label="Record a hiring cost" onSubmit={async (e) => { e.preventDefault(); await run(() => addHiringCost({ ...f, jobId: f.jobId || undefined }), "Cost recorded."); setF({ ...f, amount: "", note: "" }); }}>
          <label>Amount<input required inputMode="decimal" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} /></label>
          <label>Currency<input required maxLength={3} value={f.currency} onChange={(e) => setF({ ...f, currency: e.target.value.toUpperCase() })} /></label>
          <label>Kind<select value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })}>{CATEGORIES.map((c) => <option key={c} value={c}>{c.toLowerCase()}</option>)}</select></label>
          <label>Job<select value={f.jobId} onChange={(e) => setF({ ...f, jobId: e.target.value })}><option value="">All hiring</option>{jobs_.map((j) => <option key={j.id} value={j.id}>{j.title}</option>)}</select></label>
          <label>Note<input maxLength={300} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} /></label>
          <button className="btn" type="submit">Record cost</button>
        </form>
        {(costs || []).length > 0 && (
          <table className="crm-table"><thead><tr><th>Date</th><th>Kind</th><th className="acc-num">Amount</th><th>Note</th><th /></tr></thead><tbody>{costs.map((c) => (
            <tr key={c.id}><td>{c.incurredOn}</td><td>{String(c.category || "").toLowerCase()}</td><td className="acc-num">{c.amount} {c.currency}</td><td>{c.note}</td>
              <td><button className="btn" type="button" aria-label={`Delete cost ${c.amount} ${c.currency}`} onClick={() => run(() => deleteHiringCost(c.id), "Deleted.")}>Delete</button></td></tr>))}</tbody></table>
        )}
      </section>
    </>
  );
}
