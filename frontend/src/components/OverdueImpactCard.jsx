import { useCallback, useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import { AlarmClock, CalendarPlus, CalendarClock, Sparkles } from "lucide-react";
import { getOverdueImpact, explainOverdueImpact } from "../api/overdue";
import { checkInLink, headline, lateLabel } from "../utils/overdueImpact";
import "../styles/pages/overdue-impact.css";

const when = (iso) => (iso ? new Date(iso).toLocaleString([], { weekday: "short", day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" }) : "");

/**
 * "What late work is costing": the overdue tasks that matter most, each with the facts Prowosma has recorded about what is waiting on it, and a
 * one-click way to raise it in the next meeting or set up a check-in. Nothing is estimated: a task with no recorded impact says so.
 * An AI sentence appears under the facts when AI is on; it only restates them.
 */
export default function OverdueImpactCard({ limit = 3, where = "dashboard" }) {
  const [data, setData] = useState(null);
  const [scope, setScope] = useState("mine");
  const asked = useRef("");

  const load = useCallback(() => {
    getOverdueImpact({ scope, limit }).then((r) => setData(r.data)).catch(() => setData(null));
  }, [scope, limit]);
  useEffect(() => {
    load();
    window.addEventListener("uma:changed", load);
    return () => window.removeEventListener("uma:changed", load);
  }, [load]);

  // Ask for the missing AI sentences once per picture; the facts are already on screen without them.
  useEffect(() => {
    if (!data || !data.pendingExplanations || !data.ai?.available) return;
    const key = `${scope}:${data.items.map((i) => i.taskId).join(",")}`;
    if (asked.current === key) return;
    asked.current = key;
    explainOverdueImpact({ scope, limit }).then((r) => setData(r.data)).catch(() => {});
  }, [data, scope, limit]);

  if (!data || (!data.total && !data.projects?.length)) return null;   // nothing late (or not available): no card
  const shown = data.items || [];

  return (
    <section className={`odi odi--${where}`} aria-label="What overdue work is costing">
      <div className="odi-head">
        <h2 className="odi-title"><AlarmClock size={16} aria-hidden="true" /> What overdue work is costing</h2>
        {data.canSeeTeam && (
          <div className="odi-scope" role="group" aria-label="Whose work">
            <button type="button" aria-pressed={scope === "mine"} onClick={() => setScope("mine")}>Mine</button>
            <button type="button" aria-pressed={scope === "team"} onClick={() => setScope("team")}>Team</button>
          </div>
        )}
      </div>
      {headline(data) && <p className="odi-sub">{headline(data)}</p>}

      <ul className="odi-list">
        {shown.map((i) => (
          <li key={i.taskId} className={`odi-item odi-item--${String(i.level).toLowerCase()}`}>
            <div className="odi-row">
              <Link to={`/tasks?highlight=${encodeURIComponent(i.taskId)}`} className="odi-task">{i.title}</Link>
              <span className="odi-late">{lateLabel(i.daysLate)}</span>
            </div>
            {(i.projectName || (scope === "team" && i.assignees?.length > 0)) && (
              <p className="odi-meta">{[i.projectName, scope === "team" ? i.assignees.join(", ") : ""].filter(Boolean).join(" · ")}</p>
            )}
            {i.impactRecorded ? (
              <ul className="odi-facts">{i.facts.filter((f) => f.kind !== "LATE").map((f, k) => <li key={k}>{f.text}</li>)}</ul>
            ) : (
              <p className="odi-none">No other impact is recorded for this task.</p>
            )}
            {i.explanation && <p className="odi-ai"><Sparkles size={12} aria-hidden="true" /> {i.explanation} <span className="odi-ai-tag">AI summary of the facts above</span></p>}
            <div className="odi-actions">
              {i.raiseIn && <Link to={`/meetings/${i.raiseIn.id}`} className="odi-act"><CalendarClock size={13} aria-hidden="true" /> Raise it in “{i.raiseIn.title}” · {when(i.raiseIn.at)}</Link>}
              <Link to={checkInLink(i)} className="odi-act"><CalendarPlus size={13} aria-hidden="true" /> Schedule a check-in</Link>
            </div>
          </li>
        ))}
      </ul>
      {data.total > shown.length && <p className="odi-more">{data.total - shown.length} more overdue. <Link to="/tasks">See all tasks</Link></p>}

      {data.projects?.length > 0 && (
        <div className="odi-projects">
          <h3>Projects past their deadline</h3>
          <ul>
            {data.projects.map((p) => (
              <li key={p.id}>
                <Link to={`/projects?highlight=${encodeURIComponent(p.id)}`}>{p.name}</Link>
                <span> · {p.daysLate} {p.daysLate === 1 ? "day" : "days"} past its deadline · {p.percentDone}% done · {p.openTasks} open</span>
                {p.raiseIn
                  ? <Link to={`/meetings/${p.raiseIn.id}`} className="odi-act"> Raise it in “{p.raiseIn.title}”</Link>
                  : <Link to={`/meetings?add=schedule&title=${encodeURIComponent(`Check-in: ${p.name}`)}&projectId=${p.id}`} className="odi-act"> Schedule a check-in</Link>}
              </li>
            ))}
          </ul>
        </div>
      )}
    </section>
  );
}
