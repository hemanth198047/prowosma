import { useEffect, useState } from "react";
import { deleteCustomPlaybook, getSuccessPlanReport, getSurveyTrigger, saveCustomPlaybook, saveSurveyTrigger } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** CRM admins define their own playbooks: one step per line, "text | days after the plan starts | optional action done by the system (FOLLOW_UP, EMAIL_OWNER, ADD_TAG:tag, SET_LIFECYCLE_STAGE:stage, CREATE_TICKET:priority) | optional event to wait for instead of the date (TICKET_RESOLVED, DEAL_WON, SURVEY_ANSWERED)". Plans already started keep the steps they were given. */
export default function PlaybookEditor({ playbooks, onChanged, choices = [] }) {
  const [trigger, setTrigger] = useState({ playbook: "", csatAtMost: 2, npsAtMost: 6 });
  const [triggerMsg, setTriggerMsg] = useState("");
  const [report, setReport] = useState(null);
  const [triggerLoaded, setTriggerLoaded] = useState(false);
  async function showReport() { setError(""); try { setReport(await getSuccessPlanReport()); } catch (err) { setError(apiErrorMessage(err, "The report couldn't be loaded.")); } }
  useEffect(() => { let on = true; getSurveyTrigger?.().then((t) => { if (on && t) setTrigger({ playbook: t.playbook || "", csatAtMost: t.csatAtMost, npsAtMost: t.npsAtMost }); setTriggerLoaded(true); }).catch(() => {}); return () => { on = false; }; }, []);
  async function saveTrigger(e) {
    e.preventDefault(); setTriggerMsg(""); setError("");
    try { await saveSurveyTrigger(trigger); setTriggerMsg("Saved."); } catch (err) { setError(apiErrorMessage(err, "The setting wasn't saved.")); }
  }
  const [name, setName] = useState("");
  const [lines, setLines] = useState("");
  const [error, setError] = useState("");
  function parse() {
    return lines.split("\n").map((l) => l.trim()).filter(Boolean).map((l) => { const [text, days, action, wait] = l.split("|").map((x) => x.trim()); const at = (action || "").indexOf(":"); const auto = at < 0 ? action : action.slice(0, at); const arg = at < 0 ? "" : action.slice(at + 1).trim(); return { text, days: days === undefined || days === "" ? 0 : days, ...(auto ? { auto: auto.toUpperCase() } : {}), ...(arg ? { autoArg: arg } : {}), ...(wait ? { waitFor: wait.toUpperCase() } : {}) }; });
  }
  async function submit(e) {
    e.preventDefault(); setError("");
    try { await saveCustomPlaybook(null, { name, steps: parse() }); setName(""); setLines(""); onChanged(); }
    catch (err) { setError(apiErrorMessage(err, "The playbook wasn't saved.")); }
  }
  async function remove(p) {
    setError("");
    try { await deleteCustomPlaybook(p.id); onChanged(); } catch (err) { setError(apiErrorMessage(err, "The playbook wasn't removed.")); }
  }
  return (
    <details>
      <summary>Our playbooks (CRM admins)</summary>
      <ul>{playbooks.map((p) => <li key={p.id}>{p.name}: {p.steps.length} step(s){p.steps.some((x) => x.auto) ? `, ${p.steps.filter((x) => x.auto).length} done by the system` : ""} <button type="button" className="btn" aria-label={`Remove playbook ${p.name}`} onClick={() => remove(p)}>Remove</button></li>)}</ul>
      <p><button type="button" className="btn" onClick={showReport}>Show plan report</button></p>
      {report && (
        <section aria-label="Plan report">
          <p>Active {report.plansByStatus?.ACTIVE ?? 0}, done {report.plansByStatus?.DONE ?? 0}, cancelled {report.plansByStatus?.CANCELLED ?? 0}. Open steps {report.openSteps}, finished steps {report.doneSteps}.</p>
          {report.overdueSteps?.length ? <ul>{report.overdueSteps.map((o, i) => <li key={i}>{o.plan}: {o.step} (due {o.dueDate})</li>)}</ul> : <p>No open step is overdue.</p>}
        </section>
      )}
      <form aria-label="Poor survey answer" onSubmit={saveTrigger}>
        <p>When a customer gives a poor survey answer after a ticket, start a playbook for their company (once, while one is still active).</p>
        <label>Playbook to start<select value={trigger.playbook} onChange={(e) => setTrigger({ ...trigger, playbook: e.target.value })}><option value="">None</option>{choices.map((c) => <option key={c.key} value={c.key}>{c.name}</option>)}</select></label>
        <label>Satisfaction (1–5) at or below<input type="number" min={1} max={4} value={trigger.csatAtMost} onChange={(e) => setTrigger({ ...trigger, csatAtMost: Number(e.target.value) })} /></label>
        <label>Recommendation (0–10) at or below<input type="number" min={0} max={8} value={trigger.npsAtMost} onChange={(e) => setTrigger({ ...trigger, npsAtMost: Number(e.target.value) })} /></label>
        <button className="btn" type="submit" disabled={!triggerLoaded}>Save setting</button>{triggerMsg && <span role="status"> {triggerMsg}</span>}
      </form>
      <form aria-label="New playbook" onSubmit={submit}>
        <label>Playbook name<input required maxLength={60} value={name} onChange={(e) => setName(e.target.value)} /></label>
        <label>Steps, one per line as: text | days | optional action | optional event. Actions: FOLLOW_UP (plans a follow-up for the owner), EMAIL_OWNER, ADD_TAG:tag, SET_LIFECYCLE_STAGE:stage, CREATE_TICKET:priority. Each runs once when the step is due, or when its event happens (TICKET_RESOLVED, DEAL_WON or SURVEY_ANSWERED for the company after the plan started)<textarea required rows={5} value={lines} onChange={(e) => setLines(e.target.value)} /></label>
        {error && <p role="alert" className="crm-error">{error}</p>}
        <button className="btn" type="submit">Save playbook</button>
      </form>
    </details>
  );
}
