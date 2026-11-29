import { useEffect, useRef, useState } from "react";
import { X, Award } from "lucide-react";
import { getSpotlightPeople, giveKudos } from "../../api/spotlight";
import { apiErrorMessage } from "../../utils/apiError";
import { VALUE_LABELS } from "../../utils/spotlight";

const MAX = 500;

/** A small dialog: who, what for, and a sentence about what they did. Esc closes it. */
export default function KudosForm({ onClose, onGiven, presetEmail = "", taskId = "", projectId = "" }) {
  const [people, setPeople] = useState([]);
  const [to, setTo] = useState(presetEmail);
  const [value, setValue] = useState("");
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const first = useRef(null);

  useEffect(() => {
    let live = true;
    getSpotlightPeople().then((r) => live && setPeople(Array.isArray(r.data) ? r.data : [])).catch(() => live && setError("Couldn't load your teammates."));
    first.current?.focus();
    const onKey = (e) => { if (e.key === "Escape") onClose(); };
    window.addEventListener("keydown", onKey);
    return () => { live = false; window.removeEventListener("keydown", onKey); };
  }, [onClose]);

  const ready = to && value && message.trim() && !busy;
  const submit = async (e) => {
    e.preventDefault();
    if (!ready) return;
    setBusy(true); setError("");
    try {
      const r = await giveKudos({ toEmail: to, value, message: message.trim(), taskId: taskId || undefined, projectId: projectId || undefined });
      onGiven?.(r.data);
      onClose();
    } catch (err) {
      setError(apiErrorMessage(err, "Couldn't send kudos. Please try again."));
      setBusy(false);
    }
  };

  return (
    // eslint-disable-next-line jsx-a11y/click-events-have-key-events, jsx-a11y/no-static-element-interactions -- clicking outside is a mouse shortcut; Escape and Cancel are the keyboard routes
    <div className="sp-backdrop" onClick={onClose}>
      {/* eslint-disable-next-line jsx-a11y/click-events-have-key-events, jsx-a11y/no-noninteractive-element-interactions -- only stops the backdrop click */}
      <form className="sp-dialog" role="dialog" aria-modal="true" aria-labelledby="sp-form-title" onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <header>
          <h2 id="sp-form-title"><Award size={18} aria-hidden="true" /> Give kudos</h2>
          <button type="button" className="sp-icon-btn" onClick={onClose} aria-label="Close"><X size={16} aria-hidden="true" /></button>
        </header>
        <label className="sp-field">Who do you want to thank?
          <select ref={first} value={to} onChange={(e) => setTo(e.target.value)} required>
            <option value="">Choose a teammate</option>
            {people.map((p) => <option key={p.email} value={p.email}>{p.name}{p.title ? `, ${p.title}` : ""}</option>)}
          </select>
        </label>
        <fieldset className="sp-field">
          <legend>What was it for?</legend>
          <div className="sp-values">
            {Object.entries(VALUE_LABELS).map(([k, label]) => (
              <label key={k} className={`sp-value${value === k ? " is-on" : ""}`}>
                <input type="radio" name="kudos-value" value={k} checked={value === k} onChange={() => setValue(k)} /> {label}
              </label>
            ))}
          </div>
        </fieldset>
        <label className="sp-field">What did they do?
          <textarea value={message} maxLength={MAX} rows={4} onChange={(e) => setMessage(e.target.value)} placeholder="One or two sentences. Be specific, it means more." required />
          <span className="sp-count" aria-live="polite">{message.length}/{MAX}</span>
        </label>
        {error && <div className="sp-error" role="alert">{error}</div>}
        <footer>
          <button type="button" className="btn-secondary" onClick={onClose}>Cancel</button>
          <button type="submit" className="btn-primary" disabled={!ready}>{busy ? "Sending…" : "Send kudos"}</button>
        </footer>
      </form>
    </div>
  );
}
