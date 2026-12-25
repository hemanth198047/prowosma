import { useCallback, useEffect, useState } from "react";
import { unwrapList } from "../../api/client";
import { getProjects } from "../../api/projects";
import { getTasks } from "../../api/tasks";
import { getTeamMembers } from "../../api/team";
import { tpEntries, tpCorrect, tpEditAllocation, tpMonth, tpAddAllocation, tpAllocations, tpBalance, tpCosting, tpDeleteAllocation, tpFocus, tpFocusGoal, tpForecast, tpOvertime, tpPolicy, tpRates, tpSaveBudget, tpSavePolicy, tpSaveRate, tpStartFocus, tpStopFocus, tpTrends, tpDayPlan, tpSaveDayPlan } from "../../api/ops";

const hm = (m) => `${Math.floor(m / 60)}h ${String(m % 60).padStart(2, "0")}m`;
const money = (v) => (v == null ? "" : Number(v).toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 }));

/** Rounding and overtime rules, hourly rates, project costing and budgets. Managers only: these show what people cost. */
export function RatesAndCosting({ fail, show }) {
  const [policy, setPolicy] = useState(null), [rates, setRates] = useState([]), [costing, setCosting] = useState([]), [overtime, setOvertime] = useState(null);
  const [rate, setRate] = useState({ email: "", billingRate: "", costRate: "" });
  const load = useCallback(() => Promise.all([tpPolicy(), tpRates(), tpCosting(), tpOvertime()]).then(([p, r, c, o]) => { setPolicy(p); setRates(r); setCosting(c); setOvertime(o); }).catch((e) => fail(e)), []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  if (!policy) return <p role="status">Loading…</p>;
  const set = (k, v) => setPolicy({ ...policy, [k]: v });
  return (
    <div>
      <section aria-label="Rounding and overtime">
        <h3>Rounding and overtime</h3>
        <p>Rounding is applied when time is invoiced or counted as billable. The minutes people logged are never changed.</p>
        <form onSubmit={(e) => { e.preventDefault(); tpSavePolicy({ roundingMode: policy.roundingMode, incrementMin: Number(policy.incrementMin), minimumMin: Number(policy.minimumMin), dailyOvertimeMin: Number(policy.dailyOvertimeMin), weeklyOvertimeMin: Number(policy.weeklyOvertimeMin) }).then((p) => { setPolicy(p); show("Saved.", "success"); load(); }).catch((x) => fail(x)); }}>
          <label>Rounding<select value={policy.roundingMode} onChange={(e) => set("roundingMode", e.target.value)}><option value="NONE">None</option><option value="UP">Up</option><option value="NEAREST">To the nearest</option><option value="DOWN">Down</option></select></label>{" "}
          <label>Step (minutes)<select value={policy.incrementMin} onChange={(e) => set("incrementMin", e.target.value)}>{[1, 5, 6, 10, 15, 30, 60].map((n) => <option key={n}>{n}</option>)}</select></label>{" "}
          <label>Minimum billed (minutes)<input type="number" min="0" max="480" value={policy.minimumMin} onChange={(e) => set("minimumMin", e.target.value)} /></label>{" "}
          <label>Overtime after, per day (minutes)<input type="number" min="0" max="1440" value={policy.dailyOvertimeMin} onChange={(e) => set("dailyOvertimeMin", e.target.value)} /></label>{" "}
          <label>Overtime after, per week (minutes)<input type="number" min="0" max="10080" value={policy.weeklyOvertimeMin} onChange={(e) => set("weeklyOvertimeMin", e.target.value)} /></label>{" "}
          <button className="btn" type="submit">Save rules</button>
        </form>
        {overtime?.configured && <p>This week, overtime: {overtime.people.filter((p) => p.overtimeMinutes > 0).map((p) => `${p.email} ${hm(p.overtimeMinutes)}`).join(", ") || "none"}.</p>}
      </section>
      <section aria-label="Hourly rates">
        <h3>Hourly rates</h3>
        <table className="crm-table"><thead><tr><th>Person</th><th className="acc-num">Billing rate</th><th className="acc-num">Cost rate</th></tr></thead>
          <tbody>{rates.map((r) => <tr key={r.email}><td>{r.email}</td><td className="acc-num">{money(r.billingRate)}</td><td className="acc-num">{money(r.costRate)}</td></tr>)}</tbody></table>
        <form onSubmit={(e) => { e.preventDefault(); tpSaveRate(rate.email, { billingRate: rate.billingRate || 0, costRate: rate.costRate || 0 }).then(() => { setRate({ email: "", billingRate: "", costRate: "" }); show("Rate saved.", "success"); load(); }).catch((x) => fail(x)); }}>
          <label>Person's email<input type="email" required value={rate.email} onChange={(e) => setRate({ ...rate, email: e.target.value })} /></label>{" "}
          <label>Billing rate per hour<input type="number" min="0" step="0.01" value={rate.billingRate} onChange={(e) => setRate({ ...rate, billingRate: e.target.value })} /></label>{" "}
          <label>Cost rate per hour<input type="number" min="0" step="0.01" value={rate.costRate} onChange={(e) => setRate({ ...rate, costRate: e.target.value })} /></label>{" "}
          <button className="btn" type="submit">Save rate</button>
        </form>
      </section>
      <section aria-label="Project costing">
        <h3>Project costing and budgets</h3>
        <p>Value is billable time at billing rates after rounding. Cost is all time at cost rates. A budget compares hours and value against what was set aside.</p>
        <table className="crm-table"><thead><tr><th>Project</th><th className="acc-num">Time</th><th className="acc-num">Billable value</th><th className="acc-num">Cost</th><th className="acc-num">Margin</th><th>Budget</th><th /></tr></thead>
          <tbody>{costing.map((c) => <tr key={c.projectId}><td>{c.projectName}</td><td className="acc-num">{hm(c.minutes)}</td><td className="acc-num">{money(c.billableValue)}</td><td className="acc-num">{money(c.cost)}</td><td className="acc-num">{money(c.margin)}{c.unratedBillableMinutes > 0 ? " *" : ""}</td>
            <td>{c.budgetStatus === "NONE" ? "No budget" : `${c.budgetStatus === "OVER" ? "Over" : c.budgetStatus === "WARNING" ? "Nearly used" : "On track"}: ${c.percentOfHours}% of hours, ${c.percentOfAmount}% of amount`}</td>
            <td><button className="btn" type="button" onClick={() => { const h = window.prompt("Budget in hours (0 for none)", c.budgetMinutes ? String(c.budgetMinutes / 60) : ""); if (h == null) return; const a = window.prompt("Budget in money (0 for none)", c.budgetAmount ?? ""); if (a == null) return; tpSaveBudget(c.projectId, { budgetHours: h || 0, budgetAmount: a || 0 }).then(() => { show("Budget saved.", "success"); load(); }).catch((x) => fail(x)); }}>Set budget</button></td></tr>)}</tbody></table>
        {costing.some((c) => c.unratedBillableMinutes > 0) && <p>* Some billable time has no rate, so it isn't counted in the value.</p>}
      </section>
    </div>
  );
}

/** Projects, people and tasks for the pickers, so nobody has to know an id. A failure to load leaves a picker empty rather than breaking the screen. */
function usePickers(want = { projects: true, people: true, tasks: false }) {
  const [p, setP] = useState({ projects: [], people: [], tasks: [] });
  useEffect(() => {
    let live = true;
    Promise.all([want.projects ? getProjects({ size: 200 }).then(unwrapList).catch(() => []) : [], want.people ? getTeamMembers().then(unwrapList).catch(() => []) : [], want.tasks ? getTasks({ size: 200 }).then(unwrapList).catch(() => []) : []])
      .then(([projects, people, tasks]) => { if (live) setP({ projects: Array.isArray(projects) ? projects : [], people: Array.isArray(people) ? people : [], tasks: Array.isArray(tasks) ? tasks : [] }); });
    return () => { live = false; };
  }, []); // eslint-disable-line react-hooks/exhaustive-deps
  return p;
}

const nextMonday = () => { const d = new Date(); d.setHours(12, 0, 0, 0); d.setDate(d.getDate() - ((d.getDay() + 6) % 7)); return d.toISOString().slice(0, 10); };

/** Who has how many hours free each week, after days off and approved leave; what is planned; and suggestions for over-booked weeks. */
export function Capacity({ me, fail, show }) {
  const [weeks, setWeeks] = useState(8), [data, setData] = useState(null), [plans, setPlans] = useState([]), [moves, setMoves] = useState(null);
  const pick = usePickers();
  const blank = { projectId: "", email: "", hoursPerWeek: "", fromDate: nextMonday(), toDate: nextMonday() };
  const [f, setF] = useState(blank), [editing, setEditing] = useState(null);
  const load = useCallback(() => Promise.all([tpForecast(null, weeks), tpAllocations()]).then(([d, p]) => { setData(d); setPlans(p); }).catch((e) => fail(e)), [weeks]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  if (!data) return <p role="status">Loading…</p>;
  const cell = (w) => <td key={w.weekStart} className="acc-num" title={`Capacity ${w.capacityHours}h, leave ${w.leaveHours}h, planned ${w.plannedHours}h`} style={w.status === "OVER" ? { color: "#b91c1c", fontWeight: 600 } : undefined}>{w.freeHours}h{w.status === "OVER" ? " over" : ""}</td>;
  return (
    <div>
      <p>Free hours per week: working hours, less days off and approved leave, less planned work. Red means over-booked.</p>
      <label>Weeks ahead<select value={weeks} onChange={(e) => setWeeks(Number(e.target.value))}>{[4, 8, 12, 26].map((n) => <option key={n}>{n}</option>)}</select></label>
      <table className="crm-table"><thead><tr><th>Person</th>{data.people[0]?.weeks.map((w) => <th key={w.weekStart} className="acc-num">{w.weekStart.slice(5)}</th>)}</tr></thead>
        <tbody>{data.people.map((p) => <tr key={p.email}><td>{p.email}{p.hasWorkingHours ? "" : " (no working hours set)"}</td>{p.weeks.map(cell)}</tr>)}</tbody></table>
      <h3>Planned work</h3>
      <table className="crm-table"><thead><tr><th>Project</th><th>Person</th><th className="acc-num">Hours a week</th><th>From</th><th>To</th><th /></tr></thead>
        <tbody>{plans.map((a) => <tr key={a.id}><td>{pick.projects.find((x) => x.id === a.projectId)?.name || a.projectId}</td><td>{a.email}</td><td className="acc-num">{a.hoursPerWeek}</td><td>{a.fromDate}</td><td>{a.toDate}</td>
          <td>{me.manager && <><button className="btn" type="button" onClick={() => { setEditing(a.id); setF({ projectId: a.projectId, email: a.email, hoursPerWeek: String(a.hoursPerWeek), fromDate: a.fromDate, toDate: a.toDate }); }}>Edit</button>{" "}<button className="btn" type="button" onClick={() => tpDeleteAllocation(a.id).then(load).catch((x) => fail(x))}>Remove</button></>}</td></tr>)}</tbody></table>
      {me.manager && <>
        <form onSubmit={(e) => { e.preventDefault(); (editing ? tpEditAllocation(editing, f) : tpAddAllocation(f)).then(() => { show(editing ? "Plan updated." : "Plan added.", "success"); setEditing(null); setF(blank); load(); }).catch((x) => fail(x)); }}>
          <label>Project<select required value={f.projectId} onChange={(e) => setF({ ...f, projectId: e.target.value })}><option value="">Choose…</option>{pick.projects.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</select></label>{" "}
          <label>Person<select required value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })}><option value="">Choose…</option>{pick.people.map((m) => <option key={m.email} value={m.email}>{m.name ? `${m.name} (${m.email})` : m.email}</option>)}</select></label>{" "}
          <label>Hours a week<input required type="number" min="0.5" step="0.5" value={f.hoursPerWeek} onChange={(e) => setF({ ...f, hoursPerWeek: e.target.value })} /></label>{" "}
          <label>From<input required type="date" value={f.fromDate} onChange={(e) => setF({ ...f, fromDate: e.target.value })} /></label>{" "}
          <label>To<input required type="date" value={f.toDate} onChange={(e) => setF({ ...f, toDate: e.target.value })} /></label>{" "}
          <button className="btn" type="submit">{editing ? "Save changes" : "Add plan"}</button>{editing && <>{" "}<button className="btn" type="button" onClick={() => { setEditing(null); setF(blank); }}>Cancel</button></>}
        </form>
        <h3>Balancing</h3>
        <button className="btn" type="button" onClick={() => tpBalance(null, weeks).then(setMoves).catch((x) => fail(x))}>Suggest how to balance the load</button>
        {moves && (moves.length === 0 ? <p>Nobody is over-booked in this period.</p> : <ul>{moves.map((m, i) => <li key={i}>{m.type === "MOVE" ? `Week of ${m.weekStart}: move ${m.hours}h of project ${m.projectId} from ${m.from} to ${m.to}.` : `Week of ${m.weekStart}: ${m.from} is ${m.overByHours}h over and nobody has free hours.`}</li>)}</ul>)}
        <p>These are suggestions only. Use Edit on a plan above to act on them.</p>
      </>}
    </div>
  );
}

/** A private timer for deep work. Only you see your sessions. */
export function Focus({ fail, show }) {
  const pick = usePickers({ projects: false, people: false, tasks: true });
  const [d, setD] = useState(null), [goal, setGoal] = useState(""), [planned, setPlanned] = useState(25), [taskId, setTaskId] = useState(""), [now, setNow] = useState(Date.now());
  const load = useCallback(() => tpFocus().then(setD).catch((e) => fail(e)), []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  useEffect(() => { const t = setInterval(() => setNow(Date.now()), 1000); return () => clearInterval(t); }, []);
  if (!d) return <p role="status">Loading…</p>;
  const a = d.active, elapsed = a ? Math.max(0, Math.floor((now - new Date(a.startedAt).getTime()) / 1000)) : 0;
  const stop = (logTime) => tpStopFocus(a.id, { logTime }).then(() => { show(logTime ? "Saved as time on the task." : "Session ended.", "success"); load(); }).catch((x) => fail(x));
  return (
    <div>
      <p>Today: {hm(d.todayMinutes)}{d.dailyGoalMin ? ` of ${hm(d.dailyGoalMin)} goal` : ""}. Only you can see your focus sessions.</p>
      {a ? <div role="timer" aria-label="Focus timer"><p style={{ fontSize: "3rem", margin: 0 }}>{String(Math.floor(elapsed / 60)).padStart(2, "0")}:{String(elapsed % 60).padStart(2, "0")}</p><p>{a.goal || "Focus session"} · planned {a.plannedMin} minutes</p>
        <button className="btn" type="button" onClick={() => stop(false)}>Stop</button>{" "}{a.taskId && <button className="btn" type="button" onClick={() => stop(true)}>Stop and record as time on the task</button>}</div>
        : <form onSubmit={(e) => { e.preventDefault(); tpStartFocus({ goal, plannedMin: Number(planned), ...(taskId ? { taskId } : {}) }).then(() => { setGoal(""); load(); }).catch((x) => fail(x)); }}>
          <label>What will you focus on?<input maxLength={200} value={goal} onChange={(e) => setGoal(e.target.value)} /></label>{" "}
          <label>Minutes<input type="number" min="5" max="240" value={planned} onChange={(e) => setPlanned(e.target.value)} /></label>{" "}
          <label>Task (to record the time on it)<select value={taskId} onChange={(e) => setTaskId(e.target.value)}><option value="">None</option>{pick.tasks.map((t) => <option key={t.id} value={t.id}>{t.title}</option>)}</select></label>{" "}
          <button className="btn" type="submit">Start focus</button></form>}
      <label>Daily goal (minutes)<input type="number" min="0" max="960" defaultValue={d.dailyGoalMin} onBlur={(e) => tpFocusGoal(Number(e.target.value || 0)).then(load).catch((x) => fail(x))} /></label>
      <h3>Recent sessions</h3>
      <ul>{d.sessions.filter((s) => s.status === "DONE").map((s) => <li key={s.id}>{new Date(s.startedAt).toLocaleString()} · {s.actualMin} min{s.goal ? ` · ${s.goal}` : ""}{s.recordedAsTime ? " · recorded as time" : ""}</li>)}</ul>
    </div>
  );
}

/** Your own plan for today against the time you logged, and week-by-week trends of your logged time. */
export function MyPlanAndTrends({ fail, show }) {
  const today = new Date().toISOString().slice(0, 10);
  const [plan, setPlan] = useState(null), [items, setItems] = useState([]), [trends, setTrends] = useState(null);
  const load = useCallback(() => Promise.all([tpDayPlan(today), tpTrends(8)]).then(([p, t]) => { setPlan(p); setItems(p.items || []); setTrends(t); }).catch((e) => fail(e)), [today]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  if (!plan || !trends) return <p role="status">Loading…</p>;
  const setItem = (i, patch) => setItems(items.map((x, j) => (j === i ? { ...x, ...patch } : x)));
  return (
    <div>
      <h3>Today's plan</h3>
      <p>Planned {hm(items.reduce((a, x) => a + Number(x.plannedMin || 0), 0))}. Logged so far {hm(plan.loggedMinutes)}. Only you can see this plan.</p>
      <ul style={{ listStyle: "none", padding: 0 }}>{items.map((x, i) => <li key={i}>
        <input type="checkbox" aria-label={`Done: ${x.text}`} checked={!!x.done} onChange={(e) => setItem(i, { done: e.target.checked })} />{" "}
        <input aria-label="What" maxLength={200} value={x.text} onChange={(e) => setItem(i, { text: e.target.value })} />{" "}
        <input aria-label="Minutes" type="number" min="0" max="960" value={x.plannedMin} onChange={(e) => setItem(i, { plannedMin: Number(e.target.value) })} />{" "}
        <button className="btn" type="button" onClick={() => setItems(items.filter((_, j) => j !== i))}>Remove</button></li>)}</ul>
      <button className="btn" type="button" onClick={() => setItems([...items, { text: "", plannedMin: 30, done: false }])}>Add item</button>{" "}
      <button className="btn" type="button" onClick={() => tpSaveDayPlan(today, items).then((p) => { setPlan(p); setItems(p.items); show("Plan saved.", "success"); }).catch((x) => fail(x))}>Save plan</button>
      <h3>Your last 8 weeks</h3>
      <table className="crm-table"><thead><tr><th>Week of</th><th className="acc-num">Logged</th><th className="acc-num">Billable</th><th className="acc-num">Days worked</th><th className="acc-num">Focus</th><th className="acc-num">Change</th></tr></thead>
        <tbody>{trends.weeks.map((w) => <tr key={w.weekStart}><td>{w.weekStart}</td><td className="acc-num">{hm(w.loggedMinutes)}</td><td className="acc-num">{w.billablePercent}%</td><td className="acc-num">{w.daysWorked}</td><td className="acc-num">{hm(w.focusMinutes)}</td><td className="acc-num">{w.changeFromPreviousWeek == null ? "" : `${w.changeFromPreviousWeek > 0 ? "+" : ""}${w.changeFromPreviousWeek} min`}</td></tr>)}</tbody></table>
    </div>
  );
}

const monthOf = (d) => d.toISOString().slice(0, 7);

/** Your time entries with a way to correct one (a reason is required and the original is kept), and a month at a glance. */
export function EntriesAndMonth({ me, fail, show }) {
  const [month, setMonth] = useState(monthOf(new Date())), [email, setEmail] = useState(""), [m, setM] = useState(null), [rows, setRows] = useState([]);
  const pick = usePickers({ projects: false, people: true, tasks: false });
  const load = useCallback(() => {
    const [y, mo] = month.split("-").map(Number), last = new Date(y, mo, 0).getDate();
    return Promise.all([tpMonth(month, email || undefined), tpEntries(`${month}-01`, `${month}-${String(last).padStart(2, "0")}`, email || undefined)]).then(([a, b]) => { setM(a); setRows(b); }).catch((e) => fail(e));
  }, [month, email]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  const correct = (r) => {
    const mins = window.prompt("Corrected minutes", String(r.minutes)); if (mins == null) return;
    const reason = window.prompt("Why is this being corrected?"); if (!reason) return;
    tpCorrect(r.taskId, r.logId, { minutes: Number(mins), reason }).then(() => { show("Entry corrected. The original is kept in the audit trail.", "success"); load(); }).catch((x) => fail(x));
  };
  return (
    <div>
      <label>Month<input type="month" value={month} onChange={(e) => setMonth(e.target.value)} /></label>{" "}
      {me.manager && <label>Person<select value={email} onChange={(e) => setEmail(e.target.value)}><option value="">Everyone</option>{pick.people.map((p) => <option key={p.email} value={p.email}>{p.name ? `${p.name} (${p.email})` : p.email}</option>)}</select></label>}
      {m && <p>{m.person}: {hm(m.totalMinutes)} logged, {hm(m.billableMinutes)} billable ({hm(m.billableMinutesAfterRounding)} after the rounding rule).</p>}
      {m && <table className="crm-table"><thead><tr><th>Day</th><th className="acc-num">Logged</th><th className="acc-num">Billable</th></tr></thead>
        <tbody>{m.days.filter((d) => d.minutes > 0).map((d) => <tr key={d.date}><td>{d.date}</td><td className="acc-num">{hm(d.minutes)}</td><td className="acc-num">{hm(d.billableMinutes)}</td></tr>)}</tbody></table>}
      <h3>Entries</h3>
      <table className="crm-table"><thead><tr><th>When</th><th>Who</th><th>Task</th><th className="acc-num">Time</th><th>Billable</th><th>Note</th><th /></tr></thead>
        <tbody>{rows.map((r) => <tr key={r.logId}><td>{new Date(r.loggedAt).toLocaleString()}</td><td>{r.loggedBy}</td><td>{r.taskTitle}</td><td className="acc-num">{hm(r.minutes)}</td><td>{r.billable ? "Yes" : "No"}</td>
          <td>{r.description}{r.corrected ? ` (corrected: ${r.correctionReason})` : ""}{r.invoiced ? " (invoiced)" : ""}</td>
          <td>{!r.invoiced && <button className="btn" type="button" onClick={() => correct(r)}>Correct</button>}</td></tr>)}</tbody></table>
    </div>
  );
}
