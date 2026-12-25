import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { getSelfTeam } from "../../api/hr";

const Empty = ({ children }) => <p className="muted">{children}</p>;
const who = (r) => <Link to={`/hr/employees/${r.employeeId}`}>{r.employee}</Link>;

/** What a manager needs for the people below them. HR administrators see everyone. Leave reasons, pay and personal details are never shown here. */
export default function MyTeamView() {
  const [view, setView] = useState("all");
  const [t, setT] = useState(null);
  const [error, setError] = useState(false);
  const load = useCallback(async () => { try { setError(false); setT(await getSelfTeam(view)); } catch { setError(true); } }, [view]);
  useEffect(() => { load(); }, [load]);

  if (error) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load your team.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!t) return <div className="crm-page" role="status">Loading…</div>;
  if (!t.manages) return <div className="crm-page"><div className="empty-state"><p>Nobody reports to you, so there is no team to show.</p></div></div>;

  return (
    <div className="crm-page">
      <div className="crm-panel">
        <label>Show<select aria-label="Team scope" value={view} onChange={(e) => setView(e.target.value)}><option value="all">Everyone below me</option><option value="direct">Direct reports only</option></select></label>
        <ul className="crm-stats" aria-label="Team summary">
          <li>{t.people} people</li>
          <li>{t.awayToday} away today</li>
          <li><Link to="/hr/leave">{t.pendingLeave} leave request{t.pendingLeave === 1 ? "" : "s"} waiting</Link></li>
          <li><Link to="/hr/attendance">{t.pendingAttendanceFixes} attendance correction{t.pendingAttendanceFixes === 1 ? "" : "s"} waiting</Link></li>
        </ul>
      </div>
      <section aria-label="Away" className="crm-panel"><h4>Away in the next two weeks</h4>
        {t.away.length === 0 ? <Empty>Nobody is booked off.</Empty> : <ul>{t.away.map((r, i) => <li key={i}>{who(r)}: {r.fromDate} to {r.toDate}{r.halfDay ? " (half day)" : ""}{r.awayToday ? " — away today" : ""}</li>)}</ul>}
      </section>
      <section aria-label="Probation" className="crm-panel"><h4>Probation ending within 30 days</h4>
        {t.probationEnding.length === 0 ? <Empty>None.</Empty> : <ul>{t.probationEnding.map((r) => <li key={r.employeeId}>{who(r)}: {r.probationEndDate}{r.overdue ? " (past due, decide now)" : ""}</li>)}</ul>}
      </section>
      <section aria-label="Overdue tasks" className="crm-panel"><h4>Overdue onboarding or offboarding steps</h4>
        {t.overdueTasks.length === 0 ? <Empty>Nothing overdue.</Empty> : <ul>{t.overdueTasks.map((r, i) => <li key={i}>{who(r)}: {r.title} (due {r.dueDate})</li>)}</ul>}
      </section>
      <section aria-label="Anniversaries" className="crm-panel"><h4>Work anniversaries and new joiners</h4>
        {t.anniversaries.length === 0 && t.newJoiners.length === 0 ? <Empty>None in the next 30 days.</Empty> : (
          <ul>{t.anniversaries.map((r) => <li key={"a" + r.employeeId}>{who(r)}: {r.years} year{r.years === 1 ? "" : "s"} on {r.date}</li>)}
            {t.newJoiners.map((r) => <li key={"n" + r.employeeId}>{who(r)}: joined {r.joinDate}</li>)}</ul>
        )}
      </section>
      <section aria-label="By type" className="crm-panel"><h4>By employment type</h4>
        <ul>{Object.entries(t.byEmploymentType).map(([k, n]) => <li key={k}>{k.replaceAll("_", " ").toLowerCase()}: {n}</li>)}</ul>
      </section>
    </div>
  );
}
