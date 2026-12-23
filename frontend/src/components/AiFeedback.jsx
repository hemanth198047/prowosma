import { useState } from "react";
import { ThumbsUp, ThumbsDown } from "lucide-react";
import { sendAiFeedback } from "../api/ops";

/** Thumbs up/down under an AI answer. Sends only the rating and the feature name, never the answer text. */
export default function AiFeedback({ feature }) {
  const [given, setGiven] = useState(null);
  const [error, setError] = useState(false);
  const send = async (rating) => {
    if (given) return;
    try { await sendAiFeedback({ feature, rating }); setGiven(rating); setError(false); }
    catch { setError(true); }
  };
  return (
    <span className="ai-feedback" role="group" aria-label="Rate this answer" style={{ display: "inline-flex", gap: 4, marginLeft: 4 }}>
      <button type="button" className="ai-copy-btn" disabled={!!given} onClick={() => send("UP")} title="Helpful" aria-pressed={given === "UP"} style={given === "UP" ? { opacity: 1 } : undefined}><ThumbsUp size={15} strokeWidth={1.5} aria-hidden="true" /></button>
      <button type="button" className="ai-copy-btn" disabled={!!given} onClick={() => send("DOWN")} title="Not helpful" aria-pressed={given === "DOWN"} style={given === "DOWN" ? { opacity: 1 } : undefined}><ThumbsDown size={15} strokeWidth={1.5} aria-hidden="true" /></button>
      {error && <span role="alert" style={{ fontSize: 12 }}>Couldn't save</span>}
    </span>
  );
}
