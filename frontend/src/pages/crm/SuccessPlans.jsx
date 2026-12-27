import { useCallback, useEffect, useState } from "react";
import { createSuccessPlan, getCustomPlaybooks, getPlaybooks, getSuccessPlans, tickSuccessStep, updateSuccessPlan } from "../../api/crm";
import PlaybookEditor from "./PlaybookEditor";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

const NAMES = { ONBOARDING: "Onboarding", RENEWAL: "Renewal", AT_RISK: "At risk" };

/** Success plans of one company: start from a playbook or from nothing, tick steps off. A playbook is a starting checklist; a step can also run by itself (a planned follow-up or an e-mail to the owner) when it comes due. */
const AUTO_TEXT = { FOLLOW_UP: "plan a follow-up", EMAIL_OWNER: "e-mail the owner", ADD_TAG: "add a tag", SET_LIFECYCLE_STAGE: "set the lifecycle stage", CREATE_TICKET: "open a ticket" };
const WAIT_TEXT = { TICKET_RESOLVED: "a ticket resolved", DEAL_WON: "a deal won", SURVEY_ANSWERED: "a survey answer" };

export default function SuccessPlans({ company, can }) {
  const { show } = useToast();
  const [plans, setPlans] = useState(null);
  const [books, setBooks] = useState([]);
  const [custom, setCustom] = useState([]);
  const [error, setError] = useState("");
  const [title, setTitle] = useState("");
  const [playbook, setPlaybook] = useState("");
  const canEdit = can("COMPANY", "UPDATE");

  const load = useCallback(async () => {
    try { setError(""); const [p, b, cu] = await Promise.all([getSuccessPlans(company.id), getPlaybooks(), getCustomPlaybooks()]); setPlans(p); setBooks(Object.keys(b || {})); setCustom(cu || []); }
    catch (e) { setError(apiErrorMessage(e, "Couldn't load success plans.")); }
  }, [company.id]);
  useEffect(() => { load(); }, [load]);

  async function start(e) {
    e.preventDefault();
    try { await createSuccessPlan(company.id, { title: title || undefined, playbook: playbook || undefined }); setTitle(""); setPlaybook(""); show("Plan created", "success"); load(); }
    catch (err) { show(apiErrorMessage(err, "The plan wasn't created."), "error"); }
  }
  async function tick(plan, step) {
    try { await tickSuccessStep(plan.id, step.id, !step.done); load(); }
    catch (err) { show(apiErrorMessage(err, "Couldn't update the step."), "error"); }
  }
  async function setStatus(plan, status) {
    try { await updateSuccessPlan(plan.id, { status }); load(); }
    catch (err) { show(apiErrorMessage(err, "Couldn't change the plan."), "error"); }
  }
  return (
    <section className="crm-panel" aria-label="Success plans">
      <h3>Success plans</h3>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {plans && plans.length === 0 && !error && <p className="crm-muted">No plans for this company yet.</p>}
      {(plans || []).map((p) => (
        <article key={p.id}>
          <h4>{p.title} <span className="crm-muted">({p.status.toLowerCase()})</span></h4>
          {p.goal && <p>{p.goal}</p>}
          <ul>
            {p.steps.map((s) => (
              <li key={s.id}>
                <label><input type="checkbox" checked={s.done} disabled={!canEdit || p.status !== "ACTIVE"} onChange={() => tick(p, s)} /> {s.text}</label>{s.waitFor && !s.done && <small> · waits for: {WAIT_TEXT[s.waitFor] || s.waitFor}</small>}{s.eventAt && <small> · ticked by the system when it happened</small>}{s.auto && <small> · {s.autoRanAt ? (s.autoResult === "DONE" ? "done by the system" : s.autoResult ? `not carried out (${s.autoResult.toLowerCase()})` : "running") : `the system will ${AUTO_TEXT[s.auto] || s.auto.toLowerCase()}${s.autoArg ? ` (${s.autoArg})` : ""}${s.waitFor ? " when that happens" : ""}`}</small>}
                {s.dueDate && <span className="crm-muted"> due {s.dueDate}</span>}{s.done && s.doneBy && <span className="crm-muted"> · {s.doneBy}</span>}
              </li>
            ))}
          </ul>
          {canEdit && p.status === "ACTIVE" && <><button type="button" className="btn" onClick={() => setStatus(p, "DONE")}>Mark plan done</button> <button type="button" className="btn" onClick={() => setStatus(p, "CANCELLED")}>Cancel plan</button></>}
        </article>
      ))}
      {canEdit && (
        <form onSubmit={start} aria-label="New success plan" className="crm-toolbar">
          <label>Title<input value={title} maxLength={120} onChange={(e) => setTitle(e.target.value)} /></label>
          <label>Start from<select value={playbook} onChange={(e) => setPlaybook(e.target.value)}><option value="">A blank plan</option>{books.map((b) => <option key={b} value={b}>{NAMES[b] || custom.find((c) => `CUSTOM:${c.id}` === b)?.name || b} playbook</option>)}</select></label>
          <button className="btn-primary" type="submit" disabled={!title && !playbook}>Create plan</button>
        </form>
      )}
      {can("SETTINGS", "CONFIGURE") && <PlaybookEditor playbooks={custom} onChanged={load} choices={books.map((b) => ({ key: b, name: NAMES[b] || custom.find((c) => `CUSTOM:${c.id}` === b)?.name || b }))} />}
    </section>
  );
}
