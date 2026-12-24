import { useState } from "react";
import { draftBillFromReceipt, getOrderMatch, getOrderReceipts } from "../api/ops";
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

  async function show() {
    setOpen(true); setError("");
    try {
      const [receipts, vendors, accounts] = await Promise.all([getOrderReceipts(order.id), getVendors(), getAccounts()]);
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
              {r.billId ? <span className="muted">Bill made</span> : <button className="btn" type="button" disabled={!pick.vendorId || !pick.accountId} onClick={() => draft(r.id)}>Make draft bill</button>}</li>
          ))}</ul>
        )}
        <button className="btn btn-secondary" type="button" onClick={check}>Check match</button>
      </>}
      {match && (
        <div role="status">
          <p>{match.matched ? "Everything received has been billed at the ordered price." : "Not matched yet:"}</p>
          <table className="crm-table"><thead><tr><th>Item</th><th>Ordered</th><th>Received</th><th>Billed</th><th>Ordered price</th><th>Billed price</th><th>Issue</th></tr></thead>
            <tbody>{match.lines.map((l) => <tr key={l.item}><td>{l.item}</td><td>{l.ordered}</td><td>{l.received}</td><td>{l.billed}</td><td>{l.orderedPrice}</td><td>{l.billedPrice ?? "—"}</td><td>{l.issues.map((i) => ISSUE[i] || i).join(", ") || "OK"}</td></tr>)}</tbody></table>
          {match.discardedDrafts > 0 && <p className="muted">{match.discardedDrafts} draft bill(s) made from this order were discarded in Accounting.</p>}
        </div>
      )}
    </section>
  );
}
