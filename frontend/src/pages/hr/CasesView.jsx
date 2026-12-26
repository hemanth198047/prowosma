import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { addGrievanceNote, getGrievances, raiseGrievance, setGrievanceStatus } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import DisciplinarySection from "./DisciplinarySection";
import HelpdeskSection from "./HelpdeskSection";
import AnonymousReportsSection from "./AnonymousReportsSection";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Confidential grievances: you see what you raised; HR also sees everyone else's (not their own). */
export default function CasesView() {
  const { admin } = useOutletContext();
  const { show } = useToast();
  const [mine, setMine] = useState(null);
  const [all, setAll] = useState([]);
  const [f, setF] = useState({ category: "", subject: "", description: "" });
  const load = useCallback(async () => { try { setMine(await getGrievances("mine")); if (admin) setAll(await getGrievances("all")); } catch { setMine(false); } }, [admin]);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { await fn(); if (ok) show(ok, "success"); load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } }
  if (mine === false) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load cases.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!mine) return <div className="crm-page" role="status">Loading…</div>;
  const Case = ({ g, hr }) => (
    <article className="crm-panel">
      <h4>{g.subject} ({g.status})</h4>
      <p className="muted">{g.category}{hr && g.raisedBy ? `, raised by ${g.raisedBy}` : ""}</p>
      <p style={{ whiteSpace: "pre-wrap" }}>{g.description}</p>
      {g.resolution && <p><strong>Resolution:</strong> {g.resolution}</p>}
      {g.notes.map((n, i) => <p key={i} className="muted">{n.by}: {n.text}</p>)}
      {g.status !== "CLOSED" && <button className="btn" type="button" onClick={() => { const t = window.prompt("Add a note"); if (t) run(() => addGrievanceNote(g.id, t), "Note added."); }}>Add note</button>}
      {hr && g.status !== "CLOSED" && <> {["INVESTIGATING", "RESOLVED", "CLOSED"].filter((s) => s !== g.status).map((s) => <button key={s} className="btn" type="button" onClick={() => { const r = s === "INVESTIGATING" ? null : window.prompt("How was it resolved?"); if (s !== "INVESTIGATING" && !r) return; run(() => setGrievanceStatus(g.id, { status: s, resolution: r }), "Updated."); }}>Mark {s.toLowerCase()}</button>)}</>}
    </article>
  );
  return (
    <div className="crm-page">
      <p className="muted">What you write here is seen only by you and HR, not your manager or colleagues.</p>
      <form className="crm-panel acc-form-grid" aria-label="Raise a concern" onSubmit={async (e) => { e.preventDefault(); if (await run(() => raiseGrievance(f), "Sent to HR.")) setF({ category: "", subject: "", description: "" }); }}>
        <label>Category<input required maxLength={60} value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })} /></label>
        <label>Subject<input required maxLength={120} value={f.subject} onChange={(e) => setF({ ...f, subject: e.target.value })} /></label>
        <label>What happened<textarea required rows={4} value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} /></label>
        <button className="btn" type="submit">Send to HR</button>
      </form>
      <h3>Your concerns</h3>
      {mine.length === 0 ? <p className="muted">None raised.</p> : mine.map((g) => <Case key={g.id} g={g} />)}
      {admin && <><h3>Raised by others</h3>{all.length === 0 ? <p className="muted">None.</p> : all.map((g) => <Case key={g.id} g={g} hr />)}</>}
      <AnonymousReportsSection admin={admin} />
      <HelpdeskSection admin={admin} />
      <DisciplinarySection admin={admin} />
    </div>
  );
}
