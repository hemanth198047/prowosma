import { useCallback, useEffect, useState } from "react";
import { useToast } from "../../components/ToastContext";
import { saveBlob } from "../crm/download";
import { getAccounts } from "../../api/accounting";
import {
  getPayLoans, getLoanChanges, previewLoanChange, requestLoanChange, cancelLoanChange, retryLoanChange, getLoanCorrections, signOffLoanInterest, signOffCorrections,
  getExportFields, getExportFormats, addExportFormat, signOffExportFormat, getExports, prepareExport, approveExport, voidExport, downloadExport,
  getBonusSurplus, previewBonusSurplus, createBonusSurplus, signOffBonusSurplus, voidBonusSurplus,
  getDeclRules, addDeclRule, acceptDeclRule, voidDeclRule, getDeclReconciliation, listEmployees,
} from "../../api/hr";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const monthNow = () => new Date().toISOString().slice(0, 7);

function useAct(reload) {
  const { show } = useToast();
  return async (fn, ok) => { try { const r = await fn(); if (ok) show(ok, "success"); if (reload) await reload(); return r; } catch (e) { show(errText(e, "That didn't work."), "error"); return null; } };
}

/** Changes to loans that need a second administrator, and the correction of earlier settlement postings (PAY-011). */
export function LoanChangesPanel() {
  const [loans, setLoans] = useState([]);
  const [changes, setChanges] = useState([]);
  const [cands, setCands] = useState([]);
  const [accts, setAccts] = useState([]);
  const [f, setF] = useState({ kind: "RESCHEDULE", loanId: "", instalmentId: "", accrueInterest: false, amount: "", effect: "REDUCE", accountId: "", date: new Date().toISOString().slice(0, 10), reason: "" });
  const [plan, setPlan] = useState(null);
  const [so, setSo] = useState({ role: "ACCOUNTANT", name: "", confirmReviewed: false });
  const [cso, setCso] = useState({ role: "ACCOUNTANT", name: "", confirmReviewed: false });
  const [corrDate, setCorrDate] = useState("");
  const load = useCallback(async () => {
    try { setLoans(await getPayLoans()); } catch { setLoans([]); }
    try { setChanges(await getLoanChanges()); } catch { setChanges([]); }
    try { setCands(await getLoanCorrections()); } catch { setCands([]); }
    try { setAccts(await getAccounts()); } catch { setAccts([]); }
  }, []);
  useEffect(() => { load(); }, [load]);
  const act = useAct(load);
  const loan = loans.find((l) => l.id === f.loanId);
  const body = () => ({ kind: f.kind, loanId: f.loanId, reason: f.reason, params: f.kind === "RESCHEDULE" ? { instalmentId: f.instalmentId, accrueInterest: String(f.accrueInterest) } : f.kind === "PART_PAYMENT" ? { amount: f.amount, effect: f.effect, accountId: f.accountId, date: f.date, allocation: "PRINCIPAL" } : {} });
  return <section aria-label="Loan changes">
    <h4>Loan changes</h4>
    <p className="muted">A change to a loan or advance is shown as the schedule it will leave, then needs a second payroll administrator. Posted entries are never edited: a payout is undone with a linked contra entry. Part-payments go to principal only; applying them to interest first is not built yet.</p>
    <form className="crm-panel acc-form-grid" aria-label="Request a loan change" onSubmit={async (e) => { e.preventDefault(); await act(() => requestLoanChange(body()), "Requested. A second administrator must approve it."); setPlan(null); }}>
      <label>Change<select aria-label="Change kind" value={f.kind} onChange={(e) => { setF({ ...f, kind: e.target.value }); setPlan(null); }}><option value="RESCHEDULE">Defer one instalment</option><option value="PART_PAYMENT">Part-repayment</option><option value="REVERSE_PAYOUT">Reverse the payout</option></select></label>
      <label>Loan<select aria-label="Loan" value={f.loanId} onChange={(e) => setF({ ...f, loanId: e.target.value })}><option value="">Choose</option>{loans.filter((l) => l.status === "ACTIVE").map((l) => <option key={l.id} value={l.id}>{l.kind} {l.principal} ({l.employeeId.slice(0, 8)})</option>)}</select></label>
      {f.kind === "RESCHEDULE" && <><label>Instalment to defer<select aria-label="Instalment" value={f.instalmentId} onChange={(e) => setF({ ...f, instalmentId: e.target.value })}><option value="">Choose</option>{(loan?.instalments || []).filter((i) => i.status === "PENDING").map((i) => <option key={i.id} value={i.id}>{i.month} {i.amount}</option>)}</select></label>
        <label><input type="checkbox" checked={f.accrueInterest} onChange={(e) => setF({ ...f, accrueInterest: e.target.checked })} /> Charge interest on the deferred month (needs the accountant sign-off)</label></>}
      {f.kind === "PART_PAYMENT" && <><label>Amount<input inputMode="decimal" aria-label="Part-payment amount" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} /></label>
        <label>Then<select aria-label="Effect" value={f.effect} onChange={(e) => setF({ ...f, effect: e.target.value })}><option value="REDUCE">Reduce each remaining instalment</option><option value="SHORTEN">Shorten the schedule</option></select></label>
        <label>Money came into<select aria-label="Account" value={f.accountId} onChange={(e) => setF({ ...f, accountId: e.target.value })}><option value="">Choose</option>{accts.filter((a) => !a.group).map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}</select></label>
        <label>Date received<input type="date" value={f.date} onChange={(e) => setF({ ...f, date: e.target.value })} /></label></>}
      <label>Reason<input aria-label="Reason" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></label>
      <button className="btn btn-secondary" type="button" onClick={async () => { const r = await act(() => previewLoanChange(body())); setPlan(r); }}>Preview schedule</button>
      <button className="btn" type="submit">Request</button>
    </form>
    {plan && <table className="crm-table" aria-label="Schedule after the change"><thead><tr><th>Month</th><th>Instalment</th><th>Principal</th><th>Interest</th></tr></thead><tbody>{(plan.plan || []).map((p) => <tr key={p.month}><td>{p.month}</td><td>{p.amount}</td><td>{p.principal}</td><td>{p.interest}</td></tr>)}</tbody></table>}
    {changes.length > 0 && <table className="crm-table" aria-label="Loan changes"><thead><tr><th>Kind</th><th>By</th><th>Status</th><th>Reason</th><th /></tr></thead>
      <tbody>{changes.map((c) => <tr key={c.id}><td>{c.kind}</td><td>{c.requestedBy}</td><td>{c.status}{c.applyError ? ` (${c.applyError})` : ""}</td><td>{c.reason}</td><td>
        {["PENDING_APPROVAL", "SUBMITTING"].includes(c.status) && <button className="btn btn-secondary" type="button" onClick={() => act(() => cancelLoanChange(c.id), "Cancelled.")}>Cancel</button>}
        {c.status === "APPLY_FAILED" && <button className="btn btn-secondary" type="button" onClick={() => act(() => retryLoanChange(c.id), "Retried.")}>Retry</button>}</td></tr>)}</tbody></table>}
    <h5>Earlier settlement lines that need a correcting entry</h5>
    <p className="muted">A correction is a new, linked entry; the original posting is never edited. It needs the accountant sign-off below and a second payroll administrator, and posts on the date you give (today if empty) in an open period.</p>
    <label>Posting date (optional)<input type="date" aria-label="Correction posting date" value={corrDate} onChange={(e) => setCorrDate(e.target.value)} /></label>
    {cands.length === 0 ? <p className="muted">None found.</p> : <table className="crm-table" aria-label="Correction candidates"><thead><tr><th>Line</th><th>Amount</th><th>Month</th><th /></tr></thead>
      <tbody>{cands.map((c) => <tr key={c.adjustmentId}><td>{c.name}</td><td>{c.amount}</td><td>{c.month}</td><td>{c.corrected ? "Corrected" : <button className="btn btn-secondary" type="button" onClick={() => act(() => requestLoanChange({ kind: "CORRECTION", reason: "Correct the posting of " + c.name, params: { adjustmentId: c.adjustmentId, ...(corrDate ? { date: corrDate } : {}) } }), "Requested.")}>Request correction</button>}</td></tr>)}</tbody></table>}
    <form className="crm-panel acc-form-grid" aria-label="Accountant sign-off on correcting entries" onSubmit={async (e) => { e.preventDefault(); await act(() => signOffCorrections(cso), "Recorded."); }}>
      <label>Role<select aria-label="Correction sign-off role" value={cso.role} onChange={(e) => setCso({ ...cso, role: e.target.value })}><option value="ACCOUNTANT">Accountant</option><option value="CHARTERED_ACCOUNTANT">Chartered accountant</option><option value="FINANCE_HEAD">Finance head</option></select></label>
      <label>Name or firm<input aria-label="Correction sign-off name" value={cso.name} onChange={(e) => setCso({ ...cso, name: e.target.value })} /></label>
      <label><input type="checkbox" checked={cso.confirmReviewed} onChange={(e) => setCso({ ...cso, confirmReviewed: e.target.checked })} /> The accountant reviewed the correcting entries (accounts, posting date, tax and loan effect)</label>
      <button className="btn" type="submit">Record correction sign-off</button>
    </form>
    <form className="crm-panel acc-form-grid" aria-label="Accountant sign-off on loan interest" onSubmit={async (e) => { e.preventDefault(); await act(() => signOffLoanInterest(so), "Recorded."); }}>
      <label>Role<select aria-label="Sign-off role" value={so.role} onChange={(e) => setSo({ ...so, role: e.target.value })}><option value="ACCOUNTANT">Accountant</option><option value="CHARTERED_ACCOUNTANT">Chartered accountant</option><option value="FINANCE_HEAD">Finance head</option></select></label>
      <label>Name or firm<input aria-label="Sign-off name" value={so.name} onChange={(e) => setSo({ ...so, name: e.target.value })} /></label>
      <label><input type="checkbox" checked={so.confirmReviewed} onChange={(e) => setSo({ ...so, confirmReviewed: e.target.checked })} /> The accountant reviewed the loan interest basis</label>
      <button className="btn" type="submit">Record interest sign-off</button>
    </form>
  </section>;
}

/** Versioned file layouts (each from an official source, signed off) and the checked files made from them. Nothing is sent anywhere. */
export function ExportsPanel() {
  const [formats, setFormats] = useState([]);
  const [exps, setExps] = useState([]);
  const [fields, setFields] = useState({});
  const [lf, setLf] = useState({ key: "", name: "", authority: "", sourceTitle: "", sourceUrl: "", verifiedOn: "", effectiveFrom: "", population: "EPF", delimiter: ",", columns: "" });
  const [pf, setPf] = useState({ key: "", month: monthNow(), filingId: "" });
  const [so, setSo] = useState({ role: "PAYROLL", name: "", confirmChecked: false });
  const load = useCallback(async () => {
    try { setFormats(await getExportFormats()); } catch { setFormats([]); }
    try { setExps(await getExports()); } catch { setExps([]); }
    try { setFields(await getExportFields()); } catch { setFields({}); }
  }, []);
  useEffect(() => { load(); }, [load]);
  const act = useAct(load);
  const { show } = useToast();
  const colsBody = () => lf.columns.split(",").map((s) => s.trim()).filter(Boolean).map((field) => ({ field }));
  return <section aria-label="File layouts and exports">
    <h4>File layouts and exports</h4>
    <p className="muted">No official file layout is built in. Add the layout from the authority's or bank's own specification, with its source; a second person signs it off before any file made from it can be approved. Files are made, checked and downloaded here. They are never sent or paid by the system.</p>
    <form className="crm-panel acc-form-grid" aria-label="Add a file layout" onSubmit={async (e) => { e.preventDefault(); await act(() => addExportFormat({ ...lf, columns: colsBody() }), "Layout saved. It needs a sign-off."); }}>
      <label>Key<input aria-label="Layout key" value={lf.key} onChange={(e) => setLf({ ...lf, key: e.target.value })} placeholder="EPF_RETURN" /></label>
      <label>Name<input aria-label="Layout name" value={lf.name} onChange={(e) => setLf({ ...lf, name: e.target.value })} /></label>
      <label>Issued by<input aria-label="Authority" value={lf.authority} onChange={(e) => setLf({ ...lf, authority: e.target.value })} /></label>
      <label>Source title<input aria-label="Source title" value={lf.sourceTitle} onChange={(e) => setLf({ ...lf, sourceTitle: e.target.value })} /></label>
      <label>Source address (https)<input aria-label="Source address" value={lf.sourceUrl} onChange={(e) => setLf({ ...lf, sourceUrl: e.target.value })} /></label>
      <label>Checked on<input type="date" aria-label="Layout checked on" value={lf.verifiedOn} onChange={(e) => setLf({ ...lf, verifiedOn: e.target.value })} /></label>
      <label>Applies from (month)<input type="month" aria-label="Layout from" value={lf.effectiveFrom} onChange={(e) => setLf({ ...lf, effectiveFrom: e.target.value })} /></label>
      <label>People<select aria-label="Population" value={lf.population} onChange={(e) => setLf({ ...lf, population: e.target.value })}><option value="EPF">EPF members</option><option value="ESI">ESI members</option><option value="ALL">Everyone paid</option></select></label>
      <label>Columns in order, separated by commas<input aria-label="Columns" value={lf.columns} onChange={(e) => setLf({ ...lf, columns: e.target.value })} placeholder={Object.keys(fields.fields || fields).slice(0, 4).join(", ")} /></label>
      <button className="btn" type="submit">Save layout</button>
    </form>
    {formats.length === 0 ? <p className="muted">No layouts on file, so no file can be made.</p> : <table className="crm-table" aria-label="Layouts"><thead><tr><th>Key</th><th>Version</th><th>From</th><th>Source</th><th>Sign-off</th><th /></tr></thead>
      <tbody>{formats.map((x) => <tr key={x.id}><td>{x.key}</td><td>{x.version}</td><td>{x.effectiveFrom}</td><td><a href={x.sourceUrl} target="_blank" rel="noreferrer">{x.sourceTitle}</a> (checked {x.verifiedOn})</td>
        <td>{x.signedOffBy ? `${x.signedOffName} (${x.signedOffRole})` : "Not signed off"}</td>
        <td>{!x.signedOffBy && <form aria-label={`Sign off ${x.key}`} onSubmit={async (e) => { e.preventDefault(); await act(() => signOffExportFormat(x.id, so), "Signed off."); }}>
          <select aria-label="Sign-off role" value={so.role} onChange={(e) => setSo({ ...so, role: e.target.value })}><option value="PAYROLL">Payroll</option><option value="CHARTERED_ACCOUNTANT">Chartered accountant</option><option value="BANK">Bank</option></select>
          <input aria-label="Signer name" placeholder="Name" value={so.name} onChange={(e) => setSo({ ...so, name: e.target.value })} />
          <label><input type="checkbox" checked={so.confirmChecked} onChange={(e) => setSo({ ...so, confirmChecked: e.target.checked })} /> A sample file was checked against the source</label>
          <button className="btn btn-secondary" type="submit">Sign off</button></form>}</td></tr>)}</tbody></table>}
    <form className="crm-panel acc-form-grid" aria-label="Prepare a file" onSubmit={async (e) => { e.preventDefault(); await act(() => prepareExport({ key: pf.key, month: pf.month, ...(pf.filingId ? { filingId: pf.filingId } : {}) }), "Draft prepared."); }}>
      <label>Layout<select aria-label="Layout to use" value={pf.key} onChange={(e) => setPf({ ...pf, key: e.target.value })}><option value="">Choose</option>{[...new Set(formats.map((x) => x.key))].map((k) => <option key={k} value={k}>{k}</option>)}</select></label>
      <label>Month<input type="month" aria-label="Export month" value={pf.month} onChange={(e) => setPf({ ...pf, month: e.target.value })} /></label>
      <label>Filing-register entry (optional)<input aria-label="Filing id" value={pf.filingId} onChange={(e) => setPf({ ...pf, filingId: e.target.value })} /></label>
      <button className="btn" type="submit">Prepare file</button>
    </form>
    {exps.length > 0 && <table className="crm-table" aria-label="Prepared files"><thead><tr><th>Layout</th><th>Month</th><th>Status</th><th>Rows</th><th>Checks</th><th /></tr></thead>
      <tbody>{exps.map((x) => <tr key={x.id}><td>{x.formatKey} v{x.formatVersion}</td><td>{x.month}</td><td>{x.status}</td><td>{x.rows}</td>
        <td>{(x.errors || []).length > 0 ? <span role="status">{x.errors.length} error(s): {x.errors.slice(0, 3).join("; ")}</span> : "No errors"}{(x.warnings || []).map((w) => <div key={w} className="muted">{w}</div>)}{x.reconciliation && <div className="muted">{JSON.stringify(x.reconciliation)}</div>}</td>
        <td>{x.status === "DRAFT" && <button className="btn btn-secondary" type="button" onClick={() => act(() => approveExport(x.id), "Approved.")}>Approve (second person)</button>}
          {x.status === "APPROVED" && <button className="btn btn-secondary" type="button" onClick={async () => { try { saveBlob(await downloadExport(x.id), x.fileName || "export.txt"); load(); } catch (err) { show(errText(err, "Couldn't download."), "error"); } }}>Download</button>}
          {x.status !== "VOID" && <button className="btn btn-secondary" type="button" onClick={() => { const reason = window.prompt("Why void this file?"); if (reason) act(() => voidExport(x.id, { reason }), "Voided."); }}>Void</button>}</td></tr>)}</tbody></table>}
  </section>;
}

/** The allocable surplus for a bonus period, built from the closed-year ledger with documented adjustments and two sign-offs (PAY-025). */
export function SurplusPanel() {
  const [list, setList] = useState([]);
  const [accts, setAccts] = useState([]);
  const [f, setF] = useState({ fromMonth: "", toMonth: "", accountIds: [], adjustments: [] });
  const [adj, setAdj] = useState({ direction: "DEDUCT", amount: "", label: "", reason: "", reference: "" });
  const [prev, setPrev] = useState(null);
  const [so, setSo] = useState({ role: "FINANCE", name: "", confirmReviewed: false });
  const load = useCallback(async () => {
    try { setList(await getBonusSurplus()); } catch { setList([]); }
    try { setAccts((await getAccounts()).filter((a) => !a.group && ["INCOME", "EXPENSE"].includes(a.rootType))); } catch { setAccts([]); }
  }, []);
  useEffect(() => { load(); }, [load]);
  const act = useAct(load);
  return <section aria-label="Bonus surplus schedule">
    <h4>Allocable surplus for a bonus period</h4>
    <p className="muted">Income and expense balances are read from a closed fiscal year, adjustments need a reason and a document reference, and the allocable percentage comes from a BONUS_SURPLUS rule that you add from the official text (none is built in). Finance and a chartered accountant, two different people, sign it off before a bonus run can use it.</p>
    <form className="crm-panel acc-form-grid" aria-label="Surplus schedule" onSubmit={async (e) => { e.preventDefault(); await act(() => createBonusSurplus(f), "Schedule saved. It needs two sign-offs."); setPrev(null); }}>
      <label>Period from<input type="month" aria-label="Surplus from" value={f.fromMonth} onChange={(e) => setF({ ...f, fromMonth: e.target.value })} /></label>
      <label>Period to<input type="month" aria-label="Surplus to" value={f.toMonth} onChange={(e) => setF({ ...f, toMonth: e.target.value })} /></label>
      <label>Accounts to include<select multiple aria-label="Accounts" value={f.accountIds} onChange={(e) => setF({ ...f, accountIds: [...e.target.selectedOptions].map((o) => o.value) })}>{accts.map((a) => <option key={a.id} value={a.id}>{a.code} {a.name} ({a.rootType.toLowerCase()})</option>)}</select></label>
      <fieldset><legend>Adjustment</legend>
        <select aria-label="Adjustment direction" value={adj.direction} onChange={(e) => setAdj({ ...adj, direction: e.target.value })}><option value="DEDUCT">Deduct</option><option value="ADD">Add</option></select>
        <input aria-label="Adjustment label" placeholder="What" value={adj.label} onChange={(e) => setAdj({ ...adj, label: e.target.value })} />
        <input aria-label="Adjustment amount" inputMode="decimal" placeholder="Amount" value={adj.amount} onChange={(e) => setAdj({ ...adj, amount: e.target.value })} />
        <input aria-label="Adjustment reason" placeholder="Why" value={adj.reason} onChange={(e) => setAdj({ ...adj, reason: e.target.value })} />
        <input aria-label="Adjustment document" placeholder="Document reference" value={adj.reference} onChange={(e) => setAdj({ ...adj, reference: e.target.value })} />
        <button className="btn btn-secondary" type="button" onClick={() => { setF({ ...f, adjustments: [...f.adjustments, adj] }); setAdj({ direction: "DEDUCT", amount: "", label: "", reason: "", reference: "" }); }}>Add adjustment</button>
        {f.adjustments.length > 0 && <ul>{f.adjustments.map((a, i) => <li key={i}>{a.direction} {a.amount} {a.label} ({a.reference})</li>)}</ul>}</fieldset>
      <button className="btn btn-secondary" type="button" onClick={async () => setPrev(await act(() => previewBonusSurplus(f)))}>Preview</button>
      <button className="btn" type="submit">Save schedule</button>
    </form>
    {prev && <p role="status">Profit from accounts {prev.profitFromAccounts}, adjustments {prev.adjustmentsTotal}, adjusted profit {prev.adjustedProfit}; allocable {prev.allocablePct}% gives <strong>{prev.allocableSurplus}</strong>.</p>}
    {list.length > 0 && <table className="crm-table" aria-label="Surplus schedules"><thead><tr><th>Period</th><th>Adjusted profit</th><th>Allocable surplus</th><th>Status</th><th>Sign-offs</th><th /></tr></thead>
      <tbody>{list.map((s) => <tr key={s.id}><td>{s.fromMonth} to {s.toMonth}</td><td>{s.adjustedProfit}</td><td>{s.allocableSurplus}</td><td>{s.status}</td>
        <td>Finance: {s.financeSignedName || "waiting"}; CA: {s.caSignedName || "waiting"}</td>
        <td>{s.status === "DRAFT" && <form aria-label={`Sign off ${s.fromMonth}`} onSubmit={async (e) => { e.preventDefault(); await act(() => signOffBonusSurplus(s.id, so), "Signed off."); }}>
          <select aria-label="Surplus sign-off role" value={so.role} onChange={(e) => setSo({ ...so, role: e.target.value })}><option value="FINANCE">Finance</option><option value="CHARTERED_ACCOUNTANT">Chartered accountant</option></select>
          <input aria-label="Surplus signer name" placeholder="Name" value={so.name} onChange={(e) => setSo({ ...so, name: e.target.value })} />
          <label><input type="checkbox" checked={so.confirmReviewed} onChange={(e) => setSo({ ...so, confirmReviewed: e.target.checked })} /> Reviewed</label>
          <button className="btn btn-secondary" type="submit">Sign off</button></form>}
          {s.status !== "VOID" && <button className="btn btn-secondary" type="button" onClick={() => act(() => voidBonusSurplus(s.id), "Voided.")}>Void</button>}</td></tr>)}</tbody></table>}
  </section>;
}

/** Declaration rules from official text, their acceptance, and what was declared versus verified versus applied (PAY-017). */
export function DeclRulesPanel() {
  const [rules, setRules] = useState([]);
  const [people, setPeople] = useState([]);
  const [f, setF] = useState({ taxYear: String(new Date().getFullYear()), regime: "NEW", category: "", limitAmount: "", noLimit: false, reducesTaxableIncome: true, provision: "", sourceTitle: "", sourceUrl: "", verifiedOn: "" });
  const [acc, setAcc] = useState({ role: "CHARTERED_ACCOUNTANT", name: "", acceptanceTestRef: "", confirmTested: false });
  const [rec, setRec] = useState({ employeeId: "", taxYear: String(new Date().getFullYear()) });
  const [recOut, setRecOut] = useState(null);
  const load = useCallback(async () => {
    try { setRules(await getDeclRules()); } catch { setRules([]); }
    try { setPeople((await listEmployees({ size: 100 })).items || []); } catch { setPeople([]); }
  }, []);
  useEffect(() => { load(); }, [load]);
  const act = useAct(load);
  return <section aria-label="Declaration rules">
    <h4>Declaration rules and reconciliation</h4>
    <p className="muted">A verified declaration changes no tax until a rule for its category, regime and tax year is entered from the tax authority's own text and a second person accepts it after a worked-example test. No category, limit or amount is built in.</p>
    <form className="crm-panel acc-form-grid" aria-label="Add declaration rule" onSubmit={async (e) => { e.preventDefault(); await act(() => addDeclRule({ ...f, limitAmount: f.noLimit ? undefined : f.limitAmount }), "Rule saved. It needs a second person to accept it."); }}>
      <label>Tax year starts in<input aria-label="Tax year" inputMode="numeric" value={f.taxYear} onChange={(e) => setF({ ...f, taxYear: e.target.value })} /></label>
      <label>Regime<select aria-label="Rule regime" value={f.regime} onChange={(e) => setF({ ...f, regime: e.target.value })}><option value="NEW">New</option><option value="OLD">Old</option></select></label>
      <label>Category (as employees declare it)<input aria-label="Rule category" value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })} /></label>
      <label>Limit from the text<input aria-label="Rule limit" inputMode="decimal" disabled={f.noLimit} value={f.limitAmount} onChange={(e) => setF({ ...f, limitAmount: e.target.value })} /></label>
      <label><input type="checkbox" checked={f.noLimit} onChange={(e) => setF({ ...f, noLimit: e.target.checked })} /> The text sets no limit</label>
      <label><input type="checkbox" checked={f.reducesTaxableIncome} onChange={(e) => setF({ ...f, reducesTaxableIncome: e.target.checked })} /> It reduces taxable income</label>
      <label>Provision<input aria-label="Provision" value={f.provision} onChange={(e) => setF({ ...f, provision: e.target.value })} /></label>
      <label>Source title<input aria-label="Rule source title" value={f.sourceTitle} onChange={(e) => setF({ ...f, sourceTitle: e.target.value })} /></label>
      <label>Source address (https)<input aria-label="Rule source address" value={f.sourceUrl} onChange={(e) => setF({ ...f, sourceUrl: e.target.value })} /></label>
      <label>Checked on<input type="date" aria-label="Rule checked on" value={f.verifiedOn} onChange={(e) => setF({ ...f, verifiedOn: e.target.value })} /></label>
      <button className="btn" type="submit">Save rule</button>
    </form>
    {rules.length > 0 && <table className="crm-table" aria-label="Declaration rules"><thead><tr><th>Year</th><th>Regime</th><th>Category</th><th>Limit</th><th>Status</th><th /></tr></thead>
      <tbody>{rules.map((r) => <tr key={r.id}><td>{r.taxYear}</td><td>{r.regime}</td><td>{r.category}</td><td>{r.noLimit ? "none" : r.limitAmount}</td><td>{r.status}{r.acceptedName ? ` by ${r.acceptedName}` : ""}</td>
        <td>{r.status === "DRAFT" && <form aria-label={`Accept ${r.category}`} onSubmit={async (e) => { e.preventDefault(); await act(() => acceptDeclRule(r.id, acc), "Accepted."); }}>
          <select aria-label="Acceptance role" value={acc.role} onChange={(e) => setAcc({ ...acc, role: e.target.value })}><option value="CHARTERED_ACCOUNTANT">Chartered accountant</option><option value="PAYROLL">Payroll</option></select>
          <input aria-label="Acceptor name" placeholder="Name" value={acc.name} onChange={(e) => setAcc({ ...acc, name: e.target.value })} />
          <input aria-label="Test reference" placeholder="Acceptance test reference" value={acc.acceptanceTestRef} onChange={(e) => setAcc({ ...acc, acceptanceTestRef: e.target.value })} />
          <label><input type="checkbox" checked={acc.confirmTested} onChange={(e) => setAcc({ ...acc, confirmTested: e.target.checked })} /> Worked examples matched</label>
          <button className="btn btn-secondary" type="submit">Accept</button></form>}
          {r.status !== "VOID" && <button className="btn btn-secondary" type="button" onClick={() => act(() => voidDeclRule(r.id), "Voided.")}>Void</button>}</td></tr>)}</tbody></table>}
    <form className="crm-panel acc-form-grid" aria-label="Reconcile declarations" onSubmit={async (e) => { e.preventDefault(); try { setRecOut(await getDeclReconciliation(rec.employeeId, rec.taxYear)); } catch { setRecOut(null); } }}>
      <label>Person<select aria-label="Reconcile person" value={rec.employeeId} onChange={(e) => setRec({ ...rec, employeeId: e.target.value })}><option value="">Choose</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select></label>
      <label>Tax year starts in<input aria-label="Reconcile year" inputMode="numeric" value={rec.taxYear} onChange={(e) => setRec({ ...rec, taxYear: e.target.value })} /></label>
      <button className="btn" type="submit">Reconcile</button>
    </form>
    {recOut && <div aria-label="Reconciliation"><p>Regime {recOut.regime}. Declared {recOut.declaredTotal}, verified {recOut.verifiedTotal}, applied to tax now <strong>{recOut.deductionAppliedNow}</strong>.{recOut.matchesLastPayslip === false && <span role="status"> The last payslip used a different amount; recalculate.</span>}</p>
      <table className="crm-table"><thead><tr><th>Category</th><th>Status</th><th>Declared</th><th>Verified</th><th>Proofs</th><th>Applied?</th></tr></thead>
        <tbody>{(recOut.rows || []).map((r) => <tr key={r.declarationId}><td>{r.category}</td><td>{r.status}</td><td>{r.declaredAmount}</td><td>{r.verifiedAmount ?? ""}</td><td>{r.proofs}</td><td>{r.state === "APPLIED" ? "Applied" : `Not applied: ${r.reason}`}</td></tr>)}</tbody></table></div>}
  </section>;
}

export default function PayrollCompliance() {
  return <div aria-label="Payroll compliance">
    <LoanChangesPanel />
    <ExportsPanel />
    <SurplusPanel />
    <DeclRulesPanel />
  </div>;
}
