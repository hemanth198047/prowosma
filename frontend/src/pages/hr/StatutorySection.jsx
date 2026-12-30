import React from "react";
import { useCallback, useEffect, useState } from "react";
import { adoptStatCatalogue, getAnnualStatement, getPayComponents, getPaySettings, getStatCatalogue, getStatKinds, getStatProfiles, listEmployees, getStatReport, previewBonus, previewGratuity, previewBonusRun, applyBonusRun, getBonusRuns, voidBonusRun, savePayComponent, savePaySettings, saveStatProfile } from "../../api/hr";
import { getAccounts } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";
import FilingRegister from "./FilingRegister";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const monthNow = () => new Date().toISOString().slice(0, 7);
const SWITCHES = [["epfOn", "Provident fund (EPF)"], ["esiOn", "ESI"], ["ptOn", "Professional tax"], ["tdsOn", "Income tax (TDS, new regime only)"]];

/** Statutory payroll: switches, sourced catalogue, wage classes, employee profiles, previews and the monthly working paper. Nothing here files or pays anything. */
export default function StatutorySection() {
  const { show } = useToast();
  const [settings, setSettings] = useState(null);
  const [cat, setCat] = useState([]);
  const [comps, setComps] = useState([]);
  const [profiles, setProfiles] = useState({});
  const [accts, setAccts] = useState([]);
  const [report, setReport] = useState(null);
  const [month, setMonth] = useState(monthNow());
  const [bonus, setBonus] = useState({ month: monthNow(), monthlyWage: "", wageEarned: "", daysWorked: "", workingDays: "", percent: "8.333333333" });
  const [grat, setGrat] = useState({ month: monthNow(), lastMonthlyWage: "", completedYears: "", extraMonths: "0", reason: "RESIGNATION" });
  const [out, setOut] = useState(null);
  const [run, setRun] = useState({ fromMonth: "", toMonth: "", targetMonth: monthNow(), percent: "8.333333333", allocableSurplus: "", aboveCeiling: "EXCLUDE" });
  const [runPrev, setRunPrev] = useState(null);
  const [runs, setRuns] = useState([]);
  const runBody = () => ({ fromMonth: run.fromMonth, toMonth: run.toMonth, targetMonth: run.targetMonth, percent: run.percent, aboveCeiling: run.aboveCeiling, ...(run.allocableSurplus ? { allocableSurplus: run.allocableSurplus } : {}) });
  const loadRuns = useCallback(async () => { try { setRuns(await getBonusRuns()); } catch { setRuns([]); } }, []);
  useEffect(() => { loadRuns(); }, [loadRuns]);
  const [stmt, setStmt] = useState({ employeeId: "", year: String(new Date().getFullYear()) });
  const [statement, setStatement] = useState(null);
  const [people, setPeople] = useState([]);
  const [kinds, setKinds] = useState([]);
  const [drafts, setDrafts] = useState({});

  const load = useCallback(async () => {
    try { setSettings(await getPaySettings()); } catch { setSettings(null); }
    try { setKinds(await getStatKinds()); } catch { setKinds([]); }
    try { const all = []; for (let page = 0; page < 200; page++) { const r = await listEmployees({ size: 100, page }); const items = r.items || []; all.push(...items); if (items.length < 100) break; } setPeople(all); } catch { setPeople([]); }
    try { setCat(await getStatCatalogue()); } catch { setCat([]); }
    try { setComps((await getPayComponents()).filter((c) => c.kind === "EARNING")); } catch { setComps([]); }
    try { const m = {}; for (const p of await getStatProfiles()) m[p.employeeId] = p; setProfiles(m); } catch { setProfiles({}); }
    try { setAccts(await getAccounts()); } catch { setAccts([]); }
  }, []);
  useEffect(() => { load(); }, [load]);
  const act = async (fn, ok) => { try { await fn(); if (ok) show(ok, "success"); await load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } };
  const preview = async (fn, body) => { try { setOut(await fn(body)); } catch (x) { setOut(null); show(errText(x, "Couldn't work that out."), "error"); } };

  return (
    <section aria-label="Statutory payroll">
      <h3>Statutory payroll</h3>
      <p className="muted">Everything is off until you switch it on. When on, a payroll run refuses (it does not guess) if a rule, a wage class or an employee's statutory profile is missing. Nothing here files a return, pays a challan or sends anything to an authority or bank. The catalogue lists only figures read from an official page, and each still has to be checked and adopted by a payroll administrator.</p>
      {settings && <div className="crm-panel">
        <h4>Switches</h4>
        {SWITCHES.map(([k, label]) => <label key={k} style={{ display: "block" }}><input type="checkbox" checked={!!settings[k]} onChange={(e) => act(() => savePaySettings({ [k]: e.target.checked }), "Saved.")} /> {label}</label>)}
        <label>Employer contributions expensed to<select aria-label="Employer contribution expense account" value={settings.employerContribExpenseAccountId || ""} onChange={(e) => act(() => savePaySettings({ employerContribExpenseAccountId: e.target.value }), "Saved.")}>
          <option value="">Same as salary expense</option>{accts.filter((a) => a.rootType === "EXPENSE" && !a.group && a.active !== false).map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}</select></label>
        <p className="muted">Employer contributions are credited to the deductions payable account when payroll is posted.</p>
      </div>}
      <h4>Catalogue of sourced figures</h4>
      <table className="crm-table"><thead><tr><th>Rule</th><th>From</th><th>To</th><th>Figures</th><th>Source (read {cat[0]?.readOn})</th><th></th></tr></thead>
        <tbody>{cat.map((e) => <tr key={e.key}><td>{e.kind}<div className="muted">{e.note}</div></td><td>{e.effectiveFrom?.slice(0, 7)}</td><td>{e.effectiveTo?.slice(0, 7) || "open"}</td><td>{Object.entries(e.parameters).map(([k, v]) => `${k}=${v}`).join(", ")}</td>
          <td><a href={e.sourceUrl} target="_blank" rel="noreferrer">{e.sourceTitle}</a></td>
          <td>{e.adopted ? "Adopted" : <button className="btn" type="button" onClick={() => { if (window.confirm("Have you opened the source and checked these figures against it? Adopting records you as the person who verified the rule.")) act(() => adoptStatCatalogue(e.key, { confirmChecked: true }), "Rule adopted."); }}>Check and adopt</button>}</td></tr>)}</tbody></table>
      <p className="muted">Not in the catalogue because no official page was read: professional-tax slabs for any state, income-tax slabs, rebate and standard deduction for the current tax year, and the pension/insurance split of the employer provident fund share. Professional tax and income tax are therefore not usable until you add checked rules. Add those as rules above once you have checked them; until then the matching calculation refuses.</p>
      <h4>Wage class of each earning</h4>
      <p className="muted">Basic itself is always basic and dearness allowance. Classify every other earning: BASIC_DA, EXCLUDED (allowances and other excluded payments, which are added back to wages if they exceed half of total pay) or NOT_PART. One-off earnings count as EXCLUDED and reimbursements are ignored.</p>
      {comps.length === 0 ? <p className="muted">No earning components.</p> : <table className="crm-table"><thead><tr><th>Component</th><th>Wage class</th></tr></thead>
        <tbody>{comps.map((c) => <tr key={c.id}><td>{c.name}</td><td><select aria-label={`Wage class for ${c.name}`} value={c.wageClass || ""} onChange={(e) => act(() => savePayComponent(c.id, { wageClass: e.target.value }), "Saved.")}><option value="">Not classified</option><option value="BASIC_DA">BASIC_DA</option><option value="EXCLUDED">EXCLUDED</option><option value="NOT_PART">NOT_PART</option></select></td></tr>)}</tbody></table>}
      <h4>Employee statutory profiles</h4>
      <p className="muted">Every employee needs a profile once any statutory scheme is on, even if none apply: choose, then Save. Until then, a payroll run refuses.</p>
      <table className="crm-table"><thead><tr><th>Employee</th><th>EPF</th><th>ESI</th><th>Professional tax state</th><th>Tax regime</th><th></th></tr></thead>
        <tbody>{people.map((p) => { const pr = profiles[p.id]; const d = drafts[p.id] || { epfMember: !!pr?.epfMember, esiMember: !!pr?.esiMember, ptJurisdiction: pr?.ptJurisdiction || "", taxRegime: pr?.taxRegime || "NONE", esiDisability: !!pr?.esiDisability, esiExemptFrom: pr?.esiExemptFrom?.slice(0, 7) || "", esiExemptTo: pr?.esiExemptTo?.slice(0, 7) || "", esiExemptScope: pr?.esiExemptScope || "", esiExemptReason: pr?.esiExemptReason || "", esiExemptRef: pr?.esiExemptRef || "" }; const set = (patch) => setDrafts({ ...drafts, [p.id]: { ...d, ...patch } });
          return <React.Fragment key={p.id}><tr><td>{p.firstName} {p.lastName}{pr ? "" : " (no profile)"}</td>
          <td><input type="checkbox" aria-label={`EPF member ${p.firstName}`} checked={d.epfMember} onChange={(e) => set({ epfMember: e.target.checked })} /></td>
          <td><input type="checkbox" aria-label={`ESI member ${p.firstName}`} checked={d.esiMember} onChange={(e) => set({ esiMember: e.target.checked })} /></td>
          <td><input aria-label={`PT state ${p.firstName}`} placeholder="IN-MH, or empty for none" value={d.ptJurisdiction} onChange={(e) => set({ ptJurisdiction: e.target.value })} /></td>
          <td><select aria-label={`Tax regime ${p.firstName}`} value={d.taxRegime} onChange={(e) => set({ taxRegime: e.target.value })}><option value="NONE">None</option><option value="NEW">New regime</option><option value="OLD">Old regime (needs date of birth and age-band slab rules)</option></select></td>
          <td><button className="btn" type="button" aria-label={`Save profile ${p.firstName}`} onClick={async () => { if (await act(() => saveStatProfile(p.id, d), "Profile saved.")) setDrafts((x) => { const n = { ...x }; delete n[p.id]; return n; }); }}>Save</button></td></tr>
          {d.esiMember && <tr><td colSpan={6}><div className="acc-form-grid" aria-label={`ESI details ${p.firstName}`}>
            <label><input type="checkbox" aria-label={`ESI disability ${p.firstName}`} checked={d.esiDisability} onChange={(e) => set({ esiDisability: e.target.checked })} /> Person with disability (uses the disability ceiling rule)</label>
            <label>Exempt from<input type="month" aria-label={`ESI exempt from ${p.firstName}`} value={d.esiExemptFrom} onChange={(e) => set({ esiExemptFrom: e.target.value })} /></label>
            <label>Exempt to<input type="month" aria-label={`ESI exempt to ${p.firstName}`} value={d.esiExemptTo} onChange={(e) => set({ esiExemptTo: e.target.value })} /></label>
            <label>Exempt share<select aria-label={`ESI exempt scope ${p.firstName}`} value={d.esiExemptScope} onChange={(e) => set({ esiExemptScope: e.target.value })}><option value="">Choose (only if exempt)</option><option value="EMPLOYEE_ONLY">Employee share only</option><option value="BOTH">Employee and employer share</option></select></label>
            <label>Reason<input aria-label={`ESI exempt reason ${p.firstName}`} value={d.esiExemptReason} onChange={(e) => set({ esiExemptReason: e.target.value })} /></label>
            <label>Document reference<input aria-label={`ESI exempt ref ${p.firstName}`} value={d.esiExemptRef} onChange={(e) => set({ esiExemptRef: e.target.value })} /></label>
          </div><p className="muted">An exemption needs its reason and document reference; the calculation refuses without them.</p></td></tr>}
          </React.Fragment>; })}</tbody></table>
      <h4>Rule kinds the calculations look up</h4>
      <p className="muted">A rule saved under any other kind is never used. Add them in the rules section above (give a last month when a newer rule replaces an older one).</p>
      <ul>{kinds.map((k) => <li key={k.kind}><strong>{k.kind}</strong>: {k.required.join(", ")}{k.note ? `. ${k.note}` : ""}</li>)}</ul>
      <h4>Estimates (nothing is paid or posted)</h4>
      <form className="crm-panel acc-form-grid" aria-label="Bonus estimate" onSubmit={(e) => { e.preventDefault(); preview(previewBonus, bonus); }}>
        <strong>Bonus</strong>
        {[["month", "Month", "month"], ["monthlyWage", "Monthly wage", "number"], ["wageEarned", "Wages earned in the year", "number"], ["daysWorked", "Days worked", "number"], ["workingDays", "Working days in the year", "number"], ["percent", "Percent", "number"]].map(([k, l, t]) => <label key={k}>{l}<input type={t} step="any" required value={bonus[k]} onChange={(e) => setBonus({ ...bonus, [k]: e.target.value })} /></label>)}
        <button className="btn" type="submit">Estimate bonus</button>
      </form>
      <form className="crm-panel acc-form-grid" aria-label="Gratuity estimate" onSubmit={(e) => { e.preventDefault(); preview(previewGratuity, grat); }}>
        <strong>Gratuity</strong>
        {[["month", "Month", "month"], ["lastMonthlyWage", "Last monthly wage", "number"], ["completedYears", "Completed years", "number"], ["extraMonths", "Months beyond", "number"]].map(([k, l, t]) => <label key={k}>{l}<input type={t} step="any" required value={grat[k]} onChange={(e) => setGrat({ ...grat, [k]: e.target.value })} /></label>)}
        <label>Reason<select value={grat.reason} onChange={(e) => setGrat({ ...grat, reason: e.target.value })}>{["RESIGNATION", "RETIREMENT", "SUPERANNUATION", "FIXED_TERM", "DEATH", "DISABLEMENT"].map((r) => <option key={r}>{r}</option>)}</select></label>
        <button className="btn" type="submit">Estimate gratuity</button>
      </form>
      {out && <div className="crm-panel" role="status"><p><strong>{out.eligible ? `${out.amount} ${out.currency}` : "Not eligible"}</strong> — {out.reason}</p><p className="muted">{out.limits}</p><p className="muted">Rules used: {out.rules.map((r) => `${r.kind} from ${r.effectiveFrom}`).join("; ")}</p></div>}
      <h4>Bonus run (a whole year, everybody at once)</h4>
      <p className="muted">Works each person's bonus from their approved payslips and the bonus rules on file, then adds one bonus earning per person to the month you choose. Nothing is paid until that month's payroll is approved. A run can be voided as a whole while that month is open.</p>
      <form className="crm-panel acc-form-grid" aria-label="Bonus run" onSubmit={async (e) => { e.preventDefault(); try { setRunPrev(await previewBonusRun(runBody())); } catch (x) { setRunPrev(null); show(errText(x, "Couldn't work out the bonus run."), "error"); } }}>
        {[["fromMonth", "Period from", "month"], ["toMonth", "Period to", "month"], ["targetMonth", "Pay it in", "month"], ["percent", "Bonus percent", "number"], ["allocableSurplus", "Allocable surplus (optional)", "number"]].map(([k, l, t]) => <label key={k}>{l}<input type={t} step="any" required={k !== "allocableSurplus"} aria-label={l} value={run[k]} onChange={(e) => setRun({ ...run, [k]: e.target.value })} /></label>)}
        <label>Above the wage ceiling<select aria-label="Above the wage ceiling" value={run.aboveCeiling} onChange={(e) => setRun({ ...run, aboveCeiling: e.target.value })}><option value="EXCLUDE">No bonus</option><option value="CAP">Counted as if the wage were the ceiling</option></select></label>
        <button className="btn" type="submit">Work out the run</button>
      </form>
      {runPrev && <div className="crm-panel" aria-label="Bonus run result">
        <p><strong>Total {runPrev.total} {runPrev.currency}</strong> for {runPrev.lines.filter((l) => l.eligible).length} of {runPrev.lines.length} people.</p>
        <p className="muted">{runPrev.limits}</p>
        <table className="crm-table"><thead><tr><th>Employee</th><th>Wages earned</th><th>Days</th><th>Bonus</th><th>Why</th></tr></thead><tbody>{runPrev.lines.map((l) => <tr key={l.employeeId}><td>{l.employeeNumber} {l.employeeName}</td><td>{l.wageEarned}</td><td>{l.daysWorked}/{l.workingDays}</td><td>{l.eligible ? l.amount : "Not eligible"}</td><td>{l.reason}</td></tr>)}</tbody></table>
        <button className="btn" type="button" onClick={async () => { if (!window.confirm(`Add ${runPrev.total} of bonus to ${runPrev.targetMonth}?`)) return; try { await applyBonusRun(runBody()); show("Bonus run applied. Recalculate that month to include it.", "success"); setRunPrev(null); loadRuns(); } catch (x) { show(errText(x, "Couldn't apply the bonus run."), "error"); } }}>Apply to {runPrev.targetMonth}</button>
      </div>}
      {runs.length > 0 && <table className="crm-table" aria-label="Bonus runs"><thead><tr><th>Period</th><th>Paid in</th><th>Percent</th><th>Total</th><th>Status</th><th /></tr></thead><tbody>{runs.map((r) => <tr key={r.id}><td>{r.fromMonth} to {r.toMonth}</td><td>{r.targetMonth}</td><td>{r.percent}</td><td>{r.total}</td><td>{r.status}</td><td>{r.status === "APPLIED" && <button className="btn" type="button" onClick={async () => { if (!window.confirm("Void this bonus run? Every bonus line it made is voided.")) return; try { await voidBonusRun(r.id); show("Bonus run voided.", "success"); loadRuns(); } catch (x) { show(errText(x, "Couldn't void it."), "error"); } }}>Void</button>}</td></tr>)}</tbody></table>}
      <h4>Monthly statutory working paper</h4>
      <div className="crm-panel"><label>Month<input type="month" value={month} onChange={(e) => setMonth(e.target.value)} /></label> <button className="btn" type="button" onClick={async () => { try { setReport(await getStatReport(month)); } catch (x) { setReport(null); show(errText(x, "Couldn't load the report."), "error"); } }}>Show</button>
        {report && <div><p className="muted">{report.limits}</p><p>Employee totals: {Object.entries(report.employeeTotals).map(([k, v]) => `${k} ${v}`).join(", ") || "none"}. Employer totals: {Object.entries(report.employerTotals).map(([k, v]) => `${k} ${v}`).join(", ") || "none"}.</p>
          <table className="crm-table"><thead><tr><th>Employee</th><th>Statutory wage</th><th>Rules used</th></tr></thead><tbody>{report.rows.map((r) => <tr key={r.employeeNumber}><td>{r.employeeNumber} {r.employee}</td><td>{r.statutoryWage ?? "n/a"}</td><td className="muted">{(r.rulesUsed || []).map((u) => `${u.kind} from ${u.effectiveFrom?.slice(0, 7)}`).join("; ")}</td></tr>)}</tbody></table></div>}
      </div>
      <h4>Annual salary and deduction statement</h4>
      <p className="muted">This is not Form 16 or any statutory certificate. Use the Income Tax Department's own forms for filing.</p>
      <div className="crm-panel"><label>Employee<select value={stmt.employeeId} onChange={(e) => setStmt({ ...stmt, employeeId: e.target.value })}><option value="">Choose</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select></label>
        <label>Tax year starting in<input type="number" value={stmt.year} onChange={(e) => setStmt({ ...stmt, year: e.target.value })} /></label>
        <button className="btn" type="button" disabled={!stmt.employeeId} onClick={async () => { try { setStatement(await getAnnualStatement(stmt.employeeId, stmt.year)); } catch (x) { setStatement(null); show(errText(x, "Couldn't build the statement."), "error"); } }}>Build</button>
        {statement && <div><h5>{statement.title}</h5><p>{statement.employee} · {statement.from} to {statement.to}: gross {statement.gross}, taxable gross {statement.taxableGross}, net {statement.net}. Statutory deductions: {Object.entries(statement.statutoryDeductions).map(([k, v]) => `${k} ${v}`).join(", ") || "none"}.</p><p className="muted">{statement.limits}</p></div>}
      </div>
      <FilingRegister />
    </section>
  );
}
