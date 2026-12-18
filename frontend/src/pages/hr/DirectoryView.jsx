import { useCallback, useEffect, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { createEmployee, getHrDepartments, getHrDesignations, listEmployees } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const TYPES = [["FULL_TIME", "Full time"], ["PART_TIME", "Part time"], ["CONTRACT", "Contract"], ["INTERN", "Intern"]];
const SIZE = 25;
export const statusLabel = (s) => ({ PROBATION: "On probation", ACTIVE: "Active", TERMINATED: "Left" }[s] || s);

export default function DirectoryView() {
  const { admin } = useOutletContext();
  const { show } = useToast();
  const [data, setData] = useState({ items: [], total: 0 });
  const [q, setQ] = useState("");
  const [departmentId, setDepartmentId] = useState("");
  const [status, setStatus] = useState("");
  const [page, setPage] = useState(0);
  const [departments, setDepartments] = useState([]);
  const [designations, setDesignations] = useState([]);
  const [error, setError] = useState(false);
  const [loading, setLoading] = useState(true);
  const [adding, setAdding] = useState(false);
  const blank = { firstName: "", lastName: "", workEmail: "", joinDate: "", probationEndDate: "", employmentType: "FULL_TIME", departmentId: "", designationId: "", managerId: "" };
  const [form, setForm] = useState(blank);
  const [formError, setFormError] = useState("");

  const load = useCallback(async () => {
    try { setError(false); setLoading(true); setData(await listEmployees({ q: q || undefined, departmentId: departmentId || undefined, status: status || undefined, page, size: SIZE })); }
    catch { setError(true); } finally { setLoading(false); }
  }, [q, departmentId, status, page]);
  useEffect(() => { load(); }, [load]);
  useEffect(() => { (async () => { try { setDepartments(await getHrDepartments()); setDesignations(await getHrDesignations()); } catch { /* the filters just stay empty */ } })(); }, []);

  async function add(e) {
    e.preventDefault(); setFormError("");
    const body = Object.fromEntries(Object.entries(form).filter(([, v]) => v !== ""));
    try { await createEmployee(body); setForm(blank); setAdding(false); show("Employee added.", "success"); load(); }
    catch (err) { setFormError(errText(err, "Couldn't add this employee.")); }
  }
  const pages = Math.max(1, Math.ceil(data.total / SIZE));
  return (
    <div className="crm-page">
      <div className="crm-toolbar">
        <input aria-label="Search people" placeholder="Search by name, email or number" value={q} onChange={(e) => { setPage(0); setQ(e.target.value); }} />
        <select aria-label="Department" value={departmentId} onChange={(e) => { setPage(0); setDepartmentId(e.target.value); }}>
          <option value="">All departments</option>
          {departments.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}
        </select>
        <select aria-label="Status" value={status} onChange={(e) => { setPage(0); setStatus(e.target.value); }}>
          <option value="">Current staff</option><option value="PROBATION">On probation</option><option value="TERMINATED">Former staff</option>
        </select>
        {admin && <button className="btn" type="button" onClick={() => setAdding((v) => !v)}>{adding ? "Close" : "Add employee"}</button>}
      </div>
      {adding && admin && (
        <form className="crm-panel acc-form-grid" onSubmit={add} aria-label="New employee">
          <label>First name<input required value={form.firstName} onChange={(e) => setForm({ ...form, firstName: e.target.value })} /></label>
          <label>Last name<input required value={form.lastName} onChange={(e) => setForm({ ...form, lastName: e.target.value })} /></label>
          <label>Work email<input required type="email" value={form.workEmail} onChange={(e) => setForm({ ...form, workEmail: e.target.value })} /></label>
          <label>Join date<input required type="date" value={form.joinDate} onChange={(e) => setForm({ ...form, joinDate: e.target.value })} /></label>
          <label>Probation ends (optional)<input type="date" value={form.probationEndDate} onChange={(e) => setForm({ ...form, probationEndDate: e.target.value })} /></label>
          <label>Employment type<select value={form.employmentType} onChange={(e) => setForm({ ...form, employmentType: e.target.value })}>{TYPES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
          <label>Department<select value={form.departmentId} onChange={(e) => setForm({ ...form, departmentId: e.target.value })}><option value="">—</option>{departments.filter((d) => d.active).map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select></label>
          <label>Designation<select value={form.designationId} onChange={(e) => setForm({ ...form, designationId: e.target.value })}><option value="">—</option>{designations.filter((d) => d.active).map((d) => <option key={d.id} value={d.id}>{d.title}</option>)}</select></label>
          <button className="btn" type="submit">Save employee</button>
          {formError && <div role="alert" className="acc-error">{formError}</div>}
        </form>
      )}
      {error && <div role="alert" className="empty-state"><p>Couldn't load the directory.</p><button className="btn" type="button" onClick={load}>Retry</button></div>}
      {!error && !loading && data.items.length === 0 && <div className="empty-state"><p>No people match.</p></div>}
      {!error && data.items.length > 0 && (
        <table className="crm-table">
          <thead><tr><th>Number</th><th>Name</th><th>Designation</th><th>Department</th><th>Manager</th><th>Status</th></tr></thead>
          <tbody>
            {data.items.map((p) => (
              <tr key={p.id}>
                <td className="acc-num">{p.employeeNumber}</td>
                <td><Link to={`/hr/employees/${p.id}`}>{p.name}</Link><div className="muted">{p.workEmail}</div></td>
                <td>{p.designation || "—"}</td><td>{p.department || "—"}</td><td>{p.manager || "—"}</td><td>{statusLabel(p.status)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {data.total > SIZE && (
        <div className="crm-toolbar">
          <button className="btn" type="button" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
          <span>Page {page + 1} of {pages}</span>
          <button className="btn" type="button" disabled={page + 1 >= pages} onClick={() => setPage(page + 1)}>Next</button>
        </div>
      )}
    </div>
  );
}
