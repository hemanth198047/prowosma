import { useState } from "react";
import { attachReceiptInvoice, downloadReceiptInvoice, draftBillFromReceipt, getOrderMatch, getOrderPayments, getOrderReceipts, getPrcSettings, payOrderBill, savePrcSettings } from "../api/ops";
import { saveBlob } from "./crm/download";
import { getAccounts, getVendors } from "../api/accounting";

const ISSUE = { NOT_BILLED: "not billed yet", PART_BILLED: "only part billed", BILLED_MORE_THAN_RECEIVED: "billed for more than arrived", PRICE_DIFFERS: "price differs from the order" };
const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** From a goods receipt to a draft supplier bill in accounting (nothing is posted), and the ordered / received / billed check for the order. */
export default function OrderBilling({ order }) {
  const [open, setOpen] = useState(false);
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  const [pick, setPick] = useState({ vendorId: "", accountId: "" });
  const [match, setMatch] = useState(null);
  const [note, setNote] = useState("");
  const [tol, setTol] = useState(null);
  const [payments, setPayments] = useState([]);
  const [pay, setPay] = useState({ billId: "", bankAccountId: "", date: new Date().toISOString().slice(0, 10), amount: "", overrideReason: "", clientKey: "" });

  async function show() {
    setOpen(true); setError("");
    try {
      const [receipts, vendors, accounts] = await Promise.all([getOrderReceipts(order.id), getVendors(), getAccounts()]);
      try { setTol(await getPrcSettings()); setPayments(await getOrderPayments(order.id)); } catch { /* shown only when the lists above load */ }
      setData({ receipts, vendors: vendors.filter((v) => v.active !== false), accounts: accounts.filter((a) => !a.group) });
    } catch (e) { setData(null); setError(errText(e, "Couldn't load receipts or the accounting lists. Accounting may be off, or you may not have an accounting role.")); }
  }
  async function draft(id) {
    setNote(""); setError("");
    try { const r = await draftBillFromReceipt(id, pick); setNote(r.created ? "Draft bill made. Review and post it in Accounting." : "That receipt already has a bill."); await show(); }
    catch (e) { setError(errText(e, "The bill wasn't made.")); }
  }
  async function check() {
    setError("");
    try { setMatch(await getOrderMatch(order.id)); } catch (e) { setMatch(null); setError(errText(e, "The match couldn't be checked.")); }
  }
  async function saveTol(e) {
    e.preventDefault(); setError(""); setNote("");
    try { setTol(await savePrcSettings({ priceTolerancePct: tol.priceTolerancePct, quantityTolerancePct: tol.quantityTolerancePct })); setNote("Tolerance saved. Check the match again."); }
    catch (x) { setError(errText(x, "The tolerance wasn't saved.")); }
  }
  async function attach(id, file) {
    if (!file) return; setError(""); setNote("");
    try { await attachReceiptInvoice(id, file); setNote("Invoice attached."); await show(); } catch (x) { setError(errText(x, "The invoice wasn't attached.")); }
  }
  async function getInvoice(r) {
    setError("");
    try { saveBlob(await downloadReceiptInvoice(r.id), r.invoiceName || "invoice"); } catch (x) { setError(errText(x, "The invoice couldn't be downloaded.")); }
  }
  async function submitPay(e) {
    e.preventDefault(); setError(""); setNote("");
    const clientKey = pay.clientKey || `pay-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
    try {
      const r = await payOrderBill(order.id, { ...pay, clientKey, overrideReason: pay.overrideReason || undefined });
      setNote(r.note || "Payment recorded in the books."); setPay({ ...pay, amount: "", overrideReason: "", clientKey: "" }); setPayments(await getOrderPayments(order.id)); await check();
    } catch (x) { setPay({ ...pay, clientKey }); setError(errText(x, "The payment wasn't recorded.")); }
  }
  if (!open) return <button className="btn btn-secondary" type="button" onClick={show}>Bills for this order</button>;
  return (
    <section aria-label={`Bills for ${order.number}`}>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {note && <p role="status">{note}</p>}
      {data && <>
        <label>Vendor in Accounting<select value={pick.vendorId} onChange={(e) => setPick({ ...pick, vendorId: e.target.value })}><option value="">Choose…</option>{data.vendors.map((v) => <option key={v.id} value={v.id}>{v.name}</option>)}</select></label>
        <label>Book the goods to<select value={pick.accountId} onChange={(e) => setPick({ ...pick, accountId: e.target.value })}><option value="">Choose…</option>{data.accounts.map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}</select></label>
        {data.receipts.length === 0 ? <p className="muted">Nothing has been received yet.</p> : (
          <ul>{data.receipts.map((r) => (
            <li key={r.id}>Received {String(r.at || "").slice(0, 10)} by {r.by}: {r.lines.map((l) => l.quantity).join(", ")} unit(s){" "}
              {r.invoiceName && <button className="btn btn-secondary" type="button" onClick={() => getInvoice(r)}>Download invoice {r.invoiceName}</button>}{" "}
              <label className="muted">Attach supplier invoice<input type="file" accept=".pdf,.png,.jpg,.jpeg" onChange={(e) => attach(r.id, e.target.files[0])} /></label>{" "}
              {r.billId ? <span className="muted">Bill made</span> : <button className="btn" type="button" disabled={!pick.vendorId || !pick.accountId} onClick={() => draft(r.id)}>Make draft bill</button>}</li>
          ))}</ul>
        )}
        {tol && <form aria-label="Matching tolerance" onSubmit={saveTol}>
          <label>Price tolerance %<input inputMode="decimal" value={tol.priceTolerancePct} onChange={(e) => setTol({ ...tol, priceTolerancePct: e.target.value })} /></label>
          <label>Quantity tolerance %<input inputMode="decimal" value={tol.quantityTolerancePct} onChange={(e) => setTol({ ...tol, quantityTolerancePct: e.target.value })} /></label>
          <button className="btn btn-secondary" type="submit">Save tolerance</button> <span className="muted">0 to 20. Applies to every order.</span>
        </form>}
        <button className="btn btn-secondary" type="button" onClick={check}>Check match</button>
      </>}
      {match && (
        <div role="status">
          <p>{match.matched ? "Everything received has been billed at the ordered price." : "Not matched yet:"}</p>
          <table className="crm-table"><thead><tr><th>Item</th><th>Ordered</th><th>Received</th><th>Billed</th><th>Ordered price</th><th>Billed price</th><th>Issue</th></tr></thead>
            <tbody>{match.lines.map((l) => <tr key={l.item}><td>{l.item}</td><td>{l.ordered}</td><td>{l.received}</td><td>{l.billed}</td><td>{l.orderedPrice}</td><td>{l.billedPrice ?? "—"}</td><td>{l.issues.map((i) => ISSUE[i] || i).join(", ") || "OK"}</td></tr>)}</tbody></table>
          <form aria-label="Pay a bill" onSubmit={submitPay}>
            <p className="muted">This records the payment in the books. No money is sent from here.</p>
            <label>Bill<select required value={pay.billId} onChange={(e) => setPay({ ...pay, billId: e.target.value })}><option value="">Choose…</option>{match.bills.map((b) => <option key={b.billId} value={b.billId}>{b.label} ({b.status})</option>)}</select></label>
            <label>Paid from<select required value={pay.bankAccountId} onChange={(e) => setPay({ ...pay, bankAccountId: e.target.value })}><option value="">Choose…</option>{(data?.accounts || []).map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}</select></label>
            <label>Date<input type="date" required value={pay.date} onChange={(e) => setPay({ ...pay, date: e.target.value })} /></label>
            <label>Amount<input required inputMode="decimal" value={pay.amount} onChange={(e) => setPay({ ...pay, amount: e.target.value })} /></label>
            {!match.matched && <label>Why pay although it isn't matched<input value={pay.overrideReason} onChange={(e) => setPay({ ...pay, overrideReason: e.target.value })} /></label>}
            <button className="btn" type="submit">Record payment</button>
          </form>
          {payments.length > 0 && <ul aria-label="Payments">{payments.map((p, i) => <li key={p.id || i}>{String(p.at || "").slice(0, 10)}: {p.amount} by {p.by}{p.overridden ? ` (paid unmatched: ${p.reason})` : ""}</li>)}</ul>}
          {match.discardedDrafts > 0 && <p className="muted">{match.discardedDrafts} draft bill(s) made from this order were discarded in Accounting.</p>}
        </div>
      )}
    </section>
  );
}
