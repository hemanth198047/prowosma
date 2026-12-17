import { useCallback, useEffect, useState } from "react";
import { createTerritory, deleteTerritory, getTerritories, previewTerritory, updateTerritory } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

const list = (s) => s.split(",").map((x) => x.trim()).filter(Boolean);

/** Territories: rules that give a new lead to the next person in the matching territory, in turns. Admin only. */
export default function TerritoriesView() {
  const [items, setItems] = useState(null);
  const [error, setError] = useState("");
  const [form, setForm] = useState({ name: "", priority: "10", countries: "", industries: "", owners: "" });
  const [test, setTest] = useState({ country: "", industry: "" });
  const [result, setResult] = useState(null);
  const load = useCallback(() => getTerritories().then((t) => { setItems(t); setError(""); }).catch((e) => setError(apiErrorMessage(e, "Couldn't load territories."))), []);
  useEffect(() => { load(); }, [load]);
  const guard = async (fn, fallback) => { setError(""); try { await fn(); } catch (e) { setError(apiErrorMessage(e, fallback)); } };
  const add = (e) => { e.preventDefault(); guard(async () => { await createTerritory({ name: form.name.trim(), priority: Number(form.priority), countries: list(form.countries), industries: list(form.industries), owners: list(form.owners) }); setForm({ name: "", priority: "10", countries: "", industries: "", owners: "" }); await load(); }, "Couldn't save the territory."); };
  const toggle = (t) => guard(async () => { await updateTerritory(t.id, { active: !t.active, version: t.version }); await load(); }, "Couldn't change the territory.");
  const remove = (t) => guard(async () => { await deleteTerritory(t.id); await load(); }, "Couldn't delete the territory.");
  const check = () => guard(async () => setResult(await previewTerritory(test.country || undefined, test.industry || undefined)), "Couldn't check.");
  if (!items) return error ? <p role="alert" className="crm-error">{error}</p> : <p role="status">Loading…</p>;
  return (
    <div aria-label="Territories">
      <h2>Territories</h2>
      <p className="crm-muted">When a lead is created without an owner by someone who can manage all leads (or by an import), it goes to the next person, in turns, in the first matching territory. The lowest priority number is checked first. A territory with no countries or industries matches everything, so use a high number for a catch-all. Leads created by a rep stay with that rep.</p>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <form className="crm-convert" aria-label="New territory" onSubmit={add}>
        <label className="crm-field"><span>Name</span><input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} required /></label>
        <label className="crm-field"><span>Priority</span><input type="number" min="1" value={form.priority} onChange={(e) => setForm({ ...form, priority: e.target.value })} required /></label>
        <label className="crm-field"><span>Countries (comma separated, blank for any)</span><input value={form.countries} onChange={(e) => setForm({ ...form, countries: e.target.value })} /></label>
        <label className="crm-field"><span>Industries (comma separated, blank for any)</span><input value={form.industries} onChange={(e) => setForm({ ...form, industries: e.target.value })} /></label>
        <label className="crm-field"><span>Owners' e-mails, in turn order</span><input value={form.owners} onChange={(e) => setForm({ ...form, owners: e.target.value })} required /></label>
        <button type="submit" className="btn-primary">Add territory</button>
      </form>
      {items.length === 0 ? <p className="crm-muted">No territories yet. Leads keep working as before.</p> : (
        <table className="crm-table" aria-label="Territory list">
          <thead><tr><th scope="col">Priority</th><th scope="col">Name</th><th scope="col">Countries</th><th scope="col">Industries</th><th scope="col">Owners</th><th scope="col"></th></tr></thead>
          <tbody>{items.map((t) => (
            <tr key={t.id}><td>{t.priority}</td><td>{t.name}{!t.active && <span className="crm-muted"> (off)</span>}</td><td>{t.countries.join(", ") || "any"}</td><td>{t.industries.join(", ") || "any"}</td><td>{t.owners.join(", ")}</td>
              <td><button type="button" className="btn-secondary" onClick={() => toggle(t)}>{t.active ? "Switch off" : "Switch on"}</button> <button type="button" className="btn-secondary" aria-label={`Delete ${t.name}`} onClick={() => remove(t)}>Delete</button></td></tr>))}</tbody>
        </table>
      )}
      <h3>Try it</h3>
      <div className="crm-actions">
        <input aria-label="Test country" placeholder="Country" value={test.country} onChange={(e) => setTest({ ...test, country: e.target.value })} />
        <input aria-label="Test industry" placeholder="Industry" value={test.industry} onChange={(e) => setTest({ ...test, industry: e.target.value })} />
        <button type="button" className="btn-secondary" onClick={check}>Who would get it?</button>
      </div>
      {result && <p role="status">{result.matched ? `Matches “${result.territory}”. Next in turn: ${result.nextOwner}.` : "No territory matches, so the lead keeps its normal owner."}</p>}
    </div>
  );
}
