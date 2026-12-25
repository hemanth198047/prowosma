import { useCallback, useEffect, useState } from "react";
import { getHrDepartments, getWorkPlanReport, getWorkPlanSettings, saveWorkPlanSettings } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const iso = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Office limits and required office days (HR), and plan against requirement and against check-ins (each person, their managers, HR). */
export default function WorkPlanReportSection({ admin }) {
  const { show } = useToast();
  const [weeksBack, setWeeksBack] = useState(2);
  const [report, setReport] = useState(null);
  const [settings, setSettings] = useState(null);
  const [deps, setDeps] = useState([]);
  const [form, setForm] = useState({ officeCapacity: "0", requiredOfficeDays: "0", departmentCapacity: {} });
  const load = useCallback(async () => {
    const from = new Date(); from.setDate(from.getDate() - weeksBack * 7); const to = new Date(); to.setDate(to.getDate() + 14);
    try { setReport(await getWorkPlanReport(iso(from), iso(to))); } catch { setReport(false); }
    try {
      const s = await getWorkPlanSettings(); setSettings(s);
      if (admin) { setForm({ officeCapacity: String(s.officeCapacity ?? 0), requiredOfficeDays: String(s.requiredOfficeDays ?? 0), departmentCapacity: Object.fromEntries(Object.entries(s.departmentCapacity || {}).map(([k, v]) => [k, String(v)])) }); setDeps(await getHrDepartments()); }
    } catch { /* limits stay unknown; the report still shows */ }
  }, [weeksBack, admin]);
  useEffect(() => { load(); }, [load]);
  const save = async (e) => {
    e.preventDefault();
    try { await saveWorkPlanSettings({ officeCapacity: form.officeCapacity, requiredOfficeDays: form.requiredOfficeDays, departmentCapacity: form.departmentCapacity }); show("Saved.", "success"); load(); }
    catch (x) { show(errText(x, "Couldn't save."), "error"); }
  };
  if (report === false) return <section aria-label="Plan against actual"><h3>Plan against actual</h3><p role="alert">Couldn't load the report.</p></section>;
  return (
    <section aria-label="Plan against actual">
      <h3>Plan against actual</h3>
      {settings && <p className="muted">{Number(settings.requiredOfficeDays) > 0 ? `The company asks for ${settings.requiredOfficeDays} office day(s) a week.` : "No required office days are set."}{Number(settings.officeCapacity) > 0 ? ` The office has ${settings.officeCapacity} places a day.` : ""}</p>}
      {admin && <form className="crm-panel acc-form-grid" aria-label="Office limits" onSubmit={save}>
        <label>Office places per day (0 = no limit)<input type="number" min={0} value={form.officeCapacity} onChange={(e) => setForm({ ...form, officeCapacity: e.target.value })} /></label>
        <label>Required office days a week (0 to 5)<input type="number" min={0} max={5} value={form.requiredOfficeDays} onChange={(e) => setForm({ ...form, requiredOfficeDays: e.target.value })} /></label>
        {deps.map((d) => <label key={d.id}>Places for {d.name} (0 = no limit)<input type="number" min={0} value={form.departmentCapacity[d.id] ?? "0"} onChange={(e) => setForm({ ...form, departmentCapacity: { ...form.departmentCapacity, [d.id]: e.target.value } })} /></label>)}
        <button className="btn" type="submit">Save limits</button>
      </form>}
      <label>Look back<select value={weeksBack} onChange={(e) => setWeeksBack(Number(e.target.value))}>{[1, 2, 4, 6].map((w) => <option key={w} value={w}>{w} week{w > 1 ? "s" : ""}</option>)}</select></label>
      {!report ? null : report.people.length === 0 ? <p className="muted">No people to show.</p> : <>
        <p>{report.peopleShort} of {report.people.length} are short of the required office days in this period ({report.from} to {report.to}).</p>
        <table className="crm-table"><thead><tr><th>Person</th><th className="acc-num">Office</th><th className="acc-num">Remote</th><th className="acc-num">On location</th><th className="acc-num">Short of required</th><th className="acc-num">Checked in</th><th className="acc-num">Planned, no check-in</th><th className="acc-num">Checked in, no plan</th></tr></thead>
          <tbody>{report.people.map((p) => <tr key={p.employeeId}><td>{p.name}</td><td className="acc-num">{p.office}</td><td className="acc-num">{p.remote}</td><td className="acc-num">{p.onLocation}</td><td className="acc-num">{p.shortOfRequired}</td><td className="acc-num">{p.attended}</td><td className="acc-num">{p.plannedButNoCheckIn}</td><td className="acc-num">{p.attendedWithoutPlan}</td></tr>)}</tbody></table>
        <p className="muted">Check-ins don't say where the person worked, so office and remote can only be compared as planned. Leave, holidays and weekends are not counted against anyone.</p>
      </>}
    </section>
  );
}
