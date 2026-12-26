import { useCallback, useEffect, useState } from "react";
import { Link, useOutletContext, useParams } from "react-router-dom";
import { confirmEmployee, getEmployee, getEmployeeHistory, getChecklistTemplates, getDisciplinary, getHrDepartments, getHrDesignations, listEmployees, terminateEmployee, updateEmployee } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import { statusLabel } from "./DirectoryView";
import ChecklistsSection from "./ChecklistsSection";
import DocumentsSection from "./DocumentsSection";
import ContractsSection from "./ContractsSection";
import EmployeeAssetsSection from "./EmployeeAssetsSection";
import SettlementStatusSection from "./SettlementStatusSection";
import ExitInterviewSection from "./ExitInterviewSection";
import PromotionsSection from "./PromotionsSection";
import SkillsSection from "./SkillsSection";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const TYPES = { FULL_TIME: "Full time", PART_TIME: "Part time", CONTRACT: "Contract", INTERN: "Intern" };
const EVENTS = { JOINED: "Joined", CONFIRMED: "Confirmed", DEPARTMENT_CHANGED: "Department changed", DESIGNATION_CHANGED: "Designation changed", MANAGER_CHANGED: "Manager changed", TYPE_CHANGED: "Employment type changed", PROFILE_UPDATED: "Profile updated", TERMINATED: "Left the company", ONBOARDING_STARTED: "Onboarding started", OFFBOARDING_STARTED: "Offboarding started", LEAVE_ADJUSTED: "Leave balance adjusted", DOCUMENT_ADDED: "Document added", DOCUMENT_REMOVED: "Document removed", DOCUMENT_EXPIRY_SET: "Document expiry changed" };
const PERSONAL_FIELDS = [["dateOfBirth", "Date of birth", "date"], ["personalPhone", "Personal phone", "text"], ["address", "Address", "text"], ["emergencyContactName", "Emergency contact", "text"], ["emergencyContactPhone", "Emergency contact phone", "text"]];
const FIELD_LABEL = { dateOfBirth: "date of birth", personalPhone: "personal phone", address: "address", emergencyContactName: "emergency contact", emergencyContactPhone: "emergency contact phone", nationalId: "national ID" };

export default function EmployeeView() {
  const { id } = useParams();
  const { admin, myEmployeeId } = useOutletContext();
  const { show } = useToast();
  const [p, setP] = useState(null);
  const [history, setHistory] = useState(null);
  const [error, setError] = useState("");
  const [editing, setEditing] = useState(false);
  const [form, setForm] = useState({});
  const [formError, setFormError] = useState("");
  const [lists, setLists] = useState({ departments: [], designations: [], people: [] });
  const [leaving, setLeaving] = useState(null);
  const [grounds, setGrounds] = useState([]);
  const [offTemplates, setOffTemplates] = useState([]);
  const [ck, setCk] = useState(0);
  const own = myEmployeeId === id;

  const load = useCallback(async () => {
    try {
      setError(""); setP(await getEmployee(id));
      try { setHistory(await getEmployeeHistory(id)); } catch { setHistory(null); }
    } catch (e) { setError(e?.response?.status === 404 ? "This person doesn't exist, or you don't have access to them." : "Couldn't load this person."); }
  }, [id]);
  useEffect(() => { load(); }, [load]);

  async function startEdit() {
    setFormError("");
    setForm(Object.fromEntries([...PERSONAL_FIELDS.map(([k]) => [k, p[k] || ""]), ["nationalId", p.nationalId || ""], ["firstName", p.firstName], ["lastName", p.lastName], ["location", p.location || ""], ["country", p.country || ""], ["workEmail", p.workEmail],
      ["employmentType", p.employmentType], ["departmentId", p.departmentId || ""], ["designationId", p.designationId || ""], ["managerId", p.managerId || ""]]));
    if (admin) {
      try { const [departments, designations, people] = await Promise.all([getHrDepartments(), getHrDesignations(), listEmployees({ size: 100 })]); setLists({ departments, designations, people: people.items.filter((x) => x.id !== id) }); }
      catch { setFormError("Couldn't load the lists to choose from."); }
    }
    setEditing(true);
  }
  async function save(e) {
    e.preventDefault(); setFormError("");
    const keys = admin ? Object.keys(form) : PERSONAL_FIELDS.map(([k]) => k).filter((k) => k !== "dateOfBirth");
    const body = {};
    for (const k of keys) {
      if (k === "nationalId" && p.nationalId === undefined) continue;
      const v = form[k] === "" ? null : form[k];
      if ((p[k] || null) !== v) body[k] = v;
    }
    if (Object.keys(body).length === 0) { setEditing(false); return; }
    try { setP(await updateEmployee(id, body)); setEditing(false); show("Saved.", "success"); setHistory(await getEmployeeHistory(id).catch(() => null)); }
    catch (err) { setFormError(errText(err, "Couldn't save the changes.")); }
  }
  async function confirm() {
    try { setP(await confirmEmployee(id)); show("Confirmed.", "success"); setHistory(await getEmployeeHistory(id).catch(() => null)); }
    catch (err) { show(errText(err, "Couldn't confirm."), "error"); }
  }
  async function leave(e) {
    e.preventDefault();
    try {
      const done = await terminateEmployee(id, leaving);
      setP(done); setLeaving(null); setCk((n) => n + 1);
      if (done.checklistError) show(`Exit recorded, but the checklist wasn't started: ${done.checklistError}`, "error"); else show(done.checklist ? "Recorded, and the clearance checklist was started." : "Recorded.", "success");
      setHistory(await getEmployeeHistory(id).catch(() => null));
    } catch (err) { setFormError(errText(err, "Couldn't record this.")); }
  }

  if (error) return <div className="crm-page"><div role="alert" className="empty-state"><p>{error}</p><Link to="/hr">Back to the directory</Link></div></div>;
  if (!p) return <div className="crm-page" role="status">Loading…</div>;
  const fullView = p.nationalId !== undefined || p.exitReason !== undefined;
  const canEdit = p.status !== "TERMINATED" && (admin || own);
  const row = (label, v) => v ? <div className="acc-row"><dt>{label}</dt><dd>{v}</dd></div> : null;
  return (
    <div className="crm-page">
      <p><Link to="/hr">← Directory</Link></p>
      <h2>{p.name} <span className="muted">{p.employeeNumber}</span></h2>
      <dl className="crm-panel">
        {row("Status", statusLabel(p.status))}{row("Designation", p.designation)}{row("Department", p.department)}
        {row("Manager", p.manager && <Link to={`/hr/employees/${p.managerId}`}>{p.manager}</Link>)}
        {row("Work email", p.workEmail)}{row("Employment type", TYPES[p.employmentType])}{row("Location", p.location)}{row("Country", p.country)}{row("Joined", p.joinDate)}
        {row("Probation ends", p.probationEndDate)}{row("Confirmed on", p.confirmedOn)}{row("Left on", p.exitDate)}{row("Reason for leaving", p.exitReason)}{p.exitDisciplinaryId && row("Followed from", "A disciplinary record (see Cases)")}
        {p.dateOfBirth !== undefined && <>
          {row("Date of birth", p.dateOfBirth)}{row("Personal phone", p.personalPhone)}{row("Address", p.address)}
          {row("Emergency contact", [p.emergencyContactName, p.emergencyContactPhone].filter(Boolean).join(" · "))}
        </>}
        {fullView && row("National ID", p.nationalId)}
      </dl>
      <div className="crm-toolbar">
        {canEdit && !editing && <button className="btn" type="button" onClick={startEdit}>{admin ? "Edit" : "Edit my contact details"}</button>}
        {admin && p.status === "PROBATION" && <button className="btn" type="button" onClick={confirm}>Confirm employment</button>}
        {admin && p.status !== "TERMINATED" && <button className="btn" type="button" onClick={() => { setFormError(""); setLeaving({ exitDate: "", reason: "" }); Promise.resolve(getDisciplinary(id)).then((r) => setGrounds((r || []).filter((d) => ["ISSUED", "ACKNOWLEDGED", "UPHELD"].includes(d.status)))).catch(() => setGrounds([])); Promise.resolve(getChecklistTemplates()).then((t) => setOffTemplates((t || []).filter((x) => x.kind === "OFFBOARDING" && x.active !== false))).catch(() => setOffTemplates([])); }}>Record exit</button>}
      </div>
      {editing && (
        <form className="crm-panel acc-form-grid" onSubmit={save} aria-label="Edit employee">
          {admin && <>
            <label>First name<input required value={form.firstName} onChange={(e) => setForm({ ...form, firstName: e.target.value })} /></label>
            <label>Last name<input required value={form.lastName} onChange={(e) => setForm({ ...form, lastName: e.target.value })} /></label>
            <label>Work email<input required type="email" value={form.workEmail} onChange={(e) => setForm({ ...form, workEmail: e.target.value })} /></label>
            <label>Location<input value={form.location} onChange={(e) => setForm({ ...form, location: e.target.value })} /></label>
            <label>Country<input maxLength={60} value={form.country} onChange={(e) => setForm({ ...form, country: e.target.value })} /></label>
            <label>Employment type<select value={form.employmentType} onChange={(e) => setForm({ ...form, employmentType: e.target.value })}>{Object.entries(TYPES).map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
            <label>Department<select value={form.departmentId} onChange={(e) => setForm({ ...form, departmentId: e.target.value })}><option value="">—</option>{lists.departments.filter((d) => d.active || d.id === p.departmentId).map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select></label>
            <label>Designation<select value={form.designationId} onChange={(e) => setForm({ ...form, designationId: e.target.value })}><option value="">—</option>{lists.designations.filter((d) => d.active || d.id === p.designationId).map((d) => <option key={d.id} value={d.id}>{d.title}</option>)}</select></label>
            <label>Manager<select value={form.managerId} onChange={(e) => setForm({ ...form, managerId: e.target.value })}><option value="">— nobody —</option>{lists.people.map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}</select></label>
            {p.nationalId !== undefined && <label>National ID<input value={form.nationalId} onChange={(e) => setForm({ ...form, nationalId: e.target.value })} /></label>}
          </>}
          {PERSONAL_FIELDS.filter(([k]) => admin || k !== "dateOfBirth").map(([k, label, type]) => <label key={k}>{label}<input type={type} value={form[k]} onChange={(e) => setForm({ ...form, [k]: e.target.value })} /></label>)}
          <button className="btn" type="submit">Save</button>
          <button className="btn" type="button" onClick={() => setEditing(false)}>Cancel</button>
          {formError && <div role="alert" className="acc-error">{formError}</div>}
        </form>
      )}
      {leaving && (
        <form className="crm-panel acc-form-grid" onSubmit={leave} aria-label="Record exit">
          <label>Last working day<input required type="date" value={leaving.exitDate} onChange={(e) => setLeaving({ ...leaving, exitDate: e.target.value })} /></label>
          <label>Reason<input value={leaving.reason} onChange={(e) => setLeaving({ ...leaving, reason: e.target.value })} /></label>
          {offTemplates.length > 0 && <label>Start clearance checklist<select value={leaving.offboardingTemplateId || ""} onChange={(e) => { const { offboardingTemplateId, ...rest } = leaving; setLeaving(e.target.value ? { ...rest, offboardingTemplateId: e.target.value } : rest); }}><option value="">None</option>{offTemplates.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}</select></label>}
          {grounds.length > 0 && <label>Disciplinary record this follows from (optional)<select value={leaving.disciplinaryId || ""} onChange={(e) => { const { disciplinaryId, ...rest } = leaving; setLeaving(e.target.value ? { ...rest, disciplinaryId: e.target.value } : rest); }}><option value="">None</option>{grounds.map((d) => <option key={d.id} value={d.id}>{d.type.replace("_", " ").toLowerCase()} for the incident on {d.incidentDate}</option>)}</select></label>}
          <button className="btn" type="submit">Record exit</button>
          <button className="btn" type="button" onClick={() => setLeaving(null)}>Cancel</button>
          {formError && <div role="alert" className="acc-error">{formError}</div>}
        </form>
      )}
      <SkillsSection employeeId={id} admin={admin} canEdit={admin || id === myEmployeeId} />
      <PromotionsSection employeeId={id} admin={admin} own={id === myEmployeeId} onChanged={load} />
      <ContractsSection employeeId={id} admin={admin} left={p.status === "TERMINATED"} />
      <DocumentsSection employeeId={id} admin={admin} own={own} />
      <EmployeeAssetsSection employeeId={id} admin={admin} left={p.status === "TERMINATED"} />
      {p.status === "TERMINATED" && admin && <SettlementStatusSection employeeId={id} />}
      <ChecklistsSection key={`cl-${ck}`} employeeId={id} admin={admin} />
      <ExitInterviewSection key={id} employeeId={id} admin={admin} left={p.status === "TERMINATED"} />
      {history && (
        <section aria-label="Employment history">
          <h3>History</h3>
          <ol className="acc-history">
            {history.map((h) => (
              <li key={h.id}>
                <strong>{EVENTS[h.type] || h.type}</strong> <span className="muted">{h.effectiveDate}</span>
                {h.type !== "JOINED" && h.type !== "PROFILE_UPDATED" && (h.from || h.to) && <div>{h.from || "—"} → {h.to || "—"}</div>}
                {h.type === "PROFILE_UPDATED" && h.fields?.length > 0 && <div>Changed: {h.fields.map((f) => FIELD_LABEL[f] || f).join(", ")}</div>}
                {h.note && <div className="muted">{h.note}</div>}
              </li>
            ))}
          </ol>
        </section>
      )}
    </div>
  );
}
