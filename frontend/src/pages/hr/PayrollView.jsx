import { useCallback, useEffect, useState } from "react";
import OvertimeFromAttendanceSection from "./OvertimeFromAttendanceSection";
import { useOutletContext } from "react-router-dom";
import { getAccounts } from "../../api/accounting";
import { matchPayBankStatement, attachPayDeclarationProof, downloadPayDeclarationProof, downloadPayAnalyticsCsv, getPayClaimCategories, addPayClaimCategory, editPayClaimCategory, attachPayClaimReceipt, downloadPayClaimReceipt, downloadSettlementStatement, recordPayLoanPayout, undoPaySettlement, approvePayAdjustments, approvePayAdjustment, rejectPayAdjustment, getPayGrades, getPayStructures, downloadPayslipPdf, addPayOvertime, addStatutoryRule, cancelPayDeclaration, getMyDeclarations, getPayDeclarations, getStatutoryRules, rejectPayDeclaration, submitPayDeclaration, verifyPayDeclaration, approvePayClaim, cancelPayClaim, getMyClaims, getPayClaims, rejectPayClaim, reopenPayClaim, submitPayClaim, getPayAnalytics, getPaySettlement, settlePay, applyPayArrears, previewPayArrears, addPayLoan, cancelPayLoan, deferPayInstalment, getPayLoans, addPayAdjustment, getPayAdjustments, voidPayAdjustment, cancelVoidRequest, addPayAssignment, approvePayRun, calculatePayRun, downloadBankFile, getPayBanks, getPayRecon, postPayRun, savePayBank, getMyPayslips, getPayAdmins, getPayAssignments, getPayComponents, getPayRuns, getPaySettings, getRunPayslips, listEmployees, savePayComponent, savePaySettings, setPayAdmin } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import StatutorySection from "./StatutorySection";
import PayrollCompliance from "./PayrollCompliance";
import { previewPaySettlement, approvePaySettlement, acknowledgePaySettlement } from "../../api/hr";
import OneOffImport from "./OneOffImport";
import PayChangesSection from "./PayChangesSection";
import PayCalendarsSection from "./PayCalendarsSection";
import PayGradesSection from "./PayGradesSection";
import CommissionSection from "./CommissionSection";
import OvertimeRequestsSection from "./OvertimeRequestsSection";
import { saveBlob } from "../crm/download";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const monthNow = () => new Date().toISOString().slice(0, 7);

function Payslip({ slip }) {
  const { show } = useToast();
  async function pdf() {
    try { saveBlob(await downloadPayslipPdf(slip.id), `Payslip-${slip.month}-${slip.employeeNumber || ""}.pdf`); }
    catch (e) { show(errText(e, "The payslip PDF could not be made."), "error"); }
  }
  return (
    <div className="crm-panel" aria-label={`Payslip ${slip.month}`}>
      <h4>{slip.employee ? `${slip.employee} · ` : ""}{slip.month}</h4>
      <button type="button" className="btn-secondary" onClick={pdf}>Download PDF</button>
      <p className="muted">{slip.calendarName ? `${slip.calendarName}: ${slip.periodStart} to ${slip.periodEnd}. ` : ""}{slip.paymentDate ? `Pay date ${slip.paymentDate}. ` : ""}Payable {slip.payableDays} of {slip.daysInMonth} days{Number(slip.lopDays) > 0 ? `, ${slip.lopDays} unpaid leave` : ""}</p>
      <table className="crm-table"><thead><tr><th>Item</th><th>How it was worked out</th><th className="acc-num">Amount ({slip.currency})</th></tr></thead>
        <tbody>{slip.lines.map((l, i) => <tr key={i}><td>{l.name}{l.kind === "DEDUCTION" ? " (deduction)" : ""}</td><td className="muted">{l.basis}</td><td className="acc-num">{l.amount}</td></tr>)}</tbody>
        <tfoot><tr><th colSpan="2">Gross</th><td className="acc-num">{slip.gross}</td></tr><tr><th colSpan="2">Deductions</th><td className="acc-num">{slip.totalDeductions}</td></tr><tr><th colSpan="2">Net pay</th><td className="acc-num">{slip.net}</td></tr></tfoot></table>
      {slip.employerLines?.length > 0 && <div><p className="muted">Employer contributions (paid by the employer, not deducted from pay){slip.statutoryWage != null ? `; statutory wage ${slip.statutoryWage}` : ""}</p>
        <table className="crm-table"><tbody>{slip.employerLines.map((l, i) => <tr key={i}><td>{l.name}</td><td className="muted">{l.basis}</td><td className="acc-num">{l.amount}</td></tr>)}</tbody><tfoot><tr><th colSpan="2">Employer total</th><td className="acc-num">{slip.employerTotal}</td></tr></tfoot></table></div>}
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

/** Layout of the generic bank payment file: which columns, in what order, with which delimiter, header and date format. It is not any bank's own format. */
function BankLayoutEditor({ settings, onSave }) {
  const cur = settings.bankLayout || {};
  const allowed = settings.bankColumns || [];
  const [columns, setColumns] = useState((cur.columns || allowed).join(","));
  const [delimiter, setDelimiter] = useState(cur.delimiter || "COMMA");
  const [header, setHeader] = useState(cur.header !== false);
  const [dateFormat, setDateFormat] = useState(cur.dateFormat || "yyyy-MM-dd");
  const [decimalSeparator, setDecimalSeparator] = useState(cur.decimalSeparator || ".");
  const [quoteAll, setQuoteAll] = useState(cur.quoteAll !== false);
  const [labels, setLabels] = useState(cur.labels || {});
  const cols = columns.split(",").map((x) => x.trim()).filter(Boolean);
  return (
    <fieldset className="acc-form-grid">
      <legend>Bank payment file layout</legend>
      <p className="muted">A generic delimited file for you to load into your bank's portal. It is not any bank's own format, nothing is sent, and nobody is marked paid. Columns available: {allowed.join(", ")}. It must include account_number and amount.</p>
      <label>Columns, in order<input aria-label="Bank file columns" value={columns} onChange={(e) => setColumns(e.target.value)} /></label>
      <label>Delimiter<select aria-label="Bank file delimiter" value={delimiter} onChange={(e) => setDelimiter(e.target.value)}>{["COMMA", "SEMICOLON", "TAB", "PIPE"].map((d) => <option key={d} value={d}>{d.toLowerCase()}</option>)}</select></label>
      <label>Date format<select aria-label="Bank file date format" value={dateFormat} onChange={(e) => setDateFormat(e.target.value)}>{(settings.bankDateFormats || ["yyyy-MM-dd"]).map((d) => <option key={d} value={d}>{d}</option>)}</select></label>
      <label>Decimal separator<select aria-label="Bank file decimal separator" value={decimalSeparator} onChange={(e) => setDecimalSeparator(e.target.value)}><option value=".">.</option><option value=",">,</option></select></label>
      {header && cols.filter((c) => allowed.includes(c)).map((c) => <label key={c}>Header text for {c}<input aria-label={`Header text for ${c}`} maxLength={40} placeholder={c} value={labels[c] || ""} onChange={(e) => setLabels({ ...labels, [c]: e.target.value })} /></label>)}
      <label><input type="checkbox" checked={header} onChange={(e) => setHeader(e.target.checked)} /> Include a header row</label>
      <label><input type="checkbox" checked={quoteAll} onChange={(e) => setQuoteAll(e.target.checked)} /> Put every text value in quotes</label>
      <button className="btn" type="button" onClick={() => onSave({ columns: cols, labels: Object.fromEntries(Object.entries(labels).filter(([k, v]) => cols.includes(k) && v.trim())), delimiter, header, dateFormat, decimalSeparator, quoteAll })}>Save bank file layout</button>{" "}
      <button className="btn" type="button" onClick={() => onSave(null)}>Use the built-in layout</button>
    </fieldset>
  );
}

/** What an employee can do about expenses: submit a claim and follow it until it is paid in payroll. */
export function MyClaimsView() {
  const { show } = useToast();
  const [claims, setClaims] = useState(null);
  const [f, setF] = useState({ category: "", description: "", expenseDate: "", amount: "" });
  const [cats, setCats] = useState([]);
  const load = useCallback(async () => { try { setClaims(await getMyClaims()); } catch { setClaims(false); } }, []);
  useEffect(() => { load(); getPayClaimCategories().then(setCats).catch(() => setCats([])); }, [load]);
  if (claims === false) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load your claims.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!claims) return <div className="crm-page" role="status">Loading…</div>;
  return (
    <div className="crm-page">
      <form className="crm-panel acc-form-grid" aria-label="New claim" onSubmit={async (e) => { e.preventDefault(); try { await submitPayClaim(f); show("Claim submitted.", "success"); setF({ category: "", description: "", expenseDate: "", amount: "" }); load(); } catch (x) { show(errText(x, "Couldn't submit the claim."), "error"); } }}>
        {cats.length > 0
          ? <label>Category<select required value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })}><option value="">Choose…</option>{cats.map((k) => <option key={k.id} value={k.name}>{k.name}{k.perClaimLimit ? ` (up to ${k.perClaimLimit} each)` : ""}{k.receiptRequired ? ", receipt needed" : ""}</option>)}</select></label>
          : <label>Category<input required maxLength={40} value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })} /></label>}
        <label>What it was for<input required maxLength={300} value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} /></label>
        <label>Date of expense<input type="date" required value={f.expenseDate} onChange={(e) => setF({ ...f, expenseDate: e.target.value })} /></label>
        <label>Amount<input required inputMode="decimal" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} /></label>
        <button className="btn" type="submit">Submit claim</button>
      </form>
      {claims.length === 0 ? <div className="empty-state"><p>No claims yet.</p></div> : <table className="crm-table"><thead><tr><th>Date</th><th>Category</th><th className="acc-num">Amount</th><th>Status</th><th /></tr></thead>
        <tbody>{claims.map((c) => <tr key={c.id}><td>{c.expenseDate}</td><td>{c.category}</td><td className="acc-num">{c.amount}</td><td>{c.status === "APPROVED" ? `Approved, paid with ${c.targetMonth} pay` : c.status === "PAID" ? `Paid with ${c.targetMonth} pay` : c.status}{c.status === "REJECTED" && c.decisionNote ? `: ${c.decisionNote}` : ""}</td>
          <td>{c.status === "SUBMITTED" && (c.receipts || []).length < 5 && <label className="btn">Add receipt<input type="file" hidden aria-label={`Receipt for ${c.category} ${c.expenseDate}`} accept=".pdf,.png,.jpg,.jpeg,.doc,.docx,.txt" onChange={async (e) => { const file = e.target.files?.[0]; e.target.value = ""; if (!file) return; try { await attachPayClaimReceipt(c.id, file); show("Receipt added.", "success"); load(); } catch (x) { show(errText(x, "Couldn't add the receipt."), "error"); } }} /></label>}{(c.receipts || []).map((r) => <button key={r.id} className="btn" type="button" onClick={async () => { try { saveBlob(await downloadPayClaimReceipt(c.id, r.id), r.name); } catch (x) { show(errText(x, "Couldn't open the receipt."), "error"); } }}>{r.name}</button>)}
            {c.status === "SUBMITTED" && <button className="btn" type="button" onClick={async () => { try { await cancelPayClaim(c.id); load(); } catch (x) { show(errText(x, "Couldn't cancel."), "error"); } }}>Cancel</button>}</td></tr>)}</tbody></table>}
    </div>
  );
}

/** An employee's own tax-relevant declarations for a year. They are recorded and verified here; payroll doesn't use them in any calculation yet. */
export function MyDeclarationsView() {
  const { show } = useToast();
  const [items, setItems] = useState(null);
  const [f, setF] = useState({ yearLabel: "", category: "", declaredAmount: "", note: "" });
  const load = useCallback(async () => { try { setItems(await getMyDeclarations()); } catch { setItems(false); } }, []);
  useEffect(() => { load(); }, [load]);
  if (items === false) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load your declarations.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!items) return <div className="crm-page" role="status">Loading…</div>;
  return (
    <div className="crm-page">
      <p className="muted">Declare what you want considered for tax for a year. A payroll administrator verifies it. Nothing here changes your pay yet.</p>
      <form className="crm-panel acc-form-grid" aria-label="New declaration" onSubmit={async (e) => { e.preventDefault(); try { await submitPayDeclaration(f); show("Declaration submitted.", "success"); setF({ yearLabel: "", category: "", declaredAmount: "", note: "" }); load(); } catch (x) { show(errText(x, "Couldn't submit."), "error"); } }}>
        <label>Year<input required placeholder="2026-27" value={f.yearLabel} onChange={(e) => setF({ ...f, yearLabel: e.target.value })} /></label>
        <label>Category<input required maxLength={60} value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })} /></label>
        <label>Declared amount<input required inputMode="decimal" value={f.declaredAmount} onChange={(e) => setF({ ...f, declaredAmount: e.target.value })} /></label>
        <label>Note<input maxLength={300} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} /></label>
        <button className="btn" type="submit">Submit declaration</button>
      </form>
      {items.length === 0 ? <div className="empty-state"><p>No declarations yet.</p></div> : <table className="crm-table"><thead><tr><th>Year</th><th>Category</th><th className="acc-num">Declared</th><th className="acc-num">Verified</th><th>Status</th><th /></tr></thead>
        <tbody>{items.map((d) => <tr key={d.id}><td>{d.yearLabel}</td><td>{d.category}</td><td className="acc-num">{d.declaredAmount}</td><td className="acc-num">{d.verifiedAmount ?? ""}</td><td>{d.status}{d.decisionNote ? `: ${d.decisionNote}` : ""}</td>
          <td>{d.status === "SUBMITTED" && (d.proofs || []).length < 5 && <label className="btn">Add proof<input type="file" hidden aria-label={`Proof for ${d.category} ${d.yearLabel}`} accept=".pdf,.png,.jpg,.jpeg,.doc,.docx,.txt" onChange={async (e) => { const file = e.target.files?.[0]; e.target.value = ""; if (!file) return; try { await attachPayDeclarationProof(d.id, file); show("Proof added.", "success"); load(); } catch (x) { show(errText(x, "Couldn't add the proof."), "error"); } }} /></label>}{(d.proofs || []).map((r) => <button key={r.id} className="btn" type="button" onClick={async () => { try { saveBlob(await downloadPayDeclarationProof(d.id, r.id), r.name); } catch (x) { show(errText(x, "Couldn't open the proof."), "error"); } }}>{r.name}</button>)}
            {d.status === "SUBMITTED" && <button className="btn" type="button" onClick={async () => { try { await cancelPayDeclaration(d.id); load(); } catch (x) { show(errText(x, "Couldn't cancel."), "error"); } }}>Cancel</button>}</td></tr>)}</tbody></table>}
    </div>
  );
}

/** Payroll administration: runs, pay components, pay setup per person, settings and who has access. */
export default function PayrollView() {
  const [showCommission, setShowCommission] = useState(false);
  const [showOvertime, setShowOvertime] = useState(false);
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
  const [pa, setPa] = useState({ effectiveMonth: monthNow(), monthlyBasic: "", amounts: {}, structureId: "", gradeId: "", gradeException: "", placementException: "", eligibilityException: "", retroReason: "" });
  const [grades, setGrades] = useState([]);
  const [structures, setStructures] = useState([]);
  const loadSetup = useCallback(async () => { try { const g = await getPayGrades(); setGrades(Array.isArray(g) ? g : []); } catch { setGrades([]); } try { const t = await getPayStructures(); setStructures(Array.isArray(t) ? t : []); } catch { setStructures([]); } }, []);
  useEffect(() => { loadSetup(); }, [loadSetup]);
  const [newAdmin, setNewAdmin] = useState("");
  const [currency, setCurrency] = useState("");
  const [accts, setAccts] = useState([]);
  const [banks, setBanks] = useState([]);
  const [recon, setRecon] = useState(null);
  const [an, setAn] = useState(null);
  const [decls, setDecls] = useState([]);
  const [rules, setRules] = useState([]);
  const [showStat, setShowStat] = useState(false);
  const [rf, setRf] = useState({ kind: "", jurisdiction: "", effectiveFrom: "", effectiveTo: "", sourceTitle: "", sourceUrl: "", verifiedOn: "", params: "" });
  const [ot, setOt] = useState({ hours: "", multiplier: "1.5" });
  const [cal, setCal] = useState({ payDay: "0", paidInNextMonth: false, standardMonthlyHours: "", inputCutoffDay: "0" });
  const [pending, setPending] = useState([]);
  const [claimMonth, setClaimMonth] = useState(monthNow());
  const [fnf, setFnf] = useState(null);
  const [fnfErr, setFnfErr] = useState("");
  const [fnfForm, setFnfForm] = useState({ targetMonth: monthNow(), days: {}, noticeKind: "NONE", noticeDays: "", bonus: "", bonusTaxable: true, gratuityReason: "NONE", noticeGivenOn: "" });
  const [fnfPrev, setFnfPrev] = useState(null);
  const [showComp, setShowComp] = useState(false);
  const [ar, setAr] = useState({ effectiveFrom: "", targetMonth: monthNow(), monthlyBasic: "", amounts: {} });
  const [arPrev, setArPrev] = useState(null);
  const [loans, setLoans] = useState([]);
  const [payout, setPayout] = useState({ accountId: "", date: new Date().toISOString().slice(0, 10) });
  const [lf, setLf] = useState({ kind: "ADVANCE", principal: "", instalments: "1", firstMonth: monthNow() });
  const [adjs, setAdjs] = useState([]);
  const [af, setAf] = useState({ kind: "EARNING", name: "", amount: "", category: "OTHER", taxable: true });
  const [bk, setBk] = useState({ holderName: "", accountNumber: "", bankCode: "" });

  const load = useCallback(async () => {
    try {
      setError(false);
      const [r, c, s] = await Promise.all([getPayRuns(), getPayComponents(), getPaySettings()]);
      setRuns(r); setComps(c); setSettings(s); setCurrency(s.currency); setCal({ payDay: String(s.payDay ?? 0), paidInNextMonth: !!s.paidInNextMonth, standardMonthlyHours: s.standardMonthlyHours ?? "", inputCutoffDay: String(s.inputCutoffDay ?? 0) });
      try { setRules(await getStatutoryRules()); } catch { setRules([]); }
      try { setAdmins(await getPayAdmins()); } catch { setAdmins([]); }
      try { setAccts(await getAccounts()); } catch { setAccts([]); }
      try { setBanks(await getPayBanks()); } catch { setBanks([]); }
      try { setLoans(await getPayLoans()); } catch { setLoans([]); }
      const p = await listEmployees({ size: 100 }); setPeople(p.items || []);
    } catch { setError(true); }
  }, []);
  useEffect(() => { if (payroll?.admin) load(); }, [payroll, load]);
  useEffect(() => { if (payroll?.admin) getPayAnalytics().then(setAn).catch(() => setAn(null)); }, [payroll]);
  const loadClaims = useCallback(() => getPayClaims("SUBMITTED").then(setPending).catch(() => setPending([])), []);
  const [claimCats, setClaimCats] = useState([]);
  const [kf, setKf] = useState({ id: null, name: "", perClaimLimit: "", monthlyLimit: "", taxable: false, receiptRequired: false });
  const loadClaimCats = useCallback(() => getPayClaimCategories().then(setClaimCats).catch(() => setClaimCats([])), []);
  useEffect(() => { if (payroll?.admin) { loadClaims(); loadClaimCats(); } }, [payroll, loadClaims, loadClaimCats]);
  const loadDecls = useCallback(() => getPayDeclarations("SUBMITTED").then(setDecls).catch(() => setDecls([])), []);
  useEffect(() => { if (payroll?.admin) loadDecls(); }, [payroll, loadDecls]);
  const loadAdj = useCallback(() => getPayAdjustments(month).then(setAdjs).catch(() => setAdjs([])), [month]);
  useEffect(() => { if (payroll?.admin) loadAdj(); }, [payroll, loadAdj]);
  useEffect(() => { setFnf(null); setFnfErr(""); if (emp) getPaySettlement(emp).then(setFnf).catch((e) => setFnfErr(errText(e, "Couldn't load settlement."))); }, [emp]);
  useEffect(() => {   // a new person starts from their own pay in force, never from the last person's choices
    setPa((p) => ({ ...p, monthlyBasic: "", amounts: {}, structureId: "", gradeId: "", gradeException: "", placementException: "", eligibilityException: "", retroReason: "" }));
    let live = true;   // a slow answer for the previous person must not label the new one
    if (emp) getPayAssignments(emp).then((h) => { if (live) setHistory(h); }).catch(() => { if (live) setHistory([]); }); else setHistory([]);
    return () => { live = false; };
  }, [emp]);

  if (!payroll?.admin) return <div className="crm-page"><div className="empty-state"><h2>No payroll access</h2><p>Only payroll administrators can use this. HR administrators don't automatically have it.</p></div></div>;
  const fnfBody = () => ({ targetMonth: fnfForm.targetMonth, encashments: (fnf?.paidLeave || []).filter((l) => Number(fnfForm.days[l.typeId]) > 0).map((l) => ({ typeId: l.typeId, days: fnfForm.days[l.typeId] })),
    ...(fnfForm.noticeKind === "PAY" && fnfForm.noticeDays ? { noticePayDays: fnfForm.noticeDays } : {}), ...(fnfForm.noticeKind === "RECOVER" && fnfForm.noticeDays ? { noticeRecoveryDays: fnfForm.noticeDays } : {}),
    ...(fnfForm.noticeKind.endsWith("_CONTRACT") ? { noticeFromContract: fnfForm.noticeKind.startsWith("PAY") ? "PAY" : "RECOVER", noticeGivenOn: fnfForm.noticeGivenOn } : {}),
    ...(fnfForm.bonus ? { bonus: fnfForm.bonus, bonusTaxable: fnfForm.bonusTaxable } : {}), ...(fnfForm.gratuityReason !== "NONE" ? { gratuity: { reason: fnfForm.gratuityReason } } : {}) });
  const act = async (fn, ok) => { try { const r = await fn(); show(ok, "success"); load(); return r; } catch (e) { show(errText(e, "That didn't work."), "error"); return null; } };
  const run = runs.find((r) => r.month === month && !r.calendarId);
  const cutoff = (() => { const d = Number(settings?.inputCutoffDay || 0); if (!d || !/^\d{4}-\d{2}$/.test(month)) return ""; const [y, m] = month.split("-").map(Number); const base = new Date(Date.UTC(y, m - 1 + (settings.paidInNextMonth ? 1 : 0), d)); return base.toISOString().slice(0, 10); })();
  const fixed = comps.filter((c) => c.active);
  const [stmt, setStmt] = useState(null);
  const checkStatement = async (file) => {
    if (!file) return;
    try { setStmt(await matchPayBankStatement(month, file)); } catch (e) { setStmt(null); show(errText(e, "Couldn't check that statement."), "error"); }
  };
  const bankFile = async () => {
    try {
      const blob = await downloadBankFile(month);
      const url = URL.createObjectURL(blob); const a = document.createElement("a"); a.href = url; a.download = `payroll-${month}.csv`; document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000); show("Bank file created. Nothing has been sent to a bank.", "success"); load();
    } catch (e) { show(errText(e, "Couldn't create the bank file."), "error"); }
  };
  const reconcile = async () => { try { setRecon(await getPayRecon(month)); } catch (e) { show(errText(e, "Couldn't reconcile."), "error"); } };
  const arBody = () => ({ effectiveFrom: ar.effectiveFrom, targetMonth: ar.targetMonth, monthlyBasic: ar.monthlyBasic, items: fixed.filter((c) => (c.calc !== "FIXED" ? ar.amounts[c.id] === "on" : ar.amounts[c.id])).map((c) => (c.calc === "FIXED" ? { componentId: c.id, amount: ar.amounts[c.id] } : { componentId: c.id })) });
  const showSlips = async () => { try { setSlips(await getRunPayslips(month)); } catch (e) { show(errText(e, "Couldn't load payslips."), "error"); } };

  return (
    <div className="crm-page">
      {error && <div role="alert" className="empty-state"><p>Couldn't load payroll.</p><button className="btn" type="button" onClick={load}>Retry</button></div>}
      {settings && !settings.currency && <div role="alert" className="empty-state"><p>Set the payroll currency below before anything else. It can't be changed once pay is set up.</p></div>}
      {an && <section aria-label="Payroll cost">
        <h3>Payroll cost, {an.from} to {an.to}</h3>
        {an.months.length === 0 ? <p className="muted">No approved payroll in this period yet. Only approved and posted runs are counted.</p> : <>
          <table className="crm-table"><thead><tr><th>Month</th><th className="acc-num">People</th><th className="acc-num">Gross</th><th className="acc-num">Deductions</th><th className="acc-num">Net</th><th>Net compared</th></tr></thead>
            <tbody>{an.months.map((m) => { const max = Math.max(...an.months.map((x) => Number(x.net)), 1); return <tr key={m.month}><td>{m.month}</td><td className="acc-num">{m.headcount}</td><td className="acc-num">{m.gross}</td><td className="acc-num">{m.deductions}</td><td className="acc-num">{m.net}</td><td><span aria-hidden="true" style={{ display: "inline-block", height: 8, width: `${Math.round((Number(m.net) / max) * 100)}%`, minWidth: 2, background: "currentColor", opacity: 0.5 }} /></td></tr>; })}</tbody>
            <tfoot><tr><th colSpan="2">Total ({an.currency})</th><td className="acc-num">{an.totalGross}</td><td className="acc-num">{an.totalDeductions}</td><td className="acc-num">{an.totalNet}</td><td /></tr></tfoot></table>
          <button className="btn" type="button" onClick={async () => { try { saveBlob(await downloadPayAnalyticsCsv(an.from, an.to), `payroll-analytics-${an.from}-to-${an.to}.csv`); } catch (x) { show(errText(x, "Couldn't export."), "error"); } }}>Export months (CSV)</button>
          {an.months.some((m) => m.joiners !== undefined) && <table className="crm-table" aria-label="People movement and cost"><thead><tr><th>Month</th><th className="acc-num">Joiners</th><th className="acc-num">Leavers</th><th className="acc-num">Attrition %</th><th className="acc-num">Overtime</th><th className="acc-num">Statutory (employee)</th><th className="acc-num">Statutory (employer)</th><th className="acc-num">Employer contributions</th><th className="acc-num">Payroll expense (as booked)</th></tr></thead>
            <tbody>{an.months.map((m) => <tr key={m.month}><td>{m.month}</td><td className="acc-num">{m.joiners}</td><td className="acc-num">{m.leavers}</td><td className="acc-num">{m.attritionPercent}</td><td className="acc-num">{m.overtime}</td><td className="acc-num">{m.statutoryEmployee}</td><td className="acc-num">{m.statutoryEmployer}</td><td className="acc-num">{m.employerContributions}</td><td className="acc-num">{m.payrollExpense}</td></tr>)}</tbody></table>}
          {(an.variance || []).length > 0 && <table className="crm-table" aria-label="Biggest changes in net pay"><caption>Biggest changes in net pay, last month against the one before</caption><thead><tr><th>Person</th><th className="acc-num">Before</th><th className="acc-num">Now</th><th className="acc-num">Change</th><th>Why</th></tr></thead>
            <tbody>{an.variance.map((v) => <tr key={`${v.employeeNumber}${v.employee}`}><td>{v.employee}</td><td className="acc-num">{v.previousNet}</td><td className="acc-num">{v.net}</td><td className="acc-num">{v.change}</td><td>{v.reason === "NEW_IN_MONTH" ? "New in this month's pay" : v.reason === "NOT_PAID_THIS_MONTH" ? "Not paid this month" : "Pay changed"}</td></tr>)}</tbody></table>}
          {an.notes && <p className="muted">{an.notes}</p>}
          <table className="crm-table"><thead><tr><th>Department (when paid)</th><th className="acc-num">People</th><th className="acc-num">Gross</th><th className="acc-num">Net</th></tr></thead>
            <tbody>{an.departments.map((d) => <tr key={d.department}><td>{d.department}</td><td className="acc-num">{d.people}</td><td className="acc-num">{d.gross}</td><td className="acc-num">{d.net}</td></tr>)}</tbody></table>
        </>}
      </section>}
      <section>
        <h3>Payroll run</h3>
        <p className="muted">Calculating works out pay from the pay setup and approved unpaid leave. It doesn't pay anyone. Provident fund, ESI, professional tax and income tax are calculated only if you switch them on under Statutory payroll, and only from rules with an official source. Anything else is a deduction component you add yourself.</p>
        <div className="acc-form-grid">
          <label>Month<input aria-label="Month" type="month" value={month} onChange={(e) => { setMonth(e.target.value); setSlips(null); }} /></label>
          <button className="btn" type="button" disabled={!!run && run.status === "APPROVED"} onClick={() => act(() => calculatePayRun(month), "Payroll calculated.")}>{run ? "Recalculate" : "Calculate"}</button>
          <button className="btn" type="button" disabled={!run || run.status !== "CALCULATED"} onClick={() => act(() => approvePayRun(month), "Payroll approved.")}>Approve</button>
          <button className="btn" type="button" disabled={!run || run.status !== "APPROVED"} onClick={() => act(() => postPayRun(month), "Posted to accounting.")}>Post to accounting</button>
          <button className="btn" type="button" disabled={!run || !["APPROVED", "POSTED"].includes(run.status)} onClick={bankFile}>Download bank file</button>
          <button className="btn" type="button" disabled={!run} onClick={reconcile}>Reconcile</button>
          <button className="btn" type="button" disabled={!run} onClick={showSlips}>View payslips</button>
        </div>
        {run && <div className="crm-panel" aria-label="Run summary">
          <p><strong>{run.status}</strong> · pay date {run.paymentDate} · {run.employeeCount} people · gross {run.totalGross} · deductions {run.totalDeductions} · net {run.totalNet} {run.currency}</p>
          {run.calculatedBy && <p className="muted">Calculated by {run.calculatedBy}{run.approvedBy ? `, approved by ${run.approvedBy}` : ""}</p>}
          {run.bankMatchAt && <p className="muted">Bank statement last checked by {run.bankMatchBy}: {run.bankMatchedCount} matched, {run.bankNotFoundCount} not found.</p>}
          {run.entryLabel && <p className="muted">Journal {run.entryLabel} dated {run.postedDate}, posted by {run.postedBy}</p>}
          {run.bankFileStatus === "GENERATED_NOT_RELEASED" && <p className="muted">Bank file created for {run.bankFileCount} people, total {run.bankFileTotal}. It has not been sent or released by this system.</p>}
          {(run.status === "APPROVED" || run.status === "POSTED") && <div aria-label="Bank statement check">
            <label className="btn">Check a bank statement (CSV)<input type="file" accept=".csv,text/csv" aria-label="Bank statement" style={{ display: "none" }} onChange={(e) => { checkStatement(e.target.files[0]); e.target.value = ""; }} /></label>
            <span className="muted"> Reports differences only. Nobody is marked as paid.</span>
            {stmt && stmt.month === month && <div>
              <p><strong>{stmt.matched.length} matched</strong> (total {stmt.matchedTotal}), {stmt.notFoundInStatement.length} not found in the statement, {stmt.notInPayroll.length} statement lines not in payroll.</p>
              {(stmt.notes || []).map((n) => <p key={n} className="muted">{n}</p>)}
              {stmt.matched.some((x) => x.how === "AMOUNT_ONLY") && <p className="muted">Matched by amount alone, please check: {stmt.matched.filter((x) => x.how === "AMOUNT_ONLY").map((x) => `${x.employee} (statement row ${x.statementRow}, ${x.amount})`).join("; ")}.</p>}
              {(stmt.lumpSumLines || []).length > 0 && <p role="alert">Statement row {stmt.lumpSumLines.map((x) => x.statementRow).join(", ")} equals the whole run total. If the bank paid everyone from one batch debit, individual payments cannot be matched from this statement.</p>}
              {(stmt.possibleReturnedPayments || []).length > 0 && <p role="alert">Possible returned payments (money in equal to someone's pay): {stmt.possibleReturnedPayments.map((x) => `row ${x.statementRow}, ${x.amount}`).join("; ")}.</p>}
              {stmt.notFoundInStatement.length > 0 && <table className="crm-table"><caption>Not found in the statement</caption><tbody>{stmt.notFoundInStatement.map((x) => <tr key={x.employeeNumber + x.amount}><td>{x.employeeNumber}</td><td>{x.employee}</td><td>{x.amount}</td></tr>)}</tbody></table>}
              {stmt.notInPayroll.length > 0 && <table className="crm-table"><caption>Statement lines not in payroll</caption><tbody>{stmt.notInPayroll.map((x) => <tr key={x.statementRow}><td>row {x.statementRow}</td><td>{x.text}</td><td>{x.amount}</td></tr>)}</tbody></table>}
              {stmt.problems.length > 0 && <p role="alert">{stmt.problems.join(" ")}</p>}
            </div>}
          </div>}
          {run.skipped.length > 0 && <p role="alert">Not included, no pay set up: {run.skipped.map((s) => s.name).join(", ")}</p>}
        </div>}
        {recon && <div className="crm-panel" role="status" aria-label="Reconciliation"><p><strong>{recon.reconciled ? "Reconciled" : "Does not reconcile"}</strong>: payslips net {recon.payslipNet}, run net {recon.runNet}{recon.journalNetPayable != null ? `, journal net payable ${recon.journalNetPayable}` : ", not posted yet"}{recon.bankFileTotal != null ? `, bank file ${recon.bankFileTotal}` : ", no bank file yet"}</p></div>}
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
        <table className="crm-table"><thead><tr><th>Name</th><th>Kind</th><th>Worked out as</th><th>Counts for income tax and professional tax</th><th /></tr></thead>
          <tbody>{comps.map((c) => <tr key={c.id}><td>{c.name}{!c.active && <span className="muted"> (off)</span>}</td><td>{c.kind === "EARNING" ? "Earning" : "Deduction"}</td><td>{c.calc === "FIXED" ? "Fixed" : `${c.percent}% of ${c.calc === "PERCENT_OF_BASIC" ? "basic" : "gross"}`}</td>
            <td>{c.kind === "EARNING" ? <label><input type="checkbox" aria-label={`${c.name} counts for income tax`} checked={c.taxable !== false} onChange={(e) => act(() => savePayComponent(c.id, { taxable: e.target.checked }), "Saved.")} /> Taxable</label> : <span className="muted">n/a</span>}</td>
            <td><button className="btn" type="button" onClick={() => act(() => savePayComponent(c.id, { active: !c.active }), c.active ? "Switched off." : "Switched on.")}>{c.active ? "Switch off" : "Switch on"}</button></td></tr>)}</tbody></table>
      </section>
      <PayCalendarsSection />
      <PayGradesSection components={comps} onChanged={loadSetup} />
      <section>{showOvertime ? <OvertimeRequestsSection admin /> : <button className="btn" type="button" onClick={() => setShowOvertime(true)}>Open per-day overtime requests, policy and statutory rules</button>}</section>
      <section>{showCommission ? <CommissionSection /> : <button className="btn" type="button" onClick={() => setShowCommission(true)}>Open commission plans and statements</button>}</section>
      <section>
        <h3>Pay setup</h3>
        <p className="muted">Pay is never edited. To change someone's pay, add a new version effective from a later month. It can't take effect in a month whose payroll is approved.</p>
        <PayChangesSection refreshKey={history} approvalOn={!!settings?.requirePayChangeApproval} onApplied={() => { if (emp) getPayAssignments(emp).then(setHistory).catch(() => {}); }} />
        <label>Person<select aria-label="Person" value={emp} onChange={(e) => setEmp(e.target.value)}><option value="">Choose…</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select></label>
        {emp && <>
          <form className="crm-panel acc-form-grid" aria-label="New pay version" onSubmit={async (e) => { e.preventDefault(); const items = fixed.filter((c) => c.calc !== "FIXED" ? pa.amounts[c.id] === "on" : pa.amounts[c.id] !== undefined && pa.amounts[c.id] !== "").map((c) => c.calc === "FIXED" ? { componentId: c.id, amount: pa.amounts[c.id] } : { componentId: c.id }); if (await act(() => addPayAssignment(emp, { effectiveMonth: pa.effectiveMonth, monthlyBasic: pa.monthlyBasic, ...(pa.structureId ? { structureId: pa.structureId } : { items }), ...(pa.gradeId ? { gradeId: pa.gradeId } : {}), ...(pa.gradeException ? { gradeException: pa.gradeException } : {}), ...(pa.placementException ? { placementException: pa.placementException } : {}), ...(pa.eligibilityException ? { eligibilityException: pa.eligibilityException } : {}), ...(pa.retroReason ? { retroReason: pa.retroReason } : {}) }), settings?.requirePayChangeApproval || (settings?.requireExceptionApproval !== false && (pa.gradeException || pa.placementException || pa.eligibilityException || pa.retroReason)) ? "Sent for approval." : "Pay saved.")) { setPa({ ...pa, monthlyBasic: "", amounts: {}, structureId: "", gradeException: "" }); getPayAssignments(emp).then((h) => { setHistory([...h]); setPa((p) => ({ ...p, structureId: "", gradeException: "", gradeId: "" })); }); } }}>
            <label>Effective from<input aria-label="Effective from" type="month" value={pa.effectiveMonth} onChange={(e) => setPa({ ...pa, effectiveMonth: e.target.value })} /></label>
            <label>Monthly basic<input required inputMode="decimal" value={pa.monthlyBasic} onChange={(e) => setPa({ ...pa, monthlyBasic: e.target.value })} /></label>
            <label>Salary structure<select aria-label="Salary structure" value={pa.structureId} onChange={(e) => setPa({ ...pa, structureId: e.target.value })}><option value="">None (choose components below)</option>{structures.filter((x) => x.active).map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}</select></label>
            <label>Salary grade<select aria-label="Salary grade" value={pa.gradeId} onChange={(e) => setPa({ ...pa, gradeId: e.target.value })}><option value="">{(() => { const g = grades.find((x) => x.id === history[0]?.gradeId); return g ? `Keep current grade (${g.name})` : "No grade"; })()}</option>{history[0]?.gradeId && <option value="NONE">Take out of grade (reason needed)</option>}{grades.filter((x) => x.active).map((x) => <option key={x.id} value={x.id}>{x.name} ({x.minBasic} to {x.maxBasic})</option>)}</select></label>
            <label>Reason if placed against the placement rule<input aria-label="Reason if placed against the rule" maxLength={300} value={pa.placementException} onChange={(e) => setPa({ ...pa, placementException: e.target.value })} /></label>
            <label>Reason if a component isn't for this grade<input aria-label="Reason if component not eligible" maxLength={300} value={pa.eligibilityException} onChange={(e) => setPa({ ...pa, eligibilityException: e.target.value })} /></label>
            <label>Reason if dated before this month<input aria-label="Reason if back-dated" maxLength={300} value={pa.retroReason} onChange={(e) => setPa({ ...pa, retroReason: e.target.value })} /></label>
            {(pa.gradeId !== "" || !!history[0]?.gradeId) && <label>{pa.gradeId === "NONE" ? "Reason for taking them out of the grade" : "Reason if the basic is outside the grade"}<input aria-label="Reason if outside the grade" maxLength={300} value={pa.gradeException} onChange={(e) => setPa({ ...pa, gradeException: e.target.value })} /></label>}
            {pa.structureId && <p className="muted">The components come from the structure and are copied into this pay version.</p>}
            {!pa.structureId && fixed.map((c) => c.calc === "FIXED"
              ? <label key={c.id}>{c.name} (monthly)<input inputMode="decimal" value={pa.amounts[c.id] || ""} onChange={(e) => setPa({ ...pa, amounts: { ...pa.amounts, [c.id]: e.target.value } })} /></label>
              : <label key={c.id}><input type="checkbox" checked={pa.amounts[c.id] === "on"} onChange={(e) => setPa({ ...pa, amounts: { ...pa.amounts, [c.id]: e.target.checked ? "on" : "" } })} /> {c.name} ({c.percent}% of {c.calc === "PERCENT_OF_BASIC" ? "basic" : "gross"})</label>)}
            <button className="btn" type="submit">Save pay</button>
          </form>
          <table className="crm-table"><thead><tr><th>Effective from</th><th className="acc-num">Basic</th><th>Components</th><th>Grade</th><th>By</th></tr></thead>
            <tbody>{history.map((h) => <tr key={h.id}><td>{h.effectiveFrom}</td><td className="acc-num">{h.monthlyBasic}</td><td>{h.items.length}</td><td>{grades.find((x) => x.id === h.gradeId)?.name || ""}{h.gradeRemoved ? `Taken out of grade: ${h.gradeException}` : h.gradeException ? ` (outside: ${h.gradeException})` : ""}</td><td>{h.createdBy}</td></tr>)}</tbody></table>
          <form className="crm-panel acc-form-grid" aria-label="Bank details" onSubmit={async (e) => { e.preventDefault(); if (await act(() => savePayBank(emp, bk), "Bank details saved.")) setBk({ holderName: "", accountNumber: "", bankCode: "" }); }}>
            <p className="muted">{banks.find((b) => b.employeeId === emp) ? `On file: ${banks.find((b) => b.employeeId === emp).accountMasked}. Saving replaces it.` : "No bank details yet. They are used only to build the bank file."}</p>
            <label>Account holder<input required value={bk.holderName} onChange={(e) => setBk({ ...bk, holderName: e.target.value })} /></label>
            <label>Account number<input required autoComplete="off" value={bk.accountNumber} onChange={(e) => setBk({ ...bk, accountNumber: e.target.value })} /></label>
            <label>Bank or branch code<input required value={bk.bankCode} onChange={(e) => setBk({ ...bk, bankCode: e.target.value })} /></label>
            <button className="btn" type="submit">Save bank details</button>
          </form>
        </>}
      </section>
      <section>
        <h3>Final settlement</h3>
        {!emp ? <p className="muted">Choose a person under Pay setup first.</p> : fnfErr ? <p className="muted" role="status">{fnfErr}</p> : fnf && <div className="crm-panel" aria-label="Final settlement">
          <p className="muted">Salary up to the exit date ({fnf.exitDate}) is paid by the normal payroll run for that month. This adds paid-out leave and recovers any loan or advance balance, once, to the month you choose. Rate: {fnf.rateBasis || "no pay set up"}.</p>
          {fnf.openOffboardingTasks > 0 && <p role="status">Clearance tasks still open: {fnf.openOffboardingTasks}.</p>}
          {fnf.unreturnedAssets > 0 && <p role="status">Company items not yet returned: {fnf.unreturnedAssets}. Recover them before the settlement is final.</p>}
          {fnf.monthsNotYetApproved.length > 0 && <p role="status">Months not yet approved for this person: {fnf.monthsNotYetApproved.join(", ")}.</p>}
          <p>Loan and advance balance to recover: <strong>{fnf.loanOutstanding}</strong></p>
          {fnf.settled && Number(fnf.gratuity) > 0 && <p>Gratuity paid: <strong>{fnf.gratuity}</strong></p>}
          {fnf.settled ? <p role="status">Settled, paid in {fnf.targetMonth}. <button className="btn" type="button" onClick={async () => { if (window.confirm("Undo this settlement? The loans, instalments and leave days come back and its lines are voided.") && await act(() => undoPaySettlement(emp), "Settlement undone.")) getPaySettlement(emp).then(setFnf).catch(() => {}); }}>Undo settlement</button> <button className="btn" type="button" onClick={async () => { try { saveBlob(await downloadSettlementStatement(emp), `Settlement-statement-${fnf.employeeId || emp}.pdf`); } catch (x) { show(errText(x, "Couldn't download the statement."), "error"); } }}>Download statement (PDF)</button>{fnf.waitingForApproval && <> <span role="status">Waiting for a second administrator.</span> <button className="btn" type="button" onClick={() => act(() => approvePaySettlement(emp), "Settlement approved.").then(() => getPaySettlement(emp).then(setFnf).catch(() => {}))}>Approve settlement</button></>}{fnf.acknowledgementOn && !fnf.waitingForApproval && !fnf.acknowledgedAt && <> <button className="btn btn-secondary" type="button" onClick={() => act(() => acknowledgePaySettlement(emp), "Receipt recorded.").then(() => getPaySettlement(emp).then(setFnf).catch(() => {}))}>Record receipt of statement</button></>}{fnf.acknowledgedAt && <> Receipt recorded {String(fnf.acknowledgedAt).slice(0, 10)} by {fnf.acknowledgedBy}{fnf.acknowledgedByEmployee ? " (the employee)" : " (an administrator, for the employee)"}.</>}</p> : <form className="acc-form-grid" aria-label="Settle" onSubmit={async (e) => { e.preventDefault(); try { setFnf(await settlePay(emp, fnfBody())); setFnfPrev(null); } catch (x) { show(errText(x, "Couldn't settle."), "error"); } }}>
            <label>Pay it in<input type="month" required aria-label="Pay it in" value={fnfForm.targetMonth} onChange={(e) => setFnfForm({ ...fnfForm, targetMonth: e.target.value })} /></label>
            {fnf.paidLeave.map((l) => <label key={l.typeId}>Pay out {l.type} days (up to {l.available})<input inputMode="decimal" value={fnfForm.days[l.typeId] || ""} onChange={(e) => setFnfForm({ ...fnfForm, days: { ...fnfForm.days, [l.typeId]: e.target.value } })} /></label>)}
            <label>Notice<select aria-label="Notice" value={fnfForm.noticeKind} onChange={(e) => setFnfForm({ ...fnfForm, noticeKind: e.target.value })}><option value="NONE">No notice pay or recovery</option><option value="PAY">Pay notice in lieu (days typed)</option><option value="RECOVER">Recover notice not served (days typed)</option>{fnf.contractNoticeDays && <option value="PAY_CONTRACT">Pay notice in lieu, days from the contract ({fnf.contractNoticeDays})</option>}{fnf.contractNoticeDays && <option value="RECOVER_CONTRACT">Recover notice not served, days from the contract ({fnf.contractNoticeDays})</option>}</select></label>
            {["PAY", "RECOVER"].includes(fnfForm.noticeKind) && <label>Notice days (at {fnf.dailyRate ?? "the day rate"} a day)<input inputMode="decimal" aria-label="Notice days" value={fnfForm.noticeDays} onChange={(e) => setFnfForm({ ...fnfForm, noticeDays: e.target.value })} /></label>}
            {fnfForm.noticeKind.endsWith("_CONTRACT") && <label>Notice was given on<input type="date" aria-label="Notice given on" value={fnfForm.noticeGivenOn} onChange={(e) => setFnfForm({ ...fnfForm, noticeGivenOn: e.target.value })} /></label>}
            <label>Bonus at exit<input inputMode="decimal" aria-label="Bonus at exit" value={fnfForm.bonus} onChange={(e) => setFnfForm({ ...fnfForm, bonus: e.target.value })} /></label>
            {fnfForm.bonus && <label><input type="checkbox" checked={fnfForm.bonusTaxable} onChange={(e) => setFnfForm({ ...fnfForm, bonusTaxable: e.target.checked })} /> Bonus counts for income tax and professional tax</label>}
            <label>Gratuity<select aria-label="Gratuity" value={fnfForm.gratuityReason} onChange={(e) => setFnfForm({ ...fnfForm, gratuityReason: e.target.value })}><option value="NONE">None</option>{["RESIGNATION", "RETIREMENT", "SUPERANNUATION", "FIXED_TERM", "DEATH", "DISABLEMENT"].map((r) => <option key={r} value={r}>{r.replace("_", " ").toLowerCase()}</option>)}</select></label>
            {fnfForm.gratuityReason !== "NONE" && <p className="muted">Worked from the gratuity rule on file, using basic pay and dearness allowance from the payroll records and the service from the joining date to the exit date. Which part is exempt from tax comes from the dated exemption rule, not from a choice here. It is refused when a rule is missing or the service is too short.</p>}
            <button className="btn btn-secondary" type="button" onClick={async () => { try { setFnfPrev(await previewPaySettlement(emp, fnfBody())); } catch (x) { setFnfPrev(null); show(errText(x, "Couldn't preview."), "error"); } }}>Preview</button>
            <button className="btn" type="submit">Settle</button>
          </form>}
          {!fnf.settled && fnfPrev && <div role="status" aria-label="Settlement preview"><table className="crm-table"><thead><tr><th>Line</th><th>Amount</th><th>Taxed</th><th>Basis</th></tr></thead><tbody>{(fnfPrev.items || []).map((i, k) => <tr key={k}><td>{i.kind === "DEDUCTION" ? "Less: " : ""}{i.name}</td><td>{i.amount}</td><td>{i.taxable ? "Yes" : "No"}</td><td>{i.note}</td></tr>)}</tbody></table>
            <p>Earnings {fnfPrev.totalEarnings}, deductions {fnfPrev.totalDeductions}, net <strong>{fnfPrev.net}</strong>.</p>{(fnfPrev.warnings || []).map((w) => <p key={w} role="alert">{w}</p>)}{fnfPrev.taxNote && <p className="muted">{fnfPrev.taxNote}</p>}{fnfPrev.approvalNote && <p className="muted">{fnfPrev.approvalNote}</p>}</div>}
        </div>}
      </section>
      <section>
        <h3>Arrears</h3>
        <p className="muted">When pay is revised back to a month that is already approved, those months stay as they were. Enter the revised pay and the first month it applies from; payroll works out the net difference for each paid month and adds it to the month you choose as a one-off. Set the revised pay for that month onward as a normal pay version too.</p>
        {emp ? <form className="crm-panel acc-form-grid" aria-label="Arrears" onSubmit={async (e) => { e.preventDefault(); try { setArPrev(await previewPayArrears(emp, arBody())); } catch (x) { show(errText(x, "Couldn't work out arrears."), "error"); } }}>
          <label>Revised from<input type="month" required aria-label="Revised from" value={ar.effectiveFrom} onChange={(e) => setAr({ ...ar, effectiveFrom: e.target.value })} /></label>
          <label>Pay the arrears in<input type="month" required aria-label="Pay the arrears in" value={ar.targetMonth} onChange={(e) => setAr({ ...ar, targetMonth: e.target.value })} /></label>
          <label>Revised monthly basic<input required inputMode="decimal" aria-label="Revised monthly basic" value={ar.monthlyBasic} onChange={(e) => setAr({ ...ar, monthlyBasic: e.target.value })} /></label>
          {fixed.map((c) => c.calc === "FIXED"
            ? <label key={c.id}>{c.name} (revised monthly)<input inputMode="decimal" value={ar.amounts[c.id] || ""} onChange={(e) => setAr({ ...ar, amounts: { ...ar.amounts, [c.id]: e.target.value } })} /></label>
            : <label key={c.id}><input type="checkbox" checked={ar.amounts[c.id] === "on"} onChange={(e) => setAr({ ...ar, amounts: { ...ar.amounts, [c.id]: e.target.checked ? "on" : "" } })} /> {c.name} (revised)</label>)}
          <button className="btn" type="submit">Work out arrears</button>
        </form> : <p className="muted">Choose a person under Pay setup first.</p>}
        {arPrev && <div className="crm-panel" aria-label="Arrears result">
          <table className="crm-table"><thead><tr><th>Month</th><th className="acc-num">Net paid</th><th className="acc-num">Net on revised pay</th><th className="acc-num">Taxable earnings</th><th className="acc-num">Non-taxable earnings</th><th className="acc-num">Deductions</th><th className="acc-num">Difference</th></tr></thead>
            <tbody>{arPrev.months.map((m) => <tr key={m.month}><td>{m.month}</td>{m.skipped ? <td colSpan="6" className="muted">Not included: {m.skipped === "NOT_PAID_THIS_MONTH" ? "no approved payslip" : "not employed"}</td> : <><td className="acc-num">{m.oldNet}</td><td className="acc-num">{m.revisedNet}</td><td className="acc-num">{m.taxableEarnings ?? "–"}</td><td className="acc-num">{m.nonTaxableEarnings ?? "–"}</td><td className="acc-num">{m.deductions ?? "–"}</td><td className="acc-num">{m.difference}</td></>}</tr>)}</tbody></table>
          <p><strong>Total {arPrev.totalNet}</strong></p>
          {arPrev.limits && <p className="muted">{arPrev.limits}</p>}
          {arPrev.applied ? <p role="status">Added to {arPrev.targetMonth}. Recalculate that month to include it.</p>
            : <button className="btn" type="button" onClick={async () => { try { setArPrev(await applyPayArrears(emp, arBody())); loadAdj(); show("Arrears added.", "success"); } catch (x) { show(errText(x, "Couldn't add arrears."), "error"); } }}>Add to {arPrev.targetMonth}</button>}
        </div>}
      </section>
      <section>
        <h3>One-off earnings and deductions</h3>
        <p className="muted">For {month}: bonuses, incentives or recoveries that apply this month only. They are added to or taken from the next calculation. Recalculate after changing them. Once the month is approved they are locked.{cutoff && ` Inputs for ${month} close on ${cutoff}.`}</p>
        {emp ? <form className="crm-panel acc-form-grid" aria-label="New one-off" onSubmit={async (e) => { e.preventDefault(); if (await act(() => addPayAdjustment(emp, { month, kind: af.kind, name: af.name, amount: af.amount, ...(af.kind === "EARNING" ? { category: af.category, taxable: af.taxable } : {}) }), settings?.requireOneOffApproval ? "Added. It counts once another payroll administrator approves it." : "Added. Recalculate to include it.")) { setAf({ kind: "EARNING", name: "", amount: "", category: "OTHER", taxable: true }); loadAdj(); } }}>
          <label>Kind<select value={af.kind} onChange={(e) => setAf({ ...af, kind: e.target.value })}><option value="EARNING">Earning</option><option value="DEDUCTION">Deduction</option></select></label>
          {af.kind === "EARNING" && <label>Type<select value={af.category} onChange={(e) => setAf({ ...af, category: e.target.value })}><option value="OTHER">Other</option><option value="INCENTIVE">Incentive</option><option value="BONUS">Bonus</option><option value="COMMISSION">Commission</option></select></label>}
          <label>Description<input required value={af.name} onChange={(e) => setAf({ ...af, name: e.target.value })} /></label>
          {af.kind === "EARNING" && <label><input type="checkbox" checked={af.taxable} onChange={(e) => setAf({ ...af, taxable: e.target.checked })} /> Counts for income tax and professional tax</label>}
          <label>Amount<input required inputMode="decimal" value={af.amount} onChange={(e) => setAf({ ...af, amount: e.target.value })} /></label>
          <button className="btn" type="submit">Add one-off</button>
        </form> : <p className="muted">Choose a person under Pay setup to add one.</p>}
        {emp && <form className="crm-panel acc-form-grid" aria-label="Overtime" onSubmit={async (e) => { e.preventDefault(); if (await act(() => addPayOvertime(emp, { month, ...ot }), "Overtime added. Recalculate to include it.")) { setOt({ hours: "", multiplier: "1.5" }); loadAdj(); } }}>
          <p className="muted">Overtime for {month}: hours x multiplier x (monthly basic / standard monthly hours). Set the standard hours under settings first.</p>
          <label>Overtime hours<input required inputMode="decimal" value={ot.hours} onChange={(e) => setOt({ ...ot, hours: e.target.value })} /></label>
          <label>Pay multiplier<input required inputMode="decimal" value={ot.multiplier} onChange={(e) => setOt({ ...ot, multiplier: e.target.value })} /></label>
          <button className="btn" type="submit">Add overtime</button>
        </form>}
        <OvertimeFromAttendanceSection month={month} onApproved={loadAdj} />
        <OneOffImport onDone={loadAdj} />
        {adjs.some((a) => a.status === "PENDING" && !a.voided) && <p><button className="btn" type="button" onClick={async () => {
          const ids = adjs.filter((a) => a.status === "PENDING" && !a.voided).map((a) => a.id);
          try { const r = await approvePayAdjustments(ids); show(`${r.approved} approved${r.skipped.length ? `, ${r.skipped.length} skipped: ${r.skipped.slice(0, 3).map((k) => k.reason).join(" | ")}` : ""}. Recalculate to include them.`, r.skipped.length ? "error" : "success"); loadAdj(); }
          catch (x) { show(errText(x, "Couldn't approve them."), "error"); }
        }}>Approve all waiting ({adjs.filter((a) => a.status === "PENDING" && !a.voided).length}) shown for {month}</button> <span className="muted">Only the ones listed here are approved. Ones you added yourself are skipped.</span></p>}
        <table className="crm-table"><thead><tr><th>Person</th><th>Description</th><th>Kind</th><th className="acc-num">Amount</th><th>Status</th><th /></tr></thead>
          <tbody>{adjs.map((a) => { const who = people.find((p) => p.id === a.employeeId); return <tr key={a.id}><td>{who ? `${who.firstName} ${who.lastName}` : a.employeeId}</td><td>{a.name}{a.voided && <span className="muted"> (voided)</span>}{a.createdBy && a.status === "PENDING" && !a.voided && <span className="muted"> added by {a.createdBy}{a.note ? `: ${a.note}` : ""}</span>}</td><td>{a.kind === "EARNING" ? `Earning${a.category && a.category !== "OTHER" ? `, ${a.category.toLowerCase()}` : ""}${a.taxable === false ? ", not taxable" : ""}` : "Deduction"}</td><td className="acc-num">{a.amount}</td>
            <td>{a.status === "PENDING" && !a.voided ? "Waiting for approval" : a.status === "REJECTED" ? `Rejected${a.decisionNote ? `: ${a.decisionNote}` : ""}` : ""}</td>
            <td>{a.status === "PENDING" && !a.voided && <><button className="btn" type="button" aria-label={`Approve ${a.name}`} onClick={async () => { if (await act(() => approvePayAdjustment(a.id), "Approved. Recalculate to include it.")) loadAdj(); }}>Approve</button> <button className="btn" type="button" aria-label={`Reject ${a.name}`} onClick={async () => { const reason = window.prompt("Why is this being rejected?"); if (reason && reason.trim() && await act(() => rejectPayAdjustment(a.id, reason.trim()), "Rejected.")) loadAdj(); }}>Reject</button> </>}
              {!a.voided && a.status !== "REJECTED" && <button className="btn" type="button" aria-label={a.voidRequestedBy ? `Confirm void ${a.name}` : undefined} onClick={async () => { if (await act(() => voidPayAdjustment(a.id), a.voidRequestedBy ? "Voided. Recalculate to take it out." : "Void requested. A second payroll administrator must confirm it, or the pay stays.")) loadAdj(); }}>{a.voidRequestedBy ? "Confirm void" : "Void"}</button>}
              {!a.voided && a.voidRequestedBy && <> <span className="muted">void requested by {a.voidRequestedBy}</span> <button className="btn" type="button" aria-label={`Cancel void request ${a.name}`} onClick={async () => { if (await act(() => cancelVoidRequest(a.id), "Void request withdrawn.")) loadAdj(); }}>Withdraw request</button></>}</td></tr>; })}</tbody></table>
      </section>
      <section>
        <h3>Expense claims waiting</h3>
        <p className="muted">Approved claims are paid in full with the pay of the month you choose, and aren't part of gross for percentage deductions. You can't decide your own claim.</p>
        <label>Pay approved claims in<input type="month" aria-label="Pay claims in" value={claimMonth} onChange={(e) => setClaimMonth(e.target.value)} /></label>
        {pending.length === 0 ? <p className="muted">No claims waiting.</p> : <table className="crm-table"><thead><tr><th>Person</th><th>Date</th><th>Category</th><th className="acc-num">Amount</th><th /></tr></thead>
          <tbody>{pending.map((c) => { const who = people.find((p) => p.id === c.employeeId); return <tr key={c.id}><td>{who ? `${who.firstName} ${who.lastName}` : c.employeeId}</td><td>{c.expenseDate}</td><td>{c.category}: {c.description}{(c.receipts || []).map((r) => <button key={r.id} className="btn" type="button" onClick={async () => { try { saveBlob(await downloadPayClaimReceipt(c.id, r.id), r.name); } catch (x) { show(errText(x, "Couldn't open the receipt."), "error"); } }}>{r.name}</button>)}</td><td className="acc-num">{c.amount}</td>
            <td><button className="btn" type="button" onClick={async () => { try { await approvePayClaim(c.id, claimMonth); show("Approved. Recalculate that month to include it.", "success"); loadClaims(); loadAdj(); } catch (x) { show(errText(x, "Couldn't approve."), "error"); } }}>Approve</button>{" "}
              <button className="btn" type="button" onClick={async () => { const reason = window.prompt("Why is it being rejected?"); if (!reason) return; try { await rejectPayClaim(c.id, reason); loadClaims(); } catch (x) { show(errText(x, "Couldn't reject."), "error"); } }}>Reject</button></td></tr>; })}</tbody></table>}
        <h4>Claim categories</h4>
        <p className="muted">With at least one active category, claims must use one. Limits are checked when a claim is submitted and again when it is approved, against the limit in force then. Mark a category taxable only if your tax adviser says that reimbursement counts as income. A category that needs a receipt can't be approved until one is attached.</p>
        {claimCats.length > 0 && <table className="crm-table"><thead><tr><th>Name</th><th className="acc-num">Per claim</th><th className="acc-num">Per month</th><th>Taxable</th><th>Receipt</th><th /></tr></thead>
          <tbody>{claimCats.map((k) => <tr key={k.id}><td>{k.name}{k.active ? "" : " (off)"}</td><td className="acc-num">{k.perClaimLimit || "none"}</td><td className="acc-num">{k.monthlyLimit || "none"}</td><td>{k.taxable ? "Yes" : "No"}</td><td>{k.receiptRequired ? "Required" : "Optional"}</td>
            <td><button className="btn" type="button" onClick={() => setKf({ id: k.id, name: k.name, perClaimLimit: k.perClaimLimit || "", monthlyLimit: k.monthlyLimit || "", taxable: !!k.taxable, receiptRequired: !!k.receiptRequired })}>Edit</button>{" "}<button className="btn" type="button" onClick={async () => { try { await editPayClaimCategory(k.id, { active: !k.active }); loadClaimCats(); } catch (x) { show(errText(x, "Couldn't change the category."), "error"); } }}>{k.active ? "Turn off" : "Turn on"}</button></td></tr>)}</tbody></table>}
        <form className="acc-form-grid" aria-label="New claim category" onSubmit={async (e) => { e.preventDefault(); try { if (kf.id) await editPayClaimCategory(kf.id, { name: kf.name, perClaimLimit: kf.perClaimLimit, monthlyLimit: kf.monthlyLimit, taxable: kf.taxable, receiptRequired: kf.receiptRequired }); else await addPayClaimCategory({ name: kf.name, ...(kf.perClaimLimit ? { perClaimLimit: kf.perClaimLimit } : {}), ...(kf.monthlyLimit ? { monthlyLimit: kf.monthlyLimit } : {}), taxable: kf.taxable, receiptRequired: kf.receiptRequired }); setKf({ id: null, name: "", perClaimLimit: "", monthlyLimit: "", taxable: false, receiptRequired: false }); show(kf.id ? "Category saved." : "Category added.", "success"); loadClaimCats(); } catch (x) { show(errText(x, "Couldn't add the category."), "error"); } }}>
          <label>Category name<input required maxLength={40} value={kf.name} onChange={(e) => setKf({ ...kf, name: e.target.value })} /></label>
          <label>Limit per claim<input inputMode="decimal" value={kf.perClaimLimit} onChange={(e) => setKf({ ...kf, perClaimLimit: e.target.value })} /></label>
          <label>Limit per person per month<input inputMode="decimal" value={kf.monthlyLimit} onChange={(e) => setKf({ ...kf, monthlyLimit: e.target.value })} /></label>
          <label><input type="checkbox" checked={kf.taxable} onChange={(e) => setKf({ ...kf, taxable: e.target.checked })} /> Counts as taxable income</label>
          <label><input type="checkbox" checked={kf.receiptRequired} onChange={(e) => setKf({ ...kf, receiptRequired: e.target.checked })} /> Receipt required</label>
          <button className="btn" type="submit">{kf.id ? "Save category" : "Add category"}</button>{kf.id && <button className="btn" type="button" onClick={() => setKf({ id: null, name: "", perClaimLimit: "", monthlyLimit: "", taxable: false, receiptRequired: false })}>Cancel edit</button>}
        </form>
      </section>
      <section>
        <h3>Loans and advances</h3>
        <p className="muted">Recovered in monthly instalments and shown on payslips as a deduction. With no interest rate the instalments are equal; with one (loans only) they are fixed on the reducing balance and the interest goes to the interest income account. The last instalment absorbs any rounding. "Record payout" only writes the entry in the books and nothing here pays anyone. Don't use it if the payout was already entered by hand in accounting, or it will be counted twice.</p>
        {emp ? <form className="crm-panel acc-form-grid" aria-label="New loan" onSubmit={async (e) => { e.preventDefault(); if (await act(() => addPayLoan(emp, lf.kind === "LOAN" ? lf : { ...lf, annualRatePercent: undefined }), "Recorded. Recalculate payroll to include it.")) setLf({ ...lf, principal: "" }); }}>
          <label>Kind<select aria-label="Loan kind" value={lf.kind} onChange={(e) => setLf({ ...lf, kind: e.target.value })}><option value="ADVANCE">Salary advance</option><option value="LOAN">Loan</option></select></label>
          <label>Amount lent<input required inputMode="decimal" value={lf.principal} onChange={(e) => setLf({ ...lf, principal: e.target.value })} /></label>
          <label>Instalments<input required inputMode="numeric" value={lf.instalments} onChange={(e) => setLf({ ...lf, instalments: e.target.value })} /></label>
          {lf.kind === "LOAN" && <label>Yearly interest % (blank = none)<input inputMode="decimal" value={lf.annualRatePercent || ""} onChange={(e) => setLf({ ...lf, annualRatePercent: e.target.value })} /></label>}
          <label>First deduction in<input type="month" required value={lf.firstMonth} onChange={(e) => setLf({ ...lf, firstMonth: e.target.value })} /></label>
          <button className="btn" type="submit">Record loan</button>
        </form> : <p className="muted">Choose a person under Pay setup to record one.</p>}
        <p className="acc-form-grid"><label>Payout from account<select aria-label="Payout account" value={payout.accountId} onChange={(e) => setPayout({ ...payout, accountId: e.target.value })}><option value="">Choose a bank or cash account</option>{accts.filter((a) => a.rootType === "ASSET" && !a.group && a.active && a.id !== settings?.loanRecoveryAccountId).map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}</select></label>
          <label>Payout date<input type="date" aria-label="Payout date" value={payout.date} onChange={(e) => setPayout({ ...payout, date: e.target.value })} /></label></p>
        <table className="crm-table"><thead><tr><th>Person</th><th>Kind</th><th className="acc-num">Amount</th><th className="acc-num">Repaid</th><th className="acc-num">Outstanding</th><th>Status</th><th /></tr></thead>
          <tbody>{loans.map((l) => { const who = people.find((p) => p.id === l.employeeId); const next = l.instalments.find((i) => i.status === "PENDING"); return <tr key={l.id}><td>{who ? `${who.firstName} ${who.lastName}` : l.employeeId}</td><td>{l.kind === "ADVANCE" ? "Advance" : "Loan"}{Number(l.annualRatePercent) > 0 ? `, ${l.annualRatePercent}% a year` : ""}</td><td className="acc-num">{l.principal}</td><td className="acc-num">{l.repaid}</td><td className="acc-num">{l.outstanding}</td><td>{l.status}</td>
            <td>{l.status !== "CANCELLED" && !l.payoutEntryId && <button className="btn" type="button" aria-label={`Record payout of ${l.kind === "ADVANCE" ? "advance" : "loan"} ${l.id}`} disabled={!payout.accountId} onClick={() => act(() => recordPayLoanPayout(l.id, payout), "Payout recorded in the books.")}>Record payout</button>}{l.payoutEntryId && <span className="muted"> Paid out {l.payoutDate} </span>}
              {l.status === "ACTIVE" && <><button className="btn" type="button" disabled={!next} onClick={() => act(() => deferPayInstalment(next.id), "Next instalment deferred.")}>Defer next</button> <button className="btn" type="button" onClick={() => act(() => cancelPayLoan(l.id), "Cancelled. Instalments not yet deducted are dropped.")}>Cancel</button></>}</td></tr>; })}</tbody></table>
      </section>
      <section>
        <h3>Tax declarations waiting</h3>
        {decls.length === 0 ? <p className="muted">None waiting. Declarations are recorded and verified here; payroll doesn't use them in any calculation yet.</p> : <table className="crm-table"><thead><tr><th>Person</th><th>Year</th><th>Category</th><th className="acc-num">Declared</th><th /></tr></thead>
          <tbody>{decls.map((d) => { const who = people.find((p) => p.id === d.employeeId); return <tr key={d.id}><td>{who ? `${who.firstName} ${who.lastName}` : d.employeeId}</td><td>{d.yearLabel}</td><td>{d.category}</td><td className="acc-num">{d.declaredAmount}</td>
            <td><button className="btn" type="button" onClick={async () => { try { await verifyPayDeclaration(d.id, {}); loadDecls(); } catch (x) { show(errText(x, "Couldn't verify."), "error"); } }}>Verify</button>{" "}
              <button className="btn" type="button" onClick={async () => { const n = window.prompt("Why is it being rejected?"); if (!n) return; try { await rejectPayDeclaration(d.id, n); loadDecls(); } catch (x) { show(errText(x, "Couldn't reject."), "error"); } }}>Reject</button></td></tr>; })}</tbody></table>}
      </section>
      <section>
        <h3>Statutory rules on file</h3>
        <p className="muted">Rates, ceilings and similar numbers are held as data with the official source they were checked against and the date they were checked. Nothing here is built in or assumed: a calculation that needs a rule refuses to run until one is on file. Rules are never edited; add one effective from a later month.</p>
        <form className="crm-panel acc-form-grid" aria-label="New rule" onSubmit={async (e) => { e.preventDefault(); const parameters = {}; for (const line of rf.params.split("\n")) { const [k, v] = line.split("="); if (k && v !== undefined) parameters[k.trim()] = v.trim(); } if (await act(() => addStatutoryRule({ ...rf, parameters }), "Rule saved.")) setRf({ kind: "", jurisdiction: "", effectiveFrom: "", effectiveTo: "", sourceTitle: "", sourceUrl: "", verifiedOn: "", params: "" }); }}>
          <label>Kind<input required placeholder="e.g. EPF_RATE, PT, TDS_SLABS" value={rf.kind} onChange={(e) => setRf({ ...rf, kind: e.target.value })} /></label>
          <label>Jurisdiction<input required placeholder="IN" value={rf.jurisdiction} onChange={(e) => setRf({ ...rf, jurisdiction: e.target.value })} /></label>
          <label>Effective from<input type="month" required aria-label="Rule effective from" value={rf.effectiveFrom} onChange={(e) => setRf({ ...rf, effectiveFrom: e.target.value })} /></label>
          <label>Last month it applies (leave empty while in force)<input type="month" aria-label="Rule last month" value={rf.effectiveTo} onChange={(e) => setRf({ ...rf, effectiveTo: e.target.value })} /></label>
          <label>Official source title<input required value={rf.sourceTitle} onChange={(e) => setRf({ ...rf, sourceTitle: e.target.value })} /></label>
          <label>Official source link<input type="url" required value={rf.sourceUrl} onChange={(e) => setRf({ ...rf, sourceUrl: e.target.value })} /></label>
          <label>Checked on<input type="date" required value={rf.verifiedOn} onChange={(e) => setRf({ ...rf, verifiedOn: e.target.value })} /></label>
          <label>Parameters, one per line as name=value<textarea required rows={3} value={rf.params} onChange={(e) => setRf({ ...rf, params: e.target.value })} /></label>
          <button className="btn" type="submit">Save rule</button>
        </form>
        {rules.length === 0 ? <p className="muted">No rules on file.</p> : <table className="crm-table"><thead><tr><th>Kind</th><th>Where</th><th>From</th><th>Last month</th><th>Parameters</th><th>Source</th><th>Checked</th></tr></thead>
          <tbody>{rules.map((r) => <tr key={r.id}><td>{r.kind}</td><td>{r.jurisdiction}</td><td>{r.effectiveFrom}</td><td>{r.effectiveTo || "open"}</td><td>{Object.entries(r.parameters).map(([k, v]) => `${k}=${v}`).join(", ")}</td><td><a href={r.sourceUrl} target="_blank" rel="noreferrer">{r.sourceTitle}</a></td><td>{r.verifiedOn} by {r.verifiedBy}</td></tr>)}</tbody></table>}
      </section>
      <section><button className="btn btn-secondary" type="button" aria-expanded={showStat} onClick={() => setShowStat((v) => !v)}>{showStat ? "Hide statutory payroll" : "Statutory payroll (EPF, ESI, tax, bonus, gratuity)"}</button></section>
      {showStat && <StatutorySection />}
      <section><button className="btn btn-secondary" type="button" aria-expanded={showComp} onClick={() => setShowComp((v) => !v)}>{showComp ? "Hide loan changes, file exports, bonus surplus and declaration rules" : "Loan changes, file exports, bonus surplus and declaration rules"}</button></section>
      {showComp && <PayrollCompliance />}
      <section>
        <h3>Settings and access</h3>
        {settings && <form className="crm-panel acc-form-grid" aria-label="Payroll settings" onSubmit={(e) => { e.preventDefault(); act(() => savePaySettings({ currency }), "Settings saved."); }}>
          <label>Currency<input value={currency} onChange={(e) => setCurrency(e.target.value)} maxLength={3} /></label>
          <button className="btn" type="submit">Save currency</button>
          {[["expenseAccountId", "Salary expense account", "EXPENSE"], ["netPayableAccountId", "Net pay payable account", "LIABILITY"], ["deductionsPayableAccountId", "Deductions payable account", "LIABILITY"], ["loanRecoveryAccountId", "Loan recovery account", "ASSET"], ["loanInterestAccountId", "Loan interest income account", "INCOME"]].map(([k, label, type]) => (
            <label key={k}>{label}<select aria-label={label} value={settings[k] || ""} onChange={(e) => act(() => savePaySettings({ [k]: e.target.value }), "Settings saved.")}><option value="">Not set</option>{accts.filter((a) => a.rootType === type && !a.group && a.active).map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}</select></label>
          ))}
          <label>Pay day (0 = last day of the month)<input inputMode="numeric" value={cal.payDay} onChange={(e) => setCal({ ...cal, payDay: e.target.value })} /></label>
          <label><input type="checkbox" checked={cal.paidInNextMonth} onChange={(e) => setCal({ ...cal, paidInNextMonth: e.target.checked })} /> Salary is paid in the month after the pay month</label>
          <label>Standard hours in a month (for overtime)<input inputMode="decimal" value={cal.standardMonthlyHours} onChange={(e) => setCal({ ...cal, standardMonthlyHours: e.target.value })} /></label>
          <label>Input cut-off day (0 = none)<input inputMode="numeric" value={cal.inputCutoffDay} onChange={(e) => setCal({ ...cal, inputCutoffDay: e.target.value })} /></label>
          <p className="muted">After this day (in the pay month, or the month after when pay is in the next month) only a workspace administrator can add or change one-offs, overtime and their approvals for that month.</p>
          <button className="btn" type="button" onClick={() => act(() => savePaySettings({ payDay: cal.payDay, paidInNextMonth: cal.paidInNextMonth, standardMonthlyHours: cal.standardMonthlyHours, inputCutoffDay: cal.inputCutoffDay }), "Calendar saved.")}>Save calendar</button>
          <label><input type="checkbox" checked={settings.requireExceptionApproval !== false} onChange={(e) => act(() => savePaySettings({ requireExceptionApproval: e.target.checked }), "Settings saved.")} /> Exceptions and back-dated pay need a second payroll administrator's approval</label>
          <label><input type="checkbox" checked={!!settings.requirePayChangeApproval} onChange={(e) => act(() => savePaySettings({ requirePayChangeApproval: e.target.checked }), "Settings saved.")} /> Pay changes need a second payroll administrator's approval</label>
          <BankLayoutEditor key={JSON.stringify(settings.bankLayout || null)} settings={settings} onSave={(bankLayout) => act(() => savePaySettings({ bankLayout }), bankLayout ? "Bank file layout saved." : "Bank file layout reset.")} />
          <label><input type="checkbox" checked={!!settings.benefitsInPayroll} onChange={(e) => act(() => savePaySettings({ benefitsInPayroll: e.target.checked }), "Settings saved.")} /> Charge benefit plan enrolments on payslips (employee share deducted, employer share booked as cost; a whole month is charged for any month the enrolment covers)</label>
          <label><input type="checkbox" checked={!!settings.requireOneOffApproval} onChange={(e) => act(() => savePaySettings({ requireOneOffApproval: e.target.checked }), "Settings saved.")} /> One-off earnings and deductions need a second payroll administrator's approval</label>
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
