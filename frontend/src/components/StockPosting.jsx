import { useEffect, useState } from "react";
import { getInvWarehouses, invPostMonth, invPostingAccounts, invPostingHistory, invReverseMonth, invSaveStockAccounts, invSavePostingAccounts, invStockAccounts } from "../api/ops";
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
  const [own, setOwn] = useState({ byCategory: {}, byWarehouse: {} });
  const [whs, setWhs] = useState([]);
  const [row, setRow] = useState({ kind: "category", key: "", accountId: "" });
  const [rev, setRev] = useState(null);
  const [msg, setMsg] = useState(""), [err, setErr] = useState(""), [busy, setBusy] = useState(false);
  const loadHistory = () => invPostingHistory().then(setHistory).catch(() => setHistory([]));
  useEffect(() => {
    let live = true;
    Promise.all([invPostingAccounts(), getAccounts()]).then(([cur, a]) => { if (live) { setPick(cur); setState({ accounts: a.filter((x) => !x.group && x.active !== false) }); } }).catch(() => { if (live) setState(false); });
    loadHistory();
    invStockAccounts().then((o) => { if (live) setOwn({ byCategory: o.byCategory || {}, byWarehouse: o.byWarehouse || {} }); }).catch(() => {});
    getInvWarehouses().then((w) => { if (live) setWhs(w); }).catch(() => {});
    return () => { live = false; };
  }, []);
  if (state === null) return <p role="status">Loading…</p>;
  if (state === false) return <p role="alert">Couldn't load the accounting accounts. Accounting may be off, or you may not have an accounting role.</p>;
  async function save(e) { e.preventDefault(); setErr(""); setMsg(""); try { setPick(await invSavePostingAccounts(pick)); setMsg("Accounts saved."); } catch (x) { setErr(say(x, "The accounts weren't saved.")); } }
  async function saveOwn(next) { setErr(""); setMsg(""); try { setOwn(await invSaveStockAccounts(next)); setMsg("Stock accounts saved."); return true; } catch (x) { setErr(say(x, "The stock accounts weren't saved.")); return false; } }
  async function addRow(e) {
    e.preventDefault();
    const next = { byCategory: { ...own.byCategory }, byWarehouse: { ...own.byWarehouse } };
    (row.kind === "category" ? next.byCategory : next.byWarehouse)[row.key.trim()] = row.accountId;
    if (await saveOwn(next)) setRow({ ...row, key: "", accountId: "" });
  }
  function dropRow(kind, key) { const next = { byCategory: { ...own.byCategory }, byWarehouse: { ...own.byWarehouse } }; delete next[kind][key]; saveOwn(next); }
  async function reverse(e) {
    e.preventDefault(); setErr(""); setMsg("");
    try { await invReverseMonth({ month: rev.month, reason: rev.reason, date: rev.date || undefined }); setMsg(`${rev.month} reversed. It can be posted again.`); setRev(null); loadHistory(); }
    catch (x) { setErr(say(x, "The month wasn't reversed.")); }
  }
  const acctName = (id) => { const a = state.accounts.find((x) => x.id === id); return a ? `${a.code} ${a.name}` : id; };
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
      <form aria-label="Own stock accounts" onSubmit={addRow}>
        <p className="muted">Optional. A category or a warehouse can have its own stock account; anything else uses the stock account above. A warehouse's account wins over its category's. Transfers between warehouses with different accounts move value between them.</p>
        <ul>
          {Object.entries(own.byCategory).map(([k, v]) => <li key={`c${k}`}>Category {k}: {acctName(v)} <button className="btn btn-secondary" type="button" onClick={() => dropRow("byCategory", k)}>Remove category {k}</button></li>)}
          {Object.entries(own.byWarehouse).map(([k, v]) => <li key={`w${k}`}>Warehouse {whs.find((w) => w.id === k)?.name || k}: {acctName(v)} <button className="btn btn-secondary" type="button" onClick={() => dropRow("byWarehouse", k)}>Remove warehouse {whs.find((w) => w.id === k)?.name || k}</button></li>)}
        </ul>
        <label>For<select value={row.kind} onChange={(e) => setRow({ kind: e.target.value, key: "", accountId: row.accountId })}><option value="category">An item category</option><option value="warehouse">A warehouse</option></select></label>
        {row.kind === "category"
          ? <label>Category name<input required maxLength={80} value={row.key} onChange={(e) => setRow({ ...row, key: e.target.value })} /></label>
          : <label>Warehouse<select required value={row.key} onChange={(e) => setRow({ ...row, key: e.target.value })}><option value="">Choose…</option>{whs.map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}</select></label>}
        <label>Stock account<select required value={row.accountId} onChange={(e) => setRow({ ...row, accountId: e.target.value })}><option value="">Choose…</option>{state.accounts.filter((a) => a.rootType === "ASSET").map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}</select></label>
        <button className="btn" type="submit">Add stock account</button>
      </form>
      <form aria-label="Post stock month" onSubmit={run}>
        <p className="muted">Receipts debit stock and credit the clearing account (book the supplier bill against that clearing account). Issues debit cost of goods and credit stock at the average cost. Count differences go to the adjustment account. Transfers move no value. Only a finished month can be posted, once; months are UTC calendar months.</p>
        <label>Month<input type="month" required value={month} onChange={(e) => { setMonth(e.target.value); setMsg(""); }} /></label>
        <button className="btn" type="submit" disabled={busy}>Post month</button>
      </form>
      {err && <p role="alert" className="crm-error">{err}</p>}
      {msg && <p role="status">{msg}</p>}
      {history.length > 0 && <table className="crm-table"><thead><tr><th>Month</th><th>Received</th><th>Issued</th><th>Journal</th><th /></tr></thead>
        <tbody>{history.map((h) => <tr key={h.id}><td>{h.month}</td><td>{h.received}</td><td>{h.issued}</td><td>{h.entryLabel}</td>
          <td>{h.reversed ? <span className="muted">Reversed{h.reversalReason ? `: ${h.reversalReason}` : ""}</span> : <button className="btn btn-secondary" type="button" onClick={() => setRev({ month: h.month, reason: "", date: "" })}>Reverse {h.month}</button>}</td></tr>)}</tbody></table>}
      {rev && <form aria-label="Reverse a posted month" onSubmit={reverse}>
        <p className="muted">Posts a mirror entry in Accounting and lets the month be posted again. The stock movements are not changed. The entry date must fall in an open period.</p>
        <label>Why<input required minLength={5} maxLength={300} value={rev.reason} onChange={(e) => setRev({ ...rev, reason: e.target.value })} /></label>
        <label>Reversal date (blank is today)<input type="date" value={rev.date} onChange={(e) => setRev({ ...rev, date: e.target.value })} /></label>
        <button className="btn" type="submit">Reverse {rev.month}</button> <button className="btn btn-secondary" type="button" onClick={() => setRev(null)}>Cancel</button>
      </form>}
    </details>
  );
}
