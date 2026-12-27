import { useEffect, useState } from "react";
import { getCashFlow } from "../../api/accounting";
import CsvButton from "./CsvButton";
import FileButtons from "./FileButtons";
import { N } from "./csv";
import { digits, fmt, today } from "./accHelpers";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

export default function CashFlowView() {
  const year = today().slice(0, 4);
  const [from, setFrom] = useState(`${year}-01-01`);
  const [to, setTo] = useState(today());
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  async function run(e) {
    e?.preventDefault(); setError("");
    try { setData(await getCashFlow({ from, to })); }
    catch (err) { setData(null); setError(errText(err, "Couldn't run the cash flow statement.")); }
  }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { run(); }, []);
  const d = digits(data?.currency);
  return (
    <div>
      <form className="crm-toolbar" onSubmit={run} aria-label="Cash flow filters">
        <label>From <input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></label>
        <label>To <input type="date" value={to} onChange={(e) => setTo(e.target.value)} /></label>
        <button className="btn btn-primary" type="submit">Run</button>
        {data && <CsvButton filename={`cash-flow-${data.from}-to-${data.to}.csv`} rows={() => [["Section", "Code", "Account", "Amount"], ["", "", "Opening cash", N(data.opening)], ...data.sections.flatMap((s) => [...s.rows.map((r) => [s.title, r.code, r.name, N(r.amount)]), [s.title, "", `Net cash from ${s.title.toLowerCase()}`, N(s.total)]]), ["", "", "Net change in cash", N(data.netChange)], ["", "", "Closing cash", N(data.closing)]]} />}
        {data && <FileButtons report="cash-flow" params={{ from: data.from, to: data.to }} />}
      </form>
      {error && <p role="alert" className="crm-error">{error}{/Setup/.test(error) ? "" : ""}</p>}
      {data && (
        <>
          <table className="crm-table">
            <caption className="crm-muted">Cash received and paid, {data.from} to {data.to} ({data.currency}). Moves between your own cash accounts are left out.</caption>
            <tbody>
              <tr><th colSpan={2}>Opening cash</th><th className="acc-num">{fmt(data.opening, d)}</th></tr>
              {data.sections.map((s) => (
                <FlowSection key={s.key} s={s} d={d} />
              ))}
            </tbody>
            <tfoot>
              <tr><th colSpan={2}>Net change in cash</th><th className="acc-num">{fmt(data.netChange, d)}</th></tr>
              <tr><th colSpan={2}>Closing cash</th><th className="acc-num">{fmt(data.closing, d)}</th></tr>
            </tfoot>
          </table>
          <p role="status" className={"acc-balance " + (data.reconciled ? "ok" : "bad")}>{data.reconciled ? "Opening cash plus the net change equals closing cash." : "Opening cash plus the net change doesn't equal closing cash. Please report this."}</p>
        </>
      )}
    </div>
  );
}

function FlowSection({ s, d }) {
  return (
    <>
      <tr><th colSpan={3}>{s.title}</th></tr>
      {s.rows.map((r) => <tr key={r.accountId}><td>{r.code}</td><td>{r.name}</td><td className="acc-num">{fmt(r.amount, d)}</td></tr>)}
      {!s.rows.length && <tr><td colSpan={3} className="crm-muted">Nothing in this period.</td></tr>}
      <tr><td colSpan={2}><strong>Net cash from {s.title.toLowerCase()}</strong></td><td className="acc-num"><strong>{fmt(s.total, d)}</strong></td></tr>
    </>
  );
}
