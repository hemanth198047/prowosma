import { useState } from "react";
import { Link } from "react-router-dom";
import { FolderKanban } from "lucide-react";
import { setUmaMeetingProject } from "../../api/aiMeetingAssistant";
import { useToast } from "../ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { suggestProject } from "../../utils/meetingProject";

/**
 * Link a meeting to a project, whatever way it came in (scheduled here, imported from Google Calendar, uploaded). If the title names one project,
 * that is offered as one click. For a repeating meeting one click links every meeting of the series.
 */
export default function ProjectLinker({ meeting, projects, canManage, onChanged, compact = false }) {
  const { show: toast } = useToast();
  const [editing, setEditing] = useState(false);
  const [pick, setPick] = useState("");
  const [wholeSeries, setWholeSeries] = useState(true);
  const [busy, setBusy] = useState(false);
  const isOpen = (p) => !p.archived && !["DONE", "COMPLETED", "CANCELLED", "CLOSED", "ARCHIVED"].includes(String(p.status || "").toUpperCase());
  const open = (projects || []).filter((p) => isOpen(p) || p.id === meeting.projectId).sort((a, b) => String(a.name).localeCompare(String(b.name)));
  const current = open.find((p) => p.id === meeting.projectId);
  const suggestion = !meeting.projectId ? suggestProject(meeting.title, open) : null;
  const inSeries = !!meeting.seriesId;

  const save = async (projectId) => {
    setBusy(true);
    try {
      await setUmaMeetingProject(meeting.id, projectId, inSeries && wholeSeries);
      toast(projectId ? "Linked to the project." : "Unlinked from the project.", "success");
      setEditing(false); setPick("");
      onChanged();
    } catch (e) { toast(apiErrorMessage(e, "The project couldn't be changed."), "error"); }
    finally { setBusy(false); }
  };

  if (!canManage && !meeting.projectId) return null;
  if (meeting.projectId && !editing) {
    return (
      <p className="mft-project">
        <FolderKanban size={14} aria-hidden="true" />
        Project: {current ? <Link to={`/projects?highlight=${current.id}`}>{current.name}</Link> : <span>a project you can't see</span>}
        {canManage && <button type="button" className="uma-link" onClick={() => setEditing(true)}>Change</button>}
      </p>
    );
  }
  return (
    <div className={`mft-project mft-project--edit${compact ? " is-compact" : ""}`}>
      <p><FolderKanban size={14} aria-hidden="true" /> {meeting.projectId ? "Change the project" : "Not linked to a project yet"}</p>
      {suggestion && !editing && (
        <button type="button" className="btn-primary pg-btn" disabled={busy} onClick={() => save(suggestion.id)}>Link to "{suggestion.name}"</button>
      )}
      <div className="mft-project-row">
        <select value={pick} onChange={(e) => setPick(e.target.value)} aria-label="Project to link this meeting to">
          <option value="">{suggestion && !editing ? "Or choose another project…" : "Choose a project…"}</option>
          {open.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
        </select>
        <button type="button" className="btn-secondary pg-btn" disabled={busy || !pick} onClick={() => save(pick)}>Link</button>
        {meeting.projectId && <button type="button" className="uma-link" disabled={busy} onClick={() => save("")}>Unlink</button>}
        {editing && <button type="button" className="uma-link" onClick={() => setEditing(false)}>Cancel</button>}
      </div>
      {inSeries && (
        <label className="uma-check">
          <input type="checkbox" checked={wholeSeries} onChange={(e) => setWholeSeries(e.target.checked)} />
          <span>Every meeting in this repeating series</span>
        </label>
      )}
      <small className="uma-fine">Tasks agreed in this meeting go into the project, and its open work shows up before the next meeting.</small>
    </div>
  );
}
