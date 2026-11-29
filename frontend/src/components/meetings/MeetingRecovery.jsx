import { useEffect, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { X } from "lucide-react";
import { useToast } from "../ToastContext";
import { useConfirm } from "../../hooks/useConfirm";
import { apiErrorMessage } from "../../utils/apiError";
import {
  attachUmaTranscriptText, changeUmaMeetingDetails, cancelUmaSeries, closeUmaMeeting, fetchUmaGoogle, reopenUmaMeeting,
} from "../../api/aiMeetingAssistant";
import { recoveryOptions, possibleCauses } from "../../utils/meetingRecovery";

function Modal({ title, onClose, children }) {
  const ref = useRef(null);
  useEffect(() => {
    const prev = document.activeElement;
    ref.current?.querySelector("input, textarea, select, button")?.focus();
    const onKey = (e) => { if (e.key === "Escape") onClose(); };
    document.addEventListener("keydown", onKey);
    return () => { document.removeEventListener("keydown", onKey); prev?.focus?.(); };
  }, [onClose]);
  return (
    <div className="uma-overlay" role="presentation" onMouseDown={(e) => { if (e.target === e.currentTarget) onClose(); }}>
      <div ref={ref} className="uma-dialog" role="dialog" aria-modal="true" aria-label={title}>
        <div className="uma-dialog-head">
          <h2>{title}</h2>
          <button type="button" className="uma-icon-btn" onClick={onClose} aria-label="Close"><X size={16} /></button>
        </div>
        {children}
      </div>
    </div>
  );
}

const toLocalInput = (iso) => {
  if (!iso) return "";
  const d = new Date(iso);
  return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
};

/** Change when the meeting was, how long it ran, or its link, then look again. Only what the person changed is sent. */
export function ChangeDetailsDialog({ meeting, onClose, onSaved }) {
  const [at, setAt] = useState(toLocalInput(meeting.meetingAt));
  const [url, setUrl] = useState(meeting.meetingUrl || "");
  const [minutes, setMinutes] = useState(
    meeting.meetingAt && meeting.meetingEndAt ? String(Math.round((new Date(meeting.meetingEndAt) - new Date(meeting.meetingAt)) / 60000)) : "");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const save = async (e) => {
    e.preventDefault();
    const body = {};
    if (at && at !== toLocalInput(meeting.meetingAt)) body.start = new Date(at).toISOString();
    if (url.trim() && url.trim() !== (meeting.meetingUrl || "")) body.meetingUrl = url.trim();
    const len = parseInt(minutes, 10);
    const oldLen = meeting.meetingAt && meeting.meetingEndAt ? Math.round((new Date(meeting.meetingEndAt) - new Date(meeting.meetingAt)) / 60000) : null;
    if (len > 0 && len !== oldLen) body.durationMinutes = len;
    if (!Object.keys(body).length) { setError("Change the time, the length or the link first."); return; }
    setBusy(true); setError("");
    try { await changeUmaMeetingDetails(meeting.id, body); onSaved(); }
    catch (err) { setError(apiErrorMessage(err, "The changes couldn't be saved.")); setBusy(false); }
  };
  return (
    <Modal title="Change time or link" onClose={onClose}>
      <form onSubmit={save} className="uma-form">
        <label>When did it take place?
          <input type="datetime-local" value={at} onChange={(e) => setAt(e.target.value)} />
        </label>
        <label>How long did it run (minutes)?
          <input type="number" min="1" max="720" value={minutes} onChange={(e) => setMinutes(e.target.value)} />
        </label>
        <label>Meeting link
          <input type="url" value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://meet.google.com/abc-defg-hij" />
        </label>
        <p className="uma-fine">Prowosma forgets what it saw of the old time and checks again with the new details.</p>
        {error && <p className="uma-error" role="alert">{error}</p>}
        <div className="uma-dialog-actions">
          <button type="button" className="btn-secondary pg-btn" onClick={onClose}>Cancel</button>
          <button type="submit" className="btn-primary pg-btn" disabled={busy}>{busy ? "Saving…" : "Save and check again"}</button>
        </div>
      </form>
    </Modal>
  );
}

/** Paste notes or a transcript written by hand. They go through the same summary, decisions and actions as a recording. */
export function WriteNotesDialog({ meeting, onClose, onSaved }) {
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const save = async (e) => {
    e.preventDefault();
    if (text.trim().length < 20) { setError("Add a few sentences about what was discussed and decided."); return; }
    setBusy(true); setError("");
    try { await attachUmaTranscriptText(meeting.id, text); onSaved(); }
    catch (err) { setError(apiErrorMessage(err, "The notes couldn't be added.")); setBusy(false); }
  };
  return (
    <Modal title="Add your notes" onClose={onClose}>
      <form onSubmit={save} className="uma-form">
        <label>What was discussed, decided and agreed?
          <textarea rows={10} value={text} onChange={(e) => setText(e.target.value)}
            placeholder={"Who said or agreed what, decisions made, who does what by when…"} />
        </label>
        <p className="uma-fine">The summary is only as good as the notes. Nothing is added that isn't in what you write.</p>
        {error && <p className="uma-error" role="alert">{error}</p>}
        <div className="uma-dialog-actions">
          <button type="button" className="btn-secondary pg-btn" onClick={onClose}>Cancel</button>
          <button type="submit" className="btn-primary pg-btn" disabled={busy}>{busy ? "Adding…" : "Summarise my notes"}</button>
        </div>
      </form>
    </Modal>
  );
}

/**
 * "What would you like to do?" for a meeting with nothing to process. Every path ends the "needs attention" state:
 * fix it and look again, add what you have, write it up by hand, or close it as not held / without notes.
 */
export function MeetingRecovery({ meeting, canManage, ffConnected, onAddContent, onChanged }) {
  const { show: toast } = useToast();
  const confirm = useConfirm();
  const navigate = useNavigate();
  const [dialog, setDialog] = useState(null);
  const [busy, setBusy] = useState(false);
  if (!canManage) return <p className="uma-fine">Ask whoever set up this meeting to fix or close it.</p>;
  const causes = possibleCauses(meeting.errorCode);
  const run = async (fn, ok) => {
    setBusy(true);
    try { await fn(); if (ok) toast(ok, "success"); onChanged(); }
    catch (e) { toast(apiErrorMessage(e, "That didn't work. Please try again."), "error"); }
    finally { setBusy(false); }
  };
  const close = async (reason) => {
    const held = reason === "NOT_HELD";
    const ok = await confirm({
      title: held ? "Mark as not held?" : "Close without notes?",
      message: held ? "It stays in your list as “Didn't take place” and stops asking for attention. You can reopen it later."
        : "It stays in your list as “Closed without notes”. You can reopen it later if a recording turns up.",
      confirmText: held ? "Mark as not held" : "Close it",
    });
    if (ok) run(() => closeUmaMeeting(meeting.id, reason), held ? "Marked as not held." : "Closed without notes.");
  };
  const act = {
    "check-google": () => run(() => fetchUmaGoogle(meeting.id), "Asking Google Meet again…"),
    "change-details": () => setDialog("details"),
    "add-content": onAddContent,
    "write-notes": () => setDialog("notes"),
    fireflies: () => navigate("/meetings?add=fireflies"),
    "no-record": () => close("NO_RECORD"),
    "not-held": () => close("NOT_HELD"),
  };
  return (
    <section className="uma-recovery" aria-label="What would you like to do?">
      <h2 className="uma-recovery-title">What would you like to do?</h2>
      {causes.length > 0 && (
        <details className="uma-recovery-why">
          <summary>Why might this have happened?</summary>
          <ul>{causes.map((t) => <li key={t}>{t}</li>)}</ul>
        </details>
      )}
      <ul className="uma-recovery-list">
        {recoveryOptions(meeting, { ffConnected }).map((o) => (
          <li key={o.id}>
            <button type="button" className="uma-recovery-opt" disabled={busy} onClick={act[o.id]}>
              <strong>{o.title}</strong>
              <span>{o.hint}</span>
            </button>
          </li>
        ))}
      </ul>
      {dialog === "details" && <ChangeDetailsDialog meeting={meeting} onClose={() => setDialog(null)} onSaved={() => { setDialog(null); toast("Saved. Checking again.", "success"); onChanged(); }} />}
      {dialog === "notes" && <WriteNotesDialog meeting={meeting} onClose={() => setDialog(null)} onSaved={() => { setDialog(null); toast("Writing the summary…", "success"); onChanged(); }} />}
    </section>
  );
}

/** Shown on a meeting a person closed by hand: says so plainly, and lets them undo it. */
export function ClosedNote({ text, canManage, meetingId, onChanged }) {
  const { show: toast } = useToast();
  const [busy, setBusy] = useState(false);
  return (
    <div className="uma-note" role="status">
      <div><strong>{text}</strong></div>
      {canManage && (
        <button type="button" className="btn-secondary pg-btn" disabled={busy}
          onClick={async () => {
            setBusy(true);
            try { await reopenUmaMeeting(meetingId); toast("Reopened.", "success"); onChanged(); }
            catch (e) { toast(apiErrorMessage(e, "It couldn't be reopened."), "error"); setBusy(false); }
          }}>Reopen</button>
      )}
    </div>
  );
}

/** Small fixes while a meeting is still waiting: wrong time or link, notes by hand, or it never happened. */
export function MeetingQuickFixes({ meeting, canManage, onChanged }) {
  const { show: toast } = useToast();
  const confirm = useConfirm();
  const [dialog, setDialog] = useState(null);
  const [busy, setBusy] = useState(false);
  if (!canManage) return null;
  const notHeld = async () => {
    const ok = await confirm({ title: "Mark as not held?", message: "It stays in your list as “Didn't take place” and all automatic checks stop. You can reopen it later.", confirmText: "Mark as not held" });
    if (!ok) return;
    setBusy(true);
    try { await closeUmaMeeting(meeting.id, "NOT_HELD"); toast("Marked as not held.", "success"); onChanged(); }
    catch (e) { toast(apiErrorMessage(e, "That didn't work. Please try again."), "error"); setBusy(false); }
  };
  return (
    <div className="uma-quickfixes">
      <button type="button" className="uma-link" onClick={() => setDialog("details")}>Wrong time or link? Change it</button>
      <button type="button" className="uma-link" onClick={() => setDialog("notes")}>Write notes by hand</button>
      <button type="button" className="uma-link" disabled={busy} onClick={notHeld}>This meeting didn't take place</button>
      {meeting.seriesId && (
        <button type="button" className="uma-link" disabled={busy} onClick={async () => {
          const ok = await confirm({ title: "Cancel the rest of the series?", message: "This meeting and every later one in the series that hasn't happened are cancelled here. Your calendar event isn't deleted: remove it in your calendar too.", confirmText: "Cancel the series" });
          if (!ok) return;
          setBusy(true);
          try { const r = await cancelUmaSeries(meeting.id); toast(`Cancelled ${r?.data?.cancelled ?? 0} meeting(s).`, "success"); onChanged(); }
          catch (e) { toast(apiErrorMessage(e, "That didn't work. Please try again."), "error"); setBusy(false); }
        }}>Cancel this and the rest of the series</button>
      )}
      {dialog === "details" && <ChangeDetailsDialog meeting={meeting} onClose={() => setDialog(null)} onSaved={() => { setDialog(null); toast("Saved. Checking again.", "success"); onChanged(); }} />}
      {dialog === "notes" && <WriteNotesDialog meeting={meeting} onClose={() => setDialog(null)} onSaved={() => { setDialog(null); toast("Writing the summary…", "success"); onChanged(); }} />}
    </div>
  );
}
