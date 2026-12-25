import { useCallback, useEffect, useState } from "react";
import { getCompetencySummary, getHrDesignations, getRoleRequirements, getSkillCatalogue, removeRoleRequirement, setRoleRequirement } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** HR: what each role needs, and where the company falls short. */
export default function CompetencySection() {
  const { show } = useToast();
  const [roles, setRoles] = useState([]);
  const [skills, setSkills] = useState([]);
  const [reqs, setReqs] = useState(null);
  const [summary, setSummary] = useState(null);
  const [f, setF] = useState({ designationId: "", skillId: "", requiredLevel: "3" });
  const load = useCallback(async () => {
    try { const [r, s, q, m] = await Promise.all([getHrDesignations(), getSkillCatalogue(), getRoleRequirements(), getCompetencySummary()]); setRoles(r); setSkills(s); setReqs(q); setSummary(m); }
    catch { setReqs(false); }
  }, []);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { await fn(); show(ok, "success"); load(); } catch (x) { show(errText(x, "That didn't work."), "error"); } }
  if (reqs === false) return <section><h3>Role requirements</h3><p role="alert">Couldn't load role requirements.</p></section>;
  if (!reqs) return null;
  return (
    <section>
      <h3>Role requirements and skill gaps</h3>
      <form className="crm-panel acc-form-grid" aria-label="Set a requirement" onSubmit={(e) => { e.preventDefault(); run(() => setRoleRequirement({ ...f, requiredLevel: Number(f.requiredLevel) }), "Requirement saved."); }}>
        <label>Role<select required value={f.designationId} onChange={(e) => setF({ ...f, designationId: e.target.value })}><option value="">Choose…</option>{roles.map((r) => <option key={r.id} value={r.id}>{r.title}</option>)}</select></label>
        <label>Skill or certification<select required value={f.skillId} onChange={(e) => setF({ ...f, skillId: e.target.value })}><option value="">Choose…</option>{skills.filter((s) => s.active).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select></label>
        <label>Level needed (1 to 5)<input type="number" min={1} max={5} required value={f.requiredLevel} onChange={(e) => setF({ ...f, requiredLevel: e.target.value })} /></label>
        <button className="btn" type="submit">Save requirement</button>
      </form>
      {reqs.length === 0 ? <p className="muted">No requirements set yet.</p> : <table className="crm-table"><thead><tr><th>Role</th><th>Skill</th><th className="acc-num">Level needed</th><th /></tr></thead>
        <tbody>{reqs.map((r) => <tr key={r.id}><td>{r.role}</td><td>{r.skill}</td><td className="acc-num">{r.requiredLevel}</td><td><button className="btn" type="button" aria-label={`Remove ${r.skill} for ${r.role}`} onClick={() => run(() => removeRoleRequirement(r.id), "Removed.")}>Remove</button></td></tr>)}</tbody></table>}
      {summary && summary.rows.length > 0 && <>
        <h4>How many people meet each requirement</h4>
        <table className="crm-table"><thead><tr><th>Role</th><th>Skill</th><th className="acc-num">Level</th><th className="acc-num">People</th><th className="acc-num">Meet it</th><th className="acc-num">Below</th><th className="acc-num">Missing</th><th className="acc-num">Expired</th></tr></thead>
          <tbody>{summary.rows.map((r, i) => <tr key={i}><td>{r.role}</td><td>{r.skill}</td><td className="acc-num">{r.requiredLevel}</td><td className="acc-num">{r.people}</td><td className="acc-num">{r.met}</td><td className="acc-num">{r.below}</td><td className="acc-num">{r.missing}</td><td className="acc-num">{r.expired}</td></tr>)}</tbody></table>
        {summary.biggestGaps.length > 0 && <><h4>Biggest shortfalls</h4><ol>{summary.biggestGaps.map((g) => <li key={g.skill}>{g.skill}: {g.peopleShort} {g.peopleShort === 1 ? "person" : "people"} short</li>)}</ol></>}
      </>}
    </section>
  );
}
