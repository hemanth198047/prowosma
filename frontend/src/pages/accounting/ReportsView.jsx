import { downloadCsv } from "./csv";
import { useEffect, useState } from "react";
import { getAccounts, getAccSettings, getBalanceSheet, getLedger, getProfitAndLoss, getTrialBalance } from "../../api/accounting";
import { digits, fmt, ROOT_LABEL, today } from "./accHelpers";
import CsvButton from "./CsvButton";
import FileButtons from "./FileButtons";
import { N } from "./csv";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

const PAGE = 500;
export function LedgerView() {
  const [accounts, setAccounts] = useState([]);
  const [currency, setCurrency] = useState("INR");
  const [accountId, setAccountId] = useState("");
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [data, setData] = useState(null);
  const [error, setError] = useState("");

  useEffect(() => {
    (async () => {
      try {
        const [a, s] = await Promise.all([getAccounts(true), getAccSettings()]);
        setAccounts(a.filter((x) => !x.group)); setCurrency(s.baseCurrency || "INR");
      } catch { setError("Couldn't load the accounts."); }
    })();
  }, []);

  async function load(page) {
    setError("");
    try { setData(await getLedger({ accountId, from: from || undefined, to: to || undefined, page, size: PAGE })); }
    catch (err) { setError(errText(err, "Couldn't run the ledger.")); }
  }
  function run(e) { e.preventDefault(); setData(null); return load(0); }
  /** The CSV holds every row of the range, fetched page by page, not just the page on screen. */
  async function exportAll() {
    setError("");
    try {
      const all = []; let first = null;
      for (let p = 0; ; p++) {
        const part = await getLedger({ accountId, from: from || undefined, to: to || undefined, page: p, size: 5000 });
        first = first || part; all.push(...part.rows);
        if ((p + 1) * part.size >= part.totalRows) break;
      }
      downloadCsv(`general-ledger-${first.account.code}.csv`, [["Date", "Entry", "Memo", "Description", "Debit", "Credit", "Balance"], ["", "", "", "Opening balance", "", "", N(first.opening)], ...all.map((r) => [r.date, r.label, r.memo, r.description, N(r.debit), N(r.credit), N(r.balance)]), ["", "", "", "Closing balance", N(first.totalDebit), N(first.totalCredit), N(first.closing)]]);
    } catch (err) { setError(errText(err, "Couldn't export the ledger.")); }
  }
  const d = digits(currency);
  return (
    <div>
      <form className="crm-toolbar" onSubmit={run} aria-label="General ledger filters">
        <select aria-label="Account" value={accountId} onChange={(e) => setAccountId(e.target.value)} required>
          <option value="">Choose an account</option>
          {accounts.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
        </select>
        <label>From <input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></label>
        <label>To <input type="date" value={to} onChange={(e) => setTo(e.target.value)} /></label>
        <button className="btn btn-primary" type="submit" disabled={!accountId}>Run</button>
        {data && <button className="btn" type="button" onClick={exportAll}>Download CSV (all rows)</button>}
      </form>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {data && (
        <table className="crm-table">
          <caption className="crm-muted">{data.account.code} · {data.account.name} ({currency})</caption>
          <thead><tr><th>Date</th><th>Entry</th><th>Memo</th><th className="acc-num">Debit</th><th className="acc-num">Credit</th><th className="acc-num">Balance</th></tr></thead>
          <tbody>
            <tr><td colSpan={5}>Opening balance</td><td className="acc-num">{fmt(data.opening, d)}</td></tr>
            {data.rows.map((r, i) => (
              <tr key={i}><td>{r.date}</td><td>{r.label}</td><td>{r.description || r.memo}</td><td className="acc-num">{r.debit && Number(r.debit) ? fmt(r.debit, d) : ""}</td><td className="acc-num">{r.credit && Number(r.credit) ? fmt(r.credit, d) : ""}</td><td className="acc-num">{fmt(r.balance, d)}</td></tr>
            ))}
          </tbody>
          <tfoot><tr><th colSpan={3}>Totals / closing (whole range)</th><th className="acc-num">{fmt(data.totalDebit, d)}</th><th className="acc-num">{fmt(data.totalCredit, d)}</th><th className="acc-num">{fmt(data.closing, d)}</th></tr></tfoot>
        </table>
      )}
      {data && data.totalRows > PAGE && (
        <div className="crm-toolbar" aria-label="Ledger pages">
          <button className="btn btn-secondary" type="button" disabled={data.page === 0} onClick={() => load(data.page - 1)}>Previous</button>
          <span className="crm-muted">Rows {data.page * data.size + 1}&ndash;{Math.min((data.page + 1) * data.size, data.totalRows)} of {data.totalRows}</span>
          <button className="btn btn-secondary" type="button" disabled={(data.page + 1) * data.size >= data.totalRows} onClick={() => load(data.page + 1)}>Next</button>
        </div>
      )}
    </div>
  );
}

export function TrialBalanceView() {
  const [asOf, setAsOf] = useState(today());
  const [includeZero, setIncludeZero] = useState(false);
  const [data, setData] = useState(null);
  const [error, setError] = useState("");

  async function run(e) {
    e?.preventDefault();
    setError("");
    try { setData(await getTrialBalance({ asOf, includeZero })); }
    catch (err) { setData(null); setError(errText(err, "Couldn't run the trial balance.")); }
  }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { run(); }, []);
  const d = digits(data?.currency);
  return (
    <div>
      <form className="crm-toolbar" onSubmit={run} aria-label="Trial balance filters">
        <label>As of <input type="date" value={asOf} onChange={(e) => setAsOf(e.target.value)} /></label>
        <label><input type="checkbox" checked={includeZero} onChange={(e) => setIncludeZero(e.target.checked)} /> Include zero balances</label>
        <button className="btn btn-primary" type="submit">Run</button>
        {data && <CsvButton filename={`trial-balance-${data.asOf}.csv`} rows={() => [["Code", "Account", "Type", "Debit", "Credit"], ...data.rows.map((r) => [r.code, r.name, ROOT_LABEL[r.rootType], N(r.debit), N(r.credit)]), ["", "Total", "", N(data.totalDebit), N(data.totalCredit)]]} />}
        {data && <FileButtons report="trial-balance" params={{ asOf: data.asOf }} />}
      </form>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {data && (
        <>
          <table className="crm-table">
            <thead><tr><th>Code</th><th>Account</th><th>Type</th><th className="acc-num">Debit</th><th className="acc-num">Credit</th></tr></thead>
            <tbody>
              {data.rows.map((r) => <tr key={r.accountId}><td>{r.code}</td><td>{r.name}</td><td>{ROOT_LABEL[r.rootType]}</td><td className="acc-num">{Number(r.debit) ? fmt(r.debit, d) : ""}</td><td className="acc-num">{Number(r.credit) ? fmt(r.credit, d) : ""}</td></tr>)}
              {!data.rows.length && <tr><td colSpan={5} className="crm-muted">No postings up to this date.</td></tr>}
            </tbody>
            <tfoot><tr><th colSpan={3}>Total ({data.currency})</th><th className="acc-num">{fmt(data.totalDebit, d)}</th><th className="acc-num">{fmt(data.totalCredit, d)}</th></tr></tfoot>
          </table>
          <p role="status" className={"acc-balance " + (data.balanced ? "ok" : "bad")}>{data.balanced ? "Debits equal credits." : "Debits and credits differ. Please report this."}</p>
        </>
      )}
    </div>
  );
}

function SectionRows({ title, section, d }) {
  return (
    <>
      <tr><th colSpan={3}>{title}</th></tr>
      {section.rows.map((r) => <tr key={r.accountId}><td>{r.code}</td><td>{r.name}</td><td className="acc-num">{fmt(r.amount, d)}</td></tr>)}
      {!section.rows.length && <tr><td colSpan={3} className="crm-muted">Nothing posted.</td></tr>}
      <tr><th colSpan={2}>Total {title.toLowerCase()}</th><th className="acc-num">{fmt(section.total, d)}</th></tr>
    </>
  );
}

export function ProfitAndLossView() {
  const year = today().slice(0, 4);
  const [from, setFrom] = useState(`${year}-01-01`);
  const [to, setTo] = useState(today());
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  async function run(e) {
    e?.preventDefault();
    setError("");
    try { setData(await getProfitAndLoss({ from, to })); }
    catch (err) { setData(null); setError(errText(err, "Couldn't run the profit and loss report.")); }
  }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { run(); }, []);
  const d = digits(data?.currency);
  return (
    <div>
      <form className="crm-toolbar" onSubmit={run} aria-label="Profit and loss filters">
        <label>From <input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></label>
        <label>To <input type="date" value={to} onChange={(e) => setTo(e.target.value)} /></label>
        <button className="btn btn-primary" type="submit">Run</button>
        {data && <CsvButton filename={`profit-and-loss-${data.from}-to-${data.to}.csv`} rows={() => [["Section", "Code", "Account", "Amount"], ...data.income.rows.map((r) => ["Income", r.code, r.name, N(r.amount)]), ["Income", "", "Total income", N(data.income.total)], ...data.expense.rows.map((r) => ["Expenses", r.code, r.name, N(r.amount)]), ["Expenses", "", "Total expenses", N(data.expense.total)], ["", "", Number(data.netProfit) < 0 ? "Net loss" : "Net profit", N(data.netProfit)]]} />}
        {data && <FileButtons report="profit-and-loss" params={{ from: data.from, to: data.to }} />}
      </form>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {data && (
        <table className="crm-table">
          <caption className="crm-muted">{data.from} to {data.to} ({data.currency})</caption>
          <tbody>
            <SectionRows title="Income" section={data.income} d={d} />
            <SectionRows title="Expenses" section={data.expense} d={d} />
          </tbody>
          <tfoot><tr><th colSpan={2}>{Number(data.netProfit) < 0 ? "Net loss" : "Net profit"}</th><th className="acc-num">{fmt(data.netProfit, d)}</th></tr></tfoot>
        </table>
      )}
    </div>
  );
}

export function BalanceSheetView() {
  const [asOf, setAsOf] = useState(today());
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  async function run(e) {
    e?.preventDefault();
    setError("");
    try { setData(await getBalanceSheet({ asOf })); }
    catch (err) { setData(null); setError(errText(err, "Couldn't run the balance sheet.")); }
  }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { run(); }, []);
  const d = digits(data?.currency);
  return (
    <div>
      <form className="crm-toolbar" onSubmit={run} aria-label="Balance sheet filters">
        <label>As of <input type="date" value={asOf} onChange={(e) => setAsOf(e.target.value)} /></label>
        <button className="btn btn-primary" type="submit">Run</button>
        {data && <CsvButton filename={`balance-sheet-${data.asOf}.csv`} rows={() => [["Section", "Code", "Account", "Amount"], ...[["Assets", data.assets], ["Liabilities", data.liabilities], ["Equity", data.equity]].flatMap(([n, s]) => [...s.rows.map((r) => [n, r.code, r.name, N(r.amount)]), [n, "", `Total ${n.toLowerCase()}`, N(s.total)]]), ["Equity", "", "Current earnings", N(data.earnings)], ["", "", "Total liabilities and equity", N(data.totalLiabilitiesAndEquity)]]} />}
        {data && <FileButtons report="balance-sheet" params={{ asOf: data.asOf }} />}
      </form>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {data && (
        <>
          <table className="crm-table">
            <caption className="crm-muted">As of {data.asOf} ({data.currency})</caption>
            <tbody>
              <SectionRows title="Assets" section={data.assets} d={d} />
              <SectionRows title="Liabilities" section={data.liabilities} d={d} />
              <SectionRows title="Equity" section={data.equity} d={d} />
              <tr><td /><td>Earnings not yet closed to equity</td><td className="acc-num">{fmt(data.earnings, d)}</td></tr>
            </tbody>
            <tfoot><tr><th colSpan={2}>Total liabilities and equity</th><th className="acc-num">{fmt(data.totalLiabilitiesAndEquity, d)}</th></tr></tfoot>
          </table>
          <p role="status" className={"acc-balance " + (data.balanced ? "ok" : "bad")}>{data.balanced ? "Assets equal liabilities plus equity." : "Assets and liabilities plus equity differ. Please report this."}</p>
        </>
      )}
    </div>
  );
}
