import { useCallback, useEffect, useState } from "react";
import { approvePayRun, assignPayCalendar, calculatePayRun, createPayCalendar, downloadBankFile, getPayCalendarMembers, getPayCalendars, getPayRuns, getRunPayslips, postPayRun, savePayCalendar } from "../../api/hr";
import { saveBlob } from "../crm/download";

const say = (x, fallback) => x?.response?.data?.message || fallback;
const DAY = 86400000;
const iso = (t) => new Date(t).toISOString().slice(0, 10);
const utc = (s) => Date.parse(`${s}T00:00:00Z`);

/** The most recent period starts of a calendar, newest first (the periods the server will accept as run keys). */
export function periodStarts(cal, count = 12, today = iso(Date.now())) {
  const out = [];
  if (cal.frequency === "MONTHLY") {
    let [y, m] = today.slice(0, 7).split("-").map(Number);
    for (let i = 0; i < count; i++) { out.push(`${y}-${String(m).padStart(2, "0")}-01`); m -= 1; if (m === 0) { m = 12; y -= 1; } }
    return out;
  }
  const len = (cal.frequency === "WEEKLY" ? 7 : 14) * DAY;
  const a = utc(cal.anchorDate), t = utc(today);
  let start = a + Math.floor((t - a) / len) * len;
  for (let i = 0; i < count; i++) { out.push(iso(start)); start -= len; }
  return out;
}

const blank = { name: "", frequency: "WEEKLY", anchorDate: "", payDay: "0", paidInNextMonth: false, inputCutoffDay: "0" };

/** Pay calendars: groups of people paid weekly, fortnightly or monthly on their own pay day, and the runs for each period. The default monthly calendar stays in the main run screen above. */
export default function PayCalendarsSection() {
  const [cals, setCals] = useState([]);
  const [members, setMembers] = useState([]);
  const [runs, setRuns] = useState([]);
  const [f, setF] = useState(blank);
  const [edit, setEdit] = useState(null);
  const [error, setError] = useState(""); const [ok, setOk] = useState(""); const [busy, setBusy] = useState(false);
  const [calId, setCalId] = useState(""); const [start, setStart] = useState("");
  const [moves, setMoves] = useState({});
  const [slips, setSlips] = useState(null);
  const load = useCallback(async () => {
    try {
      const [c, m, r] = await Promise.all([getPayCalendars(), getPayCalendarMembers(), getPayRuns()]);
      setCals(Array.isArray(c) ? c : []); setMembers(Array.isArray(m) ? m : []); setRuns(Array.isArray(r) ? r.filter((x) => x.calendarId) : []);
    } catch { setCals([]); setMembers([]); setRuns([]); }
  }, []);
  useEffect(() => { load(); }, [load]);

  const cal = cals.find((c) => c.id === calId);
  const starts = cal ? periodStarts(cal) : [];
  const key = cal && start ? `${cal.code}~${start}` : "";
  const run = runs.find((r) => r.key === key);

  async function go(fn, done) {
    setError(""); setOk(""); setBusy(true);
    try { await fn(); setOk(done); await load(); } catch (x) { setError(say(x, "That didn't work.")); } finally { setBusy(false); }
  }
  const body = (x) => ({ name: x.name, frequency: x.frequency, anchorDate: x.frequency === "MONTHLY" ? undefined : x.anchorDate, payDay: Number(x.payDay), paidInNextMonth: x.frequency === "MONTHLY" && !!x.paidInNextMonth, inputCutoffDay: Number(x.inputCutoffDay) });
  async function bank() {
    try { saveBlob(await downloadBankFile(key), `payroll-${key.replace("~", "-")}.csv`); } catch (x) { setError(say(x, "Couldn't make the bank file.")); }
  }
  const dayHelp = (fq) => (fq === "MONTHLY" ? "Day of the month paid (0 = last day)" : "Days after the period ends (0 to 14)");

  return (
    <section aria-label="Pay calendars">
      <h3>Pay calendars</h3>
      <p className="muted">The default calendar is monthly and is run above. Add a calendar to pay a group weekly, fortnightly or monthly on a different day. A person can move to another calendar from any date after the last approved run (between two monthly calendars, on the 1st of a month); each day is paid once, on the calendar they are on that day. Weekly and fortnightly runs are refused while provident fund, ESI, professional tax or income tax deductions are switched on, because those rules are monthly. Month-based items (one-offs, loan instalments, benefits, claims, unpaid days from attendance) are taken once, in the last run that ends in the month. Unpaid days confirmed from attendance are not available to weekly or fortnightly people; record unpaid leave by date instead.</p>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {ok && <p role="status">{ok}</p>}
      <form aria-label="New pay calendar" onSubmit={(e) => { e.preventDefault(); go(async () => { await createPayCalendar(body(f)); setF(blank); }, "Calendar added."); }}>
        <label>Name<input aria-label="Calendar name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></label>{" "}
        <label>Frequency<select aria-label="Frequency" value={f.frequency} onChange={(e) => setF({ ...f, frequency: e.target.value })}><option value="WEEKLY">Weekly</option><option value="FORTNIGHTLY">Fortnightly</option><option value="MONTHLY">Monthly</option></select></label>{" "}
        {f.frequency !== "MONTHLY" && <label>First day of a pay period<input type="date" aria-label="First day of a pay period" value={f.anchorDate} onChange={(e) => setF({ ...f, anchorDate: e.target.value })} /></label>}{" "}
        <label>{dayHelp(f.frequency)}<input type="number" aria-label="Pay day" value={f.payDay} onChange={(e) => setF({ ...f, payDay: e.target.value })} /></label>{" "}
        {f.frequency === "MONTHLY" && <label><input type="checkbox" aria-label="Paid in the next month" checked={f.paidInNextMonth} onChange={(e) => setF({ ...f, paidInNextMonth: e.target.checked })} /> Paid in the month after</label>}{" "}
        <label>Calendar cut-off day (0 = none)<input type="number" aria-label="Calendar cut-off day" value={f.inputCutoffDay} onChange={(e) => setF({ ...f, inputCutoffDay: e.target.value })} /></label>{" "}
        <button className="btn" type="submit" disabled={busy || !f.name.trim()}>Add calendar</button>
      </form>
      {cals.length > 0 && <table className="crm-table" aria-label="Pay calendars"><thead><tr><th>Name</th><th>Frequency</th><th>First day</th><th>Pay day</th><th>Cut-off</th><th /></tr></thead>
        <tbody>{cals.map((c) => <tr key={c.id}><td>{c.name}{!c.active && <span className="muted"> (off)</span>}</td><td>{c.frequency.toLowerCase()}</td><td>{c.anchorDate || "calendar months"}</td>
          <td>{edit?.id === c.id ? <input type="number" aria-label={`Pay day for ${c.name}`} value={edit.payDay} onChange={(e) => setEdit({ ...edit, payDay: e.target.value })} /> : c.payDay}</td>
          <td>{edit?.id === c.id ? <input type="number" aria-label={`Cut-off day for ${c.name}`} value={edit.inputCutoffDay} onChange={(e) => setEdit({ ...edit, inputCutoffDay: e.target.value })} /> : (c.inputCutoffDay || "none")}</td>
          <td>{edit?.id === c.id
            ? <><button className="btn" type="button" disabled={busy} onClick={() => go(async () => { await savePayCalendar(c.id, { payDay: Number(edit.payDay), inputCutoffDay: Number(edit.inputCutoffDay) }); setEdit(null); }, "Calendar saved.")}>Save</button> <button className="btn" type="button" onClick={() => setEdit(null)}>Cancel</button></>
            : <><button className="btn" type="button" aria-label={`Edit ${c.name}`} onClick={() => setEdit({ id: c.id, payDay: c.payDay, inputCutoffDay: c.inputCutoffDay })}>Edit</button> <button className="btn" type="button" disabled={busy} onClick={() => go(() => savePayCalendar(c.id, { active: !c.active }), c.active ? "Switched off." : "Switched on.")}>{c.active ? "Switch off" : "Switch on"}</button></>}
            {c.hasRuns && <span className="muted"> frequency and first day are fixed: runs exist</span>}</td></tr>)}</tbody></table>}

      {cals.length > 0 && <>
        <h4>Who is paid on which calendar</h4>
        <table className="crm-table" aria-label="Calendar of each person"><thead><tr><th>Person</th><th>Paid on</th><th>Since</th><th>Move to</th><th>From (date)</th><th /></tr></thead>
          <tbody>{members.map((m) => { const mv = moves[m.employeeId] || { calendarId: "", from: "" }; return <tr key={m.employeeId}><td>{m.name}</td><td>{m.calendarName}</td><td>{m.since || ""}</td>
            <td><select aria-label={`Move ${m.name} to`} value={mv.calendarId} onChange={(e) => setMoves({ ...moves, [m.employeeId]: { ...mv, calendarId: e.target.value } })}><option value="">Choose…</option><option value="DEFAULT">Default (monthly)</option>{cals.filter((c) => c.active && c.id !== m.calendarId).map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}</select></td>
            <td><input type="date" aria-label={`Move ${m.name} from`} value={mv.from} onChange={(e) => setMoves({ ...moves, [m.employeeId]: { ...mv, from: e.target.value } })} /></td>
            <td><button className="btn" type="button" aria-label={`Move ${m.name}`} disabled={busy || !mv.calendarId || !mv.from} onClick={() => go(async () => { await assignPayCalendar(m.employeeId, { calendarId: mv.calendarId === "DEFAULT" ? null : mv.calendarId, effectiveFrom: mv.from }); setMoves({ ...moves, [m.employeeId]: { calendarId: "", from: "" } }); }, `${m.name} moved.`)}>Move</button></td></tr>; })}</tbody></table>

        <h4>Runs</h4>
        <label>Calendar<select aria-label="Run calendar" value={calId} onChange={(e) => { setCalId(e.target.value); setStart(""); setSlips(null); }}><option value="">Choose…</option>{cals.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}</select></label>{" "}
        {cal && <label>Period starting<select aria-label="Period" value={start} onChange={(e) => { setStart(e.target.value); setSlips(null); }}><option value="">Choose…</option>{starts.map((s) => <option key={s} value={s}>{s}</option>)}</select></label>}
        {key && <div aria-label="Calendar run">
          <button className="btn" type="button" disabled={busy || run?.status === "APPROVED" || run?.status === "POSTED"} onClick={() => go(() => calculatePayRun(key), "Payroll calculated.")}>{run ? "Recalculate" : "Calculate"}</button>{" "}
          <button className="btn" type="button" disabled={busy || !run || run.status !== "CALCULATED"} onClick={() => go(() => approvePayRun(key), "Payroll approved.")}>Approve</button>{" "}
          <button className="btn" type="button" disabled={busy || !run || run.status !== "APPROVED"} onClick={() => go(() => postPayRun(key), "Posted to accounting.")}>Post to accounting</button>{" "}
          <button className="btn" type="button" disabled={!run || !["APPROVED", "POSTED"].includes(run.status)} onClick={bank}>Download bank file</button>{" "}
          <button className="btn" type="button" disabled={!run} onClick={async () => { try { setSlips(await getRunPayslips(key)); } catch (x) { setError(say(x, "Couldn't load payslips.")); } }}>Payslips</button>
          {run && <>
            <p><strong>{run.status}</strong> · {run.periodStart} to {run.periodEnd} · pay date {run.paymentDate} · {run.employeeCount} people · gross {run.totalGross} · deductions {run.totalDeductions} · net {run.totalNet} {run.currency}</p>
            <p className="muted">{run.closing ? "This is the last run that ends in " + run.month + ": the month's one-offs, loan instalments, benefits, claims and unpaid days are taken here." : "Not the last run of " + run.month + ": it carries pay for the days only. The month's one-offs, loan instalments, benefits and claims are taken in the last run."}</p>
            {run.skipped?.length > 0 && <p role="alert">Not included, no pay set up: {run.skipped.map((s) => s.name).join(", ")}</p>}
          </>}
          {slips && <table className="crm-table" aria-label="Payslips of this run"><thead><tr><th>Person</th><th>Days paid</th><th className="acc-num">Gross</th><th className="acc-num">Deductions</th><th className="acc-num">Net</th></tr></thead>
            <tbody>{slips.map((s) => <tr key={s.id}><td>{s.employee}</td><td>{s.payableDays} of {s.daysInMonth}</td><td className="acc-num">{s.gross}</td><td className="acc-num">{s.totalDeductions}</td><td className="acc-num">{s.net}</td></tr>)}</tbody></table>}
        </div>}
      </>}
    </section>
  );
}
