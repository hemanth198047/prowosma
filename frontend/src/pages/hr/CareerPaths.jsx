import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { cpApply, cpEmployee, cpFamilies, cpGrowthPlan, cpLevels, cpMatrix, cpMe, cpOpenings, cpSaveFamily, cpSaveLevel, cpSaveMe, cpWithdraw, getSkillCatalogue, listEmployees } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

const GUIDANCE = "These are pointers for a conversation, not a promotion decision. Nothing here changes anyone's role or pay, and nobody is ranked.";

function Gaps({ rows }) {
  if (!rows?.length) return <p className="crm-muted">No competencies are listed for this level yet.</p>;
  return (
    <table className="acc-table" style={{ width: "100%" }}>
      <thead><tr><th>Competency</th><th>Level expects</th><th>Recorded</th><th>Gap</th></tr></thead>
      <tbody>{rows.map((r) => <tr key={r.skillId}><td>{r.skill}</td><td>{r.needed}</td><td>{r.recorded}</td><td>{r.gap > 0 ? `${r.gap} below` : "Met"}</td></tr>)}</tbody>
    </table>
  );
}

function PathCards({ view, canPlan, onPlan }) {
  if (!view?.currentLevel) return <p role="status">No role level is set for this person yet. {view?.employeeId ? "HR can link their designation to a level." : ""}</p>;
  return (
    <div style={{ display: "grid", gap: 12 }}>
      <p>Current level: <strong>{view.currentLevel.title}</strong></p>
      {view.paths.length === 0 && <p className="crm-muted">No onward paths are defined from this level.</p>}
      {view.paths.map((p) => (
        <section key={p.levelId} className="crm-panel" aria-label={`Path to ${p.title}`}>
          <h4>{p.title} <span className="crm-muted">({p.why}; {p.metCount} of {p.totalCount} competencies at the expected level)</span></h4>
          {p.summary && <p>{p.summary}</p>}
          <Gaps rows={p.competencies} />
          {canPlan && <button type="button" className="btn-secondary" onClick={() => onPlan(p.levelId)}>Start a growth plan towards {p.title}</button>}
        </section>
      ))}
    </div>
  );
}

function MyPaths() {
  const { show } = useToast();
  const [v, setV] = useState(null); const [err, setErr] = useState(null); const [levels, setLevels] = useState([]);
  const [interests, setInterests] = useState("");
  const load = useCallback(async () => {
    try { const r = await cpMe(); setV(r); setInterests(r.aspirations?.interests || ""); setErr(null); } catch (e) { setErr(apiErrorMessage(e, "Couldn't load your career view.")); }
  }, []);
  useEffect(() => { load(); cpLevels().then((r) => setLevels(Array.isArray(r) ? r : [])).catch(() => {}); }, [load]);
  if (err) return <p role="alert">{err}</p>;
  if (!v) return <p>Loading…</p>;
  const save = async (b, msg) => { try { setV(await cpSaveMe(b)); show(msg, "success"); } catch (e) { show(apiErrorMessage(e, "That couldn't be saved."), "error"); } };
  const plan = async (levelId) => { try { await cpGrowthPlan({ employeeId: v.employeeId, targetLevelId: levelId }); show("Growth plan created. Find it under Plans and gaps.", "success"); } catch (e) { show(apiErrorMessage(e, "The plan couldn't be created."), "error"); } };
  const chosen = v.aspirations?.targetLevelIds || [];
  return (
    <div style={{ display: "grid", gap: 12 }}>
      <p className="crm-muted">{v.note || GUIDANCE}</p>
      <PathCards view={v} canPlan onPlan={plan} />
      <section className="crm-panel" aria-label="My aspirations">
        <h4>My aspirations</h4>
        <p className="crm-muted">Only you see this unless you choose to share it.</p>
        <label>Levels I'm interested in
          <select multiple value={chosen} onChange={(e) => save({ targetLevelIds: [...e.target.selectedOptions].map((o) => o.value) }, "Saved.")} aria-label="Levels I'm interested in">
            {levels.map((l) => <option key={l.id} value={l.id}>{l.title}</option>)}
          </select>
        </label>
        <label>What I'd like to learn or try<textarea maxLength={1000} value={interests} onChange={(e) => setInterests(e.target.value)} /></label>
        <button type="button" className="btn-secondary" onClick={() => save({ interests }, "Saved.")}>Save notes</button>
        <label><input type="checkbox" checked={!!v.shareWithManager} onChange={(e) => save({ shareWithManager: e.target.checked }, "Updated.")} /> Share with my manager</label>
        <label><input type="checkbox" checked={!!v.shareWithHr} onChange={(e) => save({ shareWithHr: e.target.checked }, "Updated.")} /> Share with HR</label>
      </section>
    </div>
  );
}

function Openings() {
  const { show } = useToast();
  const [rows, setRows] = useState(null);
  const load = useCallback(() => cpOpenings().then(setRows).catch(() => setRows([])), []);
  useEffect(() => { load(); }, [load]);
  if (!rows) return <p>Loading…</p>;
  const act = async (fn, msg) => { try { await fn(); show(msg, "success"); await load(); } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); } };
  return (
    <div style={{ display: "grid", gap: 12 }}>
      <p className="crm-muted">Open roles you could apply for. Your application goes to HR recruiting, and your manager is not told.</p>
      {rows.length === 0 && <p>No openings right now.</p>}
      {rows.map((j) => (
        <section key={j.id} className="crm-panel" aria-label={j.title}>
          <h4>{j.title} {j.internalOnly && <span className="crm-muted">(employees only)</span>}</h4>
          <p>{j.location}{j.level ? `. Level: ${j.level}` : ""}</p>
          {j.totalCount > 0 && <p className="crm-muted">{j.metCount} of {j.totalCount} competencies at the expected level, from your recorded skills.</p>}
          {j.applied ? <button type="button" className="btn-secondary" onClick={() => act(() => cpWithdraw(j.id), "Application withdrawn.")}>Withdraw my application</button>
            : <button type="button" className="btn" onClick={() => act(() => cpApply(j.id), "Application sent to HR.")}>Apply</button>}
        </section>
      ))}
    </div>
  );
}

function TeamPaths() {
  const [people, setPeople] = useState([]); const [id, setId] = useState(""); const [v, setV] = useState(null); const { show } = useToast();
  useEffect(() => { listEmployees({ size: 100 }).then((r) => setPeople(r?.items || [])).catch(() => {}); }, []);
  const open = async (x) => { setId(x); setV(null); if (!x) return; try { setV(await cpEmployee(x)); } catch (e) { show(apiErrorMessage(e, "You can't view that person's career paths."), "error"); } };
  const plan = async (levelId) => { try { await cpGrowthPlan({ employeeId: id, targetLevelId: levelId }); show("Growth plan created.", "success"); } catch (e) { show(apiErrorMessage(e, "The plan couldn't be created."), "error"); } };
  return (
    <div style={{ display: "grid", gap: 12 }}>
      <p className="crm-muted">Choose a person to prepare a career conversation. You see their current level, the paths from it and the competency gaps. Their aspirations show only if they chose to share them.</p>
      <label>Person<select value={id} onChange={(e) => open(e.target.value)}><option value="">Choose…</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select></label>
      {v && <><PathCards view={v} canPlan onPlan={plan} />
        {v.aspirationsVisible ? <p>They are interested in: {(v.aspirations?.interests) || "nothing written"}.</p> : <p className="crm-muted">They haven't shared their aspirations.</p>}</>}
    </div>
  );
}

function Setup() {
  const { show } = useToast();
  const [fams, setFams] = useState([]); const [levels, setLevels] = useState([]); const [matrix, setMatrix] = useState(null); const [skills, setSkills] = useState([]);
  const [fam, setFam] = useState(""); const [lv, setLv] = useState({ familyId: "", track: "IC", level: 1, title: "", comps: {} });
  const load = useCallback(async () => {
    const f = await cpFamilies().catch(() => []); setFams(Array.isArray(f) ? f : []);
    setLevels(await cpLevels().catch(() => [])); setMatrix(await cpMatrix().catch(() => null));
  }, []);
  useEffect(() => { load(); getSkillCatalogue().then((r) => setSkills((Array.isArray(r) ? r : []).filter((s) => s.active !== false))).catch(() => {}); }, [load]);
  const addFamily = async (e) => { e.preventDefault(); try { await cpSaveFamily(null, { name: fam }); setFam(""); show("Job family added.", "success"); await load(); } catch (er) { show(apiErrorMessage(er, "The family couldn't be saved."), "error"); } };
  const addLevel = async (e) => {
    e.preventDefault();
    const competencies = Object.fromEntries(Object.entries(lv.comps).filter(([, v]) => v));
    try { await cpSaveLevel(null, { familyId: lv.familyId, track: lv.track, level: Number(lv.level), title: lv.title, competencies }); setLv({ ...lv, title: "", comps: {} }); show("Role level added.", "success"); await load(); }
    catch (er) { show(apiErrorMessage(er, "The level couldn't be saved."), "error"); }
  };
  return (
    <div style={{ display: "grid", gap: 12 }}>
      <p className="crm-muted">HR controls the families, levels and the competencies each level expects. Linking a level to a designation makes people on that designation sit at that level automatically.</p>
      <form className="crm-panel" aria-label="Add a job family" onSubmit={addFamily}>
        <label>New job family<input required minLength={2} maxLength={80} value={fam} onChange={(e) => setFam(e.target.value)} /></label>
        <button className="btn" type="submit">Add family</button>
      </form>
      <form className="crm-panel acc-form-grid" aria-label="Add a role level" onSubmit={addLevel}>
        <label>Family<select required value={lv.familyId} onChange={(e) => setLv({ ...lv, familyId: e.target.value })}><option value="">Choose…</option>{fams.map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}</select></label>
        <label>Track<select value={lv.track} onChange={(e) => setLv({ ...lv, track: e.target.value })}><option value="IC">Individual contributor</option><option value="MANAGER">Manager</option></select></label>
        <label>Level (1 to 10)<input type="number" min={1} max={10} value={lv.level} onChange={(e) => setLv({ ...lv, level: e.target.value })} /></label>
        <label>Title<input required minLength={2} maxLength={100} value={lv.title} onChange={(e) => setLv({ ...lv, title: e.target.value })} /></label>
        <fieldset><legend>Competencies this level expects (1 to 5, blank for none)</legend>
          {skills.map((s) => <label key={s.id}>{s.name}<input type="number" min={1} max={5} aria-label={`${s.name} level`} value={lv.comps[s.id] || ""} onChange={(e) => setLv({ ...lv, comps: { ...lv.comps, [s.id]: e.target.value } })} /></label>)}
        </fieldset>
        <button className="btn" type="submit">Add level</button>
      </form>
      <section aria-label="Competency matrix">
        <h4>Matrix</h4>
        {!matrix || matrix.levels.length === 0 ? <p className="crm-muted">No levels yet.</p> : (
          <table className="acc-table" style={{ width: "100%" }}>
            <thead><tr><th>Level</th>{matrix.skills.map((s) => <th key={s.skillId}>{s.skill}</th>)}</tr></thead>
            <tbody>{matrix.levels.map((l) => <tr key={l.id}><td>{l.title} ({l.track.toLowerCase()} {l.level})</td>{matrix.skills.map((s) => <td key={s.skillId}>{(l.competencies.find((c) => c.skillId === s.skillId) || {}).level || ""}</td>)}</tr>)}</tbody>
          </table>
        )}
        <p className="crm-muted">{levels.length} level{levels.length === 1 ? "" : "s"} in {fams.length} famil{fams.length === 1 ? "y" : "ies"}.</p>
      </section>
    </div>
  );
}

const TABS = [["mine", "My career"], ["openings", "Internal openings"], ["team", "My team"], ["setup", "Families and levels"]];

/** Career paths: guidance for conversations. Never a promotion, pay or ranking decision. */
export default function CareerPaths() {
  const { admin } = useOutletContext() || {};
  const [tab, setTab] = useState("mine");
  const tabs = TABS.filter(([k]) => k !== "setup" || admin);
  return (
    <section aria-label="Career paths" style={{ display: "grid", gap: 12 }}>
      <p className="crm-muted">{GUIDANCE}</p>
      <div role="tablist">{tabs.map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? "btn" : "btn-secondary"} onClick={() => setTab(k)} style={{ marginRight: 6 }}>{l}</button>)}</div>
      {tab === "mine" && <MyPaths />}{tab === "openings" && <Openings />}{tab === "team" && <TeamPaths />}{tab === "setup" && admin && <Setup />}
    </section>
  );
}
