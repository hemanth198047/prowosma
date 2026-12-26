import { useCallback, useEffect, useState } from "react";
import { getPayGrades, getPayStructures, savePayGrade, savePayStructure } from "../../api/hr";

const say = (x, fallback) => x?.response?.data?.message || fallback;
const list = (r) => (Array.isArray(r) ? r : []);

/** Salary grades (a band for the basic) and reusable salary structures (a named set of components). Neither rewrites pay already set: a structure is copied into each pay version. */
export default function PayGradesSection({ components = [], onChanged }) {
  const [grades, setGrades] = useState([]);
  const [structures, setStructures] = useState([]);
  const [g, setG] = useState({ id: null, name: "", minBasic: "", maxBasic: "" });
  const [s, setS] = useState({ id: null, name: "", gradeId: "", amounts: {} });
  const [error, setError] = useState("");
  const [ok, setOk] = useState("");
  const load = useCallback(async () => {
    try { setGrades(list(await getPayGrades())); } catch { setGrades([]); }
    try { setStructures(list(await getPayStructures())); } catch { setStructures([]); }
  }, []);
  useEffect(() => { load(); }, [load]);
  const usable = components.filter((c) => c.active || s.amounts[c.id] !== undefined);
  const blankG = { id: null, name: "", minBasic: "", maxBasic: "" };
  const blankS = { id: null, name: "", gradeId: "", amounts: {} };

  async function run(fn, done) {
    setError(""); setOk("");
    try { await fn(); setOk(done); await load(); onChanged?.(); return true; }
    catch (x) { setError(say(x, "That didn't work.")); return false; }
  }
  async function addGrade(e) {
    e.preventDefault();
    if (await run(() => savePayGrade(g.id, { name: g.name, minBasic: g.minBasic, maxBasic: g.maxBasic }), g.id ? "Grade saved." : "Grade added.")) setG(blankG);
  }
  async function addStructure(e) {
    e.preventDefault();
    const items = usable.filter((c) => (c.calc === "FIXED" ? (s.amounts[c.id] ?? "") !== "" : s.amounts[c.id] === "on"))
      .map((c) => (c.calc === "FIXED" ? { componentId: c.id, amount: s.amounts[c.id] } : { componentId: c.id }));
    if (await run(() => savePayStructure(s.id, { name: s.name, gradeId: s.gradeId || null, items }), s.id ? "Structure saved." : "Structure added.")) setS(blankS);
  }
  return (
    <section aria-label="Grades and structures">
      <h3>Salary grades and structures</h3>
      <p className="muted">Editing a grade or a structure changes later pay versions only; pay already set is never rewritten. A grade is a band for the monthly basic. Pay outside the band is refused unless a reason is recorded. A structure is a ready-made set of components: it is copied into each pay version, so editing it later never changes pay already set.</p>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {ok && <p role="status">{ok}</p>}
      <table className="crm-table" aria-label="Grades"><thead><tr><th>Grade</th><th className="acc-num">Lowest basic</th><th className="acc-num">Highest basic</th><th /></tr></thead>
        <tbody>{grades.map((x) => <tr key={x.id}><td>{x.name}{!x.active && <span className="muted"> (off)</span>}</td><td className="acc-num">{x.minBasic}</td><td className="acc-num">{x.maxBasic}</td>
          <td><button className="btn" type="button" aria-label={`Edit grade ${x.name}`} onClick={() => setG({ id: x.id, name: x.name, minBasic: x.minBasic, maxBasic: x.maxBasic })}>Edit</button>{" "}<button className="btn" type="button" onClick={() => run(() => savePayGrade(x.id, { active: !x.active }), x.active ? "Switched off." : "Switched on.")}>{x.active ? "Switch off" : "Switch on"}</button></td></tr>)}</tbody></table>
      <form className="acc-form-grid" aria-label="New grade" onSubmit={addGrade}>
        <label>Grade name<input required maxLength={80} value={g.name} onChange={(e) => setG({ ...g, name: e.target.value })} /></label>
        <label>Lowest basic<input required inputMode="decimal" value={g.minBasic} onChange={(e) => setG({ ...g, minBasic: e.target.value })} /></label>
        <label>Highest basic<input required inputMode="decimal" value={g.maxBasic} onChange={(e) => setG({ ...g, maxBasic: e.target.value })} /></label>
        <button className="btn" type="submit">{g.id ? "Save grade" : "Add grade"}</button>{g.id && <button className="btn" type="button" onClick={() => setG(blankG)}>Cancel</button>}
      </form>
      <table className="crm-table" aria-label="Structures"><thead><tr><th>Structure</th><th>Components</th><th>Used</th><th /></tr></thead>
        <tbody>{structures.map((x) => <tr key={x.id}><td>{x.name}{!x.active && <span className="muted"> (off)</span>}</td>
          <td>{x.items.map((i) => `${i.name}${i.amount != null ? ` ${i.amount}` : ""}`).join(", ") || "none"}</td><td>{x.timesUsed}</td>
          <td><button className="btn" type="button" aria-label={`Edit structure ${x.name}`} onClick={() => setS({ id: x.id, name: x.name, gradeId: x.gradeId || "", amounts: Object.fromEntries(x.items.map((i) => [i.componentId, i.amount != null ? i.amount : "on"])) })}>Edit</button>{" "}<button className="btn" type="button" onClick={() => run(() => savePayStructure(x.id, { active: !x.active }), x.active ? "Switched off." : "Switched on.")}>{x.active ? "Switch off" : "Switch on"}</button></td></tr>)}</tbody></table>
      <form className="acc-form-grid" aria-label="New structure" onSubmit={addStructure}>
        <label>Structure name<input required maxLength={80} value={s.name} onChange={(e) => setS({ ...s, name: e.target.value })} /></label>
        <label>Default grade<select value={s.gradeId} onChange={(e) => setS({ ...s, gradeId: e.target.value })}><option value="">None</option>{grades.filter((x) => x.active).map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}</select></label>
        {usable.map((c) => c.calc === "FIXED"
          ? <label key={c.id}>{c.name} (monthly)<input inputMode="decimal" value={s.amounts[c.id] || ""} onChange={(e) => setS({ ...s, amounts: { ...s.amounts, [c.id]: e.target.value } })} /></label>
          : <label key={c.id}><input type="checkbox" checked={s.amounts[c.id] === "on"} onChange={(e) => setS({ ...s, amounts: { ...s.amounts, [c.id]: e.target.checked ? "on" : "" } })} /> {c.name}</label>)}
        <button className="btn" type="submit">{s.id ? "Save structure" : "Add structure"}</button>{s.id && <button className="btn" type="button" onClick={() => setS(blankS)}>Cancel</button>}
      </form>
    </section>
  );
}
