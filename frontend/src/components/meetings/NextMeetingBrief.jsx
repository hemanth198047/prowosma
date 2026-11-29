import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { ClipboardCopy, Loader2 } from "lucide-react";
import { getUmaBrief } from "../../api/aiMeetingAssistant";
import { useToast } from "../ToastContext";
import ProjectLinker from "./ProjectLinker";
import { KIND_LABEL, URGENT_KINDS, relativeWhen, agendaText } from "../../utils/meetingBrief";

const whenLabel = (iso) => (iso ? new Date(iso).toLocaleString([], { weekday: "short", day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" }) : "");
const day = (iso) => (iso ? new Date(iso).toLocaleDateString([], { day: "numeric", month: "short" }) : "");

/**
 * "Before your next meeting": no choosing. It briefs the soonest upcoming meeting by itself: how it went last time, and a short list of what to raise,
 * most urgent first. The list is only ever made from what was recorded; when there is nothing, it says so and why.
 */
export default function NextMeetingBrief({ projects = [] }) {
  const { show: toast } = useToast();
  const [meetingId, setMeetingId] = useState("");
  const [brief, setBrief] = useState(null);
  const [failed, setFailed] = useState(false);

  const load = useCallback(() => {
    getUmaBrief(meetingId || undefined).then((r) => { setBrief(r.data); setFailed(false); }).catch(() => setFailed(true));
  }, [meetingId]);
  useEffect(() => {
    load();
    window.addEventListener("uma:changed", load);
    return () => window.removeEventListener("uma:changed", load);
  }, [load]);

  if (failed) return <section className="mft-prepare" aria-label="Before your next meeting"><h2 className="pg-section-title">Before your next meeting</h2><p className="uma-hint">The brief couldn't be loaded. Reload the page to try again.</p></section>;
  if (!brief) return <section className="mft-prepare" aria-label="Before your next meeting"><h2 className="pg-section-title">Before your next meeting</h2><p className="uma-hint" role="status"><Loader2 size={13} className="uma-spin" aria-hidden="true" /> Getting ready…</p></section>;

  const next = brief.next;
  const points = brief.points || [];
  const urgent = brief.counts?.attention > 0;
  const copy = async () => {
    try { await navigator.clipboard.writeText(agendaText(brief)); toast("Agenda copied.", "success"); }
    catch { toast("Couldn't copy. Select the list and copy it.", "error"); }
  };

  return (
    <section className="mft-prepare" aria-label="Before your next meeting">
      <div className="mft-prepare-head">
        <h2 className="pg-section-title">Before your next meeting</h2>
        {(brief.upcoming?.length > 0) && (
          <select value={meetingId || next?.id || ""} onChange={(e) => setMeetingId(e.target.value)} aria-label="Brief me for a different meeting">
            {next && <option value={next.id}>{next.title} · {whenLabel(next.meetingAt)}</option>}
            {brief.upcoming.map((m) => <option key={m.id} value={m.id}>{m.title} · {whenLabel(m.meetingAt)}</option>)}
          </select>
        )}
      </div>

      {next && (
        <p className="mft-next">
          <Link to={`/meetings/${next.id}`}><strong>{next.title}</strong></Link>
          <span> · {whenLabel(next.meetingAt)} ({relativeWhen(next.minutesAway)})</span>
          {next.attendees?.length > 0 && <span> · {next.attendees.length} invited</span>}
          {next.repeats && <span> · repeats {next.repeats}</span>}
        </p>
      )}

      <p className={`mft-headline${urgent ? " is-urgent" : ""}`} role="status">{brief.headline}</p>

      {brief.reason === "NO_CONTEXT" && next && (
        <>
          <p className="uma-hint">This meeting isn't linked to a project, so there is nothing earlier to compare with. Link it and its open work appears here.</p>
          <ProjectLinker meeting={next} projects={projects} canManage={!!next.canManage} onChanged={load} compact />
        </>
      )}
      {brief.reason === "NO_UPCOMING" && !points.length && <p className="uma-hint">When you schedule a meeting, what to raise in it appears here.</p>}

      {points.length > 0 && (
        <>
          <h3 className="mft-sub">What to raise</h3>
          <ol className="mft-points">
            {points.map((p, i) => (
              <li key={`${p.kind}-${i}`} className={URGENT_KINDS.has(p.kind) ? "is-urgent" : ""}>
                <span className={`mft-kind mft-kind--${p.kind.toLowerCase()}`}>{KIND_LABEL[p.kind] || p.kind}</span>
                <span className="mft-point-text">
                  {p.meetingId ? <Link to={`/meetings/${p.meetingId}`}>{p.text}</Link> : p.text}
                  {p.meta && <small>{p.meta}</small>}
                </span>
              </li>
            ))}
          </ol>
          {brief.morePoints > 0 && <p className="uma-fine">and {brief.morePoints} more in your open follow-ups</p>}
        </>
      )}

      {brief.last && (
        <div className="mft-last">
          <h3 className="mft-sub">Last time · <Link to={`/meetings/${brief.last.id}`}>{brief.last.title}</Link>, {day(brief.last.meetingAt)}</h3>
          {brief.last.summary && <p>{brief.last.summary}</p>}
          {brief.last.decisions?.length > 0 && (
            <ul className="mft-decided">{brief.last.decisions.map((d) => <li key={d}>Decided: {d}</li>)}</ul>
          )}
        </div>
      )}

      {next && (
        <div className="mft-brief-actions">
          <button type="button" className="btn-secondary pg-btn" onClick={copy}><ClipboardCopy size={14} aria-hidden="true" />Copy as agenda</button>
        </div>
      )}
    </section>
  );
}
