import { useCallback, useEffect, useState } from "react";
import { getMyWorkPlan, getTeamWorkPlan, setMyWorkPlan } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const MODES = [["IN_OFFICE", "In the office"], ["REMOTE", "Remote"], ["ON_LOCATION", "On location"]];
const iso = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
const nextDays = (n) => Array.from({ length: n }, (_, i) => { const d = new Date(); d.setDate(d.getDate() + i); return iso(d); });

/** Where I plan to work over the next two weeks, and how many people plan each way. A plan is an intention; attendance still records what happened. */
export default function WorkPlanSection({ hasRecord }) {
  const { show } = useToast();
  const days = nextDays(14);
  const [mine, setMine] = useState({});
  const [team, setTeam] = useState({});
  const [error, setError] = useState(false);

  const load = useCallback(async () => {
    try {
      const [m, t] = await Promise.all([hasRecord ? getMyWorkPlan(days[0], days[13]) : [], getTeamWorkPlan(days[0], days[13])]);
      setMine(Object.fromEntries(m.map((p) => [p.date, p.mode]))); setTeam(Object.fromEntries(t.map((d) => [d.date, d]))); setError(false);
    } catch { setError(true); }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [hasRecord]);
  useEffect(() => { load(); }, [load]);

  const choose = async (date, mode) => {
    try { await setMyWorkPlan(date, mode); await load(); } catch (e) { show(e?.response?.data?.message || "The plan could not be saved.", "error"); }
  };

  return (
    <section aria-label="Work plan">
      <h3>Work plan</h3>
      <p className="muted">Tell your team where you plan to work. This is a plan only; it does not clock you in.</p>
      {error && <p role="alert">Couldn't load the work plan.</p>}
      <table className="crm-table">
        <thead><tr><th>Day</th>{hasRecord && <th>My plan</th>}<th>Office</th><th>Remote</th><th>On location</th></tr></thead>
        <tbody>
          {days.map((d) => (
            <tr key={d}>
              <td>{new Date(`${d}T00:00:00`).toLocaleDateString([], { weekday: "short", day: "numeric", month: "short" })}</td>
              {hasRecord && (
                <td><select aria-label={`Plan for ${d}`} value={mine[d] || ""} onChange={(e) => choose(d, e.target.value)}>
                  <option value="">Not planned</option>{MODES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
                </select></td>
              )}
              <td>{team[d]?.IN_OFFICE || 0}{Number(team[d]?.officeCapacity) > 0 ? ` of ${team[d].officeCapacity}` : ""}</td><td>{team[d]?.REMOTE || 0}</td><td>{team[d]?.ON_LOCATION || 0}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
