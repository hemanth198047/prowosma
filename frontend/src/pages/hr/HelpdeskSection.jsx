import { useCallback, useEffect, useState } from "react";
import { assignHelpdesk, attachHelpdeskFile, downloadHelpdeskFile, closeHelpdesk, getHelpdesk, getHelpdeskSla, raiseHelpdesk, replyHelpdesk, saveHelpdeskSla } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const CATEGORIES = [["PAYROLL", "Payroll"], ["LEAVE", "Leave"], ["BENEFITS", "Benefits"], ["POLICY", "Policy"], ["LETTER", "Letter or certificate"], ["OTHER", "Other"]];
const STATUS = { OPEN: "Waiting for HR", ANSWERED: "Answered", CLOSED: "Closed" };

/** Ask HR a question and follow the answer. Only you and HR see a ticket. */
export default function HelpdeskSection({ admin }) {
  const { show } = useToast();
  const [mine, setMine] = useState([]);
  const [all, setAll] = useState([]);
  const [f, setF] = useState({ category: "PAYROLL", subject: "", message: "" });
  const [failed, setFailed] = useState(false);
  const load = useCallback(async () => {
    let bad = false;
    try { setMine(await getHelpdesk("mine")); } catch { bad = true; }
    if (admin) { try { setAll(await getHelpdesk("all")); } catch { bad = true; } }
    setFailed(bad);
  }, [admin]);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { await fn(); if (ok) show(ok, "success"); load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } }
  async function open(t, f) {
    try {
      const blob = await downloadHelpdeskFile(t.id, f.id);
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a"); a.href = url; a.download = f.name; document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (x) { show(errText(x, "Couldn't download this file."), "error"); }
  }
  const Ticket = ({ t, hr }) => (
    <article className="crm-panel">
      <h4>{t.subject} <span className="muted">({STATUS[t.status] || t.status})</span></h4>
      <p className="muted">{CATEGORIES.find(([v]) => v === t.category)?.[1] || t.category}{hr && t.raisedBy ? `, from ${t.raisedBy}` : ""}{t.assignee ? `, looked after by ${t.assignee}` : ""}</p>
      {hr && t.overdue && <p role="status" className="acc-error">Overdue: HR was due to reply by {new Date(t.dueAt).toLocaleString()}.</p>}
      {hr && t.repliedLate && <p className="muted">HR replied after the due time.</p>}
      {hr && t.dueAt && !t.overdue && !t.firstResponseAt && t.status !== "CLOSED" && <p className="muted">Reply due by {new Date(t.dueAt).toLocaleString()}.</p>}
      {t.messages.map((m, i) => <p key={i} style={{ whiteSpace: "pre-wrap" }}><strong>{m.by}:</strong> {m.text}</p>)}
      {(t.attachments || []).length > 0 && <ul aria-label="Files">{t.attachments.map((f) => <li key={f.id}><button className="btn" type="button" onClick={() => open(t, f)}>{f.name}</button> <span className="muted">added by {f.by}</span></li>)}</ul>}
      {t.status !== "CLOSED" && (t.attachments || []).length < 5 && <label className="btn">Attach a file<input type="file" aria-label={`Attach a file to ${t.subject}`} style={{ display: "none" }} onChange={(e) => { const file = e.target.files?.[0]; e.target.value = ""; if (file) run(() => attachHelpdeskFile(t.id, file), "File added."); }} /></label>}
      {t.status !== "CLOSED" && <button className="btn" type="button" onClick={() => { const x = window.prompt("Your message"); if (x) run(() => replyHelpdesk(t.id, x), "Sent."); }}>Reply</button>}
      {hr && t.status !== "CLOSED" && <> <button className="btn" type="button" onClick={() => { const x = window.prompt("Email of the HR person to look after this (blank to clear)", t.assigneeEmail || ""); if (x !== null) run(() => assignHelpdesk(t.id, x), x.trim() ? "Assigned." : "Assignment cleared."); }}>{t.assigneeEmail ? "Reassign" : "Assign"}</button></>}
      {t.status !== "CLOSED" && (hr || t.status === "ANSWERED") && <> <button className="btn" type="button" onClick={() => run(() => closeHelpdesk(t.id), "Closed.")}>Close</button></>}
    </article>
  );
  return (
    <section aria-label="HR helpdesk">
      <h3>HR helpdesk</h3>
      <form className="crm-panel acc-form-grid" aria-label="Ask HR" onSubmit={async (e) => { e.preventDefault(); if (await run(() => raiseHelpdesk(f), "Sent to HR.")) setF({ category: "PAYROLL", subject: "", message: "" }); }}>
        <label>About<select value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })}>{CATEGORIES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
        <label>Subject<input required maxLength={120} value={f.subject} onChange={(e) => setF({ ...f, subject: e.target.value })} /></label>
        <label>Your question<textarea required rows={3} maxLength={3000} value={f.message} onChange={(e) => setF({ ...f, message: e.target.value })} /></label>
        <button className="btn" type="submit">Ask HR</button>
      </form>
      {failed && <p role="alert">Couldn't load tickets. <button className="btn" type="button" onClick={load}>Retry</button></p>}
      {failed ? null : mine.length === 0 ? <p className="muted">You haven't asked HR anything.</p> : mine.map((t) => <Ticket key={t.id} t={t} />)}
      {admin && <ResponseTargets />}
      {admin && !failed && <><h4>Questions from others</h4>{all.length === 0 ? <p className="muted">None.</p> : all.map((t) => <Ticket key={t.id} t={t} hr />)}</>}
    </section>
  );
}

/** How many hours HR has to give a first reply, per category. HR administrators set it; a blank category has no target. */
function ResponseTargets() {
  const { show } = useToast();
  const [data, setData] = useState(null);
  const [hours, setHours] = useState({});
  useEffect(() => { getHelpdeskSla().then((d) => { setData(d); setHours(d.hoursByCategory || {}); }).catch(() => setData(false)); }, []);
  if (data === null) return null;
  if (data === false) return <p role="alert">Couldn't load the reply targets.</p>;
  async function save(e) {
    e.preventDefault();
    try { const d = await saveHelpdeskSla(hours); setHours(d.hoursByCategory || {}); show("Saved.", "success"); } catch (x) { show(errText(x, "Couldn't save."), "error"); }
  }
  return (
    <form className="crm-panel acc-form-grid" aria-label="Reply targets" onSubmit={save}>
      <h4>Reply targets (hours to a first reply)</h4>
      {CATEGORIES.map(([v, l]) => <label key={v}>{l}<input type="number" min="1" max="720" value={hours[v] ?? ""} onChange={(e) => setHours({ ...hours, [v]: e.target.value })} /></label>)}
      <button className="btn" type="submit">Save targets</button>
    </form>
  );
}
