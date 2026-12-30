import { useCallback, useEffect, useState } from "react";
import { getPeriodBalances, rebuildPeriodBalances, verifyPeriodBalances } from "../../api/accounting";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/**
 * Stored month-by-month account balances (ACC-012). They only cover months on or before the lock date, speed up the trial balance and balance sheet, and are checked against the ledger on request.
 * A month goes stale if an entry is added to it; reports then read the ledger directly until it is rebuilt.
 */
export default function PeriodBalances({ manage }) {
  const [st, setSt] = useState(null);
  const [msg, setMsg] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const load = useCallback(async () => { try { setSt(await getPeriodBalances()); } catch (e) { setErr(errText(e, "Couldn't load the stored balances.")); } }, []);
  useEffect(() => { load(); }, [load]);
  async function act(fn, done) {
    setBusy(true); setErr(""); setMsg("");
    try { const r = await fn(); if (r?.checked != null) setMsg(r.ok ? `Checked ${r.checked} months: all match the ledger.` : `Differences in: ${r.differences.join(", ")}. Those months are no longer used. Rebuild to refresh them.`); else setMsg(done); await load(); }
    catch (e) { setErr(errText(e, "That didn't work.")); }
    finally { setBusy(false); }
  }
  return (
    <section className="crm-panel" aria-label="Stored balances">
      <h3>Stored month balances</h3>
      <p className="crm-muted">Closed months (up to the lock date) can be stored so big ledgers report quickly. Covered through: {st?.coveredThrough || "nothing yet"}. Reports always give the same figures from the ledger if nothing is stored.</p>
      {manage && (
        <div className="crm-toolbar">
          <button className="btn btn-primary" type="button" disabled={busy} onClick={() => act(rebuildPeriodBalances, "Stored balances rebuilt.")}>Rebuild</button>
          <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => act(verifyPeriodBalances)}>Check against ledger</button>
        </div>
      )}
      {msg && <p role="status">{msg}</p>}
      {err && <p role="alert" className="crm-error">{err}</p>}
      {st?.months?.length > 0 && (
        <table className="crm-table"><thead><tr><th>Month</th><th>State</th><th className="acc-num">Entries</th></tr></thead>
          <tbody>{st.months.map((m) => <tr key={m.month}><td>{m.month}</td><td>{m.state}</td><td className="acc-num">{m.entryCount}</td></tr>)}</tbody></table>
      )}
    </section>
  );
}
