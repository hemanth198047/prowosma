import { useCallback, useEffect, useState } from "react";
import { confirmUnpaidDays, getUnpaidDays } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

const thisMonth = () => new Date().toISOString().slice(0, 7);

/** Attendance to payroll: HR reviews each person's absences for a month and confirms the unpaid days. Payroll takes only the confirmed days. */
export default function UnpaidDaysSection() {
  const { show } = useToast();
  const [month, setMonth] = useState(thisMonth());
  const [data, setData] = useState(null);
  const [edit, setEdit] = useState({});
  const load = useCallback(() => { setData(null); getUnpaidDays(month).then((d) => { setData(d); setEdit({}); }).catch((e) => setData(e?.response?.status === 403 ? "hidden" : false)); }, [month]);
  useEffect(() => { load(); }, [load]);
  if (data === "hidden") return null;
  async function confirm(r) {
    const e = edit[r.employeeId] || {};
    const days = e.days ?? r.confirmedDays ?? r.suggestedDays;
    try { await confirmUnpaidDays({ employeeId: r.employeeId, month, days, reason: e.reason ?? r.reason ?? "" }); show("Saved.", "success"); load(); } catch (x) { show(errText(x, "Couldn't save."), "error"); }
  }
  const set = (id, k, v) => setEdit({ ...edit, [id]: { ...(edit[id] || {}), [k]: v } });
  return (
    <section aria-label="Unpaid days from attendance">
      <h3>Unpaid days from attendance</h3>
      <label>Month<input type="month" aria-label="Unpaid days month" value={month} onChange={(e) => setMonth(e.target.value)} /></label>
      {data === false ? <p role="alert">Couldn't load this month.</p> : !data ? <p role="status">Loading…</p> : <>
        {data.locked && <p role="status" className="acc-error">Payroll for this month or a later one is approved, so these can't change.</p>}
        {data.truncated && <p role="alert" className="acc-error">Only the first 1,000 people are shown. Others with a shift are not on this list.</p>}
        {data.rows.length === 0 ? <p className="muted">Nobody has absences to review this month.</p> : (
          <table className="crm-table"><thead><tr><th>Person</th><th>Absent</th><th>Short</th><th>Half</th><th>Suggested</th><th>Unpaid days</th><th>Reason</th><th /></tr></thead>
            <tbody>{data.rows.map((r) => (
              <tr key={r.employeeId}><td>{r.name}{r.suspensions?.length > 0 && <span className="muted" role="note"> Suspension on record: {r.suspensions.join(", ")}. Days they didn't work are already in the suggestion if they have a shift. If they have no shift, enter the unpaid days below. Nothing is deducted automatically.</span>}{r.changedSinceConfirmed && <span className="acc-error" role="status"> Attendance changed since you confirmed, check again.</span>}</td><td>{r.absentDays}</td><td>{r.shortDays}</td><td>{r.halfDays}</td><td>{r.suggestedDays}</td>
                <td><input aria-label={`Unpaid days for ${r.name}`} inputMode="decimal" disabled={data.locked} value={edit[r.employeeId]?.days ?? r.confirmedDays ?? r.suggestedDays} onChange={(e) => set(r.employeeId, "days", e.target.value)} /></td>
                <td><input aria-label={`Reason for ${r.name}`} maxLength={300} disabled={data.locked} value={edit[r.employeeId]?.reason ?? r.reason ?? ""} onChange={(e) => set(r.employeeId, "reason", e.target.value)} /></td>
                <td><button className="btn" type="button" disabled={data.locked} onClick={() => confirm(r)}>{r.confirmedDays != null ? "Update" : "Confirm"} {r.name}</button></td></tr>))}
            </tbody></table>)}
      </>}
    </section>
  );
}
