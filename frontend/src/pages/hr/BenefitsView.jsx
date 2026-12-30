import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { endBenefit, enrolBenefit, fileBenefitClaim, getBenefitClaims, getBenefitEnrolments, getBenefitPlans, getBenefitRenewals, getBenefitRoster, saveBenefitPlan, setBenefitClaimStatus } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import BenefitChangesSection from "./BenefitChangesSection";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const TYPES = [["HEALTH_INSURANCE", "Health insurance"], ["LIFE_INSURANCE", "Life insurance"], ["ACCIDENT_INSURANCE", "Accident insurance"], ["MEAL", "Meal"], ["TRANSPORT", "Transport"], ["WELLNESS", "Wellness"], ["OTHER", "Other"]];
const INSURANCE = new Set(["HEALTH_INSURANCE", "LIFE_INSURANCE", "ACCIDENT_INSURANCE"]);
const typeLabel = (v) => (TYPES.find(([k]) => k === v) || [v, v])[1];
const CLAIM_NEXT = { SUBMITTED: ["WITH_INSURER", "APPROVED", "REJECTED"], WITH_INSURER: ["APPROVED", "REJECTED"], APPROVED: ["SETTLED", "REJECTED"], REJECTED: [], SETTLED: [] };
const BLANK = { prorationMode: "DAYS", prorationReason: "", name: "", type: "HEALTH_INSURANCE", provider: "", policyNumber: "", coverageAmount: "", employeeMonthlyCost: "", employerMonthlyCost: "", allowDependants: false, maxDependants: 0, minServiceMonths: 0, enrolFrom: "", enrolTo: "", policyStart: "", renewalDate: "" };

/** Benefits and insurance: what is on offer, my cover and claims; for HR the plans, the insurer's roster and cost, renewals and the claims queue. */
export default function BenefitsView() {
  const admin = !!useOutletContext()?.admin;
  const { show } = useToast();
  const [plans, setPlans] = useState(null);
  const [mine, setMine] = useState([]);
  const [claims, setClaims] = useState([]);
  const [all, setAll] = useState([]);
  const [renewals, setRenewals] = useState([]);
  const [roster, setRoster] = useState(null);
  const [error, setError] = useState(false);
  const [deps, setDeps] = useState({});
  const [pf, setPf] = useState(BLANK);
  const [editing, setEditing] = useState(null);
  const [showChanges, setShowChanges] = useState(false);
  const [cf, setCf] = useState({ enrolmentId: "", claimant: "", incidentDate: "", amount: "", description: "" });

  const load = useCallback(async () => {
    try {
      setError(false);
      setPlans(await getBenefitPlans());
      setMine(await getBenefitEnrolments("mine"));
      setClaims(await getBenefitClaims("mine"));
      if (admin) { setAll(await getBenefitClaims("all")); setRenewals(await getBenefitRenewals(60)); }
    } catch { setError(true); }
  }, [admin]);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { const r = await fn(); if (ok) show(ok, "success"); await load(); return r; } catch (x) { show(errText(x, "That didn't work."), "error"); return null; } }

  if (error) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load benefits.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!plans) return <div className="crm-page" role="status">Loading…</div>;
  const active = mine.filter((e) => e.status === "ACTIVE");
  const insured = active.filter((e) => INSURANCE.has(e.type));

  function addDep(planId) { setDeps({ ...deps, [planId]: [...(deps[planId] || []), { name: "", relationship: "", dateOfBirth: "" }] }); }
  function setDep(planId, i, k, v) { setDeps({ ...deps, [planId]: deps[planId].map((d, j) => (j === i ? { ...d, [k]: v } : d)) }); }
  function savePlan(e) {
    e.preventDefault();
    const body = { ...pf };
    for (const k of ["coverageAmount", "employeeMonthlyCost", "employerMonthlyCost", "enrolFrom", "enrolTo", "policyStart", "renewalDate", "provider", "policyNumber"]) if (body[k] === "") delete body[k];
    run(() => saveBenefitPlan(editing, body), editing ? "Plan updated." : "Plan added.").then((r) => { if (r) { setPf(BLANK); setEditing(null); } });
  }
  async function showRoster(id) { try { setRoster(await getBenefitRoster(id)); } catch (x) { show(errText(x, "Couldn't load the roster."), "error"); } }
  function csv() {
    const lines = [["Employee number", "Employee", "Cover from", "Dependants"], ...roster.rows.map((r) => [r.employeeNumber, r.employee, r.startDate, r.dependants.join("; ")])];
    const text = lines.map((l) => l.map((c) => `"${String(c ?? "").replaceAll('"', '""').replace(/^([=+\-@])/, "'$1")}"`).join(",")).join("\r\n");
    const a = document.createElement("a"); a.href = URL.createObjectURL(new Blob([text], { type: "text/csv" })); a.download = "benefit-roster.csv"; a.click();
  }
  function decide(k, to) {
    const body = { status: to };
    if (to === "APPROVED") { const v = window.prompt(`Approved amount (claimed ${k.amount})`, k.amount); if (!v) return; body.approvedAmount = v; }
    if (to === "REJECTED") { const n = window.prompt("Why is it being rejected?"); if (!n || !n.trim()) return; body.note = n.trim(); }
    run(() => setBenefitClaimStatus(k.id, body), "Claim updated.");
  }

  return (
    <div className="crm-page">
      <section aria-label="Benefits on offer" className="crm-panel">
        <h3>Benefits on offer</h3>
        {plans.length === 0 ? <p className="muted">No benefit plans have been set up.</p> : plans.map((p) => (
          <article key={p.id} className="crm-panel">
            <h4>{p.name} <span className="muted">({typeLabel(p.type)}{p.provider ? `, ${p.provider}` : ""})</span></h4>
            {p.coverageAmount && <p>Cover up to {p.coverageAmount} {p.currency}. Your cost: {p.employeeMonthlyCost} {p.currency} a month.</p>}
            {p.description && <p>{p.description}</p>}
            {admin ? (
              <>
                <p className="muted">{p.enrolled} enrolled{p.renewalDate ? ` · renews ${p.renewalDate}` : ""}{p.policyNumber ? ` · policy ${p.policyNumber}` : ""}{p.active ? "" : " · closed"}</p>
                <button className="btn" type="button" onClick={() => showRoster(p.id)}>Roster and cost</button>{" "}
                <button className="btn" type="button" onClick={() => { setEditing(p.id); setPf({ ...BLANK, ...Object.fromEntries(Object.entries(p).filter(([, v]) => v != null)) }); }}>Edit</button>
              </>
            ) : p.enrolmentId ? <p><strong>You are enrolled.</strong></p> : p.eligible && p.windowOpen ? (
              <>
                {p.allowDependants && <fieldset><legend>Dependants (up to {p.maxDependants})</legend>
                  {(deps[p.id] || []).map((d, i) => (
                    <div key={i} className="acc-form-grid">
                      <label>Name<input value={d.name} onChange={(e) => setDep(p.id, i, "name", e.target.value)} /></label>
                      <label>Relationship<input value={d.relationship} onChange={(e) => setDep(p.id, i, "relationship", e.target.value)} /></label>
                      <label>Date of birth<input type="date" value={d.dateOfBirth} onChange={(e) => setDep(p.id, i, "dateOfBirth", e.target.value)} /></label>
                    </div>))}
                  <button className="btn" type="button" onClick={() => addDep(p.id)}>Add a dependant</button>
                </fieldset>}
                <button className="btn" type="button" onClick={() => run(() => enrolBenefit(p.id, { dependants: (deps[p.id] || []).map((d) => ({ ...d, dateOfBirth: d.dateOfBirth || undefined })) }), "You are enrolled.")}>Enrol</button>
              </>
            ) : <p className="muted">{p.eligible ? "Enrolment is not open right now. Ask HR." : p.reason}</p>}
          </article>
        ))}
      </section>

      <section aria-label="My cover" className="crm-panel">
        <h3>My cover</h3>
        {active.length === 0 ? <p className="muted">You are not enrolled in anything.</p> : active.map((e) => (
          <p key={e.id}>{e.plan} since {e.startDate}{e.dependants.length ? `, covering ${e.dependants.map((d) => d.name).join(", ")}` : ""} <button className="btn" type="button" onClick={() => { if (window.confirm(`End your cover under ${e.plan}?`)) run(() => endBenefit(e.id), "Cover ended."); }}>End cover</button></p>
        ))}
      </section>

      {insured.length > 0 && (
        <section aria-label="Insurance claims" className="crm-panel">
          <h3>Make an insurance claim</h3>
          <form className="acc-form-grid" aria-label="New claim" onSubmit={(e) => { e.preventDefault(); run(() => fileBenefitClaim({ ...cf, claimant: cf.claimant || undefined }), "Claim sent.").then((r) => r && setCf({ ...cf, amount: "", description: "" })); }}>
            <label>Plan<select required value={cf.enrolmentId} onChange={(e) => setCf({ ...cf, enrolmentId: e.target.value })}><option value="">Choose</option>{insured.map((e) => <option key={e.id} value={e.id}>{e.plan}</option>)}</select></label>
            <label>For<select value={cf.claimant} onChange={(e) => setCf({ ...cf, claimant: e.target.value })}><option value="">Me</option>{(insured.find((e) => e.id === cf.enrolmentId)?.dependants || []).map((d) => <option key={d.name} value={d.name}>{d.name}</option>)}</select></label>
            <label>Date it happened<input required type="date" value={cf.incidentDate} onChange={(e) => setCf({ ...cf, incidentDate: e.target.value })} /></label>
            <label>Amount<input required inputMode="decimal" value={cf.amount} onChange={(e) => setCf({ ...cf, amount: e.target.value })} /></label>
            <label>What happened<textarea required rows={2} maxLength={1000} value={cf.description} onChange={(e) => setCf({ ...cf, description: e.target.value })} /></label>
            <button className="btn" type="submit">Send claim</button>
          </form>
        </section>
      )}
      <section aria-label="My claims" className="crm-panel">
        <h3>My claims</h3>
        {claims.length === 0 ? <p className="muted">None.</p> : <ul>{claims.map((k) => <li key={k.id}>{k.plan}: {k.amount} for {k.claimant}, {k.incidentDate} — <strong>{k.status}</strong>{k.approvedAmount ? ` (approved ${k.approvedAmount})` : ""}{k.note ? ` — ${k.note}` : ""}</li>)}</ul>}
      </section>

      {admin && (
        <>
          <section aria-label="Plan form" className="crm-panel">
            <h3>{editing ? "Edit plan" : "Add a plan"}</h3>
            <form className="acc-form-grid" aria-label="Benefit plan" onSubmit={savePlan}>
              <label>Name<input required maxLength={120} value={pf.name} onChange={(e) => setPf({ ...pf, name: e.target.value })} /></label>
              <label>Type<select value={pf.type} onChange={(e) => setPf({ ...pf, type: e.target.value })}>{TYPES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
              <label>Provider<input value={pf.provider} onChange={(e) => setPf({ ...pf, provider: e.target.value })} /></label>
              <label>Policy number<input value={pf.policyNumber} onChange={(e) => setPf({ ...pf, policyNumber: e.target.value })} /></label>
              <label>Cover amount<input inputMode="decimal" value={pf.coverageAmount} onChange={(e) => setPf({ ...pf, coverageAmount: e.target.value })} /></label>
              <label>Employee cost a month<input inputMode="decimal" value={pf.employeeMonthlyCost} onChange={(e) => setPf({ ...pf, employeeMonthlyCost: e.target.value })} /></label>
              <label>Company cost a month<input inputMode="decimal" value={pf.employerMonthlyCost} onChange={(e) => setPf({ ...pf, employerMonthlyCost: e.target.value })} /></label>
              <label>Charged<select aria-label="Charged" value={pf.prorationMode || "DAYS"} onChange={(e) => setPf({ ...pf, prorationMode: e.target.value })}><option value="DAYS">By days covered (default)</option><option value="FULL_PERIOD">Whole month if covered any day (exception)</option><option value="FIRST_DAY_ONLY">Whole month only if covered on the 1st (exception)</option></select></label>
              {(pf.prorationMode || "DAYS") !== "DAYS" && <label>Why the exception<input aria-label="Why the exception" required maxLength={300} value={pf.prorationReason || ""} onChange={(e) => setPf({ ...pf, prorationReason: e.target.value })} /></label>}
              <label>Months of service needed<input type="number" min="0" max="120" value={pf.minServiceMonths} onChange={(e) => setPf({ ...pf, minServiceMonths: e.target.value })} /></label>
              <label><input type="checkbox" checked={pf.allowDependants} onChange={(e) => setPf({ ...pf, allowDependants: e.target.checked })} /> Dependants can be covered</label>
              {pf.allowDependants && <label>Most dependants<input type="number" min="0" max="20" value={pf.maxDependants} onChange={(e) => setPf({ ...pf, maxDependants: e.target.value })} /></label>}
              <label>Enrolment opens<input type="date" value={pf.enrolFrom} onChange={(e) => setPf({ ...pf, enrolFrom: e.target.value })} /></label>
              <label>Enrolment closes<input type="date" value={pf.enrolTo} onChange={(e) => setPf({ ...pf, enrolTo: e.target.value })} /></label>
              <label>Policy starts<input type="date" value={pf.policyStart} onChange={(e) => setPf({ ...pf, policyStart: e.target.value })} /></label>
              <label>Renews on<input type="date" value={pf.renewalDate} onChange={(e) => setPf({ ...pf, renewalDate: e.target.value })} /></label>
              <button className="btn" type="submit">{editing ? "Save plan" : "Add plan"}</button>
              {editing && <button className="btn" type="button" onClick={() => { setEditing(null); setPf(BLANK); }}>Cancel</button>}
            </form>
            <p className="muted">Costs here feed the insurer's roster. When benefits are switched on in payroll, each month charges them by the days the person is covered and employed.</p>
          </section>
          <p><button className="btn" type="button" onClick={() => setShowChanges((v) => !v)}>{showChanges ? "Hide back-dated changes and tax rules" : "Open back-dated changes and tax rules"}</button></p>
          {showChanges && <BenefitChangesSection />}
          {renewals.length > 0 && <section aria-label="Renewals" className="crm-panel"><h3>Renewing within 60 days</h3><ul>{renewals.map((r) => <li key={r.id}>{r.name}: {r.renewalDate} ({r.daysLeft < 0 ? `${-r.daysLeft} days overdue` : `${r.daysLeft} days`})</li>)}</ul></section>}
          {roster && (
            <section aria-label="Roster" className="crm-panel">
              <h3>{roster.plan}: roster</h3>
              <p>{roster.enrolled} people, {roster.coveredLives} lives covered. Company cost {roster.monthlyEmployerCost} {roster.currency} a month; employee contributions {roster.monthlyEmployeeContribution}.</p>
              <table className="crm-table"><thead><tr><th>No.</th><th>Employee</th><th>From</th><th>Dependants</th></tr></thead>
                <tbody>{roster.rows.map((r) => <tr key={r.employeeNumber}><td>{r.employeeNumber}</td><td>{r.employee}</td><td>{r.startDate}</td><td>{r.dependants.join("; ")}</td></tr>)}</tbody></table>
              <button className="btn" type="button" onClick={csv}>Download CSV</button>
            </section>
          )}
          <section aria-label="Claims queue" className="crm-panel">
            <h3>Claims from employees</h3>
            {all.length === 0 ? <p className="muted">None.</p> : (
              <table className="crm-table"><thead><tr><th>Employee</th><th>Plan</th><th>For</th><th>Amount</th><th>Status</th><th /></tr></thead>
                <tbody>{all.map((k) => <tr key={k.id}><td>{k.employee}</td><td>{k.plan}</td><td>{k.claimant}</td><td>{k.amount}</td><td>{k.status}</td>
                  <td>{CLAIM_NEXT[k.status].map((to) => <button key={to} className="btn" type="button" onClick={() => decide(k, to)}>{to.replaceAll("_", " ").toLowerCase()}</button>)}</td></tr>)}</tbody></table>
            )}
          </section>
        </>
      )}
    </div>
  );
}
