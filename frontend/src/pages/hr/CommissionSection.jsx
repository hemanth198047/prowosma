import { useCallback, useEffect, useState } from "react";
import { addSalesCredit, calculateCommission, commissionAction, getCommissionPlans, getCommissionStatement, getCommissionStatements, getHrDepartments, getHrDesignations, listEmployees, getSalesCredits, saveCommissionPlan, searchCommissionInvoices, voidSalesCredit } from "../../api/hr";

const say = (x, fallback) => x?.response?.data?.message || fallback;
const list = (r) => (Array.isArray(r) ? r : []);
const lastMonth = () => { const n = new Date(); const y = n.getMonth() === 0 ? n.getFullYear() - 1 : n.getFullYear(); const m = n.getMonth() === 0 ? 12 : n.getMonth(); return `${y}-${String(m).padStart(2, "0")}`; };
const blankPlan = { designationIds: [], departmentIds: [], productTags: "", name: "", tierMode: "MARGINAL", payoutPeriod: "MONTHLY", taxable: "", effectiveFrom: "", threshold: "", target: "", acceleratorPercent: "", tiers: [{ from: "0", ratePercent: "" }] };

/** Commission plans, who gets credit for each sale, and monthly or quarterly statements that a manager approves before anything is paid. */
export default function CommissionSection() {
  const [plans, setPlans] = useState([]);
  const [credits, setCredits] = useState([]);
  const [statements, setStatements] = useState([]);
  const [people, setPeople] = useState([]);
  const [invoices, setInvoices] = useState([]);
  const [p, setP] = useState(blankPlan);
  const [c, setC] = useState({ invoiceId: "", employeeId: "", splitPercent: "100", lineIndex: "", productTag: "" });
  const [calc, setCalc] = useState({ planId: "", employeeId: "", period: lastMonth() });
  const [reason, setReason] = useState("");
  const [departments, setDepartments] = useState([]);
  const [designations, setDesignations] = useState([]);
  const [find, setFind] = useState("");
  const [open, setOpen] = useState(null);
  const [endMonth, setEndMonth] = useState({});
  const [error, setError] = useState("");
  const [ok, setOk] = useState("");

  const load = useCallback(async () => {
    try { setPlans(list(await getCommissionPlans())); } catch { setPlans([]); }
    try { setCredits(list(await getSalesCredits())); } catch { setCredits([]); }
    try { setStatements(list(await getCommissionStatements())); } catch { setStatements([]); }
    try { const e = await listEmployees({ size: 100, q: find || undefined }); setPeople(list(e?.items || e)); } catch { setPeople([]); }
    try { setDepartments(list(await getHrDepartments())); } catch { setDepartments([]); }
    try { setDesignations(list(await getHrDesignations())); } catch { setDesignations([]); }
    try { setInvoices(list(await searchCommissionInvoices(""))); } catch { setInvoices([]); }
  }, [find]);
  useEffect(() => { load(); }, [load]);

  async function run(fn, done) {
    setError(""); setOk("");
    try { await fn(); setOk(done); await load(); return true; } catch (x) { setError(say(x, "That didn't work.")); return false; }
  }
  const setTier = (i, k, v) => setP({ ...p, tiers: p.tiers.map((t, j) => (j === i ? { ...t, [k]: v } : t)) });
  async function addPlan(e) {
    e.preventDefault();
    const body = { name: p.name, tierMode: p.tierMode, payoutPeriod: p.payoutPeriod, taxable: p.taxable, effectiveFrom: p.effectiveFrom, tiers: p.tiers, threshold: p.threshold || "0" };
    if (p.designationIds.length) body.designationIds = p.designationIds;
    if (p.departmentIds.length) body.departmentIds = p.departmentIds;
    if (p.productTags.trim()) body.productTags = p.productTags.split(",").map((t) => t.trim()).filter(Boolean);
    if (p.target) { body.target = p.target; if (p.acceleratorPercent) body.acceleratorPercent = p.acceleratorPercent; }
    if (await run(() => saveCommissionPlan(null, body), "Plan added.")) setP(blankPlan);
  }
  async function addCredit(e) {
    e.preventDefault();
    const body = { invoiceId: c.invoiceId, employeeId: c.employeeId, splitPercent: c.splitPercent };
    if (c.lineIndex !== "") body.lineIndex = Number(c.lineIndex) - 1;   // people count lines from 1
    if (c.productTag) body.productTag = c.productTag;
    await run(() => addSalesCredit(body), "Credit recorded.");
  }

  return (
    <section className="card" aria-label="Commission">
      <h3>Commission</h3>
      <p className="muted">Commission is worked out on money actually collected, before tax, minus credit notes. A manager approves each statement; nothing is paid until then. The company decides whether commission is taxable: it is never assumed.</p>
      {error && <p role="alert" className="error">{error}</p>}
      {ok && <p role="status" className="ok">{ok}</p>}

      <label>Find a person <input aria-label="Find a person" value={find} onChange={(e) => setFind(e.target.value)} /></label>
      <h4>Plans</h4>
      <table className="table"><thead><tr><th>Plan</th><th>Tiers</th><th>Payout</th><th>Taxable</th><th>From</th><th /></tr></thead><tbody>
        {plans.map((x) => <tr key={x.id}><td>{x.name}{(x.productTags || []).length ? ` [${x.productTags.join(", ")}]` : ""}</td><td>{x.tierMode} {(x.tiers || []).map((t) => `${t.from}+ ${t.ratePercent}%`).join(", ")}</td><td>{x.payoutPeriod}</td><td>{x.taxable ? "Yes" : "No"}</td><td>{x.effectiveFrom}</td>
          <td>{x.used ? <><input aria-label={`Last month of ${x.name}`} placeholder="Last month yyyy-mm" value={endMonth[x.id] || ""} onChange={(e) => setEndMonth({ ...endMonth, [x.id]: e.target.value })} /><button className="btn" type="button" aria-label={`Close plan ${x.name}`} onClick={() => run(() => saveCommissionPlan(x.id, { effectiveTo: endMonth[x.id] }), "Plan closed.")}>Close</button></> : null}{x.active && <button className="btn" type="button" aria-label={`Switch off plan ${x.name}`} onClick={() => run(() => saveCommissionPlan(x.id, { active: false }), "Plan switched off.")}>Switch off</button>}</td></tr>)}
        {plans.length === 0 && <tr><td colSpan={6}>No commission plans yet.</td></tr>}
      </tbody></table>
      <form onSubmit={addPlan} aria-label="New commission plan">
        <select aria-label="Roles this plan covers" multiple value={p.designationIds} onChange={(e) => setP({ ...p, designationIds: Array.from(e.target.selectedOptions, (o) => o.value) })}>{designations.map((d) => <option key={d.id} value={d.id}>{d.title}</option>)}</select>
        <select aria-label="Teams this plan covers" multiple value={p.departmentIds} onChange={(e) => setP({ ...p, departmentIds: Array.from(e.target.selectedOptions, (o) => o.value) })}>{departments.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select>
        <input aria-label="Product tags (comma separated, blank = all)" placeholder="Products, comma separated" value={p.productTags} onChange={(e) => setP({ ...p, productTags: e.target.value })} />
        <input aria-label="Plan name" placeholder="Plan name" value={p.name} onChange={(e) => setP({ ...p, name: e.target.value })} required />
        <select aria-label="Tier mode" value={p.tierMode} onChange={(e) => setP({ ...p, tierMode: e.target.value })}><option value="MARGINAL">Each band at its own rate</option><option value="WHOLE">Whole amount at the band reached</option></select>
        <select aria-label="Payout period" value={p.payoutPeriod} onChange={(e) => setP({ ...p, payoutPeriod: e.target.value })}><option value="MONTHLY">Monthly</option><option value="QUARTERLY">Quarterly</option></select>
        <select aria-label="Is commission taxable" value={p.taxable} onChange={(e) => setP({ ...p, taxable: e.target.value })} required><option value="">Taxable? (choose)</option><option value="true">Taxable</option><option value="false">Not taxable</option></select>
        <input aria-label="First month" placeholder="First month yyyy-mm" value={p.effectiveFrom} onChange={(e) => setP({ ...p, effectiveFrom: e.target.value })} required />
        <input aria-label="Threshold" placeholder="Threshold" value={p.threshold} onChange={(e) => setP({ ...p, threshold: e.target.value })} />
        <input aria-label="Target" placeholder="Target" value={p.target} onChange={(e) => setP({ ...p, target: e.target.value })} />
        <input aria-label="Accelerator percent" placeholder="Accelerator %" value={p.acceleratorPercent} onChange={(e) => setP({ ...p, acceleratorPercent: e.target.value })} />
        {p.tiers.map((t, i) => <span key={i}><input aria-label={`Tier ${i + 1} starts at`} value={t.from} onChange={(e) => setTier(i, "from", e.target.value)} /><input aria-label={`Tier ${i + 1} rate percent`} placeholder="Rate %" value={t.ratePercent} onChange={(e) => setTier(i, "ratePercent", e.target.value)} required /></span>)}
        <button className="btn" type="button" onClick={() => setP({ ...p, tiers: [...p.tiers, { from: "", ratePercent: "" }] })}>Add tier</button>
        <button className="btn primary" type="submit">Add plan</button>
      </form>

      <h4>Who gets credit for a sale</h4>
      <table className="table"><thead><tr><th>Invoice</th><th>Person</th><th>Share</th><th /></tr></thead><tbody>
        {credits.map((x) => <tr key={x.id}><td>{x.invoiceLabel}{x.lineIndex != null ? ` (line ${x.lineIndex + 1})` : ""}</td><td>{x.employeeName}</td><td>{x.splitPercent}%</td><td><button className="btn" type="button" aria-label={`Remove credit ${x.invoiceLabel} ${x.employeeName}`} onClick={() => run(() => voidSalesCredit(x.id), "Credit removed.")}>Remove</button></td></tr>)}
        {credits.length === 0 && <tr><td colSpan={4}>No sales credited yet.</td></tr>}
      </tbody></table>
      <form onSubmit={addCredit} aria-label="Credit a sale">
        <select aria-label="Invoice" value={c.invoiceId} onChange={(e) => setC({ ...c, invoiceId: e.target.value })} required><option value="">Invoice</option>{invoices.map((i) => <option key={i.id} value={i.id}>{i.label} {i.partyName}</option>)}</select>
        <select aria-label="Credited person" value={c.employeeId} onChange={(e) => setC({ ...c, employeeId: e.target.value })} required><option value="">Person</option>{people.map((e) => <option key={e.id} value={e.id}>{e.firstName} {e.lastName}</option>)}</select>
        <input aria-label="Split percent" value={c.splitPercent} onChange={(e) => setC({ ...c, splitPercent: e.target.value })} />
        <input aria-label="Invoice line number (blank for whole invoice)" placeholder="Line (blank = all)" value={c.lineIndex} onChange={(e) => setC({ ...c, lineIndex: e.target.value })} />
        <input aria-label="Product tag" placeholder="Product tag" value={c.productTag} onChange={(e) => setC({ ...c, productTag: e.target.value })} />
        <button className="btn primary" type="submit">Credit sale</button>
      </form>

      <h4>Statements</h4>
      <form aria-label="Work out commission" onSubmit={(e) => { e.preventDefault(); run(() => calculateCommission(calc), "Statement prepared."); }}>
        <select aria-label="Plan to use" value={calc.planId} onChange={(e) => setCalc({ ...calc, planId: e.target.value })} required><option value="">Plan</option>{plans.filter((x) => x.active).map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}</select>
        <select aria-label="Person to calculate for" value={calc.employeeId} onChange={(e) => setCalc({ ...calc, employeeId: e.target.value })} required><option value="">Person</option>{people.map((e) => <option key={e.id} value={e.id}>{e.firstName} {e.lastName}</option>)}</select>
        <input aria-label="Period" value={calc.period} onChange={(e) => setCalc({ ...calc, period: e.target.value })} />
        <button className="btn primary" type="submit">Work out commission</button>
      </form>
      <input aria-label="Reason for reversal" placeholder="Reason (needed to reverse)" value={reason} onChange={(e) => setReason(e.target.value)} />
      <table className="table"><thead><tr><th>Person</th><th>Plan</th><th>Period</th><th>Net sales</th><th>Commission</th><th>Status</th><th /></tr></thead><tbody>
        {statements.map((s) => <tr key={s.id}><td><button className="btn" type="button" aria-label={`Show workings ${s.employeeName} ${s.period}`} onClick={async () => { try { setOpen(open?.id === s.id ? null : await getCommissionStatement(s.id)); } catch (x) { setError(say(x, "Could not load it.")); } }}>{s.employeeName}</button></td><td>{s.planName}</td><td>{s.period}</td><td>{s.netSales}</td><td>{s.commission}</td>
          <td>{s.status}{s.payoutError ? ` - ${s.payoutError}` : ""}{s.payoutMonth ? ` (paid in ${s.payoutMonth})` : ""}</td>
          <td>
            {s.status === "DRAFT" && <><button className="btn" type="button" aria-label={`Send for approval ${s.employeeName} ${s.period}`} onClick={() => run(() => commissionAction(s.id, "submit"), "Sent to the manager.")}>Send for approval</button>{" "}<button className="btn" type="button" aria-label={`Discard statement ${s.employeeName} ${s.period}`} onClick={() => run(() => commissionAction(s.id, "cancel"), "Statement discarded.")}>Discard</button></>}
            {s.status === "PENDING_APPROVAL" && <button className="btn" type="button" aria-label={`Withdraw statement ${s.employeeName} ${s.period}`} onClick={() => run(() => commissionAction(s.id, "cancel"), "Withdrawn.")}>Withdraw</button>}
            {s.status === "APPROVED" && s.payoutError && <button className="btn" type="button" aria-label={`Retry payout ${s.employeeName} ${s.period}`} onClick={() => run(() => commissionAction(s.id, "retry-payout"), "Payout retried.")}>Retry payout</button>}
            {s.status === "APPROVED" && <button className="btn" type="button" aria-label={`Request reversal ${s.employeeName} ${s.period}`} onClick={() => run(() => commissionAction(s.id, "reverse", { reason }), "Reversal requested. A second administrator must confirm.")}>Reverse</button>}
            {s.status === "REVERSAL_REQUESTED" && <><button className="btn" type="button" aria-label={`Confirm reversal ${s.employeeName} ${s.period}`} onClick={() => run(() => commissionAction(s.id, "reverse/confirm"), "Reversed.")}>Confirm reversal</button>{" "}<button className="btn" type="button" aria-label={`Decline reversal ${s.employeeName} ${s.period}`} onClick={() => run(() => commissionAction(s.id, "reverse/decline"), "Reversal declined.")}>Decline</button></>}
          </td></tr>)}
        {open && <tr><td colSpan={7}><strong>Workings for {open.employeeName} {open.period}</strong><pre>{(open.workings || []).join("\n")}</pre>
          <table className="table"><thead><tr><th>Date</th><th>Source</th><th>Document</th><th>Counted</th></tr></thead><tbody>{(open.lines || []).map((l, i) => <tr key={i}><td>{l.date}</td><td>{l.type}</td><td>{l.document}</td><td>{l.amount}</td></tr>)}</tbody></table></td></tr>}
        {statements.length === 0 && <tr><td colSpan={7}>No statements yet.</td></tr>}
      </tbody></table>
    </section>
  );
}
