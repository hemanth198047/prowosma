import { useCallback, useEffect, useState } from "react";
import { addBenefitTaxRule, benefitChangeAction, endBenefitTaxRule, getBenefitChanges, getBenefitEnrolments, getBenefitPlans, getBenefitTaxRules, listEmployees, previewBenefitChange, requestBenefitChange } from "../../api/hr";

const say = (x, fallback) => x?.response?.data?.message || fallback;
const list = (r) => (Array.isArray(r) ? r : []);
const TYPES = ["HEALTH_INSURANCE", "LIFE_INSURANCE", "ACCIDENT_INSURANCE", "MEAL", "TRANSPORT", "WELLNESS", "OTHER"];
const blankReq = { kind: "ENROL", employeeId: "", planId: "", enrolmentId: "", date: "", reason: "" };
const blankRule = { benefitType: "HEALTH_INSURANCE", treatment: "TAXABLE", exemptMonthlyAmount: "", effectiveFrom: "", effectiveTo: "", sourceUrl: "", verifiedOn: "", signedOffBy: "", signedOffRole: "CHARTERED_ACCOUNTANT", note: "" };
const money = (v) => (Number(v) > 0 ? `+${v}` : `${v}`);

/**
 * Benefit changes that reach back into a month payroll has already approved. A second administrator approves them; the difference goes into the first open month as a visible
 * catch-up or refund line and approved months are never rewritten. Also the dated rules that say how the company's share of each benefit type is taxed.
 */
export default function BenefitChangesSection() {
  const [rows, setRows] = useState([]);
  const [rules, setRules] = useState([]);
  const [plans, setPlans] = useState([]);
  const [enrolments, setEnrolments] = useState([]);
  const [people, setPeople] = useState([]);
  const [find, setFind] = useState("");
  const [r, setR] = useState(blankReq);
  const [preview, setPreview] = useState(null);
  const [rule, setRule] = useState(blankRule);
  const [error, setError] = useState("");
  const [ok, setOk] = useState("");

  const load = useCallback(async () => {
    try { setRows(list(await getBenefitChanges())); } catch { setRows([]); }
    try { setRules(list(await getBenefitTaxRules())); } catch { setRules([]); }
    try { setPlans(list(await getBenefitPlans())); } catch { setPlans([]); }
    try { setEnrolments(list(await getBenefitEnrolments("all"))); } catch { setEnrolments([]); }
  }, []);
  useEffect(() => { load(); }, [load]);
  useEffect(() => {
    (async () => { try { const e = await listEmployees({ size: 100, q: find || undefined }); setPeople(list(e?.items || e)); } catch { setPeople([]); } })();
  }, [find]);

  async function run(fn, done) {
    setError(""); setOk("");
    try { await fn(); setOk(done); await load(); return true; } catch (x) { setError(say(x, "That didn't work.")); return false; }
  }
  const body = () => ({ kind: r.kind, date: r.date, reason: r.reason, ...(r.kind === "ENROL" ? { employeeId: r.employeeId, planId: r.planId } : { enrolmentId: r.enrolmentId }) });
  async function check() {
    setError(""); setOk(""); setPreview(null);
    try { setPreview(await previewBenefitChange(body())); } catch (x) { setError(say(x, "That didn't work.")); }
  }
  async function send(e) {
    e.preventDefault();
    if (await run(() => requestBenefitChange(body()), "Sent to a second administrator.")) { setR(blankReq); setPreview(null); }
  }
  async function addRule(e) {
    e.preventDefault();
    const b = {}; Object.entries(rule).forEach(([k, v]) => { if (v !== "") b[k] = v; });
    if (await run(() => addBenefitTaxRule(b), "Rule added.")) setRule(blankRule);
  }
  const active = enrolments.filter((x) => x.status === "ACTIVE");

  return (
    <div>
      {error && <p role="alert" className="error">{error}</p>}
      {ok && <p role="status">{ok}</p>}
      <section aria-label="Back-dated benefit changes" className="crm-panel">
        <h3>Back-dated benefit changes</h3>
        <p className="muted">Cover that starts or ends in a month payroll has already approved. A second administrator approves it. Closed months are not changed: the difference is added to the first open month as a catch-up or refund line. Charging is by days covered, unless the plan has an explained exception.</p>
        <form className="acc-form-grid" aria-label="Back-dated change" onSubmit={send}>
          <label>What<select aria-label="Change kind" value={r.kind} onChange={(e) => setR({ ...r, kind: e.target.value })}><option value="ENROL">Start cover from an earlier date</option><option value="END">End cover on an earlier date</option><option value="CANCEL">Cancel cover that started by mistake</option></select></label>
          {r.kind === "ENROL" ? (
            <>
              <label>Find a person <input aria-label="Find a person" value={find} onChange={(e) => setFind(e.target.value)} /></label>
              <label>Person<select aria-label="Person" required value={r.employeeId} onChange={(e) => setR({ ...r, employeeId: e.target.value })}><option value="">Choose</option>{people.map((p) => <option key={p.id} value={p.id}>{`${p.firstName} ${p.lastName}`.trim()}</option>)}</select></label>
              <label>Plan<select aria-label="Plan" required value={r.planId} onChange={(e) => setR({ ...r, planId: e.target.value })}><option value="">Choose</option>{plans.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</select></label>
            </>
          ) : (
            <label>{r.kind === "CANCEL" ? "Cover to cancel" : "Cover to end"}<select aria-label="Cover to end" required value={r.enrolmentId} onChange={(e) => setR({ ...r, enrolmentId: e.target.value })}><option value="">Choose</option>{active.map((x) => <option key={x.id} value={x.id}>{`${x.employee || x.employeeName || ""} - ${x.plan}, from ${x.startDate}`}</option>)}</select></label>
          )}
          {r.kind !== "CANCEL" && <label>{r.kind === "ENROL" ? "Cover starts" : "Cover ends"}<input aria-label="Change date" type="date" required value={r.date} onChange={(e) => setR({ ...r, date: e.target.value })} /></label>}
          <label>Why<input aria-label="Why" required minLength={3} maxLength={500} value={r.reason} onChange={(e) => setR({ ...r, reason: e.target.value })} /></label>
          <button className="btn" type="button" onClick={check}>Check</button>
          <button className="btn" type="submit">Send for approval</button>
        </form>
        {preview && (
          <div aria-label="What it would change">
            <p>{preview.catchUp?.length ? "These approved months would be corrected:" : "No approved month is affected."}</p>
            <ul>{list(preview.catchUp).map((c) => <li key={c.month}>{c.basis} (employee {money(c.employeeDelta)}, company {money(c.employerDelta)})</li>)}</ul>
          </div>
        )}
        <table className="crm-table"><thead><tr><th>Person</th><th>Plan</th><th>Change</th><th>Status</th><th>Catch-up</th><th /></tr></thead>
          <tbody>{rows.map((c) => (
            <tr key={c.id}>
              <td>{c.employeeName}</td><td>{c.planName}</td><td>{c.kind === "ENROL" ? "Starts" : c.kind === "CANCEL" ? "Cancelled (started" : "Ends"} {c.date}{c.kind === "CANCEL" ? ")" : ""}</td>
              <td>{c.status}{c.applyError ? <span role="alert"> ({c.applyError})</span> : null}</td>
              <td>{list(c.catchUp).map((x) => <div key={x.month}>{x.month}: employee {money(x.employeeDelta)}, company {money(x.employerDelta)}{x.payoutMonth ? `, in ${x.payoutMonth}` : ""}</div>)}</td>
              <td>
                {c.status === "PENDING_APPROVAL" && <button className="btn" type="button" onClick={() => run(() => benefitChangeAction(c.id, "cancel"), "Cancelled.")}>Cancel</button>}
                {c.status === "APPLYING" && <button className="btn" type="button" onClick={() => run(() => benefitChangeAction(c.id, "retry"), "Tried again.")}>Retry</button>}
              </td>
            </tr>))}</tbody></table>
        {rows.length === 0 && <p className="muted">None.</p>}
      </section>

      <section aria-label="Benefit tax rules" className="crm-panel">
        <h3>Benefit tax rules</h3>
        <p className="muted">How the company's share of a benefit counts as income. Nothing is assumed: with income tax on and no checked rule for a benefit type, payroll will not calculate. Enter the official source, the date you checked it and who signed it off. Rules are added and ended, never edited.</p>
        <table className="crm-table"><thead><tr><th>Benefit</th><th>Treatment</th><th>From</th><th>To</th><th>Source</th><th>Signed off</th><th /></tr></thead>
          <tbody>{rules.map((x) => (
            <tr key={x.id}><td>{x.benefitType}</td><td>{x.treatment}{x.exemptMonthlyAmount ? ` (exempt ${x.exemptMonthlyAmount} a month)` : ""}</td><td>{x.effectiveFrom}</td><td>{x.effectiveTo || "open"}</td>
              <td><a href={x.sourceUrl} target="_blank" rel="noreferrer">checked {x.verifiedOn}</a></td><td>{x.signedOffBy} ({String(x.signedOffRole).replaceAll("_", " ").toLowerCase()})</td>
              <td>{!x.effectiveTo && <button className="btn" type="button" onClick={() => { const d = window.prompt("Last day this rule applies (yyyy-mm-dd)"); if (d) run(() => endBenefitTaxRule(x.id, { effectiveTo: d }), "Rule ended."); }}>End</button>}</td></tr>))}</tbody></table>
        {rules.length === 0 && <p className="muted">No rules yet.</p>}
        <form className="acc-form-grid" aria-label="Tax rule" onSubmit={addRule}>
          <label>Benefit type<select aria-label="Rule benefit type" value={rule.benefitType} onChange={(e) => setRule({ ...rule, benefitType: e.target.value })}>{TYPES.map((t) => <option key={t} value={t}>{t}</option>)}</select></label>
          <label>Treatment<select aria-label="Treatment" value={rule.treatment} onChange={(e) => setRule({ ...rule, treatment: e.target.value })}><option value="TAXABLE">Taxable</option><option value="NON_TAXABLE">Not taxable</option><option value="PARTLY_EXEMPT">Partly exempt</option></select></label>
          {rule.treatment === "PARTLY_EXEMPT" && <label>Exempt each month<input aria-label="Exempt each month" inputMode="decimal" value={rule.exemptMonthlyAmount} onChange={(e) => setRule({ ...rule, exemptMonthlyAmount: e.target.value })} /></label>}
          <label>First day<input aria-label="Rule first day" type="date" required value={rule.effectiveFrom} onChange={(e) => setRule({ ...rule, effectiveFrom: e.target.value })} /></label>
          <label>Last day (optional)<input aria-label="Rule last day" type="date" value={rule.effectiveTo} onChange={(e) => setRule({ ...rule, effectiveTo: e.target.value })} /></label>
          <label>Official source (https)<input aria-label="Official source" required value={rule.sourceUrl} onChange={(e) => setRule({ ...rule, sourceUrl: e.target.value })} /></label>
          <label>Date checked<input aria-label="Date checked" type="date" required value={rule.verifiedOn} onChange={(e) => setRule({ ...rule, verifiedOn: e.target.value })} /></label>
          <label>Signed off by<input aria-label="Signed off by" required value={rule.signedOffBy} onChange={(e) => setRule({ ...rule, signedOffBy: e.target.value })} /></label>
          <label>Role<select aria-label="Sign-off role" value={rule.signedOffRole} onChange={(e) => setRule({ ...rule, signedOffRole: e.target.value })}><option value="CHARTERED_ACCOUNTANT">Chartered accountant</option><option value="PAYROLL">Payroll</option></select></label>
          <button className="btn" type="submit">Add rule</button>
        </form>
      </section>
    </div>
  );
}
