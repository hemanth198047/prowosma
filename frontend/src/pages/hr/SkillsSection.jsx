import { useCallback, useEffect, useState } from "react";
import { getCompetencyGaps, getEmployeeSkills, getSkillCatalogue, removeEmployeeSkill, saveSkill, setEmployeeSkill } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Skills and certifications on a profile. The person, their managers and HR can edit; HR also maintains the catalogue. */
export default function SkillsSection({ employeeId, admin, canEdit }) {
  const { show } = useToast();
  const [items, setItems] = useState(null);
  const [catalogue, setCatalogue] = useState([]);
  const [gaps, setGaps] = useState(null);
  const [f, setF] = useState({ skillId: "", level: "3", issuedOn: "", expiresOn: "" });
  const [name, setName] = useState("");
  const [kind, setKind] = useState("SKILL");
  const load = useCallback(async () => { try { setItems(await getEmployeeSkills(employeeId)); setCatalogue(await getSkillCatalogue()); try { setGaps(await getCompetencyGaps(employeeId)); } catch { setGaps(null); } } catch { setItems(null); } }, [employeeId]);
  useEffect(() => { load(); }, [load]);
  if (!items) return null;
  const chosen = catalogue.find((s) => s.id === f.skillId);
  async function run(fn, ok) { try { await fn(); show(ok, "success"); load(); } catch (x) { show(errText(x, "That didn't work."), "error"); } }
  return (
    <section>
      <h3>Skills and certifications</h3>
      {items.length === 0 ? <p className="muted">None recorded.</p> : <ul>{items.map((s) => <li key={s.id}>{s.name}, level {s.level}{s.expiresOn ? `, expires ${s.expiresOn}` : ""}{s.expired ? " (expired)" : ""}{canEdit && <>{" "}<button className="btn" type="button" aria-label={`Remove ${s.name}`} onClick={() => run(() => removeEmployeeSkill(employeeId, s.skillId), "Removed.")}>Remove</button></>}</li>)}</ul>}
      {gaps?.rows && (gaps.rows.length === 0 ? <p className="muted">{gaps.message || `Nothing is required for ${gaps.role}.`}</p> : <div aria-label="Role requirements">
        <h4>What {gaps.role} needs: {gaps.met} of {gaps.required} met</h4>
        <ul>{gaps.rows.map((r) => <li key={r.skill}>{r.skill}: needs level {r.requiredLevel}, {r.status === "MET" ? "met" : r.status === "BELOW" ? `has level ${r.currentLevel}, ${r.gap} short` : r.status === "EXPIRED" ? "certificate has expired" : "not recorded"}</li>)}</ul>
      </div>)}
      {canEdit && <form className="crm-panel acc-form-grid" aria-label="Add a skill" onSubmit={(e) => { e.preventDefault(); run(() => setEmployeeSkill(employeeId, f), "Saved."); }}>
        <label>Skill<select required value={f.skillId} onChange={(e) => setF({ ...f, skillId: e.target.value })}><option value="">Choose…</option>{catalogue.filter((s) => s.active).map((s) => <option key={s.id} value={s.id}>{s.name}{s.kind === "CERTIFICATION" ? " (certification)" : ""}</option>)}</select></label>
        <label>Level (1 to 5)<input type="number" min={1} max={5} required value={f.level} onChange={(e) => setF({ ...f, level: e.target.value })} /></label>
        {chosen?.kind === "CERTIFICATION" && <><label>Issued<input type="date" value={f.issuedOn} onChange={(e) => setF({ ...f, issuedOn: e.target.value })} /></label><label>Expires<input type="date" value={f.expiresOn} onChange={(e) => setF({ ...f, expiresOn: e.target.value })} /></label></>}
        <button className="btn" type="submit">Save</button>
      </form>}
      {admin && <form className="crm-panel acc-form-grid" aria-label="New catalogue entry" onSubmit={(e) => { e.preventDefault(); run(() => saveSkill(null, { name, kind }), "Added to the list."); setName(""); }}>
        <label>New skill or certification<input required maxLength={80} value={name} onChange={(e) => setName(e.target.value)} /></label>
        <label>Kind<select value={kind} onChange={(e) => setKind(e.target.value)}><option value="SKILL">Skill</option><option value="CERTIFICATION">Certification</option></select></label>
        <button className="btn" type="submit">Add to the list</button>
      </form>}
    </section>
  );
}
