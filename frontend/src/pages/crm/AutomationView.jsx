import { Link } from "react-router-dom";
import { useCallback, useEffect, useState } from "react";
import ApprovalCover from "./ApprovalCover";
import { cancelApproval, createRule, decideApproval, deleteRule, getApprovals, getRules, getRuns, updateRule } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

const EVENTS = { LEAD_CREATED: "A lead is created", DEAL_CREATED: "A deal is created", DEAL_STAGE_CHANGED: "A deal changes stage", TICKET_CREATED: "A ticket is created", LEAD_INACTIVE: "An open lead has had no activity (checked nightly; use the field daysInactive)", DEAL_INACTIVE: "An open deal has not changed (checked nightly; use the field daysInactive)" };
const OPS = { EQUALS: "is", NOT_EQUALS: "is not", CONTAINS: "contains", IN: "is one of (a|b)", GT: "is more than", LT: "is less than", EXISTS: "is filled in" };
const ACTIONS = { CREATE_FOLLOW_UP: "Create a follow-up", ADD_TAG: "Add a tag", ASSIGN_OWNER: "Assign to someone", SEND_EMAIL: "E-mail a team member" };

const KINDS = { LEAD: "leads", DEAL: "deals", COMPANY: "companies", CONTACT: "contacts" };

export default function AutomationView() {
  const { show } = useToast();
  const [rules, setRules] = useState(null);
  const [runs, setRuns] = useState([]);
  const [error, setError] = useState("");
  const [adding, setAdding] = useState(false);
  const [waiting, setWaiting] = useState([]);
  const [allApprovals, setAllApprovals] = useState([]);
  const [manage, setManage] = useState(true);
  // People who only approve (no CRM settings access) still reach their approvals: rules and run log are for CRM admins, so a refusal there is not an error.
  const load = useCallback(() => Promise.all([getApprovals(true), getApprovals(false), getRules().then((r) => r, (e) => (e?.response?.status === 403 ? null : Promise.reject(e))), getRuns().then((r) => r, (e) => (e?.response?.status === 403 ? [] : Promise.reject(e)))]).then(([w, a, r, u]) => { setWaiting(w); setAllApprovals(a); setManage(r !== null); setRules(r || []); setRuns(u || []); setError(""); }).catch((e) => setError(apiErrorMessage(e, "Couldn't load automations."))), []);
  useEffect(() => { load(); }, [load]);
  if (error) return <p role="alert" className="crm-error">{error}</p>;
  if (!rules) return <p role="status">Loading…</p>;

  const toggle = (r) => updateRule(r.id, { enabled: !r.enabled }).then(() => { show(r.enabled ? "Rule turned off" : "Rule turned on", "success"); load(); }).catch((e) => show(apiErrorMessage(e, "Couldn't change the rule."), "error"));
  const remove = (r) => deleteRule(r.id).then(() => { show("Rule removed", "success"); load(); }).catch((e) => show(apiErrorMessage(e, "Couldn't remove the rule."), "error"));

  const decide = (a, d) => decideApproval(a.id, d, "").then(() => { show(d === "APPROVE" ? "Approved" : "Rejected", "success"); load(); }).catch((e) => show(apiErrorMessage(e, "Couldn't save your decision."), "error"));
  const cancel = (a) => cancelApproval(a.id).then(() => { show("Approval cancelled", "success"); load(); }).catch((e) => show(apiErrorMessage(e, "Couldn't cancel the approval."), "error"));

  return (
    <section aria-label="Automations">
      <ApprovalCover />
      {waiting.length > 0 && (
        <div role="region" aria-label="Waiting for your approval">
          <h3>Waiting for your approval</h3>
          <ul className="crm-timeline">{waiting.map((a) => (
            <li key={a.id}><strong>{a.title}</strong> {a.recordName && <> — {KINDS[a.recordType] && a.recordId ? <Link to={`/crm/${KINDS[a.recordType]}/${a.recordId}`}>{a.recordName}</Link> : a.recordName}</>} <span className="crm-muted">{a.recordType.toLowerCase()} · step {a.currentStep + 1} of {a.steps.length}</span>{a.dueAt && <span className={a.overdue ? "crm-error" : "crm-muted"}> · {a.overdue ? "overdue, was due" : "due"} {new Date(a.dueAt).toLocaleString()}</span>}{" "}
              <button type="button" className="btn-primary" onClick={() => decide(a, "APPROVE")}>Approve</button>{" "}
              <button type="button" className="btn-secondary" onClick={() => decide(a, "REJECT")}>Reject</button></li>
          ))}</ul>
        </div>
      )}
      {manage && <div className="crm-toolbar"><button type="button" className="btn-primary" onClick={() => setAdding(true)}>Add rule</button></div>}
      {manage && <p className="crm-muted">A rule runs after someone's change is saved. It can add a follow-up, a tag or an owner. A rule that fails never blocks the change; the problem shows in the run log below.</p>}
      {adding && <RuleForm onClose={() => setAdding(false)} onSaved={() => { setAdding(false); show("Rule added", "success"); load(); }} />}
      {!manage && waiting.length === 0 && allApprovals.length === 0 && <p className="crm-muted">Nothing is waiting for you. Rules are managed by CRM admins.</p>}
      {manage && rules.length === 0 && !adding && <div className="empty-state"><h2>No automations yet</h2><p>For example: when a deal moves to Proposal, create a follow-up in 3 days.</p></div>}
      <ul className="crm-timeline">
        {rules.map((r) => (
          <li key={r.id}>
            <strong>{r.name}</strong> <span className="crm-muted">{r.enabled ? "On" : "Off"}{r.lastRunAt ? ` · last ran ${new Date(r.lastRunAt).toLocaleString()}` : " · hasn't run yet"}</span>
            <p>When {EVENTS[r.event]?.toLowerCase()}{r.conditions.length > 0 && <> and {r.conditions.map((c) => `${c.field} ${OPS[c.op]} ${c.value || ""}`.trim()).join(" and ")}</>}, then {r.actions.map((a) => `${(a.type === "REQUEST_APPROVAL" ? "ask for approval" : ACTIONS[a.type]?.toLowerCase())} (${Object.values(a.params || {}).join(", ")})`).join(", ")}.</p>
            <button type="button" className="btn-secondary" onClick={() => toggle(r)}>{r.enabled ? "Turn off" : "Turn on"}</button>{" "}
            <button type="button" className="btn-secondary" onClick={() => remove(r)}>Remove</button>
          </li>
        ))}
      </ul>
      {allApprovals.length > 0 && (
        <>
          <h3>Approvals</h3>
          <table className="crm-table">
            <thead><tr><th scope="col">Approval</th><th scope="col">Status</th><th scope="col">Approvers</th><th scope="col"></th></tr></thead>
            <tbody>{allApprovals.map((a) => <tr key={a.id}><td>{a.title}</td><td>{a.status}{a.outcome ? ` · ${a.outcome}` : ""}</td><td>{a.steps.map((s) => `${s.approverEmail} (${s.status.toLowerCase()}${s.decidedBy && s.decidedBy !== s.approverEmail ? `, by ${s.decidedBy} covering` : s.decidedVia === "LINK" ? ", by e-mailed link" : ""})`).join(", ")}{a.status === "PENDING" && a.coveredBy ? ` · ${a.coveredBy} is covering now` : ""}</td><td>{a.status === "PENDING" && <button type="button" className="btn-secondary" onClick={() => cancel(a)}>Cancel</button>}</td></tr>)}</tbody>
          </table>
        </>
      )}
      {manage && <h3>Recent runs</h3>}
      {manage && (runs.length === 0 ? <p className="crm-muted">Nothing has run yet.</p> : (
        <table className="crm-table">
          <thead><tr><th scope="col">When</th><th scope="col">Rule</th><th scope="col">Result</th><th scope="col">What happened</th></tr></thead>
          <tbody>{runs.map((u) => <tr key={u.id}><td>{new Date(u.at).toLocaleString()}</td><td>{u.ruleName}</td><td>{u.status}</td><td>{u.message}</td></tr>)}</tbody>
        </table>
      ))}
    </section>
  );
}

function RuleForm({ onClose, onSaved }) {
  const [name, setName] = useState("");
  const [event, setEvent] = useState("DEAL_STAGE_CHANGED");
  const [cond, setCond] = useState({ field: "", op: "EQUALS", value: "" });
  const [action, setAction] = useState("CREATE_FOLLOW_UP");
  const [p, setP] = useState({ subject: "", dueInDays: "3", tag: "", ownerEmail: "" });
  const [ask, setAsk] = useState(false);
  const [approvers, setApprovers] = useState("");
  const [hours, setHours] = useState("");
  const [error, setError] = useState("");
  const [saving, setSaving] = useState(false);

  const submit = async (e) => {
    e.preventDefault(); setSaving(true); setError("");
    const params = action === "CREATE_FOLLOW_UP" ? { subject: p.subject.trim(), dueInDays: p.dueInDays } : action === "ADD_TAG" ? { tag: p.tag.trim() } : { ownerEmail: p.ownerEmail.trim() };
    try { await createRule({ name: name.trim(), event, conditions: cond.field.trim() ? [{ field: cond.field.trim(), op: cond.op, value: cond.value.trim() }] : [], actions: [...(ask ? [{ type: "REQUEST_APPROVAL", params: { approvers: approvers.trim(), title: name.trim(), ...(hours.trim() ? { deadlineHours: hours.trim() } : {}) } }] : []), { type: action, params }] }); onSaved(); }
    catch (err) { setError(apiErrorMessage(err, "Couldn't save the rule.")); } finally { setSaving(false); }
  };
  return (
    <form className="crm-convert" aria-label="New rule" onSubmit={submit}>
      <label className="crm-field"><span>Name</span><input value={name} onChange={(e) => setName(e.target.value)} required /></label>
      <label className="crm-field"><span>When</span><select value={event} onChange={(e) => setEvent(e.target.value)}>{Object.entries(EVENTS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
      <fieldset className="crm-line"><legend>Only if (optional)</legend>
        <input aria-label="Field" placeholder="Field, e.g. stageId, priority, source" value={cond.field} onChange={(e) => setCond({ ...cond, field: e.target.value })} />
        <select aria-label="Condition" value={cond.op} onChange={(e) => setCond({ ...cond, op: e.target.value })}>{Object.entries(OPS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select>
        <input aria-label="Value" placeholder="Value" value={cond.value} onChange={(e) => setCond({ ...cond, value: e.target.value })} />
      </fieldset>
      <label className="crm-field"><span>Then</span><select value={action} onChange={(e) => setAction(e.target.value)}>{Object.entries(ACTIONS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
      {action === "CREATE_FOLLOW_UP" && <><input aria-label="Follow-up subject" placeholder="Follow-up subject" value={p.subject} onChange={(e) => setP({ ...p, subject: e.target.value })} required /><input aria-label="Due in days" type="number" min="0" max="365" value={p.dueInDays} onChange={(e) => setP({ ...p, dueInDays: e.target.value })} /></>}
      {action === "ADD_TAG" && <input aria-label="Tag" placeholder="Tag" value={p.tag} onChange={(e) => setP({ ...p, tag: e.target.value })} required />}
      {action === "SEND_EMAIL" && (
        <>
          <input aria-label="E-mail to" placeholder="OWNER or a team member's e-mail" value={p.to || ""} onChange={(e) => setP({ ...p, to: e.target.value })} required />
          <input aria-label="E-mail subject" placeholder="Subject" value={p.subject || ""} onChange={(e) => setP({ ...p, subject: e.target.value })} required />
          <input aria-label="E-mail message" placeholder="Message (optional)" value={p.body || ""} onChange={(e) => setP({ ...p, body: e.target.value })} />
        </>
      )}
      {action === "ASSIGN_OWNER" && <input aria-label="Owner e-mail" type="email" placeholder="owner@company.com" value={p.ownerEmail} onChange={(e) => setP({ ...p, ownerEmail: e.target.value })} required />}
      <label className="crm-field"><span><input type="checkbox" checked={ask} onChange={(e) => setAsk(e.target.checked)} /> Ask for approval first</span></label>
      {ask && <input aria-label="Approvers" placeholder="Approvers' e-mails in order, separated by commas (up to 5)" value={approvers} onChange={(e) => setApprovers(e.target.value)} required />}
      {ask && <input aria-label="Hours to decide" type="number" min="1" max="720" placeholder="Hours each approver has before a reminder (optional)" value={hours} onChange={(e) => setHours(e.target.value)} />}
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div className="crm-actions"><button type="submit" className="btn-primary" disabled={saving}>{saving ? "Saving…" : "Save rule"}</button><button type="button" className="btn-secondary" onClick={onClose}>Cancel</button></div>
    </form>
  );
}
