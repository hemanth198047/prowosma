import UnassignedTime from "../components/timeplan/UnassignedTime";
import { useCallback, useEffect, useState } from "react";
import { cancelBooking, downloadIcs, getApptTypes, getHours, getMyBookings, getPendingSheets, getReservations, getResources, getTimesheet, getUtilization, reserveResource, saveApptType, saveHours, saveResource, schMe, sheetAction, submitTimesheet } from "../api/ops";
import { Capacity, EntriesAndMonth, Focus, MyPlanAndTrends, RatesAndCosting } from "../components/timeplan/TimePlanning";
import PageHeader from "../components/PageHeader";
import { useToast } from "../components/ToastContext";
import { saveBlob } from "./crm/download";
import { apiErrorMessage } from "../utils/apiError";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

const DAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];
const hm = (m) => `${Math.floor(m / 60)}h ${String(m % 60).padStart(2, "0")}m`;
const monday = (d) => { const x = new Date(d); x.setHours(12, 0, 0, 0); x.setDate(x.getDate() - ((x.getDay() + 6) % 7)); return x.toISOString().slice(0, 10); };
const addDays = (s, n) => { const x = new Date(`${s}T12:00:00`); x.setDate(x.getDate() + n); return x.toISOString().slice(0, 10); };

/** Timesheets, working hours, booking pages, rooms and equipment, and who is busy how much. */
export default function SchedulePage() {
  const { show } = useToast();
  const [me, setMe] = useState(null);
  const [tab, setTab] = useState("timesheet");
  const [off, setOff] = useState(false);
  const fail = (e, d) => { if (e?.response?.data?.code === "FEATURE_DISABLED") setOff(true); else show(apiErrorMessage(e, d || "That didn't work."), "error"); };
  useEffect(() => { schMe().then(setMe).catch((e) => fail(e)); }, []); // eslint-disable-line react-hooks/exhaustive-deps
  if (off) return <div className="crm-page"><div className="empty-state"><h2>Scheduling isn't turned on</h2><p>An admin can turn it on under Admin Centre → Feature flags (schedule).</p></div></div>;
  if (!me) return <div className="crm-page" role="status">Loading…</div>;
  const tabs = [["timesheet", "Timesheet"], ["hours", "Working hours"], ["booking", "Booking pages"], ["rooms", "Rooms and equipment"], ["util", "Utilization"], ["capacity", "Capacity"], ["focus", "Focus"], ["myplan", "My plan and trends"], ["entries", "Entries and month"], ...(me.manager ? [["approvals", "Approvals"], ["rates", "Rates and costing"], ["unassigned", "Unassigned time"]] : [])];
  return (
    <div className="acc-page">
      <PageHeader title="Time and scheduling" description="Weekly timesheets, working hours, booking pages and room bookings. Capacity planning, rates and focus sessions are here too. No emails or reminders are sent yet." />
      <div role="tablist" aria-label="Sections">{tabs.map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} type="button" className="btn" onClick={() => setTab(k)}>{l}</button>)}</div>
      {tab === "timesheet" && <Timesheet fail={fail} show={show} />}
      {tab === "hours" && <Hours fail={fail} show={show} />}
      {tab === "booking" && <Booking fail={fail} show={show} />}
      {tab === "rooms" && <Rooms me={me} fail={fail} show={show} />}
      {tab === "util" && <Utilization me={me} fail={fail} />}
      {tab === "approvals" && <Approvals fail={fail} show={show} />}
      {tab === "capacity" && <Capacity me={me} fail={fail} show={show} />}
      {tab === "focus" && <Focus fail={fail} show={show} />}
      {tab === "entries" && <EntriesAndMonth me={me} fail={fail} show={show} />}
      {tab === "myplan" && <MyPlanAndTrends fail={fail} show={show} />}
      {tab === "rates" && <RatesAndCosting fail={fail} show={show} />}
      {tab === "unassigned" && <UnassignedTime fail={fail} show={show} />}
    </div>
  );
}

function Timesheet({ fail, show }) {
  const [week, setWeek] = useState(monday(new Date()));
  const [t, setT] = useState(null);
  const load = useCallback(() => getTimesheet(week).then(setT).catch(fail), [week]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  return (
    <section>
      <p><button className="btn" type="button" onClick={() => setWeek(addDays(week, -7))}>Earlier</button> Week of {week} <button className="btn" type="button" onClick={() => setWeek(addDays(week, 7))}>Later</button></p>
      {!t ? <p role="status">Loading…</p> : <>
        <p><strong>{hm(t.totalMinutes)}</strong> logged, {hm(t.billableMinutes)} billable. Status: {(t.status || "").toLowerCase()}.{t.decisionNote ? ` Note from ${t.decidedBy}: ${t.decisionNote}` : ""}</p>
        <table className="crm-table"><thead><tr><th>Day</th><th className="acc-num">Time</th></tr></thead><tbody>{Object.entries(t.perDay || {}).map(([d, m]) => <tr key={d}><td>{d}</td><td className="acc-num">{hm(m)}</td></tr>)}</tbody></table>
        <p className="muted">Log time on a task. Once the week is submitted, time in it can't be added or removed until it's sent back.</p>
        {(t.status === "OPEN" || t.status === "REJECTED") && <button className="btn" type="button" disabled={t.totalMinutes === 0} onClick={async () => { try { await submitTimesheet(week); show("Submitted for approval.", "success"); load(); } catch (e) { fail(e); } }}>Submit week</button>}
      </>}
    </section>
  );
}

function Hours({ fail, show }) {
  const [h, setH] = useState(null);
  useEffect(() => { getHours().then(setH).catch(fail); }, []); // eslint-disable-line react-hooks/exhaustive-deps
  if (!h) return <p role="status">Loading…</p>;
  const win = (d) => h.weekly.find((w) => w.day === d);
  const setWin = (d, patch) => { const rest = h.weekly.filter((w) => w.day !== d); const cur = win(d); setH({ ...h, weekly: patch === null ? rest : [...rest, { day: d, start: "09:00", end: "17:00", ...cur, ...patch }] }); };
  return (
    <form className="crm-panel" aria-label="Working hours" onSubmit={async (e) => { e.preventDefault(); try { setH(await saveHours({ timezone: h.timezone, weekly: h.weekly, daysOff: h.daysOff })); show("Saved.", "success"); } catch (x) { fail(x); } }}>
      <label>Time zone<input required value={h.timezone} onChange={(e) => setH({ ...h, timezone: e.target.value })} placeholder="Asia/Kolkata" /></label>
      {DAYS.map((name, i) => { const d = i + 1, w = win(d); return (
        <div key={d}><label><input type="checkbox" checked={!!w} onChange={(e) => setWin(d, e.target.checked ? {} : null)} /> {name}</label>
          {w && <> <input type="time" aria-label={`${name} start`} value={w.start} onChange={(e) => setWin(d, { start: e.target.value })} /> to <input type="time" aria-label={`${name} end`} value={w.end} onChange={(e) => setWin(d, { end: e.target.value })} /></>}</div>); })}
      <label>Days off (one date per line, year-month-day)<textarea rows={3} value={h.daysOff.join("\n")} onChange={(e) => setH({ ...h, daysOff: e.target.value.split("\n").map((s) => s.trim()).filter(Boolean) })} /></label>
      <button className="btn" type="submit">Save hours</button>
    </form>
  );
}

function Booking({ fail, show }) {
  const [types, setTypes] = useState([]);
  const [mine, setMine] = useState([]);
  const [f, setF] = useState({ name: "", durationMin: 30, bufferMin: 0, minNoticeHours: 4, maxDaysAhead: 30, hosts: "" });
  const load = useCallback(async () => { try { setTypes(await getApptTypes()); setMine(await getMyBookings()); } catch (e) { fail(e); } }, []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  return (
    <section>
      <form className="crm-panel acc-form-grid" aria-label="New booking page" onSubmit={async (e) => { e.preventDefault(); try { await saveApptType(null, { ...f, hosts: f.hosts.split(/[\s,]+/).filter(Boolean).length ? f.hosts.split(/[\s,]+/).filter(Boolean) : undefined }); show("Booking page created.", "success"); setF({ ...f, name: "" }); load(); } catch (x) { fail(x); } }}>
        <label>Name<input required maxLength={100} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></label>
        <label>Length (minutes)<input type="number" min={5} max={480} step={5} value={f.durationMin} onChange={(e) => setF({ ...f, durationMin: e.target.value })} /></label>
        <label>Free time after (minutes)<input type="number" min={0} max={120} step={5} value={f.bufferMin} onChange={(e) => setF({ ...f, bufferMin: e.target.value })} /></label>
        <label>Notice needed (hours)<input type="number" min={0} max={720} value={f.minNoticeHours} onChange={(e) => setF({ ...f, minNoticeHours: e.target.value })} /></label>
        <label>Book up to (days ahead)<input type="number" min={1} max={90} value={f.maxDaysAhead} onChange={(e) => setF({ ...f, maxDaysAhead: e.target.value })} /></label>
        <label>Hosts (emails; leave empty for just you)<input value={f.hosts} onChange={(e) => setF({ ...f, hosts: e.target.value })} /></label>
        <button className="btn" type="submit">Create</button>
      </form>
      <ul>{types.map((t) => <li key={t.id}><strong>{t.name}</strong> · {t.durationMin} min · {t.hosts.length} host(s) · <code>{window.location.origin}{t.path}</code> {t.active ? "" : "(off)"} <button className="btn" type="button" onClick={async () => { try { await saveApptType(t.id, { name: t.name, active: !t.active }); load(); } catch (x) { fail(x); } }}>{t.active ? "Turn off" : "Turn on"}</button></li>)}</ul>
      <p className="muted">Each host needs working hours set. Each booking takes the host's calendar time here; it isn't checked against an outside calendar.</p>
      <h3>My upcoming appointments and reservations</h3>
      {mine.length === 0 ? <p className="muted">Nothing booked.</p> : <ul>{mine.map((b) => <li key={b.id}>{new Date(b.start).toLocaleString()} · {b.kind === "APPOINTMENT" ? `with ${b.inviteeName} (${b.inviteeEmail})` : "reservation"} <button className="btn" type="button" onClick={async () => { try { await cancelBooking(b.id); load(); } catch (x) { fail(x); } }}>Cancel</button></li>)}</ul>}
      <button className="btn" type="button" onClick={async () => { try { saveBlob(await downloadIcs(), "my-schedule.ics"); } catch (x) { fail(x); } }}>Download calendar file (.ics)</button>
    </section>
  );
}

function Rooms({ me, fail, show }) {
  const [list, setList] = useState([]);
  const [r, setR] = useState({ name: "", kind: "ROOM", capacity: "" });
  const [bk, setBk] = useState({ id: "", start: "", end: "", purpose: "" });
  const [booked, setBooked] = useState([]);
  const load = useCallback(() => getResources().then(setList).catch(fail), []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  const showDay = async (id, start) => { if (!id || !start) return setBooked([]); const d = start.slice(0, 10); try { setBooked(await getReservations(id, d, d)); } catch (x) { fail(x); } };
  return (
    <section>
      {me.manager && <form className="crm-panel acc-form-grid" aria-label="New room or item" onSubmit={async (e) => { e.preventDefault(); try { await saveResource(null, r); show("Added.", "success"); setR({ ...r, name: "" }); load(); } catch (x) { fail(x); } }}>
        <label>Name<input required maxLength={100} value={r.name} onChange={(e) => setR({ ...r, name: e.target.value })} /></label>
        <label>Kind<select value={r.kind} onChange={(e) => setR({ ...r, kind: e.target.value })}><option value="ROOM">Room</option><option value="EQUIPMENT">Equipment</option></select></label>
        <label>Capacity<input type="number" min={1} value={r.capacity} onChange={(e) => setR({ ...r, capacity: e.target.value })} /></label>
        <button className="btn" type="submit">Add</button>
      </form>}
      <form className="crm-panel acc-form-grid" aria-label="Reserve" onSubmit={async (e) => { e.preventDefault(); try { await reserveResource(bk.id, { start: new Date(bk.start).toISOString(), end: new Date(bk.end).toISOString(), purpose: bk.purpose }); show("Reserved.", "success"); showDay(bk.id, bk.start); } catch (x) { fail(x); } }}>
        <label>Room or item<select required value={bk.id} onChange={(e) => { setBk({ ...bk, id: e.target.value }); showDay(e.target.value, bk.start); }}><option value="">Choose…</option>{list.filter((x) => x.active).map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}</select></label>
        <label>From<input required type="datetime-local" step={300} value={bk.start} onChange={(e) => { setBk({ ...bk, start: e.target.value }); showDay(bk.id, e.target.value); }} /></label>
        <label>Until<input required type="datetime-local" step={300} value={bk.end} onChange={(e) => setBk({ ...bk, end: e.target.value })} /></label>
        <label>Purpose<input maxLength={200} value={bk.purpose} onChange={(e) => setBk({ ...bk, purpose: e.target.value })} /></label>
        <button className="btn" type="submit">Reserve</button>
      </form>
      {booked.length > 0 && <><h3>Already booked that day</h3><ul>{booked.map((b) => <li key={b.id}>{new Date(b.start).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })} to {new Date(b.end).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })} {b.note || ""}</li>)}</ul></>}
    </section>
  );
}

function Utilization({ me, fail }) {
  const [from, setFrom] = useState(monday(new Date()));
  const [to, setTo] = useState(addDays(monday(new Date()), 6));
  const [rows, setRows] = useState(null);
  return (
    <section>
      <form className="crm-panel" onSubmit={async (e) => { e.preventDefault(); try { setRows(await getUtilization(from, to)); } catch (x) { fail(x); } }}>
        <label>From<input type="date" required value={from} onChange={(e) => setFrom(e.target.value)} /></label>
        <label>To<input type="date" required value={to} onChange={(e) => setTo(e.target.value)} /></label>
        <button className="btn" type="submit">Show</button>
      </form>
      <p className="muted">Capacity comes from working hours and days off. Leave isn't taken off yet. {me.manager ? "You see everyone." : "You see yourself."}</p>
      {rows && (rows.length === 0 ? <p className="muted">No working hours or logged time in that range.</p> :
        <table className="crm-table"><thead><tr><th>Person</th><th className="acc-num">Capacity</th><th className="acc-num">Logged</th><th className="acc-num">Billable</th><th className="acc-num">Utilization</th></tr></thead>
          <tbody>{rows.map((r) => <tr key={r.email}><td>{r.email}</td><td className="acc-num">{hm(r.capacityMinutes)}</td><td className="acc-num">{hm(r.loggedMinutes)}</td><td className="acc-num">{hm(r.billableMinutes)}</td><td className="acc-num">{r.utilizationPercent == null ? "no hours set" : `${r.utilizationPercent}%`}</td></tr>)}</tbody></table>)}
    </section>
  );
}

function Approvals({ fail, show }) {
  const [list, setList] = useState([]);
  const load = useCallback(() => getPendingSheets().then(setList).catch(fail), []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  const act = async (id, action, body, ok) => { try { await sheetAction(id, action, body); show(ok, "success"); load(); } catch (x) { fail(x); } };
  return list.length === 0 ? <p className="muted">No timesheets are waiting.</p> : (
    <table className="crm-table"><thead><tr><th>Person</th><th>Week of</th><th className="acc-num">Total</th><th className="acc-num">Billable</th><th /></tr></thead>
      <tbody>{list.map((s) => <tr key={s.id}><td>{s.email}</td><td>{s.weekStart}</td><td className="acc-num">{hm(s.totalMinutes)}</td><td className="acc-num">{hm(s.billableMinutes)}</td>
        <td><button className="btn" type="button" onClick={() => act(s.id, "approve", null, "Approved.")}>Approve</button>{" "}
          <button className="btn" type="button" onClick={() => { const note = window.prompt("What needs correcting?"); if (note) act(s.id, "reject", { note }, "Sent back."); }}>Send back</button></td></tr>)}</tbody></table>
  );
}
