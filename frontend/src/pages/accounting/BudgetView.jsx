import { useEffect, useState } from "react";
import { getBudgetVsActual } from "../../api/accounting";
import { digits, fmt, today } from "./accHelpers";

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
const label = (ym) => { const [y, m] = String(ym).split("-"); return `${MONTHS[Number(m) - 1]} ${y}`; };

/** The budget published from an approved plan in Business planning, against the posted profit and loss. Reading only: nothing here posts to the ledger. */
export default function BudgetView() {
  const [year, setYear] = useState(Number(today().slice(0, 4)));
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  async function run(e) {
    e?.preventDefault(); setError("");
    try { setData(await getBudgetVsActual({ year })); }
    catch (err) { setData(null); setError(err?.response?.status === 404 ? `No budget has been published for ${year}. Approve a plan in Business planning and publish it as the budget.` : err?.response?.data?.message || "Couldn't load the budget."); }
  }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { run(); }, []);
  const d = digits(data?.currency);
  return (
    <div>
      <form className="crm-toolbar" onSubmit={run} aria-label="Budget filters">
        <label>Year <input type="number" min={2000} max={2100} value={year} onChange={(e) => setYear(Number(e.target.value))} /></label>
        <button className="btn btn-primary" type="submit">Show</button>
      </form>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {data && (
        <table className="crm-table">
          <caption className="crm-muted">Budget {data.year} from {data.budgetFrom} ({data.currency}). Months that have not ended show the budget only. Spending is the posted expense accounts, including depreciation.</caption>
          <thead><tr><th>Month</th><th className="acc-num">Budget revenue</th><th className="acc-num">Actual revenue</th><th className="acc-num">Difference</th><th className="acc-num">Budget spending</th><th className="acc-num">Actual spending</th><th className="acc-num">Difference</th></tr></thead>
          <tbody>
            {data.months.map((m) => (
              <tr key={m.calendar}><td>{label(m.calendar)}</td><td className="acc-num">{fmt(m.budgetRevenue, d)}</td><td className="acc-num">{m.actualRevenue == null ? "" : fmt(m.actualRevenue, d)}</td><td className="acc-num">{m.revenueVariance == null ? "" : fmt(m.revenueVariance, d)}</td>
                <td className="acc-num">{fmt(m.budgetExpense, d)}</td><td className="acc-num">{m.actualExpense == null ? "" : fmt(m.actualExpense, d)}</td><td className="acc-num">{m.expenseVariance == null ? "" : fmt(m.expenseVariance, d)}</td></tr>
            ))}
          </tbody>
          <tfoot><tr><th>To date</th><th className="acc-num">{fmt(data.toDate.budgetRevenue, d)}</th><th className="acc-num">{fmt(data.toDate.actualRevenue, d)}</th><th className="acc-num">{fmt(data.toDate.revenueVariance, d)}</th><th className="acc-num">{fmt(data.toDate.budgetExpense, d)}</th><th className="acc-num">{fmt(data.toDate.actualExpense, d)}</th><th className="acc-num">{fmt(data.toDate.expenseVariance, d)}</th></tr></tfoot>
        </table>
      )}
    </div>
  );
}
