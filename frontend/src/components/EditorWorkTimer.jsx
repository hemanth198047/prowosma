import { useCallback, useEffect, useState } from "react";
import { getEditorTimer, getEditorTimerRoles } from "../api/workSessions";
import { useRole } from "../hooks/useRole";
import { useWorkTimer, useNow } from "../hooks/useWorkTimer";

/**
 * A large, always-visible running timer for editors, so they can see how long they have been on the work.
 * The start time and the clock reading both come from the server, so it stays right after a refresh, a sleeping laptop,
 * a second tab or a wrong PC clock. It only displays: it never starts, stops or clocks anyone out.
 * The server refuses everyone who is not an editor; the widget is not even requested for other roles.
 */
export function clockText(ms) {
  const s = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = s % 60;
  return `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}:${String(sec).padStart(2, "0")}`;
}

export default function EditorWorkTimer() {
  const { role } = useRole();
  const [roles, setRoles] = useState(null);   // which roles the server shows the timer to (default: editors)
  useEffect(() => {
    let live = true;
    getEditorTimerRoles().then((r) => { if (live) setRoles(r.data?.roles || []); }).catch(() => { if (live) setRoles([]); });
    return () => { live = false; };
  }, []);
  const isEditor = !!role && !!roles && roles.includes(String(role).toUpperCase());
  const { running } = useWorkTimer();               // changes when they start or stop a project, which is our cue to re-read the server
  const [info, setInfo] = useState(null);          // { mode, startedAt, label, offsetMs }
  const [small, setSmall] = useState(() => typeof window !== "undefined" && window.innerWidth < 700);   // compact on phones; top-right keeps clear of the tab bar, chat and idle prompts
  const now = useNow(isEditor && info?.mode && info.mode !== "NONE" && !info?.onBreak);

  const load = useCallback(async () => {
    try {
      const r = await getEditorTimer();
      const d = r.data || {};
      setInfo({ mode: d.mode, startedAt: d.startedAt, label: d.label, onBreak: !!d.onBreak, pausedAt: d.pausedAt, offsetMs: d.serverNow ? new Date(d.serverNow).getTime() - Date.now() : 0 });
    } catch {
      setInfo(null);   // not eligible, or the server cannot be reached: show nothing rather than a wrong time
    }
  }, []);

  useEffect(() => {
    if (!isEditor) return undefined;
    load();
    const t = setInterval(load, 60000);
    const onVisible = () => { if (document.visibilityState === "visible") load(); };
    document.addEventListener("visibilitychange", onVisible);
    return () => { clearInterval(t); document.removeEventListener("visibilitychange", onVisible); };
  }, [isEditor, load, running?.id, running?.projectId]);

  if (!isEditor || !info || info.mode === "NONE" || !info.startedAt) return null;
  const end = info.onBreak && info.pausedAt ? new Date(info.pausedAt).getTime() : now + info.offsetMs;   // a break freezes the clock
  const ms = end - new Date(info.startedAt).getTime();
  const caption = info.onBreak ? "On break" : info.mode === "PROJECT" ? "Working on" : "Clocked in";
  return (
    <div className={`editor-timer${small ? " small" : ""}`} role="timer" aria-live="off" aria-label={`${caption} ${info.label || ""}: ${clockText(ms)}`}
         style={{ position: "fixed", right: 16, top: 72, zIndex: 800, maxWidth: "calc(100vw - 32px)", background: "#0f172a", color: "#fff", borderRadius: 16, padding: small ? "8px 14px" : "14px 22px", boxShadow: "0 8px 28px rgba(0,0,0,.35)", textAlign: "center", minWidth: small ? 0 : 220 }}>
      {!small && <div style={{ fontSize: 12, letterSpacing: ".08em", textTransform: "uppercase", opacity: .75 }}>{caption}</div>}
      {!small && info.label && <div style={{ fontSize: 14, fontWeight: 600, maxWidth: 260, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>{info.label}</div>}
      <div data-testid="editor-timer-clock" style={{ fontSize: small ? 22 : 44, fontWeight: 700, fontVariantNumeric: "tabular-nums", lineHeight: 1.15 }}>{clockText(ms)}</div>
      <button type="button" onClick={() => setSmall((v) => !v)} style={{ background: "none", border: 0, color: "#94a3b8", fontSize: 11, cursor: "pointer" }}>{small ? "Enlarge" : "Make smaller"}</button>
    </div>
  );
}
