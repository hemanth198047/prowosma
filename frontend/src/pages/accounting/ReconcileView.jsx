import { useEffect, useMemo, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { completeReconciliation, getAccounts, getAccSettings, getReconCandidates, getReconHistory, undoReconciliation } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";
import StatementImport from "./StatementImport";
import { digits, fmt, fromMinor, signedMinor, today } from "./accHelpers";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

export default function ReconcileView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [accounts, setAccounts] = useState([]);
  const [currency, setCurrency] = useState("INR");
  const [accountId, setAccountId] = useState("");
  const [date, setDate] = useState(today());
  const [balance, setBalance] = useState("");
  const [data, setData] = useState(null);
  const [ticked, setTicked] = useState({});
  const [history, setHistory] = useState([]);
  const [error, setError] = useState("");
  const d = digits(currency);

  useEffect(() => {
    (async () => {
      try {
        const [a, s] = await Promise.all([getAccounts(), getAccSettings()]);
        setAccounts(a.filter((x) => x.rootType === "ASSET" && !x.group && x.active)); setCurrency(s.baseCurrency || "INR");
      } catch { setError("Couldn't load accounts."); }
    })();
  }, []);

  async function loadHistory(id) { try { setHistory(await getReconHistory(id)); } catch { setHistory([]); } }
  async function load(e) {
    e?.preventDefault(); setError("");
    if (!accountId) return setError("Choose a bank or cash account.");
    try { setData(await getReconCandidates(accountId, date)); setTicked({}); loadHistory(accountId); }
    catch (err) { setData(null); setError(errText(err, "Couldn't load the ledger lines.")); }
  }

  const closing = signedMinor(balance, d);
  const reconciled = data ? signedMinor(String(data.reconciledBalance), d) ?? 0n : 0n;
  const clearedMinor = useMemo(() => (data ? data.lines.reduce((a, l, i) => (ticked[`${l.entryId}#${l.lineIndex}`] ? a + (signedMinor(String(l.amount), d) ?? 0n) : a), 0n) : 0n), [data, ticked, d]);
  const count = Object.values(ticked).filter(Boolean).length;
  const diff = closing === null ? null : closing - (reconciled + clearedMinor);
  const canFinish = can("POST_JOURNAL") && count > 0 && diff === 0n;

  async function finish() {
    setError("");
    const lines = data.lines.filter((l) => ticked[`${l.entryId}#${l.lineIndex}`]).map((l) => ({ entryId: l.entryId, lineIndex: l.lineIndex }));
    try {
      await completeReconciliation(accountId, { statementDate: date, statementBalance: fromMinor(closing, d), lines });
      show("Reconciliation completed.", "success"); setBalance(""); await load();
    } catch (err) { setError(errText(err, "Couldn't complete the reconciliation.")); }
  }
  async function undo(r) {
    try { await undoReconciliation(r.id); show("Reconciliation undone.", "success"); await load(); }
    catch (err) { show(errText(err, "Couldn't undo this reconciliation."), "error"); }
  }
  const latestId = history.find((h) => h.status === "COMPLETED")?.id;

  return (
    <div>
      <form className="crm-toolbar" onSubmit={load} aria-label="Statement">
        <label>Bank or cash account
          <select value={accountId} onChange={(e) => { setAccountId(e.target.value); setData(null); setHistory([]); }}>
            <option value="">Choose an account</option>
            {accounts.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
          </select>
        </label>
        <label>Statement date<input type="date" value={date} onChange={(e) => setDate(e.target.value)} /></label>
        <label>Statement closing balance<input className="acc-num" inputMode="decimal" value={balance} onChange={(e) => setBalance(e.target.value)} placeholder="0.00" /></label>
        <button className="btn btn-primary" type="submit">Load lines</button>
      </form>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {data && (
        <>
          <table className="crm-table">
            <caption className="crm-muted">Ledger lines up to {data.statementDate} that aren't reconciled yet. Tick the ones on your statement.</caption>
            <thead><tr><th /><th>Date</th><th>Entry</th><th>Description</th><th className="acc-num">Amount ({currency})</th></tr></thead>
            <tbody>
              {data.lines.map((l) => {
                const k = `${l.entryId}#${l.lineIndex}`;
                return (
                  <tr key={k}>
                    <td><input type="checkbox" aria-label={`Tick ${l.entryLabel} ${l.description || l.memo || ""}`} checked={!!ticked[k]} onChange={(e) => setTicked({ ...ticked, [k]: e.target.checked })} /></td>
                    <td>{l.date}</td><td>{l.entryLabel}</td><td>{l.description || l.memo}</td><td className="acc-num">{fmt(l.amount, d)}</td>
                  </tr>
                );
              })}
              {!data.lines.length && <tr><td colSpan={5} className="crm-muted">Everything up to this date is already reconciled.</td></tr>}
            </tbody>
          </table>
          <dl className="crm-panel" aria-label="Reconciliation totals">
            <div><dt>Already reconciled</dt><dd>{fromMinor(reconciled, d)}</dd></div>
            <div><dt>Ticked now ({count})</dt><dd>{fromMinor(clearedMinor, d)}</dd></div>
            <div><dt>Statement closing balance</dt><dd>{closing === null ? "Enter a valid balance" : fromMinor(closing, d)}</dd></div>
            <div><dt>Difference</dt><dd data-testid="difference">{diff === null ? "—" : fromMinor(diff, d)}</dd></div>
          </dl>
          <button className="btn btn-primary" type="button" disabled={!canFinish} onClick={finish}>Finish reconciliation</button>
          {!can("POST_JOURNAL") && <p className="crm-muted">You can view reconciliations but not complete them.</p>}
          <h3>Past reconciliations</h3>
          <table className="crm-table">
            <thead><tr><th>Statement date</th><th className="acc-num">Closing balance</th><th className="acc-num">Lines</th><th>Status</th><th /></tr></thead>
            <tbody>
              {history.map((h) => (
                <tr key={h.id}>
                  <td>{h.statementDate}</td><td className="acc-num">{fmt(h.statementBalance, d)}</td><td className="acc-num">{h.items.length}</td><td>{h.status === "COMPLETED" ? "Completed" : "Undone"}</td>
                  <td>{h.id === latestId && can("MANAGE_PERIODS") && <button className="btn" type="button" onClick={() => undo(h)}>Undo</button>}</td>
                </tr>
              ))}
              {!history.length && <tr><td colSpan={5} className="crm-muted">None yet.</td></tr>}
            </tbody>
          </table>
        </>
      )}
      {accountId && can("POST_JOURNAL") && <StatementImport accountId={accountId} upTo={date} />}
    </div>
  );
}
