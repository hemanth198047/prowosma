import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { getHrDepartments, getHrDesignations, saveHrDepartment, saveHrDesignation } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

export default function SetupView() {
  const { admin } = useOutletContext();
  const { show } = useToast();
  const [departments, setDepartments] = useState([]);
  const [designations, setDesignations] = useState([]);
  const [error, setError] = useState(false);
  const [dep, setDep] = useState({ name: "", parentId: "" });
  const [des, setDes] = useState({ title: "", grade: "" });
  const load = useCallback(async () => { try { setError(false); setDepartments(await getHrDepartments()); setDesignations(await getHrDesignations()); } catch { setError(true); } }, []);
  useEffect(() => { load(); }, [load]);
  if (!admin) return <div className="crm-page"><div className="empty-state"><p>Only HR administrators can change this.</p></div></div>;

  const run = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); return true; } catch (e) { show(errText(e, "Couldn't save."), "error"); return false; } };
  return (
    <div className="crm-page">
      {error && <div role="alert" className="empty-state"><p>Couldn't load.</p><button className="btn" type="button" onClick={load}>Retry</button></div>}
      <section>
        <h3>Departments</h3>
        <form className="crm-panel acc-form-grid" aria-label="New department" onSubmit={async (e) => { e.preventDefault(); if (await run(() => saveHrDepartment(null, { name: dep.name, parentId: dep.parentId || null }), "Department added.")) setDep({ name: "", parentId: "" }); }}>
          <label>Name<input required value={dep.name} onChange={(e) => setDep({ ...dep, name: e.target.value })} /></label>
          <label>Inside<select value={dep.parentId} onChange={(e) => setDep({ ...dep, parentId: e.target.value })}><option value="">— top level —</option>{departments.filter((d) => d.active).map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select></label>
          <button className="btn" type="submit">Add department</button>
        </form>
        <table className="crm-table"><thead><tr><th>Name</th><th>Head</th><th>People</th><th /></tr></thead>
          <tbody>{departments.map((d) => (
            <tr key={d.id}><td>{d.name}{!d.active && <span className="muted"> (inactive)</span>}</td><td>{d.head || "—"}</td><td className="acc-num">{d.employeeCount}</td>
              <td><button className="btn" type="button" onClick={() => run(() => saveHrDepartment(d.id, { active: !d.active }), d.active ? "Department deactivated." : "Department reactivated.")}>{d.active ? "Deactivate" : "Reactivate"}</button></td></tr>))}
          </tbody></table>
      </section>
      <section>
        <h3>Designations</h3>
        <form className="crm-panel acc-form-grid" aria-label="New designation" onSubmit={async (e) => { e.preventDefault(); if (await run(() => saveHrDesignation(null, { title: des.title, grade: des.grade || null }), "Designation added.")) setDes({ title: "", grade: "" }); }}>
          <label>Title<input required value={des.title} onChange={(e) => setDes({ ...des, title: e.target.value })} /></label>
          <label>Grade<input value={des.grade} onChange={(e) => setDes({ ...des, grade: e.target.value })} /></label>
          <button className="btn" type="submit">Add designation</button>
        </form>
        <table className="crm-table"><thead><tr><th>Title</th><th>Grade</th><th /></tr></thead>
          <tbody>{designations.map((d) => (
            <tr key={d.id}><td>{d.title}{!d.active && <span className="muted"> (inactive)</span>}</td><td>{d.grade || "—"}</td>
              <td><button className="btn" type="button" onClick={() => run(() => saveHrDesignation(d.id, { active: !d.active }), d.active ? "Designation deactivated." : "Designation reactivated.")}>{d.active ? "Deactivate" : "Reactivate"}</button></td></tr>))}
          </tbody></table>
      </section>
    </div>
  );
}
