import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { addPayAssignment, approvePayRun, calculatePayRun, getMyPayslips, getPayAdmins, getPayAssignments, getPayComponents, getPayRuns, getPaySettings, getRunPayslips, listEmployees, savePayComponent, savePaySettings, setPayAdmin } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const monthNow = () => new Date().toISOString().slice(0, 7);

function Payslip({ slip }) {
  return (
    <div className="crm-panel" aria-label={`Payslip ${slip.month}`}>
      <h4>{slip.employee ? `${slip.employee} · ` : ""}{slip.month}</h4>
      <p className="muted">Payable {slip.payableDays} of {slip.daysInMonth} days{Number(slip.lopDays) > 0 ? `, ${slip.lopDays} unpaid leave` : ""}</p>
      <table className="crm-table"><thead><tr><th>Item</th><th>How it was worked out</th><th className="acc-num">Amount ({slip.currency})</th></tr></thead>
        <tbody>{slip.lines.map((l, i) => <tr key={i}><td>{l.name}{l.kind === "DEDUCTION" ? " (deduction)" : ""}</td><td className="muted">{l.basis}</td><td className="acc-num">{l.amount}</td></tr>)}</tbody>
        <tfoot><tr><th colSpan="2">Gross</th><td className="acc-num">{slip.gross}</td></tr><tr><th colSpan="2">Deductions</th><td className="acc-num">{slip.totalDeductions}</td></tr><tr><th colSpan="2">Net pay</th><td className="acc-num">{slip.net}</td></tr></tfoot></table>
    </div>
  );
}

/** What an employee sees: their own payslips from approved runs, nothing else. */
export function MyPayslipsView() {
  const [slips, setSlips] = useState(null);
  const [error, setError] = useState(false);
  const load = useCallback(async () => { try { setError(false); setSlips(await getMyPayslips()); } catch { setError(true); } }, []);
  useEffect(() => { load(); }, [load]);
  if (error) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load your payslips.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!slips) return <div className="crm-page" role="status">Loading…</div>;
  return (
    <div className="crm-page">
      {slips.length === 0 ? <div className="empty-state"><p>No payslips yet. A payslip appears here once payroll for its month has been approved.</p></div> : slips.map((s) => <Payslip key={s.id} slip={s} />)}
    </div>
  );
}

/** Payroll administration: runs, pay components, pay setup per person, settings and who has access. */
export default function PayrollView() {
  const { payroll } = useOutletContext();
  const { show } = useToast();
  const [runs, setRuns] = useState([]);
  const [month, setMonth] = useState(monthNow());
  const [slips, setSlips] = useState(null);
  const [comps, setComps] = useState([]);
  const [settings, setSettings] = useState(null);
  const [admins, setAdmins] = useState([]);
  const [people, setPeople] = useState([]);
  const [emp, setEmp] = useState("");
  const [history, setHistory] = useState([]);
  const [error, setError] = useState(false);
  const [cf, setCf] = useState({ name: "", kind: "EARNING", calc: "FIXED", percent: "" });
  const [pa, setPa] = useState({ effectiveMonth: monthNow(), monthlyBasic: "", amounts: {} });
  const [newAdmin, setNewAdmin] = useState("");
  const [currency, setCurrency] = useState("");

  const load = useCallback(async () => {
    try {
      setError(false);
      const [r, c, s] = await Promise.all([getPayRuns(), getPayComponents(), getPaySettings()]);
      setRuns(r); setComps(c); setSettings(s); setCurrency(s.currency);
      try { setAdmins(await getPayAdmins()); } catch { setAdmins([]); }
      const p = await listEmployees({ size: 100 }); setPeople(p.items || []);
    } catch { setError(true); }
  }, []);
  useEffect(() => { if (payroll?.admin) load(); }, [payroll, load]);
  useEffect(() => { if (emp) getPayAssignments(emp).then(setHistory).catch(() => setHistory([])); else setHistory([]); }, [emp]);

  if (!payroll?.admin) return <div className="crm-page"><div className="empty-state"><h2>No payroll access</h2><p>Only payroll administrators can use this. HR administrators don't automatically have it.</p></div></div>;
  const act = async (fn, ok) => { try { const r = await fn(); show(ok, "success"); load(); return r; } catch (e) { show(errText(e, "That didn't work."), "error"); return null; } };
  const run = runs.find((r) => r.month === month);
  const fixed = comps.filter((c) => c.active);
  const showSlips = async () => { try { setSlips(await getRunPayslips(month)); } catch (e) { show(errText(e, "Couldn't load payslips."), "error"); } };

  return (
    <div className="crm-page">
      {error && <div role="alert" className="empty-state"><p>Couldn't load payroll.</p><button className="btn" type="button" onClick={load}>Retry</button></div>}
      {settings && !settings.currency && <div role="alert" className="empty-state"><p>Set the payroll currency below before anything else. It can't be changed once pay is set up.</p></div>}
      <section>
        <h3>Payroll run</h3>
        <p className="muted">Calculating works out pay from the pay setup and approved unpaid leave. It doesn't pay anyone. No tax, provident fund or other statutory deduction is calculated for you: add the ones you need as deduction components.</p>
        <div className="acc-form-grid">
          <label>Month<input aria-label="Month" type="month" value={month} onChange={(e) => { setMonth(e.target.value); setSlips(null); }} /></label>
          <button className="btn" type="button" disabled={!!run && run.status === "APPROVED"} onClick={() => act(() => calculatePayRun(month), "Payroll calculated.")}>{run ? "Recalculate" : "Calculate"}</button>
          <button className="btn" type="button" disabled={!run || run.status !== "CALCULATED"} onClick={() => act(() => approvePayRun(month), "Payroll approved.")}>Approve</button>
          <button className="btn" type="button" disabled={!run} onClick={showSlips}>View payslips</button>
        </div>
        {run && <div className="crm-panel" aria-label="Run summary">
          <p><strong>{run.status}</strong> · {run.employeeCount} people · gross {run.totalGross} · deductions {run.totalDeductions} · net {run.totalNet} {run.currency}</p>
          {run.calculatedBy && <p className="muted">Calculated by {run.calculatedBy}{run.approvedBy ? `, approved by ${run.approvedBy}` : ""}</p>}
          {run.skipped.length > 0 && <p role="alert">Not included, no pay set up: {run.skipped.map((s) => s.name).join(", ")}</p>}
        </div>}
        {slips && (slips.length === 0 ? <p className="muted">No payslips.</p> : slips.map((s) => <Payslip key={s.id} slip={s} />))}
      </section>
      <section>
        <h3>Pay components</h3>
        <form className="crm-panel acc-form-grid" aria-label="New component" onSubmit={async (e) => { e.preventDefault(); if (await act(() => savePayComponent(null, { ...cf, percent: cf.calc === "FIXED" ? null : cf.percent }), "Component added.")) setCf({ name: "", kind: "EARNING", calc: "FIXED", percent: "" }); }}>
          <label>Name<input required value={cf.name} onChange={(e) => setCf({ ...cf, name: e.target.value })} /></label>
          <label>Kind<select value={cf.kind} onChange={(e) => setCf({ ...cf, kind: e.target.value, calc: "FIXED" })}><option value="EARNING">Earning</option><option value="DEDUCTION">Deduction</option></select></label>
          <label>Worked out as<select value={cf.calc} onChange={(e) => setCf({ ...cf, calc: e.target.value })}><option value="FIXED">Fixed amount per person</option><option value="PERCENT_OF_BASIC">Percentage of basic</option>{cf.kind === "DEDUCTION" && <option value="PERCENT_OF_GROSS">Percentage of gross</option>}</select></label>
          {cf.calc !== "FIXED" && <label>Percent<input required inputMode="decimal" value={cf.percent} onChange={(e) => setCf({ ...cf, percent: e.target.value })} /></label>}
          <button className="btn" type="submit">Add component</button>
        </form>
        <table className="crm-table"><thead><tr><th>Name</th><th>Kind</th><th>Worked out as</th><th /></tr></thead>
          <tbody>{comps.map((c) => <tr key={c.id}><td>{c.name}{!c.active && <span className="muted"> (off)</span>}</td><td>{c.kind === "EARNING" ? "Earning" : "Deduction"}</td><td>{c.calc === "FIXED" ? "Fixed" : `${c.percent}% of ${c.calc === "PERCENT_OF_BASIC" ? "basic" : "gross"}`}</td>
            <td><button className="btn" type="button" onClick={() => act(() => savePayComponent(c.id, { active: !c.active }), c.active ? "Switched off." : "Switched on.")}>{c.active ? "Switch off" : "Switch on"}</button></td></tr>)}</tbody></table>
      </section>
      <section>
        <h3>Pay setup</h3>
        <p className="muted">Pay is never edited. To change someone's pay, add a new version effective from a later month. It can't take effect in a month whose payroll is approved.</p>
        <label>Person<select aria-label="Person" value={emp} onChange={(e) => setEmp(e.target.value)}><option value="">Choose…</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select></label>
        {emp && <>
          <form className="crm-panel acc-form-grid" aria-label="New pay version" onSubmit={async (e) => { e.preventDefault(); const items = fixed.filter((c) => c.calc !== "FIXED" ? pa.amounts[c.id] === "on" : pa.amounts[c.id] !== undefined && pa.amounts[c.id] !== "").map((c) => c.calc === "FIXED" ? { componentId: c.id, amount: pa.amounts[c.id] } : { componentId: c.id }); if (await act(() => addPayAssignment(emp, { effectiveMonth: pa.effectiveMonth, monthlyBasic: pa.monthlyBasic, items }), "Pay saved.")) { setPa({ ...pa, monthlyBasic: "", amounts: {} }); getPayAssignments(emp).then(setHistory); } }}>
            <label>Effective from<input aria-label="Effective from" type="month" value={pa.effectiveMonth} onChange={(e) => setPa({ ...pa, effectiveMonth: e.target.value })} /></label>
            <label>Monthly basic<input required inputMode="decimal" value={pa.monthlyBasic} onChange={(e) => setPa({ ...pa, monthlyBasic: e.target.value })} /></label>
            {fixed.map((c) => c.calc === "FIXED"
              ? <label key={c.id}>{c.name} (monthly)<input inputMode="decimal" value={pa.amounts[c.id] || ""} onChange={(e) => setPa({ ...pa, amounts: { ...pa.amounts, [c.id]: e.target.value } })} /></label>
              : <label key={c.id}><input type="checkbox" checked={pa.amounts[c.id] === "on"} onChange={(e) => setPa({ ...pa, amounts: { ...pa.amounts, [c.id]: e.target.checked ? "on" : "" } })} /> {c.name} ({c.percent}% of {c.calc === "PERCENT_OF_BASIC" ? "basic" : "gross"})</label>)}
            <button className="btn" type="submit">Save pay</button>
          </form>
          <table className="crm-table"><thead><tr><th>Effective from</th><th className="acc-num">Basic</th><th>Components</th><th>By</th></tr></thead>
            <tbody>{history.map((h) => <tr key={h.id}><td>{h.effectiveFrom}</td><td className="acc-num">{h.monthlyBasic}</td><td>{h.items.length}</td><td>{h.createdBy}</td></tr>)}</tbody></table>
        </>}
      </section>
      <section>
        <h3>Settings and access</h3>
        {settings && <form className="crm-panel acc-form-grid" aria-label="Payroll settings" onSubmit={(e) => { e.preventDefault(); act(() => savePaySettings({ currency }), "Settings saved."); }}>
          <label>Currency<input value={currency} onChange={(e) => setCurrency(e.target.value)} maxLength={3} /></label>
          <button className="btn" type="submit">Save currency</button>
          <label><input type="checkbox" checked={settings.requireSeparateApprover} onChange={(e) => act(() => savePaySettings({ requireSeparateApprover: e.target.checked }), "Settings saved.")} /> Someone other than the person who calculated must approve</label>
        </form>}
        {payroll.workspaceAdmin && <>
          <form className="acc-form-grid" aria-label="Grant payroll access" onSubmit={async (e) => { e.preventDefault(); if (await act(() => setPayAdmin(newAdmin, true), "Access granted.")) setNewAdmin(""); }}>
            <label>Grant payroll access to (email)<input type="email" required value={newAdmin} onChange={(e) => setNewAdmin(e.target.value)} /></label><button className="btn" type="submit">Grant</button>
          </form>
          <ul>{admins.map((a) => <li key={a}>{a} <button className="btn" type="button" onClick={() => act(() => setPayAdmin(a, false), "Access removed.")}>Remove</button></li>)}</ul>
        </>}
        <p className="muted">Workspace owners and admins always have payroll access.</p>
      </section>
    </div>
  );
}
