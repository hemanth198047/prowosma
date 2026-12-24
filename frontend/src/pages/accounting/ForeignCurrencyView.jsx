import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { getAccounts, importExchangeRates, listExchangeRates, postForeignJournal, revalueForeign, setExchangeRate } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";

const msg = (err, fallback) => err?.response?.data?.message || fallback;
const today = () => new Date().toISOString().slice(0, 10);

/** Exchange rates, entries typed in another currency, and revaluation. Invoices, bills and payments are still in the base currency. */
export default function ForeignCurrencyView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [rates, setRates] = useState([]);
  const [accounts, setAccounts] = useState([]);
  const [error, setError] = useState(false);
  const [rate, setRate] = useState({ currency: "", date: today(), rate: "", source: "" });
  const [entry, setEntry] = useState({ currency: "", date: today(), memo: "", debitAccount: "", creditAccount: "", amount: "" });
  const [rev, setRev] = useState({ currency: "", asOf: today(), gainLoss: "", reverseOn: "" });
  const [result, setResult] = useState(null);
  const [imp, setImp] = useState({ csv: "", source: "" });
  const [impResult, setImpResult] = useState(null);

  const load = useCallback(async () => {
    try { setError(false); const [r, a] = await Promise.all([listExchangeRates(), getAccounts()]); setRates(r); setAccounts(a.filter((x) => !x.group)); }
    catch { setError(true); }
  }, []);
  useEffect(() => { load(); }, [load]);

  async function saveRate(e) {
    e.preventDefault();
    try { await setExchangeRate({ ...rate, currency: rate.currency.toUpperCase(), rate: rate.rate }); show("Rate saved.", "success"); setRate({ ...rate, rate: "", source: "" }); load(); }
    catch (err) { show(msg(err, "The rate wasn't saved."), "error"); }
  }
  async function importRates(e) {
    e.preventDefault();
    try {
      const r = await importExchangeRates({ csv: imp.csv, source: imp.source });
      setImpResult(r);
      if (!r.errors?.length) { show(`${r.imported} rate(s) saved, ${r.unchanged} already there.`, "success"); setImp({ csv: "", source: imp.source }); load(); }
      else show("Nothing was imported. Fix the lines below and try again.", "error");
    } catch (err) { setImpResult(null); show(msg(err, "The rates weren't imported."), "error"); }
  }
  async function postEntry(e) {
    e.preventDefault();
    const a = entry.amount;
    try {
      await postForeignJournal({ currency: entry.currency.toUpperCase(), date: entry.date, memo: entry.memo,
        lines: [{ accountId: entry.debitAccount, debit: a }, { accountId: entry.creditAccount, credit: a }] });
      show("Entry posted. Both the foreign and the base amounts are kept.", "success"); setEntry({ ...entry, amount: "", memo: "" });
    } catch (err) { show(msg(err, "The entry wasn't posted."), "error"); }
  }
  async function revalue(e) {
    e.preventDefault();
    try {
      const r = await revalueForeign({ currency: rev.currency.toUpperCase(), asOf: rev.asOf, unrealisedAccountId: rev.gainLoss, reverseOn: rev.reverseOn || undefined });
      setResult(r);
      show(!r.unrealisedPosted && !r.realisedPosted ? "Nothing to adjust: the books are already at that day's rate." : "Revaluation posted.", "success");
    } catch (err) { show(msg(err, "The revaluation wasn't posted."), "error"); }
  }
  const sel = (value, onChange, label, only) => (
    <label>{label}<select value={value} onChange={(e) => onChange(e.target.value)} required>
      <option value="">Choose…</option>
      {accounts.filter((a) => !only || only.includes(a.rootType)).map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}
    </select></label>
  );
  const canPost = can("POST_JOURNAL"), canRate = can("MANAGE_ACCOUNTS");
  return (
    <div>
      <p className="crm-muted">Rates need a source and are never guessed: an entry dated before the first rate, or more than 31 days after the latest one, is refused.</p>
      {error && <p role="alert" className="crm-error">Couldn't load exchange rates.</p>}
      <h3>Exchange rates</h3>
      {canRate && (
        <form onSubmit={saveRate} aria-label="Add exchange rate" className="crm-toolbar">
          <label>Currency<input value={rate.currency} maxLength={3} onChange={(e) => setRate({ ...rate, currency: e.target.value })} required /></label>
          <label>Date<input type="date" value={rate.date} onChange={(e) => setRate({ ...rate, date: e.target.value })} required /></label>
          <label>Rate (base per 1)<input inputMode="decimal" value={rate.rate} onChange={(e) => setRate({ ...rate, rate: e.target.value })} required /></label>
          <label>Source<input value={rate.source} onChange={(e) => setRate({ ...rate, source: e.target.value })} required /></label>
          <button className="btn-primary" type="submit">Save rate</button>
        </form>
      )}
      {canRate && (
        <details>
          <summary>Import several rates at once</summary>
          <form onSubmit={importRates} aria-label="Import exchange rates">
            <p className="crm-muted">One rate per line as currency,date,rate (for example USD,2026-03-01,83.25). A header line is fine. If any line is wrong, nothing is saved.</p>
            <label>Rates<textarea rows={6} value={imp.csv} onChange={(e) => setImp({ ...imp, csv: e.target.value })} required /></label>
            <label>Source of these rates<input value={imp.source} onChange={(e) => setImp({ ...imp, source: e.target.value })} required /></label>
            <button className="btn-primary" type="submit">Import rates</button>
          </form>
          {impResult?.errors?.length > 0 && <ul role="alert" className="crm-error">{impResult.errors.map((x) => <li key={x}>{x}</li>)}</ul>}
        </details>
      )}
      <table className="crm-table">
        <thead><tr><th>Currency</th><th>Date</th><th>Rate</th><th>Source</th></tr></thead>
        <tbody>
          {rates.map((r) => <tr key={r.id}><td>{r.currency}</td><td>{r.date}</td><td>{r.rate}</td><td>{r.source}</td></tr>)}
          {!rates.length && !error && <tr><td colSpan={4} className="crm-muted">No rates yet.</td></tr>}
        </tbody>
      </table>
      {canPost && (
        <>
          <h3>Entry in another currency</h3>
          <form onSubmit={postEntry} aria-label="Foreign currency entry" className="crm-toolbar">
            <label>Currency<input value={entry.currency} maxLength={3} onChange={(e) => setEntry({ ...entry, currency: e.target.value })} required /></label>
            <label>Date<input type="date" value={entry.date} onChange={(e) => setEntry({ ...entry, date: e.target.value })} required /></label>
            <label>Memo<input value={entry.memo} onChange={(e) => setEntry({ ...entry, memo: e.target.value })} required /></label>
            {sel(entry.debitAccount, (v) => setEntry({ ...entry, debitAccount: v }), "Debit account")}
            {sel(entry.creditAccount, (v) => setEntry({ ...entry, creditAccount: v }), "Credit account")}
            <label>Amount (in that currency)<input inputMode="decimal" value={entry.amount} onChange={(e) => setEntry({ ...entry, amount: e.target.value })} required /></label>
            <button className="btn-primary" type="submit">Post entry</button>
          </form>
          <h3>Revalue a currency</h3>
          <p className="crm-muted">Brings asset and liability balances held in that currency to the rate on the chosen day. A balance settled to zero but left with a base amount is booked as a realised difference, which can't be reversed.</p>
          <form onSubmit={revalue} aria-label="Revalue currency" className="crm-toolbar">
            <label>Currency<input value={rev.currency} maxLength={3} onChange={(e) => setRev({ ...rev, currency: e.target.value })} required /></label>
            <label>As of<input type="date" value={rev.asOf} onChange={(e) => setRev({ ...rev, asOf: e.target.value })} required /></label>
            {sel(rev.gainLoss, (v) => setRev({ ...rev, gainLoss: v }), "Gain / loss account", ["INCOME", "EXPENSE"])}
            <label>Reverse on (optional)<input type="date" value={rev.reverseOn} onChange={(e) => setRev({ ...rev, reverseOn: e.target.value })} /></label>
            <button className="btn-primary" type="submit">Revalue</button>
          </form>
          {result && <p role="status">Rate used: {result.rate} (dated {result.rateDate}). {result.unrealisedPosted ? "Unrealised entry posted. " : ""}{result.realisedPosted ? "Realised difference posted." : ""}</p>}
        </>
      )}
    </div>
  );
}
