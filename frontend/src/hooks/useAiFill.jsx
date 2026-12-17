import { useCallback, useEffect, useState } from "react";
import { getAIStatus } from "../api/ai";
import { apiErrorMessage } from "../utils/apiError";

/**
 * The "Fill with AI" behaviour shared by the project and goal forms: the button only exists when AI is on, a suggestion fills only empty fields,
 * each filled field stays marked until the person changes it, and Undo puts the form back.
 *   call(): asks the server;  run(fields): applies them to the form and returns the keys filled;
 *   snapshot()/restore(s): remember and bring back the form;  describe(filled): the sentence shown afterwards.
 */
export default function useAiFill({ call, text, run, snapshot, restore, describe, minChars = 4 }) {
  const [aiOn, setAiOn] = useState(false);
  const [busy, setBusy] = useState(false);
  const [note, setNote] = useState(null);
  const [suggested, setSuggested] = useState([]);
  useEffect(() => {
    let live = true;
    getAIStatus().then((r) => { if (live) setAiOn(r?.data?.state === "ON"); }).catch(() => {});
    return () => { live = false; };
  }, []);
  const unmark = useCallback((k) => setSuggested((s) => (s.includes(k) ? s.filter((x) => x !== k) : s)), []);
  const canFill = !busy && (text() || "").trim().length >= minChars;
  const fill = async () => {
    if (!canFill) return;
    setBusy(true); setNote(null);
    try {
      const r = await call();
      const before = snapshot();
      const filled = run(r.data?.fields);
      if (!filled.length) { setNote({ kind: "none", text: "AI didn't find anything more to fill in from that. Add a few more details and try again." }); return; }
      setSuggested(filled);
      setNote({ kind: "ok", undo: before, text: describe(filled) });
    } catch (err) {
      setNote({ kind: "error", text: apiErrorMessage(err, "AI couldn't fill this in right now. You can fill the form in yourself.") });
    } finally { setBusy(false); }
  };
  const undo = () => { if (note?.undo) restore(note.undo); setSuggested([]); setNote(null); };
  return { aiOn, busy, note, suggested, unmark, fill, undo, canFill, chip: (k) => (suggested.includes(k) ? <span className="tf-chip">AI suggested</span> : null) };
}
