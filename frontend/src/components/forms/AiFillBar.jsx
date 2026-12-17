import { Sparkles } from "lucide-react";

/** The "Fill with AI" button and what it did, with Undo. Renders nothing when AI isn't on. */
export default function AiFillBar({ ai, hint = "Type a name or a sentence, and AI suggests the rest. You review it before saving." }) {
  if (!ai.aiOn) return null;
  return (
    <>
      <div className="tf-ai">
        <button type="button" className="btn-secondary tf-ai-btn" onClick={ai.fill} disabled={!ai.canFill}>
          <Sparkles size={13} aria-hidden="true" /> {ai.busy ? "Thinking…" : "Fill with AI"}
        </button>
        <span className="tf-ai-hint">{hint}</span>
      </div>
      {ai.note && (
        <p className={`tf-ai-note tf-ai-note--${ai.note.kind}`} role={ai.note.kind === "error" ? "alert" : "status"}>
          {ai.note.text}
          {ai.note.undo && <> <button type="button" className="tf-undo" onClick={ai.undo}>Undo</button></>}
        </p>
      )}
    </>
  );
}
