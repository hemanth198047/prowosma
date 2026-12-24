import CsvButton from "./CsvButton";
import { N } from "./csv";
import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { discardBill, getAccounts, getAccSettings, getTaxCodes, getPayablesAgeing, getPayablesByCurrency, getVendors, getBill, postBill, listBills, recordPayment, saveVendor, saveBill, voidBill } from "../../api/accounting";
import NoteForm from "./NoteForm";
import OpenByCurrency from "./OpenByCurrency";
import { useToast } from "../../components/ToastContext";
import { digits, fmt, fromMinor, lineMinor, taxMinor, today, toMinor } from "./accHelpers";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const newKey = () => (globalThis.crypto?.randomUUID ? globalThis.crypto.randomUUID() : `k-${Date.now()}-${Math.random()}`);

export function VendorsView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [rows, setRows] = useState([]);
  const [error, setError] = useState(false);
  const [form, setForm] = useState({ name: "", email: "", taxId: "", termsDays: 30 });
  const [formError, setFormError] = useState("");
  const load = useCallback(async () => { try { setError(false); setRows(await getVendors(true)); } catch { setError(true); } }, []);
  useEffect(() => { load(); }, [load]);
  async function add(e) {
    e.preventDefault(); setFormError("");
    try { await saveVendor(null, { ...form, termsDays: Number(form.termsDays) }); setForm({ name: "", email: "", taxId: "", termsDays: 30 }); show("Vendor added.", "success"); load(); }
    catch (err) { setFormError(errText(err, "Couldn't add this vendor.")); }
  }
  async function toggle(c) {
    try { await saveVendor(c.id, { active: !c.active }); load(); } catch (err) { show(errText(err, "Couldn't change this vendor."), "error"); }
  }
  return (
    <div>
      {error && <p role="alert" className="crm-error">Couldn't load vendors.</p>}
      <table className="crm-table">
        <thead><tr><th>Name</th><th>Email</th><th>Tax number</th><th className="acc-num">Terms (days)</th><th /></tr></thead>
        <tbody>
          {rows.map((c) => (
            <tr key={c.id} style={c.active ? undefined : { opacity: 0.55 }}>
              <td>{c.name}{!c.active && " · archived"}</td><td>{c.email}</td><td>{c.taxId}</td><td className="acc-num">{c.termsDays}</td>
              <td>{can("POST_JOURNAL") && <button className="btn" type="button" onClick={() => toggle(c)}>{c.active ? "Archive" : "Restore"}</button>}</td>
            </tr>
          ))}
          {!rows.length && !error && <tr><td colSpan={5} className="crm-muted">No vendors yet.</td></tr>}
        </tbody>
      </table>
      {can("POST_JOURNAL") && (
        <form className="crm-panel" onSubmit={add} aria-label="Add vendor">
          <div className="acc-form-grid">
            <label>Name<input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} required /></label>
            <label>Email<input type="email" value={form.email} onChange={(e) => setForm({ ...form, email: e.target.value })} /></label>
            <label>Tax number<input value={form.taxId} onChange={(e) => setForm({ ...form, taxId: e.target.value })} /></label>
            <label>Payment terms (days)<input type="number" min="0" max="365" value={form.termsDays} onChange={(e) => setForm({ ...form, termsDays: e.target.value })} /></label>
          </div>
          {formError && <p role="alert" className="crm-error">{formError}</p>}
          <button className="btn btn-primary" type="submit" style={{ marginTop: 10 }}>Add vendor</button>
        </form>
      )}
    </div>
  );
}

const blankLine = () => ({ description: "", quantity: "1", unitPrice: "", accountId: "", taxCodeId: "" });

function BillForm({ vendors, expense, taxes, currency: baseCurrency, initial, onSaved, onCancel }) {
  // Blank means the workspace's own currency; any other code makes a foreign-currency bill, booked at the dated rate when it is posted.
  const [docCurrency, setDocCurrency] = useState(initial?.baseCurrency ? initial.currency : "");
  const currency = (docCurrency || baseCurrency).toUpperCase();
  const d = digits(currency);
  const [partyId, setPartyId] = useState(initial?.partyId || "");
  const [issueDate, setIssueDate] = useState(initial?.issueDate || today());
  const [dueDate, setDueDate] = useState(initial?.dueDate || "");
  const [supplierRef, setSupplierRef] = useState(initial?.supplierRef || "");
  const [memo, setMemo] = useState(initial?.memo || "");
  const [lines, setLines] = useState(initial?.lines?.length ? initial.lines.map((l) => ({ description: l.description || "", quantity: String(l.quantity), unitPrice: String(l.unitPrice), accountId: l.accountId, taxCodeId: l.taxCodeId || "" })) : [blankLine()]);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const setLine = (i, patch) => setLines((ls) => ls.map((l, j) => (j === i ? { ...l, ...patch } : l)));
  const minors = lines.map((l) => lineMinor(l.quantity, l.unitPrice, d));
  const valid = minors.every((m) => m !== null);
  const rateOf = (id) => taxes.find((x) => x.id === id)?.rate;
  const taxes_ = lines.map((l, i) => (l.taxCodeId ? taxMinor(minors[i], String(rateOf(l.taxCodeId) ?? "0")) : 0n));
  const subtotal = minors.reduce((a, m) => a + (m ?? 0n), 0n);
  const taxTotal = taxes_.reduce((a, m) => a + m, 0n);
  const total = subtotal + taxTotal;
  async function submit(e) {
    e.preventDefault(); setError("");
    if (!valid) return setError(`Quantities need at most 4 decimals and prices at most ${d}.`);
    setBusy(true);
    try {
      const body = { partyId, supplierRef, issueDate, dueDate: dueDate || null, memo, currency, lines: lines.map((l) => ({ description: l.description, quantity: l.quantity || "1", unitPrice: fromMinor(toMinor(l.unitPrice, d) ?? 0n, d), accountId: l.accountId, taxCodeId: l.taxCodeId || null })) };
      await onSaved(await saveBill(initial?.id, body));
    } catch (err) { setError(errText(err, "Couldn't save this bill.")); }
    finally { setBusy(false); }
  }
  return (
    <form className="crm-panel" onSubmit={submit} aria-label="Bill">
      <div className="acc-form-grid">
        <label>Vendor
          <select value={partyId} onChange={(e) => setPartyId(e.target.value)} required>
            <option value="">Choose a vendor</option>
            {vendors.filter((c) => c.active || c.id === initial?.partyId).map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
          </select>
        </label>
        <label>Bill date<input type="date" value={issueDate} onChange={(e) => setIssueDate(e.target.value)} required /></label>
        <label>Due date (blank uses the vendor's terms)<input type="date" value={dueDate} onChange={(e) => setDueDate(e.target.value)} /></label>
        <label>Supplier's invoice no.<input value={supplierRef} maxLength={100} onChange={(e) => setSupplierRef(e.target.value)} /></label>
        <label>Memo<input value={memo} onChange={(e) => setMemo(e.target.value)} maxLength={500} /></label>
        <label>Currency (blank: {baseCurrency})
          <input aria-label="Bill currency" value={docCurrency} maxLength={3} placeholder={baseCurrency} onChange={(e) => setDocCurrency(e.target.value.toUpperCase().replace(/[^A-Z]/g, ""))} />
        </label>
      </div>
      <table className="crm-table acc-lines" style={{ marginTop: 10 }}>
        <thead><tr><th>Description</th><th>Expense account</th><th className="acc-num">Qty</th><th className="acc-num">Unit price</th><th>Tax</th><th className="acc-num">Amount</th><th /></tr></thead>
        <tbody>
          {lines.map((l, i) => (
            <tr key={i}>
              <td><input aria-label={`Description, line ${i + 1}`} value={l.description} onChange={(e) => setLine(i, { description: e.target.value })} /></td>
              <td>
                <select aria-label={`Expense account, line ${i + 1}`} value={l.accountId} onChange={(e) => setLine(i, { accountId: e.target.value })} required>
                  <option value="">Choose an account</option>
                  {expense.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
                </select>
              </td>
              <td><input className="acc-num" inputMode="decimal" aria-label={`Quantity, line ${i + 1}`} value={l.quantity} onChange={(e) => setLine(i, { quantity: e.target.value })} /></td>
              <td><input className="acc-num" inputMode="decimal" aria-label={`Unit price, line ${i + 1}`} value={l.unitPrice} onChange={(e) => setLine(i, { unitPrice: e.target.value })} /></td>
              <td>
                <select aria-label={`Tax, line ${i + 1}`} value={l.taxCodeId} onChange={(e) => setLine(i, { taxCodeId: e.target.value })}>
                  <option value="">No tax</option>
                  {taxes.filter((x) => x.active || x.id === l.taxCodeId).map((x) => <option key={x.id} value={x.id}>{x.name} ({x.rate}%)</option>)}
                </select>
              </td>
              <td className="acc-num">{minors[i] === null ? "—" : fromMinor(minors[i], d)}</td>
              <td>{lines.length > 1 && <button type="button" className="btn" aria-label={`Remove line ${i + 1}`} onClick={() => setLines((ls) => ls.filter((_, j) => j !== i))}>×</button>}</td>
            </tr>
          ))}
        </tbody>
        <tfoot>
          <tr><td colSpan={2}><button type="button" className="btn" onClick={() => setLines((ls) => [...ls, blankLine()])}>Add line</button></td><th colSpan={3}>Subtotal ({currency})</th><th className="acc-num">{fromMinor(subtotal, d)}</th><td /></tr>
          <tr><th colSpan={5}>Tax</th><th className="acc-num">{fromMinor(taxTotal, d)}</th><td /></tr>
          <tr><th colSpan={5}>Total</th><th className="acc-num">{fromMinor(total, d)}</th><td /></tr>
        </tfoot>
      </table>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div className="crm-toolbar">
        <button className="btn btn-primary" type="submit" disabled={busy}>{busy ? "Saving…" : "Save draft"}</button>
        <button className="btn" type="button" onClick={onCancel}>Cancel</button>
      </div>
    </form>
  );
}

function PaymentForm({ view, banks, currency: baseCurrency, gainLoss, onDone }) {
  const foreign = Boolean(view.bill.baseCurrency);
  const currency = foreign ? view.bill.currency : baseCurrency;
  const d = digits(currency);
  const [baseAmount, setBaseAmount] = useState("");
  const [gl, setGl] = useState("");
  const { show } = useToast();
  const [date, setDate] = useState(today());
  const [amount, setAmount] = useState(fromMinor(BigInt(view.outstandingMinor), d));
  const [bank, setBank] = useState(banks[0]?.id || "");
  const [reference, setReference] = useState("");
  const [key, setKey] = useState(newKey);
  const [error, setError] = useState("");
  const m = toMinor(amount, d);
  async function submit(e) {
    e.preventDefault(); setError("");
    if (!m || m <= 0n) return setError("Enter an amount above zero.");
    try {
      await recordPayment(view.bill.id, { date, amount: fromMinor(m, d), bankAccountId: bank, reference, ...(foreign && baseAmount ? { baseAmount } : {}), ...(foreign && gl ? { gainLossAccountId: gl } : {}) }, key);
      show("Payment recorded.", "success"); setKey(newKey()); onDone();
    } catch (err) { setError(errText(err, "Couldn't record this payment.")); }
  }
  return (
    <form className="crm-panel" onSubmit={submit} aria-label="Record payment">
      <div className="acc-form-grid">
        <label>Date<input type="date" value={date} onChange={(e) => setDate(e.target.value)} required /></label>
        <label>Amount paid{foreign ? ` (${currency})` : ""}<input className="acc-num" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} required /></label>
        {foreign && <label>Left the bank ({baseCurrency}; blank uses the dated rate)<input aria-label="Amount in base currency" className="acc-num" inputMode="decimal" value={baseAmount} onChange={(e) => setBaseAmount(e.target.value)} /></label>}
        {foreign && <label>Exchange gain or loss account
          <select aria-label="Exchange gain or loss account" value={gl} onChange={(e) => setGl(e.target.value)}>
            <option value="">None (needed if the amounts differ)</option>
            {gainLoss.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
          </select>
        </label>}
        <label>Paid from
          <select value={bank} onChange={(e) => setBank(e.target.value)} required>
            <option value="">Choose an account</option>
            {banks.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
          </select>
        </label>
        <label>Reference<input value={reference} onChange={(e) => setReference(e.target.value)} maxLength={100} /></label>
      </div>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <button className="btn btn-primary" type="submit" style={{ marginTop: 10 }}>Record payment</button>
    </form>
  );
}

export function BillsView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [rows, setRows] = useState([]);
  const [vendors, setVendors] = useState([]);
  const [accounts, setAccounts] = useState([]);
  const [taxList, setTaxList] = useState([]);
  const [settings, setSettings] = useState({ baseCurrency: "INR" });
  const [filter, setFilter] = useState("");
  const [error, setError] = useState(false);
  const [editing, setEditing] = useState(null);
  const [paymentFor, setPaymentFor] = useState(null);
  const [noteFor, setNoteFor] = useState(null);
  const currency = settings.baseCurrency || "INR";
  const d = digits(currency);

  const load = useCallback(async () => {
    try { setError(false); setRows(await listBills({ status: filter || undefined })); } catch { setError(true); }
  }, [filter]);
  useEffect(() => { load(); }, [load]);
  useEffect(() => {
    (async () => {
      try { const [c, a, s, tx] = await Promise.all([getVendors(true), getAccounts(), getAccSettings(), getTaxCodes(true)]); setVendors(c); setTaxList(tx.filter((x) => x.kind === "PURCHASE")); setAccounts(a); setSettings(s); }
      catch { show("Couldn't load vendors and accounts.", "error"); }
    })();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const act = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); } catch (err) { show(errText(err, "That didn't work."), "error"); } };
  const expense = accounts.filter((a) => a.rootType === "EXPENSE" && !a.group && a.active);
  const banks = accounts.filter((a) => a.rootType === "ASSET" && !a.group && a.active && a.id !== settings.payablesAccountId);
  const maker = can("POST_JOURNAL");
  async function openEdit(v) { try { setEditing((await getBill(v.bill.id)).bill); } catch { show("Couldn't open this bill.", "error"); } }

  return (
    <div>
      {!settings.payablesAccountId && <p role="status" className="crm-muted">Choose the payables account in Setup before posting bills.</p>}
      <div className="crm-toolbar">
        <select aria-label="Filter by status" value={filter} onChange={(e) => setFilter(e.target.value)}>
          <option value="">All bills</option><option value="DRAFT">Draft</option><option value="ISSUED">Posted</option><option value="VOID">Void</option>
        </select>
        {maker && <button className="btn btn-primary" type="button" onClick={() => setEditing({})}>New bill</button>}
      </div>
      {editing && <BillForm key={editing.id || "new"} taxes={taxList} vendors={vendors} expense={expense} currency={currency} initial={editing} onSaved={() => { setEditing(null); show("Draft saved.", "success"); load(); }} onCancel={() => setEditing(null)} />}
      {noteFor && <NoteForm key={noteFor.bill.id} sales={false} documentId={noteFor.bill.id} label={noteFor.bill.label} outstandingMinor={noteFor.outstandingMinor} accounts={expense} currency={noteFor.bill.baseCurrency ? noteFor.bill.currency : currency} taxes={taxList.filter((x) => x.active)} onDone={() => { setNoteFor(null); load(); }} onCancel={() => setNoteFor(null)} />}
      {paymentFor && <PaymentForm key={paymentFor.bill.id} view={paymentFor} banks={banks} currency={currency} gainLoss={accounts.filter((a) => !a.group && a.active !== false && (a.rootType === "INCOME" || a.rootType === "EXPENSE"))} onDone={() => { setPaymentFor(null); load(); }} />}
      {error && <p role="alert" className="crm-error">Couldn't load bills.</p>}
      <table className="crm-table" style={{ marginTop: 12 }}>
        <thead><tr><th>No.</th><th>Supplier ref</th><th>Vendor</th><th>Date</th><th>Due</th><th className="acc-num">Total</th><th className="acc-num">Outstanding</th><th>Status</th><th /></tr></thead>
        <tbody>
          {rows.map((v) => {
            const i = v.bill;
            return (
              <tr key={i.id}>
                <td>{i.label || "Draft"}</td><td>{i.supplierRef}</td><td>{i.partyName}</td><td>{i.issueDate}</td><td>{i.dueDate}</td>
                <td className="acc-num">{fmt(i.total, digits(i.currency))}{i.baseCurrency ? ` ${i.currency}` : ""}</td>
                <td className="acc-num">{i.status === "ISSUED" ? fmt(v.outstanding, digits(i.currency)) : ""}</td>
                <td><span className="acc-badge">{v.paid ? "Paid" : i.status === "ISSUED" ? "Posted" : i.status === "VOID" ? "Void" : "Draft"}</span></td>
                <td>
                  {maker && i.status === "DRAFT" && <>
                    <button className="btn" type="button" onClick={() => openEdit(v)}>Edit</button>
                    <button className="btn btn-primary" type="button" onClick={() => act(() => postBill(i.id), "Bill posted.")}>Post</button>
                    <button className="btn" type="button" onClick={() => window.confirm("Discard this draft?") && act(() => discardBill(i.id), "Draft discarded.")}>Discard</button>
                  </>}
                  {maker && i.status === "ISSUED" && <>
                    {!v.paid && <button className="btn" type="button" onClick={() => setPaymentFor(v)}>Record payment</button>}
                    {!v.paid && <button className="btn" type="button" onClick={() => setNoteFor(v)}>Debit note</button>}
                    {i.paidMinor === 0 && <button className="btn" type="button" onClick={() => window.confirm(`Void ${i.label}? This posts a reversing entry.`) && act(() => voidBill(i.id, today()), "Bill voided.")}>Void</button>}
                  </>}
                </td>
              </tr>
            );
          })}
          {!rows.length && !error && <tr><td colSpan={9} className="crm-muted">No bills.</td></tr>}
        </tbody>
      </table>
    </div>
  );
}

export function PayablesAgeingView() {
  const [asOf, setAsOf] = useState(today());
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  async function run(e) {
    e?.preventDefault(); setError("");
    try { setData(await getPayablesAgeing({ asOf })); } catch (err) { setData(null); setError(errText(err, "Couldn't run the ageing report.")); }
  }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { run(); }, []);
  const d = digits(data?.currency);
  const cols = [["current", "Not yet due"], ["d1to30", "1–30 days"], ["d31to60", "31–60"], ["d61to90", "61–90"], ["over90", "Over 90"], ["total", "Total"]];
  return (
    <div>
      <form className="crm-toolbar" onSubmit={run} aria-label="Ageing filters">
        <label>As of <input type="date" value={asOf} onChange={(e) => setAsOf(e.target.value)} /></label>
        <button className="btn btn-primary" type="submit">Run</button>
      </form>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {data && (
        <>
          <CsvButton filename={`payables-ageing-${data.asOf}.csv`} rows={() => [["Vendor", ...cols.map(([, l]) => l)], ...data.rows.map((r) => [r.partyName, ...cols.map(([k]) => N(r[k]))]), ["Total", ...cols.map(([k]) => N(data.totals[k]))]]} />
          <table className="crm-table">
            <caption className="crm-muted">Amounts we owe vendors, by days past the due date ({data.currency})</caption>
            <thead><tr><th>Vendor</th>{cols.map(([, l]) => <th key={l} className="acc-num">{l}</th>)}</tr></thead>
            <tbody>
              {data.rows.map((r) => <tr key={r.partyId}><td>{r.partyName}</td>{cols.map(([k]) => <td key={k} className="acc-num">{fmt(r[k], d)}</td>)}</tr>)}
              {!data.rows.length && <tr><td colSpan={7} className="crm-muted">Nothing is owed.</td></tr>}
            </tbody>
            <tfoot><tr><th>Total</th>{cols.map(([k]) => <th key={k} className="acc-num">{fmt(data.totals[k], d)}</th>)}</tr></tfoot>
          </table>
          {data.note && data.reconciled
            ? <p role="status" className="acc-balance ok">{data.note} Ledger without revaluations: {fmt(data.ledgerBalance, d)}.</p>
            : data.note
            ? <p role="alert" className="acc-balance bad">{data.note}</p>
            : <p role="status" className="acc-balance ok">Vendor balances match the payables account in the ledger ({fmt(data.ledgerBalance, d)}).</p>}
          <OpenByCurrency load={getPayablesByCurrency} asOf={data.asOf} party="Supplier" />
        </>
      )}
    </div>
  );
}
