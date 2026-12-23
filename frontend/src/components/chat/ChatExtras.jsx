import { useEffect, useState } from "react";
import { getPoll, messageToTask, pinMessage, saveMessage, unpinMessage, votePoll, closePoll } from "../../api/ops";
import { useToast } from "../ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

/** Small actions under a channel message: pin, save for later, turn into a task. They quietly don't appear if the chat extras are switched off. */
export function MessageActions({ channelId, message, pinned, onChange }) {
  const { show } = useToast();
  const [off, setOff] = useState(false);
  async function run(fn, ok) {
    try { await fn(); show(ok, "success"); onChange?.(); }
    catch (e) { if (e?.response?.data?.code === "FEATURE_DISABLED") setOff(true); else show(apiErrorMessage(e, "That didn't work."), "error"); }
  }
  if (off) return null;
  return (
    <div className="channel-msg-actions" role="group" aria-label="Message actions">
      <button type="button" className="btn-link" onClick={() => run(() => (pinned ? unpinMessage(channelId, message.id) : pinMessage(channelId, message.id)), pinned ? "Unpinned." : "Pinned.")}>{pinned ? "Unpin" : "Pin"}</button>{" "}
      <button type="button" className="btn-link" onClick={() => run(() => saveMessage(channelId, message.id), "Saved for later.")}>Save</button>{" "}
      {!message.linkedTaskId && <button type="button" className="btn-link" onClick={() => run(() => messageToTask(channelId, message.id), "Task created.")}>Make task</button>}
    </div>
  );
}

/** A poll inside a channel. Shows counts; shows who voted only when the poll isn't anonymous. */
export function PollCard({ pollId }) {
  const { show } = useToast();
  const [p, setP] = useState(null);
  const [pick, setPick] = useState([]);
  useEffect(() => { getPoll(pollId).then(setP).catch(() => {}); }, [pollId]);
  if (!p) return null;
  const total = Math.max(1, p.voters);
  return (
    <fieldset className="crm-panel" aria-label={`Poll: ${p.question}`}>
      <legend>{p.question}</legend>
      {p.options.map((o) => (
        <div key={o.id}>
          {p.open && <label><input type={p.multiple ? "checkbox" : "radio"} name={`poll-${p.id}`} checked={pick.includes(o.id) || (!pick.length && p.mine.includes(o.id))}
            onChange={(e) => setPick(p.multiple ? (e.target.checked ? [...pick, o.id] : pick.filter((x) => x !== o.id)) : [o.id])} /> {o.text}</label>}
          {!p.open && <span>{o.text}</span>}
          <span className="muted"> {o.votes} ({Math.round((o.votes / total) * 100)}%){o.voters ? ` · ${o.voters.join(", ")}` : ""}</span>
        </div>
      ))}
      <p className="muted">{p.voters} voted{p.anonymous ? " · anonymous" : ""}{p.open ? "" : " · closed"}</p>
      {p.open && <button type="button" className="btn" disabled={!pick.length}
        onClick={async () => { try { setP(await votePoll(p.id, pick)); setPick([]); } catch (e) { show(apiErrorMessage(e, "Couldn't vote."), "error"); } }}>Vote</button>}{" "}
      {p.open && <button type="button" className="btn-link" onClick={async () => { try { setP(await closePoll(p.id)); } catch (e) { show(apiErrorMessage(e, "Couldn't close."), "error"); } }}>Close poll</button>}
    </fieldset>
  );
}
