import { useEffect, useState } from "react";
import { sbInvoiceAct } from "../api/ops";
import { getAccounts, getCustomers } from "../api/accounting";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Makes a DRAFT sales invoice in Accounting from a subscription invoice. Nothing is posted; it is reviewed and issued in Accounting. */
export default function InvoiceToAccounting({ invoice, onClose, onDone }) {
  const [lists, setLists] = useState(null);
  const [failed, setFailed] = useState(false);
  const [pick, setPick] = useState({ customerId: "", accountId: "" });
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    let live = true;
    Promise.all([getCustomers(), getAccounts()]).then(([c, a]) => { if (live) setLists({ customers: c.filter((x) => x.active !== false), accounts: a.filter((x) => !x.group && x.active !== false && x.rootType === "INCOME") }); }).catch(() => { if (live) setFailed(true); });
    return () => { live = false; };
  }, []);
  async function submit(e) {
    e.preventDefault(); setError(""); setBusy(true);
    try { const r = await sbInvoiceAct(invoice.id, "draft-sales-invoice", pick); onDone(r.created ? "Draft invoice made in Accounting. Review and issue it there." : "That invoice already has a draft in Accounting."); }
    catch (x) { setError(errText(x, "The draft wasn't made.")); } finally { setBusy(false); }
  }
  if (failed) return <div role="alert" className="crm-error"><p>Couldn't load accounting customers and accounts. Accounting may be off, or you may not have an accounting role.</p><button className="btn btn-secondary" type="button" onClick={onClose}>Close</button></div>;
  if (!lists) return <p role="status">Loading…</p>;
  return (
    <form aria-label={`Send ${invoice.number} to accounting`} onSubmit={submit}>
      <h3>Send {invoice.number} to Accounting as a draft</h3>
      <label>Customer in Accounting<select value={pick.customerId} onChange={(e) => setPick({ ...pick, customerId: e.target.value })} required><option value="">Choose…</option>{lists.customers.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}</select></label>
      <label>Income account<select value={pick.accountId} onChange={(e) => setPick({ ...pick, accountId: e.target.value })} required><option value="">Choose…</option>{lists.accounts.map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}</select></label>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <button className="btn" type="submit" disabled={busy}>Make draft</button> <button className="btn btn-secondary" type="button" onClick={onClose}>Close</button>
    </form>
  );
}
