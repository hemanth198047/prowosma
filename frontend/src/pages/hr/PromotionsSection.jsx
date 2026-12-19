import { useCallback, useEffect, useState } from "react";
import { getEmployeePromotions, getHrDepartments, getHrDesignations, recordPromotion } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Promotions and transfers on a profile. This changes titles and reporting lines only; pay is revised separately by payroll administrators. */
export default function PromotionsSection({ employeeId, admin, onChanged }) {
  const { show } = useToast();
  const [items, setItems] = useState(null);
  const [designations, setDesignations] = useState([]);
  const [departments, setDepartments] = useState([]);
  const [f, setF] = useState({ kind: "PROMOTION", designationId: "", departmentId: "", effectiveDate: "", reason: "" });
  const load = useCallback(async () => { try { setItems(await getEmployeePromotions(employeeId)); } catch { setItems(null); } }, [employeeId]);
  useEffect(() => { load(); }, [load]);
  useEffect(() => { if (admin) { getHrDesignations().then(setDesignations).catch(() => {}); getHrDepartments().then(setDepartments).catch(() => {}); } }, [admin]);
  if (!items) return null;
  return (
    <section>
      <h3>Promotions and transfers</h3>
      {items.length === 0 ? <p className="muted">None recorded.</p> : <ul>{items.map((p) => <li key={p.id}>{p.effectiveDate}, {p.kind.toLowerCase()}: {p.fromDesignation || "none"} to {p.toDesignation || "none"}{p.toDepartment !== p.fromDepartment ? `, ${p.fromDepartment || "none"} to ${p.toDepartment || "none"}` : ""}. {p.reason}</li>)}</ul>}
      {admin && <form className="crm-panel acc-form-grid" aria-label="Record a promotion" onSubmit={async (e) => { e.preventDefault(); try { await recordPromotion(employeeId, f); show("Recorded.", "success"); setF({ ...f, designationId: "", departmentId: "", reason: "" }); load(); onChanged?.(); } catch (x) { show(errText(x, "Couldn't record it."), "error"); } }}>
        <label>Kind<select value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}><option value="PROMOTION">Promotion</option><option value="TRANSFER">Transfer</option><option value="REVISION">Title change</option></select></label>
        <label>New designation<select value={f.designationId} onChange={(e) => setF({ ...f, designationId: e.target.value })}><option value="">No change</option>{designations.map((d) => <option key={d.id} value={d.id}>{d.title}</option>)}</select></label>
        <label>New department<select value={f.departmentId} onChange={(e) => setF({ ...f, departmentId: e.target.value })}><option value="">No change</option>{departments.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select></label>
        <label>Effective<input type="date" value={f.effectiveDate} onChange={(e) => setF({ ...f, effectiveDate: e.target.value })} /></label>
        <label>Reason<input required maxLength={500} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></label>
        <button className="btn" type="submit">Record</button>
      </form>}
    </section>
  );
}
