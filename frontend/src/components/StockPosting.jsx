import { useEffect, useState } from "react";
import { invPostMonth, invPostingAccounts, invPostingHistory, invSavePostingAccounts } from "../api/ops";
import { getAccounts } from "../api/accounting";

const FIELDS = [["stockAccountId", "Stock account (asset)", ["ASSET"]], ["clearingAccountId", "Stock clearing account (goods received, not yet billed)", ["LIABILITY"]],
  ["cogsAccountId", "Cost of goods account (expense)", ["EXPENSE"]], ["adjustmentAccountId", "Stock count adjustment account (expense)", ["EXPENSE"]],
  ["wipAccountId", "Work in progress account (asset, only if you make goods)", ["ASSET"]], ["conversionAccountId", "Production costs applied account (credited with labour and overhead)", ["EXPENSE", "LIABILITY"]]];
const lastMonth = () => { const d = new Date(); return new Date(d.getFullYear(), d.getMonth() - 1, 1).toISOString().slice(0, 7); };
const say = (x, f) => x?.response?.data?.message || f;

/** Month-end posting of stock value to accounting: receipts, issues and count differences, one journal per month, once only. */
export default function StockPosting() {
  const [state, setState] = useState(null);
  const [pick, setPick] = useState({});
  const [month, setMonth] = useState(lastMonth());
  const [history, setHistory] = useState([]);
  const [msg, setMsg] = useState(""), [err, setErr] = useState(""), [busy, setBusy] = useState(false);
  const loadHistory = () => invPostingHistory().then(setHistory).catch(() => setHistory([]));
  useEffect(() => {
    let live = true;
    Promise.all([invPostingAccounts(), getAccounts()]).then(([cur, a]) => { if (live) { setPick(cur); setState({ accounts: a.filter((x) => !x.group && x.active !== false) }); } }).catch(() => { if (live) setState(false); });
    loadHistory();
    return () => { live = false; };
  }, []);
  if (state === null) return <p role="status">Loading…</p>;
  if (state === false) return <p role="alert">Couldn't load the accounting accounts. Accounting may be off, or you may not have an accounting role.</p>;
  async function save(e) { e.preventDefault(); setErr(""); setMsg(""); try { setPick(await invSavePostingAccounts(pick)); setMsg("Accounts saved."); } catch (x) { setErr(say(x, "The accounts weren't saved.")); } }
  async function run(e) {
    e.preventDefault(); setErr(""); setMsg(""); setBusy(true);
    try { const r = await invPostMonth(month); setMsg(r.alreadyPosted ? `${r.month} was already posted. Nothing changed.` : `${r.month} posted: received ${r.received}, issued ${r.issued}, count gain ${r.countGain}, count loss ${r.countLoss}.`); loadHistory(); }
    catch (x) { setErr(say(x, "The month wasn't posted.")); } finally { setBusy(false); }
  }
  return (
    <details className="crm-panel">
      <summary>Post stock to accounting</summary>
      <form aria-label="Stock posting accounts" onSubmit={save}>
        {FIELDS.map(([k, label, roots]) => (
          <label key={k}>{label}<select value={pick[k] || ""} onChange={(e) => setPick({ ...pick, [k]: e.target.value })}><option value="">Not chosen</option>
            {state.accounts.filter((a) => roots.includes(a.rootType)).map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}</select></label>
        ))}
        <button className="btn" type="submit">Save accounts</button>
      </form>
      <form aria-label="Post stock month" onSubmit={run}>
        <p className="muted">Receipts debit stock and credit the clearing account (book the supplier bill against that clearing account). Issues debit cost of goods and credit stock at the average cost. Count differences go to the adjustment account. Transfers move no value. Only a finished month can be posted, once; months are UTC calendar months.</p>
        <label>Month<input type="month" required value={month} onChange={(e) => { setMonth(e.target.value); setMsg(""); }} /></label>
        <button className="btn" type="submit" disabled={busy}>Post month</button>
      </form>
      {err && <p role="alert" className="crm-error">{err}</p>}
      {msg && <p role="status">{msg}</p>}
      {history.length > 0 && <table className="crm-table"><thead><tr><th>Month</th><th>Received</th><th>Issued</th><th>Journal</th></tr></thead>
        <tbody>{history.map((h) => <tr key={h.id}><td>{h.month}</td><td>{h.received}</td><td>{h.issued}</td><td>{h.entryLabel}</td></tr>)}</tbody></table>}
    </details>
  );
}
