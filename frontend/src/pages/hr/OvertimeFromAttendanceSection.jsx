import { useCallback, useEffect, useState } from "react";
import { approveOvertimeProposal, getOvertimePolicy, getOvertimeProposals, saveOvertimePolicy } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Overtime that attendance shows for the month, paid at the workspace's own multipliers. A payroll administrator approves up to the hours shown, which adds the usual overtime one-offs. */
export default function OvertimeFromAttendanceSection({ month, onApproved }) {
  const { show } = useToast();
  const [data, setData] = useState(null);
  const [policy, setPolicy] = useState(null);
  const [pf, setPf] = useState({ workdayMultiplier: "", restDayMultiplier: "", minDailyMinutes: "0" });
  const [edit, setEdit] = useState({});
  const load = useCallback(() => {
    setData(null);
    getOvertimeProposals(month).then((d) => { setData(Array.isArray(d?.rows) ? d : false); setEdit({}); }).catch((e) => setData(e?.response?.status === 403 ? "hidden" : false));
    Promise.resolve(getOvertimePolicy()).then((p) => { if (p && !Array.isArray(p)) { setPolicy(p); setPf({ workdayMultiplier: p.workdayMultiplier || "", restDayMultiplier: p.restDayMultiplier || "", minDailyMinutes: String(p.minDailyMinutes ?? 0) }); } }).catch(() => {});
  }, [month]);
  useEffect(() => { load(); }, [load]);
  if (data === "hidden") return null;
  const set = (id, k, v) => setEdit((x) => ({ ...x, [id]: { ...x[id], [k]: v } }));
  async function approve(r) {
    const e = edit[r.employeeId] || {};
    try { await approveOvertimeProposal({ employeeId: r.employeeId, month, workdayHours: e.workday ?? r.workdayHours, restDayHours: e.rest ?? r.restDayHours }); show("Approved. Recalculate the run to include it.", "success"); load(); onApproved?.(); }
    catch (x) { show(errText(x, "Couldn't approve."), "error"); }
  }
  async function savePolicy(e) {
    e.preventDefault();
    try { await saveOvertimePolicy(pf); show("Saved.", "success"); load(); } catch (x) { show(errText(x, "Couldn't save."), "error"); }
  }
  return (
    <section aria-label="Overtime from attendance">
      <h3>Overtime from attendance</h3>
      <p className="muted">Working-day overtime is time beyond a shift's length (only on days with at least the daily minimum). Holidays and days off count all time worked. Breaks are not taken off. You can approve up to the hours shown, not for yourself. These multipliers are your own policy, not a statutory rate.</p>
      <form className="crm-panel acc-form-grid" aria-label="Overtime policy" onSubmit={savePolicy}>
        <label>Working-day multiplier<input required inputMode="decimal" value={pf.workdayMultiplier} onChange={(e) => setPf({ ...pf, workdayMultiplier: e.target.value })} /></label>
        <label>Holiday and day-off multiplier<input required inputMode="decimal" value={pf.restDayMultiplier} onChange={(e) => setPf({ ...pf, restDayMultiplier: e.target.value })} /></label>
        <label>Least overtime per day, minutes<input inputMode="numeric" value={pf.minDailyMinutes} onChange={(e) => setPf({ ...pf, minDailyMinutes: e.target.value })} /></label>
        <button className="btn" type="submit">Save policy</button>
      </form>
      {data === false ? <p role="alert">Couldn't load this month.</p> : !data ? <p role="status">Loading…</p> : <>
        {data.truncated && <p role="alert" className="acc-error">Only the first 1,000 people are shown.</p>}
        {policy && !policy.workdayMultiplier && <p role="note" className="muted">Save the multipliers above before approving.</p>}
        {data.rows.length === 0 ? <p className="muted">No overtime in attendance for {month}.</p> : (
          <table className="crm-table"><thead><tr><th>Person</th><th>Working-day hours</th><th>Holiday and day-off hours</th><th /></tr></thead>
            <tbody>{data.rows.map((r) => (
              <tr key={r.employeeId}><td>{r.name}{r.manualOvertimeEntries > 0 && <span className="acc-error" role="note"> Overtime was also entered by hand ({r.manualOvertimeEntries}). Void it before approving from attendance.</span>}{r.attendanceNowShowsLess && <span className="acc-error" role="note"> Attendance now shows less than was approved. Void the approved overtime and approve again; payroll approval is refused until then.</span>}{r.attendanceNowShowsMore && <span className="muted" role="note"> Attendance now shows more than was approved. Void and approve again to include it.</span>}</td>
                {r.approvedWorkdayHours != null && !r.approvalVoided ? <><td colSpan={2}>Approved: {r.approvedWorkdayHours} h and {r.approvedRestDayHours} h by {r.approvedBy}</td><td /></> : <>
                  <td><input aria-label={`Working-day hours for ${r.name}`} inputMode="decimal" value={edit[r.employeeId]?.workday ?? r.workdayHours} onChange={(e) => set(r.employeeId, "workday", e.target.value)} /></td>
                  <td><input aria-label={`Holiday and day-off hours for ${r.name}`} inputMode="decimal" value={edit[r.employeeId]?.rest ?? r.restDayHours} onChange={(e) => set(r.employeeId, "rest", e.target.value)} /></td>
                  <td><button className="btn" type="button" onClick={() => approve(r)}>Approve {r.name}</button></td></>}
              </tr>))}
            </tbody></table>)}
      </>}
    </section>
  );
}
