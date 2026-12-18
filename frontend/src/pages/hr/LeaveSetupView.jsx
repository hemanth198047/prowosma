import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { addHoliday, carryOverLeave, getHolidays, getLeaveTypes, removeHoliday, saveLeaveType } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

export default function LeaveSetupView() {
  const { admin } = useOutletContext();
  const { show } = useToast();
  const [year, setYear] = useState(new Date().getFullYear());
  const [types, setTypes] = useState([]);
  const [holidays, setHolidays] = useState([]);
  const [error, setError] = useState(false);
  const blankType = { name: "", daysPerYear: "", accrual: "UPFRONT", carryOverMax: "0" };
  const [lt, setLt] = useState(blankType);
  const [hd, setHd] = useState({ date: "", name: "" });
  const load = useCallback(async () => { try { setError(false); setTypes(await getLeaveTypes()); setHolidays(await getHolidays(year)); } catch { setError(true); } }, [year]);
  useEffect(() => { load(); }, [load]);
  if (!admin) return <div className="crm-page"><div className="empty-state"><p>Only HR administrators can change this.</p></div></div>;
  const run = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); return true; } catch (e) { show(errText(e, "Couldn't save."), "error"); return false; } };
  return (
    <div className="crm-page">
      {error && <div role="alert" className="empty-state"><p>Couldn't load.</p><button className="btn" type="button" onClick={load}>Retry</button></div>}
      <section>
        <h3>Leave types</h3>
        <p className="muted">Saturdays, Sundays and the holidays below are never counted as leave. Changing the yearly days affects balances created from now on, not ones that already exist.</p>
        <form className="crm-panel acc-form-grid" aria-label="New leave type" onSubmit={async (e) => { e.preventDefault(); if (await run(() => saveLeaveType(null, lt), "Leave type added.")) setLt(blankType); }}>
          <label>Name<input required value={lt.name} onChange={(e) => setLt({ ...lt, name: e.target.value })} /></label>
          <label>Days per year<input required inputMode="decimal" value={lt.daysPerYear} onChange={(e) => setLt({ ...lt, daysPerYear: e.target.value })} /></label>
          <label>Earned<select value={lt.accrual} onChange={(e) => setLt({ ...lt, accrual: e.target.value })}><option value="UPFRONT">All at the start of the year</option><option value="MONTHLY">Month by month</option></select></label>
          <label>Most days carried over<input inputMode="decimal" value={lt.carryOverMax} onChange={(e) => setLt({ ...lt, carryOverMax: e.target.value })} /></label>
          <button className="btn" type="submit">Add leave type</button>
        </form>
        <table className="crm-table"><thead><tr><th>Name</th><th>Days per year</th><th>Earned</th><th>Carry-over limit</th><th /></tr></thead>
          <tbody>{types.map((t) => (
            <tr key={t.id}><td>{t.name}{!t.active && <span className="muted"> (inactive)</span>}</td><td className="acc-num">{t.daysPerYear}</td><td>{t.accrual === "MONTHLY" ? "Monthly" : "Upfront"}</td><td className="acc-num">{t.carryOverMax}</td>
              <td><button className="btn" type="button" onClick={() => run(() => saveLeaveType(t.id, { active: !t.active }), t.active ? "Leave type deactivated." : "Leave type reactivated.")}>{t.active ? "Deactivate" : "Reactivate"}</button></td></tr>))}
          </tbody></table>
      </section>
      <section aria-label="Carry-over">
        <h3>Year-end carry-over</h3>
        <p className="muted">Moves each person's unused days from the year before into {new Date().getFullYear()}, up to each type's limit. Running it twice changes nothing the second time. People who joined later or have left are skipped.</p>
        <button className="btn" type="button" onClick={async () => { try { const r = await carryOverLeave(new Date().getFullYear()); show(`Carried ${r.daysCarried} day(s) for ${r.people} person(s).`, "success"); } catch (e) { show(errText(e, "Couldn't run carry-over."), "error"); } }}>Carry over into {new Date().getFullYear()}</button>
      </section>
      <section>
        <h3>Holidays</h3>
        <label>Year <input type="number" aria-label="Year" value={year} onChange={(e) => setYear(Number(e.target.value) || year)} /></label>
        <form className="crm-panel acc-form-grid" aria-label="New holiday" onSubmit={async (e) => { e.preventDefault(); if (await run(() => addHoliday(hd), "Holiday added.")) setHd({ date: "", name: "" }); }}>
          <label>Date<input required type="date" value={hd.date} onChange={(e) => setHd({ ...hd, date: e.target.value })} /></label>
          <label>Name<input required value={hd.name} onChange={(e) => setHd({ ...hd, name: e.target.value })} /></label>
          <button className="btn" type="submit">Add holiday</button>
        </form>
        {holidays.length === 0 ? <p className="muted">No holidays for {year}.</p> : (
          <table className="crm-table"><thead><tr><th>Date</th><th>Name</th><th /></tr></thead>
            <tbody>{holidays.map((h) => <tr key={h.id}><td>{h.date}</td><td>{h.name}</td><td><button className="btn" type="button" onClick={() => run(() => removeHoliday(h.id), "Holiday removed.")}>Remove</button></td></tr>)}</tbody></table>
        )}
      </section>
    </div>
  );
}
