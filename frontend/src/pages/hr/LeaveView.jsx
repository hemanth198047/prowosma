import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { cancelLeave, decideLeave, getLeaveBalances, getLeaveRequests, getLeaveTypes, requestLeave } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import LeaveCalendarSection from "./LeaveCalendarSection";
import LeaveEncashmentSection from "./LeaveEncashmentSection";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const STATUS = { PENDING: "Waiting", APPROVED: "Approved", REJECTED: "Declined", CANCELLED: "Cancelled" };
const range = (r) => (r.fromDate === r.toDate ? r.fromDate : `${r.fromDate} to ${r.toDate}`) + (r.halfDay ? " (half day)" : "");

export default function LeaveView() {
  const { myEmployeeId, admin, payroll } = useOutletContext();
  const { show } = useToast();
  const year = new Date().getFullYear();
  const [balances, setBalances] = useState([]);
  const [mine, setMine] = useState([]);
  const [team, setTeam] = useState([]);
  const [types, setTypes] = useState([]);
  const [error, setError] = useState(false);
  const blank = { typeId: "", fromDate: "", toDate: "", halfDay: false, reason: "" };
  const [form, setForm] = useState(blank);
  const [formError, setFormError] = useState("");
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try {
      setError(false);
      const [t, tm] = await Promise.all([getLeaveTypes(), getLeaveRequests({ scope: "team", status: "PENDING" })]);
      setTypes(t.filter((x) => x.active)); setTeam(tm);
      if (myEmployeeId) { const [b, m] = await Promise.all([getLeaveBalances({ year }), getLeaveRequests({ scope: "mine" })]); setBalances(b); setMine(m); }
    } catch { setError(true); }
  }, [myEmployeeId, year]);
  useEffect(() => { load(); }, [load]);

  async function submit(e) {
    e.preventDefault(); setFormError(""); setBusy(true);
    try {
      await requestLeave({ typeId: form.typeId, fromDate: form.fromDate, toDate: form.halfDay ? form.fromDate : form.toDate || form.fromDate, halfDay: form.halfDay, reason: form.reason || undefined });
      setForm(blank); show("Leave requested.", "success"); load();
    } catch (err) { setFormError(errText(err, "Couldn't request this leave.")); } finally { setBusy(false); }
  }
  async function act(fn, ok) { try { await fn(); show(ok, "success"); load(); } catch (err) { show(errText(err, "That didn't work."), "error"); } }

  if (error) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load leave.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  return (
    <div className="crm-page">
      {team.length > 0 && (
        <section aria-label="Waiting for your decision">
          <h3>Waiting for your decision</h3>
          <table className="crm-table"><thead><tr><th>Person</th><th>Type</th><th>Dates</th><th>Days</th><th>Reason</th><th /></tr></thead>
            <tbody>{team.map((r) => (
              <tr key={r.id}><td>{r.employee}</td><td>{r.type}</td><td>{range(r)}</td><td className="acc-num">{r.days}</td><td>{r.reason || "—"}</td>
                <td><button className="btn" type="button" onClick={() => act(() => decideLeave(r.id, true), "Approved.")}>Approve</button>{" "}
                  <button className="btn" type="button" onClick={() => act(() => decideLeave(r.id, false), "Declined.")}>Decline</button></td></tr>))}
            </tbody></table>
        </section>
      )}
      <LeaveCalendarSection />
      <LeaveEncashmentSection employee={myEmployeeId} admin={!!payroll?.admin} />
      {!myEmployeeId && <div className="empty-state"><p>You don't have an employee record yet, so you can't request leave. Ask HR to add you.</p></div>}
      {myEmployeeId && <>
        <section aria-label="My balances">
          <h3>My balances for {year}</h3>
          {balances.length === 0 ? <p className="muted">No leave types are set up yet.</p> : (
            <table className="crm-table"><thead><tr><th>Type</th><th>Available</th><th>Waiting</th><th>Used</th><th>Total this year</th></tr></thead>
              <tbody>{balances.map((b) => <tr key={b.typeId}><td>{b.type}</td><td className="acc-num">{b.available}</td><td className="acc-num">{b.pending}</td><td className="acc-num">{b.used}</td><td className="acc-num">{b.entitled}{Number(b.carriedOver) > 0 && <span className="muted"> (incl. {b.carriedOver} carried over)</span>}{b.accrual === "MONTHLY" && <span className="muted"> earned so far</span>}</td></tr>)}</tbody></table>
          )}
        </section>
        <form className="crm-panel acc-form-grid" onSubmit={submit} aria-label="Request leave">
          <label>Type<select required value={form.typeId} onChange={(e) => setForm({ ...form, typeId: e.target.value })}><option value="">Choose…</option>{types.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}</select></label>
          <label>From<input required type="date" value={form.fromDate} onChange={(e) => setForm({ ...form, fromDate: e.target.value })} /></label>
          {!form.halfDay && <label>To<input type="date" min={form.fromDate} value={form.toDate} onChange={(e) => setForm({ ...form, toDate: e.target.value })} /></label>}
          <label><span>Half day</span><input type="checkbox" checked={form.halfDay} onChange={(e) => setForm({ ...form, halfDay: e.target.checked })} /></label>
          <label>Reason (optional)<input value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} /></label>
          <button className="btn" type="submit" disabled={busy}>Request leave</button>
          {formError && <div role="alert" className="acc-error">{formError}</div>}
        </form>
        <section aria-label="My requests">
          <h3>My requests</h3>
          {mine.length === 0 ? <p className="muted">Nothing requested yet.</p> : (
            <table className="crm-table"><thead><tr><th>Type</th><th>Dates</th><th>Days</th><th>Status</th><th /></tr></thead>
              <tbody>{mine.map((r) => (
                <tr key={r.id}><td>{r.type}</td><td>{range(r)}</td><td className="acc-num">{r.days}</td>
                  <td>{STATUS[r.status] || r.status}{r.decisionNote && <div className="muted">{r.decisionNote}</div>}</td>
                  <td>{(r.status === "PENDING" || r.status === "APPROVED") && <button className="btn" type="button" onClick={() => act(() => cancelLeave(r.id), "Cancelled.")}>Cancel</button>}</td></tr>))}
              </tbody></table>
          )}
        </section>
      </>}
    </div>
  );
}
