import { useCallback, useEffect, useState } from "react";
import { addSuccessor, getSuccessorSuggestions, getHrDesignations, getSuccessionPlan, listEmployees, removeSuccessor } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const READINESS = [["READY_NOW", "Ready now"], ["WITHIN_1_YEAR", "Within 1 year"], ["WITHIN_2_YEARS", "Within 2 years"], ["LATER", "Later"]];
const label = (v) => (READINESS.find(([k]) => k === v) || [v, v])[1];

/** Who could step into a role, and how soon. Confidential to HR administrators; nobody named is told. */
export default function SuccessionSection() {
  const { show } = useToast();
  const [plan, setPlan] = useState(null);
  const [roles, setRoles] = useState([]);
  const [people, setPeople] = useState([]);
  const [f, setF] = useState({ designationId: "", employeeId: "", readiness: "READY_NOW", notes: "" });
  const [state, setState] = useState("loading");
  const [sugg, setSugg] = useState(null);

  const load = useCallback(async () => {
    try { setPlan(await getSuccessionPlan()); setState("ok"); }
    catch (e) { setState(e?.response?.status === 403 ? "hidden" : "error"); }
  }, []);
  useEffect(() => { load(); getHrDesignations().then((r) => setRoles(Array.isArray(r) ? r : r?.items || [])).catch(() => {}); listEmployees({ size: 100 }).then((r) => setPeople(r?.items || [])).catch(() => {}); }, [load]);

  if (state === "hidden") return null;
  if (state === "error") return <p role="alert">Couldn't load succession plans.</p>;
  if (!plan) return null;

  const submit = async (e) => {
    e.preventDefault();
    try { await addSuccessor({ ...f, notes: f.notes || undefined }); setF({ ...f, employeeId: "", notes: "" }); show("Successor saved.", "success"); await load(); if (sugg) await suggest(); }
    catch (err) { show(err?.response?.data?.message || "The successor could not be saved.", "error"); }
  };
  const remove = async (id) => { try { await removeSuccessor(id); await load(); } catch { show("The successor could not be removed.", "error"); } };

  const suggest = async () => {
    try { setSugg(await getSuccessorSuggestions(f.designationId)); }
    catch (err) { setSugg(null); show(err?.response?.data?.message || "Couldn't get suggestions.", "error"); }
  };
  const nameSuggested = (x) => {
    if (!people.some((p) => p.id === x.employeeId)) { const [first, ...rest] = x.name.split(" "); setPeople([...people, { id: x.employeeId, firstName: first, lastName: rest.join(" ") }]); }
    setF({ ...f, employeeId: x.employeeId });
  };

  return (
    <section aria-label="Succession planning">
      <h3>Succession planning</h3>
      <p className="muted">Confidential to HR. Naming a successor changes nobody's role, pay or access, and the person is not told.</p>
      {plan.gaps.length > 0 && <p role="status">No successor named for: {plan.gaps.map((g) => `${g.title} (${g.holder})`).join(", ")}.</p>}
      {plan.roles.map((r) => (
        <div key={r.designationId}>
          <h4>{r.title} <span className="muted">held by {r.holders.join(", ") || "nobody"}</span></h4>
          <ul>{r.successors.map((s) => <li key={s.id}>{s.name}: {label(s.readiness)}{s.notes ? `. ${s.notes}` : ""} <button type="button" className="btn-secondary" aria-label={`Remove ${s.name} from ${r.title}`} onClick={() => remove(s.id)}>Remove</button></li>)}</ul>
        </div>
      ))}
      <form className="crm-panel acc-form-grid" aria-label="Name a successor" onSubmit={submit}>
        <label>Role<select required value={f.designationId} onChange={(e) => { setSugg(null); setF({ ...f, designationId: e.target.value }); }}><option value="">Choose…</option>{roles.map((r) => <option key={r.id} value={r.id}>{r.title}</option>)}</select></label>
        <label>Person<select required value={f.employeeId} onChange={(e) => setF({ ...f, employeeId: e.target.value })}><option value="">Choose…</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select></label>
        <label>Readiness<select value={f.readiness} onChange={(e) => setF({ ...f, readiness: e.target.value })}>{READINESS.map(([k, l]) => <option key={k} value={k}>{l}</option>)}</select></label>
        <label>Notes<input maxLength={500} value={f.notes} onChange={(e) => setF({ ...f, notes: e.target.value })} /></label>
        <button className="btn" type="submit">Save successor</button>
        <button className="btn-secondary" type="button" disabled={!f.designationId} onClick={suggest}>Suggest from skills</button>
      </form>
      {sugg && <div aria-label="Suggestions from skills">
        <h4>Suggestions for {sugg.title}</h4>
        {sugg.message ? <p className="muted">{sugg.message}</p> : sugg.suggestions.length === 0 ? <p className="muted">Nobody meets any of this role's {sugg.required} skill requirement(s) yet.</p> : (
          <ul>{sugg.suggestions.map((x) => <li key={x.employeeId}>{x.name}: meets {x.met} of {x.required} ({x.coveragePercent}%){x.stillNeeds.length ? `. Still needs ${x.stillNeeds.join(", ")}` : ""}{x.alreadyNamed ? " (already named)" : <> <button type="button" className="btn-secondary" aria-label={`Choose ${x.name}`} onClick={() => nameSuggested(x)}>Choose</button></>}</li>)}</ul>
        )}
        <p className="muted">Based on recorded skills only. It says nothing about performance, potential or whether the person wants the role.</p>
      </div>}
    </section>
  );
}
