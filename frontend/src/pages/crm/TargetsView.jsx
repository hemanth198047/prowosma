import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { deleteTarget, getTargets, setTarget } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { money } from "./crmConfig";

const thisMonth = () => new Date().toISOString().slice(0, 7);

/** Sales targets for a month or quarter and how much has been won against each. */
export default function TargetsView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [period, setPeriod] = useState(thisMonth());
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  const [form, setForm] = useState({ subject: "team", currency: "INR", target: "" });
  const load = useCallback(() => getTargets(period).then((d) => { setData(d); setError(""); }).catch((e) => { setData(null); setError(apiErrorMessage(e, "Couldn't load targets.")); }), [period]);
  useEffect(() => { load(); }, [load]);

  const save = async (e) => {
    e.preventDefault();
    try { await setTarget({ period, subject: form.subject.trim() || "team", currency: form.currency, target: Number(form.target) }); show("Target saved", "success"); setForm({ ...form, target: "" }); load(); }
    catch (err) { show(apiErrorMessage(err, "Couldn't save the target."), "error"); }
  };
  const remove = (id) => deleteTarget(id).then(() => { show("Target removed", "success"); load(); }).catch((e) => show(apiErrorMessage(e, "Couldn't remove it."), "error"));

  return (
    <section aria-label="Sales targets">
      <label className="crm-field"><span>Period (2027-03 for a month, 2027-Q1 for a quarter)</span><input value={period} onChange={(e) => setPeriod(e.target.value.trim())} /></label>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {data && (
        <>
          <p className="crm-muted">{data.start} to {data.end} · {data.elapsedPct}% of the period has passed. Counts deals marked won with a close date in this period, in the target's currency.{data.partial && " Only the first 2,000 won deals were counted."}</p>
          {data.rows.length === 0 ? <p>No targets set for this period.</p> : (
            <table className="crm-table">
              <thead><tr><th scope="col">For</th><th scope="col">Target</th><th scope="col">Won</th><th scope="col">Deals</th><th scope="col">Reached</th>{can("FORECAST", "DELETE") && <th scope="col"><span className="sr-only">Actions</span></th>}</tr></thead>
              <tbody>{data.rows.map((r) => (
                <tr key={r.id}><td>{r.subject}</td><td>{money(r.target, r.currency)}</td><td>{money(r.won, r.currency)}</td><td>{r.dealsWon}</td>
                  <td>{r.attainmentPct == null ? "—" : `${r.attainmentPct}%`}{r.attainmentPct != null && <progress aria-label={`${r.subject} progress`} max="100" value={Math.min(100, r.attainmentPct)} />}</td>
                  {can("FORECAST", "DELETE") && <td><button type="button" className="btn-secondary" onClick={() => remove(r.id)}>Remove</button></td>}</tr>
              ))}</tbody>
            </table>
          )}
          {data.wonDealsNotInAnyTarget > 0 && <p className="crm-muted">{data.wonDealsNotInAnyTarget} won deal(s) in this period aren't counted in any target (a different currency or owner without a target).</p>}
        </>
      )}
      {can("FORECAST", "UPDATE") && (
        <form onSubmit={save} aria-label="Set a target">
          <h3>Set a target for {period}</h3>
          <label className="crm-field"><span>For (an email, or team)</span><input value={form.subject} onChange={(e) => setForm({ ...form, subject: e.target.value })} /></label>
          <label className="crm-field"><span>Currency</span><input value={form.currency} maxLength={3} onChange={(e) => setForm({ ...form, currency: e.target.value.toUpperCase() })} /></label>
          <label className="crm-field"><span>Target amount</span><input type="number" min="1" value={form.target} onChange={(e) => setForm({ ...form, target: e.target.value })} required /></label>
          <button type="submit" className="btn-primary">Save target</button>
        </form>
      )}
    </section>
  );
}
