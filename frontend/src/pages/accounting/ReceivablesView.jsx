import CsvButton from "./CsvButton";
import { N } from "./csv";
import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { discardInvoice, getAccounts, getAccSettings, getTaxCodes, getAgeing, getReceivablesByCurrency, getCustomers, getInvoice, issueInvoice, listInvoices, recordReceipt, saveCustomer, saveInvoice, voidInvoice } from "../../api/accounting";
import NoteForm from "./NoteForm";
import OpenByCurrency from "./OpenByCurrency";
import { useToast } from "../../components/ToastContext";
import { digits, fmt, fromMinor, lineMinor, taxMinor, today, toMinor } from "./accHelpers";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const newKey = () => (globalThis.crypto?.randomUUID ? globalThis.crypto.randomUUID() : `k-${Date.now()}-${Math.random()}`);

export function CustomersView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [rows, setRows] = useState([]);
  const [error, setError] = useState(false);
  const [form, setForm] = useState({ name: "", email: "", taxId: "", termsDays: 30 });
  const [formError, setFormError] = useState("");
  const load = useCallback(async () => { try { setError(false); setRows(await getCustomers(true)); } catch { setError(true); } }, []);
  useEffect(() => { load(); }, [load]);
  async function add(e) {
    e.preventDefault(); setFormError("");
    try { await saveCustomer(null, { ...form, termsDays: Number(form.termsDays) }); setForm({ name: "", email: "", taxId: "", termsDays: 30 }); show("Customer added.", "success"); load(); }
    catch (err) { setFormError(errText(err, "Couldn't add this customer.")); }
  }
  async function toggle(c) {
    try { await saveCustomer(c.id, { active: !c.active }); load(); } catch (err) { show(errText(err, "Couldn't change this customer."), "error"); }
  }
  return (
    <div>
      {error && <p role="alert" className="crm-error">Couldn't load customers.</p>}
      <table className="crm-table">
        <thead><tr><th>Name</th><th>Email</th><th>Tax number</th><th className="acc-num">Terms (days)</th><th /></tr></thead>
        <tbody>
          {rows.map((c) => (
            <tr key={c.id} style={c.active ? undefined : { opacity: 0.55 }}>
              <td>{c.name}{!c.active && " · archived"}</td><td>{c.email}</td><td>{c.taxId}</td><td className="acc-num">{c.termsDays}</td>
              <td>{can("POST_JOURNAL") && <button className="btn" type="button" onClick={() => toggle(c)}>{c.active ? "Archive" : "Restore"}</button>}</td>
            </tr>
          ))}
          {!rows.length && !error && <tr><td colSpan={5} className="crm-muted">No customers yet.</td></tr>}
        </tbody>
      </table>
      {can("POST_JOURNAL") && (
        <form className="crm-panel" onSubmit={add} aria-label="Add customer">
          <div className="acc-form-grid">
            <label>Name<input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} required /></label>
            <label>Email<input type="email" value={form.email} onChange={(e) => setForm({ ...form, email: e.target.value })} /></label>
            <label>Tax number<input value={form.taxId} onChange={(e) => setForm({ ...form, taxId: e.target.value })} /></label>
            <label>Payment terms (days)<input type="number" min="0" max="365" value={form.termsDays} onChange={(e) => setForm({ ...form, termsDays: e.target.value })} /></label>
          </div>
          {formError && <p role="alert" className="crm-error">{formError}</p>}
          <button className="btn btn-primary" type="submit" style={{ marginTop: 10 }}>Add customer</button>
        </form>
      )}
    </div>
  );
}

const blankLine = () => ({ description: "", quantity: "1", unitPrice: "", accountId: "", taxCodeId: "" });

function InvoiceForm({ customers, income, taxes, currency: baseCurrency, initial, onSaved, onCancel }) {
  // Blank means the workspace's own currency; any other code makes a foreign-currency invoice, booked at the dated rate when it is issued.
  const [docCurrency, setDocCurrency] = useState(initial?.baseCurrency ? initial.currency : "");
  const currency = (docCurrency || baseCurrency).toUpperCase();
  const d = digits(currency);
  const [partyId, setPartyId] = useState(initial?.partyId || "");
  const [issueDate, setIssueDate] = useState(initial?.issueDate || today());
  const [dueDate, setDueDate] = useState(initial?.dueDate || "");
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
      const body = { partyId, issueDate, dueDate: dueDate || null, memo, currency, lines: lines.map((l) => ({ description: l.description, quantity: l.quantity || "1", unitPrice: fromMinor(toMinor(l.unitPrice, d) ?? 0n, d), accountId: l.accountId, taxCodeId: l.taxCodeId || null })) };
      await onSaved(await saveInvoice(initial?.id, body));
    } catch (err) { setError(errText(err, "Couldn't save this invoice.")); }
    finally { setBusy(false); }
  }
  return (
    <form className="crm-panel" onSubmit={submit} aria-label="Invoice">
      <div className="acc-form-grid">
        <label>Customer
          <select value={partyId} onChange={(e) => setPartyId(e.target.value)} required>
            <option value="">Choose a customer</option>
            {customers.filter((c) => c.active || c.id === initial?.partyId).map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
          </select>
        </label>
        <label>Invoice date<input type="date" value={issueDate} onChange={(e) => setIssueDate(e.target.value)} required /></label>
        <label>Due date (blank uses the customer's terms)<input type="date" value={dueDate} onChange={(e) => setDueDate(e.target.value)} /></label>
        <label>Memo<input value={memo} onChange={(e) => setMemo(e.target.value)} maxLength={500} /></label>
        <label>Currency (blank: {baseCurrency})
          <input aria-label="Invoice currency" value={docCurrency} maxLength={3} placeholder={baseCurrency} onChange={(e) => setDocCurrency(e.target.value.toUpperCase().replace(/[^A-Z]/g, ""))} />
        </label>
      </div>
      {docCurrency && docCurrency !== baseCurrency && <p className="crm-muted">Issued at the {docCurrency} rate in force on the invoice date (from Foreign currency). It is refused if there is no rate within 31 days.</p>}
      <table className="crm-table acc-lines" style={{ marginTop: 10 }}>
        <thead><tr><th>Description</th><th>Income account</th><th className="acc-num">Qty</th><th className="acc-num">Unit price</th><th>Tax</th><th className="acc-num">Amount</th><th /></tr></thead>
        <tbody>
          {lines.map((l, i) => (
            <tr key={i}>
              <td><input aria-label={`Description, line ${i + 1}`} value={l.description} onChange={(e) => setLine(i, { description: e.target.value })} /></td>
              <td>
                <select aria-label={`Income account, line ${i + 1}`} value={l.accountId} onChange={(e) => setLine(i, { accountId: e.target.value })} required>
                  <option value="">Choose an account</option>
                  {income.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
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

function ReceiptForm({ view, banks, currency: baseCurrency, gainLoss, onDone }) {
  const foreign = Boolean(view.invoice.baseCurrency);
  const currency = foreign ? view.invoice.currency : baseCurrency;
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
      await recordReceipt(view.invoice.id, { date, amount: fromMinor(m, d), bankAccountId: bank, reference, ...(foreign && baseAmount ? { baseAmount } : {}), ...(foreign && gl ? { gainLossAccountId: gl } : {}) }, key);
      show("Receipt recorded.", "success"); setKey(newKey()); onDone();
    } catch (err) { setError(errText(err, "Couldn't record this receipt.")); }
  }
  return (
    <form className="crm-panel" onSubmit={submit} aria-label="Record receipt">
      <div className="acc-form-grid">
        <label>Date<input type="date" value={date} onChange={(e) => setDate(e.target.value)} required /></label>
        <label>Amount received{foreign ? ` (${currency})` : ""}<input className="acc-num" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} required /></label>
        {foreign && <label>Reached the bank ({baseCurrency}; blank uses the dated rate)<input aria-label="Amount in base currency" className="acc-num" inputMode="decimal" value={baseAmount} onChange={(e) => setBaseAmount(e.target.value)} /></label>}
        {foreign && <label>Exchange gain or loss account
          <select aria-label="Exchange gain or loss account" value={gl} onChange={(e) => setGl(e.target.value)}>
            <option value="">None (needed if the amounts differ)</option>
            {gainLoss.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
          </select>
        </label>}
        <label>Paid into
          <select value={bank} onChange={(e) => setBank(e.target.value)} required>
            <option value="">Choose an account</option>
            {banks.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
          </select>
        </label>
        <label>Reference<input value={reference} onChange={(e) => setReference(e.target.value)} maxLength={100} /></label>
      </div>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <button className="btn btn-primary" type="submit" style={{ marginTop: 10 }}>Record receipt</button>
    </form>
  );
}

export function InvoicesView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [rows, setRows] = useState([]);
  const [customers, setCustomers] = useState([]);
  const [accounts, setAccounts] = useState([]);
  const [taxList, setTaxList] = useState([]);
  const [settings, setSettings] = useState({ baseCurrency: "INR" });
  const [filter, setFilter] = useState("");
  const [error, setError] = useState(false);
  const [editing, setEditing] = useState(null);
  const [receiptFor, setReceiptFor] = useState(null);
  const [noteFor, setNoteFor] = useState(null);
  const currency = settings.baseCurrency || "INR";
  const d = digits(currency);

  const load = useCallback(async () => {
    try { setError(false); setRows(await listInvoices({ status: filter || undefined })); } catch { setError(true); }
  }, [filter]);
  useEffect(() => { load(); }, [load]);
  useEffect(() => {
    (async () => {
      try { const [c, a, s, tx] = await Promise.all([getCustomers(true), getAccounts(), getAccSettings(), getTaxCodes(true)]); setCustomers(c); setTaxList(tx.filter((x) => x.kind === "SALES")); setAccounts(a); setSettings(s); }
      catch { show("Couldn't load customers and accounts.", "error"); }
    })();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const act = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); } catch (err) { show(errText(err, "That didn't work."), "error"); } };
  const income = accounts.filter((a) => a.rootType === "INCOME" && !a.group && a.active);
  const banks = accounts.filter((a) => a.rootType === "ASSET" && !a.group && a.active && a.id !== settings.receivablesAccountId);
  const maker = can("POST_JOURNAL");
  async function openEdit(v) { try { setEditing((await getInvoice(v.invoice.id)).invoice); } catch { show("Couldn't open this invoice.", "error"); } }

  return (
    <div>
      {!settings.receivablesAccountId && <p role="status" className="crm-muted">Choose the receivables account in Setup before issuing invoices.</p>}
      <div className="crm-toolbar">
        <select aria-label="Filter by status" value={filter} onChange={(e) => setFilter(e.target.value)}>
          <option value="">All invoices</option><option value="DRAFT">Draft</option><option value="ISSUED">Issued</option><option value="VOID">Void</option>
        </select>
        {maker && <button className="btn btn-primary" type="button" onClick={() => setEditing({})}>New invoice</button>}
      </div>
      {editing && <InvoiceForm key={editing.id || "new"} taxes={taxList} customers={customers} income={income} currency={currency} initial={editing} onSaved={() => { setEditing(null); show("Draft saved.", "success"); load(); }} onCancel={() => setEditing(null)} />}
      {noteFor && <NoteForm key={noteFor.invoice.id} sales={true} documentId={noteFor.invoice.id} label={noteFor.invoice.label} outstandingMinor={noteFor.outstandingMinor} accounts={income} currency={noteFor.invoice.baseCurrency ? noteFor.invoice.currency : currency} taxes={taxList.filter((x) => x.active)} onDone={() => { setNoteFor(null); load(); }} onCancel={() => setNoteFor(null)} />}
      {receiptFor && <ReceiptForm key={receiptFor.invoice.id} view={receiptFor} banks={banks} currency={currency} gainLoss={accounts.filter((a) => !a.group && a.active !== false && (a.rootType === "INCOME" || a.rootType === "EXPENSE"))} onDone={() => { setReceiptFor(null); load(); }} />}
      {error && <p role="alert" className="crm-error">Couldn't load invoices.</p>}
      <table className="crm-table" style={{ marginTop: 12 }}>
        <thead><tr><th>No.</th><th>Customer</th><th>Date</th><th>Due</th><th className="acc-num">Total</th><th className="acc-num">Outstanding</th><th>Status</th><th /></tr></thead>
        <tbody>
          {rows.map((v) => {
            const i = v.invoice;
            return (
              <tr key={i.id}>
                <td>{i.label || "Draft"}</td><td>{i.partyName}</td><td>{i.issueDate}</td><td>{i.dueDate}</td>
                <td className="acc-num">{fmt(i.total, digits(i.currency))}{i.baseCurrency ? ` ${i.currency}` : ""}</td>
                <td className="acc-num">{i.status === "ISSUED" ? fmt(v.outstanding, digits(i.currency)) : ""}</td>
                <td><span className="acc-badge">{v.paid ? "Paid" : i.status === "ISSUED" ? "Issued" : i.status === "VOID" ? "Void" : "Draft"}</span></td>
                <td>
                  {maker && i.status === "DRAFT" && <>
                    <button className="btn" type="button" onClick={() => openEdit(v)}>Edit</button>
                    <button className="btn btn-primary" type="button" onClick={() => act(() => issueInvoice(i.id), "Invoice issued.")}>Issue</button>
                    <button className="btn" type="button" onClick={() => window.confirm("Discard this draft?") && act(() => discardInvoice(i.id), "Draft discarded.")}>Discard</button>
                  </>}
                  {maker && i.status === "ISSUED" && <>
                    {!v.paid && <button className="btn" type="button" onClick={() => setReceiptFor(v)}>Record receipt</button>}
                    {!v.paid && <button className="btn" type="button" onClick={() => setNoteFor(v)}>Credit note</button>}
                    {i.paidMinor === 0 && <button className="btn" type="button" onClick={() => window.confirm(`Void ${i.label}? This posts a reversing entry.`) && act(() => voidInvoice(i.id, today()), "Invoice voided.")}>Void</button>}
                  </>}
                </td>
              </tr>
            );
          })}
          {!rows.length && !error && <tr><td colSpan={8} className="crm-muted">No invoices.</td></tr>}
        </tbody>
      </table>
    </div>
  );
}

export function AgeingView() {
  const [asOf, setAsOf] = useState(today());
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  async function run(e) {
    e?.preventDefault(); setError("");
    try { setData(await getAgeing({ asOf })); } catch (err) { setData(null); setError(errText(err, "Couldn't run the ageing report.")); }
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
          <CsvButton filename={`receivables-ageing-${data.asOf}.csv`} rows={() => [["Customer", ...cols.map(([, l]) => l)], ...data.rows.map((r) => [r.partyName, ...cols.map(([k]) => N(r[k]))]), ["Total", ...cols.map(([k]) => N(data.totals[k]))]]} />
          <table className="crm-table">
            <caption className="crm-muted">Amounts owed by customers, by days past the due date ({data.currency})</caption>
            <thead><tr><th>Customer</th>{cols.map(([, l]) => <th key={l} className="acc-num">{l}</th>)}</tr></thead>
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
            : <p role="status" className="acc-balance ok">Customer balances match the receivables account in the ledger ({fmt(data.ledgerBalance, d)}).</p>}
          <OpenByCurrency load={getReceivablesByCurrency} asOf={data.asOf} party="Customer" />
        </>
      )}
    </div>
  );
}
