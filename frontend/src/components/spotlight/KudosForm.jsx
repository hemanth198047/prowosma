import { useEffect, useRef, useState } from "react";
import { X, Award, Sparkles } from "lucide-react";
import { getSpotlightPeople, giveKudos, polishKudos } from "../../api/spotlight";
import { getAIStatus } from "../../api/ai";
import { apiErrorMessage } from "../../utils/apiError";
import { VALUE_LABELS } from "../../utils/spotlight";

const MAX = 500;
const MIN_FOR_AI = 10;

/** A small dialog: who, what for, and a sentence about what they did. Esc closes it. */
export default function KudosForm({ onClose, onGiven, presetEmail = "", taskId = "", projectId = "" }) {
  const [people, setPeople] = useState([]);
  const [to, setTo] = useState(presetEmail);
  const [value, setValue] = useState("");
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const first = useRef(null);
  const [aiReady, setAiReady] = useState(false);
  const [suggestion, setSuggestion] = useState(null);   // { text } or { error }
  const [writing, setWriting] = useState(false);

  useEffect(() => {
    let live = true;
    getSpotlightPeople().then((r) => live && setPeople(Array.isArray(r.data) ? r.data : [])).catch(() => live && setError("Couldn't load your teammates."));
    // The AI button only appears when AI is on and set up for this workspace.
    Promise.resolve().then(() => getAIStatus()).then((r) => live && setAiReady(r?.data?.state === "ON")).catch(() => {});
    first.current?.focus();
    const onKey = (e) => { if (e.key === "Escape") onClose(); };
    window.addEventListener("keydown", onKey);
    return () => { live = false; window.removeEventListener("keydown", onKey); };
  }, [onClose]);

  const improve = async () => {
    setWriting(true); setSuggestion(null);
    try {
      const r = await polishKudos(message.trim(), value);
      setSuggestion(r?.data?.text ? { text: r.data.text } : { error: "The AI didn't return anything. Your text is unchanged." });
    } catch (err) {
      setSuggestion({ error: apiErrorMessage(err, "The AI couldn't help right now. Your text is unchanged.") });
    } finally { setWriting(false); }
  };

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
          <textarea value={message} maxLength={MAX} rows={4} onChange={(e) => { setMessage(e.target.value); setSuggestion(null); }} placeholder="One or two sentences. Be specific, it means more." required />
          <span className="sp-count" aria-live="polite">{message.length}/{MAX}</span>
        </label>
        {aiReady && (
          <div className="sp-ai">
            <button type="button" className="sp-ai-btn" onClick={improve} disabled={writing || message.trim().length < MIN_FOR_AI}
              title={message.trim().length < MIN_FOR_AI ? "Write a few words about what they did first" : "Rewrite your draft so it reads clearer and more professional. You choose whether to use it."}>
              <Sparkles size={14} aria-hidden="true" /> {writing ? "Writing…" : "Improve with AI"}
            </button>
            <span className="sp-muted">Only your text is sent. It keeps your facts and never adds any.</span>
          </div>
        )}
        <div aria-live="polite">
          {suggestion?.text && (
            <div className="sp-suggestion">
              <div className="sp-suggestion-label"><Sparkles size={14} aria-hidden="true" /> Suggested wording</div>
              <p>{suggestion.text}</p>
              <div className="sp-suggestion-actions">
                <button type="button" className="btn-primary" onClick={() => { setMessage(suggestion.text); setSuggestion(null); }}>Use this</button>
                <button type="button" className="btn-secondary" onClick={() => setSuggestion(null)}>Keep mine</button>
                <button type="button" className="sp-link-btn" onClick={improve} disabled={writing}>Try again</button>
              </div>
            </div>
          )}
          {suggestion?.error && <div className="sp-error" role="alert">{suggestion.error}</div>}
        </div>
        {error && <div className="sp-error" role="alert">{error}</div>}
        <footer>
          <button type="button" className="btn-secondary" onClick={onClose}>Cancel</button>
          <button type="submit" className="btn-primary" disabled={!ready}>{busy ? "Sending…" : "Send kudos"}</button>
        </footer>
      </form>
    </div>
  );
}
