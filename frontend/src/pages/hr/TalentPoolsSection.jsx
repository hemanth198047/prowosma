import { useCallback, useEffect, useState } from "react";
import { addToTalentPool, createTalentPool, deleteTalentPool, getTalentPools, listEmployees, removeFromTalentPool } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

/** Named groups of people HR is keeping an eye on. Confidential to HR administrators; nobody in a pool is told. */
export default function TalentPoolsSection() {
  const { show } = useToast();
  const [pools, setPools] = useState(null);
  const [people, setPeople] = useState([]);
  const [state, setState] = useState("loading");
  const [f, setF] = useState({ name: "", description: "" });
  const [pick, setPick] = useState({});
  const load = useCallback(async () => {
    try { setPools(await getTalentPools()); setState("ok"); } catch (e) { setState(e?.response?.status === 403 ? "hidden" : "error"); }
  }, []);
  useEffect(() => { load(); listEmployees({ size: 100 }).then((r) => setPeople(r?.items || [])).catch(() => {}); }, [load]);
  if (state === "hidden") return null;
  if (state === "error") return <p role="alert">Couldn't load talent pools.</p>;
  if (!pools) return null;
  const run = async (fn, ok) => { try { await fn(); if (ok) show(ok, "success"); await load(); return true; } catch (e) { show(e?.response?.data?.message || "Couldn't save.", "error"); return false; } };
  return (
    <section aria-label="Talent pools">
      <h3>Talent pools</h3>
      <p className="muted">Confidential to HR. A pool is a note-to-self list, such as high-potential people or future managers. Being in one changes nobody's role, pay or access, and the person is not told.</p>
      {pools.length === 0 && <p className="muted">No pools yet.</p>}
      {pools.map((p) => (
        <div key={p.id}>
          <h4>{p.name} <span className="muted">{p.members.length} {p.members.length === 1 ? "person" : "people"}</span> <button type="button" className="btn-secondary" aria-label={`Delete pool ${p.name}`} onClick={() => { if (window.confirm(`Delete the pool ${p.name}?`)) run(() => deleteTalentPool(p.id), "Pool deleted."); }}>Delete pool</button></h4>
          {p.description && <p className="muted">{p.description}</p>}
          <ul>{p.members.map((m) => <li key={m.employeeId}>{m.name}{m.note ? `. ${m.note}` : ""} <button type="button" className="btn-secondary" aria-label={`Remove ${m.name} from ${p.name}`} onClick={() => run(() => removeFromTalentPool(p.id, m.employeeId))}>Remove</button></li>)}</ul>
          <form aria-label={`Add to ${p.name}`} onSubmit={(e) => { e.preventDefault(); const v = pick[p.id] || {}; run(() => addToTalentPool(p.id, { employeeId: v.employeeId, note: v.note || undefined }), "Saved.").then((ok) => ok && setPick({ ...pick, [p.id]: {} })); }}>
            <label>Person<select required value={pick[p.id]?.employeeId || ""} onChange={(e) => setPick({ ...pick, [p.id]: { ...pick[p.id], employeeId: e.target.value } })}><option value="">Choose…</option>{people.map((x) => <option key={x.id} value={x.id}>{x.firstName} {x.lastName}</option>)}</select></label>
            <label>Note<input maxLength={300} value={pick[p.id]?.note || ""} onChange={(e) => setPick({ ...pick, [p.id]: { ...pick[p.id], note: e.target.value } })} /></label>
            <button className="btn" type="submit">Add to pool</button>
          </form>
        </div>
      ))}
      <form className="crm-panel acc-form-grid" aria-label="New talent pool" onSubmit={async (e) => { e.preventDefault(); if (await run(() => createTalentPool({ name: f.name, description: f.description || undefined }), "Pool created.")) setF({ name: "", description: "" }); }}>
        <label>Pool name<input required maxLength={60} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></label>
        <label>Description<input maxLength={300} value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} /></label>
        <button className="btn" type="submit">Create pool</button>
      </form>
    </section>
  );
}
