import OvertimeRequestsSection from "./OvertimeRequestsSection";
import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { assignShift, attendanceCheckIn, attendanceCheckOut, decideAttendanceFix, getAttendanceBoard, getAttendanceFixes, getAttendanceMonth, getAttendanceToday, getShifts, getShiftRotations, listEmployees, requestAttendanceFix, saveShift } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import WorkPlanSection from "./WorkPlanSection";
import RotationsSection from "./RotationsSection";
import UnpaidDaysSection from "./UnpaidDaysSection";
import WorkPlanReportSection from "./WorkPlanReportSection";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const DAYS = [[1, "Mon"], [2, "Tue"], [3, "Wed"], [4, "Thu"], [5, "Fri"], [6, "Sat"], [7, "Sun"]];
const mins = (n) => `${Math.floor(n / 60)}h ${String(n % 60).padStart(2, "0")}m`;
const thisMonth = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`; };

/** Check in and out, my month, and corrections that my manager or HR approves. HR also gets today's board and shift setup. */
export default function AttendanceView() {
  const { admin, myEmployeeId } = useOutletContext();
  const { show } = useToast();
  const [showOvertime, setShowOvertime] = useState(false);
  const [today, setToday] = useState(null);
  const [month, setMonth] = useState(thisMonth());
  const [report, setReport] = useState(null);
  const [mine, setMine] = useState([]);
  const [team, setTeam] = useState([]);
  const [fix, setFix] = useState({ date: "", inTime: "", outTime: "", reason: "" });
  const [error, setError] = useState(false);

  const load = useCallback(async () => {
    try {
      setToday(await getAttendanceToday());
      if (myEmployeeId) setReport(await getAttendanceMonth(month));
      setMine(await getAttendanceFixes("mine")); setTeam(await getAttendanceFixes("team")); setError(false);
    } catch { setError(true); }
  }, [month, myEmployeeId]);
  useEffect(() => { load(); }, [load]);

  async function run(fn, ok) { try { await fn(); if (ok) show(ok, "success"); await load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } }

  if (error) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load attendance.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!today) return <div className="crm-page" role="status">Loading…</div>;
  const rec = today.record;
  return (
    <div className="crm-page">
      <section>
        <h3>Today</h3>
        {!myEmployeeId ? <p className="muted">You don't have an employee record, so there is nothing to check in to.</p>
          : !today.hasShift ? <p className="muted">You haven't been assigned a shift yet. Ask HR.</p>
          : <>
            <p>{today.shift ? `${today.shift.name}, ${today.shift.startTime} to ${today.shift.endTime} (${today.shift.timezone})` : "No shift today"}. {rec ? `In at ${rec.checkInLocal}${rec.checkOutLocal ? `, out at ${rec.checkOutLocal}, ${mins(rec.workedMinutes)}` : ""}${rec.lateMinutes ? `, ${rec.lateMinutes} min late` : ""}.` : "You haven't checked in."}</p>
            {!rec && <button className="btn" type="button" onClick={() => run(attendanceCheckIn, "Checked in.")}>Check in</button>}
            {rec && !rec.checkOut && <button className="btn" type="button" onClick={() => run(attendanceCheckOut, "Checked out.")}>Check out</button>}
          </>}
      </section>
      {myEmployeeId && report && <section>
        <h3>My month</h3>
        <label>Month<input type="month" aria-label="Attendance month" value={month} onChange={(e) => setMonth(e.target.value)} /></label>
        <p className="muted">{report.summary.daysPresent} present, {report.summary.lateDays} late, {report.summary.absentDays} absent, {report.summary.leaveDays} on leave, {mins(report.summary.workedMinutes)} worked.{report.summary.halfDays ? ` ${report.summary.halfDays} half day${report.summary.halfDays === 1 ? "" : "s"}.` : ""}{report.summary.shortDays ? ` ${report.summary.shortDays} short day${report.summary.shortDays === 1 ? "" : "s"}.` : ""}{report.summary.earlyLeaveDays ? ` Left early on ${report.summary.earlyLeaveDays} day${report.summary.earlyLeaveDays === 1 ? "" : "s"}.` : ""}</p>
        <table className="crm-table"><thead><tr><th>Date</th><th>Status</th><th className="acc-num">Worked</th></tr></thead>
          <tbody>{report.days.filter((d) => !["NOT_EMPLOYED"].includes(d.status)).map((d) => <tr key={d.date}><td>{d.date}{d.shift ? ` (${d.shift})` : ""}</td><td>{d.status}{d.dayType === "HALF" ? ", half day" : d.dayType === "SHORT" ? ", short day" : ""}{d.earlyLeaveMinutes ? `, left ${d.earlyLeaveMinutes} min early` : ""}{d.open ? " (no check-out)" : ""}</td><td className="acc-num">{d.workedMinutes ? mins(d.workedMinutes) : ""}</td></tr>)}</tbody></table>
      </section>}
      {myEmployeeId && <section>
        <h3>Correct a day</h3>
        <form className="crm-panel acc-form-grid" aria-label="Correct a day" onSubmit={async (e) => { e.preventDefault(); if (await run(() => requestAttendanceFix(fix), "Correction sent to your manager.")) setFix({ date: "", inTime: "", outTime: "", reason: "" }); }}>
          <label>Date<input type="date" required value={fix.date} onChange={(e) => setFix({ ...fix, date: e.target.value })} /></label>
          <label>In<input type="time" required value={fix.inTime} onChange={(e) => setFix({ ...fix, inTime: e.target.value })} /></label>
          <label>Out<input type="time" required value={fix.outTime} onChange={(e) => setFix({ ...fix, outTime: e.target.value })} /></label>
          <label>Reason<input required maxLength={300} value={fix.reason} onChange={(e) => setFix({ ...fix, reason: e.target.value })} /></label>
          <button className="btn" type="submit">Send correction</button>
        </form>
        {mine.length > 0 && <ul>{mine.map((f) => <li key={f.id}>{f.date}, {f.inTime} to {f.outTime}: {f.status}{f.decisionNote ? ` (${f.decisionNote})` : ""}</li>)}</ul>}
      </section>}
      {team.length > 0 && <section>
        <h3>Corrections waiting for you</h3>
        <table className="crm-table"><thead><tr><th>Person</th><th>Date</th><th>In</th><th>Out</th><th>Reason</th><th /></tr></thead>
          <tbody>{team.map((f) => <tr key={f.id}><td>{f.employee}</td><td>{f.date}</td><td>{f.inTime}</td><td>{f.outTime}</td><td>{f.reason}</td>
            <td><button className="btn" type="button" onClick={() => run(() => decideAttendanceFix(f.id, true), "Approved.")}>Approve</button>{" "}
              <button className="btn" type="button" onClick={() => { const n = window.prompt("Why is it being rejected?"); if (n) run(() => decideAttendanceFix(f.id, false, n), "Rejected."); }}>Reject</button></td></tr>)}</tbody></table>
      </section>}
      {myEmployeeId && <section>{showOvertime ? <OvertimeRequestsSection admin={false} /> : <button className="btn" type="button" onClick={() => setShowOvertime(true)}>Ask for overtime</button>}</section>}
      <WorkPlanSection hasRecord={!!myEmployeeId} />
      <WorkPlanReportSection admin={admin} />
      {admin && <AdminAttendance />}
    </div>
  );
}

function AdminAttendance() {
  const { show } = useToast();
  const [board, setBoard] = useState(null);
  const [shifts, setShifts] = useState([]);
  const [people, setPeople] = useState([]);
  const [sf, setSf] = useState({ name: "", startTime: "09:00", endTime: "18:00", graceMinutes: "10", fullDayMinutes: "", halfDayMinutes: "", timezone: "UTC", workdays: [1, 2, 3, 4, 5] });
  const [editShift, setEditShift] = useState(null);
  const [rotations, setRotations] = useState([]);
  const [as, setAs] = useState({ employeeId: "", shiftId: "", effectiveFrom: "" });
  const load = useCallback(async () => {
    try { setBoard(await getAttendanceBoard()); setShifts(await getShifts()); setRotations(await getShiftRotations().catch(() => [])); setPeople((await listEmployees({ size: 100 })).items || []); } catch { setBoard(false); }
  }, []);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { await fn(); show(ok, "success"); load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } }
  return (
    <>
      <section>
        <h3>Who is in today</h3>
        {board === false ? <p role="alert">Couldn't load the board.</p> : !board ? <p role="status">Loading…</p> : <>
          <p className="muted">{board.counts.in} in, {board.counts.notIn} not in, {board.counts.onLeave} on leave. Only people with a shift are listed.</p>
          <table className="crm-table"><thead><tr><th>Person</th><th>Status</th></tr></thead><tbody>{board.rows.map((r) => <tr key={r.employeeId}><td>{r.name}</td><td>{r.status}{r.lateMinutes ? `, ${r.lateMinutes} min late` : ""}</td></tr>)}</tbody></table></>}
      </section>
      <section>
        <h3>Shifts</h3>
        <form className="crm-panel acc-form-grid" aria-label={editShift ? "Edit shift" : "New shift"} onSubmit={async (e) => { e.preventDefault(); if (await run(() => saveShift(editShift, { ...sf, fullDayMinutes: sf.fullDayMinutes ?? "", halfDayMinutes: sf.halfDayMinutes ?? "" }), "Shift saved.")) { setSf({ ...sf, name: "" }); setEditShift(null); } }}>
          <label>Name<input required maxLength={60} value={sf.name} onChange={(e) => setSf({ ...sf, name: e.target.value })} /></label>
          <label>Starts<input type="time" required value={sf.startTime} onChange={(e) => setSf({ ...sf, startTime: e.target.value })} /></label>
          <label>Ends<input type="time" required value={sf.endTime} onChange={(e) => setSf({ ...sf, endTime: e.target.value })} /></label>
          <label>Grace minutes<input inputMode="numeric" value={sf.graceMinutes} onChange={(e) => setSf({ ...sf, graceMinutes: e.target.value })} /></label>
          <label>Full day, minutes (optional)<input inputMode="numeric" value={sf.fullDayMinutes} onChange={(e) => setSf({ ...sf, fullDayMinutes: e.target.value })} /></label>
          <label>Half day from, minutes (optional)<input inputMode="numeric" value={sf.halfDayMinutes} onChange={(e) => setSf({ ...sf, halfDayMinutes: e.target.value })} /></label>
          <label>Time zone<input required placeholder="Asia/Kolkata" value={sf.timezone} onChange={(e) => setSf({ ...sf, timezone: e.target.value })} /></label>
          <fieldset><legend>Days worked</legend>{DAYS.map(([n, l]) => <label key={n}><input type="checkbox" checked={sf.workdays.includes(n)} onChange={(e) => setSf({ ...sf, workdays: e.target.checked ? [...sf.workdays, n] : sf.workdays.filter((x) => x !== n) })} /> {l}</label>)}</fieldset>
          <button className="btn" type="submit">{editShift ? "Update shift" : "Save shift"}</button>{editShift && <button className="btn" type="button" onClick={() => { setEditShift(null); setSf({ ...sf, name: "" }); }}>Cancel edit</button>}
        </form>
        {shifts.length > 0 && <ul>{shifts.map((s) => <li key={s.id}>{s.name}: {s.startTime} to {s.endTime} ({s.timezone}), grace {s.graceMinutes} min{s.fullDayMinutes ? `, full day ${s.fullDayMinutes} min${s.halfDayMinutes ? `, half day from ${s.halfDayMinutes}` : ""}` : ""}{s.active ? "" : ", inactive"} <button className="btn" type="button" aria-label={`Edit ${s.name}`} onClick={() => { setEditShift(s.id); setSf({ name: s.name, startTime: s.startTime, endTime: s.endTime, graceMinutes: String(s.graceMinutes ?? 0), fullDayMinutes: s.fullDayMinutes ? String(s.fullDayMinutes) : "", halfDayMinutes: s.halfDayMinutes ? String(s.halfDayMinutes) : "", timezone: s.timezone, workdays: s.workdays }); }}>Edit</button></li>)}</ul>}
        <form className="crm-panel acc-form-grid" aria-label="Assign a shift" onSubmit={async (e) => { e.preventDefault(); await run(() => assignShift(as.employeeId, { ...(as.shiftId.startsWith("r:") ? { rotationId: as.shiftId.slice(2) } : { shiftId: as.shiftId }), effectiveFrom: as.effectiveFrom }), "Shift assigned."); }}>
          <label>Person<select required value={as.employeeId} onChange={(e) => setAs({ ...as, employeeId: e.target.value })}><option value="">Choose…</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select></label>
          <label>Shift<select required value={as.shiftId} onChange={(e) => setAs({ ...as, shiftId: e.target.value })}><option value="">Choose…</option>{shifts.filter((s) => s.active).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}{rotations.filter((r) => r.active).map((r) => <option key={r.id} value={`r:${r.id}`}>Rotation: {r.name}</option>)}</select></label>
          <label>From<input type="date" required value={as.effectiveFrom} onChange={(e) => setAs({ ...as, effectiveFrom: e.target.value })} /></label>
          <button className="btn" type="submit">Assign shift</button>
        </form>
      </section>
      <RotationsSection />
      <UnpaidDaysSection />
    </>
  );
}
