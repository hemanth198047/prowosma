import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { getChecklistTemplates, saveChecklistTemplate } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const blankItem = () => ({ title: "", assignee: "HR", dueAfterDays: "0" });

export default function ChecklistSetupView() {
  const { admin } = useOutletContext();
  const { show } = useToast();
  const [templates, setTemplates] = useState([]);
  const [error, setError] = useState(false);
  const [form, setForm] = useState({ name: "", kind: "ONBOARDING", items: [blankItem()] });
  const [formError, setFormError] = useState("");
  const load = useCallback(async () => { try { setError(false); setTemplates(await getChecklistTemplates()); } catch { setError(true); } }, []);
  useEffect(() => { load(); }, [load]);
  if (!admin) return <div className="crm-page"><div className="empty-state"><p>Only HR administrators can change this.</p></div></div>;
  const setItem = (i, patch) => setForm({ ...form, items: form.items.map((x, j) => (j === i ? { ...x, ...patch } : x)) });
  async function add(e) {
    e.preventDefault(); setFormError("");
    try { await saveChecklistTemplate(null, { ...form, items: form.items.map((x) => ({ ...x, dueAfterDays: Number(x.dueAfterDays) })) }); setForm({ name: "", kind: "ONBOARDING", items: [blankItem()] }); show("Template added.", "success"); load(); }
    catch (err) { setFormError(errText(err, "Couldn't save this template.")); }
  }
  async function toggle(t) { try { await saveChecklistTemplate(t.id, { active: !t.active }); load(); } catch (err) { show(errText(err, "Couldn't change this template."), "error"); } }
  return (
    <div className="crm-page">
      {error && <div role="alert" className="empty-state"><p>Couldn't load.</p><button className="btn" type="button" onClick={load}>Retry</button></div>}
      <form className="crm-panel" onSubmit={add} aria-label="New checklist template">
        <div className="acc-form-grid">
          <label>Name<input required value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} /></label>
          <label>Kind<select value={form.kind} onChange={(e) => setForm({ ...form, kind: e.target.value })}><option value="ONBOARDING">Onboarding</option><option value="OFFBOARDING">Offboarding</option></select></label>
        </div>
        {form.items.map((it, i) => (
          <div key={i} className="acc-form-grid">
            <label>Task {i + 1}<input required value={it.title} onChange={(e) => setItem(i, { title: e.target.value })} /></label>
            <label>Done by<select value={it.assignee} onChange={(e) => setItem(i, { assignee: e.target.value })}><option value="HR">HR</option><option value="MANAGER">Manager</option><option value="EMPLOYEE">Employee</option></select></label>
            <label>Due after (days)<input type="number" min="0" max="365" value={it.dueAfterDays} onChange={(e) => setItem(i, { dueAfterDays: e.target.value })} /></label>
            {form.items.length > 1 && <button className="btn" type="button" onClick={() => setForm({ ...form, items: form.items.filter((_, j) => j !== i) })}>Remove task {i + 1}</button>}
          </div>
        ))}
        <button className="btn" type="button" onClick={() => setForm({ ...form, items: [...form.items, blankItem()] })}>Add task</button>{" "}
        <button className="btn" type="submit">Save template</button>
        {formError && <div role="alert" className="acc-error">{formError}</div>}
      </form>
      <table className="crm-table"><thead><tr><th>Name</th><th>Kind</th><th>Tasks</th><th /></tr></thead>
        <tbody>{templates.map((t) => (
          <tr key={t.id}><td>{t.name}{!t.active && <span className="muted"> (switched off)</span>}</td><td>{t.kind === "ONBOARDING" ? "Onboarding" : "Offboarding"}</td><td className="acc-num">{t.items.length}</td>
            <td><button className="btn" type="button" onClick={() => toggle(t)}>{t.active ? "Switch off" : "Switch on"}</button></td></tr>))}
        </tbody></table>
    </div>
  );
}
