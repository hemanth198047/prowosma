import { useCallback, useEffect, useState } from "react";
import { closeHelpdesk, getHelpdesk, raiseHelpdesk, replyHelpdesk } from "../../api/hr";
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
  const Ticket = ({ t, hr }) => (
    <article className="crm-panel">
      <h4>{t.subject} <span className="muted">({STATUS[t.status] || t.status})</span></h4>
      <p className="muted">{CATEGORIES.find(([v]) => v === t.category)?.[1] || t.category}{hr && t.raisedBy ? `, from ${t.raisedBy}` : ""}</p>
      {t.messages.map((m, i) => <p key={i} style={{ whiteSpace: "pre-wrap" }}><strong>{m.by}:</strong> {m.text}</p>)}
      {t.status !== "CLOSED" && <button className="btn" type="button" onClick={() => { const x = window.prompt("Your message"); if (x) run(() => replyHelpdesk(t.id, x), "Sent."); }}>Reply</button>}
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
      {admin && !failed && <><h4>Questions from others</h4>{all.length === 0 ? <p className="muted">None.</p> : all.map((t) => <Ticket key={t.id} t={t} hr />)}</>}
    </section>
  );
}
